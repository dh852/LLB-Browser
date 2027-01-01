package main

import (
	"os/exec"
	"runtime"

	"golang.org/x/sys/windows"
)

// Пока окно открыто, компьютер не засыпает сам. Экран гаснет как обычно.
func keepAwake() {
	go func() {
		// Windows помнит просьбу, пока жив поток, который её подал.
		runtime.LockOSThread()
		const continuous, systemRequired = 0x80000000, 0x00000001
		windows.NewLazySystemDLL("kernel32.dll").NewProc("SetThreadExecutionState").Call(continuous | systemRequired)
		select {}
	}()
}

func openBrowser(link string, env []string) {
	command := exec.Command("rundll32", "url.dll,FileProtocolHandler", link)
	command.Env = env
	command.Start()
}
