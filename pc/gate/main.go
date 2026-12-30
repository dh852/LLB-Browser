// Впускает телефон к ИИ на этом компьютере через интернет: только с секретным ключом и только к модели и голосу.
// Ещё она озвучивает текст, дома и вне дома.
//
// Адрес в интернете даёт Tailscale Funnel. Он встроен в эту программу, ставить Tailscale отдельно не нужно.
package main

import (
	"context"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"os/signal"
	"path/filepath"
	"time"
)

const (
	ollamaURL = "http://127.0.0.1:11434"
	// Должен совпадать с $GatePort в common.ps1 и PAIR_PORT в приложении.
	homePort = "11435"
)

func main() {
	log.SetOutput(quiet{}) // Подробности пишутся в log.txt, а не в окно.
	usage := "llb-gate setup <папка для данных>\nllb-gate run <папка для данных> <папка голоса> <папка со словами>\nllb-gate unpack <архив> <папка> <файлы>"
	if len(os.Args) < 3 || (os.Args[1] != "setup" || len(os.Args) != 3) && (os.Args[1] != "run" || len(os.Args) != 5) && (os.Args[1] != "unpack" || len(os.Args) < 5) {
		fmt.Fprintln(os.Stderr, usage)
		os.Exit(2)
	}
	if os.Args[1] == "unpack" {
		if err := unpack(os.Args[2], os.Args[3], os.Args[4:]); err != nil {
			fmt.Println("Архив не распаковался:", err)
			os.Exit(1)
		}
		return
	}
	dir, err := filepath.Abs(os.Args[2])
	if err != nil {
		fail(err)
	}
	ctx, stop := signal.NotifyContext(context.Background(), os.Interrupt)
	defer stop()
	if os.Args[1] == "setup" {
		err = setup(ctx, dir)
	} else {
		err = run(ctx, dir, os.Args[3], os.Args[4])
	}
	if err != nil && !errors.Is(err, context.Canceled) {
		fail(err)
	}
}

func fail(err error) {
	fmt.Println("Программа для телефона остановилась:", err)
	os.Exit(1)
}

// Один раз: вход в аккаунт и разрешение на адрес в интернете. Повторный запуск разрешает добавить ещё один телефон.
func setup(ctx context.Context, dir string) error {
	browserEnv, err := keepFilesIn(dir)
	if err != nil {
		return err
	}
	if conn, err := net.DialTimeout("tcp", "127.0.0.1:"+homePort, time.Second); err == nil {
		conn.Close()
		return errors.New("сначала закройте окно start-ai")
	}
	journal, closeJournal, err := openJournal(dir)
	if err != nil {
		return err
	}
	defer closeJournal()
	tunnel := newTunnel(dir, journal.Printf)
	defer tunnel.Close()
	address, err := tunnel.Up(ctx, func(what, link string) {
		fmt.Println()
		fmt.Println(what)
		fmt.Println("Если браузер не открылся, откройте эту ссылку вручную:")
		fmt.Println(link)
		openBrowser(link, browserEnv)
	})
	if err != nil {
		return err
	}
	// Только после входа: по этому файлу start-ai понимает, что доступ настроен.
	access, err := openAccess(filepath.Join(dir, "access.json"))
	if err != nil {
		return err
	}
	if err := access.InviteOnePhone(); err != nil {
		return err
	}
	fmt.Println()
	fmt.Println("Адрес вашего компьютера в интернете:", address)
	return nil
}

func run(ctx context.Context, dir, voiceDir, words string) error {
	if _, err := keepFilesIn(dir); err != nil {
		return err
	}
	keepAwake()
	journal, closeJournal, err := openJournal(dir)
	if err != nil {
		return err
	}
	defer closeJournal()

	ready := func(name string) func(error) {
		return func(err error) {
			if err != nil {
				journal.Printf("%s: %v", name, err)
				fmt.Println(name, "не запустился:", err)
				return
			}
			fmt.Println(name, "готов.")
		}
	}
	voices := voices{}
	if isVoiceInstalled(voiceDir) {
		// В Kokoro 1.0 53 голоса.
		voices[englishPath] = startSpeech(53, func() (speaking, error) { return openKokoro(voiceDir, words) }, ready("Английский голос для чтения"))
		if isWorldInstalled(voiceDir) {
			voices[worldPath] = startSpeech(10, func() (speaking, error) { return openSupertonic(voiceDir) }, ready("Голос для русского и других языков"))
		}
	}
	home := &homeDoor{voices: voices}
	// Доступ вне дома есть только после away.bat.
	accessFile := filepath.Join(dir, "access.json")
	if _, err := os.Stat(accessFile); err == nil {
		if home.access, err = openAccess(accessFile); err != nil {
			return err
		}
	}
	homeListener, err := net.Listen("tcp", ":"+homePort)
	if err != nil {
		return err
	}
	failed := make(chan error, 1)
	go func() { failed <- newServer(home, journal).Serve(homeListener) }()
	if home.access != nil {
		go func() {
			// Дома телефон обходится без интернета, поэтому программа работает дальше.
			if err := runAway(ctx, dir, home, journal); err != nil && ctx.Err() == nil {
				journal.Printf("вне дома: %v", err)
				fmt.Println("Доступ вне дома не работает:", err)
			}
		}()
	}
	select {
	case <-ctx.Done():
		return nil
	case err := <-failed:
		return err
	}
}

func runAway(ctx context.Context, dir string, home *homeDoor, journal *log.Logger) error {
	target, err := url.Parse(ollamaURL)
	if err != nil {
		return err
	}
	tunnel := newTunnel(dir, journal.Printf)
	defer tunnel.Close()
	address, err := tunnel.Up(ctx, func(string, string) {
		fmt.Println("Вне дома: Tailscale просит войти заново. Закройте это окно и запустите away.bat. Дома ИИ работает как обычно.")
	})
	if err != nil {
		return err
	}
	listener, err := tunnel.Listen()
	if err != nil {
		return err
	}
	home.SetAddress(address)
	go newCheck(address, tunnel.Certificate, journal).Run(ctx)
	return newServer(internetDoor(home.access, target, home.voices), journal).Serve(listener)
}

func newServer(handler http.Handler, journal *log.Logger) *http.Server {
	return &http.Server{
		Handler:           handler,
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       2 * time.Minute,
		MaxHeaderBytes:    16 << 10,
		ErrorLog:          journal, // Чужие попытки подключиться не должны засорять окно.
	}
}

type quiet struct{}

func (quiet) Write(p []byte) (int, error) { return len(p), nil }

// Все файлы программы остаются в dir. Возвращает прежние настройки: они нужны браузеру.
func keepFilesIn(dir string) ([]string, error) {
	before := os.Environ()
	for name, sub := range map[string]string{
		"USERPROFILE": "home", "LOCALAPPDATA": "home/local", "APPDATA": "home/roaming", "TEMP": "home/temp", "TMP": "home/temp",
	} {
		path := filepath.Join(dir, filepath.FromSlash(sub))
		if err := os.MkdirAll(path, 0o700); err != nil {
			return nil, err
		}
		if err := os.Setenv(name, path); err != nil {
			return nil, err
		}
	}
	return before, nil
}
