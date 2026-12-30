package main

import (
	"context"
	"errors"
	"fmt"
	"net"
	"path/filepath"
	"time"

	"tailscale.com/client/local"
	"tailscale.com/ipn"
	"tailscale.com/ipn/ipnstate"
	"tailscale.com/tailcfg/nodecap"
	"tailscale.com/tsnet"
)

// Постоянный адрес этого компьютера в интернете.
type tunnel struct{ server *tsnet.Server }

// Папка с входом в Tailscale. Её нельзя называть просто tailscale: в Windows библиотека меняет владельца папки
// с таким именем, а на диске D у обычного пользователя нет на это прав («Access is denied»).
const stateFolder = "tunnel"

func newTunnel(dir string, logf func(string, ...any)) *tunnel {
	return &tunnel{&tsnet.Server{
		Dir:      filepath.Join(dir, stateFolder),
		Hostname: "reader",
		UserLogf: logf,
		Logf:     logf,
	}}
}

func (t *tunnel) Close() { t.server.Close() }

// Up подключается к Tailscale и возвращает адрес. Если человеку нужно что-то разрешить на сайте, вызывает ask.
func (t *tunnel) Up(ctx context.Context, ask func(what, link string)) (string, error) {
	client, err := t.server.LocalClient()
	if err != nil {
		return "", err
	}
	if err := waitForLogin(ctx, client, ask); err != nil {
		return "", err
	}
	return waitForFunnel(ctx, client, ask)
}

func waitForLogin(ctx context.Context, client *local.Client, ask func(what, link string)) error {
	watcher, err := client.WatchIPNBus(ctx, ipn.NotifyInitialState)
	if err != nil {
		return err
	}
	defer watcher.Close()
	asked := false
	for {
		n, err := watcher.Next()
		if err != nil {
			return err
		}
		if n.ErrMessage != nil {
			return errors.New(*n.ErrMessage)
		}
		if n.BrowseToURL != nil && *n.BrowseToURL != "" && !asked {
			asked = true
			ask("Шаг 1 из 2. В браузере войдите в Tailscale, например через Google, и нажмите Connect.", *n.BrowseToURL)
		}
		if n.State != nil && *n.State == ipn.Running {
			return nil
		}
	}
}

func waitForFunnel(ctx context.Context, client *local.Client, ask func(what, link string)) (string, error) {
	asked, failures := false, 0
	for {
		status, err := client.StatusWithoutPeers(ctx)
		if err != nil {
			return "", err
		}
		if canFunnel(status) {
			return "https://" + status.CertDomains[0], nil
		}
		if !asked {
			// Разрешение, данное раньше, может прийти от Tailscale чуть позже самого подключения.
			answer, err := client.QueryFeature(ctx, "funnel")
			if err != nil {
				if failures++; failures == 10 {
					return "", fmt.Errorf("не удалось спросить у Tailscale разрешение: %w", err)
				}
			} else if !answer.Complete && answer.URL != "" {
				asked = true
				ask("Шаг 2 из 2. В браузере разрешите Funnel: это и есть адрес компьютера в интернете.", answer.URL)
			}
		}
		select {
		case <-ctx.Done():
			return "", ctx.Err()
		case <-time.After(3 * time.Second):
		}
	}
}

func canFunnel(status *ipnstate.Status) bool {
	return status.Self != nil && status.Self.HasCap(nodecap.HTTPS) && status.Self.HasCap(nodecap.Funnel) && len(status.CertDomains) > 0
}

// Listen принимает соединения только из интернета. Шифрование заканчивается здесь: Tailscale не видит, что внутри.
func (t *tunnel) Listen() (net.Listener, error) {
	return t.server.ListenFunnel("tcp", ":443", tsnet.FunnelOnly())
}

// Certificate получает сертификат для адреса или берёт сохранённый. В первый раз это занимает до пары минут.
func (t *tunnel) Certificate(ctx context.Context) error {
	client, err := t.server.LocalClient()
	if err != nil {
		return err
	}
	domains := t.server.CertDomains()
	if len(domains) == 0 {
		return errors.New("Tailscale не назвал адрес")
	}
	_, _, err = client.CertPair(ctx, domains[0])
	return err
}
