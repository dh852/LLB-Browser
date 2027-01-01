package main

import (
	"context"
	"encoding/json"
	"io"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
	"time"
)

func newAccess(t *testing.T) *access {
	t.Helper()
	a, err := openAccess(filepath.Join(t.TempDir(), "access.json"))
	if err != nil {
		t.Fatal(err)
	}
	return a
}

func door(t *testing.T, a *access, ollama http.HandlerFunc) *httptest.Server {
	t.Helper()
	back := httptest.NewServer(ollama)
	t.Cleanup(back.Close)
	target, _ := url.Parse(back.URL)
	front := httptest.NewServer(internetDoor(a, target, nil))
	t.Cleanup(front.Close)
	return front
}

func ask(t *testing.T, method, address, authorization, body string) (int, string) {
	t.Helper()
	r, _ := http.NewRequest(method, address, strings.NewReader(body))
	if authorization != "" {
		r.Header.Set("Authorization", authorization)
	}
	response, err := http.DefaultClient.Do(r)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	text, _ := io.ReadAll(response.Body)
	return response.StatusCode, string(text)
}

func TestOnlyTheKeyOpensAndOnlyTheModel(t *testing.T) {
	a := newAccess(t)
	reached := 0
	front := door(t, a, func(w http.ResponseWriter, r *http.Request) {
		reached++
		if r.Header.Get("Authorization") != "" {
			t.Error("the key went further than the door")
		}
		body, _ := io.ReadAll(r.Body)
		w.Write(append([]byte(r.URL.Path+" "), body...))
	})
	key := "Bearer " + a.data.Key
	for _, wrong := range []string{"", a.data.Key, "Bearer ", "Bearer x", key + "x", strings.ToLower(key)} {
		if code, text := ask(t, "GET", front.URL+"/api/tags", wrong, ""); code != 401 || text != "" {
			t.Errorf("%q got %d %q", wrong, code, text)
		}
	}
	for _, request := range [][2]string{
		{"DELETE", "/api/delete"}, {"POST", "/api/pull"}, {"POST", "/api/create"}, {"POST", "/api/tags"}, {"GET", "/"},
		{"POST", "/api/chat/../delete"}, {"POST", "/api//chat"}, {"POST", "/api/chat/"}, {"GET", "/pair"},
	} {
		if code, _ := ask(t, request[0], front.URL+request[1], key, ""); code != 403 {
			t.Errorf("%v got %d", request, code)
		}
	}
	if reached != 0 {
		t.Fatalf("%d refused requests reached Ollama", reached)
	}
	if code, text := ask(t, "POST", front.URL+"/api/chat", key, "привет"); code != 200 || text != "/api/chat привет" {
		t.Errorf("got %d %q", code, text)
	}
	if code, _ := ask(t, "POST", front.URL+"/api/chat", key, strings.Repeat("a", maxRequest+1)); code != 413 {
		t.Errorf("a huge request got %d", code)
	}
}

func TestAnswerComesPieceByPieceAndStopsWithThePhone(t *testing.T) {
	a := newAccess(t)
	stopped := make(chan struct{})
	front := door(t, a, func(w http.ResponseWriter, r *http.Request) {
		io.ReadAll(r.Body)
		w.Write([]byte("one\n"))
		w.(http.Flusher).Flush()
		<-r.Context().Done()
		close(stopped)
	})
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	r, _ := http.NewRequestWithContext(ctx, "POST", front.URL+"/api/chat", strings.NewReader("{}"))
	r.Header.Set("Authorization", "Bearer "+a.data.Key)
	response, err := http.DefaultClient.Do(r)
	if err != nil {
		t.Fatal(err)
	}
	defer response.Body.Close()
	piece := make([]byte, 4)
	if _, err := io.ReadFull(response.Body, piece); err != nil || string(piece) != "one\n" {
		t.Fatalf("%q %v", piece, err)
	}
	cancel()
	select {
	case <-stopped:
	case <-time.After(5 * time.Second):
		t.Fatal("the model keeps working for a phone that left")
	}
}

func TestOllamaIsOff(t *testing.T) {
	a := newAccess(t)
	target, _ := url.Parse("http://127.0.0.1:1")
	front := httptest.NewServer(internetDoor(a, target, nil))
	defer front.Close()
	if code, _ := ask(t, "GET", front.URL+"/api/tags", "Bearer "+a.data.Key, ""); code != 502 {
		t.Errorf("got %d", code)
	}
}

func pair(h http.Handler, phone, from, host string) (int, map[string]string) {
	r := httptest.NewRequest("GET", "http://"+host+"/pair", nil)
	r.RemoteAddr = from
	r.Header.Set("X-LLB-Phone", phone)
	w := httptest.NewRecorder()
	h.ServeHTTP(w, r)
	answer := map[string]string{}
	json.Unmarshal(w.Body.Bytes(), &answer)
	return w.Code, answer
}

func TestKeyGoesToOneInvitedPhone(t *testing.T) {
	const mine, other, home, pc = "phone-1234567890", "stranger-1234567", "192.168.0.7:5000", "192.168.0.5:11435"
	a := newAccess(t)
	d := &homeDoor{access: a}
	if code, _ := pair(d, mine, home, pc); code != 503 {
		t.Errorf("before the address is known: %d", code)
	}
	d.SetAddress("https://reader.example.ts.net")
	if code, _ := pair(d, mine, home, pc); code != 403 {
		t.Errorf("nobody was invited: %d", code)
	}
	a.InviteOnePhone()
	for _, bad := range [][3]string{{mine, "8.8.8.8:5000", pc}, {mine, home, "evil.example:11435"}, {"short", home, pc}} {
		if code, _ := pair(d, bad[0], bad[1], bad[2]); code != 404 {
			t.Errorf("%v got %d", bad, code)
		}
	}
	code, answer := pair(d, mine, home, pc)
	if code != 200 || answer["address"] != "https://reader.example.ts.net" || !a.Allows("Bearer "+answer["key"]) {
		t.Fatalf("%d %v", code, answer)
	}
	if code, _ := pair(d, other, home, pc); code != 403 {
		t.Errorf("a second phone got %d", code)
	}
	// После перезапуска компьютера всё помнится.
	again, err := openAccess(a.path)
	if err != nil {
		t.Fatal(err)
	}
	if key, isNew, _ := again.KeyFor(mine); key != answer["key"] || isNew {
		t.Error("the phone was forgotten")
	}
}

func TestStateFolderKeepsItsOwner(t *testing.T) {
	if strings.EqualFold(filepath.Base(newTunnel(t.TempDir(), t.Logf).server.Dir), "tailscale") {
		t.Fatal("в Windows такая папка требует прав администратора")
	}
}
