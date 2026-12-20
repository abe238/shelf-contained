// Run: node app/src/test/js/pdf.test.js [folder for pictures]
// Opens the real page in headless Chrome and reads PDFs in it. Native and the answers to /pdf/ are stand-ins, and every request must keep to what Java allows.
// Needs Google Chrome and Node 22 or later. Writes only to a temporary folder and the folder you name. Makes no sound and cannot reach the internet.
const fs = require('fs'), os = require('os'), path = require('path'), { spawn } = require('child_process');
const CHROME = process.env.CHROME || (process.platform === 'darwin' ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' : 'google-chrome');
const APP = path.join(__dirname, '../../main/assets'), SHOTS = process.argv[2], Backup = require(path.join(APP, 'backup.js'));
const TYPES = { html: 'text/html', js: 'application/javascript', css: 'text/css', woff2: 'font/woff2' };
let failed = 0, done = 0;
const is = (ok, what) => { done++; if (!ok) { failed++; console.error('FAIL ' + what); } };
const same = (a, b, what) => is(JSON.stringify(a) === JSON.stringify(b), what + ': ' + JSON.stringify(a) + ' is not ' + JSON.stringify(b));
const nap = ms => new Promise(r => setTimeout(r, ms));

// Stands in for Bridge.java. Storage is localStorage, so a reload is a restart of the app.
function standIn() {
  const T = window.T = { calls: [], t: 100, books: [{ id: 'aaaa000000000001', title: 'Tide Tables', author: 'Nora Lind', cover: false, size: 1e6, added: 1001, kind: 'pdf' }, { id: 'aaaa000000000002', title: 'The Salt Road', author: 'Ines Calder', cover: false, size: 1e6, added: 1000 }] };
  const N = { load: k => localStorage['s:' + k] || '', store: (k, v) => { localStorage['s:' + k] = v; }, room: () => -1, version: () => '1', offline: () => false, library: () => JSON.stringify({ books: T.books, busy: false }),
    openPdf: () => { if (localStorage.pdf === 'never') return 0; const t = ++T.t; if (localStorage.pdf) setTimeout(() => onPdf(Object.assign({ t }, JSON.parse(localStorage.pdf))), 20); return t; },
    speakStart: () => 1, voiceTip: () => true, google: () => JSON.stringify({ on: false, key: false, used: 0, limit: 1, max: 1, size: 0, app: 'x', cert: 'x' }), googleUsed: () => 0,
    open: () => JSON.stringify({ spine: [{ p: 'a.html', n: 5000 }, { p: 'b.html', n: 5000 }], toc: [{ t: 'One', p: 'a.html', f: '', d: 0 }, { t: 'Two', p: 'b.html', f: '', d: 0 }], lang: 'en' }) };
  window.Native = new Proxy(N, { get: (t, k) => (...a) => { if (k !== 'load') T.calls.push([k, ...a]); return t[k] ? t[k](...a) : undefined; } });
}

// One picture. 'code' has the page in red, the place across in green and the place down in blue. 'text' looks like a printed page. 'fine' has lines of one pixel.
const red = page => page * 37 % 256;
function paint(look, page, wide, high, x, y, w, h) {
  const b = Buffer.alloc(w * h * 4, 255);
  const digits = { 0: 75557, 1: 26227, 2: 71747, 3: 71717, 4: 55711, 5: 74717, 6: 74757, 7: 71111, 8: 75757, 9: 75717 }, word = String(page + 1);
  for (let j = 0, i = 0; j < h; j++) for (let k = 0; k < w; k++, i += 4) {
    const u = (x + k + .5) / wide, v = (y + j + .5) / high;
    if (look === 'code') { b[i] = red(page); b[i + 1] = u * 255; b[i + 2] = v * 255; continue; }
    if (look === 'fine') { if ((x + k + y + j) % 2) b[i] = b[i + 1] = b[i + 2] = 0; continue; }
    const line = Math.floor(v * 50), part = v * 50 - line, at = Math.floor((u - .12) * 60), c = Math.floor((u - .4) * 40), r = Math.floor((v - .03) * 40);
    let ink = line > 8 && line < 46 && line % 13 !== 8 && part > .3 && part < .7 && u > .12 && u < (line % 13 === 7 ? .55 : .88) && (at * 7 + line * 11) % 9 > 0;
    if (r >= 0 && r < 5 && c >= 0 && c % 4 < 3 && c >> 2 < word.length) ink = !!(+String(digits[word[c >> 2]]).padStart(5, '0')[r] & 4 >> c % 4);
    if (ink) b[i] = b[i + 1] = b[i + 2] = 30;
  }
  return b;
}

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pdf-check-'));
  const chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', '--user-data-dir=' + dir, '--no-first-run', '--disable-gpu', '--mute-audio', '--force-color-profile=srgb', '--disable-background-networking', '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  const quit = setTimeout(() => { console.error('FAIL took longer than 120 s'); chrome.kill(); process.exit(1); }, 120000);
  try {
    const port = await new Promise((ok, no) => { let t = ''; chrome.stderr.on('data', d => { t += d; const m = /ws:\/\/127\.0\.0\.1:(\d+)/.exec(t); if (m) ok(m[1]); }); chrome.on('exit', () => no(new Error('Chrome closed: ' + t))); });
    const tab = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(x => x.type === 'page');
    const ws = new WebSocket(tab.webSocketDebuggerUrl); await new Promise(r => { ws.onopen = r; });
    let n = 0, now = 0, screen = 0; const waiting = {}, errors = [], broke = [];
    // The PDF that is open. wait(page, ahead) is how long a picture takes, bad has a status for a page, and late keeps answers that nobody needs any more.
    let doc; const pdf = more => { doc = Object.assign({ pages: 5, size: () => [595, 842], look: 'code', wait: () => 5, bad: {}, late: false, asked: [], open: [], codes: [] }, more); };
    const cdp = (method, params = {}) => new Promise((ok, no) => { waiting[++n] = { ok, no }; ws.send(JSON.stringify({ id: n, method, params })); });
    async function pages(u) { // What MainActivity does with /pdf/...
      const p = u.pathname.split('/').slice(2).map(s => s === 'size' ? s : +s), [t, page] = p, size = p[2] === 'size';
      if (t < now) return { code: 409 }; if (t > now) { now = t; doc.bad = {}; } // Opened again, so a page that hung gets another chance.
     
      if (!(page >= 0 && page < doc.pages) || !(size && p.length === 3 || p.length === 9 && p.every(Number.isInteger))) { broke.push(u.pathname); return { code: 400 }; }
      if (size) { while (doc.stuck) await nap(10); await nap(doc.slowSize || 1); return doc.badSize && doc.badSize[page] ? { code: doc.badSize[page] } : { code: 200, body: Buffer.from(JSON.stringify({ w: doc.size(page)[0], h: doc.size(page)[1] })) }; }
      const [, , wide, high, x, y, w, h, ahead] = p, job = { dropped: false };
      if (x < 0 || y < 0 || w < 1 || h < 1 || x + w > wide || y + h > high || w * h > screen || (ahead !== 0 && ahead !== 1)) { broke.push(u.pathname); return { code: 400 }; }
      doc.asked.push({ page, wide, high, x, y, w, h, ahead }); if (ahead && doc.full) return { code: 409 }; if (!ahead && !doc.late) doc.open.forEach(j => { j.dropped = true; });
      if (page === doc.hang) { doc.stuck = true; doc.open.push(job); while (!job.dropped) await nap(10); await nap(200); doc.stuck = false; doc.open.splice(doc.open.indexOf(job), 1); return { code: 409 }; }
      doc.open.push(job); for (let ms = doc.wait(page, ahead); ms > 0 && !job.dropped; ms -= 10) await nap(Math.min(ms, 10)); doc.open.splice(doc.open.indexOf(job), 1);
      const code = job.dropped || !ahead && doc.shut && doc.shut-- ? 409 : doc.bad[page] || 200; return { code, body: code === 200 ? paint(doc.look, page, wide, high, x, y, w, h) : undefined };
    }
    ws.onmessage = async e => {
      const m = JSON.parse(e.data);
      if (m.id) { const w = waiting[m.id]; delete waiting[m.id]; return m.error ? w.no(new Error(m.error.message)) : w.ok(m.result); }
      if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
      if (m.method === 'Runtime.consoleAPICalled') { const t = m.params.args.map(a => a.value || a.description).join(' '); if (/fail|error/i.test(t)) errors.push(t); }
      if (m.method === 'Fetch.requestPaused') {
        const u = new URL(m.params.request.url), f = path.join(APP, u.pathname.slice(5)); let code = 404, body = Buffer.alloc(0), type = 'text/plain';
        if (u.pathname.startsWith('/app/') && fs.existsSync(f)) { code = 200; body = fs.readFileSync(f); type = TYPES[f.split('.').pop()] || type; }
        if (u.pathname.startsWith('/book/')) { code = 200; body = Buffer.from('<html><body>' + Array.from({ length: 40 }, (_, i) => `<p>Paragraph ${i}. The tide came in slowly and the harbor lights answered one another across long distances.</p>`).join('') + '</body></html>'); }
        if (u.pathname.startsWith('/pdf/')) { const a = await pages(u); code = a.code; body = a.body || body; type = 'application/octet-stream'; doc.codes.push(code); }
        cdp('Fetch.fulfillRequest', { requestId: m.params.requestId, responseCode: code, responseHeaders: [{ name: 'Content-Type', value: type }, { name: 'Cache-Control', value: 'no-store' }], body: body.toString('base64') }).catch(x => { if (!/Invalid InterceptionId/.test(x.message)) errors.push('the stand-in: ' + x.message); });
      }
    };
    const js = async s => { const r = await cdp('Runtime.evaluate', { expression: s, awaitPromise: true, returnByValue: true }); if (r.exceptionDetails) throw new Error(s + '\n' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text)); return r.result.value; };
    const until = async (s, what) => { for (let i = 0; i < 150; i++) { if (await js(s)) return; await nap(20); } is(false, 'waited for ' + (what || s)); };
    const id = s => `document.getElementById('${s}')`, text = s => js(`${id(s)}.innerText`);
    const at = async (x, y, times = 1) => { for (let i = 0; i < times; i++) for (const type of ['mousePressed', 'mouseReleased']) await cdp('Input.dispatchMouseEvent', { type, x, y, button: 'left', clickCount: 1 }); await nap(30); };
    const tap = async s => { const p = await js(`(() => { const e = ${s}; if (!e) return null; e.scrollIntoView({ block: 'nearest' }); const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; })()`); if (!p) return is(false, 'nothing to tap: ' + s); await at(...p); };
    const button = t => `[...document.querySelectorAll('#card button, #list button')].find(b => b.textContent.startsWith('${t}'))`;
    const key = async (name, code) => { for (const type of ['keyDown', 'keyUp']) await cdp('Input.dispatchKeyEvent', { type, key: name, code: name, windowsVirtualKeyCode: code }); await nap(30); };
    const touch = (type, pts) => cdp('Input.dispatchTouchEvent', { type, touchPoints: pts.map(([x, y], i) => ({ x, y, id: i })) });
    // Fingers go from one list of points to another in a few steps. With stay they are not lifted.
    const drag = async (from, to, stay) => { await touch('touchStart', from); for (let i = 1; i <= 6; i++) { await touch('touchMove', from.map((p, k) => [p[0] + (to[k][0] - p[0]) * i / 6, p[1] + (to[k][1] - p[1]) * i / 6])); await nap(12); } if (!stay) await touch('touchEnd', []); await nap(30); };
    const png = async clip => (await cdp('Page.captureScreenshot', clip ? { clip: Object.assign({ scale: 1 }, clip) } : {})).data;
    const shot = async name => { if (!SHOTS) return; await js('document.fonts.ready.then(() => 1)'); await nap(100); fs.mkdirSync(SHOTS, { recursive: true }); fs.writeFileSync(path.join(SHOTS, name + '.png'), Buffer.from(await png(), 'base64')); };
    // The color that is really on the screen, so also after the night filter. With w it gives a row of w pixels, and with the scale of the screen those are its own.
    const pixels = async (x, y, w = 1, scale) => js(`(async () => { const i = new Image(); i.src = 'data:image/png;base64,${await png(scale ? null : { x, y, width: w, height: 1 })}'; await i.decode(); const c = document.createElement('canvas'); c.width = ${w}; c.height = 1; const g = c.getContext('2d'); g.drawImage(i, ${scale ? -Math.round(x * scale) : 0}, ${scale ? -Math.round(y * scale) : 0}); const d = g.getImageData(0, 0, ${w}, 1).data; return Array.from({ length: ${w} }, (_, k) => [d[k * 4], d[k * 4 + 1], d[k * 4 + 2]]); })()`);
    const near = (a, b, by = 2) => a.every((v, i) => b[i] == null || Math.abs(v - b[i]) <= by);
    const color = async (x, y, want, what) => { const [c] = await pixels(x, y); is(near(c, want), `${what}: the color is ${c} and not ${want}`); };
    const size = async (width, height, scale = 1) => { screen = width * height * scale * scale; await cdp('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: scale, mobile: true }); await nap(150); };
    const load = async () => { await cdp('Page.navigate', { url: 'https://reader.local/app/index.html' }); await until(`document.readyState === 'complete' && !!window.state && !!window.Pdf`, 'the page'); };
    const st = () => js('state()').then(JSON.parse), page = async () => (await st()).chap, last = () => { const l = doc.asked.filter(a => !a.ahead); return l[l.length - 1]; };
    const still = async () => { await until(`document.querySelectorAll('#paper canvas').length === 1 && ${id('pdfsays')}.hidden`, 'the picture'); let k; do { k = doc.codes.length; await nap(60); } while (k !== doc.codes.length || doc.open.length); };
    const open = async (more, keepIt) => { pdf(more); if (!keepIt) await js(`localStorage.removeItem('s:places')`); await js(`localStorage.pdf = JSON.stringify({ pages: ${doc.pages} })`); await load(); now = 101; await js(`Shelf.openBook(T.books[0])`); await until('JSON.parse(state()).chap >= 0', 'the PDF'); };
    const place = () => js(`JSON.parse(localStorage['s:places'])['aaaa000000000001']`), out = () => js('while (back()); 1'), hidden = s => js(`!${id(s)}.offsetParent`);

    await cdp('Page.enable'); await cdp('Runtime.enable'); await cdp('Fetch.enable', { patterns: [{ urlPattern: '*' }] });
    await cdp('Page.addScriptToEvaluateOnNewDocument', { source: '(' + standIn + ')()' });
    await size(360, 640); pdf(); await load();

    // ---- opening, and what is said once
    await open(); is((await text('card')).startsWith('A PDF has fixed pages, so search and text size do not work for it'), 'the first PDF says what a PDF is'); await js('back()'); await still();
    same(await js(`T.calls.filter(c => /^(open|openPdf)$/.test(c[0]))`), [['openPdf', 'aaaa000000000001']], 'it is opened as a PDF and never as a book');
    same(doc.asked, [{ page: 0, wide: 360, high: 509, x: 0, y: 0, w: 360, h: 509, ahead: 0 }, { page: 1, wide: 360, high: 509, x: 0, y: 0, w: 360, h: 509, ahead: 1 }], 'the first page in full width, then the next one ahead');
    same([await text('left'), await text('pct')], ['Page 1 of 5', '0%'], 'the page number and the percentage'); await color(180, 300, [red(0)], 'the first page is on the screen');
    same(await js(`${id('pages')}.getAttribute('aria-label')`), 'Picture of page 1 of 5', 'a name for TalkBack');

    // ---- turning
    doc.asked = []; await at(330, 300); await still(); same(await page(), 1, 'a tap on the right turns'); await color(180, 300, [red(1)], 'to the second page'); same(doc.asked.map(a => [a.page, a.ahead]), [[2, 1]], 'it was ready, and only the next one is asked for. The one before is still there');
    await at(330, 300); await still(); same(doc.asked.map(a => [a.page, a.ahead]), [[2, 1], [3, 1]], 'and so on'); same(await js(`document.querySelectorAll('canvas').length`), 1, 'one picture is in the page');
    await at(30, 300); await still(); same(await page(), 1, 'a tap on the left turns back'); await color(180, 300, [red(1)], 'and shows it'); same(doc.asked.slice(2).map(a => [a.page, a.ahead]), [[0, 1]], 'and then draws the one before ahead');
    await drag([[300, 300]], [[120, 310]]); await still(); same(await page(), 2, 'a swipe turns'); await drag([[120, 300]], [[300, 310]]); await still(); same(await page(), 1, 'and back'); await drag([[180, 400]], [[185, 200]]); same(await page(), 1, 'up and down does nothing');
    await key('ArrowRight', 39); same(await page(), 2, 'a key turns'); await key('PageUp', 33); same(await page(), 1, 'and back'); await key(' ', 32); same(await page(), 2, 'and the space bar'); await still();
    await at(180, 300); is(!(await hidden('sheet')), 'the middle shows the controls'); same([await text('where'), await text('pct2')], ['Page 3 of 5', '50%'], 'with the page');
    same(await Promise.all(['seekword', 'fonts', 'view', 'c'].map(hidden)), Array(4).fill(true), 'what needs text is hidden'); same(await Promise.all(['size', 'smaller', 'larger', 'contents', 'mark', 'themes', 'stayon', 'bright', 'warm', 'seek', 'prev', 'next'].map(hidden)), Array(12).fill(false), 'and the rest is there');
    same(await js(`[...document.querySelectorAll('#reader button, #reader input')].filter(e => e.offsetParent && !(e.getAttribute('aria-label') || e.textContent.trim() || (e.closest('label') && e.closest('label').textContent.trim()))).map(e => e.outerHTML)`), [], 'everything has a name');
    await tap(id('next')); same(await page(), 3, 'Next page'); await tap(id('prev')); same(await page(), 2, 'Previous page'); await nap(600); same(await text('said'), 'Page 3, 50% of the book', 'and TalkBack hears it');
    same(await js(`[seek.max, seek.value, seek.getAttribute('aria-valuetext')]`), ['4', '2', 'Page 3 of 5'], 'the slider counts pages'); await js(`seek.value = 4; seek.dispatchEvent(new Event('input'))`); same([await text('where'), await page()], ['Page 5 of 5', 2], 'while it is moved it says where that is'); await js(`seek.onchange()`); await still(); same([await page(), await text('pct')], [4, '100%'], 'the slider goes to the last page'); await color(180, 100, [red(4)], 'and shows it');
    await js('back()'); await at(330, 300); same(await page(), 4, 'nothing comes after the last page'); same(await js('T.calls.filter(c => c[0] === "awake").pop()[1]'), true, 'the screen stays on');

    // ---- the place, and a restart
    await js(`seek.value = 3; seek.onchange()`); await nap(800); let p = await place(); same([p.s, p.o, p.k, p.p, p.done, p.hl, p.marks], [3, 0, -1, .75, false, [], []], 'the place is stored after a moment');
    await open({}, true); await still(); same(await page(), 3, 'after a restart the PDF is at its page'); await color(180, 300, [red(3)], 'and shows it'); is(await js(`${id('card')}.hidden`), 'what a PDF is was said only once');
    await js(`${id('mark')}.onclick()`); same(await js(`${id('mark')}.className`), 'on', 'a bookmark'); await js(`seek.value = 0; seek.onchange()`); same(await js(`${id('mark')}.className`), '', 'is on its page only');
    await js(`${id('contents')}.onclick()`); same((await text('list')).split(/\n+/), ['Bookmarks', 'Page 4', '75%'], 'the list has it'); same(await js(`[${id('toc')}.querySelector('h1').textContent, contents.getAttribute('aria-label'), closetoc.getAttribute('aria-label')]`), ['Bookmarks', 'Bookmarks', 'Close bookmarks'], 'and is called Bookmarks'); await shot('bookmarks'); await tap(button('Page 4')); await still(); same(await page(), 3, 'a tap goes there');
    await js(`seek.value = 4; seek.onchange()`); await still(); await out(); p = await place(); same([p.s, p.p, p.done, p.marks], [4, 1, true, [{ s: 3, o: 0, k: -1, p: .75, t: 'Page 4' }]], 'the last page finishes it'); is((await text('grid')).includes('Finished'), 'and the shelf says so');
    const all = await js(`JSON.parse(localStorage['s:places'])`), kept = Backup.places(all); same([kept.dropped, kept.value.aaaa000000000001.s, kept.value.aaaa000000000001.p, kept.value.aaaa000000000001.done, kept.value.aaaa000000000001.marks], [false, 4, 1, true, p.marks], 'the checks of the backup keep the last page and the bookmark');
    await js(`Native.store('favs', '[]')`); is(!(await js(`Shelf.$('reader').offsetParent`)), 'the shelf is back');

    // ---- a book after a PDF is what it always was
    await js(`Shelf.openBook(T.books[1])`); await until('!JSON.parse(state()).busy && JSON.parse(state()).pages > 1', 'the book'); await at(330, 300); await nap(50); same([(await st()).page, (await st()).chap], [1, 0], 'a book turns'); await at(180, 300);
    same(await Promise.all(['seekword', 'size', 'fonts', 'pdf'].map(hidden)), [false, false, false, true], 'with all its controls'); same(await js(`[seek.max, contents.getAttribute('aria-label'), ${id('toc')}.querySelector('h1').textContent, where.textContent, seek.getAttribute('aria-valuetext')]`), ['1000', 'Contents, bookmarks and highlights', 'Contents', 'One', null], 'and names'); await out();

    // ---- nothing is read aloud from a PDF, and a reading ends when one opens
    pdf(); await js(`localStorage.pdf = '{"pages":5}'; Shelf.openBook(T.books[1])`); await until('!JSON.parse(state()).busy', 'the book'); await at(180, 300); await tap(id('listen')); await js(`onSpeech({ s: 1, ready: true, max: 400, voice: 'x' })`); same(await js(`[listen.getAttribute('aria-pressed'), voices.hidden, T.calls.some(c => c[0] === 'speakSay')]`), ['true', false, true], 'a book is read aloud');
    await js(`T.calls = []; onAdded({ ok: [T.books[0].id], bad: [], show: true, open: true })`); await still(); same(await js(`[T.calls.map(c => c[0]).filter(c => /^(speakStop|openPdf)$/.test(c)), listen.getAttribute('aria-pressed')]`), [['speakStop', 'openPdf'], 'false'], 'it ends when a PDF opens'); await at(180, 300); is(!(await hidden('sheet')), 'the controls show'); same([await hidden('listen'), await hidden('voices'), await js('Shelf.read.now()')], [true, true, null], 'without Play and Voices'); await out();

    // ---- one page
    await open({ pages: 1 }); await still(); await out(); p = await place(); same([p.s, p.p, p.done], [0, 1, true], 'one page is 100%'); same(Backup.places({ aaaa000000000001: p }).dropped, false, 'and can be stored');
    await open({ pages: 3 }); await still(); await out(); p = await place(); same([p.s, p.p, p.done], [0, 0, false], 'the first of three is 0%'); same(Backup.places({ aaaa000000000001: p }).dropped, false, 'and can be stored');

    // ---- slow answers
    await open({ pages: 9, late: true, wait: pg => [5, 400, 250, 120][pg] || 5 }); await until(`document.querySelectorAll('#paper canvas').length === 1`); await at(330, 300, 3); same([await page(), await text('left')], [3, 'Page 4 of 9'], 'three quick turns');
    const c0 = (await pixels(180, 300))[0]; is(near(c0, [255, 255, 255]) || near(c0, [red(3)]), 'nothing of another page shows meanwhile'); await until(`document.querySelectorAll('#paper canvas').length === 1`); for (let i = 0; i < 6; i++) { await color(180, 300, [red(3)], 'late pictures do not take its place'); await nap(90); } await still();
    await open({ pages: 9, wait: () => 120 }); for (let i = 0; i < 3; i++) await at(330, 300); await still(); same(await page(), 3, 'also when Java drops the older ones'); await color(180, 300, [red(3)], 'and the page comes'); is(doc.codes.includes(409), 'which it did');
    await at(330, 300); await still(); doc.wait = () => 200; doc.asked = []; await at(330, 300, 2); await at(30, 300); await still(); same(await page(), 5, 'forward and back while it is slow'); await color(180, 300, [red(5)], 'shows the right page');
    doc.wait = () => 1500; await js(`seek.value = 0; seek.onchange()`); await until(`!${id('pdfsays')}.hidden`); same(await text('pdfsays'), 'Drawing this page\u2026', 'a slow page says so'); await shot('slow'); await still(); await color(180, 300, [red(0)], 'and comes'); await out();

    // ---- zoom
    await open(); await still(); doc.asked = []; await drag([[140, 300], [220, 300]], [[100, 300], [260, 300]], true); let [c] = await pixels(180, 300);
    same(doc.asked, [], 'while the fingers are there nothing is asked for'); is(near(c, [red(0), 127, 129], 3), 'the place between the fingers stays there: ' + c); is(near((await pixels(20, 300))[0], [red(0), 70], 3), 'and the picture is larger'); await touch('touchEnd', []); await still();
    let z = last(); same([z.page, z.wide, z.high, z.w, z.h, z.ahead], [0, 720, 1019, 360, 596, 0], 'then the sharp part is asked for'); same(doc.asked.slice(1).map(a => [a.page, a.wide, a.x === z.x, a.y === z.y, a.ahead]), [[0, 720, true, false, 1], [0, 720, true, false, 1]], 'and ahead the parts of this page below and above');
    await color(180, 300, [red(0), Math.floor((z.x + 180.5) / 720 * 255), Math.floor((z.y + 300.5) / 1019 * 255)], 'and it is the same part of the page'); await color(5, 590, [red(0), Math.floor((z.x + 5.5) / 720 * 255), Math.floor((z.y + 590.5) / 1019 * 255)], 'also in the corner');
    await drag([[200, 300]], [[260, 340]]); await still(); const moved = last(); same([moved.x, moved.y], [z.x - 60, z.y - 40], 'one finger moves it'); same(await page(), 0, 'and does not turn'); await color(180, 300, [red(0), Math.floor((moved.x + 180.5) / 720 * 255), Math.floor((moved.y + 300.5) / 1019 * 255)], 'the picture moved too');
    await at(330, 300); await still(); same([await page(), (await pixels(180, 595))[0][2]], [0, Math.floor(1018.5 / 1019 * 255)], 'a turn goes down to the rest of the page'); await at(330, 300); await still(); same(await page(), 1, 'and then to the next page');
    await color(180, 5, [red(1), Math.floor((moved.x + 180.5) / 720 * 255), 1], 'at its top, with the same zoom and the same place sideways'); await at(30, 300); await still(); same([await page(), (await pixels(180, 595))[0][2]], [0, Math.floor(1018.5 / 1019 * 255)], 'and back to the end of the page before');
    await drag([[60, 300]], [[330, 300]]); await still(); same([await page(), (await pixels(0, 300))[0][1]], [0, 0], 'a finger moves it to its edge'); await drag([[300, 300]], [[30, 300]]); await drag([[300, 300]], [[30, 300]]); await still(); same([await page(), (await pixels(359, 300))[0][1]], [0, Math.floor(719.5 / 720 * 255)], 'and to the other'); await drag([[300, 300]], [[60, 300]]); await still(); same(await page(), 1, 'a swipe at the edge turns');
    await at(180, 300); await nap(350); is(!(await hidden('sheet')), 'one tap in the middle shows the controls'); await js('back()'); await at(180, 300, 2); await still(); await nap(350); is(await hidden('sheet'), 'two do not'); await color(180, 300, [red(1), 127], 'they go back to the start view'); same((await pixels(0, 300))[0][1], 0, 'in full width');
    await drag([[100, 300], [260, 300]], [[140, 300], [220, 300]]); await still(); same((await pixels(0, 300))[0][1], 0, 'it never gets smaller than that'); await at(330, 300); same(await page(), 2, 'and turns at once again');
    await drag([[170, 300], [190, 300]], [[10, 300], [350, 300]]); await still(); same(last().wide, 360 * 6, 'six times is the most'); for (const [w, h] of [[640, 360], [360, 640]]) { await size(w, h); await still(); same(await page(), 2, `turned to ${w} the page is the same`); } await out();

    // ---- zoom without two fingers
    await open(); await still(); await at(180, 300); same(await js(`[size.value, size.getAttribute('aria-label'), size.getAttribute('aria-valuetext'), larger.getAttribute('aria-label'), larger.textContent]`), ['15', 'Zoom', '100%', 'Larger page', '+'], 'the slider of the text size is a zoom'); await shot('sheet-zoom');
    for (let i = 0; i < 5; i++) await tap(id('larger')); await still(); z = last(); same([z.wide, Math.round((z.x + 180) / z.wide * 100), await js('size.value')], [Math.round(360 * Math.pow(6, 5 / 12)), 50, '20'], 'larger, around the middle'); same(await js(`localStorage['s:settings'] || ''`), '', 'the text size of books is not touched');
    await js(`size.value = 15; size.onchange()`); await still(); same(last().wide, 360, 'the smallest is the start view'); await js('back()'); same((await pixels(0, 300))[0][1], 0, 'in full width'); await drag([[140, 300], [220, 300]], [[100, 300], [260, 300]]); await still(); same(await js(`[size.value, size.getAttribute('aria-valuetext')]`), ['20', '200%'], 'fingers move the slider too'); await out();

    // ---- night
    await open({ look: 'text' }); await still(); await js(`Shelf.$('themes').children[1].click()`); const asked = doc.asked.length; await nap(50); await color(5, 300, [0, 0, 0], 'the paper is black at night'); const row = await pixels(0, 303, 360); is(row.some(x => x[0] > 200), 'and the letters are light'); same(doc.asked.length, asked, 'without a new picture'); await shot('night-360');
    await js(`Shelf.$('themes').children[0].click()`); await nap(50); await color(5, 300, [255, 255, 255], 'and white by day'); is((await pixels(0, 303, 360)).some(x => x[0] < 60), 'with dark letters'); await out();

    // ---- what can go wrong
    for (const [code, words] of [[422, 'Page 2 is damaged and cannot be shown.'], [504, 'Page 2 took too long to draw.'], [502, 'Page 2 could not be drawn this time.'], [400, 'Page 2 could not be drawn this time.']]) {
      await open({ pages: 2, bad: { 1: code } }); await still(); same(await js(`${id('pdfsays')}.hidden`), true, 'a page that fails ahead says nothing yet'); await at(330, 300); await until(`!${id('pdfsays')}.hidden`); same((await text('pdfsays')).split(/\n+/), [words + ' You can turn the page to carry on.', 'Try again'], 'what ' + code + ' says'); is(doc.codes.includes(code), 'it really was ' + code);
      is((await text('said')).startsWith(words), 'and TalkBack hears it'); if (code === 422) await shot('damaged'); await nap(750); same((await place()).done, false, 'it does not finish the book'); await at(30, 300); await still(); await color(180, 300, [red(0)], 'other pages still work'); await at(330, 300); await until(`!${id('pdfsays')}.hidden`); await tap(id('pdfagain')); await still(); same(await js(`T.calls.filter(c => c[0] === 'openPdf').length`), 2, 'Try again opens the PDF again'); await color(180, 300, [red(1)], 'Try again brings it'); await nap(750); same([await page(), (await place()).done], [1, true], 'and then it counts'); await out();
    }
    await open({ badSize: { 1: 422 } }); await still(); await at(330, 300); await until(`!${id('pdfsays')}.hidden`); is((await text('pdfsays')).startsWith('Page 2 is damaged'), 'a page without a size'); await at(330, 300); await still(); same(await page(), 2, 'can be passed'); await color(180, 300, [red(2)], 'to the next'); await out();
    await open(); await still(); doc.shut = 3; let before = doc.codes.length; await js(`seek.value = 4; seek.onchange()`); await still(); same(doc.codes.slice(before, before + 5), [200, 409, 409, 409, 200], 'a 409 for the page that is wanted is asked again'); await color(180, 300, [red(4)], 'until it comes');
    doc.shut = 99; before = doc.codes.length; await js(`seek.value = 1; seek.onchange()`); await until(`!${id('pdfagain')}.hidden`); same(doc.codes.slice(before).filter(c => c === 409).length, 6, 'but not for ever'); is((await text('pdfsays')).startsWith('Page 2 could not be drawn this time.'), 'then it says so'); doc.shut = 0;
    await js(`localStorage.pdf = ''`); await tap(id('pdfagain')); same(await text('pdfsays'), 'Opening\u2026', 'it opens again'); before = doc.codes.length; await at(330, 300); await nap(50); same([await page(), doc.codes.length], [2, before], 'a turn meanwhile asks nothing yet'); await js('onPdf({ t: 102, pages: 5 })'); await still(); await color(180, 300, [red(2)], 'and is there afterward'); await out();
    await open({ full: true }); await still(); doc.full = false; await at(330, 300); await still(); same([await page(), await js(`${id('pdfsays')}.hidden`)], [1, true], 'a page that Java would not draw ahead is no error'); await color(180, 300, [red(1)], 'and comes when it is wanted'); await out();
    // A page hangs, and the size of the next one waits behind it until a picture is wanted.
    await open({ pages: 9, hang: 4 }); await still(); await js(`seek.value = 4; seek.onchange()`); await nap(100); const went = Date.now(); await js(`seek.value = 7; seek.onchange()`); await still(); await color(180, 300, [red(7)], 'a page that hangs does not hold up the next'); is(Date.now() - went < 2500, 'for long'); is(doc.asked.some(a => a.page === 7 && a.wide === 1), 'because a small picture was asked for'); await out();
    const answer = async (a, words) => { await js(`localStorage.removeItem('s:places'); localStorage.pdf = ${JSON.stringify(a)}`); await load(); await js(`Shelf.openBook(T.books[0])`); await until(`!${id('card')}.hidden`); is((await text('card')).includes(words), `${a} says: ${await text('card')}`); same([(await st()).book, await js(`localStorage['s:places'] || ''`)], [null, ''], 'the shelf is back, and it does not count as opened'); await js('back()'); is((await text('grid')).includes('New'), 'also on the shelf'); };
    await answer('{"fail":"locked"}', '“Tide Tables” is locked with a password and cannot be opened here.'); await answer('{"fail":"damaged"}', 'is damaged'); await answer('{"fail":"stopped"}', 'could not be opened this time. Please try again.'); await answer('{"fail":"failed"}', 'could not be read'); await answer('never', 'could not be opened');
    await js(`onAdded({ ok: [], bad: [{ name: 'a.pdf', code: 'locked' }, { name: 'b.epub', code: 'locked' }, { name: 'c.pdf', code: 'stopped' }] })`); same((await text('card')).split('\n').slice(0, 3), ['“a.pdf” is locked with a password and cannot be opened here. Save a copy without the password, then add that.', '“b.epub” is copy-protected and cannot be opened here.', '“c.pdf” could not be opened this time. Please try again.'], 'files that were not added'); await shot('card'); await out();

    // ---- only a page that was shown counts
    await open(); await still(); await nap(750); const first = await place(); doc.wait = () => 3000; await js(`seek.value = 4; seek.onchange()`); await nap(900); same(await place(), first, 'a page that is still being drawn is not the place'); is((await text('pdfsays')).startsWith('Drawing'), 'while it waits'); await out(); same(await place(), first, 'nor after closing'); doc.wait = () => 5;
    await open({ bad: { 4: 504 } }); await still(); await js(`seek.value = 4; seek.onchange()`); await until(`!${id('pdfagain')}.hidden`); await nap(750); await out(); p = await place(); same([p.s, p.p, p.done], [0, 0, false], 'nor a page that failed'); is((await text('grid')).includes('0%'), 'also on the shelf');
    await open(); await still(); await js(`seek.value = 4; seek.onchange()`); await still(); await out(); same((await place()).done, true, 'a finished PDF'); const ended = await place(); await open({ bad: { 4: 422 } }, true); await until(`!${id('pdfagain')}.hidden`); await nap(750); await out(); same(await place(), ended, 'stays finished when its page fails the next time');
    await open(); await out(); await js(`window.hold = window.fetch; window.fetch = () => Promise.reject(1); Shelf.openBook(T.books[1])`); await until(`${id('c')}.textContent.includes('could not be read')`); await out(); await js(`window.fetch = window.hold; 1`); same(errors.splice(0), ['chapter failed 1'], 'and the log says why');
    now++; await js(`Shelf.openBook(T.books[0])`); await until('JSON.parse(state()).chap >= 0 && !JSON.parse(state()).busy'); await still(); await js(`seek.value = 4; seek.onchange()`); await still(); await out(); same((await place()).done, true, 'a PDF is finished also after a book with a chapter that could not be read');
    await open({ pages: 1, bad: { 0: 422 } }); await until(`!${id('pdfagain')}.hidden`); await js(`${id('mark')}.onclick()`); await nap(750); await out(); same(await js(`JSON.parse(localStorage['s:places'] || '{}')`), {}, 'a PDF that never showed a page has no place, and no bookmark'); is((await text('grid')).includes('New'), 'and is new');

    // ---- a picture that comes while fingers are on the page
    await open(); await still(); doc.wait = () => 500; await drag([[140, 300], [220, 300]], [[100, 300], [260, 300]]); await drag([[140, 300], [220, 300]], [[100, 300], [260, 300]], true); const paper = () => js(`${id('paper')}.style.transform`), held = await paper(), other = `document.querySelector('#paper canvas') !== T.had`; await js(`T.had = document.querySelector('#paper canvas'); 1`);
    for (let i = 0; i < 60 && !(await js(other)); i++) await nap(20);
    const still1 = await js(`(() => { const r = document.getElementById('paper').getBoundingClientRect(); return [r.left, r.top, r.width].map(Math.round); })()`), want1 = held.match(/-?[\d.]+/g).map(Number); is(await js(other), 'the sharp picture came'); same(still1.slice(0, 2), [Math.round(want1[1]), Math.round(want1[2])], 'and the page stays under the fingers'); same(still1[2], 1440, 'as large as they made it'); await touch('touchEnd', []); await still(); same(last().wide, 1440, 'then the last zoom is drawn'); await out();

    // ---- the slider and the buttons reach as far as two fingers
    await open({ size: () => [100, 10000] }); await still(); await js(`size.value = 27; size.onchange()`); await still(); const most = last().wide; await js(`size.value = 15; size.onchange()`); await still(); for (let i = 0; i < 6; i++) { await drag([[170, 300], [190, 300]], [[10, 300], [350, 300]]); await still(); } same([most, last().wide, await js('size.value')], [2160, 2160, '27'], 'on a very tall page');
    for (let i = 15; i < 28; i++) { await js(`size.value = ${i}; size.onchange()`); await still(); same(await js('size.value'), String(i), 'the slider stays at ' + i); } await out();

    // ---- 5,000 places, and no more
    const full = (marks, n = 5000) => js(`localStorage['s:places'] = JSON.stringify(Object.fromEntries(Array.from({ length: ${n} }, (_, i) => [(i + 1).toString(16).padStart(16, '0'), { s: 1, o: 2, k: -1, p: .5, n: i + 1, done: false, marks: ${marks} ? [{ s: 0, o: 0, k: -1, p: 0, t: 'x' }] : [], hl: [] }])))`);
    const ids = () => js(`Object.keys(JSON.parse(localStorage['s:places']))`), old = '0000000000000001', FULL = 'This app keeps your place in 5000 books, and that is the most.';
    const openAgain = async (i, more) => { pdf(more); await js(`localStorage.pdf = JSON.stringify({ pages: ${doc.pages} })`); await load(); now = 101; await js(`Shelf.openBook(T.books[${i}])`); await until('JSON.parse(state()).chap >= 0 && !JSON.parse(state()).busy', 'the book'); };
    for (const i of [0, 1]) for (const marks of [false, true]) {
      const what = (i ? 'a book' : 'a PDF') + (marks ? ', all with bookmarks' : ''); await full(marks); await openAgain(i); await until(`!${id('card')}.hidden`, 'the card'); is((await text('card')).startsWith(FULL), what + ': it says so: ' + await text('card')); same(await js(`!!${button('Make room')}`), !marks, what + ': there is a way to make room'); await js('back()');
      await at(330, 300); await nap(100); await js(`${id('mark')}.onclick()`); is((await text('card')).startsWith(FULL), what + ': a bookmark is not taken silently'); same(await js(`${id('mark')}.className`), '', what + ': and does not show'); await js('back()'); await nap(750); await out(); let l = await ids(); same([l.length, l.includes(old), l.includes('aaaa00000000000' + (i + 1))], [5000, true, false], what + ': no place is lost');
      if (marks) continue; await openAgain(i); await until(`!${id('card')}.hidden`, 'the card'); await tap(button('Make room')); await js(`${id('mark')}.onclick()`); await nap(50); await out(); l = await ids(); same([l.length, l.includes(old), l.includes('0000000000000002'), (await js(`JSON.parse(localStorage['s:places'])['aaaa00000000000${i + 1}'].marks.length`))], [5000, false, true, 1], what + ': the oldest goes only when asked');
    }
    await full(false); await openAgain(0, { bad: { 0: 422, 1: 422 } }); await until(`!${id('pdfagain')}.hidden`); same([(await ids()).length, await js(`${id('card')}.hidden`)], [5000, true], 'a PDF that shows nothing asks for no room'); await out();
    await full(false, 4999); await openAgain(1); await nap(750); is(await js(`${id('card')}.hidden`), 'the last free place is used'); await out(); same([(await ids()).length, (await ids()).includes(old)], [5000, true], 'without a word'); await js(`localStorage.removeItem('s:places')`);

    // ---- leaving while it opens
    await js(`localStorage.pdf = ''`); await load(); await js(`Shelf.openBook(T.books[0])`); same(await text('pdfsays'), 'Opening\u2026', 'it says that it opens'); await at(330, 300); await js(`${id('contents')}.onclick(); ${id('mark')}.onclick(); seek.onchange(); save(); next.click()`); await at(180, 300); is(!(await hidden('home')), 'the controls are there meanwhile'); await out(); same((await js(`T.calls.filter(c => c[0] === 'closeBook').length`)), 1, 'Java hears that it was closed');
    await js(`onPdf({ t: 101, pages: 5 })`); same((await st()).book, null, 'a late answer opens nothing'); pdf(); now = 102; await js(`Shelf.openBook(T.books[0]); onPdf({ t: 101, pages: 7 })`); same((await st()).chap, -1, 'nor does an old one'); await js(`onPdf({ t: 102, pages: 5 })`); await still(); same(await text('left'), 'Page 1 of 5', 'the new one does'); await out();

    // ---- pages of every shape
    await open({ size: pg => pg === 1 ? [100, 10000] : [595, 842] }); await still(); await at(330, 300); await still(); same([doc.asked.find(a => a.page === 1).w, doc.asked.find(a => a.page === 1).h], [6, 596], 'a very tall page is shown whole'); await drag([[170, 300], [190, 300]], [[10, 300], [350, 300]]); await drag([[170, 300], [190, 300]], [[10, 300], [350, 300]]); await still(); is(last().wide > 360 && last().w === 360, 'and can be made wide'); doc.asked = []; await at(330, 300); await still(); same(await page(), 1, 'a turn goes down on it'); await js(`seek.value = 2; seek.onchange()`); await still(); await color(180, 300, [red(2)], 'and the next page is fine'); await out();
    await open({ size: () => [842, 595] }); await still(); same([last().wide, last().high], [360, 254], 'a wide page'); await color(180, 298, [red(0), 127, 127], 'stands in the middle'); await color(180, 100, [248, 249, 248], 'with nothing above it'); await out();
    await open({ pages: 10000 }); await still(); await js(`seek.value = 9999; seek.onchange()`); await still(); same([await text('left'), await text('pct')], ['Page 10000 of 10000', '100%'], '10000 pages'); await color(180, 300, [red(9999)], 'the last of them'); await at(30, 300); await still(); same([await page(), await text('pct')], [9998, '99%'], 'and the one before'); await js(`${id('mark')}.onclick()`); await out(); p = await place(); same([p.s, p.marks[0].t, Backup.places({ aaaa000000000001: p }).dropped], [9998, 'Page 9999', false], 'its place is kept');

    // ---- screens
    for (const [w, h, scale] of [[360, 640, 1], [1280, 800, 1], [480, 853, 1.5], [411, 731, 2.625], [720, 1280, 1], [640, 360, 2]]) {
      await size(w, h, scale); await open({ look: 'fine' }); await still(); const a = last(); is(a.w <= Math.round(w * scale) && a.h <= Math.round((h - 44) * scale), `the page fits at ${w}`);
      const mid = await js(`(() => { const r = document.querySelector('#paper canvas').getBoundingClientRect(); return [Math.round(r.left + r.width / 2), Math.round(r.top + r.height / 2)]; })()`), line = (await pixels(mid[0], mid[1], 40, scale)).map(x => x[0]);
      is(line.slice(2, -2).every(v => v < 8 || v > 247) && line.slice(2, -2).every((v, i, l) => !i || Math.abs(v - l[i - 1]) > 200), `every pixel is sharp at ${w} x ${scale}: ${line.slice(0, 8)}`);
      const across = async what => { const l = (await pixels(Math.round(w / 2) - 20, Math.round(h / 2), 40, scale)).map(x => x[0]); is(l.slice(2, -2).every((v, i, a) => !i || Math.abs(v - a[i - 1]) > 200), `${what} is sharp at ${w} x ${scale}: ${l.slice(0, 8)}`); };
      await drag([[w / 2 - 30, h / 2], [w / 2 + 30, h / 2]], [[w / 2 - 100, h / 2], [w / 2 + 100, h / 2]]); await still(); await across('a zoomed page'); await drag([[w / 2, h / 2]], [[w / 2 - 31, h / 2 - 27]]); await still(); await across('a moved one'); await drag([[w / 2 - 100, h / 2], [w / 2 + 100, h / 2]], [[w / 2 - 20, h / 2], [w / 2 + 20, h / 2]]); await still();
      doc.look = 'text'; await at(w - 20, h / 2); await still(); await at(w - 20, h / 2); await still(); await shot(`page-${w}x${h}`); await at(w / 2, h / 2); await shot(`sheet-${w}x${h}`); is(await js(`${id('sheet')}.getBoundingClientRect().top >= ${id('top')}.getBoundingClientRect().bottom - 1`), 'the bars do not overlap at ' + w); await out();
    }
    await size(360, 640); await open({ look: 'text' }); await still(); await at(330, 300); await still(); doc.wait = () => 150; await size(640, 360); await nap(60); same([await page(), await js(`document.querySelectorAll('#paper canvas').length`)], [1, 1], 'turning the screen keeps the page, with the picture that is there'); await still(); same([last().wide, last().high], [223, 316], 'and draws it again'); await js(`Shelf.$('themes').children[1].click()`); await shot('night-640'); await drag([[280, 180], [360, 180]], [[170, 180], [470, 180]]); await still(); await shot('zoom-640'); await size(1280, 720); await still(); await shot('zoom-1280'); await js(`Shelf.$('themes').children[0].click()`); await out();

    // ---- memory: however far one reads, no more than three pictures are kept
    await size(360, 640); await cdp('Page.addScriptToEvaluateOnNewDocument', { source: `(() => { const make = document.createElement, all = window.allPics = []; document.createElement = function (t) { const e = make.apply(this, arguments); if (t === 'canvas') all.push(e); return e; }; const get = Response.prototype.arrayBuffer; window.allBytes = []; Response.prototype.arrayBuffer = function () { return get.call(this).then(b => { allBytes.push(b); return b; }); }; })()` });
    await open({ pages: 40 }); await still(); for (let i = 0; i < 12; i++) { await at(330, 300); await still(); } const alive = () => js('[allPics.length, allPics.filter(c => c.width).length]'); let many = await alive(); is(many[0] >= 13 && many[1] === 3, 'three pictures of ' + many); await drag([[140, 300], [220, 300]], [[100, 300], [260, 300]]); await still(); for (let i = 0; i < 4; i++) { await at(330, 300); await still(); } many = await alive(); same(many[1], 3, 'also when zoomed'); await out(); same((await alive())[1], 0, 'and none after closing'); same(await js('[allBytes.length > 12, allBytes.filter(b => b.byteLength).length]'), [true, 0], 'what fetch brought is given away each time');
    await open({ pages: 41, badSize: Object.fromEntries(Array.from({ length: 20 }, (_, i) => [i * 2 + 1, 422])) }); await still(); for (let i = 1; i < 40; i += 2) { await js(`seek.value = ${i}; seek.onchange()`); await until(`!${id('pdfagain')}.hidden`); await nap(60); } many = await alive(); is(many[0] > 10 && many[1] <= 3, 'also between pages without a size: ' + many); await out(); same((await alive())[1], 0, 'and none after that');
    same(broke, [], 'nothing was asked for that Java refuses'); same(errors, [], 'no errors on the page');
  } catch (e) { failed++; console.error('FAIL ' + e.stack); }
  clearTimeout(quit); chrome.kill(); await new Promise(r => { chrome.on('exit', r); setTimeout(r, 3000); });
  fs.rmSync(dir, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  console.log(`pdf: ${done} checks, ${failed} failed`); process.exit(failed ? 1 : 0);
})();
