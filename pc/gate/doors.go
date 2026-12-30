package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"log"
	"net"
	"net/http"
	"net/http/httputil"
	"net/netip"
	"net/url"
	"strings"
	"sync/atomic"
	"time"
)

const (
	maxRequest  = 1 << 20
	maxParallel = 8
)

// Вход из интернета. Без ключа не отвечает ничего полезного, с ключом пускает только к голосу и к двум адресам Ollama:
// остальные умеют удалять и скачивать модели.
func internetDoor(access *access, ollama *url.URL, voices voices) http.Handler {
	proxy := &httputil.ReverseProxy{
		Rewrite: func(r *httputil.ProxyRequest) {
			r.SetURL(ollama)
			r.Out.Header = http.Header{"Content-Type": {"application/json"}}
		},
		FlushInterval: -1, // Ответ идёт по кусочкам, как пишет модель.
		ErrorHandler: func(w http.ResponseWriter, _ *http.Request, _ error) {
			w.WriteHeader(http.StatusBadGateway)
		},
		ErrorLog: log.New(quiet{}, "", 0),
	}
	places := make(chan struct{}, maxParallel)
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if !access.Allows(r.Header.Get("Authorization")) {
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		switch r.Method + " " + r.URL.Path {
		case "GET /api/tags", "POST /api/chat", "GET " + englishPath, "POST " + englishPath, "GET " + worldPath, "POST " + worldPath:
		default:
			w.WriteHeader(http.StatusForbidden)
			return
		}
		select {
		case places <- struct{}{}:
			defer func() { <-places }()
		default:
			w.WriteHeader(http.StatusTooManyRequests)
			return
		}
		if voice, ok := voices[r.URL.Path]; ok || strings.HasPrefix(r.URL.Path, englishPath) {
			voice.ServeHTTP(w, r)
			return
		}
		// Срок нужен только на приём вопроса: ответ модели может идти минутами.
		connection := http.NewResponseController(w)
		connection.SetReadDeadline(time.Now().Add(time.Minute))
		body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, maxRequest))
		connection.SetReadDeadline(time.Time{})
		if err != nil {
			if tooBig := (*http.MaxBytesError)(nil); errors.As(err, &tooBig) {
				w.WriteHeader(http.StatusRequestEntityTooLarge)
			} else {
				w.WriteHeader(http.StatusBadRequest)
			}
			return
		}
		r.Body = io.NopCloser(bytes.NewReader(body))
		r.ContentLength = int64(len(body))
		proxy.ServeHTTP(w, r)
	})
}

// Вход из домашней сети. Только здесь телефон получает адрес и ключ.
type homeDoor struct {
	access  *access // Нет, пока доступ вне дома не настроен.
	voices  voices
	address atomic.Pointer[string]
}

func (d *homeDoor) SetAddress(address string) { d.address.Store(&address) }

func (d *homeDoor) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	// Сайт, открытый в браузере дома, не может ни послать этот заголовок, ни обратиться сюда по имени вместо чисел.
	phone := r.Header.Get("X-LLB-Phone")
	if len(phone) < 16 || len(phone) > 64 || !isHomeAddress(r.RemoteAddr) || !isHomeAddress(r.Host) {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	if voice, ok := d.voices[r.URL.Path]; ok {
		voice.ServeHTTP(w, r)
		return
	}
	if r.Method != http.MethodGet || r.URL.Path != "/pair" || d.access == nil {
		w.WriteHeader(http.StatusNotFound)
		return
	}
	address := d.address.Load()
	if address == nil {
		w.WriteHeader(http.StatusServiceUnavailable)
		return
	}
	key, isNew, err := d.access.KeyFor(phone)
	if err != nil {
		w.WriteHeader(http.StatusInternalServerError)
		return
	}
	if key == "" {
		w.WriteHeader(http.StatusForbidden)
		return
	}
	if isNew {
		fmt.Println("Вне дома: телефон получил ключ. Больше никому он не выдаётся.")
	}
	w.Header().Set("Content-Type", "application/json")
	json.NewEncoder(w).Encode(map[string]string{"address": *address, "key": key})
}

func isHomeAddress(hostPort string) bool {
	host, _, err := net.SplitHostPort(hostPort)
	if err != nil {
		return false
	}
	ip, err := netip.ParseAddr(host)
	ip = ip.Unmap()
	return err == nil && (ip.IsPrivate() || ip.IsLoopback() || ip.IsLinkLocalUnicast())
}
