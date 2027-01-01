package main

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"os"
	"slices"
	"strings"
	"sync"
)

// Кому можно пользоваться ИИ через интернет. Хранится в файле рядом с программой.
type access struct {
	path string
	mu   sync.Mutex
	data struct {
		Key    string   `json:"key"`
		Phones []string `json:"phones"`
		// Следующий новый телефон в домашней сети получит ключ.
		Invite bool `json:"invite"`
	}
}

func openAccess(path string) (*access, error) {
	a := &access{path: path}
	text, err := os.ReadFile(path)
	if errors.Is(err, os.ErrNotExist) {
		a.data.Key = rand.Text() + rand.Text()
		return a, a.save()
	}
	if err != nil {
		return nil, err
	}
	if err := json.Unmarshal(text, &a.data); err != nil {
		return nil, err
	}
	if a.data.Key == "" {
		return nil, errors.New("в файле " + path + " нет ключа")
	}
	return a, nil
}

func (a *access) InviteOnePhone() error {
	a.mu.Lock()
	defer a.mu.Unlock()
	a.data.Invite = true
	return a.save()
}

// KeyFor выдаёт ключ знакомому телефону или одному новому, если его ждут.
func (a *access) KeyFor(phone string) (key string, isNew bool, err error) {
	a.mu.Lock()
	defer a.mu.Unlock()
	if slices.Contains(a.data.Phones, phone) {
		return a.data.Key, false, nil
	}
	if !a.data.Invite {
		return "", false, nil
	}
	a.data.Phones = append(a.data.Phones, phone)
	a.data.Invite = false
	return a.data.Key, true, a.save()
}

// Allows проверяет заголовок Authorization.
func (a *access) Allows(header string) bool {
	key, ok := strings.CutPrefix(header, "Bearer ")
	return ok && subtle.ConstantTimeCompare([]byte(key), []byte(a.data.Key)) == 1
}

func (a *access) save() error {
	text, err := json.MarshalIndent(&a.data, "", "  ")
	if err != nil {
		return err
	}
	// Через временный файл: если свет пропадёт посреди записи, старый ключ уцелеет.
	if err := os.WriteFile(a.path+".new", text, 0o600); err != nil {
		return err
	}
	return os.Rename(a.path+".new", a.path)
}
