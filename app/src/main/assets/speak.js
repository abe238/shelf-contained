'use strict';
// Read aloud. Cuts a chapter into short pieces, hands them to the speech engine of the device a few at a time, and turns the pages along.
// Places are character positions of the chapter text without our soft hyphens, the same as in places[] and find({offset}) of app.js,
// so the page follows by position and not by page number. A turned screen or a new text size does not end the reading: the next piece turns to its page.
// Chunking and the controller know no page and no Native: speak.test.js runs them against fakes. Only the last block touches the page.
var Speak = (function () {
  var B = typeof Backup !== 'undefined' ? Backup : require('./backup.js');
  var PIECE = 400, AHEAD = 3;
  var END = /[.!?\u2026\u3002\uff01\uff1f\u061f\u0964]/, CLOSE = /["'\u201d\u2019)\]\u00bb\u300d\u300f]/, CJK = /[\u3002\uff01\uff1f]/, SPACE = /\s/, TITLE = /^(mr|mrs|ms|dr|st|prof|sr|jr|mt)$/i;
  var BLOCK = /^(p|div|li|h[1-6]|blockquote|pre|tr|td|th|dt|dd|figure|figcaption|caption|section|article|aside|header|footer|center|table|ul|ol|dl|hr)$/;

  // ---------------------------------------------------------------- pieces
  function abbreviation(text, from, dot) { // The word before this period is a title (Dr.) or an initial (J.).
    var s = dot; while (s > from && /[A-Za-z]/.test(text.charAt(s - 1))) s--;
    var w = text.slice(s, dot); return TITLE.test(w) || (w.length === 1 && /[A-Z]/.test(w));
  }
  function sentenceEnd(text, i, limit) { // The position after the first sentence that starts at i, or -1.
    for (var j = i; j < limit; j++) {
      var c = text.charAt(j); if (!END.test(c)) continue;
      var k = j + 1; while (k < limit && (END.test(text.charAt(k)) || CLOSE.test(text.charAt(k)))) k++;
      if (k < limit && !SPACE.test(text.charAt(k)) && !CJK.test(c)) { j = k - 1; continue; } // 3.14 and a.b go on.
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
  function speakable(t) { return t.split(B.BARE).join('').length > 0; }
  // Pieces [{a, b}] of text from position from on, in order. a is the first letter, b is after the last. No piece is longer than max,
  // none runs over a place in breaks (where a heading, a paragraph or a table cell starts), and the ones with nothing to say are left out.
  function chunks(text, breaks, from, max) {
    var out = [], n = text.length, i = from || 0, b = 0; max = Math.max(20, max);
    while (i < n) {
      while (i < n && SPACE.test(text.charAt(i))) i++;
      if (i >= n) break;
      while (b < breaks.length && breaks[b] <= i) b++;
      var limit = b < breaks.length ? Math.min(breaks[b], n) : n, cut = sentenceEnd(text, i, Math.min(limit, i + max + 8));
      if (cut < 0 || cut - i > max) cut = limit - i <= max && cut < 0 ? limit : split(text, i, max);
      var e = cut; while (e > i && SPACE.test(text.charAt(e - 1))) e--;
      if (speakable(text.slice(i, e))) out.push({ a: i, b: e });
      i = cut;
    }
    return out;
  }
  function say(text, p) { return text.slice(p.a, p.b).replace(/\s+/g, ' '); }

  // Where a block starts, as positions in the text of the root. The text has no separators there ("Part 1" and "Paragraph 0.").
  function breaks(root) {
    var w = root.ownerDocument.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false), out = [], seen = 0, last = null, n;
    function block(t) { for (var e = t.parentNode; e && e !== root; e = e.parentNode) if (BLOCK.test(e.localName)) return e; return root; }
    while ((n = w.nextNode())) {
      if (/\S/.test(n.data)) { var b = block(n); if (last && b !== last && seen && out[out.length - 1] !== seen) out.push(seen); last = b; }
      seen += n.data.replace(/\u00ad/g, '').length;
    }
    return out;
  }

  // ---------------------------------------------------------------- the reader
  var WHY = {
    no_engine: 'This device has no speech engine, so it cannot read aloud. A speech engine can be added in the text-to-speech settings of the device.',
    no_voice: function (l) { return 'No voice for the language of this book' + l + ' is installed on this device. A voice can be added in the text-to-speech settings of the device.'; },
    network_only: function (l) { return 'This device has only online voices for the language of this book' + l + '. An online voice sends the text of the book to a server, so Shelf Contained does not use one. An offline voice can be added in the text-to-speech settings of the device.'; },
    engine: 'The speech engine stopped. Try again.'
  };
  // env = { native: { start(lang) -> session, say(session, id, text), stop() }, page: { now(), where(), pageOf(offset), turn(page), open(chapter) -> promise, hide() },
  //         breaks(root), ui: { playing(on), say(text), awake() } }
  // One reading is s. It ends when the person taps the button, turns the page, jumps elsewhere, closes the book, or the app leaves the screen.
  function controller(env) {
    var s = null, last = null; // last: where the last piece started, so the next Play goes on there when the page was not changed.
    function end() { if (s) { s = null; env.ui.playing(false); } }
    function stopHere() { if (s) env.native.stop(); end(); }
    function play() {
      var now = env.page.now(); if (!now) return;
      env.ui.playing(true); env.page.hide();
      s = { n: 0, ready: false, seq: 0, pieces: [], heard: -1, next: 0, chap: now.chap, opening: false };
      s.n = env.native.start(now.lang);
      if (!s.n) { end(); env.ui.say(WHY.engine); }
    }
    function load(now, from) {
      s.seq++; s.chap = now.chap; s.book = now.id; s.chapters = now.n; s.opening = false; s.heard = -1; s.next = 0;
      s.pieces = now.bad ? [] : chunks(now.text, env.breaks(now.root), from, s.max); s.text = now.text;
      if (s.pieces.length) pump(); else advance();
    }
    function advance() { // The next chapter, or the end of the book.
      var mine = s, i = s.chap + 1; if (i >= s.chapters) return stopHere();
      s.opening = true;
      env.page.open(i).then(function () {
        if (s !== mine) return;
        var now = env.page.now(); if (!now || now.chap !== i) return stopHere();
        load(now, 0);
      });
    }
    function pump() { // Two pieces wait behind the one that is spoken, so there is no gap, and a stop is heard soon.
      while (s.next < s.pieces.length && s.next < s.heard + AHEAD) { env.native.say(s.n, s.seq + ':' + s.next, say(s.text, s.pieces[s.next])); s.next++; }
    }
    function begin(max) {
      var now = env.page.now(); if (!now || now.chap !== s.chap) return stopHere();
      s.ready = true; s.max = Math.min(PIECE, max || PIECE);
      load(now, last && last.id === now.id && last.chap === now.chap && env.page.pageOf(last.a) === now.page ? last.a : now.from);
    }
    function piece(id) { var m = /^(\d+):(\d+)$/.exec(id || ''); return m && +m[1] === s.seq && s.pieces[+m[2]] ? +m[2] : -1; }
    function event(e) {
      if (!s || !e || e.s !== s.n) return; // Of an earlier reading.
      if (e.ready) return s.ready ? undefined : begin(e.max);
      if (e.fail) { var w = WHY[e.fail] || WHY.engine, l = env.lang(); end(); return env.ui.say(typeof w === 'function' ? w(l ? ' (' + l + ')' : '') : w); }
      if (e.stopped) return end();
      if (e.err) { stopHere(); return env.ui.say(WHY.engine); }
      var k;
      if (e.start && (k = piece(e.start)) >= 0) {
        s.heard = k; last = { id: s.book, chap: s.chap, a: s.pieces[k].a };
        var cur = env.page.where(); if (!cur || cur.chap !== s.chap) return stopHere();
        var p = env.page.pageOf(last.a); if (p !== cur.page) env.page.turn(p);
        env.ui.awake(); pump();
      } else if (e.done && (k = piece(e.done)) === s.pieces.length - 1) advance();
    }
    // The page moved. Our own turns land on the page of the piece that is spoken. Any other move ends the reading.
    function moved() {
      if (!s || s.opening) return;
      var cur = env.page.where(), at = s.pieces[Math.max(s.heard, 0)];
      if (!s.ready || !cur || cur.chap !== s.chap || !at || env.page.pageOf(at.a) !== cur.page) stopHere();
    }
    return { toggle: function () { if (s) stopHere(); else play(); }, event: event, moved: moved, active: function () { return !!s; } };
  }

  // ---------------------------------------------------------------- the page
  if (typeof window !== 'undefined' && window.Shelf && Shelf.read) {
    var btn = document.getElementById('listen'), icon = btn.firstElementChild.firstElementChild, langNow = '';
    var c = controller({
      native: { start: function (l) { langNow = l; return Native.speakStart(l); }, say: function (n, id, t) { Native.speakSay(n, id, t); }, stop: function () { Native.speakStop(); } },
      page: Shelf.read, breaks: breaks, lang: function () { return langNow; },
      ui: {
        playing: function (on) { icon.setAttribute('d', on ? 'M8 5v14M16 5v14' : 'M8 5l11 7-11 7z'); btn.setAttribute('aria-label', on ? 'Stop reading aloud' : 'Read aloud'); btn.setAttribute('aria-pressed', on); },
        say: function (t) { Shelf.card({ text: t }); },
        awake: function () { Shelf.read.touched(); } // A listener does not touch the screen, and the screen must not sleep, because reading ends when it does. Ten minutes after the last piece it may.
      }
    });
    btn.onclick = c.toggle; window.onSpeech = c.event; Shelf.read.moved = c.moved;
  }
  return { chunks: chunks, breaks: breaks, controller: controller, say: say, PIECE: PIECE };
})();
if (typeof module !== 'undefined') module.exports = Speak;
