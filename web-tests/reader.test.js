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

test('the place of a word that occurs twice is told', async () => {
  const page = await open('<p>Hello.  You have\n <b>to</b> get used <i>to</i> it.</p>');
  const w = await page.evaluate(() => {
    const b = document.querySelector('i').getBoundingClientRect();
    return window.__reader.wordAt((b.left + b.width / 2) / innerWidth, (b.top + b.height / 2) / innerHeight, 'en');
  });
  assert.deepEqual([w.text, w.sentence, w.at], ['to', 'You have to get used to it.', 21]);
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

test('words in links can be translated', async () => {
  const page = await open('<nav><a href="#x">Chapter two</a></nav>');
  assert.equal((await tap(page, 'Chapter')).text, 'Chapter');
});

test('taps on blank space and punctuation are left alone', async () => {
  const page = await open('<p>Chapter two</p><p>Short.</p>');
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
  assert.equal(s.at, 5);
  const marked = await page.evaluate(() => {
    window.__reader.markSelection();
    getSelection().removeAllRanges();
    return [...CSS.highlights.get('reader-word')].map(String);
  });
  assert.deepEqual(marked, ['gave up']);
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

/** Text of the marked words by the kind of background. */
const marks = (page) => page.evaluate(() => ['light', 'dark'].map((on) =>
  [...(CSS.highlights.get(`reader-learning-on-${on}`) || [])].map((r) =>
    r.startContainer.data.slice(r.startOffset, r.endOffset))));
const learn = (page, words, lang = 'en') =>
  page.evaluate((w, l) => window.__reader.setLearning(w, l), words.map((w) => (w.word ? w : { word: w })), lang);
const FORMS = path.join(__dirname, '../app/src/main/assets/forms');
const loadForms = (page, lang) => page.evaluate(fs.readFileSync(path.join(FORMS, `${lang}.js`), 'utf8'));

test('words being learned are marked as whole words in any letter case', async () => {
  const page = await open(`<p>Stressed? "stressed", unstressed, stressed's. Don’t give up (yet).</p>
    <div style="background:#222;color:#ddd">stressed again</div><script>"stressed"</script>`);
  await learn(page, ['stressed', "don't", 'give up', '(']);
  assert.deepEqual(await marks(page), [['give up', 'Stressed', 'stressed', 'Don’t'], ['stressed']]);
  await learn(page, []);
  assert.deepEqual(await marks(page), [[], []]);
});

test('all forms of a word are marked, and a tap tells which saved word it is', async () => {
  const page = await open('<p>I stress. She stresses, she was STRESSED. Stressful university. He went, we go; the left hand.</p>');
  await loadForms(page, 'en');
  await learn(page, ['stressed', 'universe', { word: 'going', base: 'go' }]);
  assert.deepEqual((await marks(page))[0], ['stress', 'stresses', 'STRESSED', 'went', 'go']);
  assert.equal((await tap(page, 'stresses')).saved, 'stressed');
  assert.equal((await tap(page, 'hand')).saved, null);
  await learn(page, ['leave']);
  assert.deepEqual((await marks(page))[0], ['left']);
  await learn(page, [{ word: 'leaving', base: 'leave' }, { word: 'left', base: 'left' }]);
  assert.equal((await tap(page, 'left')).saved, 'left');
});

test('English forms are recognised and lookalikes are not', async () => {
  const page = await open('<p>x</p>');
  await loadForms(page, 'en');
  const wrong = await page.evaluate((same, different) => {
    const { keys } = window.__readerForms;
    const meet = (pair) => { const [a, b] = pair.split(' ').map(keys); return a.some((k) => b.includes(k)); };
    return [...same.filter((p) => !meet(p)), ...different.filter(meet)];
  }, ['hoping hope', 'hopped hop', 'made make', 'gone go', 'children child', 'cries cry', "dog's dog", 'noses nose', 'buses bus',
    'churches church', 'travelled travel', 'called call', 'dying die', 'agreed agree', 'arrived arrive', 'noticing notice',
    'breathing breathe', 'added add', 'freed free', 'quizzes quiz', 'knives knife', 'argued argue', 'studying study'],
  ['university universe', 'evening even', 'news new', 'hop hope', 'star stare', 'this thi', 'breath breathe', 'wedding wed',
    'caring car', 'general generic', 'does doe']);
  assert.deepEqual(wrong, []);
});

test('forms are marked in every language that has a file', async () => {
  const samples = {
    de: ['Haus', 'Häusern'], fr: ['maison', 'maisons'], es: ['casa', 'casas'], it: ['gatto', 'gatti'], ru: ['книга', 'книгами'],
    pl: ['kobieta', 'kobiety'], sv: ['bil', 'bilar'], tr: ['ev', 'evler'], pt: ['livro', 'livros'], cs: ['žena', 'ženy'],
  };
  for (const file of fs.readdirSync(FORMS).filter((f) => f.endsWith('.js'))) {
    const lang = file.slice(0, -3);
    const [word, form] = samples[lang] || ['x', 'x'];
    const page = await open(`<p>${form}</p>`);
    await loadForms(page, lang);
    assert.equal(await page.evaluate(() => window.__readerForms.lang), lang);
    await learn(page, [word], lang);
    assert.deepEqual((await marks(page))[0], [form], lang);
    await page.close();
  }
});

test('the link to the next chapter is found under a finger', async () => {
  const page = await open('<p>Text</p><a href="https://book.invalid/1/2" data-reader-link style="display:block">Next</a><a href="https://a.com">Other</a>');
  const at = (sel) => page.evaluate((s, w, h) => {
    const b = document.querySelector(s).getBoundingClientRect();
    return window.__reader.linkAt((b.left + 5) / w, (b.top + 5) / h);
  }, sel, W, H);
  assert.deepEqual(await at('[data-reader-link]'), { href: 'https://book.invalid/1/2' });
  assert.equal(await at('a:last-child'), null);
  assert.equal(await at('p'), null);
});

test('words in Japanese are marked inside the running text', async () => {
  const page = await open('<p>私は日本語を勉強しています。</p>');
  await learn(page, ['勉強'], 'ja');
  assert.deepEqual(await marks(page), [['勉強'], []]);
});

test('text that appears later is marked too, and nothing on the page moves', async () => {
  const page = await open('<p id=a>I feel <b>stressed</b> today.</p>');
  const width = () => page.evaluate(() => document.querySelector('b').getBoundingClientRect().width);
  const before = await width();
  await learn(page, ['stressed']);
  await page.evaluate(() => document.body.insertAdjacentHTML('beforeend', '<p>So stressed.</p>'));
  await settle();
  assert.deepEqual(await marks(page), [['stressed', 'stressed'], []]);
  assert.equal(await width(), before);
});

const over = 'position:absolute;top:0;left:0;width:100%;height:300px;border:0';
/** What is under the middle of the word: for the page itself, as a long press sees it. */
const under = (page) => page.evaluate(() => {
  const b = document.querySelector('b').getBoundingClientRect();
  const x = b.left + b.width / 2;
  const y = b.top + b.height / 2;
  window.__reader.uncover(x / innerWidth, y / innerHeight);
  return document.elementFromPoint(x, y).tagName;
});

test('empty ad frames over the text do not get in the way', async () => {
  const page = await open(`<p>I feel <b>stressed</b> today.</p><ins><iframe style="${over}"></iframe></ins>`);
  assert.equal((await tap(page, 'stressed')).text, 'stressed');
  assert.equal(await under(page), 'B');
});

test('text the page does not give to the finger can be translated', async () => {
  const page = await open('<p style="pointer-events:none">I feel <b>stressed</b> today.</p>');
  assert.equal((await tap(page, 'stressed')).text, 'stressed');
  const link = await open(`<p>I feel <b>stressed</b> today.</p><a href="#x" style="${over}"></a>`);
  assert.equal((await tap(link, 'stressed')).text, 'stressed');
  assert.equal(await under(link), 'A', 'the link still works');
});

test('text hidden under a menu or an ad at the edge is left alone', async () => {
  for (const cover of [`<div style="${over};background:#fff"></div>`, `<iframe style="${over};position:fixed"></iframe>`]) {
    const page = await open(`<p>I feel <b>stressed</b> today.</p>${cover}`);
    assert.equal(await tap(page, 'stressed'), null);
    assert.notEqual(await under(page), 'B');
  }
});

test('text that may not be selected can be selected after a touch', async () => {
  const page = await open('<div style="-webkit-user-select:none"><p>I feel <b>stressed</b> today.</p></div>');
  await under(page);
  const text = await page.evaluate(() => {
    getSelection().selectAllChildren(document.querySelector('p'));
    return getSelection().toString().trim();
  });
  assert.equal(text, 'I feel stressed today.');
});

test('the story is cut into pieces to be read aloud, without the menus around it', async () => {
  const page = await open(`<div>Home, forums, help and other things of the site that nobody wants to hear</div><div id=story>
    <p>She slept <b>badly</b>. Do you feel tired? “No,” he said.</p><p>${'A long part of a sentence, '.repeat(20)}and its end.</p>${paragraphs(10)}</div>`);
  const text = await page.evaluate(() => window.__reader.startAloud());
  assert.deepEqual(text.pieces.slice(0, 2), ['She slept badly.', 'Do you feel tired?']);
  assert.ok(text.pieces.every((p) => p.length <= 280 && p === p.trim()));
  assert.ok(text.pieces.some((p) => p.endsWith('and its end.')));
  assert.equal(text.pieces.filter((p) => /number\d/.test(p)).length, 10);
  assert.equal(text.first, 0);
  assert.ok(text.ends.includes(text.pieces.length - 1));
});

test('a word of the text that is read aloud is found by its place on the screen', async () => {
  const page = await open(`<nav>Menu</nav><div id=story><p>She slept badly. Do you <b id=w>feel</b> tired?</p>${paragraphs(10)}</div>`);
  const at = (id) => page.evaluate((id) => {
    const r = document.getElementById(id).getBoundingClientRect();
    return window.__reader.aloudAt((r.left + r.width / 2) / innerWidth, (r.top + r.height / 2) / innerHeight, 'en');
  }, id);
  assert.equal(await at('w'), null);
  const text = await page.evaluate(() => window.__reader.startAloud());
  const place = await at('w');
  assert.equal(text.pieces[place.piece].slice(place.letter), 'feel tired?');
  assert.equal(await page.evaluate(() => window.__reader.aloudAt(0.99, 0.99, 'en')), null);
  // A little under the line, and a little after its end.
  const nearby = await page.evaluate(() => {
    const r = document.getElementById('w').getBoundingClientRect();
    const p = document.createRange();
    p.selectNodeContents(document.querySelector('#story p'));
    const line = p.getBoundingClientRect();
    return [[r.left + 5, r.bottom + 7], [line.right + 15, r.top + 5]].map(([x, y]) =>
      window.__reader.aloudAt(x / innerWidth, y / innerHeight, 'en'));
  });
  assert.deepEqual(nearby.map((n) => n && text.pieces[n.piece].slice(n.letter)), ['feel tired?', 'tired?']);
});

test('reading aloud starts at the top of the screen, follows the word and does not tell AI more than was shown', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => window.scrollTo(0, document.getElementById('p20').offsetTop));
  const text = await page.evaluate(() => window.__reader.startAloud());
  assert.match(text.pieces[text.first], /number20 /);
  assert.ok(!(await seen(page)).text.includes('number59'));
  const marked = await page.evaluate((i) => {
    window.__reader.showAloud(i, 0, 9);
    return [...CSS.highlights.get('reader-aloud-word')].map(String).concat([...CSS.highlights.get('reader-aloud')].map(String));
  }, 40);
  assert.equal(marked[0], 'Paragraph');
  assert.match(marked[1], /^Paragraph number40 .*screen\.$/);
  await settle();
  const y = await page.evaluate(() => document.getElementById('p40').getBoundingClientRect().top / innerHeight);
  assert.ok(y > 0 && y < 0.72, `at ${y}`);
  await page.evaluate(() => window.__reader.stopAloud());
  assert.equal(await page.evaluate(() => CSS.highlights.has('reader-aloud')), false);
});

/** Translates everything that waits by writing every text in capitals. */
const translateAll = (page) => page.evaluate(() => {
  const asked = [];
  for (let i = 0; i < 1000; i++) {
    const { ids, texts } = window.__reader.nextTexts();
    if (!ids.length) return asked;
    asked.push(...texts);
    window.__reader.putTexts(ids, texts.map((t) => (t === 'Keep me.' ? null : `[${t.toUpperCase()}]`)));
  }
  throw new Error('never ends');
});

test('the page is translated by sentences, links stay links, and the original comes back', async () => {
  const html = `<nav><a href=#x>Home</a></nav><p id=a>She slept <i>very</i> badly. Keep me. He <b>ran</b>.</p>
    <p id=b><a href=#s>Heart of the Ocean</a> by <a href=#l>Lady</a> At the bottom.</p><p id=c>one line<br>two  line</p>
    <code>let x</code><p class=notranslate>menu</p><pre id=d>first row\nsecond row</pre><textarea>mine</textarea>`;
  const page = await open(html);
  const before = await page.evaluate(() => document.body.innerHTML);
  assert.match((await page.evaluate(() => window.__reader.translatePage('ru'))).sample, /She slept very badly/);
  const asked = await translateAll(page);
  assert.ok(asked.includes('She slept very badly.'));
  assert.ok(!asked.some((t) => /let x|menu|mine/.test(t)));
  const text = (id) => page.evaluate((i) => document.getElementById(i).textContent, id);
  assert.equal(await text('a'), '[SHE SLEPT VERY BADLY.] Keep me. [HE RAN.]');
  assert.equal(await text('b'), '[HEART OF THE OCEAN] [BY] [LADY] [AT THE BOTTOM.]');
  assert.equal(await page.evaluate(() => document.querySelector('#b a').textContent), '[HEART OF THE OCEAN]');
  assert.equal(await text('c'), '[ONE LINE][TWO  LINE]');
  assert.equal(await text('d'), '[FIRST ROW]\n[SECOND ROW]');
  await page.evaluate(() => window.__reader.showOriginal());
  assert.equal(await page.evaluate(() => document.body.innerHTML), before);
  assert.equal(await page.evaluate(() => window.__reader.nextTexts()), null);
  assert.equal(await page.evaluate(() => document.documentElement.hasAttribute('lang')), false);
});

test('translation starts with what is on the screen and follows what the page adds', async () => {
  const page = await open(paragraphs(60));
  await page.evaluate(() => { document.getElementById('p30').scrollIntoView(); window.__reader.translatePage('ru'); });
  const first = await page.evaluate(() => { const b = window.__reader.nextTexts(); window.__reader.putTexts(b.ids, b.texts); return b.texts; });
  assert.match(first[0], /number30/);
  await translateAll(page);
  await page.evaluate(() => document.body.insertAdjacentHTML('beforeend', '<p id=late>Late text.</p>'));
  await settle();
  assert.deepEqual(await translateAll(page), ['Late text.']);
  await settle();
  assert.deepEqual(await translateAll(page), []);
});

test('text that was not seen stays unseen in the translation and after it', async () => {
  const page = await open(paragraphs(60));
  await settle();
  await page.evaluate(() => window.__reader.translatePage('ru'));
  await translateAll(page);
  assert.ok(!/NUMBER59/.test((await seen(page)).text));
  assert.match((await seen(page)).text, /NUMBER0/);
  await page.evaluate(() => window.__reader.showOriginal());
  assert.ok(!(await seen(page)).text.includes('number59'));
});

test('a held picture is found under an empty sheet, but text in front of it wins', async () => {
  const dot = 'data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7';
  const page = await open(`<div style="position:relative;width:300px;height:200px"><img src="${dot}" style="width:300px;height:200px">
    <a href="https://a.com/" style="position:absolute;inset:0"><span style="position:absolute;left:0;top:0">Caption</span></a></div><p>Plain text.</p>`);
  const at = (x, y) => page.evaluate((a, b, w, h) => window.__reader.pictureAt(a / w, b / h), x, y, W, H);
  assert.deepEqual(await at(200, 150), { src: dot });
  assert.deepEqual(await at(30, 22), {});
  assert.deepEqual(await at(40, 245), {});
});

test('touches of the own player are told apart', async () => {
  const page = await open('<p>Some text to read here</p><div data-llb-player style="position:fixed;inset:300px 0 0 0"></div>');
  assert.deepEqual(await page.evaluate(() => [window.__reader.pictureAt(0.5, 0.8), window.__reader.pictureAt(0.2, 0.05)]), [{ player: true }, {}]);
});
