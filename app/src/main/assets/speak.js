'use strict';
// Read aloud. Cuts a chapter into short pieces, hands them to the voice of the device, or to the Google voice when it is on, a few at a time, and turns the pages along.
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
    var i = from; if (i >= r.text.length || JOINED.test(r.text.charAt(i))) return from;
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
  // Why the Google voice stopped. The voice of the device then goes on at the first letter that was not heard.
  var GOOGLE = {
    offline: 'Offline is on, so the Google voice cannot read.',
    off: 'The Google voice was turned off.',
    no_key: 'The Google voice has no key that works on this device. Put it in again from the Voices card.',
    limit: 'The Google voice has reached its monthly limit of characters.',
    brake: 'The Google voice takes a break, because it sent 120,000 characters in an hour.',
    no_voice: 'Google has no WaveNet voice for the language of this book.',
    no_answer: 'Google did not answer.',
    not_secure: 'The connection to Google is not secure, so nothing was sent.',
    no_room: 'This device is too full to keep the sound of the Google voice.',
    damaged: 'A piece of sound of the Google voice could not be played.',
    removed: 'The saved sound of the Google voice was deleted.',
    key: 'Google did not accept the key.',
    key_app: 'The key is not allowed for this app. Compare the package name and the SHA-1 on the Voices card with the ones at Google.',
    api_off: 'The key cannot use Cloud Text-to-Speech. Turn that service on in your Google project, and allow it for the key.',
    billing: 'Google says that billing is off for the project of the key.',
    quota: 'Google says that the key has reached a limit of its own.',
    other: 'The Google voice cannot go on.'
  }, GOES_ON = ' The voice of your device reads on until the next Play.';
  // env = { native: { start(lang, how) -> session, say(session, id, text, ms, key), stop() -> mark, where() -> mark, until(ms) }, lang(), read({root}) -> { text, breaks, gaps },
  //         wait(ms, f) -> function that calls it off, time(),
  //         page: { now() -> with said, the start of the sentence that was spoken last in this chapter, or -1, and mark, the moment in its sound, where(), pageOf(offset), edge() -> where the next page starts or -1, turn(page), peek(chapter) -> promise of { root, bad }, open(chapter) -> promise, spoke(offset), moment(ms, key), turned(offset), began(), stopped(), keep(), hide(), hear(from, to), rest() },
  //         ui: { playing(on, waiting, why), say(text, code), awake(google, stay), slept() } }
  // One reading is s. It ends when the person taps the button or goes anywhere (left), or when the app says so (closed book, left the screen).
  // The page says left() at the start of every move of the person, when the person marks text, and when the book closes, and never for a turn or a chapter of ours. Nothing here guesses it from page numbers.
  // The page also keeps where the last piece started, and forgets it at a move, so the next Play goes on there, also in another layout or on another day.
  // With it goes the moment in the sound of that piece: ms, the key that names the sound, and e, the letter the page had been turned to in the middle of it.
  // Another voice, speed or text has another key, and then Android starts the piece at its first letter.
  function controller(env) {
    var s = null, told = '', pace = 65, off = null, nap = 0, due = 0, woken = null; // told: why the Google voice failed the last time, so the same reason is not explained at every Play.
    function still() { if (off) off(); off = null; }
    function end() { still(); clock(false); if (s) { s = null; env.page.hear(-1); env.ui.playing(false); } }
    // The sleep timer. nap: minutes, -1 for the end of the chapter, 0 for off. It is kept until it has stopped a reading, and every Play begins the whole time again, so a touch by mistake does not make the voice read all night.
    function clock(on) { if (woken) woken(); woken = null; due = 0; var ms = on && nap > 0 ? nap * 60000 : 0; if (s) env.native.until(ms); if (ms) { due = env.time() + ms; woken = env.wait(ms, sleep); } } // Android knows the time too, because it may hold back the timers of a page that nobody sees.
    function sleep() { stopHere(); slept(); }
    function slept() { nap = 0; env.page.stopped(); env.page.rest(); env.ui.slept(); }
    function stopHere() { if (s) mark(env.native.stop()); end(); }
    // Where the sound is. The piece can be the next one already, when the news of its start is still on the way.
    function mark(m) {
      var k = s && m ? piece(m.id) : -1; if (k < 0 || k < s.heard || !(m.ms >= 0) || !m.key) return;
      if (k > s.heard) env.page.spoke(Math.max(s.pieces[k].a, s.from)); env.page.moment(m.ms, m.key);
    }
    function play() {
      var now = env.page.now(); if (!now) return;
      env.ui.playing(true, true); env.page.hide();
      s = { n: 0, ready: false, seq: 0, pieces: [], heard: -1, next: 0, chap: now.chap, lang: now.lang, spoke: false, waiting: true, spot: -1, again: -1, why: '', later: null, mark: null, back: null, kept: null };
      s.n = env.native.start(now.lang, 0);
      if (!s.n) { end(); env.ui.say(WHY.engine, 'engine'); } else clock(true);
    }
    function calm(f) { if (env.page.where()) f(); else s.later = f; } // While a typeface loads there is no page to turn, so it waits for laid().
    function load(now, from, at) { // at: cut from exactly this letter.
      still(); s.since = 0;
      s.seq++; s.chap = now.chap; s.chapters = now.n; s.heard = -1; s.next = 0; s.pieces = []; s.from = from; s.spot = -1;
      s.read = env.read(now); s.more = now.bad ? function () { return null; } : cursor(s.read, at >= 0 ? at : wordStart(s.read, from), s.max);
      pump(); if (!s.pieces.length) advance();
    }
    // The next chapter with something to say, or the end of the book. The ones without are looked at and not opened, so neither the page nor the place moves for them.
    function advance() {
      var mine = s, i = s.chap, skipped = 0; s.seq++; // Late news of this chapter counts no more.
      function give(say) { if (nap < 0 && mine.spoke) return sleep(); stopHere(); if (say) env.ui.say(WHY.nothing, 'nothing'); }
      (function next() {
        if (++i >= mine.chapters) return give(!mine.spoke);
        env.page.peek(i).then(function (x) {
          if (s !== mine) return;
          if (x.bad || !cursor(env.read(x), 0, PIECE)()) return skipped++ < SKIP ? next() : give(true);
          calm(function () {
            env.page.open(i).then(function () {
              if (s !== mine) return;
              var now = env.page.now(); if (!now || now.chap !== i) return stopHere();
              if (nap < 0 && mine.spoke) return sleep(); // The next Play begins with this chapter.
              load(now, 0);
            });
          });
        });
      })();
    }
    function pump() { // Two pieces wait behind the one that is spoken, so there is no gap, and a stop is heard soon.
      for (var p; s.next < s.heard + AHEAD && (p = s.more()); s.next++) { s.pieces.push(p); var m = s.next ? null : s.mark; env.native.say(s.n, s.seq + ':' + s.next, say(s.read, p), m ? m.ms : 0, m ? m.key : ''); }
    }
    function begin() {
      var now = env.page.now(); if (!now || now.chap !== s.chap) return stopHere();
      // When a voice fails before its first sound, the moment still counts for the next one.
      s.mark = s.again >= 0 ? s.kept : now.said >= 0 && now.mark || null; s.back = s.kept = s.mark;
      if (s.again >= 0) load(now, s.from, s.again); else load(now, now.said >= 0 ? now.said : now.from); s.mark = null;
    }
    // The Google voice is over, so the voice of the device starts at the first letter of the piece that failed.
    // Or that voice could not make a sound file, and then Android speaks the rest of this reading itself. It sounds the same, so nobody is told.
    function fall(e) {
      var k = piece(e.id); still(); if (e.id && k < 0) return stopHere();
      var own = e.id && !s.google; if (!own) s.why = GOOGLE[e.fallback] || GOOGLE.other; if (k !== 0 || s.heard >= 0) s.kept = null; if (s.heard >= 0 && k > s.heard) env.page.spoke(Math.max(s.pieces[k].a, s.from)); // The one before was heard whole.
      s.plain = own; s.again = k < 0 ? -1 : s.pieces[k].a; s.ready = s.google = false; s.waiting = true; s.later = null;
      env.ui.playing(true, true); s.n = env.native.start(s.lang, own ? 2 : 1); if (!s.n) return end(); // The app has left the screen.
      if (!own && told !== e.fallback) { told = e.fallback; env.ui.say(s.why + GOES_ON, 'google'); }
    }
    function piece(id) { var m = /^(\d+):(\d+)$/.exec(id || ''); return m && +m[1] === s.seq && s.pieces[+m[2]] ? +m[2] : -1; }
    function follow(o) { var cur = env.page.where(), p; if (cur && (p = env.page.pageOf(o)) !== cur.page) env.page.turn(p); }
    // A sentence can run over the end of the page. Android says when a sentence starts, and before version 8 nothing more, so the turn in the middle of one goes by the clock:
    // pace is the time for one letter, measured on the sentences before. It is a good guess and no more, and the start of the next sentence puts the page right.
    function ahead(k, t) {
      still(); var p = s.pieces[k], cur = env.page.where(); if (!cur || env.page.pageOf(p.b - 1) <= cur.page) return;
      var edge = env.page.edge(), mine = s; if (edge <= p.a || edge >= p.b) return;
      off = env.wait(Math.max(0, t + (edge - p.a) * pace - env.time()), function () { off = null; if (s !== mine || s.heard !== k) return; s.spot = edge; env.page.turned(edge); follow(edge); ahead(k, t); });
    }
    function started(k, ms) { // ms: how far into the piece the sound begins.
      var t = env.time() - ms, back = ms && s.back || null, b = s.pieces[s.heard], n = b ? b.b - b.a : 0; if (s.since && k === s.heard + 1 && n >= 40) pace = Math.max(20, Math.min(300, pace * 0.6 + (t - s.since) / n * 0.4)); s.since = t;
      s.spoke = true; if (s.waiting) { s.waiting = false; env.ui.playing(true, false, s.why && s.why + GOES_ON); }
      if (s.google) told = '';
      s.heard = k; env.page.spoke(s.spot = Math.max(s.pieces[k].a, s.from)); // A word that began on the page before does not turn back to it.
      if (back) { env.page.moment(ms, back.key); if (back.e > s.spot && back.e < s.pieces[k].b) env.page.turned(s.spot = back.e); } s.back = null; // It goes on in the middle, on the page that was open then.
      env.page.hear(s.pieces[k].a, s.pieces[k].b); follow(s.spot); ahead(k, t); env.page.began(); env.ui.awake(s.google, s.google || s.plain || !nap); pump();
    }
    function over() { still(); follow(s.spot = s.pieces[s.heard].b - 1); env.page.keep(); advance(); } // The last letter may stand pages after the start of the piece.
    function event(e) {
      if (!s || !e || e.s !== s.n) return; // Of an earlier reading.
      if (e.ready) { if (s.ready) return; s.ready = true; s.google = /-wavenet-/i.test(e.voice || ''); s.max = Math.min(PIECE, e.max || PIECE); return calm(begin); }
      if (e.fallback) return fall(e);
      if (e.fail) { var w = WHY[e.fail] || WHY.engine, l = env.lang(), g = s.why ? s.why + ' ' : ''; end(); return env.ui.say(g + (typeof w === 'function' ? w(l ? ' (' + l + ')' : '') : w), e.fail); }
      if (e.stopped) { mark(e); end(); return e.stopped === 'timer' ? slept() : e.stopped === 'remote' ? env.page.stopped() : env.page.keep(); } // The sleep timer of Android, Stop on the lock screen or on headphones, or: the app has left the screen, or another app has the sound. The page saved its place before this moment.
      if (e.err) { stopHere(); return env.ui.say(WHY.engine, 'engine'); } // The engine is gone already. Speaker.java tells of no late ones.
      var k;
      if (e.start) { if ((k = piece(e.start)) > s.heard) started(k, e.ms > 0 ? e.ms : 0); } // A late one would turn the page back.
      else if (e.done && (k = piece(e.done)) >= 0) {
        if (k === s.heard) still();
        if (k > s.heard) started(k, 0); // Some engines say nothing about the start of a short piece.
        if (k === s.pieces.length - 1) calm(over); // pump() has asked for more already, so there is none.
      }
    }
    // The same text has a new layout: another size of the screen or the letters, or another typeface.
    function laid() { if (!s) return; var f = s.later; s.later = null; if (s.spot >= 0) { follow(s.spot); if (s.heard >= 0) { env.page.hear(s.pieces[s.heard].a, s.pieces[s.heard].b); ahead(s.heard, s.since); } } if (f) f(); } // The end of the page is somewhere else now.
    return { toggle: function () { if (s) { stopHere(); env.page.stopped(); } else play(); }, event: event, left: stopHere, laid: laid,
      nap: function (m) { nap = m; clock(!!s); }, // Chosen while it reads, the time begins now.
      until: function () { return { nap: nap, min: due ? Math.max(1, Math.ceil((due - env.time()) / 60000)) : 0 }; },
      tell: function () { if (s && s.heard >= 0) mark(env.native.where()); return !!s; } }; // The page asks before it stores the place.
  }

  // ---------------------------------------------------------------- the page
  if (typeof window !== 'undefined' && window.Shelf && Shelf.read) {
    var $ = Shelf.$, btn = $('listen'), icon = btn.firstElementChild.firstElementChild, langNow = '', state = '', card = null, works = false; // works: a voice of the device has spoken since the app started.
    var TIP = 'Robot voice? Get a better one, free and offline: 1. Install SherpaTTS from F-Droid. 2. Open it once so it can grab a voice. 3. Tap Choose voice below, then pick SherpaTTS.';
    var OFF = 'Reading aloud is off.';
    // The Voices card: what Play is doing, then the way to a better voice. Android 10 is the oldest that SherpaTTS runs on.
    function voices(text) {
      // An older device has one engine and nothing to choose once it speaks, and the settings of Android there are a window without a way out that people see.
      var tip = Native.voiceTip(), set = works && !tip, b = set ? [] : [{ label: 'Choose voice', main: !works, go: function () { if (!Native.chooseVoice()) Shelf.card({ text: 'This device has no settings for voices that the app can open.' }); } }];
      if (tip) b.push({ label: 'F-Droid', go: function () { if (!Native.link('sherpa')) Shelf.card({ text: 'This device has no browser to open the website.' }); } });
      b.push({ label: 'Google Cloud voice', go: function () { google(); return true; } });
      var full = function (t) { return 'Voices\n' + t + (works ? '\n\nA voice works on this device already. ' + (set ? 'To change it, open the settings of Android, then Accessibility, then Text-to-speech output.' : 'You do not have to choose one.') : '') + (tip ? '\n\n' + TIP : '') + (set ? '' : '\n\nChoose voice opens the settings of Android. The Back button of your device brings you here again.'); };
      card = Shelf.card({ text: full(text), stack: true, buttons: b.concat({ label: 'Close', main: works }) }); card.now = function (t) { card.say(full(t)); };
    }
    // The card of the Google voice. Its buttons only open windows of Android, and what is decided there comes back as onGoogle(). The package name and the SHA-1 show before there is a key, because the key is made with them.
    var mine = null;
    function count(n) { return (+n || 0).toString().replace(/\B(?=(\d{3})+$)/g, ','); }
    function google() {
      var g = JSON.parse(Native.google()), b = [], add = function (label, what) { b.push({ label: label, main: !b.length, go: function () { Native.googleAsk(what); return true; } }); };
      add(g.on ? 'Turn off' : 'Turn on', g.on ? 'off' : 'on'); add(g.key ? 'Change the key' : 'Add a key', 'key'); if (g.cert) add('Copy SHA-1', 'copy'); add('Change the limit', 'limit');
      if (g.key) add('Remove key', 'remove'); if (g.size) add('Delete all clips', 'clear');
      mine = Shelf.card({ stack: true, buttons: b.concat({ label: 'Close' }), text: 'Google Cloud voice\n' + (g.on ? g.key ? 'On, from the next Play.' : 'On, but there is no key.' : 'Off.' + (g.key ? ' A key is saved.' : ' It needs a key of your own.')) +
        '\n\nThis month: ' + count(g.used) + ' of ' + count(g.limit) + ' characters, on this device only.\nSaved sound: ' + (g.size / 1048576).toFixed(1) + ' MB.' +
        '\n\nTo make a key for this app only, give Google these two:\nPackage name: ' + g.app + '\nSHA-1: ' + (g.cert || 'Android does not tell.') });
    }
    window.onGoogle = function () { if (mine && mine.open()) google(); };
    function pill(t) { $('wait').lastElementChild.textContent = t; $('wait').setAttribute('aria-label', 'Stop. ' + t); $('wait').hidden = !t; } // At the top of the page while it reads, so one tap stops it and the bars can stay away.
    function moment(t) { return t ? JSON.parse(t) : null; }
    var c = controller({
      wait: function (ms, f) { var t = setTimeout(f, ms); return function () { clearTimeout(t); }; }, time: function () { return Date.now(); },
      native: { start: function (l, how) { langNow = l; return Native.speakStart(l, how); }, say: function (n, id, t, ms, key) { Native.speakSay(n, id, t, ms, key); }, stop: function () { return moment(Native.speakStop()); }, where: function () { return moment(Native.speakAt()); }, until: function (ms) { Native.speakUntil(ms); } },
      page: Shelf.read, read: function (x) { return read(x.root); }, lang: function () { return langNow; },
      ui: {
        playing: function (on, waiting, why) {
          icon.setAttribute('d', on ? 'M8 5v14M16 5v14' : 'M8 5l11 7-11 7z'); btn.setAttribute('aria-label', on ? 'Stop reading aloud' : 'Read aloud'); btn.setAttribute('aria-pressed', on);
          state = waiting ? 'Getting the voice ready\u2026' : on ? 'Reading aloud.' + (why ? ' ' + why : '') : OFF;
          pill(on ? waiting ? state : 'Reading aloud' + ends() : ''); Shelf.speak(waiting ? state : '');
          $('voices').hidden = false; if (card && card.open()) card.now(state); // From the first Play on.
        },
        say: function (t, code) { if (/^no_|^network/.test(code)) { works = false; voices(t); } else Shelf.card({ text: t }); },
        slept: function () { naps(); },
        awake: function (cloud, stay) { if (!cloud) works = true; pill((cloud ? 'Google voice, ' + count(Native.googleUsed()) + ' characters used this month' : 'Reading aloud') + ends()); if (stay) Shelf.read.touched(); } // A listener does not touch the screen. It stays on for who reads along, and for a voice that ends with it. With a sleep timer it may go dark.
      }
    });
    function ends() { var u = c.until(); return u.nap < 0 ? ', to the end of the chapter' : u.min ? ', ' + u.min + ' min left' : ''; }
    function naps() { var m = c.until().nap; [].forEach.call($('nap').querySelectorAll('button'), function (b) { var on = +b.getAttribute('data-m') === m; b.className = on ? 'on' : ''; b.setAttribute('aria-pressed', on); }); }
    $('nap').onclick = function (e) { var m = e.target.getAttribute('data-m'); if (m == null) return; c.nap(+m); naps(); if (state && !$('wait').hidden && state !== 'Getting the voice ready\u2026') pill('Reading aloud' + ends()); };
    naps();
    btn.onclick = $('wait').onclick = c.toggle; $('voices').onclick = function () { voices(state); }; window.onSpeech = c.event; Shelf.read.left = c.left; Shelf.read.laid = c.laid; Shelf.read.tell = c.tell;
  }
  return { cursor: cursor, wordStart: wordStart, read: read, controller: controller, say: say };
})();
if (typeof module !== 'undefined') module.exports = Speak;
