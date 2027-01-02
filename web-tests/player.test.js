// Runs player.js in a real Chrome against a small site of its own. The app is played by the test.
const { test, before, after } = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const http = require('node:http');
const path = require('node:path');
const puppeteer = require('puppeteer-core');

const SCRIPT = fs.readFileSync(path.join(__dirname, '../app/src/main/assets/player.js'), 'utf8')
  // The test looks inside.
  .replaceAll("mode: 'closed'", "mode: 'open'");
const EN = `WEBVTT

1
00:00:00.000 --> 00:00:02.000
<v Ann>Imagine a <i>clear</i> picture.

2
00:00:02.000 --> 00:00:30.000 line:80%
The person you
want to become.

00:00:30.000 --> 00:00:39.000
The secret ending.`;
const RU = 'WEBVTT\n\n00:00.000 --> 00:02.000\nПредставьте картину.\n\n00:02.000 --> 00:39.000\nКем вы хотите стать.';
const SRT = '1\r\n00:00:00,000 --> 00:00:39,500\r\n{\\an8}Own file &amp; words\r\n';
let browser;
let server;
let site;
const pages = {};

before(async () => {
  server = http.createServer((request, response) => {
    const name = decodeURIComponent(request.url.split('?')[0]);
    const give = (type, body, more = {}, code = 200) => { response.writeHead(code, { 'Content-Type': type, ...more }); response.end(body); };
    if (name in pages) return give('text/html; charset=utf-8', pages[name].html, pages[name].headers);
    if (name === '/en.vtt') return give('text/vtt; charset=utf-8', EN);
    if (name === '/ru.vtt' || name === '/film.ru.vtt') return give('text/vtt; charset=utf-8', RU);
    if (name === '/film.en.srt') return give('text/plain; charset=utf-8', SRT);
    if (name.startsWith('/media/')) {
      const file = fs.readFileSync(path.join(__dirname, name));
      const range = /bytes=(\d+)-(\d*)/.exec(request.headers.range || '');
      const type = name.endsWith('.ogg') ? 'audio/ogg' : 'video/webm';
      if (!range) return give(type, file, { 'Accept-Ranges': 'bytes' });
      const end = range[2] ? Number(range[2]) : file.length - 1;
      return give(type, file.subarray(Number(range[1]), end + 1), { 'Content-Range': `bytes ${range[1]}-${end}/${file.length}` }, 206);
    }
    return give('text/plain', 'no', {}, 404);
  });
  await new Promise((done) => { server.listen(0, '127.0.0.1', done); });
  site = `http://127.0.0.1:${server.address().port}`;
  browser = await puppeteer.launch({ executablePath: process.env.CHROME || '/usr/bin/google-chrome', args: ['--no-sandbox', '--autoplay-policy=no-user-gesture-required'] });
});
after(async () => { await browser.close(); server.close(); });

let count = 0;
async function open(html, { headers, width = 400, height = 700, ...changes } = {}) {
  const name = `/page${++count}`;
  pages[name] = { html: `<!doctype html><meta name=viewport content="width=device-width"><title>A film</title><style>body{margin:0}</style>${html}`, headers };
  const page = await browser.newPage();
  await page.setViewport({ width, height, isMobile: true, hasTouch: true });
  const sent = [];
  const setup = {
    type: 'setup', isOn: true, lines: 0, speed: 1, native: 'ru', target: 'en', ui: 'en', words: ['person'], texts: { off: 'Off', one_line: 'Original', two_lines: 'Both', no_subtitles: 'None here', open_file: 'Open a file' },
    ...changes,
  };
  await page.exposeFunction('__toApp', (text) => {
    const message = JSON.parse(text);
    sent.push(message);
    if (message.type === 'setup') return JSON.stringify(setup);
    if (message.type === 'translate') return JSON.stringify({ id: message.id, texts: message.texts.map((line) => `RU ${line}`) });
    if (message.type === 'file') return JSON.stringify({ id: message.id, name: 'film.en.srt', text: SRT });
    return null;
  });
  await page.evaluateOnNewDocument(`{
    const toApp = window.__toApp;
    window.__fromApp = [];
    const port = { postMessage(text) { toApp(text).then((answer) => { if (answer) port.onmessage({ data: answer }); }); } };
    window.__llbPort = port;
    window.__tell = (message) => port.onmessage({ data: JSON.stringify(message) });
  }`);
  await page.evaluateOnNewDocument(SCRIPT);
  await page.goto(site + name);
  // What the site itself hears.
  await page.evaluate(() => { window.heard = 0; document.addEventListener('click', () => { window.heard++; }); });
  return { page, sent };
}
/** The button over the player of the site that leads back to ours. */
const back = (page) => page.evaluate(() => {
  const found = [...document.querySelectorAll('div')].find((element) => element.shadowRoot && element.shadowRoot.querySelector('.swap') && !element.shadowRoot.querySelector('.all'));
  if (!found || getComputedStyle(found).visibility === 'hidden') return null;
  const box = found.getBoundingClientRect();
  return [box.left + box.width / 2, box.top + box.height / 2, box.left, box.top];
});
const pause = (ms) => new Promise((done) => { setTimeout(done, ms); });
const VIDEO = (more = '', inside = '') => `<video id=v src="/media/video.webm" playsinline style="width:400px;height:225px;display:block" ${more}>${inside}</video>`;
const TRACKS = '<track kind=subtitles srclang=ru label="Russian" src="/ru.vtt"><track kind=subtitles srclang=en label="English" src="/en.vtt">';
const host = () => [...document.querySelectorAll('div')].find((element) => element.shadowRoot && element.shadowRoot.querySelector('.all'));
/** Runs `action(root, argument)` inside of the player. */
const inside = (page, action, argument) => page.evaluate(`(() => { const found = (${host})(); return found ? (${action})(found.shadowRoot, ${JSON.stringify(argument)}) : null; })()`);
const start = async (page) => { await page.evaluate(() => document.querySelector('video').play()); await until(() => inside(page, () => true)); };
async function until(check, ms = 5000) {
  const end = Date.now() + ms;
  while (Date.now() < end) {
    const value = await check();
    if (value) return value;
    await pause(60);
  }
  throw new Error(`waited in vain for ${check}`);
}
const press = async (page, label) => {
  const at = await until(() => inside(page, (root, name) => {
    const button = [...root.querySelectorAll('button')].find((item) => item.getBoundingClientRect().width && (item.getAttribute('aria-label') === name || item.textContent === name));
    if (!button) return null;
    button.scrollIntoView({ block: 'nearest' });
    const box = button.getBoundingClientRect();
    return [box.left + box.width / 2, box.top + box.height / 2];
  }, label));
  await page.touchscreen.tap(...at);
};
const line = (page, name) => inside(page, (root, which) => root.querySelector(`.${which}`).textContent, name);
const state = (page) => page.evaluate(() => { const v = document.querySelector('video'); return { paused: v.paused, time: v.currentTime, controls: v.controls, rate: v.playbackRate }; });

test('the player stands exactly over the video and follows it', async () => {
  const { page } = await open(`<p style="height:50px;margin:0">x</p>${VIDEO('controls')}<p style="height:2000px">y</p>`);
  await start(page);
  const places = () => page.evaluate(`(() => { const a = (${host})().getBoundingClientRect(), b = document.querySelector('video').getBoundingClientRect(); return [a.left - b.left, a.top - b.top, a.width - b.width, a.height - b.height].map(Math.abs).every((d) => d < 1); })()`);
  await until(places);
  assert.equal((await state(page)).controls, false);
  await page.evaluate(() => { document.querySelector('p').style.height = '120px'; document.querySelector('video').style.width = '360px'; });
  await until(places);
  await page.evaluate(() => scrollTo(0, 60));
  await until(places);
});

test('the site hears nothing of the touches and cannot reach the app', async () => {
  const { page } = await open(VIDEO());
  await start(page);
  await press(page, 'pause');
  await until(async () => (await state(page)).paused);
  assert.equal(await page.evaluate(() => window.heard), 0);
  assert.equal(await page.evaluate(() => typeof window.__llbPort), 'undefined');
  await press(page, 'play');
  await until(async () => !(await state(page)).paused);
  await press(page, 'forward');
  await until(async () => (await state(page)).time >= 10);
});

test('silent moving decorations and small videos are left alone', async () => {
  const { page } = await open(`${VIDEO('muted autoplay loop')}<video src="/media/video.webm" autoplay style="width:120px;height:70px"></video>`);
  await pause(1200);
  assert.equal(await inside(page, () => true), null);
  // The reader turns the sound on.
  await page.evaluate(() => { document.getElementById('v').muted = false; });
  await until(() => inside(page, () => true));
});

test('a row of short clips keeps its own way', async () => {
  const { page } = await open('<video src="/media/video.webm" autoplay style="width:400px;height:650px"></video>');
  await pause(900);
  assert.equal(await inside(page, () => true), null);
});

test('switched off in the settings', async () => {
  const { page, sent } = await open(VIDEO('autoplay controls'), { isOn: false });
  await until(() => sent.length);
  await pause(300);
  assert.equal(await inside(page, () => true), null);
  assert.equal((await state(page)).controls, true);
});

test('the site gets its own player back', async () => {
  const { page } = await open(VIDEO('controls'));
  await start(page);
  await press(page, 'site_player');
  await until(async () => (await inside(page, () => true)) === null);
  assert.equal((await state(page)).controls, true);
  await page.evaluate(() => { const v = document.querySelector('video'); v.pause(); return v.play(); });
  await pause(400);
  assert.equal(await inside(page, () => true), null);
});

test('the button in the corner goes from one player to the other and back, also while the video stands still', async () => {
  const { page } = await open(`<div style="position:relative">${VIDEO('controls')}<div style="position:absolute;inset:0">site</div></div>`);
  await start(page);
  await press(page, 'site_player');
  const [x, y, left, top] = await until(() => back(page));
  assert.deepEqual([Math.round(left), Math.round(top)], [8, 8]);
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/site.png` });
  // It goes away while the site's video plays, and a touch of the video brings it again.
  await until(async () => !(await back(page)), 7000);
  await page.touchscreen.tap(200, 110);
  await until(() => back(page));
  await page.evaluate(() => document.querySelector('video').pause());
  await page.touchscreen.tap(x, y);
  await until(() => inside(page, () => true));
  assert.equal(await back(page), null);
  assert.equal((await state(page)).controls, false);
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/own.png` });
});

test('a touch of the video closes the card of a word, also when the reader has stopped the video, and so does leaving the whole screen', async () => {
  const { page, sent } = await open(VIDEO('', TRACKS), { lines: 1 });
  await start(page);
  await page.evaluate(() => { const v = document.querySelector('video'); v.currentTime = 5; v.pause(); });
  await until(async () => (await line(page, 'first')) === 'The person you want to become.');
  await pause(400);
  const closed = () => sent.filter((message) => message.type === 'close').length;
  const tapWord = async () => {
    const at = await inside(page, (root) => { const box = [...root.querySelectorAll('.first span')].find((item) => item.textContent === 'become').getBoundingClientRect(); return [box.left + box.width / 2, box.top + box.height / 2]; });
    const before = sent.filter((message) => message.type === 'word').length;
    await page.touchscreen.tap(...at);
    await until(() => sent.filter((message) => message.type === 'word').length > before);
  };
  await tapWord();
  await page.touchscreen.tap(40, 90);
  await until(() => closed() === 1);
  assert.equal((await state(page)).paused, true);
  assert.equal(await inside(page, (root) => root.querySelector('.held')), null);
  await press(page, 'full');
  await until(() => inside(page, (root) => !!root.querySelector('.full')));
  await pause(400);
  await tapWord();
  await page.evaluate(() => document.exitFullscreen());
  await until(() => closed() === 2);
});

test('in a small player the buttons in the middle leave long lines free', async () => {
  const long = 'WEBVTT\n\n00:00.000 --> 00:39.000\nIn this video, I am going to help you take a very important step';
  const { page } = await open(VIDEO('', `<track kind=captions srclang=en src="data:text/vtt,${encodeURIComponent(long)}">`), { lines: 2 });
  await start(page);
  await page.evaluate(() => document.querySelector('video').pause());
  await until(async () => (await line(page, 'second')).startsWith('RU In'));
  await pause(500);
  const [middle, lines, top] = await inside(page, (root) => [root.querySelector('.middle').getBoundingClientRect().bottom, root.querySelector('.lines').getBoundingClientRect().top, root.querySelector('.play').getBoundingClientRect().top]);
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/lines.png` });
  assert.ok(middle <= lines + 1 && top >= 20, `${top} ${middle} ${lines}`);
});

test('two lines: the language that is learned and the one from the site', async () => {
  const { page } = await open(VIDEO('', TRACKS), { lines: 2 });
  await start(page);
  await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
  await until(async () => (await line(page, 'first')) === 'The person you want to become.');
  await until(async () => (await line(page, 'second')) === 'Кем вы хотите стать.');
  assert.equal(await inside(page, (root) => root.querySelector('.saved').textContent), 'person');
});

test('without a line in the native language the app translates ahead', async () => {
  const { page, sent } = await open(VIDEO('', '<track kind=captions srclang=en-US src="/en.vtt">'), { lines: 2 });
  await start(page);
  await until(async () => (await line(page, 'second')) === 'RU Imagine a clear picture.');
  const [asked] = sent.filter((message) => message.type === 'translate');
  assert.equal(asked.language, 'en');
  assert.deepEqual(asked.texts, ['Imagine a clear picture.', 'The person you want to become.', 'The secret ending.']);
  assert.equal(sent.filter((message) => message.type === 'translate').length, 1);
});

test('a tap on a word stops the video, and it goes on when the word is understood', async () => {
  const { page, sent } = await open(VIDEO('', TRACKS), { lines: 1 });
  await start(page);
  await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
  await until(async () => (await line(page, 'first')) === 'The person you want to become.');
  // The lines move aside when the buttons appear.
  await pause(300);
  const [x, y] = await inside(page, (root) => { const box = [...root.querySelectorAll('.first span')].find((item) => item.textContent === 'become').getBoundingClientRect(); return [box.left + box.width / 2, box.top + box.height / 2]; });
  await page.touchscreen.tap(x, y);
  const word = await until(() => sent.find((message) => message.type === 'word'));
  assert.equal(word.text, 'become');
  assert.equal(word.sentence, 'The person you want to become.');
  assert.equal(word.at, 23);
  assert.equal(word.heard, 'Imagine a clear picture. The person you want to become.');
  assert.ok(Math.abs((word.rect.left + word.rect.right) / 2 - x / 400) < 0.01);
  assert.equal((await state(page)).paused, true);
  await page.evaluate(() => window.__tell({ type: 'resume' }));
  await until(async () => !(await state(page)).paused);
});

test('the list of subtitles switches them on, chooses and remembers', async () => {
  const { page, sent } = await open(VIDEO('', TRACKS));
  await start(page);
  await press(page, 'subtitles');
  await press(page, 'Original');
  await until(async () => (await line(page, 'first')).startsWith('Imagine'));
  assert.deepEqual(sent.filter((message) => message.type === 'lines').map((message) => message.lines), [1]);
  await press(page, 'Russian');
  await until(async () => (await line(page, 'first')).startsWith('Представьте'));
  await press(page, 'Off');
  await until(async () => (await line(page, 'first')) === '');
});

test('files that the player of the site has loaded are found, and an own one can be opened', async () => {
  const { page } = await open(VIDEO(), { lines: 2 });
  await page.evaluate(() => Promise.all(['/film.en.srt', '/film.ru.vtt'].map((name) => fetch(name).then((answer) => answer.text()))));
  await start(page);
  await until(async () => (await line(page, 'first')) === 'Own file & words');
  await until(async () => (await line(page, 'second')) === 'Представьте картину.');
  const other = await open(VIDEO());
  await start(other.page);
  await press(other.page, 'subtitles');
  assert.ok(await inside(other.page, (root) => root.querySelector('.panel').textContent.includes('None here')));
  await press(other.page, 'Open a file');
  await until(async () => (await line(other.page, 'first')) === 'Own file & words');
});

test('full screen keeps the buttons and the lines, which stand under the picture', async () => {
  const { page } = await open(VIDEO('', TRACKS), { lines: 2 });
  await start(page);
  await press(page, 'full');
  await until(() => page.evaluate(() => document.querySelector('video').matches(':popover-open')));
  await until(async () => (await line(page, 'second')) === 'Представьте картину.');
  const seen = await inside(page, (root) => {
    const all = root.querySelector('.all').getBoundingClientRect();
    const first = root.querySelector('.first').getBoundingClientRect();
    return { isOnTop: document.elementFromPoint(innerWidth / 2, innerHeight / 2) === root.host, width: all.width, height: all.height, top: first.top, middle: innerHeight / 2 + innerWidth * 9 / 32, w: innerWidth, h: innerHeight };
  });
  assert.ok(seen.isOnTop, JSON.stringify(seen));
  assert.deepEqual([seen.width, seen.height], [seen.w, seen.h]);
  assert.ok(seen.top >= seen.middle, JSON.stringify(seen));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/full.png` });
  await press(page, 'full');
  await until(() => page.evaluate(() => !document.fullscreenElement));
  await until(() => page.evaluate(() => document.querySelector('video').getAttribute('style') === 'width:400px;height:225px;display:block'));
  assert.equal((await state(page)).paused, false);
  await until(() => page.evaluate(`Math.abs((${host})().getBoundingClientRect().height - 225) < 1`));
});

/** Like YouTube's: the video, and beside it a layer with the site's buttons, both in the element that fills the screen. */
const LAYERED = (more = '') => `<div id=box style="position:relative;width:400px;height:225px;background:#000"><style>#box:fullscreen video{position:absolute;top:237px}</style>
  <div style="position:absolute;inset:0">${VIDEO('', TRACKS)}</div>
  <div id=own style="position:absolute;inset:0;z-index:50" onclick="window.siteTaps=(window.siteTaps||0)+1"></div>${more}</div><p id=under>Text</p>`;
const isOnTop = (x, y) => `document.elementFromPoint(${x}, ${y}) === (${host})()`;
const fillBySite = async (page, what = 'box') => {
  await page.evaluate((id) => {
    const start = document.createElement('button');
    start.id = 'fill';
    start.style.cssText = 'position:fixed;left:0;top:640px;width:100px;height:60px';
    start.onclick = () => document.getElementById(id).requestFullscreen();
    document.body.append(start);
  }, what);
  await page.touchscreen.tap(50, 670);
  await until(() => page.evaluate(() => !!document.fullscreenElement));
};

test("the site's own full screen gets this player too, and a word can be tapped there", async () => {
  const { page, sent } = await open(LAYERED(), { lines: 2 });
  await start(page);
  await page.evaluate(() => { document.querySelector('video').currentTime = 5; });
  await fillBySite(page);
  await until(() => page.evaluate(`${isOnTop(200, 350)} && ${isOnTop(200, 60)} && ${isOnTop(200, 680)}`));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/site-full.png` });
  await until(async () => (await line(page, 'first')) === 'The person you want to become.');
  // The lines move aside when the buttons appear.
  await pause(300);
  const [x, y] = await inside(page, (root) => { const box = [...root.querySelectorAll('.first span')].find((item) => item.textContent === 'become').getBoundingClientRect(); return [box.left + box.width / 2, box.top + box.height / 2]; });
  await page.touchscreen.tap(x, y);
  const word = await until(() => sent.find((message) => message.type === 'word'));
  assert.deepEqual([word.text, word.full], ['become', true]);
  await press(page, 'full');
  await until(() => page.evaluate(() => !document.fullscreenElement));
  await until(() => page.evaluate(() => document.querySelector('video').getAttribute('style') === 'width:400px;height:225px;display:block'));
  await until(() => page.evaluate(`Math.abs((${host})().getBoundingClientRect().height - 225) < 1 && ${isOnTop(200, 110)} && document.elementFromPoint(20, 250).id === 'under'`));
  assert.equal(await page.evaluate(() => window.siteTaps), undefined);
});

test('it comes back on top each time the site draws its buttons anew, also after many times', async () => {
  const { page } = await open(LAYERED());
  await start(page);
  for (let i = 0; i < 2; i++) {
    await fillBySite(page);
    await until(() => page.evaluate(isOnTop(200, 60)));
    await page.evaluate(() => document.exitFullscreen());
    await until(() => page.evaluate(`!document.fullscreenElement && ${isOnTop(200, 110)}`));
    await page.evaluate(() => document.getElementById('fill').remove());
  }
});

test('a small video in a site that fills the screen stays where it is', async () => {
  const { page } = await open(`<div id=box style="background:#fff"><video src="/media/video.webm" style="width:240px;height:135px;display:block"></video><p>Text</p></div>`);
  await start(page);
  await fillBySite(page);
  await pause(400);
  assert.equal(await page.evaluate(() => document.querySelector('video').matches(':popover-open')), false);
  assert.equal(await page.evaluate(isOnTop(120, 60)), true);
});

test('a video that the site fills the screen with by itself', async () => {
  const { page } = await open(VIDEO('controls'));
  await start(page);
  await fillBySite(page, 'v');
  await until(() => page.evaluate(isOnTop(200, 350)));
  await press(page, 'pause');
  await until(async () => (await state(page)).paused);
  await press(page, 'full');
  await until(() => page.evaluate(() => !document.fullscreenElement));
});

test('it stands over what the site has put on its video', async () => {
  const { page } = await open(`<div style="position:relative;width:400px;height:225px"><div style="position:absolute;inset:0">${VIDEO()}</div>
    <div id=own style="position:absolute;inset:0;z-index:50"></div></div>`);
  await start(page);
  await until(() => page.evaluate(`document.elementFromPoint(200, 60) === (${host})()`));
  await press(page, 'pause');
  await until(async () => (await state(page)).paused);
});

test('strict sites and frames', async () => {
  const headers = { 'Content-Security-Policy': "default-src 'none'; media-src 'self'; script-src 'none'; style-src 'none'; require-trusted-types-for 'script'" };
  pages['/frame'] = { html: `<!doctype html><title>Frame</title>${VIDEO('autoplay controls')}`, headers };
  const { page, sent } = await open('<iframe src="/frame" width=400 height=300 allow="autoplay; fullscreen"></iframe>');
  await until(() => sent.length);
  const frame = page.frames().find((item) => item.url().endsWith('/frame'));
  await until(() => frame.evaluate(`!!(${host})() && getComputedStyle((${host})().shadowRoot.querySelector('.play')).width === '58px'`));
});

test('a sound that is not on the page gets a bar at the bottom', async () => {
  const { page } = await open('<p>Music</p>');
  await page.evaluate(() => { window.sound = new Audio('/media/sound.ogg'); return window.sound.play(); });
  await until(() => inside(page, () => true));
  const box = await page.evaluate(`(() => { const b = (${host})().getBoundingClientRect(); return [b.top, b.bottom]; })()`);
  assert.ok(box[0] > 550 && box[1] <= 700, String(box));
  await press(page, 'pause');
  await until(() => page.evaluate(() => window.sound.paused));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/sound.png` });
});

test('a file from the phone fills the screen at once and is left with the cross', async () => {
  const name = `/${'0123456789abcdef'.repeat(2)}/`;
  pages[name] = { html: '<!doctype html><meta name=viewport content="width=device-width"><title>film.mp4</title><video src="/media/video.webm" autoplay controls></video>' };
  const { page, sent } = await open('<p>x</p>', { fills: true });
  await page.goto(site + name);
  await until(() => inside(page, () => true));
  assert.deepEqual(await page.evaluate(`(() => { const b = (${host})().getBoundingClientRect(); return [b.width, b.height]; })()`), [400, 700]);
  await press(page, 'close');
  await until(() => sent.some((message) => message.type === 'leave'));
});

/** A small copy of YouTube's page; the address decides that it is YouTube. */
async function openYouTube(address, style) {
  const { page, sent } = await open(VIDEO());
  await page.setRequestInterception(true);
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.hostname !== 'm.youtube.com') return request.continue();
    if (url.pathname.startsWith('/media/')) return request.respond({ contentType: 'video/webm', body: fs.readFileSync(path.join(__dirname, url.pathname)) });
    return request.respond({ contentType: 'text/html', body: `<!doctype html><meta name=viewport content="width=device-width"><title>Clip</title><style>body{margin:0;background:#000}</style>
      <div id=box style="position:relative;width:400px"><div id=movie_player class=html5-video-player><video src="/media/video.webm" style="${style};display:block;object-fit:cover"></video></div>
      <div id=own style="position:absolute;inset:0;z-index:50"></div></div>
      <script>window.id = 'one'; document.getElementById('movie_player').getPlayerResponse = () => ({ videoDetails: { videoId: window.id } });</script>` });
  });
  await page.goto(`https://m.youtube.com${address}`);
  return { page, sent };
}

test('an upright video on YouTube gets the player, on the page and on the whole screen, the row of short clips does not', async () => {
  const { page } = await openYouTube('/watch?v=one', 'width:400px;height:600px');
  await start(page);
  await until(() => page.evaluate(isOnTop(200, 200)));
  await fillBySite(page);
  await until(() => page.evaluate(`${isOnTop(200, 60)} && ${isOnTop(200, 680)}`));
  if (process.env.SHOTS) await page.screenshot({ path: `${process.env.SHOTS}/upright.png` });
  await page.evaluate(() => document.exitFullscreen());
  // The site goes on to the clips without loading a new page.
  await page.evaluate(() => history.pushState(null, '', '/shorts/two'));
  await until(async () => (await inside(page, () => true)) === null);
  await pause(1500);
  assert.equal(await inside(page, () => true), null);
  await page.evaluate(() => history.pushState(null, '', '/watch?v=three'));
  await until(() => inside(page, () => true));
});

test("after the cross the next video in the same place gets the player again", async () => {
  const { page } = await openYouTube('/watch?v=one', 'width:400px;height:225px');
  await start(page);
  await press(page, 'site_player');
  await until(async () => (await inside(page, () => true)) === null);
  await pause(1500);
  assert.equal(await inside(page, () => true), null);
  await page.evaluate(() => { window.id = 'two'; });
  await until(() => inside(page, () => true));
});

test('a video that grows while it plays gets the player, also an upright one on the whole screen of another site', async () => {
  const { page } = await open('<div id=box><video id=v src="/media/video.webm" style="width:150px;height:80px"></video></div>');
  await page.evaluate(() => document.querySelector('video').play());
  await pause(900);
  assert.equal(await inside(page, () => true), null);
  await page.evaluate(() => { document.getElementById('v').style.cssText = 'width:400px;height:640px'; });
  await pause(1200);
  assert.equal(await inside(page, () => true), null);
  await fillBySite(page);
  await until(() => inside(page, () => true));
});

test("YouTube's captions are read with the mark of its own player", async () => {
  // Its page is played by a small copy; the address decides that it is YouTube.
  const { page } = await open(VIDEO(), { lines: 2 });
  const asked = [];
  await page.setRequestInterception(true);
  page.on('request', (request) => {
    const url = new URL(request.url());
    if (url.hostname !== 'm.youtube.com') return request.continue();
    if (url.pathname === '/watch') {
      return request.respond({ contentType: 'text/html', body: `<!doctype html><title>Clip</title><div id=movie_player class=html5-video-player><video src="/media/video.webm" style="width:400px;height:225px"></video><div class=caption-window>so what</div></div><script>
        const player = document.getElementById('movie_player');
        const track = (code, kind) => ({ baseUrl: '/api/timedtext?v=abc&lang=' + code + (kind ? '&kind=' + kind : ''), languageCode: code, kind, vssId: (kind ? 'a.' : '.') + code });
        player.getPlayerResponse = () => ({ videoDetails: { videoId: 'abc' }, captions: { playerCaptionsTracklistRenderer: { captionTracks: [track('en', 'asr')] } } });
        player.loadModule = () => {};
        player.setOption = (a, b, value) => { if (value.languageCode) fetch('/api/timedtext?v=abc&lang=en&pot=mark&c=MWEB'); };
      </script>` });
    }
    if (url.pathname === '/api/timedtext') {
      asked.push(url.search);
      const words = ['so', ' what', ' do', ' you', ' want'].map((utf8, i) => ({ utf8, tOffsetMs: i * 300 }));
      return request.respond({ contentType: 'application/json', body: url.searchParams.get('pot') === 'mark' ? JSON.stringify({ events: [{ tStartMs: 0, dDurationMs: 9000 }, { tStartMs: 100, dDurationMs: 5000, segs: words }, { tStartMs: 1500, dDurationMs: 100, aAppend: 1, segs: [{ utf8: '\n' }] }, { tStartMs: 1600, dDurationMs: 4000, segs: [{ utf8: 'to' }, { utf8: '\n' }, { utf8: 'become' }] }] }) : '' });
    }
    if (url.pathname.startsWith('/media/')) return request.respond({ contentType: 'video/webm', body: fs.readFileSync(path.join(__dirname, url.pathname)) });
    return request.respond({ status: 404 });
  });
  await page.goto('https://m.youtube.com/watch?v=abc');
  await start(page);
  await until(async () => (await line(page, 'first')) === 'so what do you want to become', 12000);
  await until(async () => (await line(page, 'second')) === 'RU so what do you want to become');
  assert.ok(asked.some((search) => search.includes('kind=asr') && search.includes('pot=mark') && search.includes('fmt=json3')), asked.join('\n'));
  // The button that skips an advertisement stays free.
  await page.evaluate(() => document.getElementById('movie_player').classList.add('ad-showing'));
  await until(() => page.evaluate(`getComputedStyle((${host})()).visibility === 'hidden'`));
  assert.equal(await page.evaluate(() => getComputedStyle(document.querySelector('.caption-window')).display), 'none');
});

/** A page over a film that the app plays. */
async function stand(tag = 'video', changes = {}) {
  const name = `/${'fedcba9876543210'.repeat(2)}/`;
  pages[name] = { html: `<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><title>film.mkv</title><style>html,body{margin:0;background:transparent}</style><${tag} data-app></${tag}>` };
  const { page, sent } = await open('<p>x</p>', { fills: true, ...changes });
  await page.goto(site + name);
  await until(() => sent.some((message) => message.action === 'hello'));
  const tell = (message) => page.evaluate((text) => window.__tell(JSON.parse(text)), JSON.stringify(message));
  const state = { type: 'media', time: 1, seek: 0, duration: 100, paused: false, moves: false, ended: false, speed: 1, ready: 20, width: 1600, height: 900 };
  const play = (more) => tell({ ...state, ...more });
  await play();
  await until(() => inside(page, () => true));
  // The buttons slide to their places.
  await pause(300);
  const asked = (action) => sent.filter((message) => message.type === 'media' && message.action === action);
  return { page, sent, tell, play, asked };
}

test('a film that the app plays behind the page has the same buttons', async () => {
  const { page, play, asked } = await stand();
  assert.equal(await page.evaluate(() => getComputedStyle(document.querySelector('video')).backgroundColor), 'rgba(0, 0, 0, 0)');
  await press(page, 'forward');
  await until(() => asked('seek').length);
  assert.deepEqual([asked('seek')[0].time, asked('seek')[0].number], [11, 1]);
  // An answer from before the jump does not move the bar back.
  await play({ time: 1.2 });
  const time = () => page.evaluate(() => document.querySelector('video').currentTime);
  assert.equal(await time(), 11);
  await play({ time: 11.5, seek: 1 });
  assert.equal(await time(), 11.5);
  await play({ time: 12, seek: 1, moves: true });
  await pause(300);
  assert.ok(await time() > 12.2);
  await press(page, 'pause');
  await until(() => asked('pause').length);
  assert.equal(await page.evaluate(() => document.querySelector('video').paused), true);
});

test('subtitles inside of a film come while it plays, with the translation of the film itself or of the app', async () => {
  const { page, tell, play, asked } = await stand('video', { lines: 2 });
  await tell({ type: 'track', key: 'inside 3', name: '', language: 'en' });
  await tell({ type: 'cues', key: 'inside 3', cues: [[0, 5, 'Hello <i>there</i>']] });
  await until(async () => (await line(page, 'first')) === 'Hello there' && (await line(page, 'second')) === 'RU Hello there');
  await tell({ type: 'track', key: 'inside 4', name: 'Full', language: 'ru' });
  await tell({ type: 'cues', key: 'inside 4', cues: [[0, 5, 'Привет']] });
  await until(async () => (await line(page, 'first')) === 'Hello there' && (await line(page, 'second')) === 'Привет');
  await tell({ type: 'cues', key: 'inside 3', cues: [[5, 9, 'Good bye']] });
  await play({ time: 6 });
  await until(async () => (await line(page, 'first')) === 'Good bye');
  await tell({ type: 'sounds', sounds: [{ language: 'ru', name: '', isOn: true }, { language: 'en', name: 'Original', isOn: false }] });
  await press(page, 'subtitles');
  await inside(page, (root) => [...root.querySelectorAll('.panel button')].find((element) => element.textContent === 'English (Original)').click());
  await until(() => asked('sound').length);
  assert.equal(asked('sound')[0].index, 1);
});

test('two fingers make the picture bigger and it stays so', async () => {
  const { page, asked, play } = await stand();
  const touch = (type, ...points) => page._client().send('Input.dispatchTouchEvent', { type, touchPoints: points.map(([x, y], id) => ({ x, y, id })) });
  await touch('touchStart', [180, 350], [220, 350]);
  await touch('touchMove', [140, 350], [260, 350]);
  await touch('touchEnd');
  await until(() => asked('zoom').length);
  const last = () => asked('zoom').at(-1);
  assert.ok(Math.abs(last().scale - 3) < 0.01 && Math.abs(last().x) < 0.01, JSON.stringify(last()));
  // One finger moves it, but not past its edge: 400 * (3 - 1) / 2 is the whole way.
  await touch('touchStart', [300, 350]);
  await touch('touchMove', [200, 350]);
  await touch('touchEnd');
  await until(() => last().x < 0);
  assert.ok(Math.abs(last().x + 0.25) < 0.01, JSON.stringify(last()));
  for (let i = 0; i < 5; i++) { await touch('touchStart', [390, 350]); await touch('touchMove', [10, 350]); await touch('touchEnd'); }
  await until(() => Math.abs(last().x + 1) < 0.01);
  const count = asked('zoom').length;
  await play({ time: 30 });
  await pause(200);
  assert.equal(asked('zoom').length, count);
  assert.equal(await inside(page, (root) => root.querySelector('[aria-label=usual_size]').textContent), '300%');
  await press(page, 'usual_size');
  await until(() => last().scale === 1);
  assert.equal(last().x, 0);
});
