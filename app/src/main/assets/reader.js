/*
 * Reader core. Runs inside the web page and answers three questions for the app:
 *   - which word is under this point (tap on Android, hover on desktop)
 *   - what is selected
 *   - which text of the page the user has already seen
 * It also marks the words the user is learning.
 *
 * The core has no Android dependency, so the desktop version can reuse it as is.
 * The app only ever calls in; the page has no way to call the app.
 *
 * "Seen" rule: everything above the bottom edge of the current screen, plus everything
 * that was on screen earlier for at least DWELL_MS (so scrolling back up does not lose it,
 * and flinging past the ending does not reveal it). Text further below is never returned.
 */
(function () {
  'use strict';
  if (window.__reader) return;

  const DWELL_MS = 700;
  const SKIP = new Set(['SCRIPT', 'STYLE', 'NOSCRIPT', 'TEMPLATE', 'TEXTAREA', 'SELECT', 'BUTTON',
    'NAV', 'SVG', 'RT', 'RP', 'IFRAME', 'CANVAS', 'VIDEO', 'AUDIO', 'OBJECT']);
  /** Places without words to translate. Links do have them. */
  const NOT_TEXT = 'input,textarea,select,video,audio,[contenteditable=""],[contenteditable="true"]';

  const LETTER = '[\\p{L}\\p{M}\\p{N}]';
  const WORD = new RegExp(`${LETTER}+(?:['’]${LETTER}+)*`, 'u');

  /** Where the last tapped or selected text starts; explanations take context around it. */
  let anchor = null;

  /** Text node -> number of leading characters the user has seen. */
  const seenChars = new WeakMap();

  function viewport() {
    const v = window.visualViewport;
    return v
      ? { left: v.offsetLeft, top: v.offsetTop, width: v.width, height: v.height }
      : { left: 0, top: 0, width: window.innerWidth, height: window.innerHeight };
  }

  /** Per-pass cache of what is needed to judge visibility of an element's text. */
  function newPass() {
    const v = viewport();
    const root = { right: v.left + v.width, bottom: v.top + v.height };
    const clips = new Map();
    const styles = new Map();
    function styleOf(el) {
      let s = styles.get(el);
      if (!s) {
        const c = getComputedStyle(el);
        s = {
          inline: /^(inline|contents|ruby)/.test(c.display),
          pre: /^(pre|break-spaces)/.test(c.whiteSpace),
          visible: el.checkVisibility
            ? el.checkVisibility({ visibilityProperty: true })
            : c.display !== 'none' && c.visibility === 'visible',
          scrolls: /(auto|scroll|hidden|clip)/.test(c.overflowX + c.overflowY),
        };
        styles.set(el, s);
      }
      return s;
    }
    /** Right and bottom edge of the area in which text of `el` can be on screen. */
    function clipOf(el) {
      if (!el || el === document.body || el === document.documentElement) return root;
      let c = clips.get(el);
      if (!c) {
        c = clipOf(el.parentElement);
        if (styleOf(el).scrolls) {
          const r = el.getBoundingClientRect();
          if (r.width && r.height) {
            c = { right: Math.min(c.right, r.right), bottom: Math.min(c.bottom, r.bottom) };
          }
        }
        clips.set(el, c);
      }
      return c;
    }
    return { styleOf, clipOf };
  }

  /** How many leading characters of a text node the user has seen, as of now. */
  function seenEnd(node, pass) {
    const length = node.data.length;
    const before = Math.min(seenChars.get(node) || 0, length);
    if (before === length) return length;
    const parent = node.parentElement;
    if (!parent || !pass.styleOf(parent).visible) return before;
    const clip = pass.clipOf(parent);
    const isSeen = (r) => (r.top + r.bottom) / 2 < clip.bottom && r.left < clip.right;
    const range = document.createRange();
    range.selectNodeContents(node);
    const rects = range.getClientRects();
    if (!rects.length) return before;
    if (!isSeen(rects[0])) return before;
    if (isSeen(rects[rects.length - 1])) return length;
    let lo = 0;
    let hi = length;
    while (hi - lo > 1) {
      const mid = (lo + hi) >> 1;
      range.setStart(node, mid);
      range.setEnd(node, length);
      const r = range.getClientRects()[0];
      if (r && isSeen(r)) lo = mid; else hi = mid;
    }
    return Math.max(before, hi);
  }

  function eachTextNode(root, visit, visitBreak, pass) {
    (function walk(el) {
      for (let n = el.firstChild; n; n = n.nextSibling) {
        if (n.nodeType === Node.TEXT_NODE) {
          visit(n);
        } else if (n.nodeType === Node.ELEMENT_NODE) {
          const tag = n.tagName.toUpperCase();
          if (tag === 'BR') { visitBreak(); continue; }
          if (SKIP.has(tag)) continue;
          const block = !pass.styleOf(n).inline;
          if (block) visitBreak();
          walk(n);
          if (block) visitBreak();
        }
      }
    })(root);
  }

  /**
   * Seen text under `root` as one string, with a map back to the text nodes.
   * Characters are replaced one for one, so offsets stay valid.
   */
  function flatten(root, pass) {
    // Pieces are joined once at the end: a whole novel on one page must stay fast.
    const pieces = [];
    const parts = [];
    let size = 0;
    let last = '';
    const add = (s) => { pieces.push(s); size += s.length; last = s[s.length - 1]; };
    eachTextNode(root, (node) => {
      const end = seenEnd(node, pass);
      if (!end) {
        if (!node.data.trim() && size && !/\s/.test(last)) add(' ');
        return;
      }
      let s = node.data.slice(0, end);
      if (!pass.styleOf(node.parentElement).pre) s = s.replace(/\s/g, ' ');
      parts.push({ node, start: size, length: end });
      add(s);
    }, () => { if (size && last !== '\n') add('\n'); }, pass);
    return { text: pieces.join(''), parts };
  }

  function indexOf(flat, node, offset) {
    const p = flat.parts.find((x) => x.node === node);
    return p ? p.start + Math.min(offset, p.length) : -1;
  }

  function toRange(flat, start, end) {
    const a = flat.parts.find((p) => start >= p.start && start < p.start + p.length);
    const b = flat.parts.find((p) => end > p.start && end <= p.start + p.length);
    if (!a || !b) return null;
    const range = document.createRange();
    range.setStart(a.node, start - a.start);
    range.setEnd(b.node, end - b.start);
    return range;
  }

  function blockOf(node, pass) {
    let el = node.parentElement;
    while (el && el !== document.body && pass.styleOf(el).inline) el = el.parentElement;
    return el || document.body;
  }

  function wordBounds(text, index, lang) {
    if (window.Intl && Intl.Segmenter) {
      let segmenter;
      try { segmenter = new Intl.Segmenter(lang, { granularity: 'word' }); } catch (e) {
        segmenter = new Intl.Segmenter(undefined, { granularity: 'word' });
      }
      // Segment a window around the point: paragraphs can be very long.
      let from = Math.max(0, index - 100);
      while (from > 0 && !/\s/.test(text[from - 1]) && index - from < 200) from--;
      const s = segmenter.segment(text.slice(from, index + 100)).containing(index - from);
      if (!s || !s.isWordLike) return null;
      return [from + s.index, from + s.index + s.segment.length];
    }
    const isWord = (c) => c !== undefined && /[\p{L}\p{M}\p{N}'’-]/u.test(c);
    if (!isWord(text[index])) return null;
    let a = index;
    let b = index;
    while (a > 0 && isWord(text[a - 1])) a--;
    while (b < text.length && isWord(text[b])) b++;
    return [a, b];
  }

  /** The sentence with this piece of text, and where in it the piece starts. */
  function sentenceAround(text, start, end) {
    const from = Math.max(0, text.lastIndexOf('\n', start - 1) + 1, start - 600);
    let to = text.indexOf('\n', end);
    if (to < 0) to = text.length;
    to = Math.min(to, end + 600);
    const chunk = text.slice(from, to);
    let a = 0;
    let b = chunk.length;
    if (window.Intl && Intl.Segmenter) {
      for (const s of new Intl.Segmenter(undefined, { granularity: 'sentence' }).segment(chunk)) {
        const sEnd = s.index + s.segment.length;
        if (s.index <= start - from) a = s.index;
        if (sEnd >= end - from) { b = sEnd; break; }
      }
    }
    const oneLine = (s) => s.replace(/\s+/g, ' ').trimStart();
    return { sentence: oneLine(chunk.slice(a, b)).trimEnd(), at: oneLine(chunk.slice(a, start - from)).length };
  }

  function tidy(text) {
    return text.replace(/[ \t\u00a0]+/g, ' ').replace(/ *\n */g, '\n').trim();
  }

  /** Last `max` characters, cut at a paragraph or word boundary. */
  function tail(text, max) {
    if (text.length <= max) return text;
    const cut = text.slice(text.length - max);
    const at = cut.search(/\s/);
    return at < 0 ? cut : cut.slice(at + 1);
  }

  /** Rectangle as fractions of the screen, so the app needs no density or zoom maths. */
  function fractions(r) {
    const v = viewport();
    return {
      left: (r.left - v.left) / v.width,
      top: (r.top - v.top) / v.height,
      right: (r.right - v.left) / v.width,
      bottom: (r.bottom - v.top) / v.height,
    };
  }

  function caretAt(x, y) {
    if (document.caretPositionFromPoint) {
      const p = document.caretPositionFromPoint(x, y);
      return p && { node: p.offsetNode, offset: p.offset };
    }
    const r = document.caretRangeFromPoint && document.caretRangeFromPoint(x, y);
    return r && { node: r.startContainer, offset: r.startOffset };
  }

  // Highlights cannot change the font weight, so bold is drawn as a second copy of the letters
  // half a pixel aside. The text keeps its width and the page does not move.
  const STYLES = `
    ::highlight(reader-learning-on-light){color:#b84300;text-shadow:.5px 0 #b84300,-.2px 0 #b84300}
    ::highlight(reader-learning-on-dark){color:#ffa033;text-shadow:.5px 0 #ffa033,-.2px 0 #ffa033}
    ::highlight(reader-word){background-color:rgba(150,110,200,.45)}`;
  let highlightReady = false;
  function setHighlight(name, ranges) {
    if (!window.CSS || !CSS.highlights || !window.Highlight) return;
    if (!highlightReady) {
      const sheet = new CSSStyleSheet();
      sheet.replaceSync(STYLES);
      document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet];
      highlightReady = true;
    }
    if (!ranges.length) { CSS.highlights.delete(name); return; }
    const marks = new Highlight();
    for (const r of ranges) marks.add(r);
    CSS.highlights.set(name, marks);
  }
  const highlight = (range) => setHighlight('reader-word', range ? [range] : []);

  /** What is being learned, or null when there is nothing. */
  let learning = null;
  let learningTimer = 0;
  const observer = new MutationObserver(() => {
    // Not restarted by every change: a page that never rests must still get its marks.
    if (!learningTimer) learningTimer = setTimeout(markLearning, 300);
  });

  const plain = (word, lang) => word.replace(/’/g, "'").toLocaleLowerCase(lang);

  /**
   * Marks these words everywhere on the page, also in text that appears later. Each is
   * { word, base }: as it was saved, and its dictionary form if that is known and is one word.
   * Other forms are found with the help of forms/<language>.js where there is such a file.
   */
  function setLearning(words, lang) {
    const dense = /^(ja|zh|ko|th)/.test(lang);
    const forms = window.__readerForms && window.__readerForms.lang === lang ? window.__readerForms : null;
    const byText = new Map();
    const byKey = new Map();
    const phrases = [];
    const isOneWord = new RegExp(`^${WORD.source}$`, 'u');
    for (const { word, base } of words) {
      const text = plain(word, lang);
      byText.set(text, word);
      if (dense || !isOneWord.test(text)) { phrases.push(word); continue; }
      if (!forms) continue;
      // Without the dictionary form "left" may be "left" or "leave", so both are marked.
      const keys = base ? [forms.base(plain(base, lang))] : forms.keys(text);
      for (const key of keys) if (!byKey.has(key)) byKey.set(key, word);
    }
    // Longer ones first, so that a word does not hide a phrase that starts with it.
    const any = phrases.sort((a, b) => b.length - a.length)
      .map((w) => w.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/['’]/g, "['’]")).join('|');
    const found = new Map();
    learning = !words.length ? null : {
      phrases: !any ? null : dense ? new RegExp(any, 'giu')
        : new RegExp(`(?<!${LETTER}['’]?)(?:${any})(?!['’]?${LETTER})`, 'giu'),
      words: dense || byText.size === phrases.length ? null : new RegExp(WORD.source, 'gu'),
      /** The saved word that this one is a form of, or null. */
      find(word) {
        let saved = found.get(word);
        if (saved === undefined) {
          const text = plain(word, lang);
          saved = byText.get(text) || (forms && forms.keys(text).map((k) => byKey.get(k)).find(Boolean)) || null;
          found.set(word, saved);
        }
        return saved;
      },
    };
    observer.disconnect();
    if (learning && document.body) {
      observer.observe(document.body, { childList: true, characterData: true, subtree: true });
    }
    markLearning();
  }

  function markLearning() {
    clearTimeout(learningTimer);
    learningTimer = 0;
    const onLight = [];
    const onDark = [];
    if (learning && document.body) {
      const lightText = new Map();
      const walker = readableText();
      while (walker.nextNode()) {
        const node = walker.currentNode;
        const matches = learning.phrases ? [...node.data.matchAll(learning.phrases)] : [];
        if (learning.words) {
          for (const m of node.data.matchAll(learning.words)) if (learning.find(m[0])) matches.push(m);
        }
        for (const m of matches) {
          const el = node.parentElement;
          if (!lightText.has(el)) lightText.set(el, isLight(getComputedStyle(el).color));
          (lightText.get(el) ? onDark : onLight).push(new StaticRange({
            startContainer: node, startOffset: m.index, endContainer: node, endOffset: m.index + m[0].length,
          }));
        }
      }
    }
    setHighlight('reader-learning-on-light', onLight);
    setHighlight('reader-learning-on-dark', onDark);
  }

  /** Light text means a dark background, even when the background is a picture. */
  function isLight(color) {
    const [r, g, b] = (color.match(/[\d.]+/g) || [0, 0, 0]).map(Number);
    return 0.3 * r + 0.59 * g + 0.11 * b > 140;
  }

  function readableText() {
    return document.createTreeWalker(document.body, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT, (n) =>
      n.nodeType === Node.TEXT_NODE ? NodeFilter.FILTER_ACCEPT
        : SKIP.has(n.tagName.toUpperCase()) ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_SKIP);
  }

  /** The letter drawn at a point, whatever lies over it. */
  function letterAt(x, y) {
    const inside = (r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
    const range = document.createRange();
    const covers = (node, start, end) => {
      range.setStart(node, start);
      range.setEnd(node, end);
      return [...range.getClientRects()].some(inside);
    };
    const pass = newPass();
    const walker = readableText();
    while (walker.nextNode()) {
      const node = walker.currentNode;
      range.selectNodeContents(node);
      if (!inside(range.getBoundingClientRect()) || !pass.styleOf(node.parentElement).visible) continue;
      for (const m of node.data.matchAll(/\S+/g)) {
        if (!covers(node, m.index, m.index + m[0].length)) continue;
        for (let i = m.index; i < m.index + m[0].length; i++) {
          if (covers(node, i, i + 1)) return { node, offset: i };
        }
      }
    }
    return null;
  }

  function isFixed(el) {
    for (let e = el; e; e = e.parentElement) if (getComputedStyle(e).position === 'fixed') return true;
    return false;
  }

  /** Whether something the user can see lies over this text, such as a menu or an ad stuck to the edge. */
  function isCovered(node, x, y) {
    for (const el of document.elementsFromPoint(x, y)) {
      if (el.contains(node)) return false;
      const s = getComputedStyle(el);
      const alpha = Number((s.backgroundColor.match(/rgba\(.*,\s*([\d.]+)\)/) || [0, 1])[1]);
      if (alpha > 0.05 || s.backgroundImage !== 'none' || /^(IMG|VIDEO|CANVAS)$/.test(el.tagName) || isFixed(el)) return true;
    }
    return false;
  }

  /** The letter at a point where the page does not offer its text by itself. */
  function hiddenLetterAt(x, y) {
    const letter = letterAt(x, y);
    return letter && !isCovered(letter.node, x, y) ? letter : null;
  }

  function toPage(fx, fy) {
    const v = viewport();
    return [v.left + fx * v.width, v.top + fy * v.height];
  }

  /**
   * Called when a finger touches the screen. Ads leave empty transparent frames over the text, and some
   * pages forbid selecting it; both would stop a long press from selecting the word under the finger.
   */
  function uncover(fx, fy) {
    const [x, y] = toPage(fx, fy);
    const top = document.elementFromPoint(x, y);
    if (!top || top.closest(NOT_TEXT)) return;
    const letter = hiddenLetterAt(x, y);
    if (!letter) return;
    for (let i = 0; i < 5; i++) {
      const el = document.elementFromPoint(x, y);
      if (!el || !/^(IFRAME|INS)$/.test(el.tagName) || el.contains(letter.node)) break;
      el.style.setProperty('pointer-events', 'none', 'important');
    }
    const parent = letter.node.parentElement;
    if (getComputedStyle(parent).webkitUserSelect === 'none') {
      for (const el of [blockOf(letter.node, newPass()), parent]) {
        el.style.setProperty('-webkit-user-select', 'text', 'important');
      }
    }
  }

  /** Address of the app's own link (to the next chapter of a book) at a point, or null. */
  function linkAt(fx, fy) {
    const el = document.elementFromPoint(...toPage(fx, fy));
    const link = el && el.closest('a[data-reader-link]');
    return link ? { href: link.href } : null;
  }

  /** Word under a point given as fractions of the screen, or null. */
  function wordAt(fx, fy, lang) {
    const [x, y] = toPage(fx, fy);
    const el = document.elementFromPoint(x, y);
    if (!el || el.closest(NOT_TEXT)) return null;
    return wordNear(caretAt(x, y), x, y, lang) || wordNear(hiddenLetterAt(x, y), x, y, lang);
  }

  function wordNear(caret, x, y, lang) {
    if (!caret || caret.node.nodeType !== Node.TEXT_NODE) return null;
    const pass = newPass();
    const flat = flatten(blockOf(caret.node, pass), pass);
    const index = indexOf(flat, caret.node, caret.offset);
    if (index < 0) return null;
    // The caret sits between two characters, so the word can be on either side of it.
    for (const i of [index, index - 1]) {
      if (i < 0 || i >= flat.text.length) continue;
      const bounds = wordBounds(flat.text, i, lang);
      const range = bounds && toRange(flat, bounds[0], bounds[1]);
      if (!range) continue;
      const hit = [...range.getClientRects()].find((r) =>
        x >= r.left - 3 && x <= r.right + 3 && y >= r.top - 3 && y <= r.bottom + 3);
      if (!hit) continue;
      highlight(range);
      anchor = { node: range.startContainer, offset: range.startOffset };
      const text = flat.text.slice(bounds[0], bounds[1]);
      return {
        text,
        saved: learning && learning.find(text),
        ...sentenceAround(flat.text, bounds[0], bounds[1]),
        rect: fractions(hit),
      };
    }
    return null;
  }

  /** Selected text with its sentence, or null. */
  function selection() {
    const s = window.getSelection();
    const text = s && s.toString().trim();
    if (!text) return null;
    const range = s.getRangeAt(0);
    const pass = newPass();
    anchor = { node: range.startContainer, offset: range.startOffset };
    let sentence = '';
    if (range.startContainer.nodeType === Node.TEXT_NODE) {
      const flat = flatten(blockOf(range.startContainer, pass), pass);
      const a = indexOf(flat, range.startContainer, range.startOffset);
      const b = indexOf(flat, range.endContainer, range.endOffset);
      if (a >= 0) ({ sentence } = sentenceAround(flat.text, a, b >= a ? b : a));
    }
    return { text, sentence, rect: fractions(range.getBoundingClientRect()) };
  }

  /** Seen text of the page. Over the limit, the latest part is kept. */
  function seenText(maxChars) {
    const full = document.body ? tidy(flatten(document.body, newPass()).text) : '';
    const text = tail(full, maxChars);
    return { title: document.title, text, truncated: text.length < full.length };
  }

  /** Seen text around the last tapped or selected text, mostly what comes before it. */
  function seenAround(maxChars) {
    const flat = document.body && anchor && flatten(document.body, newPass());
    const at = flat ? indexOf(flat, anchor.node, anchor.offset) : -1;
    if (at < 0) return seenText(maxChars);
    const before = tail(flat.text.slice(0, at), Math.floor(maxChars * 0.75));
    const text = tidy(before + flat.text.slice(at, at + maxChars - before.length));
    return { title: document.title, text, truncated: text.length < flat.text.length };
  }

  function markSeen() {
    if (!document.body || document.hidden) return;
    const pass = newPass();
    eachTextNode(document.body, (node) => {
      const end = seenEnd(node, pass);
      if (end) seenChars.set(node, end);
    }, () => {}, pass);
  }

  let timer = 0;
  function onMove() {
    clearTimeout(timer);
    timer = setTimeout(markSeen, DWELL_MS);
  }
  // Capture catches scrolling of inner containers too.
  document.addEventListener('scroll', onMove, { capture: true, passive: true });
  window.addEventListener('resize', onMove, { passive: true });
  if (window.visualViewport) window.visualViewport.addEventListener('scroll', onMove, { passive: true });
  onMove();

  Object.defineProperty(window, '__reader', {
    value: Object.freeze({
      wordAt, selection, seenText, seenAround, setLearning, uncover, linkAt,
      clear: () => highlight(null),
      deselect: () => window.getSelection().removeAllRanges(),
    }),
  });
})();
