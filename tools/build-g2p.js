// Собирает assets/voice/letters.bin: как читать английские слова, которых нет в словаре голоса.
// Учится на самом словаре. Каждой букве ставится в пару её звук (или его отсутствие, или два), а потом
// считается, какие пары идут друг за другом. Запуск: node tools/build-g2p.js lexicon-us-en.txt [--check]
const fs = require('fs')
const path = require('path')
const ORDER = 6
const MIN_COUNT = [0, 1, 1, 1, 2, 2, 2]
const MAX_SOUNDS = 2
const STRESS = 'ˈˌ'

/** Ударение едино со звуком, перед которым стоит. */
function soundsOf(text) {
  const out = []
  let stress = ''
  for (const s of text.split(' ')) {
    if (STRESS.includes(s)) stress = s
    else { out.push(stress + s); stress = '' }
  }
  return out
}

function read(file) {
  const words = []
  for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
    const [word, ...sounds] = line.trim().split(' ')
    if (!/^[a-z]{2,}$/.test(word) || !sounds.length) continue
    const s = soundsOf(sounds.join(' '))
    if (s.length <= word.length * MAX_SOUNDS) words.push([word, s])
  }
  return words
}

/** Лучшее распределение звуков по буквам при известных вероятностях пар. */
function align([word, sounds], score) {
  const n = word.length, m = sounds.length
  const best = Array.from({ length: n + 1 }, () => new Float64Array(m + 1).fill(-Infinity))
  const from = Array.from({ length: n + 1 }, () => new Int8Array(m + 1))
  best[0][0] = 0
  for (let i = 0; i < n; i++) for (let j = 0; j <= m; j++) {
    if (best[i][j] === -Infinity) continue
    for (let k = 0; k <= MAX_SOUNDS && j + k <= m; k++) {
      const value = best[i][j] + score(word[i], sounds.slice(j, j + k).join(' '))
      if (value > best[i + 1][j + k]) { best[i + 1][j + k] = value; from[i + 1][j + k] = k }
    }
  }
  if (best[n][m] === -Infinity) return null
  const pairs = []
  for (let i = n, j = m; i > 0; i--) {
    const k = from[i][j]
    pairs.push(word[i - 1] + '=' + sounds.slice(j - k, j).join(' '))
    j -= k
  }
  return pairs.reverse()
}

function alignAll(words) {
  // Гласная буква чаще всего звучит гласной, согласная согласной: с этого начинается подсчёт.
  const vowel = s => /[aeiouyæɑɔəɛɜɪʊʌᵊᵻAIOWY]/.test(s)
  let score = (letter, sound) => {
    if (!sound) return -3
    const parts = sound.split(' ')
    return (parts.length > 1 ? -5 : -1) - parts.filter(s => vowel(s) !== /[aeiouy]/.test(letter)).length * 4
  }
  let result
  for (let round = 0; round < 6; round++) {
    const counts = new Map(), totals = new Map()
    result = words.map(w => align(w, score))
    for (const pairs of result) for (const p of pairs || []) {
      counts.set(p, (counts.get(p) || 0) + 1)
      totals.set(p[0], (totals.get(p[0]) || 0) + 1)
    }
    score = (letter, sound) => Math.log(((counts.get(letter + '=' + sound) || 0) + 0.001) / (totals.get(letter) + 1))
  }
  return result
}

/** Модель Кнезера — Нея: сколько раз пара встречалась после предыдущих, с откатом к более короткому началу. */
function train(aligned) {
  const uses = new Map()
  for (const pairs of aligned) for (const p of pairs || []) uses.set(p, (uses.get(p) || 0) + 1)
  // Случайные пары, например из сокращений, только мешают.
  const units = ['', '^', '$', ...[...uses].filter(([, c]) => c >= 8).map(([p]) => p).sort()]
  const ids = new Map(units.map((u, i) => [u, i]))
  const lines = aligned.filter(p => p && p.every(x => ids.has(x))).map(p => [1, ...p.map(x => ids.get(x)), 2])
  let counts = new Map()
  for (const line of lines) for (let i = 1; i < line.length; i++) {
    const key = line.slice(Math.max(0, i - ORDER + 1), i + 1).join(',')
    counts.set(key, (counts.get(key) || 0) + 1)
  }
  const orders = []
  for (let n = ORDER; n >= 1; n--) {
    orders[n] = new Map([...counts].filter(([k]) => k.split(',').length === n))
    const lower = new Map([...counts].filter(([k]) => k.split(',').length < n))
    // Для коротких начал важно, в скольких разных окружениях пара встречалась, а не сколько раз.
    for (const k of orders[n].keys()) {
      const short = k.slice(k.indexOf(',') + 1)
      if (n > 1) lower.set(short, (lower.get(short) || 0) + 1)
    }
    counts = lower
  }
  const prob = new Map(), back = new Map()
  for (let n = 1; n <= ORDER; n++) {
    const D = n === 1 ? 0 : 0.8
    const total = new Map(), kept = new Map()
    const context = k => k.includes(',') ? k.slice(0, k.lastIndexOf(',')) : ''
    for (const [k, c] of orders[n]) {
      const h = context(k)
      total.set(h, (total.get(h) || 0) + c)
      if (c >= MIN_COUNT[n]) kept.set(h, (kept.get(h) || 0) + c - D)
    }
    for (const [h, t] of total) if (n > 1 && kept.has(h)) back.set(h, Math.max(1e-6, 1 - kept.get(h) / t))
    for (const [k, c] of orders[n]) {
      if (c < MIN_COUNT[n]) continue
      const h = context(k)
      let p = (c - D) / total.get(h)
      if (n > 1) p += back.get(h) * lowerProb(k.slice(k.indexOf(',') + 1))
      prob.set(k, p)
    }
  }
  function lowerProb(k) {
    if (prob.has(k)) return prob.get(k)
    if (!k.includes(',')) return 1e-7
    return (back.get(k.slice(0, k.lastIndexOf(','))) ?? 1) * lowerProb(k.slice(k.indexOf(',') + 1))
  }
  return { units, prob, back }
}

/**
 * Файл: число пар и их запись, затем все цепочки по возрастанию номера, по 10 бит на пару. У цепочки два байта:
 * вероятность последней пары и цена отката, оба как -8 * ln, не больше 255.
 */
function write(model, file) {
  if (model.units.length >= 1024) throw Error('пар больше 1023')
  const keys = new Set([...model.prob.keys(), ...model.back.keys()])
  const rows = [...keys].map(k => [k.split(',').reduce((a, x) => a * 1024n + BigInt(x), 0n), k]).sort((a, b) => a[0] < b[0] ? -1 : 1)
  const q = p => p === undefined ? 255 : Math.min(255, Math.round(-8 * Math.log(p)))
  const head = Buffer.from(model.units.join('\n'), 'utf8')
  const out = [head.length >> 8, head.length & 255, ...head]
  for (let i = 3; i >= 0; i--) out.push((rows.length >> (8 * i)) & 255)
  // Отдельно номера (разница с предыдущим, по 7 бит), отдельно числа: так файл лучше сжимается.
  let last = 0n
  for (const [key] of rows) {
    let step = key - last
    last = key
    while (step > 127n) { out.push(Number(step & 127n) | 128); step >>= 7n }
    out.push(Number(step))
  }
  for (const [, k] of rows) out.push(q(model.prob.get(k)))
  for (const [, k] of rows) out.push(model.back.has(k) ? q(model.back.get(k)) : 0)
  fs.writeFileSync(file, Buffer.from(out))
  return rows.length
}

/** Чтение по буквам, так же, как в LetterSounds.kt. */
function reader({ units, prob, back }) {
  const byLetter = {}
  units.forEach((u, i) => { if (i > 2) (byLetter[u[0]] ||= []).push(i) })
  const cost = (history, unit) => {
    let price = 0
    for (let h = history; ; h = h.slice(1)) {
      const k = [...h, unit].join(',')
      if (prob.has(k)) return price - Math.log(prob.get(k))
      if (!h.length) return price + 16
      if (back.has(h.join(','))) price -= Math.log(back.get(h.join(',')))
    }
  }
  return word => {
    let beam = [{ path: [1], price: 0 }]
    for (const letter of [...word, '$']) {
      const next = new Map()
      for (const { path, price } of beam) for (const unit of letter === '$' ? [2] : byLetter[letter] || []) {
        const p = [...path, unit], value = price + cost(path.slice(-ORDER + 1), unit), state = p.slice(-ORDER + 1).join(',')
        if (!(next.get(state)?.price <= value)) next.set(state, { path: p, price: value })
      }
      beam = [...next.values()].sort((a, b) => a.price - b.price).slice(0, 24)
    }
    return beam.length ? beam[0].path.slice(1, -1).map(i => units[i].slice(2)).filter(Boolean).join(' ') : null
  }
}

const words = read(process.argv[2])
const check = process.argv.includes('--check')
// Проверка на словах, которых модель не видела.
const isTest = (_, i) => i % 50 === 7
const aligned = alignAll(words)
const model = train(check ? aligned.filter((p, i) => !isTest(p, i)) : aligned)
if (check) {
  const say = reader(model)
  const plain = s => s.replace(/[ˈˌ]/g, '')
  const edits = (a, b) => {
    let row = b.map((_, i) => i + 1); row.unshift(0)
    a.forEach((x, i) => { let diag = row[0]; row[0] = i + 1; b.forEach((y, j) => { const old = row[j + 1]; row[j + 1] = Math.min(old + 1, row[j] + 1, diag + (x !== y)); diag = old }) })
    return row[b.length]
  }
  let n = 0, exact = 0, sounds = 0, wrong = 0, total = 0
  const shown = []
  words.forEach(([word, s], i) => {
    if (!isTest(word, i)) return
    const right = s.join(' '), got = say(word) || ''
    n++; exact += got === right; sounds += plain(got) === plain(right)
    wrong += edits(plain(got).split(' '), plain(right).split(' ')); total += s.length
    if (got !== right && shown.length < 25) shown.push(`${word}: ${got} | ${right}`)
  })
  console.log({ слов: n, 'звуки верны': sounds / n, 'и ударение': exact / n, 'ошибок на звук': wrong / total, пар: model.units.length })
  console.log(shown.join('\n'))
  for (const w of ['xaden', 'daenerys', 'hermione', 'naruto', 'sasuke', 'sakura', 'katniss', 'gryffindor', 'tyrion', 'snapchat', 'edlen', 'aelin', 'rhysand', 'instagram', 'dumbledore', 'legolas']) console.log(w, words.some(x => x[0] === w) ? '(в словаре)' : '', say(w))
} else {
  const file = path.join(__dirname, '../app/src/main/assets/voice/letters.bin')
  console.log('цепочек', write(model, file), 'байт', fs.statSync(file).size)
}
