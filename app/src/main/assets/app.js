'use strict';
(function () {
  var $ = function (id) { return document.getElementById(id); };
  var SIDE = 38, WIDEST = 680, TOP = 40, BOTTOM = 50, CHARS_PER_MIN = 1200; // about 220 words a minute
  var SHY = '\u00ad';
  // What is stored may be damaged or come from another version, and must never stop the app. The raw text of a value that was not all right is kept once, under bad-.
  var CHECKS = { settings: Backup.settings, places: Backup.places, favs: Backup.favs };
  var get = function (k, d) {
    var t = Native.load(k), v, bad = false; if (!t) return d;
    try { v = JSON.parse(t); if (CHECKS[k]) { var r = CHECKS[k](v); v = r.value; bad = r.dropped; } else if (typeof v !== typeof d || Array.isArray(v) !== Array.isArray(d)) throw 0; } catch (e) { v = d; bad = true; }
    if (bad && !Native.load('bad-' + k)) Native.store('bad-' + k, t);
    return v;
  };
  var put = function (k, v) { Native.store(k, JSON.stringify(v)); };
  var el = function (tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; };

  function usual(s) { return { size: s.size || 19, font: s.font || 'literata', bright: s.bright == null ? -1 : s.bright, warm: s.warm || 0, sort: s.sort || 'recent', theme: s.theme || 'day', awake: s.awake === true, keys: s.keys === true }; }
  var set = usual(get('settings', {}));
  var places = get('places', {}), books = [], info = {};

  // ---------------------------------------------------------------- library
  var HUES = ['#1f4a5c', '#35573f', '#7a2f2b', '#4b3a63', '#7a5320', '#2c4d78'];
  var pics = Object.create(null), npics = 0; // Pictures of earlier drawings, by address. Used again, because loading and decoding them is what takes time.
  function keepPics(box) { // At most 500, the newest.
    var l = [].slice.call(box.querySelectorAll('img'), 0, 300); if (npics + l.length > 500) { pics = Object.create(null); npics = 0; }
    l.forEach(function (i) { var a = i.getAttribute('src'); i.parentNode.removeChild(i); npics++; (pics[a] = pics[a] || []).push(i); });
  }
  function cover(b) { // Only books on the tablet have a picture.
    var d = el('div', 'cover'); if (!b.cover) { plain(d, b); return d; }
    var from = '/cover/' + b.id, i = (pics[from] || []).pop(); if (i) npics--; else { i = el('img'); if (!fresh) i.loading = 'lazy'; i.src = from; }
    i.onerror = function () { if (i.parentNode !== d) return; d.removeChild(i); plain(d, b); }; i.alt = ''; d.appendChild(i); return d;
  }
  function plain(d, b) {
    d.className += ' plain';
    d.style.background = HUES[(parseInt(String(b.id).slice(0, 4), 16) || b.title.length) % HUES.length];
    d.appendChild(el('b', '', b.title)); d.appendChild(el('i', '', b.author));
  }
  function status(b) { var p = places[b.id]; return !p ? 'New' : p.done ? 'Finished' : Math.floor(p.p * 100) + '%'; }
  function seq(b) { return (places[b.id] || {}).n || 0; } // When it was last opened.
  function latest(b) { return Math.max(seq(b), b.added || 0); }

  var BARE = Backup.BARE, keyOf = Backup.keyOf;
  function match(list, b) { // The same file first, then another copy of the same book.
    var k = keyOf(b), by = function (f) { return list.filter(f)[0]; };
    return by(function (x) { return x.id === b.id; }) || (k && by(function (x) { return keyOf(x) === k; })) || undefined;
  }
  function sameBook(b) { return match(books, b); }

  // ---------------------------------------------------------------- the question card
  // o is { text, fields: [{ id, label, type, value, hidden }], buttons: [{ label, main, go }] }. go gets the values by id, and the card stays when it returns true.
  // closed runs when it goes away. Returns { say(text), open(), inputs } for changes while it is open.
  var shownCard = null;
  function card(o) {
    closeCard(); var box = $('card'), p = el('p', '', o.text), row = el('div'), me = shownCard = { inputs: {}, say: function (t) { p.textContent = t; }, open: function () { return shownCard === me; }, closed: o.closed, from: document.activeElement };
    box.setAttribute('aria-label', o.text.slice(0, 300)); p.setAttribute('aria-live', 'polite');
    box.className = o.stack ? 'stack' : o.fields ? 'form' : ''; box.textContent = ''; box.appendChild(p);
    (o.fields || []).forEach(function (f) {
      var l = el('label', '', f.label), i = el('input'); i.type = f.type || 'text'; i.value = f.value || ''; l.hidden = !!f.hidden;
      i.setAttribute('autocapitalize', 'off'); i.setAttribute('autocomplete', 'off'); i.spellcheck = false; i.onblur = afterKeys;
      l.appendChild(i); box.appendChild(l); me.inputs[f.id] = i;
    });
    (o.buttons || [{ label: 'Close' }]).forEach(function (b) {
      var e = el('button', b.main ? 'yes' : '', b.label); row.appendChild(e);
      e.onclick = function () {
        var v = {}; Object.keys(me.inputs).forEach(function (k) { v[k] = me.inputs[k].value; });
        if (!(b.go && b.go(v) === true) && shownCard === me) closeCard();
      };
    });
    box.appendChild(row); box.hidden = $('veil').hidden = false; behind(); box.scrollTop = 0; box.querySelector('input,button').focus({ preventScroll: true }); return me;
  }
  // Screen readers of old devices do not know aria-modal. So they are told what is behind a question.
  function behind() { var q = !!shownCard, a = !$('about').hidden; $('library').setAttribute('aria-hidden', q || a); $('reader').setAttribute('aria-hidden', q); $('about').setAttribute('aria-hidden', q); }
  function closeCard() { if (!shownCard) return; var was = shownCard; if ($('card').contains(document.activeElement)) document.activeElement.blur(); shownCard = null; if (was.closed) was.closed(); $('card').hidden = $('veil').hidden = true; behind(); $('card').textContent = '';
    var to = was.from; if (!to || to === document.body || to.tagName === 'INPUT') return; // A text box would bring the keyboard back.
    if (!document.contains(to)) to = document.querySelector('#tabs .on'); // The list was drawn again in the meantime.
    to.focus({ preventScroll: true });
  }
  // Nothing behind a question can be used while it shows. A tap beside it closes it, but not when it has text boxes, because what was typed would be gone.
  $('veil').onclick = function () { if (shownCard && !Object.keys(shownCard.inputs).length) closeCard(); };
  $('card').onkeydown = function (e) {
    if (e.keyCode !== 9) return; var all = [].filter.call($('card').querySelectorAll('input,button'), function (x) { return x.offsetParent; }), first = all[0], last = all[all.length - 1], at = document.activeElement;
    if (e.shiftKey ? at === first : at === last) { e.preventDefault(); (e.shiftKey ? last : first).focus(); }
  };
  var said = '';
  function speak(t) { if (t === said) return; said = t; $('said').textContent = t; } // For screen readers. Nothing shows.
  function afterKeys() { setTimeout(function () { Native.fullScreen(); }, 350); } // The keyboard brought the bars back.

  // The screen stays on while a page is being read or a book is coming. Ten minutes without a touch count as no longer reading, unless the person asked to keep the screen on while a book is open.
  var stay = {}, idleTimer;
  function awake(why, on) { stay[why] = on; Native.awake(!!(stay.reading || stay.getting)); }
  function touched() { if (!book) return; if (!stay.reading) awake('reading', true); clearTimeout(idleTimer); if (!set.awake) idleTimer = setTimeout(function () { awake('reading', false); }, window.idleMs || 600000); }
  ['touchstart', 'click', 'keydown'].forEach(function (n) { $('reader').addEventListener(n, touched, { passive: true }); });

  // ---------------------------------------------------------------- favorites
  // Each is { id, title, author, t: when it was added }. It is kept when the book is not on the tablet.
  // unhearted holds the ones removed while picking, so a wrong tap can be taken back.
  var favs = get('favs', []), hearting = false, unhearted = [], hearts = [];
  function flip(b) {
    var f = match(favs, b), back = f ? null : match(unhearted, b);
    if (f) { favs.splice(favs.indexOf(f), 1); unhearted.push(f); }
    else if (favs.length >= Backup.FAVS) { card({ text: 'There are ' + Backup.FAVS + ' favorites, and that is the most. Remove one first.' }); return; }
    else { if (back) unhearted.splice(unhearted.indexOf(back), 1); favs.push(back || { id: b.id, title: b.title, author: b.author, t: Date.now() }); }
    put('favs', favs);
  }
  function setHearting(on) {
    if (on === hearting) return;
    closeCard(); hearting = on; unhearted = []; $('heart').className = on ? 'on' : ''; $('heart').setAttribute('aria-pressed', on); $('title').textContent = on ? 'Picking' : 'Library';
    drawLibrary(); tellOnline();
  }
  $('heart').onclick = function () { setHearting(!hearting); };
  function tile(b, name, label, go) { // One book on any shelf. While picking, a tap anywhere on it changes its heart.
    var d = el('button', 'book'), c = cover(b); d.setAttribute('aria-label', b.title + (b.author ? ', ' + b.author : '') + (label ? ', ' + label : ''));
    d.appendChild(c); if (name) d.appendChild(el('div', 'n', b.title)); d.appendChild(el('div', 's', label)); holds(d, b); d.onclick = go;
    if (hearting) {
      var h = el('span'), mark = function () { var on = !!match(favs, b); h.className = on ? 'heart on' : 'heart'; d.setAttribute('aria-pressed', on); };
      h.appendChild($('heart').firstElementChild.cloneNode(true)); c.appendChild(h); mark(); hearts.push(mark);
      d.onclick = function () { flip(b); hearts.forEach(function (m) { m(); }); }; // All of them, because two copies share one heart.
    }
    return d;
  }
  // Holding a book offers to remove it. A touch in a WebView makes no contextmenu event, so it is timed here. A mouse makes one.
  function holds(d, b) {
    if (books.indexOf(b) < 0) return;
    var timer = 0, x, y, held = false, stop = function () { clearTimeout(timer); }, ask = function () { held = true; if (!hearting) askRemove(b); };
    d.addEventListener('touchstart', function (e) { held = false; stop(); if (e.touches.length > 1) return; x = e.touches[0].clientX; y = e.touches[0].clientY; timer = setTimeout(ask, 500); }, { passive: true });
    d.addEventListener('touchmove', function (e) { if (Math.abs(e.touches[0].clientX - x) > 10 || Math.abs(e.touches[0].clientY - y) > 10) stop(); }, { passive: true });
    d.addEventListener('touchend', stop); d.addEventListener('touchcancel', stop);
    d.addEventListener('click', function (e) { if (held && !hearting) { e.preventDefault(); e.stopImmediatePropagation(); } held = false; }, true);
    d.addEventListener('keydown', function (e) { if (e.keyCode === 46 && !hearting) { e.preventDefault(); askRemove(b); } });
    d.oncontextmenu = function (e) { e.preventDefault(); stop(); ask(); held = false; };
  }
  function askRemove(b) {
    card({ text: 'Remove \u201c' + b.title + '\u201d from this device? Your place, bookmarks and highlights are kept in case you add it again.', buttons: [
      { label: 'Remove', main: true, go: function () { if (!Native.removeBook(b.id)) { card({ text: 'The book could not be removed.' }); return; } onLibrary(); } }, { label: 'Keep' }] });
  }
  function favTile(f) {
    var s = sameBook(f);
    if (s) return tile(s, true, status(s), function () { openBook(s); });
    return tile(f, true, 'Not on this device', function () { card({ text: '\u201c' + f.title + '\u201d is not on this device. Add its file to read it.', buttons: [{ label: 'Add a book', main: true, go: addBooks }, { label: 'Not now' }] }); });
  }

  // ---------------------------------------------------------------- tabs
  // Book servers and Free books are drawn by online.js, each in its own section. Here they are only shown and hidden.
  var shelf = 'here';
  function online() { return shelf === 'servers' || shelf === 'free'; }
  function tellOnline() { if (online() && !Native.offline() && window.onOnlineTab) onOnlineTab(shelf); }
  function pickShelf(s) {
    if (s === shelf) return;
    closeCard(); shelf = s; fresh = true; $('library').scrollTop = 0;
    [].forEach.call($('tabs').children, function (t) { var on = t.getAttribute('data-tab') === s; t.className = on ? 'on' : ''; t.setAttribute('aria-pressed', on); });
    drawLibrary(); tellOnline();
  }
  $('tabs').onclick = function (e) { var s = e.target.getAttribute('data-tab'); if (s) pickShelf(s); };
  function showOffline() { var on = Native.offline(); $('offline').className = on ? 'on' : ''; $('offline').setAttribute('aria-pressed', on); }
  function setOffline(on) { Native.setOffline(on); } // Turning it off asks first, so the answer comes later.
  window.onOffline = function () { showOffline(); if (!book) { drawLibrary(); tellOnline(); } };
  $('offline').onclick = function () { setOffline(!Native.offline()); };
  $('goonline').onclick = function () { setOffline(false); };

  // ---------------------------------------------------------------- adding books
  function addBooks() { Native.addBooks(); }
  $('add').onclick = $('addbig').onclick = addBooks;
  $('sample').onclick = function () { Native.addSample(); };
  $('findfree').onclick = function () { pickShelf('free'); };
  var WHY = {
    not_epub: ' is not an EPUB, Kindle or PDF book.', locked: ' is copy-protected and cannot be opened here.', damaged: ' is damaged and cannot be opened.', too_big: ' is too large.',
    no_room: ' does not fit. This device is nearly full.', no_access: ' cannot be reached. Use Add a book to choose this file.', failed: ' could not be read.',
    stopped: ' could not be opened this time. Please try again.', password: ' is locked with a password and cannot be opened here. Save a copy without the password, then add that.' };
  function why(code, pdf) { return WHY[code === 'locked' && pdf ? 'password' : code] || WHY.failed; }
  window.onAdded = function (r) { // r.show: the person is waiting for these books, so go to them. r.open: one book that was opened from another app.
    onLibrary(); if (r.show) closeCard();
    if (r.show && r.ok.length && !(r.open && book && book.id === r.ok[0])) {
      if (book) closeBook();
      look(false); setHearting(false); pickShelf('here'); $('library').scrollTop = 0;
      var b = r.open && books.filter(function (x) { return x.id === r.ok[0]; })[0]; if (b) openBook(b);
    }
    if (r.bad.length) card({ text: r.bad.slice(0, 4).map(function (x) { return x.code === 'no_picker' ? 'This device has no file picker. Share a book from another app instead.' : (x.name ? '\u201c' + x.name + '\u201d' : 'That file') + why(x.code, /\.pdf$/i.test(x.name)); }).join('\n') + (r.bad.length > 4 ? '\nAnd ' + (r.bad.length - 4) + ' more.' : '') });
  };

  // A link to a book, tapped in a browser or shared from any app. It is empty when the shared text had none.
  window.onLink = function (address) {
    closeCard(); if (!address) { card({ text: 'There is no link in what was shared.' }); return; }
    if (book) closeBook();
    look(false); setHearting(false); pickShelf('free'); onOnlineLink(address);
  };

  // ---------------------------------------------------------------- the shelf
  // As many columns as fit, and the books share what is left over. At 480 wide that is three books of 134.
  // innerWidth is a rounded number, and half a pixel too much would push the last column down.
  var cols = 3, tileW = 134, sized = 0;
  function columns() { // True when the number changed.
    if (sized === window.innerWidth) return false;
    sized = window.innerWidth; var room = document.documentElement.getBoundingClientRect().width - 36, n = Math.max(2, Math.floor((room + 4) / 148)), changed = n !== cols;
    cols = n; tileW = Math.floor((room / n - 14) * 100) / 100; rowTall = {}; document.documentElement.style.setProperty('--book', tileW + 'px'); return changed;
  }
  var fresh = true, later = 0, rowTall = {}; // A shelf that was just opened shows its first screens at once, and the rest a moment later.
  function fill(list, make) {
    var g = $('grid'), many = 6 * cols, n = fresh ? many : list.length, add = function (l) {
      var f = document.createDocumentFragment(), d;
      l.forEach(function (b, i) { if (i % many === 0) { d = f.appendChild(el('div', 'six')); d.style.containIntrinsicSize = cols * (tileW + 14) + 'px ' + Math.ceil(Math.min(many, l.length - i) / cols) * (rowTall[shelf] || tileW * 1.5 + 46) + 'px'; } d.appendChild(make(b)); });
      return f;
    }, first = add(list.slice(0, n));
    g.textContent = ''; g.appendChild(first); if (list.length) fresh = false;
    later = setTimeout(function () { if (g.firstChild) rowTall[shelf] = g.firstChild.offsetHeight / Math.ceil(g.firstChild.children.length / cols); if (n < list.length) g.appendChild(add(list.slice(n))); warm(0); if (shelf === 'here') firstCovers(); }, 150);
  }
  function firstCovers() { // For MainActivity.front(), which has them loaded while this file is still being read.
    var l = [].slice.call($('library').querySelectorAll('.cover img'), 0, 8).map(function (i) { return i.getAttribute('src'); });
    if (JSON.stringify(l) !== JSON.stringify(get('first', []))) put('first', l);
  }
  function warm(from) { // Covers below the screen are read a few at a time, so that scrolling finds them ready.
    var l = $('grid').querySelectorAll('img'), to = from + 6;
    for (; from < to && from < l.length && from < 250; from++) l[from].loading = 'eager';
    if (from === to) later = setTimeout(function () { warm(from); }, 50);
  }
  function drawLibrary() {
    hearts = []; clearTimeout(later); columns();
    if (looking) return drawFound();
    var off = online() && Native.offline();
    $('local').hidden = online(); $('off').hidden = !off; $('servers').hidden = off || shelf !== 'servers'; $('free').hidden = off || shelf !== 'free';
    if (online()) return;
    keepPics($('library'));
    var mine = shelf === 'favs', all = mine ? favs.concat(unhearted) : books.slice(), empty = !mine && !books.length && !info.busy;
    var when = new Map(); all.forEach(function (b) { var s = mine ? sameBook(b) : b; when.set(b, s ? latest(s) : 0); });
    all.sort(function (a, b) {
      return (set.sort === 'recent' && (when.get(b) - when.get(a) || (b.t || 0) - (a.t || 0))) || (set.sort === 'author' && a.author.localeCompare(b.author)) || a.title.localeCompare(b.title);
    });
    var last = books.filter(function (b) { return seq(b) && !places[b.id].done; }).sort(function (a, b) { return seq(b) - seq(a); })[0];
    var now = $('now'); now.textContent = ''; now.hidden = !last || mine || hearting;
    if (last) {
      var side = el('div', 'side'), tr = el('div', 'track'), bar = el('i'), go = el('button', '', 'Keep reading'), pic = cover(last);
      go.id = 'go'; bar.style.width = places[last.id].p * 100 + '%'; tr.appendChild(bar); holds(pic, last);
      [el('div', 't', last.title), el('div', 'a', last.author), tr, el('div', 'p', status(last)), go].forEach(function (x) { side.appendChild(x); });
      now.appendChild(pic); now.appendChild(side);
      go.onclick = function () { openBook(last); };
    }
    fill(all, function (b) { return mine ? favTile(b) : tile(b, false, status(b), function () { openBook(b); }); });
    $('empty').hidden = !empty; $('count').hidden = empty; $('add').hidden = mine;
    $('tally').textContent = hearting ? 'Tap the books you love' : !mine && info.busy ? 'Adding\u2026' : mine && !all.length ? '' : all.length + (all.length === 1 ? ' book' : ' books');
    $('sort').textContent = { recent: 'Recent', title: 'By title', author: 'By author' }[set.sort];
    $('note').textContent = mine && !all.length ? 'No favorites yet. Tap the heart at the top, then tap the books you love.' : '';
  }
  var lastLib = '';
  window.onLibrary = function () {
    var text = Native.library(); if (text === lastLib) return; // Nothing new, so nothing is drawn and no tap is lost.
    try { info = JSON.parse(text); } catch (e) { return; }
    lastLib = text; books = info.books; if (!book) { drawLibrary(); tellOnline(); }
  };
  // ---------------------------------------------------------------- search in the library
  // Only the books on the tablet and the favorites. It never connects.
  var MANY = 6, looking = false, asked = '', wide = {}, parts = {}, wasAt = 0;
  function bare(s) { return s.normalize('NFD').replace(/[\u0300-\u036f'\u2018\u2019]/g, '').toLowerCase().split(BARE).join(' ').trim(); }
  function rank(b, q) { // 0 is best: the title starts with the words. -1 is no match.
    var t = bare(b.title), all = ' ' + t + ' ' + bare(b.author), w = q.split(' ');
    if (!q || !w.every(function (x) { return all.indexOf(x) >= 0; })) return -1;
    return t.indexOf(q) === 0 ? 0 : w.every(function (x) { return all.indexOf(' ' + x) >= 0; }) ? 1 : 2;
  }
  function look(on) {
    $('about').hidden = true; if (on === looking) return;
    if (on) wasAt = $('library').scrollTop;
    closeCard(); looking = on; $('library').className = on ? 'search' : ''; $('q').hidden = $('found').hidden = !on; $('grid').textContent = $('found').textContent = $('q').value = ''; parts = {}; type('');
    if (!on) { $('q').blur(); $('library').scrollTop = wasAt; }
  }
  function type(text) { asked = text; wide = {}; $('library').scrollTop = 0; drawLibrary(); }

  // One part of the results. It is drawn again only when something in it changed, so a tap is not swallowed.
  function part(id, name, list, say) {
    var p = parts[id] || (parts[id] = { box: $('found').appendChild(el('section')), marks: [] }), shown = wide[id] ? list : list.slice(0, MANY);
    var sig = JSON.stringify([name, list.length, hearting, shown.map(function (x) { return [x.b.id, x.b.title, x.b.author, x.label, x.b.cover, !!match(favs, x.b)]; })]);
    if (sig !== p.sig) {
      p.sig = sig; keepPics(p.box); p.box.textContent = ''; var had = hearts.length, h = el('h2', '', name), g = el('div', 'grid'); if (list.length) h.appendChild(el('span', '', '  ' + list.length)); p.box.appendChild(h);
      shown.forEach(function (x) {
        var t = tile(x.b, true, x.label, x.go), f; g.appendChild(t);
        if (!hearting && match(favs, x.b)) { f = el('span', 'fav'); f.appendChild($('heart').firstElementChild.cloneNode(true)); t.firstElementChild.appendChild(f); }
      });
      p.box.appendChild(g); p.say = p.box.appendChild(el('p'));
      if (shown.length < list.length) { var all = el('button', 'all', 'Show all ' + list.length); all.onclick = function () { wide[id] = true; drawLibrary(); }; p.box.appendChild(all); }
      p.marks = hearts.slice(had);
    } else hearts = hearts.concat(p.marks);
    p.say.textContent = say; p.say.hidden = !say; p.box.hidden = false;
  }
  function drawFound() {
    var q = bare(asked);
    Object.keys(parts).forEach(function (k) { parts[k].box.hidden = true; });
    if (!q) { part('hint', 'Search your library', [], hearting ? 'Type words from a title or an author, then tap the books you love.' : 'Type words from a title or an author.'); return; }
    // Each book once. The copy on the tablet wins, also when only the favorite has these words in its name.
    var mine = books.filter(function (b) { return rank(b, q) >= 0; }), far = [];
    favs.concat(unhearted).forEach(function (f) { if (rank(f, q) < 0) return; var s = sameBook(f); if (!s) far.push(f); else if (mine.indexOf(s) < 0) mine.push(s); });
    var place = function (b) { var n = rank(b, q); return n < 0 ? 3 : n; };
    mine.sort(function (a, b) { return place(a) - place(b) || seq(b) - seq(a) || a.title.localeCompare(b.title); });
    part('here', 'On this device', mine.map(function (b) { return { b: b, label: status(b), go: function () { openBook(b); } }; }), mine.length ? '' : 'No matches.');
    if (far.length) part('favs', 'Favorites', far.map(function (f) { return { b: f, label: 'Not on this device', go: function () { favTile(f).onclick(); } }; }), '');
  }
  $('find').onclick = function () { look(!looking); if (looking) $('q').focus(); };
  // Leaving the box commits the keyboard's pending word and fires input again. Redrawing then would swallow the tap on a book.
  $('q').oninput = function () { if (this.value !== asked) type(this.value); };
  $('q').onkeydown = function (e) { if (e.keyCode === 13) this.blur(); };
  $('sort').onclick = function () { set.sort = { recent: 'title', title: 'author', author: 'recent' }[set.sort]; put('settings', set); drawLibrary(); };

  // ---------------------------------------------------------------- opening a book
  var book = null, meta, chap = -1, page = 0, pages = 1, W, tallAt, H, colW, total, before, cache = {}, token = 0, busy = false, chars = 0, anchor = null, broken = false;
  // The place of the open book. It is one of the places as soon as there is room for it, and that of a PDF when a page was shown (seen).
  var here = null, seen = false, told = false; // told: that there is no room for it.
  var pdf = false; // A PDF is open. pdf.js shows it, and here it is a book with one part of one page for each of its pages.

  // Right after the start hyphen.js may still be loading. A chapter gets its hyphens once, when it is drawn, so a book waits for it.
  var soon = null;
  function early() { return !window.hyphenator && document.readyState !== 'complete'; }
  function openSoon() {
    if (!soon || early()) return;
    var s = soon, b = books.filter(function (x) { return x.id === s.id; })[0]; soon = null;
    if (b && !book && s.shelf === shelf && s.looking === looking) openBook(b); // Otherwise the reader has gone somewhere else meanwhile.
  }
  window.addEventListener('load', function () { setTimeout(openSoon, 0); });
  function openBook(b) {
    closeCard();
    if (b.kind === 'pdf' ? !window.Pdf : early()) { soon = { id: b.id, shelf: shelf, looking: looking }; $('note').textContent = 'Opening\u2026'; return; }
    soon = null; leave(true); // While here is still the book that was open, if any.
    if (b.kind === 'pdf') { // Nothing can be read aloud from it. pdf.js calls pdfPages or pdfFailed when the answer is there.
      if (Pdf.open(b.id)) { enter(b, { spine: [], toc: [] }); pdf = busy = true; } else card({ text: 'That book could not be opened.' });
      return;
    }
    var t0 = performance.now(), data;
    try { data = JSON.parse(Native.open(b.id)); } catch (e) { card({ text: 'That book could not be opened.' }); return; }
    enter(b, data);
    var p = remember(b); controls(); if (!keepPlace()) noRoom();
    show(Math.min(p.s, data.spine.length - 1), { offset: p.o, pic: p.k, stay: true }).then(function () { console.log('open ms ' + Math.round(performance.now() - t0)); });
  }
  function enter(b, data) {
    book = b; here = null; told = broken = false; meta = data; cache = {}; chap = -1;
    before = [0]; data.spine.forEach(function (s, i) { before.push(before[i] + s.n); }); total = before[data.spine.length];
    data.index = Object.create(null); data.spine.forEach(function (s, i) { if (!(s.p in data.index)) data.index[s.p] = i; });
    $('about').hidden = $('library').hidden = true; $('reader').hidden = false; $('c').lang = /^[a-z]{2,3}(-[a-z0-9]+)*$/i.test(data.lang || '') ? data.lang : 'en'; $('name').textContent = b.title;
    $('c').textContent = ''; $('left').textContent = $('pct').textContent = '';
    $('q').blur(); chrome(false); touched(); Native.fullScreen();
  }
  function remember(b) { // Its place, or the start. From now on it counts as opened.
    var p = places[b.id] || { s: 0, o: 0 };
    here = { s: p.s, o: p.o, k: p.k, p: p.p || 0, n: Math.max(Date.now(), b.added || 0), marks: p.marks || [], hl: p.hl || [], said: p.said }; return p;
  }
  function keepPlace() { // False when there is no room for one more book.
    if (!places[book.id] && Object.keys(places).length >= Backup.BOOKS) return false;
    places[book.id] = here; return true;
  }
  // No place goes by itself. The one that was not used for the longest time goes when the person says so, but never one with bookmarks or highlights.
  function noRoom() {
    var old = Object.keys(places).filter(function (k) { return !(places[k].marks || []).length && !(places[k].hl || []).length; }).sort(function (x, y) { return places[x].n - places[y].n; })[0];
    card({ text: 'This app keeps your place in ' + Backup.BOOKS + ' books, and that is the most. Your place, bookmarks and highlights in this book are not kept.' + (old ? ' You can make room, and the app forgets your place in the book you have not opened for the longest time.' : ''),
      buttons: old ? [{ label: 'Make room', main: true, go: function () { delete places[old]; if (book && keepPlace()) save(); } }, { label: 'Not now' }] : undefined });
  }
  // For a bookmark or a highlight. A PDF that has not shown a page yet has nothing to mark.
  function kept() { if (places[book.id]) return true; if (!pdf || seen) noRoom(); return false; }
  function pdfPages(n) { // The first page is 0%, the last is 100%, and one alone is 100%.
    before = []; total = Math.max(1, n - 1); for (var i = 0; i < n; i++) { meta.spine.push({ n: 0 }); before.push(n > 1 ? i : 1); }
    busy = false; var p = remember(book); controls(); show(Math.min(p.s, n - 1), {});
  }
  function pdfFailed(code) { var b = book; closeBook(); card({ text: '\u201c' + b.title + '\u201d' + why(code, true) }); }
  function pdfShown() { if (seen) return; seen = true; settle(); if (!keepPlace() && !told) { told = true; noRoom(); } saveSoon(); } // Until then the last page that was shown is the place, so one that hangs or is damaged does not finish the book.
  function closeBook() { save(); leave(true); unheard = unread = false; if (pdf) Pdf.close(); pdf = false; closeCard(); token++; book = here = null; busy = false; cache = {}; blocks = []; lit = []; $('c').textContent = ''; $('reader').hidden = true; $('library').hidden = false; $('toc').hidden = $('hunt').hidden = true; $('hits').textContent = $('hnote').textContent = $('hq').value = ''; if (picking) endPick(); Native.closeBook(); clearTimeout(idleTimer); awake('reading', false); drawLibrary(); tellOnline(); }

  var url = function (p) { return '/book/' + book.id + '/' + p.split('/').map(encodeURIComponent).join('/'); };
  function resolve(base, href) {
    href = href.split('#')[0]; if (!href) return base;
    try { href = decodeURIComponent(href); } catch (e) {}
    var out = [];
    (href[0] === '/' ? href : base.replace(/[^\/]*$/, '') + href).split('/').forEach(function (s) { if (s === '..') out.pop(); else if (s && s !== '.') out.push(s); });
    return out.join('/');
  }
  function fetchText(p) { return fetch(url(p)).then(function (r) { if (!r.ok) throw new Error('missing ' + p); return r.text(); }); }

  // Only these tags and attributes survive. Anything else is unwrapped, or dropped with its contents.
  var DROP = /^(script|style|link|meta|base|title|iframe|frame|object|embed|applet|form|input|button|select|textarea|audio|video|source|track|template|noscript|foreignobject|animate|set|use)$/;
  var KEEP = /^(p|div|span|a|b|i|em|strong|u|s|small|big|sub|sup|br|hr|h[1-6]|ul|ol|li|dl|dt|dd|blockquote|pre|code|kbd|samp|q|cite|dfn|abbr|table|thead|tbody|tfoot|tr|td|th|caption|img|figure|figcaption|section|article|aside|header|footer|center|tt|var|del|ins|mark|ruby|rt|rp|svg|image)$/;
  var STYLE = { 'font-style': /italic|oblique|normal/, 'font-weight': /^(bold|bolder|normal|[1-9]00)$/, 'text-align': /^(center|right)$/, 'font-variant': /small-caps/, 'text-transform': /^(uppercase|lowercase|capitalize)$/ };
  var words = Object.create(null), nwords = 0;
  function hyphenate(t) {
    if (!window.hyphenator) return t; // It loads after this file, so that the shelf comes first.
    return t.replace(/[A-Za-z]{6,}/g, function (w) {
      if (w in words) return words[w];
      if (nwords++ > 40000) { words = Object.create(null); nwords = 0; }
      return (words[w] = hyphenator.hyphenate(w).join(SHY));
    });
  }
  function scrub(src, path, english, ids) {
    var out = document.createDocumentFragment();
    (function walk(from, to, pre) {
      for (var n = from.firstChild; n; n = n.nextSibling) {
        if (n.nodeType === 3 || n.nodeType === 4) { var t = n.data.replace(/­/g, ''); to.appendChild(document.createTextNode(english && !pre ? hyphenate(t) : t)); continue; }
        if (n.nodeType !== 1) continue;
        var tag = n.localName.toLowerCase(), e = to;
        if (DROP.test(tag)) continue;
        if (KEEP.test(tag)) {
          if (tag === 'svg' || tag === 'image') {
            e = document.createElementNS('http://www.w3.org/2000/svg', tag);
            ['viewBox', 'width', 'height', 'x', 'y'].forEach(function (a) { var v = n.getAttribute(a) || n.getAttribute(a.toLowerCase()); if (v) e.setAttribute(a, v); });
            var h = n.getAttributeNS('http://www.w3.org/1999/xlink', 'href') || n.getAttribute('xlink:href') || n.getAttribute('href');
            if (tag === 'image' && h) e.setAttributeNS('http://www.w3.org/1999/xlink', 'href', /^data:image\//.test(h) ? h : url(resolve(path, h)));
          } else {
            e = document.createElement(tag);
            if (tag === 'img') { var s = n.getAttribute('src') || ''; e.src = /^data:image\//.test(s) ? s : url(resolve(path, s)); e.alt = n.getAttribute('alt') || ''; }
            if (tag === 'a' && n.getAttribute('href')) e.setAttribute('data-h', n.getAttribute('href'));
            if (/^t[dh]$/.test(tag)) ['colspan', 'rowspan'].forEach(function (a) { if (n.getAttribute(a)) e.setAttribute(a, n.getAttribute(a)); });
            if (n.getAttribute('class')) e.className = n.getAttribute('class').replace(/(^|\s)(?=\S)/g, '$1k-');
            var st = n.getAttribute('style');
            if (st) st.split(';').forEach(function (r) { var m = r.split(':'), k = m[0].trim().toLowerCase(), v = (m[1] || '').trim().toLowerCase(); if (STYLE[k] && STYLE[k].test(v)) e.style.setProperty(k, v); });
          }
          to.appendChild(e);
        }
        var id = n.getAttribute('id') || (tag === 'a' && n.getAttribute('name'));
        if (id) { if (e === to) { e = document.createElement('span'); to.appendChild(e); } e.setAttribute('data-id', id); }
        walk(n, e, pre || tag === 'pre' || tag === 'code');
      }
    })(src, out, false);
    return out;
  }
  // The rules of a stylesheet as [selector, body]. Cut at fixed signs, because an expression can take minutes for a hostile one.
  function rules(css) {
    var out = [], text = '', at = 0, i, z;
    while ((i = css.indexOf('/*', at)) >= 0 && (z = css.indexOf('*/', i + 2)) >= 0) { text += css.slice(at, i); at = z + 2; }
    (text + css.slice(at)).split('}').slice(0, -1).forEach(function (p) {
      var b = p.lastIndexOf('{'); if (b < 1) return;
      var sel = p.slice(p.lastIndexOf('{', b - 1) + 1, b); // What stands before it is the start of an @media block.
      out.push([sel.slice(sel.lastIndexOf(';') + 1), p.slice(b + 1)]); // Before a ; stands an @import.
    });
    return out;
  }
  // Keeps only emphasis and alignment from the publisher's styles, so every book reads in the app's type.
  function publisherCss(doc, path) {
    var links = [].slice.call(doc.getElementsByTagName('link')).filter(function (l) { return /stylesheet/i.test(l.getAttribute('rel') || '') && l.getAttribute('href'); });
    var inline = [].map.call(doc.getElementsByTagName('style'), function (s) { return s.textContent; }).join('\n').slice(0, 5e5); // The search below takes far too long for a huge one.
    return Promise.all(links.map(function (l) {
      var p = resolve(path, l.getAttribute('href'));
      return cache['css:' + p] || (cache['css:' + p] = fetchText(p).then(function (t) { return t.length > 5e5 ? '' : t; }).catch(function () { return ''; }));
    })).then(function (all) {
      var key = 'out:' + all.join('') + inline; if (key in cache) return cache[key];
      var out = '';
      rules(all.join('\n') + '\n' + inline).forEach(function (r) {
        var sel = r[0], body = r[1]; if (/@/.test(sel) || out.length > 5e5) return;
        var keep = '';
        body.split(';').forEach(function (r) { var i = r.indexOf(':'), k = r.slice(0, i).trim().toLowerCase(), v = r.slice(i + 1).replace(/!important/, '').trim().toLowerCase(); if (STYLE[k] && STYLE[k].test(v)) keep += k + ':' + v.match(STYLE[k])[0] + ';'; });
        if (keep) sel.split(',').forEach(function (s) { s = s.trim(); if (/^[A-Za-z0-9 _.\->*]+$/.test(s) && !/^(html|body|\*)$/i.test(s)) out += '#c ' + s.replace(/\.(?=[A-Za-z_-])/g, '.k-') + '{' + keep + '}\n'; });
      });
      return (cache[key] = out);
    });
  }
  function prepare(i) {
    if (cache[i]) return cache[i];
    var path = meta.spine[i].p, english = !meta.lang || /^(en|und)/i.test(meta.lang);
    return (cache[i] = fetchText(path).then(function (t) {
      var doc = new DOMParser().parseFromString(t, 'application/xhtml+xml');
      if (doc.getElementsByTagName('parsererror').length || !doc.getElementsByTagName('body').length)
        doc = new DOMParser().parseFromString(t.replace(/<(a|span|div|p|i|b|em|strong|title|script|style|td|li)\b([^<>]*)\/>/gi, '<$1$2></$1>'), 'text/html');
      return publisherCss(doc, path).then(function (css) { return { css: css, frag: scrub(doc.getElementsByTagName('body')[0], path, english) }; });
    }).catch(function (e) {
      console.log('chapter failed ' + e);
      var f = document.createDocumentFragment(); f.appendChild(el('p', 'oops', 'This part of the book could not be read. Turn the page to carry on.')); return { css: '', frag: f, bad: true };
    }));
  }

  // ---------------------------------------------------------------- pages
  var sheet = document.createElement('style'); document.head.appendChild(sheet);
  function measure() {
    W = window.innerWidth; tallAt = window.innerHeight; colW = Math.min(W - 2 * SIDE, WIDEST);
    var side = Math.floor((W - colW) / 2); // One page is always as wide as the screen. What the text does not use is the gap between the columns.
    var lh = Math.round(set.size * 1.55); H = Math.floor((window.innerHeight - TOP - BOTTOM) / lh) * lh;
    $('view').style.top = TOP + 'px'; $('view').style.height = H + 'px';
    var s = $('c').style; s.left = $('foot').style.left = $('foot').style.right = side + 'px'; s.width = colW + 'px'; s.height = H + 'px';
    s.webkitColumnWidth = s.columnWidth = colW + 'px'; s.webkitColumnGap = s.columnGap = W - colW + 'px';
    $('heard').style.left = side + 'px';
    s.font = set.size + 'px/' + lh + 'px ' + set.font + ', serif';
  }
  function count() { pages = Math.max(1, Math.round(($('c').scrollWidth + W - colW) / W)); allShown = !!Native.exploring() || sprawls(); }
  // Only the pages near this one are painted. Chrome sorts all that is painted again at every change, and in a chapter of 190 pages that took an old tablet two seconds for each turn or tap.
  // What is hidden keeps its place, so no text moves and every position can still be asked for. A chapter that is one single block is painted whole, as before.
  // The chapter is hidden in one go (#view.dim), and only the blocks near the page get a class. One class for each far block made a long chapter open 60 ms later on an old tablet.
  // A screen reader can go through the whole chapter in one go, so nothing is hidden while one is on.
  var NEAR = 2, SPARE = 8, allShown = false, blocks = [], lit = [], HOLDS = /^(div|section|article|aside|header|footer|blockquote|ul|ol|dl|center|figure)$/, BLOCK = /^(p|div|li|h[1-6]|blockquote|pre|table|dt|dd|figure|figcaption|section|article|aside|header|footer|center|ul|ol|dl|hr)$/;
  function loose(box) { return [].some.call(box.childNodes, function (n) { return n.nodeType === 3 && /\S/.test(n.data); }); } // Text of its own, next to the blocks. It shows and hides with the whole box.
  function gather(box) { // The blocks that hold no other block, in the order of the text.
    [].forEach.call(box.children, function (e) { if (HOLDS.test(e.localName) && !loose(e) && [].some.call(e.children, function (x) { return BLOCK.test(x.localName); })) gather(e); else blocks.push(e); });
  }
  // A table that is much wider than a page runs over the pages after it, and then the blocks are out of order. Such a chapter is painted whole.
  function sprawls() { return [].some.call($('c').querySelectorAll('table'), function (t) { return [].some.call(t.getClientRects(), function (q) { return q.width > colW + W; }); }); }
  function dim(on) { $('view').classList[on ? 'add' : 'remove']('dim'); }
  // Before the first layout of a new chapter. With pictures it is hidden later, by near(): while those load there is no page yet, and the person would look at nothing.
  function chapterIn() { blocks = []; lit = []; if (!loose($('c'))) gather($('c')); dim(blocks.length && !Native.exploring() && !$('c').querySelector('img,svg')); }
  // The blocks follow each other through the pages, so the first one is found by halves, and the few after it one by one. SPARE more on both sides are looked at, for a float that stands a little out of line.
  function near() {
    if (!allShown) allShown = !!Native.exploring(); // It can start in the middle of a chapter.
    if (allShown || !blocks.length) return dim(false);
    var from = $('c').getBoundingClientRect().left, lo = 0, hi = blocks.length, now = [], m, k, r, past = 0;
    function box(i) { var b = blocks[i]; return b.getClientRects().length ? b.getBoundingClientRect() : null; } // Null for one without a place, like a hidden one.
    while (lo < hi) { m = (lo + hi) >> 1; for (k = m, r = null; k < hi && !(r = box(k)); k++); if (!r) hi = m; else if (Math.floor((r.right - from - 1) / W) < page - NEAR) lo = k + 1; else hi = m; }
    for (k = Math.max(0, lo - SPARE); k < blocks.length && past < SPARE; k++) {
      r = box(k); if (!r) { now.push(blocks[k]); continue; }
      if (Math.floor((r.left - from + 1) / W) > page + NEAR) past++; else if (Math.floor((r.right - from - 1) / W) >= page - NEAR) now.push(blocks[k]);
    }
    lit.forEach(function (e) { if (now.indexOf(e) < 0) e.classList.remove('near'); }); now.forEach(function (e) { if (lit.indexOf(e) < 0) e.classList.add('near'); });
    lit = now; dim(true);
  }
  function go(p, animate) {
    page = Math.max(0, Math.min(pages - 1, p)); near();
    $('c').className = animate ? 'turn' : '';
    $('heard').className = $('c').className; $('heard').style.transform = $('c').style.transform = 'translate3d(' + -page * W + 'px,0,0)';
    label();
  }
  function imagesReady(my) { // A picture that comes later still moves the text, so the pages are counted again then.
    var w = [].filter.call($('c').getElementsByTagName('img'), function (i) { return !i.complete; });
    return new Promise(function (done) {
      var n = w.length, more = 0, t = setTimeout(function () {
        done(); w.forEach(function (i) { i.onload = function () { clearTimeout(more); more = setTimeout(function () { if (my === token && book && !busy) reflow(); }, 300); }; });
      }, 4000); if (!n) { clearTimeout(t); return done(); }
      w.forEach(function (i) { i.onload = i.onerror = function () { if (!--n) { clearTimeout(t); done(); } }; });
    });
  }
  // A picture that comes late moves the blocks after it, whoever waits for it. Without this, text that moved to this page could stay hidden.
  ['load', 'error'].forEach(function (n) { $('c').addEventListener(n, function () { if (book && !busy) near(); }, true); });
  function fitImages() {
    [].forEach.call($('c').querySelectorAll('img,svg'), function (i) {
      i.style.maxHeight = H - 4 + 'px';
      if (i.naturalWidth > colW / 2) i.classList.add('solo');
    });
  }
  // at: {offset} a character position, {last:true}, {id} a link target, or {part} a 0 to 1 fraction
  // All three must be ready before layout. When one arrives later, WebView 106 keeps some of the old page breaks and text moves.
  function faces(f) { return Promise.all(['', 'italic ', 'bold '].map(function (k) { return document.fonts.load(k + '19px ' + f).catch(function () { console.log('font failed ' + k + f); }); })); }
  // ours: read aloud goes on to the next chapter by itself. Then the place is kept back until the first words of the chapter are spoken.
  function show(i, at, ours) {
    if (pdf && meta.spine[i]) { chap = i; page = 0; pages = 1; anchor = null; seen = false; label(); Pdf.show(i, at.last); return Promise.resolve(); }
    save(); // The last page turns may still wait to be saved.
    if (!meta.spine[i]) { if (!ours) leave(true); card({ text: 'This place is not in this copy of the book.' }); return Promise.resolve(); } // A bookmark from a backup can name a part that is not here.
    if (!ours) leave(at.stay);
    var my = ++token; busy = true; given = false;
    return Promise.all([prepare(i), faces(set.font)]).then(function (r) {
      if (my !== token) return;
      sheet.textContent = r[0].css; measure();
      if (picking) endPick(); var c = $('c'); c.className = ''; c.textContent = ''; hear(-1); c.appendChild(r[0].frag.cloneNode(true)); chapterIn();
      chap = i; broken = !!r[0].bad; chars = c.textContent.length; paintHighlights(); if (at.hit) paintHit(at.hit);
      return imagesReady(my).then(function () {
        if (my !== token) return;
        if (moved()) measure(); // The screen was turned while the pictures loaded.
        fitImages(); count(); busy = false; anchor = at.offset != null ? at.offset : null; go(find(at)); if (at.stay) toSaid(); unheard = ours && !given; unread = ours && given; save();
        // Only the neighbors stay in memory. Old tablets have little of it.
        Object.keys(cache).forEach(function (k) { if (/^\d+$/.test(k) && Math.abs(k - i) > 1) delete cache[k]; });
        setTimeout(function () { if (my === token && i + 1 < meta.spine.length) prepare(i + 1); }, 400);
      });
    }).catch(function (e) { console.log('show failed ' + e); if (my === token) busy = false; });
  }
  function pageOf(rect) { return Math.floor((rect.left - $('c').getBoundingClientRect().left + 1) / W); }
  function texts() { return document.createTreeWalker($('c'), NodeFilter.SHOW_TEXT, null, false); }
  function find(at) {
    if (at.last) return pages - 1;
    if (at.hit || at.hl != null) { var mk = $('c').querySelector(at.hit ? 'mark.hit' : 'mark[data-i="' + at.hl + '"]'); return mk ? pageOf(mk.getClientRects()[0] || mk.getBoundingClientRect()) : at.hit ? Math.min(pages - 1, Math.floor(at.hit.g * pages)) : 0; }
    var pic = at.pic >= 0 && pictures()[at.pic]; if (pic) return pageOf(pic.getBoundingClientRect());
    if (at.part != null) return Math.min(pages - 1, Math.floor(at.part * pages));
    if (at.id) { var all = $('c').querySelectorAll('[data-id]'); for (var k = 0; k < all.length; k++) if (all[k].getAttribute('data-id') === at.id) return pageOf(all[k].getClientRects()[0] || all[k].getBoundingClientRect()); return 0; }
    if (!at.offset) return 0;
    var w = texts(), seen = 0, n;
    while ((n = w.nextNode())) {
      var len = bareLength(n.data);
      if (seen + len > at.offset) { var r = document.createRange(), o = rawIndex(n.data, at.offset - seen), b = null, i = o; while (i < n.length && !(b = box(r, n, i))) i++; for (i = o - 1; !b && i >= 0; i--) b = box(r, n, i); return pageOf(b || n.parentNode.getBoundingClientRect()); }
      seen += len;
    }
    return pages - 1;
  }
  // Every stored position counts the characters of a chapter without the hyphens we add.
  function bareLength(s) { return s.replace(/\u00ad/g, '').length; }
  function rawIndex(s, o) { for (var i = 0; i < s.length; i++) if (s[i] !== SHY && !o--) return i; return s.length - 1; }
  // First character on the current page, so the place survives a change of size or font.
  // It is kept until the page is turned. Working it out again after each change would creep backward.
  function offset() { return anchor != null ? anchor : (anchor = locate(page)); }
  function pictures() { return $('c').querySelectorAll('img,svg'); }
  // This page, to find it again in another layout. A page with only a picture has no text of its own, so it goes by the number of the picture.
  function spot() {
    var o = offset(), k = -1;
    if (find({ offset: o }) !== page) [].some.call(pictures(), function (i, n) { if (pageOf(i.getBoundingClientRect()) !== page) return false; k = n; return true; });
    return { offset: o, pic: k };
  }
  function box(r, n, i) { r.setStart(n, i); r.setEnd(n, i + 1); return r.getClientRects()[0]; }
  function locate(p) { // The first letter of page p.
    if (!p) return 0;
    var w = texts(), all = [], seen = 0, n, r = document.createRange(), from = 0, to, mid, at, c;
    while ((n = w.nextNode())) all.push(n);
    // The text runs through the pages in order, so halves find the place without asking for all of it. A few before it are looked at too, for text that stands a little out of line.
    // Not with a table: its cells stand side by side, so a later one can start on an earlier page.
    for (to = $('c').querySelector('table') ? 0 : all.length; from < to;) {
      for (at = mid = (from + to) >> 1, c = null; at < to; at++) { if (!/\S/.test(all[at].data)) continue; r.selectNodeContents(all[at]); if ((c = r.getClientRects()).length) break; c = null; }
      if (!c || pageOf(c[c.length - 1]) >= p) to = mid; else from = at + 1;
    }
    from = Math.max(0, from - SPARE); for (at = 0; at < from; at++) seen += bareLength(all[at].data);
    for (; at < all.length; at++) {
      n = all[at];
      if (n.length && /\S/.test(n.data)) {
        r.selectNodeContents(n); var q = r.getClientRects();
        if (q.length && pageOf(q[q.length - 1]) >= p) {
          var lo = 0, hi = n.length - 1;
          while (lo < hi) { var m = (lo + hi) >> 1, k = m, b = null; // Spaces at a line break are nowhere, so the next letter answers for them.
            while (k < hi && !(b = box(r, n, k))) k++;
            if (!b || pageOf(b) >= p) hi = m; else lo = k + 1; }
          return seen + bareLength(n.data.slice(0, lo));
        }
      }
      seen += bareLength(n.data);
    }
    return seen;
  }
  function progress() { return Math.min(1, (before[chap] + meta.spine[chap].n * (pages > 1 ? page / (pages - 1) : 1)) / total); }
  function chapterName(at) {
    if (at == null) at = chap; if (pdf) return 'Page ' + (at + 1);
    var best = null;
    meta.toc.forEach(function (t) { var i = meta.index[t.p]; if (i != null && i <= at && (!best || i > meta.index[best.p])) best = t; });
    return best ? best.t : 'Start';
  }
  function label() {
    var pct = Math.floor(progress() * 100) + '%', mins = Math.round(chars * (pages - 1 - page) / pages / CHARS_PER_MIN);
    $('pct').textContent = $('pct2').textContent = pct;
    $('left').textContent = pdf ? chapterName() + ' of ' + meta.spine.length : page === pages - 1 ? 'Last page in chapter' : mins < 1 ? 'Under a minute left in chapter' : mins + ' min left in chapter';
    $('where').textContent = pdf ? $('left').textContent : chapterName(); $('seek').value = progress() * $('seek').max;
    var marked = markAt() >= 0; $('mark').className = marked ? 'on' : ''; $('mark').setAttribute('aria-pressed', marked);
  }
  // unheard: the reading opened this chapter and has not said a word of it, so it is not the place yet. After a tap on Stop it is (given), but nobody read it, so it does not finish the book (unread).
  var saveTimer, unheard = false, unread = false, given = false;
  window.save = function () {
    clearTimeout(saveTimer); if (!book || chap < 0) return;
    var ok = !busy && !unheard; if (ok && !pdf) settle(); if (ok || saidTimer) keep();
  };
  function keep() {
    clearTimeout(saidTimer); saidTimer = 0; if (!book) return;
    if (Shelf.read.tell && Shelf.read.tell()) saidTimer = setTimeout(keep, 10000); // While it reads, so a crash costs ten seconds at most.
    if (places[book.id] === here) put('places', places);
  }
  // The start of the sentence that was read aloud last (a), kept with the place, so Play goes on there on another day too. It is stored every ten seconds while it reads, and at every save.
  // ms is how far its sound had come, v names that sound, and e is where the page had been turned to in the middle of it.
  var saidTimer = 0;
  function spoke(a) { here.said = { s: chap, a: a }; if (!saidTimer) saidTimer = setTimeout(keep, 5000); }
  function moment(ms, v) { if (saidAt() >= 0) { here.said.ms = Math.round(ms); here.said.v = v; } }
  function turnedTo(e) { if (saidAt() >= 0) here.said.e = e; }
  function saidAt() { return here.said && here.said.s === chap ? here.said.a : -1; }
  function toSaid() {
    if (broken) return; // The chapter could not be read this time. Its place stays.
    if (saidAt() >= bareLength($('c').textContent)) here.said = undefined; // From a damaged backup. It would open the last page and finish the book.
    var a = saidAt(), p = a > 0 ? find({ offset: a }) : 0; if (p > page) { anchor = null; go(p); } // On a smaller screen than last time the page can end before the sentence.
  }
  function settle() {
    var p = here, at = spot(); p.s = chap; p.o = at.offset; p.k = at.pic; p.p = broken ? before[chap] / total : progress();
    p.done = !unread && !broken && chap === meta.spine.length - 1 && page === pages - 1;
  }
  function step(p) { anchor = null; go(p, true); saveSoon(); }
  function saveSoon() { clearTimeout(saveTimer); saveTimer = setTimeout(save, 700); }
  // The person goes somewhere, or marks something here (stay). Called before anything moves or loads, so reading aloud ends at once. A chapter that nobody heard stays unheard, so the save of a closing book does not keep it.
  // Whoever goes somewhere means that place, so the sentence that was spoken last is forgotten. It stays when the book opens or closes.
  function leave(stay) { if (window.Shelf && Shelf.read.left) Shelf.read.left(); if (!stay && here) here.said = undefined; }
  function turn(d) {
    if (pdf) return Pdf.turn(d);
    var i = chap + d, inside = page + d >= 0 && page + d < pages; leave(busy || !inside && !meta.spine[i]); if (busy) return; // Nothing moves while a chapter loads, or at the two ends of the book, so nothing is forgotten.
    if (inside) { unheard = unread = false; step(page + d); return; }
    if (i < 0 || i >= meta.spine.length) { unheard = unread = false; return; }
    show(i, d > 0 ? { offset: 0 } : { last: true });
  }
  function moved() { return W !== window.innerWidth || tallAt !== window.innerHeight; }
  function reflow() { if (picking) endPick(); var at = spot(); measure(); fitImages(); count(); go(find(at)); if (window.Shelf && Shelf.read.laid) Shelf.read.laid(); }

  // The boxes behind the letters a to b, which are read aloud now. None below 0.
  function hear(a, b) {
    var box = $('heard'), w, n, seen = 0, r, from, f; box.textContent = ''; box.hidden = !(a >= 0); if (box.hidden) return;
    w = texts(); r = document.createRange(); from = $('c').getBoundingClientRect(); f = document.createDocumentFragment();
    while (seen < b && (n = w.nextNode())) {
      var len = bareLength(n.data);
      if (seen + len > a && /\S/.test(n.data) && !n.parentNode.closest('rt,rp')) { // How a word is said, in small letters above it. The voice leaves that out.
        r.setStart(n, a > seen ? rawIndex(n.data, a - seen) : 0); r.setEnd(n, b < seen + len ? rawIndex(n.data, b - seen) : n.length);
        [].forEach.call(r.getClientRects(), function (q) { if (!q.width) return; var i = el('i'); i.style.cssText = 'left:' + (q.left - from.left) + 'px;top:' + (q.top - from.top) + 'px;width:' + q.width + 'px;height:' + q.height + 'px'; f.appendChild(i); });
      }
      seen += len;
    }
    box.appendChild(f);
  }

  // ---------------------------------------------------------------- marks on the text
  // Highlights are stored as character positions that ignore the hyphens we add.
  function wrap(a, b, cls, idx) {
    var w = texts(), seen = 0, n, todo = [];
    while ((n = w.nextNode()) && seen < b) {
      var raw = n.data, s = -1, e = -1, c = seen;
      for (var i = 0; i < raw.length; i++) { if (raw[i] === SHY) continue; if (c >= a && c < b) { if (s < 0) s = i; e = i + 1; } c++; }
      if (s >= 0 && !(/^(table|thead|tbody|tfoot|tr|ul|ol|dl)$/i.test(n.parentNode.tagName))) todo.push([n, s, e]); seen = c; // A mark between two cells would become a cell.
    }
    todo.forEach(function (t) {
      var r = document.createRange(), m = el('mark', cls); if (idx != null) m.setAttribute('data-i', idx);
      r.setStart(t[0], t[1]); r.setEnd(t[0], t[2]); r.surroundContents(m);
    });
  }
  function unwrap(sel) { [].forEach.call($('c').querySelectorAll(sel), function (m) { var p = m.parentNode; while (m.firstChild) p.insertBefore(m.firstChild, m); p.removeChild(m); p.normalize(); }); }
  function paintHighlights() { unwrap('mark.hl'); here.hl.forEach(function (h, i) { if (h.s === chap) wrap(h.a, h.b, 'hl', i); }); }
  function fold(s) { return s.toLowerCase().replace(/[\u2018\u2019]/g, "'").replace(/[\u201c\u201d]/g, '"'); }
  function paintHit(h) {
    // The same squeezed text the search used, with a map back to real positions.
    var t = $('c').textContent, out = '', map = [], c = 0, sp = false;
    for (var i = 0; i < t.length; i++) { var x = t[i]; if (x === SHY) continue; if (/\s/.test(x)) { if (!sp) { out += ' '; map.push(c); } sp = true; } else { out += x; map.push(c); sp = false; } c++; }
    var q = fold(h.m), f = fold(out), at = -1, best = -1;
    for (var k = 0; k <= h.k; k++) { at = f.indexOf(q, at < 0 ? 0 : at + q.length); if (at < 0) break; best = at; }
    if (best >= 0) wrap(map[best], map[best + q.length - 1] + 1, 'hit');
  }
  function plainAt(node, off) { var w = texts(), seen = 0, n; while ((n = w.nextNode())) { if (n === node) return seen + bareLength(n.data.slice(0, off)); seen += bareLength(n.data); } return -1; }
  function plainText() { return $('c').textContent.replace(/\u00ad/g, ''); }
  var picking = null, holdTimer, held = false;
  function charAt(x, y) {
    var r = document.caretRangeFromPoint(x, y); if (!r || r.startContainer.nodeType !== 3 || !$('c').contains(r.startContainer)) return -1;
    return plainAt(r.startContainer, r.startOffset);
  }
  function startPick(x, y) {
    var at = charAt(x, y); if (at < 0) return;
    var t = plainText(), a = at, b = at; while (a > 0 && /\S/.test(t[a - 1])) a--; while (b < t.length && /\S/.test(t[b])) b++;
    if (a === b || busy) return; leave(true); held = true; picking = { s: chap, a: a, b: b, a0: a, b0: b, t: t }; drawPick();
  }
  function drawPick() { unwrap('mark.sel'); wrap(picking.a, picking.b, 'sel'); }
  function movePick(x, y) {
    var at = charAt(x, y); if (at < 0) return; var t = picking.t, a = at, b = at;
    while (a > 0 && /\S/.test(t[a - 1])) a--; while (b < t.length && /\S/.test(t[b])) b++;
    a = Math.min(picking.a0, a); b = Math.max(picking.b0, b); if (a !== picking.a || b !== picking.b) { picking.a = a; picking.b = b; drawPick(); }
  }
  function offerPick(y) { $('pickyes').textContent = picking.old != null ? 'Remove highlight' : 'Highlight'; $('pick').style.top = (y > 170 ? y - 110 : y + 60) + 'px'; $('pick').hidden = false; }
  function endPick() { unwrap('mark.sel'); picking = null; $('pick').hidden = true; }
  $('pickno').onclick = endPick;
  $('pickyes').onclick = function () {
    var p = picking, hl = here.hl; endPick(); if (p.s !== chap || !kept()) return; // The numbers are of the chapter it was made in.
    if (p.old != null) hl.splice(p.old, 1);
    else {
      // Overlapping highlights join into one.
      for (var i = hl.length - 1; i >= 0; i--) if (hl[i].s === chap && hl[i].a <= p.b && hl[i].b >= p.a) { p.a = Math.min(p.a, hl[i].a); p.b = Math.max(p.b, hl[i].b); hl.splice(i, 1); }
      if (hl.length >= Backup.HIGHLIGHTS) { card({ text: 'This book has ' + Backup.HIGHLIGHTS + ' highlights, and that is the most. Remove one first.' }); return; }
      hl.push({ s: chap, a: p.a, b: p.b, p: progress(), t: p.t.slice(p.a, p.b).replace(/\s+/g, ' ').trim() }); hl[hl.length - 1].t = Backup.cut(hl[hl.length - 1].t, Backup.WORDS);
      hl.sort(function (x, y) { return x.s - y.s || x.a - y.a; });
    }
    put('places', places); paintHighlights();
  };

  // ---------------------------------------------------------------- search in the book
  var hunt = 0;
  $('seekword').onclick = function () { chrome(false); $('hunt').hidden = false; $('hq').focus(); };
  function closeHunt() { $('hunt').hidden = true; $('hq').blur(); Native.fullScreen(); setTimeout(fit, 400); }
  $('closehunt').onclick = closeHunt;
  $('hq').onblur = $('q').onblur = afterKeys;
  $('hq').onkeydown = function (e) { if (e.keyCode !== 13) return; this.blur(); var q = this.value.replace(/\s+/g, ' ').trim(); $('hits').textContent = ''; if (q.length < 2) { $('hnote').textContent = 'Type at least two letters.'; return; } $('hnote').textContent = 'Searching\u2026'; hunt++; Native.search(q, hunt); };
  window.onFound = function (tok, hits, missed) {
    if (tok !== hunt || !book) return; var f = document.createDocumentFragment();
    $('hnote').textContent = (hits.length ? hits.length >= 200 ? 'First 200 matches' : hits.length + (hits.length === 1 ? ' match' : ' matches') : 'No matches') + (missed ? '. ' + missed + ' parts of this book could not be searched.' : '');
    hits.forEach(function (h) {
      var b = el('button'), s = el('span', '', h.a); s.appendChild(el('b', '', h.m)); s.appendChild(document.createTextNode(h.z));
      var pct = (before[h.s] + h.g * meta.spine[h.s].n) / total; s.appendChild(el('small', '', chapterName(h.s) + ', ' + Math.floor(pct * 100) + '%')); b.appendChild(s);
      b.onclick = function () { closeHunt(); show(h.s, { hit: h }); }; f.appendChild(b);
    });
    $('hits').appendChild(f); $('hits').scrollTop = 0;
  };

  // ---------------------------------------------------------------- touch
  var sx, sy, st;
  $('view').parentNode.addEventListener('touchstart', function (e) { sx = e.touches[0].clientX; sy = e.touches[0].clientY; st = Date.now(); held = false; clearTimeout(holdTimer);
    if (busy || picking || !$('sheet').hidden || e.touches.length > 1 || e.target.closest('.chrome,.panel,#pick,#pdf,#wait')) return;
    holdTimer = setTimeout(function () { startPick(sx, sy); }, 450); }, { passive: true });
  $('reader').addEventListener('touchmove', function (e) {
    var x = e.touches[0].clientX, y = e.touches[0].clientY;
    if (held && picking) movePick(x, y); else if (Math.abs(x - sx) > 10 || Math.abs(y - sy) > 10) clearTimeout(holdTimer);
  }, { passive: true });
  $('reader').addEventListener('touchcancel', function () { clearTimeout(holdTimer); if (held && picking) offerPick(sy); });
  $('reader').addEventListener('click', function (e) {
    if (e.target.closest('.chrome,.panel,#pick,#pdf,#wait')) return;
    if (held) { held = false; return; }
    if (picking) return endPick();
    if (!$('sheet').hidden) return chrome(false);
    var a = e.target.closest('a[data-h]'); if (a && follow(a.getAttribute('data-h'))) return;
    var h = e.target.closest('mark.hl'); if (h && !busy) { leave(true); var o = here.hl[+h.getAttribute('data-i')]; picking = { s: chap, old: +h.getAttribute('data-i'), a: o.a, b: o.b }; return offerPick(e.clientY); }
    var x = e.clientX / W; if (x < 0.28) turn(-1); else if (x > 0.72) turn(1); else chrome(true);
  });
  $('reader').addEventListener('touchend', function (e) {
    clearTimeout(holdTimer);
    if (held && picking) return offerPick(e.changedTouches[0].clientY);
    if (picking || e.target.closest('.chrome,.panel,#pick,#pdf,#wait')) return;
    var dx = e.changedTouches[0].clientX - sx, dy = e.changedTouches[0].clientY - sy;
    if (Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy) * 1.5 && Date.now() - st < 900) { chrome(false); turn(dx < 0 ? 1 : -1); }
  });
  // Keys, for a keyboard or a remote. Any key that does nothing else here shows the bars, where Tab reaches every button.
  document.addEventListener('keydown', function (e) {
    document.body.classList.add('keys');
    if (e.keyCode === 27) { e.preventDefault(); back(); return; }
    if (!book || shownCard || picking || !$('toc').hidden || !$('hunt').hidden || e.ctrlKey || e.altKey || e.metaKey || /^(INPUT|BUTTON)$/.test(e.target.tagName)) return;
    var k = e.keyCode, d = k === 39 || k === 34 || (k === 32 && !e.shiftKey) ? 1 : k === 37 || k === 33 || k === 32 ? -1 : 0;
    if (d) { e.preventDefault(); chrome(false); turn(d); } else if (k === 13 || k === 9 || k === 23) { e.preventDefault(); chrome(true); $('home').focus(); }
  });
  // A volume button, when they turn pages. False when something lies over the page. And after the sleep timer, until a touch: who falls asleep and hits a button must not lose the sentence.
  var asleep = false; document.addEventListener('touchstart', function () { asleep = false; }, { passive: true });
  window.volumeKey = function (d) {
    if (!book || asleep || shownCard || picking || !$('toc').hidden || !$('hunt').hidden || !$('about').hidden) return false;
    touched(); chrome(false); turn(d); tell(); return true;
  };
  ['touchstart', 'mousedown'].forEach(function (n) { document.addEventListener(n, function () { document.body.classList.remove('keys'); }, { passive: true }); });
  function plainId(s) { try { return decodeURIComponent(s); } catch (e) { return s; } }
  function follow(h) {
    if (/^[a-z][a-z0-9+.-]*:/i.test(h)) return false;
    var p = resolve(meta.spine[chap].p, h), i = meta.index[p], id = h.indexOf('#') >= 0 ? plainId(h.split('#')[1]) : '';
    if (i == null) return false;
    show(i, id ? { id: id } : { offset: 0 }); return true;
  }

  // The keyboard of the search also makes the page lower. The text waits until the search is closed.
  function fit() { if (pdf) return Pdf.fit(); if (book && !busy && moved() && $('hunt').hidden) reflow(); }
  window.addEventListener('resize', function () { if (book) return fit(); if (columns()) drawLibrary(); });

  // ---------------------------------------------------------------- controls
  function chrome(on) { $('top').hidden = $('sheet').hidden = !on; }
  window.back = function () {
    if (shownCard) { closeCard(); return true; }
    if (!$('about').hidden) { closeAbout(); return true; }
    if (picking) { endPick(); return true; }
    if (!$('hunt').hidden) { closeHunt(); return true; }
    if (!$('toc').hidden) { $('closetoc').onclick(); return true; }
    if (book) { if (!$('sheet').hidden) chrome(false); else closeBook(); return true; }
    if (!$('q').hidden) { $('find').onclick(); return true; }
    if (hearting) { setHearting(false); return true; }
    if (online() && window.onOnlineBack && onOnlineBack()) return true;
    return false;
  };
  $('home').onclick = closeBook;
  $('prev').onclick = function () { turn(-1); tell(); }; $('next').onclick = function () { turn(1); tell(); }; $('show').onclick = function (e) { e.stopPropagation(); chrome(true); $('home').focus(); };
  function tell() { setTimeout(function () { if (book && !busy) speak(chapterName() + ', ' + $('pct').textContent + (pdf ? ' of the book' : ', page ' + (page + 1) + ' of ' + pages + ' in this chapter')); }, 500); }
  function controls() { if (pdf) Pdf.knob(); else $('size').value = set.size; $('bright').value = set.bright < 0 ? 50 : set.bright * 100; $('warm').value = set.warm * 100; [].forEach.call($('fonts').children, function (b) { var on = b.getAttribute('data-f') === set.font; b.className = on ? 'on' : ''; b.setAttribute('aria-pressed', on); }); [].forEach.call($('themes').children, function (b) { var on = b.getAttribute('data-t') === set.theme; b.className = on ? 'on' : ''; b.setAttribute('aria-pressed', on); }); $('stayon').className = set.awake ? 'on' : ''; $('stayon').setAttribute('aria-pressed', set.awake); $('keys').className = set.keys ? 'on' : ''; $('keys').setAttribute('aria-pressed', set.keys); Native.volumeTurns(set.keys); }
  function resize(n) { n = Math.max(15, Math.min(27, n)); if (pdf) return Pdf.zoom(n); if (n === set.size || busy) return controls(); set.size = n; put('settings', set); controls(); reflow(); }
  $('smaller').onclick = function () { resize(+$('size').value - 1); }; $('larger').onclick = function () { resize(+$('size').value + 1); };
  $('size').onchange = function () { resize(+this.value); };
  $('stayon').onclick = function () { set.awake = !set.awake; put('settings', set); controls(); touched(); }; // Turned off, the usual ten minutes start now.
  $('keys').onclick = function () { set.keys = !set.keys; put('settings', set); controls(); };
  $('fonts').onclick = function (e) { var f = e.target.getAttribute('data-f'); if (!f || busy) return; save(); var my = ++token; busy = true; faces(f).then(function () { if (my !== token) return; busy = false; set.font = f; put('settings', set); controls(); reflow(); }); };
  // Auto uses the room-light sensor. The gap between the two levels stops it from flickering back and forth.
  var dark = get('night', false), nightTimer = 0;
  function paint() { var n = set.theme === 'night' || (set.theme === 'auto' && dark); document.documentElement.className = n ? 'night' : ''; if (pdf) Pdf.paint(); if (n !== get('night', false)) put('night', n); }
  // The sensor speaks only when the light changes, so wait with a timer, not for a second reading.
  window.onLight = function (lux) {
    var want = lux < 6 ? true : lux > 20 ? false : dark;
    if (want === dark) { clearTimeout(nightTimer); nightTimer = 0; }
    else if (!nightTimer) nightTimer = setTimeout(function () { nightTimer = 0; dark = want; paint(); }, 2500);
  };
  if (Native.room() >= 0) window.onLight(Native.room());
  $('themes').onclick = function (e) { var t = e.target.getAttribute('data-t'); if (!t) return; set.theme = t; put('settings', set); controls(); paint(); };
  function light() { Native.light(set.bright, set.warm); }
  $('bright').oninput = function () { set.bright = this.value / 100; light(); }; $('warm').oninput = function () { set.warm = this.value / 100; light(); };
  $('bright').onchange = $('warm').onchange = function () { put('settings', set); };
  $('seek').onchange = function () { if (pdf) { if (!busy) show(+this.value, {}); return; } var t = this.value / 1000 * total, i = 0; while (i < meta.spine.length - 1 && before[i + 1] <= t) i++; show(i, { part: (t - before[i]) / meta.spine[i].n }); };

  // A bookmark is matched by its place in the text or by its picture, because page counts change.
  function onPage(m) { return find({ offset: m.o, pic: m.k }) === page; }
  function markAt() {
    var m = here ? here.marks : [], first = -1;
    for (var i = 0; i < m.length; i++) if (m[i].s === chap && onPage(m[i])) { if (m[i].o === anchor) return i; if (first < 0) first = i; }
    return first;
  }
  $('mark').onclick = function () {
    if (busy || !kept()) return;
    var m = here.marks, i = markAt(), at = spot(), o = at.offset;
    if (i < 0 && m.length >= Backup.MARKS) { card({ text: 'This book has ' + Backup.MARKS + ' bookmarks, and that is the most. Remove one first.' }); return; }
    if (i >= 0) m.splice(i, 1); else m.push({ s: chap, o: o, k: at.pic, p: progress(), t: Backup.cut(plainText().substr(o, 70).replace(/\s+/g, ' ').trim() || chapterName(), 200) });
    m.sort(function (a, b) { return a.p - b.p; }); put('places', places); label();
  };
  $('contents').onclick = function () {
    if (pdf && busy) return; // It is still opening.
    var f = document.createDocumentFragment(), marks = here.marks, name = chapterName(), on;
    function row(t, side, depth, fn) { var b = el('button'); b.appendChild(el('span', '', t)); if (side) b.appendChild(el('em', '', side)); b.style.paddingLeft = Math.min(depth, 3) * 18 + 'px'; b.onclick = function () { $('toc').hidden = true; chrome(false); fn(); }; f.appendChild(b); return b; }
    var hl = here.hl;
    if (hl.length) { f.appendChild(el('h2', '', 'Highlights')); hl.forEach(function (h, i) { row(h.t.length > 140 ? h.t.slice(0, 140) + '\u2026' : h.t, Math.floor(h.p * 100) + '%', 0, function () { show(h.s, { hl: i }); }); }); if (!marks.length) f.appendChild(el('h2', '', 'Chapters')); }
    if (marks.length) { f.appendChild(el('h2', '', 'Bookmarks')); marks.forEach(function (m) { row(m.t, Math.floor(m.p * 100) + '%', 0, function () { show(m.s, { offset: m.o, pic: m.k }); }); }); if (!pdf) f.appendChild(el('h2', '', 'Chapters')); }
    meta.toc.forEach(function (t) { var i = meta.index[t.p]; if (i == null) return; var b = row(t.t, '', t.d, function () { show(i, t.f ? { id: plainId(t.f) } : { offset: 0 }); }); if (!on && t.t === name) { on = b; b.className = 'on'; } });
    if (!f.childNodes.length) f.appendChild(el('h2', '', pdf ? 'No bookmarks yet. Tap the ribbon at the top to mark a page.' : 'This book has no contents list.'));
    $('list').textContent = ''; $('list').appendChild(f); $('toc').hidden = false; $('closetoc').focus(); if (on) on.scrollIntoView();
  };
  $('closetoc').onclick = function () { $('toc').hidden = true; $('contents').focus(); };

  // ---------------------------------------------------------------- about this app, and the backup
  function licenses() { fetch('licenses.txt').then(function (r) { return r.text(); }).then(function (t) { card({ text: t }); }); }
  $('info').onclick = function () { closeCard(); $('version').textContent = 'Version ' + Native.version(); $('about').hidden = false; behind(); $('closeabout').focus(); };
  function closeAbout() { $('about').hidden = true; behind(); $('info').focus(); }
  $('closeabout').onclick = closeAbout;
  $('source').onclick = function () { if (!Native.link('source')) card({ text: 'This device has no browser to open the website.' }); };
  $('licenses').onclick = licenses;
  $('keep').onclick = function () {
    card({ text: 'A backup holds your reading places, bookmarks, highlights with their text, favorites, settings and the titles on your shelf. It does not hold the books themselves, book servers or logins. The file is not encrypted, so keep it somewhere private.', buttons: [{ label: 'Save a backup', main: true, go: function () {
      var b = Backup.make(places, favs, set, books, Date.now()); if (b.error) card({ text: 'There is too much to save in one backup.' }); else Native.saveBackup();
    } }, { label: 'Not now' }] });
  };
  $('bring').onclick = function () { Native.pickBackup(); };
  var newest = 0, REFUSED = { not_backup: 'This file is not a Shelf Contained backup.', too_big: 'This file is too large to be a backup.', newer: 'This backup was made by a newer version of the app. Update the app, then try again.' };
  var FAILED = 'The backup could not be restored. Nothing was changed.', MONTHS = 'Jan Feb Mar Apr May Jun Jul Aug Sep Oct Nov Dec'.split(' ');
  function some(n, one) { return n + ' ' + one + (n === 1 ? '' : 's'); }
  window.onBackup = function (r) {
    if (r.chosen) { var b = Backup.make(places, favs, set, books, Date.now()); if (b.error) card({ text: 'There is too much to save in one backup.' }); else Native.writeBackup(b.text); return; }
    if ('saved' in r) { card({ text: r.saved ? 'The backup is saved.' : 'The backup could not be saved. Your reading data here is unchanged.' }); return; }
    newest = r.key; if (!r.picked) { card({ text: FAILED }); return; }
    fetch('/backup?' + r.key).then(function (a) { if (a.status === 413) return { error: 'too_big' }; if (!a.ok) throw 0; return a.text().then(Backup.read); }).then(function (b) {
      if (newest !== r.key) return; // Another file was chosen in the meantime.
      if (b.error) { card({ text: REFUSED[b.error] }); return; }
      var c = b.counts, d = new Date(b.data.made);
      card({ text: 'Backup' + (b.data.made ? ' from ' + d.getDate() + ' ' + MONTHS[d.getMonth()] + ' ' + d.getFullYear() : '') + ': ' + some(c.books, 'book') + ' with places, ' + some(c.marks, 'bookmark') + ', ' + some(c.hl, 'highlight') + ', ' + some(c.favs, 'favorite') + '. Everything on this device stays. A place comes back when the same book file is on the shelf.',
        buttons: [{ label: 'Restore', main: true, go: function () { restore(b.data); } }, { label: 'Not now' }] });
    }).catch(function () { if (newest === r.key) card({ text: FAILED }); });
  };
  function restore(data) { // A book may have been opened by another app while the question was showing.
    if (book) closeBook();
    var m = Backup.merge({ places: places, favs: favs, settings: set }, data, !!Native.load('settings')), n = m.added;
    if (!Native.storeAll(JSON.stringify(m.places), JSON.stringify(m.favs), JSON.stringify(usual(m.settings)))) { card({ text: FAILED }); return; }
    places = m.places; favs = m.favs; set = usual(m.settings); unhearted = []; controls(); paint(); light(); drawLibrary();
    card({ text: (n.places + n.marks + n.hl + n.favs ? 'Restored: ' + some(n.places, 'place') + ', ' + some(n.marks, 'bookmark') + ', ' + some(n.hl, 'highlight') + ' and ' + some(n.favs, 'favorite') + ' were added.' : m.skipped ? 'Nothing was added.' : 'Everything in this backup was already here.') + (m.skipped ? ' ' + some(m.skipped, 'item') + ' did not fit. A book holds at most ' + Backup.MARKS + ' bookmarks and ' + Backup.HIGHLIGHTS + ' highlights.' : '') });
  }

  // What online.js and pdf.js build with. onTablet(b) finds the copy here of a book from elsewhere.
  window.Shelf = { $: $, el: el, get: get, put: put, tile: tile, cover: cover, status: status, card: card, closeCard: closeCard, awake: awake, speak: speak, licenses: licenses, openBook: openBook, drawLibrary: drawLibrary, show: show, chrome: chrome, pdfPages: pdfPages, pdfFailed: pdfFailed, pdfShown: pdfShown,
    books: function () { return books; }, onTablet: sameBook, picking: function () { return hearting; }, tab: function () { return shelf; } };

  // What speak.js reads aloud with. Positions are character positions of the chapter text, the same as in places[].
  window.Shelf.read = {
    now: function () { var l = (meta && meta.lang || '').trim().replace(/_/g, '-'); return book && !pdf && !busy && chap >= 0 ? { id: book.id, chap: chap, n: meta.spine.length, page: page, from: offset(), said: saidAt(), mark: saidAt() >= 0 && here.said.v ? { ms: here.said.ms, key: here.said.v, e: here.said.e } : null, lang: /^[a-z]{2,3}(-[a-z0-9]+)*$/i.test(l) ? l : '', root: $('c'), bad: broken } : null; },
    where: function () { return book && !pdf && !busy && chap >= 0 ? { chap: chap, page: page } : null; },
    pageOf: function (o) { return Math.max(0, Math.min(pages - 1, find({ offset: o }))); },
    turn: function (p) { if (p !== page) step(p); },
    edge: function () { return page + 1 < pages ? locate(page + 1) : -1; }, // Where the next page starts.
    peek: function (i) { return prepare(i).then(function (r) { if (Math.abs(i - chap) > 1) delete cache[i]; return { root: r.frag, bad: !!r.bad }; }); }, // A chapter without showing it.
    open: function (i) { return show(i, { offset: 0 }, true); },
    spoke: spoke, moment: moment, turned: turnedTo, // A sentence starts, at this position. This is where its sound is. The page turns in the middle of it.
    began: function () { if (unheard || unread) { unheard = unread = false; save(); } },
    stopped: function () { if (busy) given = true; else if (unheard) { unheard = false; unread = true; } save(); },
    keep: function () { save(); },
    hide: function () { chrome(false); },
    hear: hear, // Shows which letters are spoken.
    rest: function () { asleep = true; if (set.awake) return; clearTimeout(idleTimer); awake('reading', false); }, // Nobody reads any more, so the screen may go dark now.
    touched: touched, // Keeps the screen on, and starts the ten minutes again.
    left: null, laid: null, tell: null // speak.js hears when the person goes somewhere or marks something, and when the same text has a new layout.
  };

  // For tests.
  window.state = function () { return JSON.stringify({ book: book && book.title, chap: chap, page: page, pages: pages, busy: busy, size: set.size, font: set.font, pct: $('pct').textContent, n: meta && meta.spine.length }); };
  controls(); paint(); light(); showOffline(); onLibrary();
  // Now it can hear about books that came in meanwhile. On a slow tablet online.js may still be loading, and it hears about links.
  function ready() { if (window.onOnlineLink || document.readyState === 'complete') Native.drawn(); else setTimeout(ready, 50); }
  requestAnimationFrame(function () { requestAnimationFrame(function () { setTimeout(ready, 200); }); });
})();
