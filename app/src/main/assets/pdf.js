'use strict';
// Shows a PDF. app.js opens, lists and saves it like any book, with one part for each page. Here are the pictures of the pages, and the fingers on them.
// Java draws a picture for /pdf/T/PAGE/WIDE/HIGH/X/Y/W/H/AHEAD: the page as a whole is WIDE x HIGH pixels of the screen, and the picture is the part that shows. So it is never larger than the screen.
(function () {
  var S = window.Shelf, $ = S.$, FOOT = 44, LARGEST = 6, TRIES = 5, TOLD = 'A PDF has fixed pages, so search and text size do not work for it, but two fingers make a page larger.';
  var t = 0, book = '', opening = false, count = 0, wide = 0, high = 0, dpr = 1; // The number of the open PDF for Java, its id, whether onPdf is still to come, its pages, and the room for a page in pixels of the screen.
  // What the person wants to see: zoom is the width of the page in widths of the screen, or 0 for the start view. x and y are the part of the page left of the screen and above it.
  var view = null, laid = null, run = 0, failed = false, slow = 0;
  var sizes = {}, coming = {}, pics = {}, keep = [], shown = null; // keep has the paths of the pictures that are wanted: this one, the next and the one before.

  // ---------------------------------------------------------------- where a page stands
  function measure() { dpr = window.devicePixelRatio || 1; wide = Math.round(window.innerWidth * dpr); high = Math.max(1, Math.round((window.innerHeight - FOOT) * dpr)); }
  function within(n, most) { return Math.max(0, Math.min(most, n)); }
  function lay(v) { // At first the whole page, as large as it fits. In portrait that is the full width for most.
    var s = sizes[v.page], start = Math.min(wide, high * s.w / s.h), most = Math.max(LARGEST * wide, 3 * high * s.w / s.h), all = Math.max(start, Math.min(most, v.zoom * wide));
    var W = Math.max(1, Math.round(all)), H = Math.max(1, Math.round(all * s.h / s.w)), w = Math.min(W, wide), h = Math.min(H, high), x = within(Math.round(v.x * W), W - w), y = within(Math.round(v.y * H), H - h);
    return { page: v.page, wide: W, high: H, x: x, y: y, w: w, h: h, start: start, most: most, left: ((wide - w) >> 1) - x, top: ((high - h) >> 1) - y, path: [v.page, W, H, x, y, w, h].join('/') };
  }
  function after(v, d) { // What a turn shows: first the rest of this page, then the top of the next one, or the end of the one before. Null when there is nothing more.
    if (sizes[v.page] && !failed) { var g = lay(v); if (d > 0 ? g.y + g.h < g.high : g.y > 0) return { page: v.page, zoom: v.zoom, x: v.x, y: Math.max(0, g.y + d * 0.9 * g.h) / g.high }; }
    var p = v.page + d; return p < 0 || p >= count ? null : { page: p, zoom: v.zoom, x: v.x, y: d > 0 ? 0 : 1 };
  }

  // ---------------------------------------------------------------- asking for sizes and pictures
  // What is on its way is not asked for twice. 409 means that Java dropped it for a newer page, but two requests of the same instant can also
  // reach Java in the wrong order. So what is still wanted is asked for again, at most as often as tries says.
  function once(key, path, my, tries, use) {
    var p = coming[key], into = coming;
    if (!p) {
      p = into[key] = fetch('/pdf/' + t + '/' + path).then(function (r) { if (!r.ok) throw r.status; return use(r); });
      var over = function () { if (into[key] === p) delete into[key]; }; p.then(over, over);
    }
    return p.catch(function (e) {
      if (e !== 409 || my !== run || !tries) throw e;
      return new Promise(function (go) { setTimeout(go, 50); }).then(function () { if (my !== run) throw 409; return once(key, path, my, tries - 1, use); });
    });
  }
  function size(page, my, tries) {
    var into = sizes; if (into[page]) return Promise.resolve();
    // It waits behind a page that hangs, for up to 15 seconds. Only a picture that is wanted now ends that one, so the smallest there is is asked for.
    if (tries) setTimeout(function () { if (my === run && !into[page]) fetch('/pdf/' + t + '/' + page + '/1/1/0/0/1/1/0').catch(function () {}); }, 500);
    return once(page + '/size', page + '/size', my, tries, function (r) { return r.json().then(function (s) { if (!(s.w > 0 && s.h > 0)) throw 422; into[page] = s; }); });
  }
  function picture(g, ahead, my) {
    var into = pics; if (into[g.path]) return Promise.resolve(into[g.path]);
    return once(g.path, g.path + '/' + ahead, my, ahead ? 0 : TRIES, function (r) { return r.arrayBuffer().then(function (b) {
      if (into !== pics || keep.indexOf(g.path) < 0) { drop(b); throw 409; } // Nobody waits for it any more.
      if (b.byteLength !== g.w * g.h * 4) throw 502;
      var c = S.el('canvas'); c.width = g.w; c.height = g.h; c.getContext('2d', { alpha: false }).putImageData(new ImageData(new Uint8ClampedArray(b), g.w, g.h), 0, 0); drop(b);
      var p = into[g.path] = { g: g, c: c, dark: false }; night(p); return p;
    }); });
  }
  function night(p) { // The difference to white is the opposite color, and doing it twice takes it back.
    var on = document.documentElement.className === 'night'; if (p.dark === on) return; p.dark = on;
    var x = p.c.getContext('2d'); x.globalCompositeOperation = 'difference'; x.fillStyle = '#fff'; x.fillRect(0, 0, p.g.w, p.g.h);
  }
  // Old WebViews keep what fetch brought for long, and the app grew to 350 MB on Android 6. What is sent away to nobody is gone at once.
  function drop(b) { var c = new MessageChannel(); c.port1.postMessage(b, [b]); c.port1.close(); c.port2.close(); }
  // A picture is up to 4 MB, and old tablets have little memory. So it is given back at once, not when the browser finds the time.
  function free(p) { p.c.width = p.c.height = 0; }
  function tidy() { Object.keys(pics).forEach(function (k) { if (keep.indexOf(k) >= 0) return; if (pics[k] !== shown) free(pics[k]); delete pics[k]; }); }

  function want(g) { // Keeps the picture g of this page, if there can be one, and those of the next turns. All others go.
    keep = g ? [g.path] : []; [1, -1].forEach(function (d) { var v = after(view, d); if (v && sizes[v.page]) keep.push(lay(v).path); }); tidy();
  }

  // ---------------------------------------------------------------- showing
  // The paper is as large as the page, and the picture lies on it where it belongs, also while it is one of another size.
  // Both are laid out in whole pixels of the screen and then made smaller together. Parts of a CSS pixel would be rounded, and the letters would blur.
  function hold(g) { $('paper').style.transform = 'translate3d(' + g.left / dpr + 'px,' + g.top / dpr + 'px,0) scale(' + g.wide / laid.wide / dpr + ')'; }
  function place() {
    var s = $('paper').style; s.width = laid.wide + 'px'; s.height = laid.high + 'px'; hold(hand ? lay(view) : laid); $('paper').hidden = false;
    if (!shown) return; var g = shown.g, k = laid.wide / g.wide, c = shown.c.style; c.left = g.x * k + 'px'; c.top = g.y * k + 'px'; c.transform = k === 1 ? '' : 'scale(' + k + ')';
  }
  function put(p) {
    var old = shown; if (old === p) return; shown = p;
    if (old) { $('paper').removeChild(old.c); if (pics[old.g.path] !== old) free(old); }
    if (p) { night(p); $('paper').appendChild(p.c); place(); }
  }
  function say(text, again) { $('pdfsays').hidden = !text; $('pdfsays').firstElementChild.textContent = text; $('pdfagain').hidden = !again; if (again) S.speak(text); }
  function draw() {
    var my = ++run, page = view.page; failed = false; say(''); clearTimeout(slow);
    if (shown && shown.g.page !== page) put(null); // Never a picture under the number of another page.
    if (!sizes[page]) $('paper').hidden = true;
    if (opening) { say('Opening\u2026'); return; } // onPdf draws it.
    slow = setTimeout(function () { if (!shown) say('Drawing this page\u2026'); }, 800);
    size(page, my, TRIES).then(function () {
      if (my !== run) return;
      laid = lay(view); knob(); want(laid); place();
      return picture(laid, 0, my).then(function (p) { if (my !== run) return; clearTimeout(slow); say(''); put(p); S.pdfShown(); });
    }).catch(function (e) {
      if (my !== run) return;
      if (typeof e !== 'number') console.log('pdf failed ' + e);
      clearTimeout(slow); failed = true; want(sizes[page] ? lay(view) : null);
      say('Page ' + (page + 1) + (e === 422 ? ' is damaged and cannot be shown.' : e === 504 ? ' took too long to draw.' : ' could not be drawn this time.') + ' You can turn the page to carry on.', true);
    }).then(function () { return ahead(1, my); }).then(function () { return ahead(-1, my); });
  }
  function ahead(d, my) { // What goes wrong here is said when the person gets there.
    var v = my === run && after(view, d); if (!v) return;
    return size(v.page, my, 0).then(function () { if (my !== run) return; var g = lay(v); keep.push(g.path); return picture(g, 1, my); }).catch(function () {});
  }
  function names() { var n = 'Page ' + (view.page + 1) + ' of ' + count; $('pages').setAttribute('aria-label', 'Picture of page ' + (view.page + 1) + ' of ' + count); $('seek').setAttribute('aria-valuetext', n); }

  // ---------------------------------------------------------------- opening and closing
  function dress(on) { // What needs text is hidden in app.css, by this class.
    $('reader').className = on ? 'pdf' : ''; $('contents').setAttribute('aria-label', on ? 'Bookmarks' : 'Contents, bookmarks and highlights');
    $('toc').querySelector('h1').textContent = on ? 'Bookmarks' : 'Contents'; $('closetoc').setAttribute('aria-label', on ? 'Close bookmarks' : 'Close contents');
    $('size').setAttribute('aria-label', on ? 'Zoom' : 'Text size'); $('size').removeAttribute('aria-valuetext');
    [['smaller', 'Smaller', '\u2212', 'A'], ['larger', 'Larger', '+', 'A']].forEach(function (b) { $(b[0]).setAttribute('aria-label', b[1] + (on ? ' page' : ' text')); $(b[0]).textContent = on ? b[2] : b[3]; });
    $('seek').max = on ? 0 : 1000; $('seek').removeAttribute('aria-valuetext');
  }
  function forget() {
    run++; t = count = 0; opening = false; clearTimeout(slow); clearTimeout(tapped); tapped = 0; put(null); keep = []; tidy(); sizes = {}; coming = {}; pics = {}; view = laid = hand = null; failed = false;
    $('paper').hidden = true; $('pages').removeAttribute('aria-label'); say('');
  }
  window.onPdf = function (e) { // The answer to Native.openPdf. One that comes after the PDF was closed has an old number.
    if (!opening || e.t !== t) return; opening = false;
    if (e.fail) { S.pdfFailed(e.fail); return; }
    if (count) return draw(); // It was opened again.
    count = e.pages; say(''); measure(); $('seek').max = count - 1; view = { page: 0, zoom: 0, x: 0, y: 0 }; S.pdfPages(count);
    if (!S.get('pdftold', false)) { S.put('pdftold', true); S.card({ text: TOLD }); }
  };
  // Java remembers a page that hung, and does not try it again. So Try again opens the PDF again, in a new process. The place, the zoom and the pictures stay.
  function again() { t = Native.openPdf(book); coming = {}; opening = true; if (!t) return S.pdfFailed('stopped'); draw(); }
  function show(page, last) { hand = null; view = { page: page, zoom: view.zoom, x: view.x, y: last ? 1 : 0 }; names(); draw(); }
  function turn(d) {
    var v = count && after(view, d); if (!v) return; hand = null;
    if (v.page === view.page) { view = v; draw(); } else S.show(v.page, { last: d < 0 });
  }
  window.Pdf = {
    open: function (id) { var n = Native.openPdf(id); if (!n) return false; forget(); t = n; book = id; opening = true; dress(true); $('where').textContent = $('pct2').textContent = ''; say('Opening\u2026'); return true; },
    close: function () { forget(); dress(false); },
    show: show, turn: turn, zoom: zoom, knob: knob,
    paint: function () { if (shown) night(shown); }, // Day or night has changed. The other pictures follow when they are shown.
    fit: function () { if (!count) return; var w = wide, h = high, r = dpr; measure(); if (w !== wide || h !== high || r !== dpr) { hand = null; draw(); } }
  };
  $('seek').addEventListener('input', function () { if (!count) return; var n = 'Page ' + (+this.value + 1) + ' of ' + count; $('where').textContent = n; this.setAttribute('aria-valuetext', n); });

  // The slider for the text size, 15 to 27, sets the zoom here: from the start view to the largest that two fingers can make. The middle of the screen stays where it is.
  function zoom(n) {
    if (!view || !sizes[view.page]) return; var g = lay(view), W = g.start * Math.pow(g.most / g.start, (n - 15) / 12), k = W / g.wide; hand = null;
    view = { page: view.page, zoom: n > 15 ? W / wide : 0, x: ((wide / 2 - g.left) * k - wide / 2) / W, y: ((high / 2 - g.top) * k - high / 2) / (g.high * k) };
    g = lay(view); view.x = g.x / g.wide; view.y = g.y / g.high; draw();
  }
  function knob() {
    var g = view && sizes[view.page] && lay(view), k = g ? Math.max(1, g.wide / g.start) : 1;
    $('size').value = 15 + (g ? Math.round(12 * Math.log(k) / Math.log(g.most / g.start)) : 0); $('size').setAttribute('aria-valuetext', Math.round(k * 100) + '%');
  }

  // ---------------------------------------------------------------- fingers
  // Two fingers zoom, one moves a page that is larger than the screen. Meanwhile only the picture that is there is moved, and the sharp one is asked for when the fingers are gone.
  // A quick swipe turns, when the page cannot go further to that side.
  var hand = null, movedAt = 0, tapped = 0;
  function middle(f) { var two = f.length > 1, a = f[0], b = two ? f[1] : a; return { two: two, x: (a.clientX + b.clientX) / 2, y: (a.clientY + b.clientY) / 2, far: Math.max(1, Math.sqrt(Math.pow(a.clientX - b.clientX, 2) + Math.pow(a.clientY - b.clientY, 2))) }; }
  function begin(e) { // Also when one of the fingers is lifted or another comes, so that the page does not jump.
    if (!count) return; var h = middle(e.touches), old = e.type === 'touchstart' && e.touches.length === 1 ? null : hand;
    h.many = h.two || !!old && old.many; h.moved = !!old && old.moved; h.from = old ? old.from : view; h.since = old ? old.since : Date.now(); h.at = sizes[view.page] && laid && laid.page === view.page ? lay(view) : null; hand = h;
  }
  function move(e) {
    var h = hand, n = middle(e.touches), at = h && h.at; if (!at || n.two !== h.two) return;
    if (!h.moved && !h.two && Math.abs(n.x - h.x) < 10 && Math.abs(n.y - h.y) < 10) return;
    if (!h.moved) { h.moved = true; S.chrome(false); }
    var W = h.two ? Math.max(at.start, Math.min(at.most, at.wide * n.far / h.far)) : at.wide, k = W / at.wide;
    view = { page: view.page, zoom: h.two ? W / wide : view.zoom, x: ((h.x * dpr - at.left) * k - n.x * dpr) / W, y: ((h.y * dpr - at.top) * k - n.y * dpr) / (at.high * k) };
    hold(lay(view));
  }
  function end(e) {
    if (!hand) return; if (e.touches.length) return begin(e);
    var h = hand, f = e.changedTouches[0], dx = f.clientX - h.x, dy = f.clientY - h.y; hand = null;
    if (!h.many && e.type === 'touchend' && Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy) * 1.5 && Date.now() - h.since < 900 && (!h.at || lay(view).x === h.at.x)) {
      movedAt = Date.now(); view = h.from; if (h.at) place(); S.chrome(false); turn(dx < 0 ? 1 : -1); return;
    }
    if (!h.moved) return;
    var g = lay(view); movedAt = Date.now(); view = { page: view.page, zoom: g.wide <= g.start * 1.03 ? 0 : view.zoom, x: g.x / g.wide, y: g.y / g.high }; draw();
  }
  var box = $('pdf'), quiet = { passive: true };
  box.addEventListener('touchstart', begin, quiet); box.addEventListener('touchmove', move, quiet); box.addEventListener('touchend', end, quiet); box.addEventListener('touchcancel', end, quiet);
  $('pdfagain').onclick = function (e) { e.stopPropagation(); again(); };
  // The sides turn at once, so that quick taps turn quickly. In the middle of a zoomed page a tap waits for a second one, which goes back to the start view.
  box.onclick = function (e) {
    if (Date.now() - movedAt < 50) return; if (!$('sheet').hidden) return S.chrome(false);
    var x = e.clientX / window.innerWidth; if (x < 0.28) return turn(-1); if (x > 0.72) return turn(1);
    if (!view || !view.zoom) return S.chrome(true);
    if (tapped) { clearTimeout(tapped); tapped = 0; view = { page: view.page, zoom: 0, x: 0, y: 0 }; draw(); } else tapped = setTimeout(function () { tapped = 0; S.chrome(true); }, 300);
  };
})();
