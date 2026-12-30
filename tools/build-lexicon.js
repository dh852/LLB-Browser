/*
 * Собирает app/src/main/assets/voice/lexicon-forms.txt: произношение форм слов, которых нет в словаре голоса Kokoro.
 * В нём есть want и minute, но нет wanted и minutes: авторы голоса получают их по правилам, а программа на телефоне нет.
 *
 * npm i an-array-of-english-words@2.0.0
 * node tools/build-lexicon.js lexicon-us-en.txt > app/src/main/assets/voice/lexicon-forms.txt
 * Словарь лежит в архиве kokoro-multi-lang-v1_0 на https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models
 * С ключом --check показывает, насколько правила совпадают с формами, которые в словаре есть.
 */
const fs = require('fs');
const realWords = require(require.resolve('an-array-of-english-words', { paths: [process.cwd()] }));

const [file, check] = process.argv.slice(2);
const known = new Map();
for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
  const space = line.indexOf(' ');
  if (space > 0 && !known.has(line.slice(0, space))) known.set(line.slice(0, space), line.slice(space + 1).trim().split(' '));
}

const VOWELS = new Set([...'AIOWYQaeiouæɑɔəɛɜɪʊʌᵊᵻ', 'ɚ']);
const VOICELESS = new Set([...'ptkfθ']);
const HISSING = new Set([...'szʃʒʧʤ']);

/** Последний звук перед гласной. По-американски t между гласными звучит как быстрое d: started, но wanted. */
function softened(sound) {
  const before = sound.at(-2);
  return sound.at(-1) === 't' && (VOWELS.has(before) || before === 'ɹ') ? 'ɾ' : sound.at(-1);
}

function plural(sound) {
  const last = sound.at(-1);
  return [...sound, ...(HISSING.has(last) ? ['ᵻ', 'z'] : VOICELESS.has(last) ? ['s'] : ['z'])];
}

function past(sound) {
  const last = sound.at(-1);
  if (last === 'd') return [...sound, 'ᵻ', 'd'];
  if (last === 't') return [...sound.slice(0, -1), softened(sound), 'ᵻ', 'd'];
  return [...sound, VOICELESS.has(last) || HISSING.has(last) && 'sʃʧ'.includes(last) ? 't' : 'd'];
}

const continuous = (sound) => [...sound.slice(0, -1), softened(sound), 'ɪ', 'ŋ'];

/** Из каких слов могла получиться эта форма, начиная с самых вероятных. */
function bases(word) {
  const found = [];
  const add = (base, rule) => known.has(base) && base.length > 1 && found.push([base, rule]);
  if (/ies$/.test(word)) add(word.slice(0, -3) + 'y', plural);
  if (/s$/.test(word) && !/(ss|us|is)$/.test(word)) add(word.slice(0, -1), plural);
  if (/(s|x|z|ch|sh|o)es$/.test(word)) add(word.slice(0, -2), plural);
  if (/ied$/.test(word)) add(word.slice(0, -3) + 'y', past);
  if (/ed$/.test(word)) {
    add(word.slice(0, -1), past);
    add(word.slice(0, -2), past);
    if (word.at(-3) === word.at(-4)) add(word.slice(0, -3), past);
  }
  if (/ing$/.test(word)) {
    add(word.slice(0, -3), continuous);
    add(word.slice(0, -3) + 'e', continuous);
    if (word.at(-4) === word.at(-5)) add(word.slice(0, -4), continuous);
  }
  return found;
}

const inflect = (word) => {
  const [best] = bases(word);
  return best && best[1](known.get(best[0])).join(' ');
};

if (check) {
  let same = 0;
  const other = [];
  for (const word of realWords) {
    const made = known.has(word) && inflect(word);
    if (!made) continue;
    if (made === known.get(word).join(' ')) same++;
    else other.push(`${word}: ${made} | ${known.get(word).join(' ')}`);
  }
  console.log(`совпало ${same}, не совпало ${other.length}`);
  for (let i = 0; i < other.length; i += Math.ceil(other.length / 40)) console.log(other[i]);
} else {
  for (const word of realWords) {
    const made = !known.has(word) && inflect(word);
    if (made) console.log(`${word} ${made}`);
  }
}
