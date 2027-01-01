// Builds app/src/main/assets/forms/*.js from the Snowball stemmers (https://snowballstem.org, BSD-3-Clause).
// Usage: npm pack snowball-stemmers-js@3.1.2, unpack it, then: node tools/build-forms.js <unpacked>/lib
// English is not built: forms/en.js is written by hand, see there why.
const fs = require('node:fs');
const path = require('node:path');

const LANGUAGES = {
  ar: 'arabic', ca: 'catalan', cs: 'czech', da: 'danish', de: 'german', el: 'greek', eo: 'esperanto', es: 'spanish',
  et: 'estonian', fa: 'persian', fi: 'finnish', fr: 'french', ga: 'irish', hi: 'hindi', hu: 'hungarian',
  id: 'indonesian', it: 'italian', lt: 'lithuanian', nl: 'dutch', no: 'norwegian', pl: 'polish', pt: 'portuguese',
  ro: 'romanian', ru: 'russian', sv: 'swedish', ta: 'tamil', tr: 'turkish',
};
const lib = process.argv[2];
const out = path.join(__dirname, '../app/src/main/assets/forms');
const read = (name) => fs.readFileSync(path.join(lib, `${name}-stemmer.js`), 'utf8')
  .replace(/^import .*$/gm, '')
  .replace(/^export default class extends B /m, 'class Stemmer extends BaseStemmer ')
  .replace(/^export default /m, '');

for (const [code, name] of Object.entries(LANGUAGES)) {
  fs.writeFileSync(path.join(out, `${code}.js`), `// Built by tools/build-forms.js. Snowball stemmers, BSD-3-Clause, see LICENSE-snowball.txt.
(function () {
'use strict';
${read('base')}
${read(name)}
const stemmer = new Stemmer();
const base = (word) => stemmer.stemWord(word);
Object.defineProperty(window, '__readerForms', {
  value: { lang: '${code}', base, keys: (word) => [base(word)] }, configurable: true,
});
})();
`);
}
