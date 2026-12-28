'use strict';
// What may be stored, and the backup file. docs/CONTEXT.html, "The backup file", has the format and the limits.
// Only the names below are read, one by one, so nothing else in a file or in the storage has an effect. No page and no Native here.
var Backup = (function () {
  var MAX = 4194304, LATEST = 9007199254740991, BOOKS = 5000, FAVS = 5000, MARKS = 500, HIGHLIGHTS = 2000, WORDS = 500, ID = /^[0-9a-f]{16}$/;
  // What separates words. Keeps # and +, for C# and C++.
  var BARE = /[\x00-\x22\x24-\x2a\x2c-\x2f\x3a-\x40\x5b-\x60\x7b-\xbf\u2000-\u206f\u3000-\u303f]+/;
  function isObject(v) { return !!v && typeof v === 'object' && !Array.isArray(v); }
  function whole(v, from, to) { return typeof v === 'number' && Math.floor(v) === v && v >= from && v <= to; }
  function part(v) { return typeof v === 'number' && v >= 0 && v <= 1; }
  function cut(s, n) { return s.length <= n ? s : s.slice(0, /[\ud800-\udbff]/.test(s[n - 1]) ? n - 1 : n); }

  // Each check returns a clean copy, and calls lost() when something was left out or cut.
  function when(v, lost) { if (v === undefined) return 0; if (whole(v, 0, LATEST)) return v; lost(); return 0; }
  function text(v, n, lost) { if (typeof v !== 'string') { if (v !== undefined) lost(); return ''; } var s = cut(v, n); if (s !== v) lost(); return s; }
  function list(v, most, lost, check) {
    if (v === undefined) return []; if (!Array.isArray(v)) { lost(); return []; }
    var out = [];
    for (var i = 0; i < v.length; i++) { if (out.length >= most) { lost(); break; } var x = isObject(v[i]) ? check(v[i]) : null; if (x) out.push(x); else lost(); }
    return out;
  }
  function spot(v) { // A place in the text, or null.
    var k = v.k === undefined ? -1 : v.k;
    return whole(v.s, 0, 19999) && whole(v.o, 0, 16777216) && whole(k, -1, 100000) && part(v.p) ? { s: v.s, o: v.o, k: k, p: v.p } : null;
  }
  function place(v, lost) {
    var x = spot(v); if (!x) return null;
    x.n = when(v.n, lost); x.done = v.done === true; if (v.done !== undefined && typeof v.done !== 'boolean') lost();
    x.marks = list(v.marks, MARKS, lost, function (m) { var y = spot(m); if (y) y.t = text(m.t, 200, lost); return y; });
    x.hl = list(v.hl, HIGHLIGHTS, lost, function (h) {
      return whole(h.s, 0, 19999) && whole(h.a, 0, 16777216) && whole(h.b, 0, 16777216) && h.a < h.b && part(h.p) ? { s: h.s, a: h.a, b: h.b, p: h.p, t: text(h.t, WORDS, lost) } : null;
    });
    var y = v.said; // The sentence that was read aloud last, and the moment in its sound when that is known.
    if (isObject(y) && whole(y.s, 0, 19999) && whole(y.a, 0, 16777216)) {
      x.said = { s: y.s, a: y.a };
      if (whole(y.ms, 0, 3600000) && typeof y.v === 'string' && /^[0-9a-f]{32,64}\.\d{1,7}$/.test(y.v)) { x.said.ms = y.ms; x.said.v = y.v; } else if (y.ms !== undefined || y.v !== undefined) lost();
      if (whole(y.e, y.a + 1, 16777216)) x.said.e = y.e; else if (y.e !== undefined) lost();
    } else if (y !== undefined) lost();
    return x;
  }
  function checked(empty, good, fill) {
    return function (v) {
      var r = { value: empty(), dropped: false }, lost = function () { r.dropped = true; };
      if (good(v)) fill(r.value, v, lost); else lost();
      return r;
    };
  }
  var places = checked(function () { return {}; }, isObject, function (out, v, lost) {
    var n = 0;
    Object.keys(v).forEach(function (id) {
      var x = n < BOOKS && ID.test(id) && isObject(v[id]) ? place(v[id], lost) : null; if (!x) return lost();
      out[id] = x; n++;
    });
  });
  var favs = checked(function () { return []; }, Array.isArray, function (out, v, lost) {
    list(v, FAVS, lost, function (f) {
      var id = f.id, ok = typeof id === 'string' && (ID.test(id) || (id.indexOf('net ') === 0 && id.length >= 5 && id.length <= 610));
      if (!ok || typeof f.title !== 'string' || !f.title || f.title.length > 300 || typeof f.author !== 'string' || f.author.length > 300) return null;
      return { id: id, title: f.title, author: f.author, t: when(f.t, lost) };
    }).forEach(function (f) { out.push(f); });
  });
  function oneOf(l) { return function (v) { return l.indexOf(v) >= 0; }; }
  function yesNo(v) { return typeof v === 'boolean'; }
  var SETTINGS = { size: function (v) { return whole(v, 15, 27); }, font: oneOf(['literata', 'newsreader', 'vollkorn']), theme: oneOf(['day', 'night', 'auto']),
    bright: function (v) { return v === -1 || part(v); }, warm: part, sort: oneOf(['recent', 'title', 'author']), awake: yesNo, keys: yesNo };
  var settings = checked(function () { return {}; }, isObject, function (out, v, lost) {
    Object.keys(SETTINGS).forEach(function (k) { if (v[k] === undefined) return; if (SETTINGS[k](v[k])) out[k] = v[k]; else lost(); });
  });
  function shelf(v) { // The books that were on the shelf. Only to show what a backup was made of.
    return list(v, BOOKS, function () {}, function (b) { return ID.test(b.id) && typeof b.title === 'string' && typeof b.author === 'string' ? { id: b.id, title: cut(b.title, 300), author: cut(b.author, 300) } : null; });
  }

  function tooBig(s) { // Counted as UTF-8, the way the file is written.
    if (s.length > MAX) return true; if (s.length * 3 <= MAX) return false;
    for (var i = 0, n = 0; i < s.length; i++) { var c = s.charCodeAt(i); n += c < 128 ? 1 : c < 2048 ? 2 : c >= 0xd800 && c < 0xdc00 ? (i++, 4) : 3; }
    return n > MAX;
  }
  function make(p, f, s, books, now) {
    var t = JSON.stringify({ app: 'shelf-contained', version: 1, made: now, places: places(p).value, favs: favs(f).value, settings: settings(s).value, books: shelf(books) });
    return tooBig(t) ? { error: 'too_big' } : { text: t };
  }
  function read(t) {
    if (tooBig(t)) return { error: 'too_big' };
    var v; try { v = JSON.parse(t); } catch (e) { return { error: 'not_backup' }; }
    if (!isObject(v) || v.app !== 'shelf-contained' || !whole(v.version, 1, LATEST)) return { error: 'not_backup' };
    if (v.version > 1) return { error: 'newer' };
    if (!isObject(v.places) || !Array.isArray(v.favs) || !isObject(v.settings)) return { error: 'not_backup' };
    var d = { made: when(v.made, function () {}), places: places(v.places).value, favs: favs(v.favs).value, settings: settings(v.settings).value, books: shelf(v.books) }, c = { books: 0, marks: 0, hl: 0, favs: d.favs.length };
    Object.keys(d.places).forEach(function (id) { c.books++; c.marks += d.places[id].marks.length; c.hl += d.places[id].hl.length; });
    return { data: d, counts: c };
  }

  // Title and author as one key. Empty when either is missing, because "Untitled" by nobody is not one book.
  var keys = Object.create(null);
  function keyOf(x) {
    var title = x.title || '', author = x.author || '', id = title + '\n' + author; if (id in keys) return keys[id];
    var t = title.normalize('NFC').toLowerCase().split(BARE).join(''), a = author.normalize('NFC').toLowerCase().split(BARE).sort().join('');
    return (keys[id] = t && a ? t + '|' + a : '');
  }

  function same(x, y) { return x.s === y.s && x.o === y.o && x.k === y.k; }
  function byText(x, y) { return x.s - y.s || x.a - y.a || y.b - x.b; }
  function byPlace(x, y) { return x.p - y.p || x.s - y.s || x.o - y.o; }
  // Both give { list, added, skipped }. What is here stays, and what does not fit is counted.
  function joinMarks(mine, theirs) {
    var out = mine.slice(), seen = {}, added = 0, skipped = 0, name = function (m) { return m.s + ' ' + m.o + ' ' + (m.k === undefined ? -1 : m.k); };
    mine.forEach(function (m) { seen[name(m)] = true; });
    theirs.forEach(function (m) { if (seen[name(m)]) return; if (out.length >= MARKS) { skipped++; return; } seen[name(m)] = true; out.push(m); added++; });
    return { list: added ? out.sort(byPlace) : out, added: added, skipped: skipped };
  }
  function joinHighlights(mine, theirs) { // Those that touch become one. The longest of them gives the words, whatever the order was.
    var all = mine.map(function (h) { return { h: h, mine: true }; }).concat(theirs.map(function (h) { return { h: h }; })).sort(function (x, y) { return byText(x.h, y.h) || (x.mine ? -1 : 1); }), groups = [], g;
    all.forEach(function (x) {
      var h = x.h;
      if (!g || g.s !== h.s || h.a > g.b) groups.push(g = { s: h.s, a: h.a, b: h.b, best: x, mine: [], fresh: false });
      var long = h.b - h.a, best = g.best.h.b - g.best.h.a; if (long > best || (long === best && x.mine && !g.best.mine)) g.best = x;
      g.b = Math.max(g.b, h.b); if (x.mine) g.mine.push(h); else g.fresh = true;
    });
    groups.forEach(function (n) { if (n.mine.some(function (h) { return h.a === n.a && h.b === n.b; })) n.fresh = false; }); // It was here already.
    var out = [], added = 0, skipped = 0, room = HIGHLIGHTS;
    groups.forEach(function (n) { if (n.mine.length) room -= n.fresh ? 1 : n.mine.length; });
    groups.forEach(function (n) {
      if (!n.fresh) { out = out.concat(n.mine); return; }
      if (!n.mine.length && room-- <= 0) { skipped++; return; }
      out.push({ s: n.s, a: n.a, b: n.b, p: n.best.h.p, t: n.best.h.t }); added++;
    });
    return { list: out, added: added, skipped: skipped };
  }
  // Adds what the file has to what is here. Nothing here is removed or replaced.
  function merge(mine, theirs, haveSettings) {
    var copy = function (v) { return JSON.parse(JSON.stringify(v)); }, out = { places: copy(mine.places), favs: copy(mine.favs), settings: copy(haveSettings ? mine.settings : theirs.settings), added: { places: 0, marks: 0, hl: 0, favs: 0 }, skipped: 0 }, n = out.added;
    var room = BOOKS - Object.keys(out.places).length;
    Object.keys(theirs.places).forEach(function (id) {
      var t = copy(theirs.places[id]), m = out.places[id], extra = t.marks;
      if (!m) { if (room-- <= 0) { out.skipped++; return; } m = out.places[id] = copy(t); m.marks = []; m.hl = []; n.places++; }
      else if (m.s === 0 && m.o === 0 && !(m.k > 0) && !m.done && !(m.said && (m.said.a || m.said.ms))) { m.s = t.s; m.o = t.o; m.k = t.k; m.p = t.p; m.done = t.done; if (t.said) m.said = t.said; else delete m.said; if (t.s || t.o || t.said) n.places++; } // A book that was only opened here has no place to lose.
      else if (t.p > 0 && !same(t, { s: m.s, o: m.o, k: m.k === undefined ? -1 : m.k })) extra = extra.concat({ s: t.s, o: t.o, k: t.k, p: t.p, t: 'Place from backup' });
      var marks = joinMarks(m.marks || [], extra), hl = joinHighlights(m.hl || [], t.hl);
      m.marks = marks.list; m.hl = hl.list; n.marks += marks.added; n.hl += hl.added; out.skipped += marks.skipped + hl.skipped;
    });
    theirs.favs.forEach(function (f) {
      var k = keyOf(f); if (out.favs.some(function (x) { return x.id === f.id || (k && keyOf(x) === k); })) return;
      if (out.favs.length >= FAVS) { out.skipped++; return; }
      out.favs.push(copy(f)); n.favs++;
    });
    return out;
  }

  return { places: places, favs: favs, settings: settings, make: make, read: read, merge: merge, keyOf: keyOf, BARE: BARE, MAX: MAX, BOOKS: BOOKS, FAVS: FAVS, MARKS: MARKS, HIGHLIGHTS: HIGHLIGHTS, WORDS: WORDS, cut: cut };
})();
if (typeof module !== 'undefined') module.exports = Backup;
