package main

import (
	"bufio"
	"errors"
	"fmt"
	"os"
	"regexp"
	"sort"
	"strconv"
	"strings"
	"unicode"

	"golang.org/x/text/unicode/norm"
)

// Превращает английский текст в звуки, которые читает Kokoro. Сам движок молча пропускает слова, которых нет
// в его словаре. Правила те же, что в приложении: Pronunciation.kt и LetterSounds.kt.
type pronouncer struct {
	words   map[string]string
	letters *letterSounds
}

var errNotEnglish = errors.New("это не английский текст")

// Первым идёт файл с формами слов: словарь голоса важнее и заменяет совпадения.
func newPronouncer(letters string, dictionaries ...string) (*pronouncer, error) {
	data, err := os.ReadFile(letters)
	if err != nil {
		return nil, err
	}
	p := &pronouncer{words: make(map[string]string, 300_000)}
	if p.letters, err = readLetterSounds(data); err != nil {
		return nil, err
	}
	for _, path := range dictionaries {
		if err := p.add(path); err != nil {
			return nil, err
		}
	}
	return p, nil
}

func (p *pronouncer) add(path string) error {
	file, err := os.Open(path)
	if err != nil {
		return err
	}
	defer file.Close()
	lines := bufio.NewScanner(file)
	for lines.Scan() {
		if word, sounds, ok := strings.Cut(lines.Text(), " "); ok {
			p.words[strings.ToLower(word)] = strings.ReplaceAll(sounds, " ", "")
		}
	}
	return lines.Err()
}

var (
	pieces = regexp.MustCompile(`\d+|[\pL']*\pL[\pL']*|[.,!?;:—…]`)
	hump   = regexp.MustCompile(`(\p{Ll})(\p{Lu})`)
)

func (p *pronouncer) Sounds(text string) (string, error) {
	var out strings.Builder
	spoken := false
	for _, piece := range pieces.FindAllString(readable(text), -1) {
		first := []rune(piece)[0]
		if !unicode.IsLetter(first) && !unicode.IsDigit(first) && first != '\'' {
			out.WriteString(piece)
			continue
		}
		sounds := ""
		if unicode.IsDigit(first) {
			var err error
			if sounds, err = p.Sounds(strings.Join(digits(piece), " ")); err != nil {
				return "", err
			}
		} else {
			parts, ok := p.split(piece)
			if !ok {
				return "", errNotEnglish
			}
			for i, part := range parts {
				// В одном слове одно главное ударение: YouTube, werewolf.
				if i > 0 {
					part = strings.ReplaceAll(part, "ˈ", "ˌ")
				}
				sounds += part
			}
		}
		if sounds == "" {
			continue
		}
		if out.Len() > 0 {
			out.WriteByte(' ')
		}
		out.WriteString(sounds)
		spoken = true
	}
	if !spoken {
		return "", errNotEnglish
	}
	return out.String(), nil
}

// Звуки частей одного слова.
func (p *pronouncer) split(raw string) ([]string, bool) {
	const shortest = 4
	word := strings.Trim(raw, "'")
	lower := strings.ToLower(word)
	if word == "" {
		return nil, true
	}
	known, isKnown := p.words[lower]
	if len(word) == 1 {
		if lower == "a" && isKnown {
			return []string{known}, true
		}
		letter, ok := letterNames[lower[0]]
		return []string{letter}, ok
	}
	if isKnown {
		return []string{known}, true
	}
	if name, ok := names[lower]; ok {
		return []string{name}, true
	}
	if strings.HasSuffix(lower, "'s") {
		parts, ok := p.split(word[:len(word)-2])
		if ok && len(parts) > 0 {
			parts = append([]string(nil), parts...)
			parts[len(parts)-1] += possessive(parts[len(parts)-1])
		}
		return parts, ok
	}
	halves := strings.FieldsFunc(hump.ReplaceAllString(word, "$1'$2"), func(r rune) bool { return r == '\'' })
	if len(halves) > 1 {
		var all []string
		for _, half := range halves {
			parts, ok := p.split(half)
			if !ok {
				return nil, false
			}
			all = append(all, parts...)
		}
		return all, true
	}
	// HTC, но не XADEN: это имя, которое выкрикнули.
	if word == strings.ToUpper(word) && (len(word) <= 3 || !strings.ContainsAny(lower, "aeiouy")) {
		var all []string
		for i := range len(lower) {
			letter, ok := letterNames[lower[i]]
			if !ok {
				return nil, false
			}
			all = append(all, letter)
		}
		return all, true
	}
	for i := shortest; i <= len(lower)-shortest; i++ {
		left, leftKnown := p.words[lower[:i]]
		right, rightKnown := p.words[lower[i:]]
		if leftKnown && rightKnown {
			return []string{left, right}, true
		}
	}
	sounds := p.letters.Read(lower)
	return []string{sounds}, sounds != ""
}

func possessive(sounds string) string {
	last := []rune(sounds)
	switch last[len(last)-1] {
	case 's', 'z', 'ʃ', 'ʒ', 'ʧ', 'ʤ':
		return "ᵻz"
	case 'p', 't', 'k', 'f', 'θ':
		return "s"
	}
	return "z"
}

var letterNames = map[byte]string{
	'a': "ˈA", 'b': "bˈi", 'c': "sˈi", 'd': "dˈi", 'e': "ˈi", 'f': "ˈɛf", 'g': "ʤˈi", 'h': "ˈAʧ", 'i': "ˈI",
	'j': "ʤˈA", 'k': "kˈA", 'l': "ˈɛl", 'm': "ˈɛm", 'n': "ˈɛn", 'o': "ˈO", 'p': "pˈi", 'q': "kjˈu", 'r': "ˈɑɹ",
	's': "ˈɛs", 't': "tˈi", 'u': "jˈu", 'v': "vˈi", 'w': "dˈʌbᵊlju", 'x': "ˈɛks", 'y': "wˈI", 'z': "zˈi",
}

// Известные имена, которые читаются не по обычным правилам.
var names = map[string]string{
	"hermione": "həɹmˈIəni", "naruto": "nɑɹˈutO", "sasuke": "sˈɑskA", "daenerys": "dənˈɛɹɪs", "xiaomi": "ʃˈWmi",
	"huawei": "wˈɑwˌA", "wattpad": "wˈɑtpˌæd", "tiktok": "tˈɪktˌɑk",
}

// Записывает словами то, что в книгах пишут знаками и цифрами, и убирает значки над буквами: Chloé, naïve.
func readable(text string) string {
	var plain strings.Builder
	for _, r := range norm.NFD.String(strings.NewReplacer(
		"’", "'", "‘", "'", "...", "…", "--", "—", " – ", " — ", " - ", " — ",
		"ß", "ss", "æ", "ae", "œ", "oe", "ø", "o", "ł", "l", "đ", "d", "ð", "th", "þ", "th", "ı", "i",
	).Replace(text)) {
		if !unicode.Is(unicode.Mn, r) {
			plain.WriteRune(r)
		}
	}
	text = plain.String()
	for _, rule := range rules {
		text = rule.find.ReplaceAllStringFunc(text, func(found string) string {
			return rule.say(rule.find.FindStringSubmatch(found))
		})
	}
	return text
}

var titles = map[string]string{"mr": "Mister", "mrs": "Missus", "ms": "Miz", "dr": "Doctor", "prof": "Professor", "vs": "versus"}

// Порядок важен: деньги раньше дробей, а дроби и время раньше простых чисел.
var rules = []struct {
	find *regexp.Regexp
	say  func(m []string) string
}{
	{regexp.MustCompile(`(?i)\b(mr|mrs|ms|dr|prof|vs)\.`), func(m []string) string { return titles[strings.ToLower(m[1])] }},
	{regexp.MustCompile(`([$£€])(\d+(?:,\d{3})*)(?:\.(\d\d))?(?: (hundred|thousand|million|billion))?`), func(m []string) string {
		names := map[string][2]string{"$": {"dollar", "cent"}, "£": {"pound", "penny"}, "€": {"euro", "cent"}}[m[1]]
		amount := strings.Join(digits(m[2]), " ")
		if m[4] != "" {
			return amount + " " + m[4] + " " + names[0] + "s"
		}
		if amount += " " + names[0]; m[2] != "1" {
			amount += "s"
		}
		if m[3] != "" && m[3] != "00" {
			amount += " " + strings.Join(digits(m[3]), " ")
		}
		return amount
	}},
	{regexp.MustCompile(`\b(\d{1,2}):(\d\d)\b`), func(m []string) string {
		hour := strings.Join(digits(m[1]), " ")
		switch {
		case m[2] == "00":
			return hour
		case m[2][0] == '0':
			return hour + " oh " + strings.Join(digits(m[2]), " ")
		}
		return hour + " " + strings.Join(digits(m[2]), " ")
	}},
	{regexp.MustCompile(`(?i)\b(\d+(?:,\d{3})*)(?:st|nd|rd|th)\b`), func(m []string) string { return ordinal(digits(m[1])) }},
	{regexp.MustCompile(`\b(1[1-9]\d\d|20[1-9]\d)('?s)?\b`), func(m []string) string {
		if m[2] == "" {
			return year(m[1])
		}
		return plural(year(m[1]))
	}},
	{regexp.MustCompile(`\b(\d+)'?s\b`), func(m []string) string { return plural(strings.Join(digits(m[1]), " ")) }},
	{regexp.MustCompile(`\b(\d+(?:,\d{3})*)\.(\d+)\b`), func(m []string) string {
		said := strings.Join(digits(m[1]), " ") + " point"
		for _, digit := range m[2] {
			said += " " + ones[digit-'0']
		}
		return said
	}},
	{regexp.MustCompile(`\d+(?:,\d{3})+\b`), func(m []string) string { return strings.Join(digits(m[0]), " ") }},
	{regexp.MustCompile(`%`), func([]string) string { return " percent" }},
	{regexp.MustCompile(`&`), func([]string) string { return " and " }},
}

var (
	ones = strings.Fields("zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen")
	tens = strings.Fields("twenty thirty forty fifty sixty seventy eighty ninety")
)

// Слишком длинное число читается по цифрам, как номер.
func digits(text string) []string {
	text = strings.ReplaceAll(text, ",", "")
	if n, err := strconv.Atoi(text); err == nil && n < 1_000_000_000 {
		return number(n)
	}
	var all []string
	for _, digit := range text {
		all = append(all, ones[digit-'0'])
	}
	return all
}

func number(n int) []string {
	rest := func(words []string, n int) []string {
		if n == 0 {
			return words
		}
		return append(words, number(n)...)
	}
	switch {
	case n < 20:
		return []string{ones[n]}
	case n < 100:
		return rest([]string{tens[n/10-2]}, n%10)
	case n < 1000:
		return rest([]string{ones[n/100], "hundred"}, n%100)
	case n < 1_000_000:
		return rest(append(number(n/1000), "thousand"), n%1000)
	}
	return rest(append(number(n/1_000_000), "million"), n%1_000_000)
}

func year(text string) string {
	n, _ := strconv.Atoi(text)
	first, second := strings.Join(number(n/100), " "), n%100
	switch {
	case second == 0:
		return first + " hundred"
	case second < 10:
		return first + " oh " + ones[second]
	}
	return first + " " + strings.Join(number(second), " ")
}

func ordinal(words []string) string {
	last := words[len(words)-1]
	special := map[string]string{
		"one": "first", "two": "second", "three": "third", "five": "fifth", "eight": "eighth", "nine": "ninth", "twelve": "twelfth",
	}
	switch {
	case special[last] != "":
		last = special[last]
	case strings.HasSuffix(last, "y"):
		last = strings.TrimSuffix(last, "y") + "ieth"
	default:
		last += "th"
	}
	return strings.Join(append(words[:len(words)-1:len(words)-1], last), " ")
}

// Восьмидесятые: eighties.
func plural(words string) string {
	switch {
	case strings.HasSuffix(words, "y"):
		return strings.TrimSuffix(words, "y") + "ies"
	case strings.HasSuffix(words, "x"):
		return words + "es"
	}
	return words + "s"
}

// Угадывает чтение по буквам. Таблицу собирает tools/build-g2p.js, там же описан её формат.
type letterSounds struct {
	units         []string
	byLetter      map[byte][]uint64
	keys          []uint64
	prices, backs []byte
}

const (
	unitBits    = 10
	unitHistory = 1<<(5*unitBits) - 1
)

func readLetterSounds(data []byte) (l *letterSounds, err error) {
	defer func() {
		if recover() != nil {
			l, err = nil, errors.New("таблица букв повреждена")
		}
	}()
	size := int(data[0])<<8 | int(data[1])
	l = &letterSounds{units: strings.Split(string(data[2:2+size]), "\n"), byLetter: map[byte][]uint64{}}
	for i, unit := range l.units {
		if i >= 3 {
			l.byLetter[unit[0]] = append(l.byLetter[unit[0]], uint64(i))
		}
	}
	data = data[2+size:]
	count := int(data[0])<<24 | int(data[1])<<16 | int(data[2])<<8 | int(data[3])
	data = data[4:]
	l.keys = make([]uint64, count)
	last := uint64(0)
	for i := range l.keys {
		for shift := 0; ; shift += 7 {
			b := data[0]
			data = data[1:]
			last += uint64(b&127) << shift
			if b&128 == 0 {
				break
			}
		}
		l.keys[i] = last
	}
	l.prices, l.backs = data[:count], data[count:2*count]
	return l, nil
}

func (l *letterSounds) Read(word string) string {
	type path struct {
		sounds string
		last   uint64
		price  int
	}
	paths := []path{{last: 1}}
	for i := range len(word) {
		units := l.byLetter[word[i]]
		if word[i] < 'a' || word[i] > 'z' {
			return ""
		}
		next := map[uint64]path{}
		for _, p := range paths {
			for _, unit := range units {
				price := p.price + l.price(p.last, unit)
				state := (p.last<<unitBits | unit) & unitHistory
				if old, ok := next[state]; !ok || old.price > price {
					next[state] = path{p.sounds + strings.ReplaceAll(l.units[unit][2:], " ", ""), state, price}
				}
			}
		}
		paths = paths[:0]
		for _, p := range next {
			paths = append(paths, p)
		}
		sort.Slice(paths, func(a, b int) bool {
			return paths[a].price < paths[b].price || paths[a].price == paths[b].price && paths[a].last < paths[b].last
		})
		paths = paths[:min(len(paths), 24)]
	}
	best, price := "", 1<<30
	for _, p := range paths {
		if now := p.price + l.price(p.last, 2); now < price {
			best, price = p.sounds, now
		}
	}
	return stressed(best)
}

// Насколько неожиданна такая буква после предыдущих. Если их сочетание не встречалось, смотрит на более короткое.
func (l *letterSounds) price(previous, unit uint64) int {
	total := 0
	for {
		if at, ok := l.find(previous<<unitBits | unit); ok && l.prices[at] != 255 {
			return total + int(l.prices[at])
		}
		if previous == 0 {
			return total + 128
		}
		if at, ok := l.find(previous); ok {
			total += int(l.backs[at])
		}
		length := 0
		for rest := previous; rest > 0; rest >>= unitBits {
			length++
		}
		previous &= 1<<(unitBits*(length-1)) - 1
	}
}

func (l *letterSounds) find(key uint64) (int, bool) {
	at := sort.Search(len(l.keys), func(i int) bool { return l.keys[i] >= key })
	return at, at < len(l.keys) && l.keys[at] == key
}

func stressed(sounds string) string {
	if strings.Contains(sounds, "ˈ") {
		return sounds
	}
	if strings.Contains(sounds, "ˌ") {
		return strings.Replace(sounds, "ˌ", "ˈ", 1)
	}
	if at := strings.IndexAny(sounds, "aeiouæɑɔəɛɜɪʊʌᵻAIOWY"); at >= 0 {
		return fmt.Sprint(sounds[:at], "ˈ", sounds[at:])
	}
	return sounds
}
