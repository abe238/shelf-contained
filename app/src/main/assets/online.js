'use strict';
// Book servers and Free books. Nothing here connects by itself: every call to Native below follows a tap.
// The page never sees a link. Native gives each one a handle (h), and the page hands it back.
(function () {
  var S = window.Shelf, $ = S.$, el = S.el, count = 0, me = Date.now().toString(36) + ' ', // Its own for each start of the page: an answer to an earlier one must not match.
    waits = {}, down = null, tries = {};
  // A call to Native. done hears every answer until the last one.
  function ask(done, go) { var t = me + (++count); waits[t] = done; go(t); return t; }
  window.onNet = function (t, r) {
    if (!t) { if (r.state === 'offline' && window.onOffline) onOffline(); return; }
    var f = waits[t]; if (!f) return;
    if (r.state !== 'progress') delete waits[t];
    f(r);
  };
  function button(cls, text, go) { var b = el('button', cls, text); b.onclick = go; return b; }
  function size(n) { return n > 1e6 ? (n / 1048576).toFixed(1) + ' MB' : n > 0 ? Math.max(1, Math.round(n / 1024)) + ' KB' : ''; }
  function redraw() { if (S.tab() === 'servers') servers.draw(); else if (S.tab() === 'free') free.draw(); }

  // ---------------------------------------------------------------- one place to get books from
  // trail holds the pages that were opened, so going back does not connect again.
  function Place(box, source, start) {
    var me = this; me.box = $(box); me.source = source; me.start = start; me.trail = []; me.call = ''; me.note = '';
    me.draw = function () {
      var top = $('library').scrollTop, typing = document.activeElement; me.box.textContent = '';
      var p = me.trail[me.trail.length - 1];
      if (p) page(me, p); else me.start(me);
      if (typing && typing.tagName === 'INPUT' && me.box.contains(typing)) typing.focus();
      $('library').scrollTop = top;
    };
    me.load = function (go, take) { // Only the newest list counts. Native stops the older one.
      me.note = ''; delete waits[me.call];
      me.call = ask(function (r) {
        me.call = '';
        if (r.state === 'feed') take(r); else if (!/^(cancelled|offline|reading)$/.test(r.code)) me.note = r.message; // The last two show for themselves, and pass.
        me.draw();
      }, go);
      me.draw();
    };
    me.enter = function (title, go) {
      me.load(go, function (r) {
        var p = me.trail[me.trail.length - 1]; if (p) p.top = $('library').scrollTop;
        me.trail.push({ title: title || r.title, entries: r.entries, next: r.next, search: r.search }); $('library').scrollTop = 0;
      });
    };
    me.back = function () {
      if (me.call) { Native.cancel(me.call); delete waits[me.call]; me.call = ''; me.note = ''; me.draw(); return true; }
      if (!me.trail.length) return false;
      me.trail.pop(); me.note = ''; me.draw(); var p = me.trail[me.trail.length - 1]; $('library').scrollTop = p ? p.top || 0 : 0; return true;
    };
  }
  function searchBox(me, p, hint) { // The box stays the same one while its page is open, so typed words and the keyboard survive a redraw.
    if (!p.box) {
      var f = p.box = el('form', 'seek'), i = el('input'), go = button('', 'Search', null);
      i.type = 'search'; i.placeholder = hint; i.setAttribute('aria-label', hint); go.type = 'submit'; f.appendChild(i); f.appendChild(go);
      i.onblur = function () { setTimeout(function () { Native.fullScreen(); }, 350); };
      f.onsubmit = function (e) {
        e.preventDefault(); var w = i.value.trim(); if (!w) return; i.blur();
        me.enter('\u201c' + w + '\u201d', function (t) { Native.searchSource(me.source, w, t); });
      };
    }
    me.box.appendChild(p.box);
  }
  function state(me) { // What is going on: the list that is loading, the last problem, the book that is coming.
    if (me.call) {
      var d = el('div', 'doing'); d.appendChild(el('span', '', 'Connecting\u2026 Some servers need half a minute.'));
      d.appendChild(button('', 'Cancel', function () { var t = me.call; me.call = ''; delete waits[t]; Native.cancel(t); me.draw(); })); me.box.appendChild(d);
    }
    if (down) {
      var g = el('div', 'doing'); g.appendChild(down.say = el('span', '', coming())); g.appendChild(button('', 'Cancel', function () { Native.cancel(down.token); })); me.box.appendChild(g);
    }
    if (me.note) me.box.appendChild(el('p', 'told', me.note));
    if (!down || me.note) S.speak(me.note);
  }
  function page(me, p) {
    var crumb = button('crumb', '', me.back); crumb.setAttribute('aria-label', 'Back from ' + p.title);
    crumb.appendChild(el('i', '', '\u2039')); crumb.appendChild(el('span', '', p.title)); me.box.appendChild(crumb);
    if (p.search) searchBox(me, p, me.source === 'gutenberg' ? 'Search Project Gutenberg' : 'Search this server');
    state(me);
    var rows = el('div', 'rows flat'), grid = el('div', 'grid'), twins = {}, twin = function (e) { return e.title + '\n' + e.author; };
    p.entries.forEach(function (e) { if (e.num) twins[twin(e)] = (twins[twin(e)] || 0) + 1; });
    p.entries.forEach(function (e) { e.no = e.num && twins[twin(e)] > 1 ? 'No. ' + e.num + ', ' : ''; }); // Editions with the same name get their number.
    p.entries.forEach(function (e) {
      if (e.kind === 'nav') {
        var b = button('', '', function () { me.enter(e.title, function (t) { Native.browse(me.source, e.h, t); }); }); b.appendChild(el('span', '', e.title)); rows.appendChild(b);
      } else grid.appendChild(bookTile(me, e));
    });
    me.box.appendChild(rows); me.box.appendChild(grid);
    if (!p.entries.length && !me.call) me.box.appendChild(el('p', 'told', 'Nothing here.'));
    if (p.next && !me.call) me.box.appendChild(button('all', 'Show more', function () {
      me.load(function (t) { Native.browse(me.source, p.next, t); }, function (r) { p.entries = p.entries.concat(r.entries); p.next = r.next; });
    }));
  }

  // ---------------------------------------------------------------- books
  function here(e) { // The copy on this device that came from this very entry. The same title alone can be another edition.
    return e.got && S.books().filter(function (b) { return b.id === e.got; })[0];
  }
  function key(me, e) { return me.source + '\n' + e.title + '\n' + e.author + '\n' + e.id; }
  function label(me, e) {
    var k = key(me, e), b = here(e);
    if (down && down.key === k) return 'Getting\u2026';
    if (b) return 'On this device';
    if (tries[k]) return 'Failed, tap to retry';
    if (S.onTablet({ id: '', title: e.title, author: e.author })) return 'Same title here';
    if (e.kind === 'other') return e.note || 'Not an EPUB';
    return e.files.length === 1 && size(e.files[0].size) || 'Tap to get';
  }
  // The round button on a cover: an arrow gets the book at once, a ring shows how far it is and stops it, a check says it is here.
  var signs = { get: '<path d="M12 4v11M7 10.5l5 5 5-5M5 20h14"/>', here: '<path d="M5 12.5l4.5 4.5L19 7.5"/>', coming: '<circle cx="12" cy="12" r="10" opacity=".25"/><circle class="far" cx="12" cy="12" r="10" transform="rotate(-90 12 12)"/><path d="M9.5 9.5h5v5h-5z"/>' };
  function ring(n) { // 62.8 is the way around the circle.
    n.querySelector('.far').setAttribute('stroke-dasharray', Math.max(4, down.pc * .628) + ' 63');
    n.setAttribute('aria-label', 'Downloading' + (down.pc ? ' ' + down.pc + '%' : '') + ', tap to cancel');
  }
  function bookTile(me, e) {
    var t = plainTile(me, e), coming = down && down.key === key(me, e), has = here(e), what = coming ? 'coming' : has ? 'here' : e.kind === 'other' ? '' : 'get';
    if (!what || S.picking()) return t; // While picking favorites, the heart has that corner.
    var box = el('div', 'cell'), n = button('sign ' + what, '', function () {
      if (coming) Native.cancel(down.token); else if (has) S.openBook(has); else want(me, e, true);
    });
    n.innerHTML = '<svg viewBox="0 0 24 24">' + signs[what] + '</svg>';
    if (coming) ring(n); else n.setAttribute('aria-label', has ? 'On this device, open ' + e.title : 'Download ' + e.title);
    box.appendChild(t); box.appendChild(n); return box;
  }
  function plainTile(me, e) {
    return S.tile({ id: 'net ' + e.title + '\n' + e.author, title: e.title, author: e.author }, true, (e.no || '') + label(me, e), function () {
      var b = here(e); if (b) return S.openBook(b);
      if (down && down.key === key(me, e)) return;
      if (e.kind === 'other') return void S.card({ text: '\u201c' + e.title + '\u201d cannot be read here. ' + (e.note || 'It is not an EPUB') + '.' });
      want(me, e, false);
    });
  }
  function want(me, e, quick) { // Quick takes the first file. Otherwise the person picks, when there is more than one.
    var go = function () { if (quick) fetchBook(me, e, e.files[0]); else choose(me, e); };
    if (e.files.length) return go();
    me.load(function (t) { Native.browse(me.source, e.h, t); }, function (r) { // The files of this one book.
      var f = r.entries[0]; if (!f || !f.files.length) { me.note = 'This book is not offered as an EPUB.'; return; }
      e.files = f.files; e.got = f.got || e.got; if (S.tab() === me.box.id && !$('library').hidden && $('about').hidden && $('card').hidden) go(); // Not over something the person opened in the meantime.
    });
  }
  function choose(me, e) {
    if (e.files.length === 1) return fetchBook(me, e, e.files[0]);
    S.card({ text: 'Get \u201c' + e.title + '\u201d', stack: true, buttons: e.files.slice(0, 5).map(function (f, i) {
      return { label: [f.label || 'EPUB', size(f.size)].filter(Boolean).join(', '), main: i === 0, go: function () { fetchBook(me, e, f); } };
    }).concat({ label: 'Not now' }) });
  }
  function begin(d) { down = d; S.awake('getting', true); S.speak(coming()); }
  function end() { down = null; S.awake('getting', false); }
  function fromLink(address) { // Nothing connects before the person says yes to the app's own question.
    if (down) { S.card({ text: '\u201c' + down.title + '\u201d is still coming. Open the link again after it.' }); return; }
    begin({ key: 'link', title: 'the book', pc: 0 });
    down.token = ask(function (r) {
      if (r.state === 'progress') { progress(r, 0); return; }
      end(); free.note = ''; redraw();
      if (r.state === 'got') { onLibrary(); var b = S.books().filter(function (x) { return x.id === r.id; })[0]; if (b && S.tab() === 'free' && !$('library').hidden && $('about').hidden) S.openBook(b); else free.note = 'The book is on this device.'; S.speak('The book is on this device.'); }
      else if (r.code === 'not_epub') S.card({ text: 'This link is not an EPUB or Kindle book. Share the link of the download itself, not of the page it is on.' });
      else if (r.code !== 'cancelled') S.card({ text: r.message, buttons: /^(no_answer|busy|server|away|damaged|failed)$/.test(r.code) ? [{ label: 'Try again', main: true, go: function () { window.onLink(address); } }, { label: 'Close' }] : undefined }); // The link is not kept, so this is the only way to try it again. A server that does not tell the size can end a book early, and then it looks damaged.
    }, function (t) { Native.getLink(address, t); });
    redraw();
  }
  window.onOnlineLink = fromLink;
  function progress(r, size) {
    var all = r.all || size, pc = all > 0 ? Math.min(99, Math.floor(100 * r.done / all)) : 0;
    if (down && pc !== down.pc) { down.pc = pc; if (down.say) down.say.textContent = coming(); [].forEach.call(document.querySelectorAll('.sign.coming'), ring);
      var q = Math.floor(pc / 25) * 25; if (q > (down.told || 0)) { down.told = q; S.speak(coming()); } } // Four times is enough to hear.
  }
  function coming() { return 'Getting ' + (down.key === 'link' ? down.title : '\u201c' + down.title + '\u201d') + (down.pc ? ', ' + down.pc + '%' : '\u2026'); }
  function fetchBook(me, e, f) {
    if (down) { me.note = '\u201c' + down.title + '\u201d is still coming. Get this one after it.'; me.draw(); return; }
    var k = key(me, e); delete tries[k]; me.note = ''; begin({ key: k, title: e.title, pc: 0 });
    down.token = ask(function (r) {
      if (r.state === 'progress') { progress(r, f.size); return; }
      end();
      if (r.state === 'got') { e.got = r.id; me.note = '\u201c' + e.title + '\u201d is on this device. You can read it offline.'; onLibrary(); }
      else if (r.code !== 'cancelled') { tries[k] = true; me.note = r.code === 'reading' ? 'The download stopped, because a book was opened.' : r.message; }
      redraw(); if (me.note) S.speak(me.note); // Also when another tab is open.
    }, function (t) { Native.get(me.source, f.h, t); });
    redraw();
  }

  // ---------------------------------------------------------------- book servers
  var servers = new Place('servers', '', function (me) {
    var list = []; try { list = JSON.parse(Native.sources()); } catch (x) {}
    if (!list.length) me.box.appendChild(el('p', 'told', 'Get books from a server at home, such as Calibre-Web, or from one on the web. It connects only when you tap something here.'));
    state(me);
    var rows = el('div', 'rows flat');
    list.forEach(function (s) {
      var b = button('', '', function () { me.source = s.id; me.server = s; me.enter(s.name, function (t) { Native.browse(s.id, '', t); }); }), n = el('span', '', s.name);
      n.appendChild(el('small', '', s.address + (s.kind === 'home' ? ' \u00b7 Not encrypted' : s.login ? ' \u00b7 With login' : ''))); b.appendChild(n);
      var x = button('', 'Remove', function () { me.server = s; askRemove(me); }), row = el('div', 'pair'); x.setAttribute('aria-label', 'Remove ' + s.name); row.appendChild(b); row.appendChild(x); rows.appendChild(row);
    });
    me.box.appendChild(rows); me.box.appendChild(button('all', 'Add a book server', addServer));
  });
  function askRemove(me) {
    var s = me.server;
    S.card({ text: 'Remove \u201c' + s.name + '\u201d? Books you already have stay on this device.', buttons: [
      { label: 'Remove', main: true, go: function () { Native.removeSource(s.id); me.trail = []; me.note = ''; me.draw(); } }, { label: 'Keep' }] });
  }
  var HOME = /^\s*(http:\/\/|(10|192\.168|172\.(1[6-9]|2\d|3[01]))\.)/i; // Only decides whether the login boxes show. Native judges the address.
  function addServer() {
    var t = '', help = 'Address of the server. At home it is a number, like http://192.168.1.20:8083. On the web it starts with https://.', c = S.card({ text: help,
      fields: [{ id: 'address', label: 'Address', type: 'url' }, { id: 'name', label: 'Name (if you like)' }, { id: 'user', label: 'User name (if it needs one)', hidden: true }, { id: 'pass', label: 'Password', type: 'password', hidden: true }],
      buttons: [{ label: 'Add', main: true, go: function (v) {
        if (t) return true; if (!v.address.trim()) { c.say('Type the address first.'); return true; }
        var web = !HOME.test(v.address); c.say('Connecting\u2026 Some servers need half a minute.');
        t = ask(function (r) {
          t = '';
          if (r.state !== 'source') { if (r.code !== 'cancelled') c.say(r.message); else c.say('Not added.'); return; }
          if (c.open()) S.closeCard(); servers.trail = []; servers.note = '\u201c' + r.source.name + '\u201d is added. Tap it to see its books.'; redraw();
        }, function (k) { Native.addSource(v.address, v.name, web ? v.user : '', web ? v.pass : '', k); });
        return true;
      } }, { label: 'Not now' }], closed: function () { if (t) { Native.cancel(t); delete waits[t]; t = ''; } } });
    c.inputs.address.oninput = function () {
      if (!t) c.say(help);
      var hide = !this.value.trim() || HOME.test(this.value); c.inputs.user.parentNode.hidden = c.inputs.pass.parentNode.hidden = hide;
    };
    c.inputs.address.focus();
  }

  // ---------------------------------------------------------------- free books
  var LINKS = [['gutenberg', 'Project Gutenberg'], ['standard', 'Standard Ebooks'], ['archive', 'Internet Archive'], ['manybooks', 'ManyBooks'], ['libby', 'Open Libby']], first = {};
  var free = new Place('free', 'gutenberg', function (me) {
    searchBox(me, first, 'Search Project Gutenberg'); state(me);
    me.box.appendChild(el('p', 'told', 'More than 75,000 free books from Project Gutenberg. Read them here, offline.'));
    var rows = el('div', 'rows flat'); rows.appendChild(el('h2', '', 'Websites, in your browser'));
    rows.appendChild(el('small', 'hint', 'On a book\u2019s page, tap EPUB or EPUB3. Then open the download with ' + document.title + '.'));
    LINKS.forEach(function (l) { rows.appendChild(link(l[0], l[1])); });
    me.box.appendChild(rows);
    me.box.appendChild(el('p', 'told', 'You can also hold the download link, share it, and pick ' + document.title + '. Books lent by a library are often copy-protected, and those open only in the library\u2019s own app.'));
    if (Native.oldWeb()) me.box.appendChild(el('p', 'told', 'On this older Android, the browser may call some of these websites \u201cnot private\u201d and refuse to open them. The search above works all the same.'));
    var terms = el('div', 'rows flat'); terms.appendChild(link('gutenberg-terms', 'Terms of use of Project Gutenberg')); terms.appendChild(row('Licenses', '', S.licenses)); me.box.appendChild(terms);
  });
  function row(text, sign, go) { var b = button('', '', go); b.appendChild(el('span', '', text)); b.appendChild(el('em', '', sign)); return b; }
  function link(name, text) { return row(text, '\u2197', function () { if (!Native.link(name)) S.card({ text: 'This device has no browser to open the website.' }); }); }

  window.onOnlineTab = redraw;
  window.onOnlineBack = function () { return (S.tab() === 'free' ? free : servers).back(); };
  redraw();
})();
