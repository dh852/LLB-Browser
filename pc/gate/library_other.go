//go:build !windows

package main

import "github.com/ebitengine/purego"

var voiceLibraries = []string{"libonnxruntime.so", "libsherpa-onnx-c-api.so"}

func openLibrary(path string) (uintptr, error) {
	return purego.Dlopen(path, purego.RTLD_NOW|purego.RTLD_GLOBAL)
}
