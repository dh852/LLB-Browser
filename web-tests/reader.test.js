// Runs reader.js in a real Chrome. Set CHROME to the browser binary if it is not found.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const path = require('node:path');
const puppeteer = require('puppeteer-core');

const SCRIPT = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/reader.js'), 'utf8');
const W = 400;
const H = 700;
let browser;

before(async () => {
  browser = await puppeteer.launch({
    executablePath: process.env.CHROME || '/usr/bin/google-chrome',
    args: ['--no-sandbox'],
  });
});
after(() => browser.close());

async function open(html, csp) {
  const page = await browser.newPage();
  await page.setViewport({ width: W, height: H, isMobile: true, hasTouch: true });
  const meta = csp ? `<meta http-equiv="Content-Security-Policy" content="${csp}">` : '';
  await page.setContent(`<!doctype html><meta name=viewport content="width=device-width">${meta}
    <title>Story</title><style>body{margin:10px;font:18px/1.5 sans-serif}</style>${html}`);
  await page.evaluate(SCRIPT);
  return page;
}
const settle = () => new Promise((r) => setTimeout(r, 900));
const seen = (page, max = 1e6) => page.evaluate((m) => window.__reader.seenText(m), max);

/** Taps the middle of the first occurrence of `word`. */
async function tap(page, word, lang = 'en') {
  return page.evaluate((w, l, vw, vh) => {
    const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
    while (walker.nextNode()) {
      const at = walker.currentNode.data.indexOf(w);
      if (at < 0 || !walker.currentNode.parentElement.checkVisibility()) continue;
      const r = document.createRange();
      r.setStart(walker.currentNode, at);
      r.setEnd(walker.currentNode, at + w.length);
      const b = r.getBoundingClientRect();
      return window.__reader.wordAt((b.left + b.width / 2) / vw, (b.top + b.height / 2) / vh, l);
    }
    throw new Error('not found: ' + w);
  }, word, lang, W, H);
}
const paragraphs = (n) => Array.from({ length: n }, (_, i) =>
  `<p id=p${i}>Paragraph number${i} has several words that wrap onto more than one line of the screen.</p>`).join('');

test('tap returns the word, its sentence and its place', async () => {
  const page = await open('<p>I slept badly. Do you feel stressed about finding\nwork? Me too.</p>');
  const w = await tap(page, 'stressed');
  assert.equal(w.text, 'stressed');
  assert.equal(w.sentence, 'Do you feel stressed about finding work?');
  assert.ok(w.rect.top > 0 && w.rect.bottom < 0.3 && w.rect.left < w.rect.right);
});

test('word split by inline tags is returned whole', async () => {
  const page = await open("<p>She was <i>un</i>believably kind, wasn't she?</p>");
  assert.equal((await tap(page, 'believably')).text, 'unbelievably');
  assert.equal((await tap(page, "wasn't")).text, "wasn't");
});

test('Japanese words are segmented and furigana is ignored', async () => {
  const page = await open('<p>私は<ruby>日本語<rt>にほんご</rt></ruby>を勉強しています。</p>');
  const w = await tap(page, '勉強', 'ja');
  assert.equal(w.text, '勉強');
  assert.equal(w.sentence, '私は日本語を勉強しています。');
});

test('taps on links, blank space and punctuation are left alone', async () => {
  const page = await open('<p><a href="#x">Chapter two</a></p><p>Short.</p>');
  assert.equal(await tap(page, 'Chapter'), null);
  const blank = await page.evaluate(() => window.__reader.wordAt(0.9, 0.12, 'en'));
  assert.equal(blank, null);
  assert.equal(await page.evaluate(() => window.__reader.wordAt(0.5, 0.9, 'en')), null);
});

test('text below the screen is not returned', async () => {
  const page = await open(paragraphs(60));
  const { text, title } = await seen(page);
  assert.equal(title, 'Story');
  assert.match(text, /number0 /);
  assert.match(text, /number3 /);
  assert.doesNotMatch(text, /number20 /);
});

test('a paragraph cut by the screen edge is cut in the context too', async () => {
  const long = Array.from({ length: 2000 }, (_, i) => `w${i}`).join(' ');
  const page = await open(`<p>${long}</p>`);
  const { text } = await seen(page);
  const last = Number(text.match(/w(\d+)$/)[1]);
  const visible = await page.evaluate((n, h) => {
    const node = document.querySelector('p').firstChild;
    const top = (w) => {
      const r = document.createRange();
      const at = node.data.indexOf(`w${w} `);
      r.setStart(node, at); r.setEnd(node, at + 2);
      return r.getBoundingClientRect().top;
    };
    return [top(n - 1) < h, top(n + 20) > h - 27];
  }, last, H);
  assert.deepEqual(visible, [true, true]);
});

test('scrolling back up keeps what was read', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => document.getElementById('p20').scrollIntoView());
  await settle();
  await page.evaluate(() => scrollTo(0, 0));
  const { text } = await seen(page);
  assert.match(text, /number20 /);
  assert.doesNotMatch(text, /number45 /);
});

test('flinging to the end and back does not reveal the ending', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => scrollTo(0, document.body.scrollHeight));
  await new Promise((r) => setTimeout(r, 150));
  await page.evaluate(() => scrollTo(0, 0));
  await settle();
  assert.doesNotMatch((await seen(page)).text, /number59 /);
});

test('text further down inside a scrolling box is not returned', async () => {
  const page = await open(`<div id=box style="height:300px;overflow:auto">${paragraphs(40)}</div>`);
  assert.doesNotMatch((await seen(page)).text, /number10 /);
  await page.evaluate(() => document.getElementById('p10').scrollIntoView());
  assert.match((await seen(page)).text, /number10 /);
  assert.doesNotMatch((await seen(page)).text, /number30 /);
});

test('pages laid out sideways: later pages are not returned', async () => {
  const page = await open(`<div id=view style="width:380px;overflow:hidden">
    <div style="height:600px;columns:380px;column-gap:20px">${paragraphs(40)}</div></div>`);
  const { text } = await seen(page);
  assert.match(text, /number2 /);
  assert.doesNotMatch(text, /number15 /);
  await page.evaluate(() => { document.getElementById('view').scrollLeft = 400; });
  const next = (await seen(page)).text;
  assert.match(next, /number10 /);
  assert.doesNotMatch(next, /number25 /);
});

test('hidden spoilers and scripts are not returned', async () => {
  const page = await open(`<p>Open text.</p><div style="display:none">He dies.</div>
    <details><summary>Spoiler</summary><p>She lives.</p></details><script>var secret = 1</script>`);
  const { text } = await seen(page);
  assert.match(text, /Open text/);
  assert.doesNotMatch(text, /dies|lives|secret/);
});

test('the limit keeps the latest text', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => scrollTo(0, 1500));
  const all = await seen(page);
  const cut = await seen(page, 300);
  assert.ok(cut.truncated && !all.truncated);
  assert.ok(cut.text.length <= 300 && all.text.endsWith(cut.text));
});

test('selection returns the phrase and its sentence', async () => {
  const page = await open('<p>One. They <b>gave</b> up at last. Two.</p>');
  const s = await page.evaluate(() => {
    const p = document.querySelector('p');
    getSelection().setBaseAndExtent(p.querySelector('b').firstChild, 0, p.lastChild, 3);
    return window.__reader.selection();
  });
  assert.equal(s.text, 'gave up');
  assert.equal(s.sentence, 'They gave up at last.');
});

test('works on a page with a strict content security policy', async () => {
  const page = await open('<p>Quiet night.</p>');
  await page.close();
  const strict = await open('<p>Quiet night.</p>', "default-src 'none'");
  assert.equal((await tap(strict, 'Quiet')).text, 'Quiet');
  assert.equal(await strict.evaluate(() => CSS.highlights.has('reader-word')), true);
});

test('context around a word follows the word, not the furthest point read', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => scrollTo(0, 2500));
  await settle();
  await page.evaluate(() => scrollTo(0, 0));
  await tap(page, 'number2');
  const { text } = await page.evaluate(() => window.__reader.seenAround(600));
  assert.match(text, /number2 /);
  assert.ok(text.length <= 600);
  assert.doesNotMatch(text, /number20 /);
});
