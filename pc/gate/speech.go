package main

import (
	"encoding/binary"
	"encoding/json"
	"errors"
	"net/http"
	"strconv"
	"time"
	"unicode/utf8"
)

// Озвучивает текст для телефона: на компьютере это в несколько раз быстрее.
type speech struct {
	loaded chan struct{}
	voice  speaking
	err    error
	busy   chan struct{}
	// Сколько у голоса дикторов.
	speakers int32
}

type speaking interface {
	Speak(text string, speaker int32, language string) ([]int16, int, error)
}

// Голоса по адресам. Старое приложение знает только первый.
type voices map[string]*speech

const (
	englishPath = "/speech"
	worldPath   = "/speech/world"
)

var errOtherLanguage = errors.New("этот голос не знает такого языка")

const maxSpokenLetters = 1000

// Загружает голос в фоне: с жёсткого диска это может занять с минуту.
func startSpeech(speakers int32, open func() (speaking, error), done func(error)) *speech {
	s := &speech{loaded: make(chan struct{}), busy: make(chan struct{}, 1), speakers: speakers}
	go func() {
		voice, err := open()
		if err == nil {
			// Первый раз всегда медленный, пусть он будет не при человеке.
			_, _, err = voice.Speak("Ready.", 3, "en")
		}
		s.voice, s.err = voice, err
		close(s.loaded)
		done(err)
	}()
	return s
}

// GET отвечает, есть ли голос. POST {"text", "speaker", "language", "compact"} возвращает звук: частота в X-Rate,
// дальше отсчёты по 16 бит или, для мобильного интернета, сжатые вчетверо.
func (s *speech) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	if s == nil {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	if r.Method == http.MethodGet {
		return
	}
	if r.Method != http.MethodPost {
		w.WriteHeader(http.StatusMethodNotAllowed)
		return
	}
	var ask struct {
		Text     string `json:"text"`
		Speaker  int32  `json:"speaker"`
		Language string `json:"language"`
		Compact  bool   `json:"compact"`
	}
	connection := http.NewResponseController(w)
	connection.SetReadDeadline(time.Now().Add(20 * time.Second))
	err := json.NewDecoder(http.MaxBytesReader(w, r.Body, 16<<10)).Decode(&ask)
	connection.SetReadDeadline(time.Time{})
	if err != nil || ask.Speaker < 0 || ask.Speaker >= s.speakers || utf8.RuneCountInString(ask.Text) > maxSpokenLetters {
		w.WriteHeader(http.StatusBadRequest)
		return
	}
	select {
	case <-s.loaded:
	case <-r.Context().Done():
		return
	}
	if s.err != nil {
		w.WriteHeader(http.StatusServiceUnavailable)
		return
	}
	select {
	case s.busy <- struct{}{}:
	case <-r.Context().Done():
		return // Телефон уже не ждёт этот текст.
	}
	samples, rate, err := func() ([]int16, int, error) {
		defer func() { <-s.busy }()
		return s.voice.Speak(ask.Text, ask.Speaker, ask.Language)
	}()
	if errors.Is(err, errOtherLanguage) {
		w.WriteHeader(http.StatusUnprocessableEntity)
		return
	}
	if err != nil {
		w.WriteHeader(http.StatusInternalServerError)
		return
	}
	body := make([]byte, 0, 2*len(samples))
	if ask.Compact {
		body = compress(samples)
	} else {
		for _, sample := range samples {
			body = binary.LittleEndian.AppendUint16(body, uint16(sample))
		}
	}
	w.Header().Set("Content-Type", "application/octet-stream")
	w.Header().Set("X-Rate", strconv.Itoa(rate))
	w.Header().Set("Content-Length", strconv.Itoa(len(body)))
	w.Write(body)
}

var (
	adpcmSteps = [89]int{
		7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157,
		173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707,
		1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635,
		13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
	}
	adpcmTurns = [8]int{-1, -1, -1, -1, 2, 4, 6, 8}
)

// IMA ADPCM: сначала число отсчётов, потом по полбайта на каждый, младшая половина первая.
// Разжимает AdpcmTest и ComputerVoice.kt в приложении.
func compress(samples []int16) []byte {
	out := binary.LittleEndian.AppendUint32(make([]byte, 0, len(samples)/2+5), uint32(len(samples)))
	last, index := 0, 0
	for i, sample := range samples {
		step := adpcmSteps[index]
		diff, code := int(sample)-last, 0
		if diff < 0 {
			diff, code = -diff, 8
		}
		change := step >> 3
		for bit, part := 4, step; bit > 0; bit, part = bit>>1, part>>1 {
			if diff >= part {
				code |= bit
				diff -= part
				change += part
			}
		}
		if code&8 != 0 {
			change = -change
		}
		last = min(max(last+change, -32768), 32767)
		index = min(max(index+adpcmTurns[code&7], 0), len(adpcmSteps)-1)
		if i%2 == 0 {
			out = append(out, byte(code))
		} else {
			out[len(out)-1] |= byte(code << 4)
		}
	}
	return out
}
