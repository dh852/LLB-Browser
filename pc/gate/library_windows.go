package main

import "golang.org/x/sys/windows"

// Сначала onnxruntime: в Windows есть своя, старая, и без полного пути взялась бы она.
var voiceLibraries = []string{"onnxruntime.dll", "sherpa-onnx-c-api.dll"}

func openLibrary(path string) (uintptr, error) {
	handle, err := windows.LoadLibraryEx(path, 0, windows.LOAD_WITH_ALTERED_SEARCH_PATH)
	return uintptr(handle), err
}
