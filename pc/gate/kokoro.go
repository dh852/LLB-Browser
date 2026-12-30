package main

import (
	"errors"
	"os"
	"path/filepath"
	"runtime"
	"unsafe"

	"github.com/ebitengine/purego"
)

// Библиотека sherpa-onnx. Она загружается во время работы: без голосов программа обходится без неё.
type engine struct {
	handle   uintptr
	generate func(engine uintptr, text string, config *generationConfig, callback, arg uintptr) *generatedAudio
	free     func(*generatedAudio)
}

// Читает по-английски.
type kokoro struct {
	*engine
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
	supertonic struct {
		duration, text, vector, vocoder, settings, letters, styles *byte
	}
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
	config := &ttsConfig{}
	config.kokoro.model = cString(filepath.Join(dir, voiceModel))
	config.kokoro.voices = cString(filepath.Join(dir, voiceStyles))
	config.kokoro.tokens = cString(filepath.Join(dir, voiceTokens))
	config.kokoro.lexicon = cString(lexicon)
	config.kokoro.lengthScale = 1
	engine, err := openEngine(dir, config)
	if err != nil {
		return nil, err
	}
	return &kokoro{engine, pronouncing}, nil
}

// В dir лежит библиотека.
func openEngine(dir string, config *ttsConfig) (*engine, error) {
	var library uintptr
	var err error
	for _, name := range voiceLibraries {
		if library, err = openLibrary(filepath.Join(dir, name)); err != nil {
			return nil, err
		}
	}
	e := &engine{}
	var create func(*ttsConfig) uintptr
	purego.RegisterLibFunc(&create, library, "SherpaOnnxCreateOfflineTts")
	purego.RegisterLibFunc(&e.generate, library, "SherpaOnnxOfflineTtsGenerateWithConfig")
	purego.RegisterLibFunc(&e.free, library, "SherpaOnnxDestroyOfflineTtsGeneratedAudio")
	config.threads = int32(min(max(runtime.NumCPU()/2, 1), 6))
	config.provider = cString("cpu")
	config.maxSentences = 1
	config.silenceScale = 0.2
	e.handle = create(config)
	runtime.KeepAlive(config)
	if e.handle == 0 {
		return nil, errors.New("голос не загрузился")
	}
	return e, nil
}

// Звук и его частота. Одновременно можно озвучивать только один текст.
func (k *kokoro) Speak(text string, speaker int32, _ string) ([]int16, int, error) {
	sounds, err := k.pronouncing.Sounds(text)
	if err != nil {
		return nil, 0, err
	}
	points := []int32([]rune(sounds))
	length := int32(len(points))
	defer runtime.KeepAlive(points)
	return k.make("", &generationConfig{
		silenceScale: 0.2, speed: 1, speaker: speaker, phonemes: &points[0], phonemeLengths: &length, phonemeSentences: 1,
	})
}

func (e *engine) make(text string, config *generationConfig) ([]int16, int, error) {
	audio := e.generate(e.handle, text, config, 0, 0)
	runtime.KeepAlive(config)
	if audio == nil {
		return nil, 0, errors.New("голос не ответил")
	}
	defer e.free(audio)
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
