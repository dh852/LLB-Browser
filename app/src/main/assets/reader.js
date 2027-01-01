/*
 * Reader core. Runs inside the web page and answers three questions for the app:
 *   - which word is under this point (tap on Android, hover on desktop)
 *   - what is selected
 *   - which text of the page the user has already seen
 * It also marks the words the user is learning, shows the place in the text that is being read aloud,
 * and puts the translation of the whole page in the place of its text and back.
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

  function eachTextNode(root, visit, visitBreak, pass, skip = SKIP) {
    (function walk(el) {
      for (let n = el.firstChild; n; n = n.nextSibling) {
        if (n.nodeType === Node.TEXT_NODE) {
          visit(n);
        } else if (n.nodeType === Node.ELEMENT_NODE) {
          const tag = n.tagName.toUpperCase();
          if (tag === 'BR') { visitBreak(); continue; }
          if (skip.has(tag)) continue;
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
   * With `whole` also what was not seen yet: only for reading aloud, never for AI.
   */
  function flatten(root, pass, whole) {
    // Pieces are joined once at the end: a whole novel on one page must stay fast.
    const pieces = [];
    const parts = [];
    let size = 0;
    let last = '';
    const add = (s) => { pieces.push(s); size += s.length; last = s[s.length - 1]; };
    eachTextNode(root, (node) => {
      const end = !whole ? seenEnd(node, pass) : pass.styleOf(node.parentElement).visible ? node.data.length : 0;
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
    ::highlight(reader-word){background-color:rgba(150,110,200,.45)}
    ::highlight(reader-aloud){background-color:rgba(150,110,200,.22)}
    ::highlight(reader-aloud-word){background-color:rgba(150,110,200,.6)}`;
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
    if (name === 'reader-aloud-word') marks.priority = 1;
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
  const PLAYER = '[data-llb-player]';

  function uncover(fx, fy) {
    const [x, y] = toPage(fx, fy);
    const top = document.elementFromPoint(x, y);
    if (!top || top.closest(NOT_TEXT) || top.closest(PLAYER)) return;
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

  /** The picture at a point, also under empty elements that lie over it. Nothing where text is in front. */
  function pictureAt(fx, fy) {
    const [x, y] = toPage(fx, fy);
    // The app's own player answers its touches by itself.
    if (document.elementFromPoint(x, y)?.closest(PLAYER)) return { player: true };
    const isInside = (r) => x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
    for (const el of document.elementsFromPoint(x, y)) {
      const src = el.tagName === 'IMG' && (el.currentSrc || el.src);
      if (src) return { src };
      if (el.tagName === 'IFRAME') return { frame: true };
      if (/^(VIDEO|INPUT|TEXTAREA|SELECT)$/.test(el.tagName) || el.isContentEditable) return {};
      for (const node of el.childNodes) {
        if (node.nodeType !== 3 || !node.data.trim()) continue;
        const range = document.createRange();
        range.selectNodeContents(node);
        if ([...range.getClientRects()].some(isInside)) return {};
      }
    }
    return {};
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
    const found = wordHit(flat, caret, x, y, lang);
    if (!found) return null;
    const { bounds, range, hit } = found;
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

  /** The word of `flat` next to the caret, if the point is really on it or at least within `slop` pixels. */
  function wordHit(flat, caret, x, y, lang, slop = 3) {
    const index = indexOf(flat, caret.node, caret.offset);
    if (index < 0) return null;
    // The caret sits between two characters, so the word can be on either side of it.
    // From further away there can also be punctuation between them.
    for (const i of slop > 3 ? [index, index - 1, index - 2, index - 3, index + 1] : [index, index - 1]) {
      if (i < 0 || i >= flat.text.length) continue;
      const bounds = wordBounds(flat.text, i, lang);
      const range = bounds && toRange(flat, bounds[0], bounds[1]);
      if (!range) continue;
      const hit = [...range.getClientRects()].find((r) =>
        x >= r.left - slop && x <= r.right + slop && y >= r.top - slop && y <= r.bottom + slop);
      if (hit) return { bounds, range, hit };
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
    let at = 0;
    if (range.startContainer.nodeType === Node.TEXT_NODE) {
      const flat = flatten(blockOf(range.startContainer, pass), pass);
      const a = indexOf(flat, range.startContainer, range.startOffset);
      const b = indexOf(flat, range.endContainer, range.endOffset);
      if (a >= 0) ({ sentence, at } = sentenceAround(flat.text, a, b >= a ? b : a));
    }
    return { text, saved: learning && learning.find(text), sentence, at, rect: fractions(range.getBoundingClientRect()) };
  }

  /** The mark on the selected text stays when the selection itself is gone. */
  function markSelection() {
    const s = window.getSelection();
    if (s && s.rangeCount) highlight(s.getRangeAt(0).cloneRange());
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

  /** The text that is being read aloud, cut into pieces of a sentence or a part of one. */
  let aloud = null;
  /** The reader moved the page a moment ago, so it is not pulled back at once. */
  let touchedAt = 0;
  document.addEventListener('touchmove', () => { touchedAt = Date.now(); }, { capture: true, passive: true });

  /** The part of the page with the story: menus, comments and lists of links around it are not read. */
  function storyRoot(pass) {
    const scores = new Map();
    let all = 0;
    const count = (el, n) => { if (el && el !== document.documentElement) scores.set(el, (scores.get(el) || 0) + n); };
    const byBlock = new Map();
    eachTextNode(document.body, (node) => {
      const n = node.data.trim().length;
      if (!n || !pass.styleOf(node.parentElement).visible || node.parentElement.closest('a')) return;
      const block = blockOf(node, pass);
      byBlock.set(block, (byBlock.get(block) || 0) + n);
    }, () => {}, pass);
    for (const [block, n] of byBlock) {
      all += n;
      if (n < 40) continue;
      // Some sites put the whole text into one block with line breaks.
      count(block, n);
      if (block !== document.body) count(block.parentElement, n);
    }
    const best = [...scores].sort((a, b) => b[1] - a[1])[0];
    return best && best[1] > all / 2 ? best[0] : document.body;
  }

  const MAX_PIECE = 280;
  /** Cuts one paragraph into pieces that are short enough to be made into sound quickly. */
  function cut(text, from, to, lang, add, longest = MAX_PIECE) {
    const sentences = [];
    if (window.Intl && Intl.Segmenter) {
      let segmenter;
      try { segmenter = new Intl.Segmenter(lang || undefined, { granularity: 'sentence' }); } catch (e) {
        segmenter = new Intl.Segmenter(undefined, { granularity: 'sentence' });
      }
      for (const s of segmenter.segment(text.slice(from, to))) sentences.push([from + s.index, from + s.index + s.segment.length]);
    } else {
      let start = from;
      for (const m of text.slice(from, to).matchAll(/[.!?…]+["'”’»)]*\s+/g)) {
        sentences.push([start, from + m.index + m[0].length]);
        start = from + m.index + m[0].length;
      }
      if (start < to) sentences.push([start, to]);
    }
    for (let [a, b] of sentences) {
      while (b - a > longest) {
        const part = text.slice(a, a + longest);
        const at = Math.max(...[...part.matchAll(/[,;:—–]\s/g)].map((m) => m.index + 1).filter((i) => i > longest / 3), -1);
        const end = at > 0 ? at : part.lastIndexOf(' ') > 0 ? part.lastIndexOf(' ') : longest;
        add(a, a + end);
        a += end;
      }
      add(a, b);
    }
  }

  /** Prepares the page to be read aloud. `first` is the piece at the top of the screen. */
  function startAloud() {
    if (!document.body) return null;
    const pass = newPass();
    const flat = flatten(storyRoot(pass), pass, true);
    const lang = document.documentElement.lang || '';
    const pieces = [];
    const add = (a, b) => {
      while (a < b && /\s/.test(flat.text[a])) a++;
      while (b > a && /\s/.test(flat.text[b - 1])) b--;
      if (/[\p{L}\p{N}]/u.test(flat.text.slice(a, b))) pieces.push({ start: a, end: b });
    };
    const ends = [];
    let from = 0;
    while (from < flat.text.length) {
      let to = flat.text.indexOf('\n', from);
      if (to < 0) to = flat.text.length;
      cut(flat.text, from, to, lang, add);
      if (pieces.length) ends.push(pieces.length - 1);
      from = to + 1;
    }
    aloud = { flat, pieces };
    const top = viewport().top;
    // Pieces go down the page, so the first one on the screen is found by halving.
    let lo = 0;
    let hi = pieces.length;
    while (lo < hi) {
      const mid = (lo + hi) >> 1;
      const range = toRange(flat, pieces[mid].start, pieces[mid].end);
      if (range && range.getBoundingClientRect().bottom > top + 4) hi = mid; else lo = mid + 1;
    }
    return {
      title: document.title, lang,
      pieces: pieces.map((p) => flat.text.slice(p.start, p.end)),
      ends: [...new Set(ends)],
      first: Math.min(lo, Math.max(0, pieces.length - 1)),
    };
  }

  /** Marks a piece and in it the word from `a` to `b`, and keeps them on the screen. */
  function showAloud(index, a, b) {
    const piece = aloud && aloud.pieces[index];
    if (!piece) return;
    const whole = toRange(aloud.flat, piece.start, piece.end);
    const word = b > a ? toRange(aloud.flat, piece.start + a, piece.start + b) : null;
    setHighlight('reader-aloud', whole ? [whole] : []);
    setHighlight('reader-aloud-word', word ? [word] : []);
    const r = (word || whole) && (word || whole).getBoundingClientRect();
    if (!r || !r.height || Date.now() - touchedAt < 4000) return;
    const v = viewport();
    const y = (r.top - v.top) / v.height;
    if (y > 0.1 && y < 0.72) return;
    const parent = (word || whole).startContainer.parentElement;
    let box = parent;
    while (box && box !== document.body && box !== document.documentElement
      && !(/(auto|scroll)/.test(getComputedStyle(box).overflowY) && box.scrollHeight > box.clientHeight)) box = box.parentElement;
    const inPage = !box || box === document.body || box === document.documentElement;
    (inPage ? window : box).scrollBy({ top: r.top - v.top - v.height * 0.25, behavior: document.hidden ? 'auto' : 'smooth' });
  }

  /** Where the word at this point is in the text that is read aloud: its piece and the letter in it, or null. */
  function aloudAt(fx, fy, lang) {
    if (!aloud) return null;
    const [x, y] = toPage(fx, fy);
    const near = caretAt(x, y);
    // A quick double tap is not exact: between the lines and after their ends the nearest word counts.
    for (const [caret, slop] of [[near, 3], [hiddenLetterAt(x, y), 3], [near, 30], [caretAt(x, y - 14), 30], [caretAt(x, y + 14), 30]]) {
      const word = caret && wordHit(aloud.flat, caret, x, y, lang, slop);
      if (!word) continue;
      const start = word.bounds[0];
      const piece = aloud.pieces.findIndex((p) => start >= p.start && start < p.end);
      if (piece >= 0) return { piece, letter: start - aloud.pieces[piece].start };
    }
    return null;
  }

  function stopAloud() {
    aloud = null;
    setHighlight('reader-aloud', []);
    setHighlight('reader-aloud-word', []);
  }

  /** Address of the next chapter of a book, or null. */
  function nextChapter() {
    const link = document.querySelector('a[data-reader-link][rel=next]');
    return link ? { href: link.href } : null;
  }

  /** Menus and buttons are translated too, code is not. */
  const KEEP = new Set([...SKIP, 'CODE', 'MATH']);
  for (const tag of ['NAV', 'BUTTON', 'RT', 'RP']) KEEP.delete(tag);
  const NOT_TRANSLATED = `${NOT_TEXT},[translate=no],.notranslate`;
  const LONGEST_SENTENCE = 700;
  const BATCH = 500;

  /**
   * The page is shown in translation, or null.
   * `done`: text node -> { original, shown, holder }, where `holder` is the node that shows its sentence.
   * `waiting`: runs, the lines of text without a break inside, that still have to be translated.
   */
  let translation = null;
  let collectTimer = 0;
  const pageObserver = new MutationObserver(() => {
    if (!collectTimer) collectTimer = setTimeout(collectRuns, 300);
  });

  /** Starts to translate the page. The app then takes texts with nextTexts and gives them back with putTexts. */
  function translatePage(lang) {
    if (!document.body) return null;
    if (!translation) {
      translation = { lang, pageLang: document.documentElement.lang, done: new Map(), waiting: [], given: new Map(), last: 0 };
      collectRuns();
      document.documentElement.lang = lang;
    }
    const sample = translation.waiting.slice(0, 60).map((run) => run.map((n) => n.data).join('')).join(' ');
    return { sample: sample.replace(/\s+/g, ' ').slice(0, 3000), lang: translation.pageLang };
  }

  /** Finds all text that is not translated yet, also what the page has added or changed. */
  function collectRuns() {
    clearTimeout(collectTimer);
    collectTimer = 0;
    if (!translation || !document.body) return;
    const { done } = translation;
    const busy = new Set([...translation.given.values()].flatMap((g) => g.run));
    const runs = [];
    let run = [];
    const end = () => {
      if (run.some((n) => /\p{L}/u.test(n.data))) runs.push(run);
      run = [];
    };
    eachTextNode(document.body, (node) => {
      const was = done.get(node);
      if (was && was.shown !== node.data) done.delete(node);
      if (busy.has(node) || done.has(node) || node.parentElement.closest(NOT_TRANSLATED)) end(); else run.push(node);
    }, end, newPass(), KEEP);
    end();
    translation.waiting = runs;
    pageObserver.observe(document.body, { childList: true, characterData: true, subtree: true });
  }

  /** What the user looks at comes first, then what follows, then what is above, then what is hidden. */
  function distance(run, v) {
    const range = document.createRange();
    range.setStart(run[0], 0);
    range.setEnd(run[run.length - 1], run[run.length - 1].data.length);
    const r = range.getBoundingClientRect();
    if (!r.width && !r.height) return Infinity;
    if (r.bottom > v.top) return Math.max(0, r.top - v.top);
    return v.top - r.bottom + 3 * v.height;
  }

  /** The next texts to translate, none when all is done, or null when the page is not being translated. */
  function nextTexts() {
    if (!translation) return null;
    const v = viewport();
    translation.waiting = translation.waiting.filter((run) => run.every((n) => n.isConnected));
    const order = translation.waiting.map((run) => ({ run, at: distance(run, v) }));
    // Sorting keeps the order of the page for equal places.
    order.sort((a, b) => (a.at === b.at ? 0 : a.at - b.at));
    const texts = [];
    const ids = [];
    let size = 0;
    for (const { run } of order) {
      const given = sentencesOf(run);
      const id = ++translation.last;
      translation.given.set(id, given);
      ids.push({ id, count: given.pieces.length });
      for (const p of given.pieces) { texts.push(p.text); size += p.text.length; }
      if (size >= BATCH) break;
    }
    const taken = new Set(order.slice(0, ids.length).map((o) => o.run));
    translation.waiting = translation.waiting.filter((run) => !taken.has(run));
    return { ids, texts };
  }

  /**
   * A sentence is translated as a whole, also when some of its words are in italics. But a link
   * stays a link, so what is in it is translated by itself.
   */
  function sentencesOf(run) {
    let text = '';
    const parts = run.map((node) => {
      const pre = /^(pre|break-spaces)/.test(getComputedStyle(node.parentElement).whiteSpace);
      const start = text.length;
      text += pre ? node.data : node.data.replace(/\s/g, ' ');
      return { node, start, end: text.length, link: node.parentElement.closest('a,button,summary,label') };
    });
    const pieces = [];
    const add = (a, b) => {
      const inside = parts.filter((p) => p.end > a && p.start < b);
      for (let i = 0; i < inside.length;) {
        let j = i;
        while (j + 1 < inside.length && inside[j + 1].link === inside[i].link) j++;
        const from = Math.max(a, inside[i].start);
        const to = Math.min(b, inside[j].end);
        const all = text.slice(from, to);
        const own = all.trim();
        if (/\p{L}/u.test(own)) {
          pieces.push({
            from, to, text: own, holder: holderOf(inside.slice(i, j + 1), a, b),
            before: all.slice(0, all.indexOf(own)), after: all.slice(all.indexOf(own) + own.length),
          });
        }
        i = j + 1;
      }
    };
    let from = 0;
    for (const line of text.split('\n')) {
      cut(text, from, from + line.length, translation.pageLang, add, LONGEST_SENTENCE);
      from += line.length + 1;
    }
    return { run, parts, pieces, original: run.map((n) => n.data) };
  }

  /** The node that shows the whole sentence: the plain text around the words in italics, if there is any. */
  function holderOf(parts, a, b) {
    const depth = (n) => { let d = 0; for (let e = n.parentElement; e; e = e.parentElement) d++; return d; };
    const size = (p) => p.node.data.slice(Math.max(0, a - p.start), b - p.start).trim().length;
    const withText = parts.filter(size);
    const least = Math.min(...withText.map((p) => depth(p.node)));
    return withText.filter((p) => depth(p.node) === least).sort((p, q) => size(q) - size(p))[0].node;
  }

  /** Shows these translations; null keeps the text as it is. */
  function putTexts(ids, texts) {
    if (!translation) return;
    let next = 0;
    for (const { id, count } of ids) {
      const given = translation.given.get(id);
      const own = texts.slice(next, next += count);
      translation.given.delete(id);
      if (given) putRun(given, own);
    }
    // These changes are our own.
    if (!pageObserver.takeRecords().some((r) => !translation.done.has(r.target))) return;
    if (!collectTimer) collectTimer = setTimeout(collectRuns, 300);
  }

  function putRun({ run, parts, pieces, original }, texts) {
    // The page has changed this text in the meantime; it will be found again.
    if (run.some((n, i) => n.data !== original[i])) {
      if (!collectTimer) collectTimer = setTimeout(collectRuns, 300);
      return;
    }
    const holders = new Map();
    const shown = parts.map((p, i) => {
      let out = '';
      let at = p.start;
      const keep = (to) => { if (to > at) out += original[i].slice(at - p.start, to - p.start); };
      pieces.forEach((piece, k) => {
        if (texts[k] == null || piece.to <= p.start || piece.from >= p.end) return;
        keep(Math.max(p.start, piece.from));
        if (piece.holder === p.node) out += piece.before + texts[k] + piece.after;
        if (!holders.has(p.node)) holders.set(p.node, piece.holder);
        at = Math.min(p.end, piece.to);
      });
      keep(p.end);
      return out;
    });
    const seen = run.map(seenPart);
    run.forEach((node, i) => {
      translation.done.set(node, { original: original[i], shown: shown[i], holder: holders.get(node) || node });
      if (node.data !== shown[i]) node.data = shown[i];
      seenChars.set(node, Math.floor(seen[i] * shown[i].length));
    });
  }

  /** The share of the text that the user has seen. It stays the same when the language changes. */
  const seenPart = (node) => (node.data.length ? Math.min(1, (seenChars.get(node) || 0) / node.data.length) : 0);

  function showOriginal() {
    if (!translation) return;
    const { done, pageLang } = translation;
    pageObserver.disconnect();
    clearTimeout(collectTimer);
    collectTimer = 0;
    translation = null;
    const seen = new Map([...done].map(([node, { holder }]) => [node, seenPart(holder)]));
    for (const [node, { original, shown }] of done) {
      if (node.data !== shown) continue;
      if (original !== shown) node.data = original;
      seenChars.set(node, Math.floor(seen.get(node) * original.length));
    }
    if (pageLang) document.documentElement.lang = pageLang; else document.documentElement.removeAttribute('lang');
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
      wordAt, selection, markSelection, seenText, seenAround, setLearning, uncover, linkAt, pictureAt,
      startAloud, showAloud, aloudAt, stopAloud, nextChapter,
      translatePage, nextTexts, putTexts, showOriginal,
      clear: () => highlight(null),
      deselect: () => window.getSelection().removeAllRanges(),
    }),
  });
})();
