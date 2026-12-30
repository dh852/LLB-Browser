// Впускает телефон к ИИ на этом компьютере через интернет: только с секретным ключом и только к модели.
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
	log.SetOutput(quiet{}) // Подробности работы Tailscale: они есть в его журнале в папке tunnel.
	if len(os.Args) != 3 || (os.Args[1] != "setup" && os.Args[1] != "run") {
		fmt.Fprintln(os.Stderr, "llb-gate setup|run <папка для данных>")
		os.Exit(2)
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
		err = run(ctx, dir)
	}
	if err != nil && !errors.Is(err, context.Canceled) {
		fail(err)
	}
}

func fail(err error) {
	fmt.Println("Доступ вне дома не работает:", err)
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
		return errors.New("сначала закрой окно start-ai")
	}
	tunnel := newTunnel(dir)
	defer tunnel.Close()
	address, err := tunnel.Up(ctx, func(what, link string) {
		fmt.Println()
		fmt.Println(what)
		fmt.Println("Если браузер не открылся, открой эту ссылку вручную:")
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
	fmt.Println("Адрес твоего компьютера в интернете:", address)
	return nil
}

func run(ctx context.Context, dir string) error {
	if _, err := keepFilesIn(dir); err != nil {
		return err
	}
	access, err := openAccess(filepath.Join(dir, "access.json"))
	if err != nil {
		return err
	}
	keepAwake()

	target, err := url.Parse(ollamaURL)
	if err != nil {
		return err
	}
	home := &homeDoor{access: access}
	homeListener, err := net.Listen("tcp", ":"+homePort)
	if err != nil {
		return err
	}
	failed := make(chan error, 2)
	go func() { failed <- newServer(home).Serve(homeListener) }()

	tunnel := newTunnel(dir)
	defer tunnel.Close()
	address, err := tunnel.Up(ctx, func(string, string) {
		fmt.Println("Вне дома: Tailscale просит войти заново. Закрой это окно и запусти away.bat. Дома ИИ работает как обычно.")
	})
	if err != nil {
		return err
	}
	listener, err := tunnel.Listen()
	if err != nil {
		return err
	}
	go func() { failed <- newServer(internetDoor(access, target)).Serve(listener) }()
	home.SetAddress(address)
	go tellWhenReachable(ctx, address)

	select {
	case <-ctx.Done():
		return nil
	case err := <-failed:
		return err
	}
}

func newServer(handler http.Handler) *http.Server {
	return &http.Server{
		Handler:           handler,
		ReadHeaderTimeout: 15 * time.Second,
		IdleTimeout:       2 * time.Minute,
		MaxHeaderBytes:    16 << 10,
		ErrorLog:          log.New(quiet{}, "", 0), // Чужие попытки подключиться не должны засорять окно.
	}
}

type quiet struct{}

func (quiet) Write(p []byte) (int, error) { return len(p), nil }

// Обращается к своему адресу так же, как телефон, то есть через интернет.
func tellWhenReachable(ctx context.Context, address string) {
	client := &http.Client{Timeout: 20 * time.Second}
	for start := time.Now(); time.Since(start) < 15*time.Minute; {
		if response, err := client.Get(address + "/api/tags"); err == nil {
			response.Body.Close()
			if response.StatusCode == http.StatusUnauthorized {
				fmt.Println("Вне дома: проверено, компьютер доступен через интернет.")
				return
			}
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(10 * time.Second):
		}
	}
	fmt.Println("Вне дома: адрес пока не отвечает через интернет. Дома ИИ работает как обычно.")
}

// Все файлы программы остаются в dir, а не на диске C. Возвращает прежние настройки: они нужны браузеру.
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
