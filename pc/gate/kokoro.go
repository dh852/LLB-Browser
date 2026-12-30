package main

import (
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"unsafe"

	"github.com/ebitengine/purego"
)

// Kokoro через библиотеку sherpa-onnx. Она загружается во время работы: без голоса программа обходится без неё.
type kokoro struct {
	engine      uintptr
	generate    func(engine uintptr, text string, config *generationConfig, callback, arg uintptr) *generatedAudio
	free        func(*generatedAudio)
	pronouncing *pronouncer
}

// Повторяют структуры из c-api.h версии 2.0.4. При смене версии библиотеки их нужно сверить.
type ttsConfig struct {
	vits struct {
		_       [4]*byte
		_, _, _ float32
		_       *byte
	}
	threads, debug int32
	provider       *byte
	matcha         struct {
		_    [5]*byte
		_, _ float32
		_    *byte
	}
	kokoro struct {
		model, voices, tokens, dataDir *byte
		lengthScale                    float32
		dictDir, lexicon, lang         *byte
	}
	kitten struct {
		_ [4]*byte
		_ float32
		_ *byte
	}
	zipvoice struct {
		_ [6]*byte
		_ [4]float32
	}
	pocket struct {
		_ [7]*byte
		_ int32
	}
	supertonic   [7]*byte
	ruleFsts     *byte
	maxSentences int32
	ruleFars     *byte
	silenceScale float32
}

type generationConfig struct {
	silenceScale, speed            float32
	speaker                        int32
	referenceAudio                 *float32
	referenceLength, referenceRate int32
	referenceText                  *byte
	steps                          int32
	extra                          *byte
	phonemes, phonemeLengths       *int32
	phonemeSentences               int32
	tokens                         uintptr
	tokenLengths                   *int32
	tokenSentences                 int32
}

type generatedAudio struct {
	samples *float32
	count   int32
	rate    int32
}

const (
	voiceModel   = "model.onnx"
	voiceStyles  = "voices.bin"
	voiceTokens  = "tokens.txt"
	voiceLexicon = "lexicon-us-en.txt"
)

func isVoiceInstalled(dir string) bool {
	for _, name := range append([]string{voiceModel, voiceStyles, voiceTokens, voiceLexicon}, voiceLibraries...) {
		if _, err := os.Stat(filepath.Join(dir, name)); err != nil {
			return false
		}
	}
	return true
}

// В dir лежит скачанный голос, в words таблицы, которые идут вместе с программой.
func openKokoro(dir, words string) (*kokoro, error) {
	lexicon := filepath.Join(dir, voiceLexicon)
	pronouncing, err := newPronouncer(filepath.Join(words, "letters.bin"), filepath.Join(words, "lexicon-forms.txt"), lexicon)
	if err != nil {
		return nil, err
	}
	var library uintptr
	for _, name := range voiceLibraries {
		if library, err = openLibrary(filepath.Join(dir, name)); err != nil {
			return nil, err
		}
	}
	k := &kokoro{pronouncing: pronouncing}
	var create func(*ttsConfig) uintptr
	purego.RegisterLibFunc(&create, library, "SherpaOnnxCreateOfflineTts")
	purego.RegisterLibFunc(&k.generate, library, "SherpaOnnxOfflineTtsGenerateWithConfig")
	purego.RegisterLibFunc(&k.free, library, "SherpaOnnxDestroyOfflineTtsGeneratedAudio")

	config := &ttsConfig{threads: int32(min(max(runtime.NumCPU()/2, 1), 6)), provider: cString("cpu"), maxSentences: 1, silenceScale: 0.2}
	config.kokoro.model = cString(filepath.Join(dir, voiceModel))
	config.kokoro.voices = cString(filepath.Join(dir, voiceStyles))
	config.kokoro.tokens = cString(filepath.Join(dir, voiceTokens))
	config.kokoro.lexicon = cString(lexicon)
	config.kokoro.lengthScale = 1
	k.engine = create(config)
	runtime.KeepAlive(config)
	if k.engine == 0 {
		return nil, errors.New("голос не загрузился")
	}
	return k, nil
}

// Звук и его частота. Одновременно можно озвучивать только один текст.
func (k *kokoro) Speak(text string, speaker int32) ([]int16, int, error) {
	sounds, err := k.pronouncing.Sounds(text)
	if err != nil {
		return nil, 0, err
	}
	points := []int32([]rune(sounds))
	length := int32(len(points))
	config := &generationConfig{
		silenceScale: 0.2, speed: 1, speaker: speaker, phonemes: &points[0], phonemeLengths: &length, phonemeSentences: 1,
	}
	audio := k.generate(k.engine, "", config, 0, 0)
	runtime.KeepAlive(config)
	runtime.KeepAlive(points)
	if audio == nil {
		return nil, 0, errors.New("голос не ответил")
	}
	defer k.free(audio)
	if audio.count <= 0 {
		return nil, 0, errors.New("пустой звук")
	}
	samples := make([]int16, audio.count)
	for i, sample := range unsafe.Slice(audio.samples, audio.count) {
		samples[i] = int16(min(max(sample, -1), 1) * 32767)
	}
	return samples, int(audio.rate), nil
}

func cString(text string) *byte { return &append([]byte(text), 0)[0] }
