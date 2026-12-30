package main

import (
	"testing"
	"unsafe"
)

// Числа посчитаны компилятором C по c-api.h версии 2.0.4.
func TestStructuresMatchTheLibrary(t *testing.T) {
	var c ttsConfig
	var g generationConfig
	got := [7]uintptr{
		unsafe.Sizeof(c), unsafe.Offsetof(c.kokoro), unsafe.Offsetof(c.supertonic), unsafe.Offsetof(c.silenceScale),
		unsafe.Sizeof(g), unsafe.Offsetof(g.phonemes), unsafe.Offsetof(g.tokenSentences),
	}
	if want := [7]uintptr{456, 128, 368, 448, 104, 56, 96}; got != want {
		t.Errorf("%v, want %v", got, want)
	}
}
