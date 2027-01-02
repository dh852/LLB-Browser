// The app's own player over the videos and sounds of a page, with subtitles in one or two languages.
// Runs in every frame before the scripts of the page. The video stays where the site has put it, only the buttons are ours.
(() => {
  // Taken away before the page can see it, so that the page has no way to the app.
  const port = window.__llbPort;
  try {
    if (!delete window.__llbPort) Object.defineProperty(window, '__llbPort', { value: undefined });
  } catch (e) { /* checked below */ }
  if (!port || window.__llbPort || !HTMLElement.prototype.showPopover) return;
  if (!/^(https?|file|data|blob|about):/.test(location.protocol)) return;

  let setup = null;
  let waiting = [];
  let lastId = 0;
  const answers = new Map();
  const send = (type, data) => port.postMessage(JSON.stringify({ ...data, type }));
  const ask = (type, data) => new Promise((done) => {
    const id = ++lastId;
    answers.set(id, done);
    send(type, { ...data, id });
  });
  // Asked again at every start, because the settings may have changed.
  const getSetup = () => new Promise((done) => { waiting.push(done); send('setup'); });
  port.onmessage = (event) => {
    let message;
    try { message = JSON.parse(event.data); } catch (e) { return; }
    if (message.type === 'setup') {
      setup = message;
      const all = waiting;
      waiting = [];
      for (const done of all) done();
    } else if (message.type === 'resume') {
      for (const player of players.values()) player.goOn();
    } else if (local && local.hear(message)) {
      // The app that plays the file has said something.
    } else if (answers.has(message.id)) {
      answers.get(message.id)(message);
      answers.delete(message.id);
    }
  };
  const say = (name) => (setup.texts && setup.texts[name]) || name;

  // ---- Subtitles: every kind of them becomes a list of { start, end, text } in seconds.

  const clean = (text) => text.replace(/<br\s*\/?>/gi, ' ').replace(/<[^>]*>/g, '').replace(/\{\\[^}]*\}/g, '').replace(/&nbsp;|\u00a0/g, ' ').replace(/&lt;/g, '<').replace(/&gt;/g, '>')
    .replace(/&quot;/g, '"').replace(/&#39;|&apos;/g, "'").replace(/&lrm;|&rlm;|\u200b/g, '').replace(/&amp;/g, '&').replace(/\s+/g, ' ').trim();
  const seconds = (text) => text.replace(',', '.').split(':').reduce((sum, part) => sum * 60 + parseFloat(part), 0);

  /** WebVTT and SubRip differ only in details that do not matter here. */
  function parseLines(source) {
    const cues = [];
    const time = /((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})\s*-->\s*((?:\d+:)?\d{1,2}:\d{2}[.,]\d{1,3})/;
    for (const block of source.replace(/^\ufeff/, '').replace(/\r\n?/g, '\n').split(/\n[ \t]*\n/)) {
      const lines = block.split('\n');
      const at = lines.findIndex((line) => time.test(line));
      if (at < 0) continue;
      const [, start, end] = time.exec(lines[at]);
      const text = clean(lines.slice(at + 1).join('\n'));
      if (text) cues.push({ start: seconds(start), end: seconds(end), text });
    }
    // Pictures for the seek bar come in the same format.
    if (cues.length && cues.every((cue) => /#xywh=|\.(jpe?g|png|webp)$/i.test(cue.text))) return [];
    return tidy(cues);
  }

  /** In the order of time. Captions that repeat the line before, as rolling ones do, are joined with it. */
  function tidy(cues) {
    const list = cues.filter((cue) => cue.text && cue.end > cue.start).sort((a, b) => a.start - b.start);
    const result = [];
    for (const cue of list) {
      const last = result[result.length - 1];
      if (last && last.text === cue.text && cue.start - last.end < 0.3) last.end = Math.max(last.end, cue.end);
      else if (last && Math.abs(last.start - cue.start) < 0.05 && Math.abs(last.end - cue.end) < 0.05) last.text += ` ${cue.text}`;
      else result.push({ ...cue });
    }
    return result;
  }

  /** YouTube's own format. Automatic captions come word by word and are put together into phrases. */
  function parseEvents(source, isAutomatic) {
    const events = (JSON.parse(source).events || []).filter((event) => event.segs);
    if (!isAutomatic) {
      return tidy(events.map((event) => ({
        start: event.tStartMs / 1000, end: (event.tStartMs + (event.dDurationMs || 0)) / 1000, text: clean(event.segs.map((seg) => seg.utf8 || '').join('')),
      })));
    }
    const words = [];
    for (const event of events) {
      const end = (event.tStartMs + (event.dDurationMs || 0)) / 1000;
      // Words bring the space before them along, but the first one of a line does not.
      let gap = ' ';
      for (const seg of event.segs) {
        if (!seg.utf8) continue;
        if (seg.utf8.trim()) words.push({ start: (event.tStartMs + (seg.tOffsetMs || 0)) / 1000, end, text: (gap + seg.utf8).replace(/\s+/g, ' ') });
        gap = seg.utf8.trim() ? '' : ' ';
      }
    }
    return phrases(words);
  }

  function phrases(words) {
    const result = [];
    let phrase = null;
    words.forEach((word, i) => {
      const next = words[i + 1];
      if (!phrase) phrase = { start: word.start, end: word.end, text: '' };
      // Chinese, Japanese and Thai do without spaces.
      phrase.text += /[\p{sc=Han}\p{sc=Hira}\p{sc=Kana}\p{sc=Thai}]$/u.test(phrase.text) ? word.text.trimStart() : word.text;
      const pause = next ? next.start - word.start : Infinity;
      const isEnd = /[.!?…。！？]["'”’)]*\s*$/.test(word.text);
      const isLong = phrase.text.length > 70 || (phrase.text.length > 45 && (pause > 0.6 || /[,;:]\s*$/.test(word.text)));
      if (!next || isEnd || isLong || pause > 1.6) {
        phrase.end = Math.max(phrase.start + 0.4, Math.min(next ? next.start : word.end, word.start + 3));
        phrase.text = clean(phrase.text);
        if (phrase.text) result.push(phrase);
        phrase = null;
      }
    });
    return result;
  }

  // Players load subtitle files by themselves; the browser remembers their addresses.
  const seenFiles = new Set();
  const seenCaptions = [];
  try {
    new PerformanceObserver((list) => {
      for (const { name } of list.getEntries()) {
        if (name.includes('/api/timedtext')) seenCaptions.push(name);
        else if (/\.(vtt|srt)(\?|#|$)/i.test(name) && seenFiles.size < 40) seenFiles.add(name);
      }
    }).observe({ type: 'resource', buffered: true });
  } catch (e) { /* only the tracks of the video are known then */ }

  const load = async (address) => {
    const answer = await fetch(address, { credentials: 'same-origin' }).catch(() => null);
    return answer && answer.ok ? answer.text() : '';
  };
  const base = (code) => (code || '').toLowerCase().split(/[-_]/)[0];
  const languageName = (code) => {
    try { return new Intl.DisplayNames([setup.ui || 'en'], { type: 'language' }).of(code); } catch (e) { return code; }
  };

  const youtube = {
    isHere: /(^|\.)youtube(-nocookie)?\.com$/.test(location.hostname),
    player: () => document.getElementById('movie_player'),
    answer() {
      const player = this.player();
      try { return (player && player.getPlayerResponse && player.getPlayerResponse()) || window.ytInitialPlayerResponse; } catch (e) { return null; }
    },
    id() { return this.isHere ? ((this.answer() || {}).videoDetails || {}).videoId : undefined; },
    /** The endless row of short clips. Usual videos can stand upright as well. */
    isRow() { return this.isHere && location.pathname.startsWith('/shorts'); },
    shows: () => !!document.querySelector('.html5-video-player.ad-showing, .html5-video-player.ad-interrupting'),
    /** Its own captions would say the same beside ours. */
    hideLines(isOn) {
      if (!this.isHere || !!this.sheet === isOn) return;
      if (isOn) {
        this.sheet = new CSSStyleSheet();
        this.sheet.replaceSync('.caption-window, .ytp-caption-window-container { display: none !important; }');
        document.adoptedStyleSheets = [...document.adoptedStyleSheets, this.sheet];
      } else {
        document.adoptedStyleSheets = document.adoptedStyleSheets.filter((one) => one !== this.sheet);
        this.sheet = null;
      }
    },
    /** The site's player proves with an own mark that it is the one who asks, so its request is waited for and followed. */
    async mark(id, track) {
      const find = () => seenCaptions.map((address) => new URL(address, location.href)).reverse().find((url) => url.searchParams.get('v') === id && url.searchParams.has('pot'));
      if (find()) return find();
      const player = this.player();
      if (!player || !player.setOption) return null;
      try {
        player.loadModule('captions');
        player.setOption('captions', 'track', { languageCode: track.languageCode });
        for (let i = 0; i < 40 && !find(); i++) await new Promise((done) => { setTimeout(done, 150); });
        // Its own captions would stand under ours.
        player.setOption('captions', 'track', {});
      } catch (e) { /* the player has changed */ }
      return find();
    },
    tracks() {
      const answer = this.answer();
      const id = this.id();
      const found = (((answer || {}).captions || {}).playerCaptionsTracklistRenderer || {}).captionTracks || [];
      return found.map((track) => {
        const isAutomatic = track.kind === 'asr';
        return {
          key: `yt ${track.vssId || track.languageCode}`, language: track.languageCode, isAutomatic,
          name: languageName(track.languageCode) + (isAutomatic ? ` (${say('automatic')})` : ''),
          async cues() {
            const url = new URL(track.baseUrl, location.href);
            const mark = await youtube.mark(id, track);
            if (mark) for (const [name, value] of mark.searchParams) if (!url.searchParams.has(name) && name !== 'tlang') url.searchParams.set(name, value);
            url.searchParams.set('fmt', 'json3');
            let source = await load(url.href);
            // The very request of the site's player, if it was for the same captions.
            if (!source && mark && mark.searchParams.get('lang') === track.languageCode && (mark.searchParams.get('kind') === 'asr') === isAutomatic) source = await load(mark.href);
            return source ? parseEvents(source, isAutomatic) : [];
          },
        };
      });
    },
  };

  /**
   * A file of the phone. The app plays it behind this page, because it knows more kinds of files than the browser does,
   * and the empty element of the page stands for it here: it has the time and the buttons of the real one.
   */
  class Local {
    constructor(media) {
      this.media = media;
      this.tracks = [];
      this.sounds = [];
      this.seeks = 0;
      this.state = { time: 0, duration: 0, paused: true, moves: false, ended: false, speed: 1, ready: 0, width: 0, height: 0 };
      this.at = performance.now();
      const { state } = this;
      const tell = (name) => media.dispatchEvent(new Event(name));
      const put = (name, get, set) => Object.defineProperty(media, name, { get, set, configurable: true });
      put('paused', () => state.paused);
      put('ended', () => state.ended);
      put('duration', () => state.duration || NaN);
      put('videoWidth', () => state.width);
      put('videoHeight', () => state.height);
      put('currentSrc', () => location.href);
      put('buffered', () => ({ length: 1, start: () => 0, end: () => state.ready }));
      put('playbackRate', () => state.speed, (speed) => { this.hold(); state.speed = speed; this.do('speed', { speed }); });
      put('currentTime', () => this.now(), (time) => { this.hold(time); this.do('seek', { time, number: ++this.seeks }); tell('seeking'); });
      media.play = async () => { this.hold(); state.paused = state.ended = false; this.do('play'); tell('play'); };
      media.pause = () => { this.hold(); state.paused = true; state.moves = false; this.do('pause'); tell('pause'); };
      this.do('hello');
    }

    do(action, more) { send('media', { action, ...more }); }

    /** Between two messages of the app the time goes on by itself. */
    now() {
      const { state } = this;
      const time = state.moves ? state.time + (performance.now() - this.at) / 1000 * state.speed : state.time;
      return state.duration ? Math.min(state.duration, time) : time;
    }

    hold(time = this.now()) {
      this.state.time = time;
      this.at = performance.now();
    }

    hear(message) {
      if (message.type === 'media') this.follow(message);
      else if (message.type === 'sounds') {
        this.sounds = message.sounds;
        for (const player of players.values()) player.renderPanel();
      } else if (message.type === 'track') this.add(message);
      else if (message.type === 'cues') this.addCues(message);
      else if (message.type === 'lines-end') {
        for (const track of this.tracks) track.finish();
      } else return false;
      return true;
    }

    follow(message) {
      const { media, state } = this;
      const wasPaused = state.paused;
      // What the app said before it heard of the last jump is out of date.
      const time = message.seek === this.seeks ? message.time : this.now();
      for (const name of ['duration', 'paused', 'moves', 'ended', 'speed', 'ready', 'width', 'height']) state[name] = message[name];
      this.hold(time);
      if (wasPaused !== state.paused) media.dispatchEvent(new Event(state.paused ? 'pause' : 'play'));
      look(media, true);
    }

    add({ key, name, language, isForced, isAutomatic, text }) {
      if (this.tracks.some((track) => track.key === key)) return;
      const called = language ? languageName(language) : say('unknown_language');
      const track = { key, language, isForced, isAutomatic, name: name && name !== called ? `${called} (${name})` : called, parts: [], list: text === undefined ? [] : parseLines(text) };
      const isReady = new Promise((done) => { track.start = done; });
      track.finish = () => { track.isWhole = true; track.start(); };
      if (text !== undefined) track.finish();
      track.cues = async () => { await isReady; return track.list; };
      this.tracks.push(track);
      for (const player of players.values()) player.trackCame();
    }

    /** They come little by little, from the beginning of the file to its end. */
    addCues({ key, cues }) {
      const track = this.tracks.find((one) => one.key === key);
      if (!track) return;
      track.parts.push(...cues.map(([start, end, text]) => ({ start, end, text: clean(text) })));
      track.list = tidy(track.parts);
      track.start();
      for (const player of players.values()) player.trackGrew(track);
    }
  }
  let local = null;

  /** All subtitles that this video has. */
  function tracksOf(media, own) {
    const list = [...own];
    if (youtube.isHere) list.push(...youtube.tracks());
    if (local) list.push(...local.tracks);
    for (const [i, track] of [...media.textTracks].entries()) {
      if (track.kind !== 'subtitles' && track.kind !== 'captions') continue;
      list.push({
        key: `track ${i} ${track.language} ${track.label}`, language: track.language, name: track.label || languageName(track.language || 'und'), track,
        async cues() {
          // Hidden tracks are loaded but not drawn by the browser.
          if (track.mode !== 'hidden') track.mode = 'hidden';
          for (let i2 = 0; i2 < 30 && !(track.cues && track.cues.length); i2++) await new Promise((done) => { setTimeout(done, 100); });
          return tidy([...(track.cues || [])].map((cue) => ({ start: cue.startTime, end: cue.endTime, text: clean(cue.text || '') })));
        },
      });
    }
    const known = new Set([...media.querySelectorAll('track')].map((element) => element.src));
    const files = [...seenFiles].filter((name) => !known.has(name));
    // Dozens of them are parts of one stream, which the player shows through the tracks above.
    if (files.length <= 12) {
      for (const address of files) {
        const file = decodeURIComponent(address.split(/[?#]/)[0].split('/').pop()).replace(/\.\w+$/, '');
        const code = (/(?:^|[._\- ])([a-z]{2})(?:[-_][A-Za-z]{2,4})?$/.exec(file) || [])[1] || '';
        list.push({ key: address, language: code, name: code ? `${languageName(code)} (${file})` : file, cues: async () => parseLines(await load(address)) });
      }
    }
    return list;
  }

  // ---- The look.

  const BUTTONS = `
    :host { all: initial; }
    * { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }
    button { all: unset; box-sizing: border-box; cursor: pointer; display: inline-flex; align-items: center; justify-content: center; min-width: 42px; height: 42px; border-radius: 21px; font: 500 14px Roboto, system-ui, sans-serif; color: #fff; }
    button:active { background: #fff3; } button.on { color: #cdb0ea; }
    svg { width: 24px; height: 24px; fill: currentColor; display: block; }
    .swap { flex: none; gap: 6px; height: 34px; padding: 0 12px 0 8px; background: #0009; font-size: 12px; white-space: nowrap; } .swap svg { width: 20px; height: 20px; }
    [hidden] { display: none !important; }`;
  const STYLE = `${BUTTONS}
    .all { position: absolute; inset: 0; overflow: hidden; color: #fff; font: 14px/1.35 Roboto, system-ui, sans-serif; user-select: none; -webkit-user-select: none; touch-action: manipulation; }
    .full .all { background: transparent; }
    .shade { position: absolute; inset: 0; background: linear-gradient(#000a, #0003 30%, #0003 65%, #000b); transition: opacity .18s; pointer-events: none; }
    .top, .bottom { position: absolute; left: 0; right: 0; display: flex; align-items: center; transition: opacity .18s; }
    .top { top: 0; padding: 4px 6px 0 8px; }
    .bottom { bottom: 0; padding: 0 6px 2px 12px; gap: 8px; }
    .full .top { padding-top: 12px; } .full .bottom { padding-bottom: 14px; }
    .title { flex: 1; overflow: hidden; white-space: nowrap; text-overflow: ellipsis; font-weight: 500; }
    .middle { position: absolute; left: 50%; top: var(--middle, 42%); transform: translate(-50%, -50%) scale(var(--scale, 1)); display: flex; align-items: center; gap: 22px; transition: opacity .18s, top .18s, transform .18s; }
    .full .middle { gap: 38px; top: var(--middle, 50%); }
    .quiet .shade, .quiet .top, .quiet .bottom, .quiet .middle { opacity: 0; pointer-events: none; }
    .full .swap { padding: 0; min-width: 34px; margin-right: 10px; } .full .swap span { display: none; }
    .play { width: 58px; height: 58px; border-radius: 29px; background: #0008; } .play svg { width: 34px; height: 34px; }
    .time { font-variant-numeric: tabular-nums; font-size: 12px; white-space: nowrap; }
    input { flex: 1; min-width: 40px; height: 32px; margin: 0; appearance: none; -webkit-appearance: none; background: none; touch-action: none; }
    input::-webkit-slider-runnable-track { height: 4px; border-radius: 2px; background: linear-gradient(to right, #cdb0ea var(--done, 0%), #fff9 var(--done, 0%), #fff9 var(--ready, 0%), #fff4 var(--ready, 0%)); }
    input::-webkit-slider-thumb { appearance: none; -webkit-appearance: none; width: 16px; height: 16px; margin-top: -6px; border-radius: 8px; background: #fff; }
    .lines { position: absolute; left: 3%; right: 3%; bottom: 8px; display: flex; flex-direction: column; align-items: center; gap: 4px; text-align: center; pointer-events: none; transition: transform .18s; }
    .lines div { max-width: 100%; padding: 2px 10px; border-radius: 8px; background: #000b; pointer-events: auto; font-size: var(--size, 16px); line-height: 1.35; overflow-wrap: anywhere; }
    .lines div:empty { display: none; }
    .first { color: #98f5c8; } .second { color: #fff; }
    .first span { border-radius: 4px; } .first span.saved { color: #ffb066; font-weight: 700; } .first span.held { background: #cdb0ea; color: #2a1140; }
    .loud .lines { transform: translateY(-40px); }
    .full.tall .lines { bottom: auto; top: var(--under, 60%); gap: 14px; transform: none; } .full.tall .lines div { padding: 8px 14px; }
    .panel { position: absolute; right: 6px; top: 6px; bottom: 6px; width: min(320px, calc(100% - 12px)); overflow-y: auto; overscroll-behavior: contain; background: #212226f5; border-radius: 14px; padding: 6px 0; touch-action: pan-y; }
    .full .panel { top: auto; bottom: 74px; right: 12px; max-height: 65%; }
    .panel h4 { margin: 0; padding: 8px 16px 4px; font: 500 12px Roboto, system-ui, sans-serif; color: #b9bcc6; }
    .panel p { margin: 0; padding: 6px 16px 10px; color: #d5d7de; }
    .panel button { display: flex; width: 100%; height: auto; min-height: 42px; justify-content: flex-start; border-radius: 0; padding: 8px 16px; font-weight: 400; }
    .panel button.on::after { content: '✓'; margin-left: auto; padding-left: 10px; }
    .hop { position: absolute; top: 50%; padding: 8px 14px; border-radius: 20px; background: #0009; transform: translateY(-50%); font-weight: 500; }
    .sound .shade { background: #212226; } .sound .middle, .sound .hop { display: none; }
    .sound .all { border-radius: 16px; } .sound .lines { bottom: 88px; transform: none; }`;
  const PICTURES = {
    play: 'M8 5v14l11-7z', pause: 'M6 5h4v14H6zM14 5h4v14h-4z', close: 'M19 6.4 17.6 5 12 10.6 6.4 5 5 6.4 10.6 12 5 17.6 6.4 19 12 13.4 17.6 19 19 17.6 13.4 12z',
    back: 'M12 5V1L7 6l5 5V7a6 6 0 1 1-6 6H4a8 8 0 1 0 8-8z', forward: 'M12 5V1l5 5-5 5V7a6 6 0 1 0 6 6h2a8 8 0 1 1-8-8z',
    full: 'M7 14H5v5h5v-2H7zM5 10h2V7h3V5H5zM17 17h-3v2h5v-5h-2zM14 5v2h3v3h2V5z', small: 'M5 16h3v3h2v-5H5zM8 8H5v2h5V5H8zM14 19h2v-3h3v-2h-5zM16 8V5h-2v5h5V8z',
    lines: 'M19 4H5a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6a2 2 0 0 0-2-2zM5 11h4v2H5zM15 17H5v-2h10zM19 17h-2v-2h2zM19 13h-8v-2h8z',
    swap: 'M6.99 11 3 15l3.99 4v-3H14v-2H6.99v-3zM21 9l-3.99-4v3H10v2h7.01v3L21 9z',
    again: 'M7 7h10v3l4-4-4-4v3H5v6h2zM17 17H7v-3l-4 4 4 4v-3h12v-6h-2z', turn: 'M16.48 2.52c3.27 1.55 5.61 4.72 5.97 8.48h1.5C23.44 4.84 18.29 0 12 0l-.66.03 3.81 3.81 1.33-1.32zm-6.25-.77c-.59-.59-1.54-.59-2.12 0L1.75 8.11c-.59.59-.59 1.54 0 2.12l12.02 12.02c.59.59 1.54.59 2.12 0l6.36-6.36c.59-.59.59-1.54 0-2.12L10.23 1.75zm4.6 19.44L2.81 9.17l6.36-6.36 12.02 12.02-6.36 6.36zm-7.31.29C4.25 19.94 1.91 16.76 1.55 13H.05C.56 19.16 5.71 24 12 24l.66-.03-3.81-3.81-1.33 1.32z',
  };
  /** Without markup from text, which some sites forbid. */
  function make(name, className, ...children) {
    const element = document.createElement(name);
    if (className) element.className = className;
    element.append(...children);
    return element;
  }
  function picture(name) {
    const svg = document.createElementNS('http://www.w3.org/2000/svg', 'svg');
    svg.setAttribute('viewBox', '0 0 24 24');
    const path = document.createElementNS('http://www.w3.org/2000/svg', 'path');
    path.setAttribute('d', PICTURES[name]);
    svg.append(path);
    return svg;
  }
  function button(icon, label, action, className = '') {
    const element = make('button', className, PICTURES[icon] ? picture(icon) : icon);
    element.setAttribute('aria-label', say(label));
    element.addEventListener('click', action);
    return element;
  }
  function swapButton(label, action) {
    const element = button('swap', label, action, 'swap');
    element.append(make('span', '', say(label)));
    return element;
  }
  const clock = (time) => {
    if (!Number.isFinite(time)) return '';
    const all = Math.max(0, Math.floor(time));
    const two = (n) => String(n).padStart(2, '0');
    const hours = Math.floor(all / 3600);
    return hours ? `${hours}:${two(Math.floor(all / 60) % 60)}:${two(all % 60)}` : `${Math.floor(all / 60)}:${two(all % 60)}`;
  };
  function wordsIn(text, language) {
    try {
      return [...new Intl.Segmenter(language || undefined, { granularity: 'word' }).segment(text)].map((part) => ({ text: part.segment, at: part.index, isWord: part.isWordLike }));
    } catch (e) {
      return [...text.matchAll(/[\p{L}\p{M}\p{N}'’-]+|[^\p{L}\p{M}\p{N}'’-]+/gu)].map((match) => ({ text: match[0], at: match.index, isWord: /\p{L}/u.test(match[0]) }));
    }
  }

  // ---- The player.

  const players = new Map();
  const fill = Element.prototype.requestFullscreen;
  /** Where the reader wants the site's own player: for this video, not for the next one that the site shows in the same place. */
  const refused = new WeakMap();
  const keyOf = (media) => youtube.id() || media.currentSrc;
  const HOPS = 10;

  /** The site does not hear about touches of our buttons. */
  function keepTouches(host) {
    for (const name of ['click', 'dblclick', 'pointerdown', 'pointerup', 'mousedown', 'mouseup', 'touchstart', 'touchend', 'touchmove', 'contextmenu', 'keydown']) {
      host.addEventListener(name, (event) => event.stopPropagation(), { passive: true });
    }
  }
  const setter = (host) => (name, value) => { if (host.style.getPropertyValue(name) !== value) host.style.setProperty(name, value, 'important'); };
  /** The styles of the site for its own elements must not change ours. */
  function bare(set) {
    set('display', 'block');
    set('z-index', '2147483647');
    for (const name of ['margin', 'padding', 'border']) set(name, '0');
    set('background', 'transparent');
    set('pointer-events', 'auto');
    set('max-width', 'none');
    set('max-height', 'none');
    set('overflow', 'visible');
  }

  /** The smallest part of the page that holds both the video and what the site has put over it. */
  function findParent(media, host) {
    const box = media.getBoundingClientRect();
    const root = media.getRootNode();
    const top = root.elementFromPoint ? root.elementFromPoint(box.left + box.width / 2, box.top + box.height / 2) : null;
    let parent = media.parentElement || root;
    if (!top || top === host || top === media) return parent;
    let common = parent;
    while (common && !common.contains(top)) common = common.parentElement;
    if (!common || common === document.body || common === document.documentElement) return parent;
    const size = common.getBoundingClientRect();
    // Something much bigger is the page itself, and what covers the video there is not a part of its player,
    // unless the player has been spread over the whole window.
    return size.width * size.height <= box.width * box.height * 2.2 || getComputedStyle(common).position === 'fixed' ? common : parent;
  }

  // ---- The way back from the site's player to this one: a button in its top left corner.

  const offers = new Map();
  class Offer {
    constructor(media) {
      this.media = media;
      this.key = keyOf(media);
      this.host = document.createElement('div');
      this.host.dataset.llbPlayer = '';
      const root = this.host.attachShadow({ mode: 'closed' });
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(BUTTONS);
      root.adoptedStyleSheets = [sheet];
      this.button = swapButton('own_player', () => { refused.delete(media); this.remove(); look(media, true); });
      root.append(this.button);
      keepTouches(this.host);
      this.touched = (event) => {
        const box = media.getBoundingClientRect();
        if (event.clientX >= box.left && event.clientX <= box.right && event.clientY >= box.top && event.clientY <= box.bottom) this.seenAt = Date.now();
      };
      document.addEventListener('pointerdown', this.touched, true);
      this.seenAt = Date.now();
      this.lifts = 0;
      this.timer = setInterval(() => this.tick(), 200);
      this.tick();
    }

    remove() {
      clearInterval(this.timer);
      document.removeEventListener('pointerdown', this.touched, true);
      this.host.remove();
      offers.delete(this.media);
    }

    /** It comes and goes together with the buttons of the site. */
    tick() {
      const { media, host } = this;
      if (!media.isConnected || youtube.isRow() || keyOf(media) !== this.key) return this.remove();
      const box = media.getBoundingClientRect();
      const isShown = (media.paused || Date.now() - this.seenAt < 4000) && !(youtube.isHere && youtube.shows()) && box.width >= 200;
      const set = setter(host);
      bare(set);
      set('position', 'absolute');
      set('width', 'max-content');
      set('height', '34px');
      set('visibility', isShown ? 'visible' : 'hidden');
      if (!isShown) return;
      if (!host.isConnected) findParent(media, host).append(host);
      if (!host.style.left) { set('left', '0px'); set('top', '0px'); }
      // On the whole screen sites keep the name of the video in this corner.
      const [left, top] = [box.left + 8, box.top + (document.fullscreenElement ? 64 : 8)];
      const mine = host.getBoundingClientRect();
      if (Math.abs(mine.left - left) > 0.6) set('left', `${Math.round(parseFloat(host.style.left) + left - mine.left)}px`);
      if (Math.abs(mine.top - top) > 0.6) set('top', `${Math.round(parseFloat(host.style.top) + top - mine.top)}px`);
      const [x, y] = [left + 20, top + 17];
      if (x < 0 || y < 0 || x > innerWidth || y > innerHeight || this.lifts > 5) return;
      if (host.getRootNode().elementFromPoint(x, y) === host) return;
      // The site has drawn itself anew over the button.
      this.lifts++;
      host.style.left = '';
      host.remove();
    }
  }
  function offer(media) { if (!offers.has(media) && media instanceof HTMLVideoElement) offers.set(media, new Offer(media)); }

  class Player {
    constructor(media) {
      this.media = media;
      this.isSound = !(media instanceof HTMLVideoElement);
      this.hadControls = media.controls;
      this.own = [];
      this.first = this.second = null;
      this.firstCues = this.secondCues = [];
      this.translated = new Map();
      this.pausedForWord = false;
      this.build();
      this.listen();
      // A file from the phone has a page of its own, which is on the whole screen already.
      if (setup.fills && !this.isSound) {
        this.isFull = true;
        document.documentElement.append(this.host);
        this.fullButton.hidden = true;
      }
      this.place();
      this.wake();
      if (setup.speed && setup.speed !== 1) media.playbackRate = setup.speed;
      this.syncFull();
      this.source = media.currentSrc;
      this.video = youtube.id();
      if (setup.lines > 0) this.startLines();
      this.timer = setInterval(() => this.tick(), 100);
      this.tick();
    }

    build() {
      this.host = document.createElement('div');
      this.host.dataset.llbPlayer = '';
      const root = this.host.attachShadow({ mode: 'closed' });
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(STYLE);
      root.adoptedStyleSheets = [sheet];
      this.title = make('div', 'title');
      this.linesButton = button('lines', 'subtitles', () => this.openLines());
      this.speedButton = button('1x', 'speed', () => this.openSpeed());
      this.refuse = button('close', 'close', () => { if (setup.fills) { this.media.pause(); send('leave'); return; } refused.set(this.media, keyOf(this.media)); this.remove(); });
      this.swap = swapButton('site_player', () => { refused.set(this.media, keyOf(this.media)); this.remove(); offer(this.media); });
      // A sound has no picture of the site to go back to, and a file from the phone has no site.
      const hasSite = !this.isSound && !setup.fills;
      this.swap.hidden = !hasSite;
      this.refuse.hidden = hasSite;
      this.usual = button('', 'usual_size', () => { this.zoomTo(1, 0, 0); this.wake(); }, 'on');
      this.usual.hidden = true;
      this.top = make('div', 'top', this.swap, this.title, this.usual, this.linesButton, this.speedButton, this.refuse);
      this.playButton = button('play', 'play', () => this.toggle(), 'play');
      this.middle = make('div', 'middle', button('back', 'back', () => this.hop(-HOPS)), this.playButton, button('forward', 'forward', () => this.hop(HOPS)));
      this.now = make('div', 'time');
      this.end = make('div', 'time');
      this.bar = document.createElement('input');
      this.bar.type = 'range';
      this.bar.min = 0;
      this.bar.max = 1000;
      this.bar.setAttribute('aria-label', say('place'));
      this.again = button('again', 'again', () => this.repeat());
      this.turn = button('turn', 'turn', () => send('turn'));
      this.fullButton = button('full', 'full', () => this.toggleFull());
      if (!document.fullscreenEnabled || this.isSound) this.fullButton.hidden = true;
      if (this.isSound) this.playSmall = button('play', 'play', () => this.toggle());
      this.bottom = make('div', 'bottom', ...(this.isSound ? [this.playSmall] : []), this.now, this.bar, this.end, this.again, this.turn, this.fullButton);
      this.firstLine = make('div', 'first');
      this.secondLine = make('div', 'second');
      this.lines = make('div', 'lines', this.firstLine, this.secondLine);
      this.panel = make('div', 'panel');
      this.panel.hidden = true;
      this.surface = make('div', 'all', make('div', 'shade'), this.lines, this.top, this.middle, this.bottom, this.panel);
      this.frame = make('div', this.isSound ? 'sound' : '', this.surface);
      root.append(this.frame);
    }

    listen() {
      // The site does not hear about touches of our buttons.
      keepTouches(this.host);
      this.on = (target, name, action) => {
        target.addEventListener(name, action);
        (this.undo = this.undo || []).push(() => target.removeEventListener(name, action));
      };
      this.surface.addEventListener('click', (event) => this.tap(event));
      if (setup.fills && !this.isSound) this.listenZoom();
      const drag = () => {
        this.isDragging = true;
        this.wake();
        const to = this.bar.value / 1000 * this.media.duration;
        this.now.textContent = clock(to);
        this.bar.style.setProperty('--done', `${this.bar.value / 10}%`);
      };
      this.bar.addEventListener('input', drag);
      this.bar.addEventListener('change', () => {
        this.isDragging = false;
        if (Number.isFinite(this.media.duration)) this.media.currentTime = this.bar.value / 1000 * this.media.duration;
        this.tick();
      });
      for (const name of ['play', 'pause', 'ended', 'seeking']) this.on(this.media, name, () => { this.wake(); this.tick(); });
      this.on(this.media, 'loadedmetadata', () => this.renew());
      this.on(this.media.textTracks, 'addtrack', () => { if (setup.lines > 0 && !this.first) this.startLines(); });
      this.on(document, 'fullscreenchange', () => this.syncFull());
    }

    remove() {
      this.closeWord();
      clearInterval(this.timer);
      (this.undo || []).forEach((undo) => undo());
      const wasOurs = this.wantsFull;
      this.wantsFull = false;
      if (this.isFull && !setup.fills) this.leaveFull();
      if (wasOurs && document.fullscreenElement) document.exitFullscreen().catch(() => {});
      youtube.hideLines(false);
      this.host.remove();
      if (this.hadControls) this.media.controls = true;
      players.delete(this.media);
    }

    // -- Where it stands.

    place() {
      const host = this.host;
      const set = setter(host);
      bare(set);
      if (this.isFull) {
        this.spread();
        if (this.raised) this.raise();
        set('position', 'fixed');
        set('left', '0px'); set('top', '0px'); set('bottom', 'auto');
        set('width', '100vw'); set('height', '100vh');
        return;
      }
      if (this.isSound) {
        if (!host.isConnected) document.documentElement.append(host);
        set('position', 'fixed');
        set('left', '8px'); set('top', 'auto'); set('bottom', '8px');
        set('width', 'calc(100vw - 16px)'); set('height', '88px');
        return;
      }
      if (!host.isConnected) findParent(this.media, host).append(host);
      set('position', 'absolute');
      const box = this.media.getBoundingClientRect();
      const mine = host.getBoundingClientRect();
      const px = (value) => `${Math.round(value * 10) / 10}px`;
      if (!host.style.left) { set('left', '0px'); set('top', '0px'); set('width', px(box.width)); set('height', px(box.height)); return this.place(); }
      if (Math.abs(mine.left - box.left) > 0.6) set('left', px(parseFloat(host.style.left) + box.left - mine.left));
      if (Math.abs(mine.top - box.top) > 0.6) set('top', px(parseFloat(host.style.top) + box.top - mine.top));
      if (Math.abs(mine.width - box.width) > 0.6) set('width', px(box.width));
      if (Math.abs(mine.height - box.height) > 0.6) set('height', px(box.height));
    }

    /** Sites draw their players anew; ours has to be on top again. */
    checkTop() {
      if (this.isFull || this.isSound) return;
      if (!this.host.isConnected) return this.place();
      const box = this.media.getBoundingClientRect();
      const [x, y] = [box.left + box.width / 2, box.top + box.height / 2];
      if (box.width < 1 || x < 0 || y < 0 || x > innerWidth || y > innerHeight) return;
      const top = this.host.getRootNode().elementFromPoint(x, y);
      if (top === this.host) { if (Date.now() - this.liftedAt > 3000) this.lifts = 0; return; }
      // A site that insists on its own order wins in the end.
      if (!top || (this.lifts = this.lifts || 0) > 5) return;
      this.lifts++;
      this.liftedAt = Date.now();
      this.host.style.left = '';
      this.host.remove();
      this.place();
    }

    /**
     * The page is what fills the screen, and the video lies on top of it: a video that fills the screen
     * by itself gets the buttons of the browser, which cannot be switched off.
     */
    toggleFull() {
      if (this.isFull) return document.exitFullscreen().catch(() => {});
      this.wantsFull = true;
      return fill.call(document.documentElement, { navigationUI: 'hide' }).catch(() => { this.wantsFull = false; this.fullButton.hidden = true; });
    }

    /** Fills the screen with the video where it is: moved to another place it would start anew. */
    spread() {
      const styles = {
        position: 'fixed', left: '0px', top: '0px', right: 'auto', bottom: 'auto', width: '100vw', height: '100vh', 'max-width': 'none', 'max-height': 'none', 'min-width': '0px', 'min-height': '0px',
        margin: '0px', padding: '0px', border: '0px', transform: 'none', 'object-fit': 'contain', background: local ? 'transparent' : 'black', opacity: '1', display: 'block', visibility: 'visible',
      };
      for (const [name, value] of Object.entries(styles)) {
        if (this.media.style.getPropertyPriority(name) !== 'important') this.media.style.setProperty(name, value, 'important');
      }
    }

    /** The site has filled the screen with its own player, which holds this video. */
    isSiteFull(element) {
      const { media } = this;
      // The browser lets nothing stand over a video that fills the screen by itself.
      if (element === media) return false;
      let node = media;
      while (node && node !== element) node = node.parentNode || node.host;
      if (!node) return false;
      const box = media.getBoundingClientRect();
      // A video that is a small part of what fills the screen stays there.
      return this.isFull || box.width >= innerWidth * 0.9 || box.height >= innerHeight * 0.9;
    }

    /** Whoever has filled the screen, the button of the site or ours, the player on it is the same. */
    syncFull(isAd = false) {
      if (setup.fills || this.isSound) return;
      const element = document.fullscreenElement;
      if (!element) {
        // How the site wants it to look, to be given back later.
        if (!this.isFull) this.oldStyle = this.media.getAttribute('style');
        else this.wantsFull = false;
      }
      // The button that skips an advertisement is under the player.
      const isFull = !!element && !isAd && ((!!this.wantsFull && element === document.documentElement) || this.isSiteFull(element));
      if (isFull && !this.isFull) this.enterFull();
      else if (!isFull && this.isFull) this.leaveFull();
    }

    enterFull() {
      const { host, media } = this;
      this.closeWord();
      this.isFull = true;
      this.raised = [media, host];
      this.spread();
      for (const one of this.raised) one.popover = 'manual';
      this.raise();
      this.place();
      this.showFull();
    }

    /** What is raised last is on top of all, also of what the site has put on the whole screen. */
    raise() {
      if (this.raised.every((one) => one.matches(':popover-open'))) return;
      for (const one of this.raised) {
        if (one.matches(':popover-open')) one.hidePopover();
        if (one.isConnected) one.showPopover();
      }
    }

    leaveFull() {
      const { host, media } = this;
      // The card of a word stands beside its line, which goes to another place now.
      this.closeWord();
      this.isFull = false;
      for (const one of [...this.raised].reverse()) {
        if (one.matches(':popover-open')) one.hidePopover();
        one.removeAttribute('popover');
      }
      if (this.oldStyle === null || this.oldStyle === undefined) media.removeAttribute('style'); else media.setAttribute('style', this.oldStyle);
      host.style.left = '';
      this.lifts = 0;
      this.place();
      this.showFull();
      // Sites measure their video anew.
      setTimeout(() => window.dispatchEvent(new Event('resize')), 60);
    }

    showFull() {
      this.fullButton.replaceChildren(picture(this.isFull ? 'small' : 'full'));
      this.wake();
    }

    // -- The size of the picture: two fingers change it, one moves it, and so it stays until the reader changes it again.

    listenZoom() {
      this.zoom = { scale: 1, x: 0, y: 0 };
      this.surface.style.touchAction = 'none';
      const isOurs = (event) => !event.composedPath().some((element) => element === this.panel || element.localName === 'input');
      const touched = ({ touches: [a, b] }) => (b ? { x: (a.clientX + b.clientX) / 2, y: (a.clientY + b.clientY) / 2, width: Math.hypot(a.clientX - b.clientX, a.clientY - b.clientY) } : { x: a.clientX, y: a.clientY, width: 0 });
      let last = null;
      let isMoving = false;
      const begin = (event) => {
        // Fingers come and go one by one.
        last = event.touches.length && isOurs(event) ? touched(event) : null;
        if (!event.touches.length) isMoving = false;
      };
      this.surface.addEventListener('touchstart', begin, { passive: true });
      for (const name of ['touchend', 'touchcancel']) this.surface.addEventListener(name, begin, { passive: true });
      this.surface.addEventListener('touchmove', (event) => {
        if (!last) return;
        const next = touched(event);
        const isPinch = next.width > 0 && last.width > 0;
        if (!isPinch && this.zoom.scale === 1) return;
        if (!isMoving && !isPinch && Math.hypot(next.x - last.x, next.y - last.y) < 8) return;
        isMoving = true;
        event.preventDefault();
        const scale = Math.min(8, Math.max(1, this.zoom.scale * (isPinch ? next.width / last.width : 1)));
        // What is under the fingers stays under them.
        const part = scale / this.zoom.scale;
        const move = (middle, size, from, to) => to - size / 2 - (from - size / 2 - middle) * part;
        this.zoomTo(scale, move(this.zoom.x, innerWidth, last.x, next.x), move(this.zoom.y, innerHeight, last.y, next.y));
        last = next;
      }, { passive: false });
      this.on(window, 'resize', () => {
        // The same place of the picture stays in the middle of the turned screen.
        const before = this.zoomWidth || innerWidth;
        const part = this.pictureSize()[0] / before;
        this.zoomTo(this.zoom.scale, this.zoom.x * part, this.zoom.y * part);
      });
    }

    pictureSize() {
      const { videoWidth: w, videoHeight: h } = this.media;
      if (!w || !h) return [innerWidth, innerHeight];
      const fit = Math.min(innerWidth / w, innerHeight / h);
      return [w * fit, h * fit];
    }

    zoomTo(scale, x, y) {
      const [width, height] = this.pictureSize();
      const limit = (shift, size, room) => { const most = Math.max(0, (size * scale - room) / 2); return Math.min(most, Math.max(-most, shift)); };
      this.zoom = { scale, x: limit(x, width, innerWidth), y: limit(y, height, innerHeight) };
      this.zoomWidth = width;
      this.usual.hidden = scale < 1.01;
      this.usual.textContent = `${Math.round(scale * 100)}%`;
      if (local) local.do('zoom', { scale, x: this.zoom.x / innerWidth, y: this.zoom.y / innerHeight });
      else this.media.style.setProperty('transform', `translate(${this.zoom.x}px, ${this.zoom.y}px) scale(${scale})`, 'important');
    }

    // -- What it does.

    toggle() {
      this.pausedForWord = false;
      this.closeWord();
      if (this.media.paused) this.media.play().catch(() => {}); else this.media.pause();
      this.wake();
    }

    hop(by) {
      const end = Number.isFinite(this.media.duration) ? this.media.duration : Infinity;
      this.media.currentTime = Math.min(end, Math.max(0, this.media.currentTime + by));
      this.wake();
    }

    /** The phrase once more, or the one before it when this one has only begun. */
    repeat() {
      const time = this.media.currentTime;
      const begun = this.firstCues.filter((cue) => cue.start <= time);
      const last = begun[begun.length - 1];
      if (!last) return;
      const target = time - last.start < 0.7 && begun.length > 1 ? begun[begun.length - 2] : last;
      this.media.currentTime = target.start + 0.01;
      if (this.media.paused) this.media.play().catch(() => {});
      this.wake();
    }

    tap(event) {
      const path = event.composedPath();
      if (path.some((element) => element === this.panel || element.localName === 'button' || element.localName === 'input')) return;
      if (!this.panel.hidden) { this.panel.hidden = true; return; }
      const word = path.find((element) => element.dataset && element.dataset.at !== undefined);
      if (word) return this.tapWord(word);
      if (this.hasWord) { this.closeWord(); return this.goOn(); }
      const box = this.surface.getBoundingClientRect();
      const side = (event.clientX - box.left) / box.width;
      const time = Date.now();
      const isSecond = time - (this.lastTap || 0) < 300 && !this.isSound;
      this.lastTap = time;
      if (isSecond && (side < 0.35 || side > 0.65)) {
        this.hop(side < 0.5 ? -HOPS : HOPS);
        this.showHop(side < 0.5);
        return;
      }
      if (this.isQuiet || this.media.paused) this.wake(); else this.calm();
    }

    showHop(isBack) {
      const sign = make('div', 'hop', `${isBack ? '−' : '+'}${HOPS}`);
      sign.style[isBack ? 'left' : 'right'] = '14%';
      this.surface.append(sign);
      setTimeout(() => sign.remove(), 500);
    }

    /** Shows the buttons for a while. */
    wake() {
      this.isQuiet = false;
      this.quietAt = Date.now() + 3000;
      this.dress();
    }

    calm() {
      this.isQuiet = true;
      this.dress();
    }

    dress() {
      const isTall = this.isFull && innerHeight > innerWidth;
      const names = [this.isSound && 'sound', this.isFull && 'full', isTall && 'tall', this.isQuiet && !this.isSound ? 'quiet' : 'loud'].filter(Boolean).join(' ');
      if (this.frame.className !== names) this.frame.className = names;
    }

    // -- What it shows.

    tick() {
      const { media } = this;
      if ((!media.isConnected && !this.isSound) || youtube.isRow()) return this.remove();
      this.count = (this.count || 0) + 1;
      if (youtube.isHere && this.count % 10 === 0 && this.video !== youtube.id()) this.renew();
      // The button that skips an advertisement belongs to the site.
      const isAd = youtube.isHere && youtube.shows();
      if (this.host.style.visibility !== (isAd ? 'hidden' : 'visible')) this.host.style.setProperty('visibility', isAd ? 'hidden' : 'visible', 'important');
      this.syncFull(isAd);
      if (isAd) return;
      if (media.controls) { this.hadControls = true; media.controls = false; }
      this.place();
      if (this.count % 10 === 0) this.checkTop();
      if (!this.isQuiet && Date.now() > this.quietAt && !media.paused && this.panel.hidden && !this.isDragging) this.calm();
      this.dress();
      this.showState();
      this.showLines();
    }

    showState() {
      const { media } = this;
      if (this.wasPaused !== media.paused) {
        this.wasPaused = media.paused;
        for (const element of [this.playButton, this.playSmall]) {
          if (!element) continue;
          element.replaceChildren(picture(media.paused ? 'play' : 'pause'));
          element.setAttribute('aria-label', say(media.paused ? 'play' : 'pause'));
        }
      }
      if (this.isQuiet && !this.isSound) return;
      const put = (element, text) => { if (element.textContent !== text) element.textContent = text; };
      const about = navigator.mediaSession && navigator.mediaSession.metadata;
      put(this.title, this.isFull || this.isSound ? (about && about.title) || document.title : '');
      put(this.speedButton, `${media.playbackRate}x`);
      this.linesButton.classList.toggle('on', setup.lines > 0 && !!this.first);
      this.again.hidden = !(setup.lines > 0 && this.firstCues.length);
      this.turn.hidden = !this.isFull;
      const isEndless = !Number.isFinite(media.duration);
      this.bar.style.visibility = isEndless ? 'hidden' : 'visible';
      put(this.end, isEndless ? '' : clock(media.duration));
      if (this.isDragging) return;
      put(this.now, clock(media.currentTime));
      const part = isEndless ? 0 : media.currentTime / media.duration * 1000;
      this.bar.value = part;
      this.bar.style.setProperty('--done', `${part / 10}%`);
      let ready = 0;
      for (let i = 0; i < media.buffered.length; i++) if (media.buffered.start(i) <= media.currentTime + 0.5) ready = Math.max(ready, media.buffered.end(i));
      this.bar.style.setProperty('--ready', `${isEndless ? 0 : ready / media.duration * 100}%`);
    }

    // -- Subtitles.

    /** The same element can go on with another video. */
    renew() {
      if (this.source === this.media.currentSrc && this.video === youtube.id()) return;
      this.source = this.media.currentSrc;
      this.video = youtube.id();
      this.own = [];
      this.forget();
      if (setup.speed) this.media.playbackRate = setup.speed;
      if (setup.lines > 0) this.startLines();
    }

    forget() {
      this.first = this.second = null;
      this.firstCues = [];
      this.secondCues = [];
      this.translated.clear();
      this.shownCue = undefined;
    }

    /** Takes the language that is being learned, written by a person if possible, and the native one from the site or from the app. */
    async startLines() {
      const media = this.media;
      let tracks = [];
      // Sites give the tracks to the video a little after it starts.
      for (let i = 0; i < 8; i++) {
        tracks = tracksOf(media, this.own);
        if (tracks.length || players.get(media) !== this) break;
        await new Promise((done) => { setTimeout(done, 400); });
      }
      if (this.first || !tracks.length) return;
      const rank = (track) => (this.own.includes(track) ? 8 : 0) + (base(track.language) === setup.target ? 4 : 0) + (base(track.language) !== setup.native ? 2 : 0) + (track.isAutomatic ? 0 : 1) - (track.isForced ? 3 : 0);
      const best = [...tracks].sort((a, b) => rank(b) - rank(a))[0];
      await this.chooseFirst(best);
      const native = tracks.find((track) => track !== best && base(track.language) === setup.native && !track.isAutomatic);
      if (native && base(best.language) !== setup.native) await this.chooseSecond(native);
    }

    /** Subtitles of a file are found while it is already playing. What the reader has chosen stays. */
    trackCame() {
      this.renderPanel();
      if (setup.lines === 0 || this.isChosen) return;
      clearTimeout(this.choosing);
      this.choosing = setTimeout(() => { if (!this.isChosen) { this.first = null; this.startLines(); } }, 50);
    }

    trackGrew(track) {
      if (track === this.second) this.secondCues = track.list;
      if (track !== this.first) return;
      const wasEmpty = !this.firstCues.length;
      this.firstCues = track.list;
      this.state = 'ready';
      if (wasEmpty) this.renderPanel();
    }

    async chooseFirst(track) {
      this.forget();
      this.first = track;
      this.state = 'loading';
      const cues = await track.cues().catch(() => []);
      if (this.first !== track) return;
      this.firstCues = cues;
      this.state = cues.length ? 'ready' : 'empty';
      this.renderPanel();
      if (!cues.length) this.wake();
    }

    /** Null is the translation made by the app. */
    async chooseSecond(track) {
      this.second = track;
      this.secondCues = [];
      this.shownCue = undefined;
      const cues = track ? await track.cues().catch(() => []) : [];
      if (this.second !== track) return;
      this.secondCues = cues;
      // The site's own line is empty, so the app translates.
      if (track && !cues.length) this.second = null;
      this.renderPanel();
    }

    cueAt(cues, time) {
      let low = 0;
      let high = cues.length - 1;
      while (low <= high) {
        const middle = (low + high) >> 1;
        if (cues[middle].start > time) high = middle - 1; else low = middle + 1;
      }
      // A longer line may go on under a short one.
      for (let i = high; i >= 0 && i > high - 4; i--) if (cues[i].end > time) return cues[i];
      return null;
    }

    showLines() {
      const { media } = this;
      const track = this.first && this.first.track;
      if (track && track.mode === 'showing') track.mode = 'hidden';
      // A stream brings its lines little by little.
      if (track && track.cues && track.cues.length !== this.seenCues) {
        this.seenCues = track.cues.length;
        this.firstCues = tidy([...track.cues].map((cue) => ({ start: cue.startTime, end: cue.endTime, text: clean(cue.text || '') })));
      }
      const isOn = setup.lines > 0;
      youtube.hideLines(isOn && this.firstCues.length > 0);
      const time = media.currentTime;
      const cue = isOn ? this.cueAt(this.firstCues, time) : null;
      if (isOn) this.style();
      if (cue !== this.shownCue && !(cue && this.shownCue && cue.text === this.shownCue.text && cue.start === this.shownCue.start)) {
        this.shownCue = cue;
        this.drawFirst(cue ? cue.text : '');
      }
      let other = '';
      if (isOn && setup.lines > 1) {
        if (this.second) other = (this.cueAt(this.secondCues, time) || {}).text || '';
        else {
          if (cue) other = this.translated.get(cue.text) || '…';
          this.translateAhead(time);
        }
      }
      if (this.secondLine.textContent !== other) this.secondLine.textContent = other;
      this.secondLine.lang = setup.native;
      this.makeRoom();
    }

    /** In a small player the buttons in the middle move up and get smaller, so that the lines can be read and touched. */
    makeRoom() {
      if (this.isQuiet || this.isSound) return;
      const put = (name, value) => { if (this.middle.style.getPropertyValue(name) !== value) this.middle.style.setProperty(name, value); };
      const height = this.surface.offsetHeight;
      const isTall = this.isFull && innerHeight > innerWidth;
      const [bar, usual, half] = [40, height * (this.isFull ? 0.5 : 0.42), 31];
      // The lines stand 40 px higher while the buttons are seen.
      const top = this.lines.offsetTop - 40;
      if (isTall || !this.lines.offsetHeight || usual + half <= top) { put('--middle', ''); put('--scale', ''); return; }
      const room = top - bar;
      put('--middle', `${Math.round(Math.max(bar + room / 2, bar + half * 0.6))}px`);
      put('--scale', Math.min(1, Math.max(0.6, room / (half * 2))).toFixed(2));
    }

    style() {
      const box = this.surface.getBoundingClientRect();
      const isTall = this.isFull && innerHeight > innerWidth;
      const size = isTall ? Math.min(26, box.width / 17) : Math.min(this.isFull ? 28 : 22, Math.max(13, box.width / (this.isFull ? 34 : 26)));
      this.lines.style.setProperty('--size', `${size.toFixed(1)}px`);
      if (!isTall) return;
      const { videoWidth: w, videoHeight: h } = this.media;
      const height = w && h ? Math.min(box.height, box.width * h / w) : box.height;
      // Under the picture if there is room, otherwise over its lower part.
      this.lines.style.setProperty('--under', `${Math.min((box.height + height) / 2 + 14, box.height * 0.68).toFixed(0)}px`);
    }

    drawFirst(text) {
      const saved = new Set(setup.words || []);
      this.firstLine.lang = this.first ? this.first.language || '' : '';
      this.firstLine.replaceChildren(...wordsIn(text, this.first && this.first.language).map((part) => {
        if (!part.isWord) return part.text;
        const span = make('span', saved.has(part.text.toLowerCase()) ? 'saved' : '', part.text);
        span.dataset.at = part.at;
        return span;
      }));
    }

    /** The next lines are translated before they are needed. */
    async translateAhead(time) {
      if (this.isTranslating || !this.firstCues.length || this.translationFailed > 3) return;
      const next = this.firstCues.filter((cue) => cue.end > time && !this.translated.has(cue.text)).slice(0, 12);
      const isSoon = next.length && next[0].start < time + 20;
      if (!isSoon) return;
      this.isTranslating = true;
      const texts = [...new Set(next.map((cue) => cue.text))];
      const answer = await ask('translate', { language: base(this.first && this.first.language), sample: this.firstCues.slice(0, 20).map((cue) => cue.text).join(' ').slice(0, 1000), texts });
      this.isTranslating = false;
      if (!answer.texts) { this.translationFailed = (this.translationFailed || 0) + 1; return; }
      texts.forEach((text, i) => this.translated.set(text, answer.texts[i] || ' '));
    }

    tapWord(span) {
      const { media } = this;
      const cue = this.shownCue;
      if (!cue) return;
      if (!media.paused) { this.pausedForWord = true; media.pause(); }
      this.letGo();
      span.classList.add('held');
      const box = span.getBoundingClientRect();
      const rect = { left: box.left / innerWidth, top: box.top / innerHeight, right: box.right / innerWidth, bottom: box.bottom / innerHeight };
      // Only what has been heard: the reader does not want to know what comes next.
      const heard = this.firstCues.filter((item) => item.start <= cue.start).map((item) => item.text).join(' ');
      this.hasWord = true;
      send('word', { text: span.textContent, sentence: cue.text, at: Number(span.dataset.at), rect, full: !!this.isFull, title: document.title, heard: heard.slice(-8000) });
    }

    letGo() { this.firstLine.querySelectorAll('.held').forEach((element) => element.classList.remove('held')); }

    /** Takes away the card of the word, whoever has stopped the video. */
    closeWord() {
      this.letGo();
      if (!this.hasWord) return;
      this.hasWord = false;
      send('close');
    }

    /** The word is understood. */
    goOn() {
      this.hasWord = false;
      this.letGo();
      if (!this.pausedForWord) return;
      this.pausedForWord = false;
      this.media.play().catch(() => {});
    }

    // -- Lists.

    openPanel(render) {
      const isSame = !this.panel.hidden && this.render === render;
      this.render = render;
      this.panel.hidden = isSame;
      this.renderPanel();
      this.panel.scrollTop = 0;
    }

    renderPanel() { if (!this.panel.hidden) this.render(); }

    openSpeed() {
      this.speeds = this.speeds || (() => {
        this.panel.replaceChildren(make('h4', '', say('speed')), ...[0.5, 0.75, 0.9, 1, 1.25, 1.5, 2].map((speed) => this.choice(`${speed}x`, this.media.playbackRate === speed, () => {
          this.media.playbackRate = speed;
          setup.speed = speed;
          send('speed', { speed });
          this.panel.hidden = true;
        })));
      });
      this.openPanel(this.speeds);
    }

    choice(text, isOn, action) {
      const element = make('button', isOn ? 'on' : '', text);
      element.addEventListener('click', () => { action(); this.renderPanel(); });
      return element;
    }

    setLines(lines) {
      setup.lines = lines;
      send('lines', { lines });
      this.shownCue = undefined;
      this.translationFailed = 0;
      if (lines > 0 && !this.first) this.startLines();
    }

    openLines() {
      this.listOfLines = this.listOfLines || (() => {
        const tracks = tracksOf(this.media, this.own);
        const rows = [make('h4', '', say('subtitles'))];
        ['off', 'one_line', 'two_lines'].forEach((name, lines) => rows.push(this.choice(say(name), setup.lines === lines, () => this.setLines(lines))));
        const isSame = (a, b) => (a ? a.key : null) === (b ? b.key : null);
        if (!tracks.length) rows.push(make('p', '', say('no_subtitles')));
        else {
          if (this.state === 'empty' && setup.lines > 0) rows.push(make('p', '', say('not_loaded')));
          rows.push(make('h4', '', say('first_line')));
          for (const track of tracks) {
            rows.push(this.choice(track.name, isSame(track, this.first), async () => {
              this.isChosen = true;
              if (setup.lines === 0) this.setLines(1);
              await this.chooseFirst(track);
            }));
          }
          if (setup.lines > 1) {
            rows.push(make('h4', '', say('second_line')), this.choice(`${languageName(setup.native)} (${say('app_translation')})`, !this.second, () => this.chooseSecond(null)));
            for (const track of tracks) if (!isSame(track, this.first)) rows.push(this.choice(track.name, isSame(track, this.second), () => this.chooseSecond(track)));
          }
        }
        rows.push(this.choice(say('open_file'), false, () => this.openFile()));
        if (local && local.sounds.length > 1) {
          rows.push(make('h4', '', say('sound_language')));
          local.sounds.forEach(({ language, name, isOn }, index) => {
            const called = language ? languageName(language) : `${index + 1}`;
            rows.push(this.choice(name ? `${called} (${name})` : called, isOn, () => local.do('sound', { index })));
          });
        }
        this.panel.replaceChildren(...rows);
      });
      this.openPanel(this.listOfLines);
    }

    async openFile() {
      const file = await ask('file');
      if (!file.text) return;
      const cues = parseLines(file.text);
      const code = (/[._\- ]([a-z]{2})(?:[-_][A-Za-z]{2,4})?\.\w+$/.exec(file.name) || [])[1] || '';
      const track = { key: `file ${file.name}`, language: code, name: file.name, cues: async () => cues };
      this.own = [track, ...this.own.filter((other) => other.key !== track.key)];
      this.isChosen = true;
      if (setup.lines === 0) this.setLines(1);
      await this.chooseFirst(track);
    }
  }

  // ---- Which videos and sounds get it.

  /** Moving decorations and silent previews in lists are not something that is being watched. */
  function isInFull(media) {
    const element = document.fullscreenElement;
    let node = media;
    while (node && node !== element) node = node.parentNode || node.host;
    return !!element && !!node;
  }
  function isWatched(media) {
    if (media.paused || media.ended) return false;
    if (setup && setup.fills) return true;
    if (!(media instanceof HTMLVideoElement)) return !media.muted && media.volume > 0 && !(media.duration < 20);
    const box = media.getBoundingClientRect();
    if (box.width < 200 || box.height < 110) return false;
    // Endless rows of short clips are swiped, and the buttons beside the clip are on top of it.
    if (youtube.isRow()) return false;
    if (!youtube.isHere && box.height > box.width && box.height > innerHeight * 0.75 && !isInFull(media)) return false;
    return !media.muted || (!media.loop && !!navigator.userActivation && navigator.userActivation.isActive);
  }
  /** With [isAsked] the reader has pressed the button, and the video may be paused. */
  async function look(media, isAsked = false) {
    if (players.has(media)) return;
    if (refused.get(media) === keyOf(media)) return offer(media);
    // The page of the app itself is known only from the answer.
    if (!setup && isOwnPage) await getSetup();
    if (!isAsked && !isWatched(media)) return;
    await getSetup();
    if (!setup.isOn || players.has(media) || !(isAsked || isWatched(media))) return;
    // One sound at a time has the bar at the bottom.
    if (!(media instanceof HTMLVideoElement)) for (const player of [...players.values()]) if (player.isSound) player.remove();
    players.set(media, new Player(media));
  }
  const isOwnPage = location.hostname === '127.0.0.1' && /^\/[0-9a-f]{32}\/$/.test(location.pathname);
  if (isOwnPage) document.addEventListener('error', () => send('broken'), true);
  if (isOwnPage) document.addEventListener('DOMContentLoaded', () => {
    const stands = document.querySelector('[data-app]');
    if (stands) local = new Local(stands);
  });
  const NAMES = ['playing', 'volumechange', 'loadedmetadata'];
  for (const name of NAMES) document.addEventListener(name, (event) => { if (event.target instanceof HTMLMediaElement) look(event.target); }, true);

  // A video can become one to watch while it plays: it grows, fills the screen or gives place to the next one.
  let lookedAt = 0;
  document.addEventListener('timeupdate', ({ target }) => {
    if (!(target instanceof HTMLVideoElement) || target.muted || (setup && !setup.isOn) || Date.now() - lookedAt < 700) return;
    lookedAt = Date.now();
    look(target);
  }, true);

  // Sounds are often played without being put on the page, where their events are not heard.
  const known = new WeakSet();
  // Sites that fill the screen with the bare video get the page with this player instead.
  for (const name of ['requestFullscreen', 'webkitRequestFullscreen', 'webkitRequestFullScreen', 'webkitEnterFullscreen', 'webkitEnterFullScreen']) {
    const usual = HTMLVideoElement.prototype[name];
    if (usual) HTMLVideoElement.prototype[name] = function (...args) {
      const player = players.get(this);
      return player && !player.isFull && !setup.fills ? player.toggleFull() : usual.apply(this, args);
    };
  }
  const { play } = HTMLMediaElement.prototype;
  HTMLMediaElement.prototype.play = function (...args) {
    if (!this.isConnected && !known.has(this)) {
      known.add(this);
      for (const name of NAMES) this.addEventListener(name, () => look(this));
    }
    return play.apply(this, args);
  };
})();
