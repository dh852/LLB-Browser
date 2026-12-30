package main

import (
	"os"
	"path/filepath"
	"strings"
)

// Supertonic 3 читает по-русски и ещё на 30 языках. Те же голоса есть и в телефоне.
type supertonic struct{ *engine }

const (
	// Папка внутри папки голоса. Должна совпадать с $WorldVoice в common.ps1.
	worldFolder = "world"
	// Телефон успевает сделать только 4 шага, а компьютеру хватает времени на более чистый звук.
	worldSteps = 8
)

// Должны совпадать со списком в common.ps1.
var worldFiles = []string{
	"duration_predictor.int8.onnx", "text_encoder.int8.onnx", "vector_estimator.int8.onnx", "vocoder.int8.onnx",
	"tts.json", "unicode_indexer.bin", "voice.bin",
}

// Те же языки, что в SupertonicVoice в приложении.
var worldLanguages = " ar bg cs da de el en es et fi fr hi hr hu id it ja ko lt lv nl pl pt ro ru sk sl sv tr uk vi "

func isWorldInstalled(dir string) bool {
	for _, name := range worldFiles {
		if _, err := os.Stat(filepath.Join(dir, worldFolder, name)); err != nil {
			return false
		}
	}
	return true
}

func openSupertonic(dir string) (*supertonic, error) {
	file := func(i int) *byte { return cString(filepath.Join(dir, worldFolder, worldFiles[i])) }
	config := &ttsConfig{}
	s := &config.supertonic
	s.duration, s.text, s.vector, s.vocoder, s.settings, s.letters, s.styles = file(0), file(1), file(2), file(3), file(4), file(5), file(6)
	engine, err := openEngine(dir, config)
	if err != nil {
		return nil, err
	}
	return &supertonic{engine}, nil
}

func (s *supertonic) Speak(text string, speaker int32, language string) ([]int16, int, error) {
	if language == "" || !strings.Contains(worldLanguages, " "+language+" ") {
		return nil, 0, errOtherLanguage
	}
	return s.make(text, &generationConfig{
		silenceScale: 0.2, speed: 1, speaker: speaker, steps: worldSteps, extra: cString(`{"lang":"` + language + `"}`),
	})
}
