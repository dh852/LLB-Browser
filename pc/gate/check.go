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
	"path/filepath"
	"time"
)

// Проверяет, доходит ли телефон до этого компьютера через интернет, и называет шаг, на котором соединение теряется.
type check struct {
	address string
	// Получает сертификат для адреса. Без него телефон не станет соединяться.
	certificate func(context.Context) error
	// Чужие DNS-серверы. Домашний может долго помнить, что адреса ещё не было, поэтому его спрашивают последним.
	publicDNS func(ctx context.Context, host string) ([]string, error)
	homeDNS   func(ctx context.Context, host string) ([]string, error)
	dial      func(ctx context.Context, network, address string) (net.Conn, error)
	client    func(*http.Transport) *http.Client
	say       func(string)
	log       *log.Logger
	pause     time.Duration
}

func newCheck(address string, certificate func(context.Context) error, journal *log.Logger) *check {
	return &check{
		address: address, certificate: certificate, publicDNS: askPublicDNS, homeDNS: net.DefaultResolver.LookupHost,
		dial:   (&net.Dialer{Timeout: 10 * time.Second}).DialContext,
		client: func(t *http.Transport) *http.Client { return &http.Client{Transport: t, Timeout: 40 * time.Second} },
		say:    func(text string) { fmt.Println(text) }, log: journal, pause: 10 * time.Second,
	}
}

// Повторяет проверку, пока не получится. Причину пишет в окно, только когда она меняется.
func (c *check) Run(ctx context.Context) {
	told := ""
	for try := 1; ; try++ {
		reason, err := c.once(ctx)
		if ctx.Err() != nil {
			return
		}
		if reason == "" {
			c.log.Print("проверка: компьютер доступен")
			c.say("Вне дома: проверено, компьютер доступен через интернет.")
			if _, err := c.homeDNS(ctx, c.host()); err != nil {
				c.log.Printf("проверка: домашний DNS: %v", err)
				c.say("Домашняя сеть пока не знает этот адрес, но дома он и не нужен. С мобильного интернета должно работать.")
			}
			return
		}
		c.log.Printf("проверка %d: %s: %v", try, reason, err)
		// Первые минуты неготовый адрес в порядке вещей.
		if reason != told && try > 6 {
			told = reason
			c.say("Вне дома: " + reason + " Продолжаю проверять. Дома ИИ работает как обычно.")
		}
		pause := c.pause
		if try > 30 {
			pause *= 6
		}
		select {
		case <-ctx.Done():
			return
		case <-time.After(pause):
		}
	}
}

func (c *check) host() string {
	u, err := url.Parse(c.address)
	if err != nil {
		return c.address
	}
	return u.Hostname()
}

// Возвращает понятную причину и подробности для журнала. Пустая причина значит, что всё работает.
func (c *check) once(ctx context.Context) (string, error) {
	certificateContext, cancel := context.WithTimeout(ctx, 3*time.Minute)
	defer cancel()
	if err := c.certificate(certificateContext); err != nil {
		return "не удаётся получить сертификат для адреса (шаг 1 из 3).", err
	}
	addresses, err := c.publicDNS(ctx, c.host())
	if err != nil || len(addresses) == 0 {
		if notFound := (*net.DNSError)(nil); err == nil || errors.As(err, &notFound) && notFound.IsNotFound {
			return "Tailscale ещё не опубликовал адрес в интернете (шаг 2 из 3).", err
		}
		return "не удаётся спросить у DNS-серверов, опубликован ли адрес (шаг 2 из 3).", err
	}
	transport := &http.Transport{DisableKeepAlives: true, DialContext: func(ctx context.Context, network, address string) (net.Conn, error) {
		_, port, err := net.SplitHostPort(address)
		if err != nil {
			return nil, err
		}
		var failure error
		for _, ip := range addresses {
			conn, err := c.dial(ctx, network, net.JoinHostPort(ip, port))
			if err == nil {
				return conn, nil
			}
			failure = errors.Join(failure, err)
		}
		return nil, failure
	}}
	request, err := http.NewRequestWithContext(ctx, http.MethodGet, c.address+"/api/tags", nil)
	if err != nil {
		return "адрес записан с ошибкой.", err
	}
	response, err := c.client(transport).Do(request)
	if err != nil {
		return "адрес опубликован, но соединение не доходит до компьютера (шаг 3 из 3).", fmt.Errorf("%v: %w", addresses, err)
	}
	response.Body.Close()
	// Без ключа наша программа отвечает именно так.
	if response.StatusCode != http.StatusUnauthorized {
		return "по адресу отвечает что-то другое (шаг 3 из 3).", fmt.Errorf("%v: %s", addresses, response.Status)
	}
	return "", nil
}

func askPublicDNS(ctx context.Context, host string) (addresses []string, err error) {
	for _, server := range []string{"1.1.1.1:53", "8.8.8.8:53", "9.9.9.9:53"} {
		resolver := &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, _ string) (net.Conn, error) {
			return (&net.Dialer{Timeout: 5 * time.Second}).DialContext(ctx, network, server)
		}}
		// Точка в конце: искать ровно это имя.
		if addresses, err = resolver.LookupHost(ctx, host+"."); err == nil {
			return addresses, nil
		}
	}
	return nil, err
}

// Журнал последнего запуска: проверка и сообщения Tailscale. Ключа телефона в нём нет.
func openJournal(dir string) (*log.Logger, func(), error) {
	file, err := os.Create(filepath.Join(dir, "log.txt"))
	if err != nil {
		return nil, nil, err
	}
	return log.New(file, "", log.LstdFlags), func() { file.Close() }, nil
}
