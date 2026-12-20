'use strict';
// Read aloud. Cuts a chapter into short pieces, hands them to the speech engine of the device a few at a time, and turns the pages along.
// Places are character positions of the chapter text without our soft hyphens, the same as in places[] and find({offset}) of app.js,
// so the page follows by position and not by page number. A turned screen or a new text size does not end the reading: the page goes back to the piece that is spoken.
// Chunking and the controller know no page and no Native: speak.test.js runs them against fakes. Only the last block touches the page.
var Speak = (function () {
  var PIECE = 400, AHEAD = 3, SKIP = 10;
  var END = /[.!?\u2026\u3002\uff01\uff1f\u061f\u0964]/, CLOSE = /["'\u201d\u2019)\]\u00bb\u300d\u300f]/, CJK = /[\u3002\uff01\uff1f]/, SPACE = /\s/, BLANK = /[\s\u00ad]/, TITLE = /^(mr|mrs|ms|dr|st|prof|sr|jr|mt)$/i;
  var BLOCK = /^(p|div|li|h[1-6]|blockquote|pre|tr|td|th|dt|dd|figure|figcaption|caption|section|article|aside|header|footer|center|table|ul|ol|dl)$/;
  // Signs that are not spoken when they stand alone: spaces, punctuation, arrows, stars and other ornaments. Numbers such as \u00bd and \u3007 and signs such as \u20ac have a name, so they stay.
  var SIGNS = /[\x00-\x23\x27-\x2a\x2c-\x2f\x3a-\x3c\x3e-\x40\x5b-\x60\x7b-\xa1\xa6\xa8\xab-\xaf\xb4\xb6-\xb8\xbb\xbf\u2000-\u206f\u2190-\u21ff\u2500-\u2775\u2794-\u27bf\u2b00-\u2bff\u3000-\u3004\u3008-\u301f\u3030\ufe0f\ufeff\uff01-\uff0f\uff1a-\uff20\uffeb-\uffff]+/g;
  var JOINED = /[\s\u00ad\u2012-\u2015\u0e00-\u0eff\u1000-\u109f\u1780-\u17ff\u2e80-\u9fff\uf900-\ufaff\uff00-\uffef]/; // A space, a dash, or of a script that puts no space between words.

  // ---------------------------------------------------------------- pieces
  function abbreviation(text, from, dot) { // The word before this period is a title (Dr.) or an initial (J.).
    var s = dot; while (s > from && /[A-Za-z]/.test(text.charAt(s - 1))) s--;
    var w = text.slice(s, dot); return TITLE.test(w) || (w.length === 1 && /[A-Z]/.test(w));
  }
  function sentenceEnd(text, i, limit, gaps) { // The position after the first sentence that starts at i, or -1.
    for (var j = i; j < limit; j++) {
      var c = text.charAt(j); if (!END.test(c)) continue;
      var k = j + 1; while (k < limit && (END.test(text.charAt(k)) || CLOSE.test(text.charAt(k)))) k++;
      if (k < limit && !SPACE.test(text.charAt(k)) && !gaps[k] && !CJK.test(c)) { j = k - 1; continue; } // 3.14 and a.b go on.
      if (c === '.' && k === j + 1 && abbreviation(text, i, j)) continue;
      return k;
    }
    return -1;
  }
  function split(text, i, max) { // A sentence that is too long ends at the last space of the second half, else just at the limit.
    var w = i + max, s = w; while (s > i + max / 2 && !SPACE.test(text.charAt(s))) s--;
    if (s > i + max / 2) return s;
    return /[\ud800-\udbff]/.test(text.charAt(w - 1)) ? w - 1 : w;
  }
  function speakable(t) { return t.replace(SIGNS, '').length > 0; }
  // What read() gives: the text, where blocks start (breaks, in order), and where words stand apart with no space between them (gaps, as keys).
  // The answer is a function that gives the next piece {a, b} from position from on, and null at the end. One at a time, because a chapter can have 16 MB.
  // a is the first letter, b is after the last. No piece is longer than max, none runs over a break, and the ones with nothing to say are left out.
  function cursor(r, from, max) {
    var text = r.text, breaks = r.breaks, gaps = r.gaps, n = text.length, i = from, b = 0; max = Math.max(20, max);
    return function () {
      while (i < n) {
        while (i < n && BLANK.test(text.charAt(i))) i++;
        if (i >= n) break;
        while (b < breaks.length && breaks[b] <= i) b++;
        var a = i, limit = b < breaks.length ? Math.min(breaks[b], n) : n, cut = sentenceEnd(text, i, Math.min(limit, i + max + 8), gaps);
        if (cut < 0 || cut - i > max) cut = limit - i <= max && cut < 0 ? limit : split(text, i, max);
        var e = cut; while (e > i && BLANK.test(text.charAt(e - 1))) e--;
        i = cut; if (speakable(text.slice(a, e))) return { a: a, b: e };
      }
      return null;
    };
  }
  // A page can start in the middle of a word, after a hyphen of ours. The word is then said whole. Never over a break, and never far, whatever the script.
  function wordStart(r, from) {
    var i = from; if (JOINED.test(r.text.charAt(i))) return from;
    while (i > 0 && from - i <= 40 && !r.gaps[i] && r.breaks.indexOf(i) < 0 && !JOINED.test(r.text.charAt(i - 1))) i--;
    return from - i > 40 ? from : i;
  }
  function say(r, p) { // The text for the engine: a space at each gap, plain spaces, and nothing of what read() covered.
    var t = '', at = p.a; for (var i = p.a + 1; i < p.b; i++) if (r.gaps[i]) { t += r.text.slice(at, i) + ' '; at = i; }
    return (t + r.text.slice(at, p.b)).replace(/\u00ad/g, '').replace(/\s+/g, ' ');
  }

  // The text of the root with the same positions as places[], and what the engine needs to know beside it. The text has no separators where a block starts ("Part 1" and "Paragraph 0.").
  // The small letters beside a word (rt, rp) are not said, or the word would be heard twice. They are covered with soft hyphens, which the text cannot have, so every position stays.
  function read(root) {
    var w = root.ownerDocument.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, null, false), out = [], breaks = [], gaps = Object.create(null), seen = 0, last = null, rule = false, n;
    while ((n = w.nextNode())) {
      if (n.nodeType === 1) { if (n.localName === 'br') gaps[seen] = true; else if (n.localName === 'hr') rule = true; continue; }
      var t = n.data.replace(/\u00ad/g, ''), block = root, mute = false;
      for (var e = n.parentNode; e && e !== root; e = e.parentNode) { if (/^r[tp]$/.test(e.localName)) mute = true; if (BLOCK.test(e.localName)) { block = e; break; } }
      if (/\S/.test(t)) { if (last && (block !== last || rule) && seen && breaks[breaks.length - 1] !== seen) breaks.push(seen); last = block; rule = false; }
      out.push(mute ? t.replace(/[^]/g, '\u00ad') : t); seen += t.length;
    }
    return { text: out.join(''), breaks: breaks, gaps: gaps };
  }

  // ---------------------------------------------------------------- the reader
  var WHY = {
    no_engine: 'This device has no speech engine, so it cannot read aloud. A speech engine can be added in the text-to-speech settings of the device.',
    no_voice: function (l) { return 'No voice for the language of this book' + l + ' is installed on this device. A voice can be added in the text-to-speech settings of the device.'; },
    network_only: function (l) { return 'This device has only online voices for the language of this book' + l + '. An online voice sends the text of the book to a server, so Shelf Contained does not use one. An offline voice can be added in the text-to-speech settings of the device.'; },
    engine: 'The speech engine stopped. Try again.',
    nothing: 'Nothing to read aloud here.'
  };
  // env = { native: { start(lang) -> session, say(session, id, text), stop() }, lang(), read({root}) -> { text, breaks, gaps },
  //         page: { now(), where(), pageOf(offset), turn(page), peek(chapter) -> promise of { root, bad }, open(chapter) -> promise, began(), keep(), hide() },
  //         ui: { playing(on, waiting), say(text, code), awake() } }
  // One reading is s. It ends when the person taps the button or goes anywhere (left), or when the app says so (closed book, left the screen).
  // The page says left() at the start of every move of the person, and never for a turn or a chapter of ours. Nothing here guesses it from page numbers.
  function controller(env) {
    var s = null, last = null; // last: where the last piece started, so the next Play goes on there when the page was not changed.
    function end() { if (s) { s = null; env.ui.playing(false); } }
    function stopHere() { if (s) env.native.stop(); end(); }
    function play() {
      var now = env.page.now(); if (!now) return;
      env.ui.playing(true, true); env.page.hide();
      s = { n: 0, ready: false, seq: 0, pieces: [], heard: -1, next: 0, chap: now.chap, spoke: false, spot: -1, later: null };
      s.n = env.native.start(now.lang);
      if (!s.n) { end(); env.ui.say(WHY.engine, 'engine'); }
    }
    function calm(f) { if (env.page.where()) f(); else s.later = f; } // While a typeface loads there is no page to turn, so it waits for laid().
    function load(now, from) {
      s.seq++; s.chap = now.chap; s.book = now.id; s.chapters = now.n; s.heard = -1; s.next = 0; s.pieces = []; s.from = from; s.spot = -1;
      s.read = env.read(now); s.more = now.bad ? function () { return null; } : cursor(s.read, wordStart(s.read, from), s.max);
      pump(); if (!s.pieces.length) advance();
    }
    // The next chapter with something to say, or the end of the book. The ones without are looked at and not opened, so neither the page nor the place moves for them.
    function advance() {
      var mine = s, i = s.chap, skipped = 0; s.seq++; // Late news of this chapter counts no more.
      function give(say) { stopHere(); if (say) env.ui.say(WHY.nothing, 'nothing'); }
      (function next() {
        if (++i >= mine.chapters) return give(!mine.spoke);
        env.page.peek(i).then(function (x) {
          if (s !== mine) return;
          if (x.bad || !cursor(env.read(x), 0, PIECE)()) return skipped++ < SKIP ? next() : give(true);
          calm(function () {
            env.page.open(i).then(function () {
              if (s !== mine) return;
              var now = env.page.now(); if (!now || now.chap !== i) return stopHere();
              load(now, 0);
            });
          });
        });
      })();
    }
    function pump() { // Two pieces wait behind the one that is spoken, so there is no gap, and a stop is heard soon.
      for (var p; s.next < s.heard + AHEAD && (p = s.more()); s.next++) { s.pieces.push(p); env.native.say(s.n, s.seq + ':' + s.next, say(s.read, p)); }
    }
    function begin() {
      var now = env.page.now(); if (!now || now.chap !== s.chap) return stopHere();
      load(now, last && last.id === now.id && last.chap === now.chap && env.page.pageOf(last.a) === now.page ? last.a : now.from);
    }
    function piece(id) { var m = /^(\d+):(\d+)$/.exec(id || ''); return m && +m[1] === s.seq && s.pieces[+m[2]] ? +m[2] : -1; }
    function follow(o) { var cur = env.page.where(), p; if (cur && (p = env.page.pageOf(o)) !== cur.page) env.page.turn(p); }
    function started(k) {
      if (!s.spoke) { s.spoke = true; env.ui.playing(true, false); }
      s.heard = k; last = { id: s.book, chap: s.chap, a: s.spot = Math.max(s.pieces[k].a, s.from) }; // A word that began on the page before does not turn back to it.
      follow(s.spot); env.page.began(); env.ui.awake(); pump();
    }
    function over() { follow(s.spot = s.pieces[s.heard].b - 1); env.page.keep(); advance(); } // The last letter may stand pages after the start of the piece.
    function event(e) {
      if (!s || !e || e.s !== s.n) return; // Of an earlier reading.
      if (e.ready) { if (s.ready) return; s.ready = true; s.max = Math.min(PIECE, e.max || PIECE); return calm(begin); }
      if (e.fail) { var w = WHY[e.fail] || WHY.engine, l = env.lang(); end(); return env.ui.say(typeof w === 'function' ? w(l ? ' (' + l + ')' : '') : w, e.fail); }
      if (e.stopped) return end();
      if (e.err) { stopHere(); return env.ui.say(WHY.engine, 'engine'); }
      var k;
      if (e.start && (k = piece(e.start)) >= 0) started(k);
      else if (e.done && (k = piece(e.done)) >= 0) {
        if (k > s.heard) started(k); // Some engines say nothing about the start of a short piece.
        if (k === s.pieces.length - 1) calm(over); // pump() has asked for more already, so there is none.
      }
    }
    // The same text has a new layout: another size of the screen or the letters, or another typeface.
    function laid() { if (!s) return; var f = s.later; s.later = null; if (s.spot >= 0) follow(s.spot); if (f) f(); }
    return { toggle: function () { if (s) stopHere(); else play(); }, event: event, left: stopHere, laid: laid };
  }

  // ---------------------------------------------------------------- the page
  if (typeof window !== 'undefined' && window.Shelf && Shelf.read) {
    var $ = Shelf.$, btn = $('listen'), icon = btn.firstElementChild.firstElementChild, langNow = '', state = '', card = null;
    var TIP = 'Robot voice? Get a better one, free and offline: 1. Install SherpaTTS from F-Droid. 2. Open it once so it can grab a voice. 3. Tap Choose voice below, then pick SherpaTTS.';
    var OFF = 'Reading aloud is off.';
    // The Voices card: what Play is doing, then the way to a better voice. Android 10 is the oldest that SherpaTTS runs on.
    function voices(text) {
      var tip = Native.voiceTip(), b = [{ label: 'Choose voice', main: true, go: function () { if (!Native.chooseVoice()) Shelf.card({ text: 'This device has no settings for voices that the app can open.' }); } }];
      if (tip) b.push({ label: 'F-Droid', go: function () { if (!Native.link('sherpa')) Shelf.card({ text: 'This device has no browser to open the website.' }); } });
      var full = function (t) { return 'Voices\n' + t + (tip ? '\n\n' + TIP : ''); };
      card = Shelf.card({ text: full(text), stack: true, buttons: b.concat({ label: 'Close' }) }); card.now = function (t) { card.say(full(t)); };
    }
    var c = controller({
      native: { start: function (l) { langNow = l; return Native.speakStart(l); }, say: function (n, id, t) { Native.speakSay(n, id, t); }, stop: function () { Native.speakStop(); } },
      page: Shelf.read, read: function (x) { return read(x.root); }, lang: function () { return langNow; },
      ui: {
        playing: function (on, waiting) {
          icon.setAttribute('d', on ? 'M8 5v14M16 5v14' : 'M8 5l11 7-11 7z'); btn.setAttribute('aria-label', on ? 'Stop reading aloud' : 'Read aloud'); btn.setAttribute('aria-pressed', on);
          state = waiting ? 'Getting the voice ready\u2026' : on ? 'Reading aloud.' : OFF;
          $('wait').textContent = waiting ? state : ''; $('wait').hidden = !waiting; Shelf.speak(waiting ? state : '');
          $('voices').hidden = false; if (card && card.open()) card.now(state); // From the first Play on.
        },
        say: function (t, code) { if (/^no_|^network/.test(code)) voices(t); else Shelf.card({ text: t }); },
        awake: function () { Shelf.read.touched(); } // A listener does not touch the screen, and the screen must not sleep, because reading ends when it does. Ten minutes after the last piece it may.
      }
    });
    btn.onclick = c.toggle; $('voices').onclick = function () { voices(state); }; window.onSpeech = c.event; Shelf.read.left = c.left; Shelf.read.laid = c.laid;
  }
  return { cursor: cursor, wordStart: wordStart, read: read, controller: controller, say: say };
})();
if (typeof module !== 'undefined') module.exports = Speak;
