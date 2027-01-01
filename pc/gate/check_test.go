package main

import (
	"context"
	"errors"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestCheckNamesTheBrokenStep(t *testing.T) {
	status := http.StatusUnauthorized
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if r.Host != "example.com" {
			t.Errorf("host %q", r.Host)
		}
		w.WriteHeader(status)
	}))
	defer server.Close()
	fresh := func() *check {
		c := newCheck("https://example.com", func(context.Context) error { return nil }, log.New(io.Discard, "", 0))
		c.publicDNS = func(context.Context, string) ([]string, error) { return []string{"192.0.2.1"}, nil }
		c.homeDNS = c.publicDNS
		c.dial = func(ctx context.Context, network, address string) (net.Conn, error) {
			if address != "192.0.2.1:443" {
				t.Errorf("dial %q", address)
			}
			return net.Dial(network, server.Listener.Addr().String())
		}
		c.client = func(tr *http.Transport) *http.Client {
			tr.TLSClientConfig = server.Client().Transport.(*http.Transport).TLSClientConfig
			return &http.Client{Transport: tr}
		}
		c.pause = time.Millisecond
		return c
	}
	broken := errors.New("broken")
	for name, test := range map[string]struct {
		spoil func(*check)
		want  string
	}{
		"works":       {func(*check) {}, ""},
		"certificate": {func(c *check) { c.certificate = func(context.Context) error { return broken } }, "шаг 1"},
		"unpublished": {func(c *check) {
			c.publicDNS = func(context.Context, string) ([]string, error) { return nil, &net.DNSError{IsNotFound: true} }
		}, "не опубликовал"},
		"no dns": {func(c *check) { c.publicDNS = func(context.Context, string) ([]string, error) { return nil, broken } }, "спросить"},
		"no way": {func(c *check) {
			c.dial = func(context.Context, string, string) (net.Conn, error) { return nil, broken }
		}, "шаг 3"},
	} {
		c := fresh()
		test.spoil(c)
		reason, _ := c.once(context.Background())
		if (test.want == "") != (reason == "") || !strings.Contains(reason, test.want) {
			t.Errorf("%s: %q", name, reason)
		}
	}
	status = http.StatusOK
	if reason, _ := fresh().once(context.Background()); !strings.Contains(reason, "другое") {
		t.Errorf("стороннее: %q", reason)
	}
	status = http.StatusUnauthorized

	// Причина звучит один раз, а потом приходит успех. Незнание домашнего DNS ему не мешает.
	c, tries, said := fresh(), 0, []string{}
	c.certificate = func(context.Context) error {
		if tries++; tries < 20 {
			return broken
		}
		return nil
	}
	c.homeDNS = func(context.Context, string) ([]string, error) { return nil, broken }
	c.say = func(text string) { said = append(said, text) }
	c.Run(context.Background())
	if len(said) != 3 || !strings.Contains(said[0], "шаг 1") || !strings.Contains(said[1], "проверено") {
		t.Errorf("%q", said)
	}
}
