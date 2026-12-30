package main

import (
	"archive/tar"
	"bytes"
	"encoding/binary"
	"errors"
	"io"
	"math"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

const assets = "../../app/src/main/assets/voice"

func testPronouncer(t *testing.T) *pronouncer {
	t.Helper()
	p, err := newPronouncer(filepath.Join(assets, "letters.bin"))
	if err != nil {
		t.Fatal(err)
	}
	p.words = map[string]string{
		"phone": "fˈOn", "she": "ʃi", "you": "ju", "tube": "tˈub", "were": "wɜɹ", "wolf": "wˈʊlf", "a": "ə", "don't": "dˈOnt",
		"forty": "fˈɔɹɾi", "two": "tˈu", "cats": "kˈæts",
	}
	return p
}

// Те же примеры, что в PronunciationTest.kt: телефон и компьютер должны читать одинаково.
func TestSoundsAreTheSameAsOnThePhone(t *testing.T) {
	p := testPronouncer(t)
	for text, want := range map[string]string{
		"iPhone": "ˈIfˌOn", "She phone, a iPhone.": "ʃi fˈOn, ə ˈIfˌOn.", "iPhone’s": "ˈIfˌOnz", "werewolf": "wɜɹwˌʊlf",
		"HTC": "ˈAʧtˌisˌi", "42 cats": "fˈɔɹɾi tˈu kˈæts", "She don’t phone!": "ʃi dˈOnt fˈOn!",
	} {
		if got, err := p.Sounds(text); got != want || err != nil {
			t.Errorf("%s: %q %v, want %q", text, got, err, want)
		}
	}
	for word, want := range map[string]string{"daenerys": "dˈɛnəɹiz", "katniss": "kˈætnɪs", "tyrion": "tˈɪɹiən"} {
		if got := p.letters.Read(word); got != want {
			t.Errorf("%s: %q, want %q", word, got, want)
		}
	}
	for _, text := range []string{"кот", "猫", "...", "", "'", "— ?"} {
		if got, err := p.Sounds(text); !errors.Is(err, errOtherLanguage) {
			t.Errorf("%q: %q %v", text, got, err)
		}
	}
}

func TestReadsNumbersAsInBooks(t *testing.T) {
	for text, want := range map[string]string{
		"in 1984, 1905 and 1900": "in nineteen eighty four, nineteen oh five and nineteen hundred",
		"the 1980s, his 20s":     "the nineteen eighties, his twenties",
		"the 21st, 2nd and 12th": "the twenty first, second and twelfth",
		"$5, $1 and £2.50":       "five dollars, one dollar and two pounds fifty",
		"$3 million":             "three million dollars",
		"at 3:30, 3:05 and 7:00": "at three thirty, three oh five and seven",
		"3.14":                   "three point one four",
		"10,500 men":             "ten thousand five hundred men",
		"50% & more":             "50 percent  and  more",
		"Mr. Darcy met Dr. Who":  "Mister Darcy met Doctor Who",
		"Chloé — naïve...":       "Chloe — naive…",
		"2019 and 2005":          "twenty nineteen and 2005",
	} {
		if got := readable(text); got != want {
			t.Errorf("%s: %q, want %q", text, got, want)
		}
	}
	if got := strings.Join(digits("2005"), " "); got != "two thousand five" {
		t.Error(got)
	}
	if got := strings.Join(digits("99999999999"), " "); !strings.HasPrefix(got, "nine nine") {
		t.Error(got)
	}
}

type fakeVoice struct{ said []string }

func (f *fakeVoice) Speak(text string, speaker int32, language string) ([]int16, int, error) {
	f.said = append(f.said, text+language)
	if text == "кот" && language != "ru" {
		return nil, 0, errOtherLanguage
	}
	return []int16{1, -2, 300}, 24000, nil
}

func readySpeech(voice *fakeVoice) *speech {
	s := &speech{loaded: make(chan struct{}), busy: make(chan struct{}, 1), voice: voice, speakers: 53}
	close(s.loaded)
	return s
}

func TestSpeechOverTheDoors(t *testing.T) {
	voice := &fakeVoice{}
	a := newAccess(t)
	front := httptest.NewServer(internetDoor(a, nil, voices{englishPath: readySpeech(voice)}))
	defer front.Close()
	if status, _ := ask(t, "POST", front.URL+"/speech", "", `{"text":"cat"}`); status != http.StatusUnauthorized || len(voice.said) > 0 {
		t.Error("without the key", status)
	}
	key := "Bearer " + a.data.Key
	status, body := ask(t, "POST", front.URL+"/speech", key, `{"text":"cat","speaker":3}`)
	if status != 200 || body != "\x01\x00\xfe\xff\x2c\x01" {
		t.Errorf("%d %q", status, body)
	}
	for text, want := range map[string]int{
		`{"text":"кот"}`: 422, `{"text":"cat","speaker":99}`: 400, `{`: 400, `{"text":"` + strings.Repeat("a", 1001) + `"}`: 400,
	} {
		if status, _ := ask(t, "POST", front.URL+"/speech", key, text); status != want {
			t.Errorf("%.30s: %d, want %d", text, status, want)
		}
	}
	if status, _ := ask(t, "GET", front.URL+"/speech", key, ""); status != 200 {
		t.Error("GET", status)
	}
	// Второй голос ещё не скачан.
	if status, _ := ask(t, "POST", front.URL+"/speech/world", key, `{"text":"кот","language":"ru"}`); status != 404 {
		t.Error("no second voice", status)
	}

	// Дома ключ не нужен, но сайт из браузера войти не может.
	home := httptest.NewServer(&homeDoor{voices: voices{englishPath: readySpeech(voice), worldPath: readySpeech(voice)}})
	defer home.Close()
	if status, _ := ask(t, "GET", home.URL+"/speech", "", ""); status != 404 {
		t.Error("a site at home", status)
	}
	for path, want := range map[string]int{"/speech": 200, "/speech/world": 200, "/speech/x": 404, "/pair": 404} {
		r, _ := http.NewRequest("GET", home.URL+path, nil)
		r.Header.Set("X-LLB-Phone", strings.Repeat("p", 20))
		response, err := http.DefaultClient.Do(r)
		if err != nil || response.StatusCode != want {
			t.Error(path, response.StatusCode, err)
		}
	}
	// Голос не установлен.
	var none *speech
	w := httptest.NewRecorder()
	none.ServeHTTP(w, httptest.NewRequest("GET", "/speech", nil))
	if w.Code != 404 {
		t.Error("no voice", w.Code)
	}
}

func decompress(data []byte) []int16 {
	samples := make([]int16, binary.LittleEndian.Uint32(data))
	last, index := 0, 0
	for i := range samples {
		code := int(data[4+i/2]>>(4*(i%2))) & 15
		step := adpcmSteps[index]
		change := step >> 3
		for bit, part := 4, step; bit > 0; bit, part = bit>>1, part>>1 {
			if code&bit != 0 {
				change += part
			}
		}
		if code&8 != 0 {
			change = -change
		}
		last = min(max(last+change, -32768), 32767)
		index = min(max(index+adpcmTurns[code&7], 0), len(adpcmSteps)-1)
		samples[i] = int16(last)
	}
	return samples
}

func TestCompressedSoundStaysClose(t *testing.T) {
	samples := make([]int16, 24001)
	for i := range samples {
		samples[i] = int16(9000 * math.Sin(float64(i)*0.06) * math.Sin(float64(i)*0.0004))
	}
	data := compress(samples)
	if len(data) != 4+12001 {
		t.Fatal(len(data))
	}
	var noise, signal float64
	for i, sample := range decompress(data) {
		noise += math.Pow(float64(sample)-float64(samples[i]), 2)
		signal += math.Pow(float64(samples[i]), 2)
	}
	if quality := 10 * math.Log10(signal/noise); quality < 25 {
		t.Errorf("%.1f dB", quality)
	}
	if got := decompress(compress(nil)); len(got) != 0 {
		t.Error(got)
	}
}

func TestUnpackRefusesAnIncompleteArchive(t *testing.T) {
	// Сжать bzip2 стандартная библиотека не умеет, поэтому здесь только ошибка. Настоящий архив проверяет TestRealVoice.
	dir := t.TempDir()
	archive := filepath.Join(dir, "a.tar.bz2")
	var plain bytes.Buffer
	tar.NewWriter(&plain).Close()
	os.WriteFile(archive, plain.Bytes(), 0o600)
	if err := unpack(archive, dir, []string{"x"}); err == nil || errors.Is(err, io.EOF) {
		t.Error(err)
	}
}

// Запускается, только если рядом есть настоящий голос: LLB_VOICE=папка go test -run RealVoice -v
func TestRealVoice(t *testing.T) {
	dir := os.Getenv("LLB_VOICE")
	if dir == "" {
		t.Skip("нет голоса")
	}
	k, err := openKokoro(dir, assets)
	if err != nil {
		t.Fatal(err)
	}
	for i, text := range []string{
		"“You have to go,” Mara whispered, holding the lamp higher.",
		"Daenerys Targaryen was born in 284 AC, and Mr. Snow paid $50 for his iPhone at 3:30.",
		"In 1984, on the 21st of May, Hermione’s cat ran 3.5 miles; nobody saw it — not even Xaden...",
	} {
		start := time.Now()
		samples, rate, err := k.Speak(text, 3, "en")
		if err != nil {
			t.Fatal(err)
		}
		seconds := float64(len(samples)) / float64(rate)
		sounds, _ := k.pronouncing.Sounds(text)
		t.Logf("%.1f s of sound in %.1f s: %s", seconds, time.Since(start).Seconds(), sounds)
		if out := os.Getenv("LLB_OUT"); out != "" {
			for name, sound := range map[string][]int16{"plain": samples, "compact": decompress(compress(samples))} {
				size := uint32(2 * len(sound))
				wav := []byte("RIFF")
				wav = binary.LittleEndian.AppendUint32(wav, 36+size)
				wav = append(wav, "WAVEfmt \x10\x00\x00\x00\x01\x00\x01\x00"...)
				wav = binary.LittleEndian.AppendUint32(wav, uint32(rate))
				wav = binary.LittleEndian.AppendUint32(wav, uint32(2*rate))
				wav = append(wav, "\x02\x00\x10\x00data"...)
				wav = binary.LittleEndian.AppendUint32(wav, size)
				for _, s := range sound {
					wav = binary.LittleEndian.AppendUint16(wav, uint16(s))
				}
				os.WriteFile(filepath.Join(out, string(rune('0'+i))+name+".wav"), wav, 0o600)
			}
		}
	}
}

// Запускается, только если рядом есть настоящий голос: LLB_VOICE=папка go test -run RealWorld -v
func TestRealWorldVoice(t *testing.T) {
	dir := os.Getenv("LLB_VOICE")
	if dir == "" || !isWorldInstalled(dir) {
		t.Skip("нет голоса")
	}
	s, err := openSupertonic(dir)
	if err != nil {
		t.Fatal(err)
	}
	if _, _, err := s.Speak("Hej", 3, "xx"); !errors.Is(err, errOtherLanguage) {
		t.Error(err)
	}
	for _, speaker := range []int32{3, 5, 7, 8} {
		start := time.Now()
		samples, rate, err := s.Speak("Он закрыл за собой дверь и прислушался: по крыше стучал дождь, а в доме было тихо.", speaker, "ru")
		if err != nil {
			t.Fatal(err)
		}
		t.Logf("%.1f s of sound in %.1f s", float64(len(samples))/float64(rate), time.Since(start).Seconds())
	}
}
