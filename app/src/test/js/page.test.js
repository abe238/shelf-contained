// Run: node app/src/test/js/page.test.js [folder for pictures]
// Opens the real page in headless Chrome, with a stand-in for the Android side, and walks through the shelf, search, favorites and the reader.
// Needs Google Chrome and Node 22 or later. Writes only to a temporary folder and the folder you name. Makes no sound and cannot reach the internet.
const fs = require('fs'), os = require('os'), path = require('path'), { spawn } = require('child_process');
const CHROME = process.env.CHROME || (process.platform === 'darwin' ? '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome' : 'google-chrome');
const APP = path.join(__dirname, '../../main/assets'), SHOTS = process.argv[2];
const TYPES = { html: 'text/html', js: 'application/javascript', css: 'text/css', woff2: 'font/woff2' };
let failed = 0, done = 0;
const is = (ok, what) => { done++; if (!ok) { failed++; console.error('FAIL ' + what); } };
const same = (a, b, what) => is(JSON.stringify(a) === JSON.stringify(b), what + ': ' + JSON.stringify(a) + ' is not ' + JSON.stringify(b));

// Stands in for Bridge.java. Storage is localStorage, so a reload is a restart of the app.
function standIn() {
  const bk = (n, title, author) => ({ id: (n * 4099).toString(16).padStart(4, '0') + '00000000000' + (n % 10), title, author, cover: false, size: 1e6, added: 1000 + n, origin: '' });
  const T = window.T = { calls: [], servers: [], answer: r => onNet(T.last, r), bk, off: localStorage.off === '1',
    books: JSON.parse(localStorage.books || 'null') || ['The Salt Road|Ines Calder', 'A Map of Quiet|Tom Arkwright', 'Café Lanterns|Žofie Novák', 'The Clockmaker of Wren|Ada Finch', 'Old Salt|Mira Quill', 'Северный ветер|Ольга Лунина', 'Basalt|Oskar Lind'].map((s, i) => bk(i + 1, ...s.split('|'))),
    save() { localStorage.books = JSON.stringify(T.books); } };
  const N = { version: () => '1.0.0', storeAll: (p, f, s) => { if (T.full) return false; localStorage['s:places'] = p; localStorage['s:favs'] = f; localStorage['s:settings'] = s; return true; }, load: k => localStorage['s:' + k] || '', store: (k, v) => { localStorage['s:' + k] = v; }, room: () => -1,
    sources: () => JSON.stringify(T.servers), removeSource: i => { T.servers = T.servers.filter(x => x.id !== i); return true; },
    addSource: (a, n, u, p, t) => { T.last = t; }, browse: (a, h, t) => { T.last = t; }, searchSource: (a, w, t) => { T.last = t; }, get: (a, h, t) => { T.last = t; }, link: () => !T.bare, oldWeb: () => true, getLink: (a, t) => { T.last = t; },
    speakUntil: ms => { T.until = ms; }, speakStart: (l, how) => { T.spoke = []; T.lang = l; T.device = !!how; return T.session = (T.session || 0) + 1; }, speakSay: (n, id, t, ms, key) => { T.spoke.push({ n, id, t, ms, key }); }, speakStop: () => { T.stopped = (T.stopped || 0) + 1; return N.speakAt(); }, speakAt: () => T.at ? JSON.stringify(T.at) : '', voiceTip: () => !T.old, chooseVoice: () => !T.bare,
    exploring: () => !!T.explore,
    google: () => JSON.stringify(Object.assign({ on: false, key: false, used: 0, limit: 3500000, max: 3900000, size: 0, app: 'io.github.abe238.reader', cert: Array(20).fill('AB').join(':') }, T.google)), googleUsed: () => T.google.used,
    library: () => JSON.stringify({ books: T.books, busy: !!T.busy }), offline: () => T.off, setOffline: on => { T.off = on; localStorage.off = on ? '1' : ''; if (window.onNet) onNet('', { state: 'offline', on }); },
    removeBook: id => { T.books = T.books.filter(b => b.id !== id); T.save(); return true; },
    openPdf: () => 0, open: id => JSON.stringify({ spine: (T.parts || ['a', 'b']).map(p => ({ p: p + '.html', n: 5000 })), toc: [{ t: 'One', p: 'a.html', f: '', d: 0 }, { t: 'Two', p: 'b.html', f: '', d: 0 }], lang: T.tongue || 'en' }) };
  window.Native = new Proxy(N, { get: (t, k) => (...a) => { if (k !== 'load' && k !== 'store') T.calls.push([k, ...a]); return t[k] ? t[k](...a) : undefined; } });
}

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'page-check-'));
  const chrome = spawn(CHROME, ['--headless=new', '--remote-debugging-port=0', '--user-data-dir=' + dir, '--no-first-run', '--disable-gpu', '--mute-audio', '--disable-background-networking', '--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE 127.0.0.1', 'about:blank'], { stdio: ['ignore', 'ignore', 'pipe'] });
  const quit = setTimeout(() => { console.error('FAIL took longer than 150 s'); chrome.kill(); process.exit(1); }, 150000);
  try {
    const port = await new Promise((ok, no) => { let t = ''; chrome.stderr.on('data', d => { t += d; const m = /ws:\/\/127\.0\.0\.1:(\d+)/.exec(t); if (m) ok(m[1]); }); chrome.on('exit', () => no(new Error('Chrome closed: ' + t))); });
    const tab = (await (await fetch(`http://127.0.0.1:${port}/json`)).json()).find(x => x.type === 'page');
    const ws = new WebSocket(tab.webSocketDebuggerUrl); await new Promise(r => { ws.onopen = r; });
    let n = 0, broken = false, pic = false, bare = false, wrapped = false, backup = { code: 404, body: '' }; const waiting = {}, errors = [];
    const cdp = (method, params = {}) => new Promise((ok, no) => { waiting[++n] = { ok, no }; ws.send(JSON.stringify({ id: n, method, params })); });
    const nap = ms => new Promise(r => setTimeout(r, ms));
    const parts = {}; // Chapters of a test's own, by file name.
    ws.onmessage = async e => {
      const m = JSON.parse(e.data);
      if (m.id) { const w = waiting[m.id]; delete waiting[m.id]; return m.error ? w.no(new Error(m.error.message)) : w.ok(m.result); }
      if (m.method === 'Runtime.exceptionThrown') errors.push(m.params.exceptionDetails.exception?.description || m.params.exceptionDetails.text);
      if (m.method === 'Runtime.consoleAPICalled') { const t = m.params.args.map(a => a.value || a.description).join(' '); if (/fail|error/i.test(t)) errors.push(t); }
      if (m.method === 'Fetch.requestPaused') {
        const u = new URL(m.params.request.url), f = path.join(APP, u.pathname.slice(5)); let code = 404, body = Buffer.alloc(0), type = 'text/plain';
        if (u.pathname.startsWith('/app/') && fs.existsSync(f) && !(bare && f.endsWith('hyphen.js'))) { code = 200; body = fs.readFileSync(f); type = TYPES[f.split('.').pop()] || type; }
        if (u.pathname === '/backup') { code = backup.code; body = Buffer.from(backup.body); }
        if (u.pathname.endsWith('.svg')) { code = 200; type = 'image/svg+xml'; body = Buffer.from('<svg xmlns="http://www.w3.org/2000/svg" width="400" height="1400"><rect width="400" height="1400" fill="#888"/></svg>'); }
        else if (u.pathname.startsWith('/book/') && pic) { code = 200; const p = (i, n) => Array.from({ length: n }, (_, k) => `<p>Line ${i + k}. The tide came in slowly and the harbor lights answered one another across the water, and nobody on the quay spoke for a long while after that.</p>`).join(''); body = Buffer.from('<html><body>' + p(0, 12) + '<p><img src="pic.svg"/></p>' + p(100, 30) + '</body></html>'); }
        else if (u.pathname.startsWith('/book/') && wrapped) { code = 200; type = 'text/html'; body = Buffer.from('<html><body><p>' + Array.from({ length: 900 }, (_, i) => 'line ' + i + ' of one long paragraph' + (i % 3 ? '' : '\n' + ' '.repeat(60))).join(' ') + '</p><table>\n <tr>\n <td>one</td>\n <td>two</td>\n </tr>\n</table></body></html>'); }
        else if (u.pathname.startsWith('/book/') && !broken) { code = 200; body = Buffer.from('<html><body><h1>Part ' + u.pathname.slice(-6, -5) + '</h1>' + Array.from({ length: 40 }, (_, i) => `<p>Paragraph ${i}. The tide came in slowly and the harbor lights answered one another across long distances.</p>`).join('') + '</body></html>'); }
        if (!broken && parts[u.pathname.slice(-6)]) { const x = parts[u.pathname.slice(-6)]; if (x.wait) await nap(x.wait); code = 200; type = 'text/html'; body = Buffer.from('<html><body>' + x.html + '</body></html>'); }
        cdp('Fetch.fulfillRequest', { requestId: m.params.requestId, responseCode: code, responseHeaders: [{ name: 'Content-Type', value: type }], body: body.toString('base64') }).catch(() => {});
      }
    };
    const js = async s => { const r = await cdp('Runtime.evaluate', { expression: s, awaitPromise: true, returnByValue: true }); if (r.exceptionDetails) throw new Error(s + '\n' + (r.exceptionDetails.exception?.description || r.exceptionDetails.text)); return r.result.value; };
    const until = async (s, what) => { for (let i = 0; i < 100; i++) { if (await js(s)) return; await nap(30); } is(false, 'waited for ' + (what || s)); };
    // A real click at the middle of the element, so something covering it makes the check fail.
    const tap = async (s, button = 'left') => {
      const p = await js(`(() => { const e = ${s}; if (!e) return null; e.scrollIntoView({ block: 'nearest' }); const r = e.getBoundingClientRect(); return [r.left + r.width / 2, r.top + r.height / 2]; })()`);
      if (!p) { is(false, 'nothing to tap: ' + s); return; }
      for (const type of ['mousePressed', 'mouseReleased']) await cdp('Input.dispatchMouseEvent', { type, x: p[0], y: p[1], button, clickCount: 1 });
      await nap(40);
    };
    const at = async (x, y) => { for (const type of ['mousePressed', 'mouseReleased']) await cdp('Input.dispatchMouseEvent', { type, x, y, button: 'left', clickCount: 1 }); await nap(250); };
    const shot = async name => { if (!SHOTS) return; await js('document.fonts.ready.then(() => 1)'); await nap(200); fs.mkdirSync(SHOTS, { recursive: true }); fs.writeFileSync(path.join(SHOTS, name + '.png'), Buffer.from((await cdp('Page.captureScreenshot')).data, 'base64')); };
    const size = async (width, height) => { await cdp('Emulation.setDeviceMetricsOverride', { width, height, deviceScaleFactor: 1, mobile: true }); await nap(250); };
    const load = async () => { await cdp('Page.navigate', { url: 'https://reader.local/app/index.html' }); await until(`document.readyState === 'complete' && !!window.state`, 'the page'); };
    const id = s => `document.getElementById('${s}')`, tile = t => `[...document.querySelectorAll('#grid .book, #found section:not([hidden]) .book')].find(b => b.getAttribute('aria-label').startsWith('${t}'))`;
    const button = t => `[...document.querySelectorAll('#card button')].find(b => b.textContent === '${t}')`, tabOf = t => `document.querySelector('[data-tab=${t}]')`;
    const titles = box => js(`[...document.querySelectorAll('${box} .book')].map(b => b.getAttribute('aria-label').split(',')[0])`);
    const type = s => js(`${id('q')}.value = ${JSON.stringify(s)}; ${id('q')}.oninput()`);
    const st = () => js('state()').then(JSON.parse);
    const idle = () => until('!JSON.parse(state()).busy && JSON.parse(state()).chap >= 0', 'the book');

    await cdp('Page.enable'); await cdp('Runtime.enable'); await cdp('Fetch.enable', { patterns: [{ urlPattern: '*' }] });
    await cdp('Page.addScriptToEvaluateOnNewDocument', { source: '(' + standIn + ')()' });
    await size(480, 768); await load();

    // ---- order
    same((await titles('#grid')).slice(0, 2), ['Basalt', 'Северный ветер'], 'the newest added comes first');
    same(await js(`${id('tally')}.textContent`), '7 books', 'the count');
    await tap(tile('A Map')); await idle(); is(await js('back()') === true, 'Back closes the book');
    same(await titles('#grid').then(l => l[0]), 'A Map of Quiet', 'the last opened comes first');
    is(await js(`T.calls.some(c => c[0] === 'closeBook')`), 'the app hears that the book is closed');
    await js(`T.books.push(Object.assign(T.bk(8, 'Brand New', 'Yuna Hale'), { added: Date.now() + 5 })); T.save(); onAdded({ ok: [T.books[7].id], bad: [], show: true })`);
    same((await titles('#grid')).slice(0, 2), ['Brand New', 'A Map of Quiet'], 'a book just added comes before one just opened');
    await shot('shelf');
    await tap(id('sort')); same(await titles('#grid').then(l => l[0]), 'A Map of Quiet', 'by title');
    await tap(id('sort')); same(await titles('#grid').then(l => l.slice(0, 2)), ['The Clockmaker of Wren', 'The Salt Road'], 'by author');
    await tap(id('sort'));

    // ---- columns
    for (const [w, want] of [[480, 3], [479, 3], [360, 2], [601, 3], [800, 5], [1280, 8]]) {
      await size(w, 768); const tops = await js(`[...document.querySelectorAll('#grid .book')].map(b => Math.round(b.getBoundingClientRect().top))`);
      same(tops.filter(t => t === tops[0]).length, Math.min(8, want), 'columns at ' + w);
      is(await js(`${id('library')}.scrollWidth <= innerWidth`), 'nothing sticks out at ' + w);
    }
    await shot('shelf-1280'); await size(360, 640); await shot('shelf-360'); await size(480, 768);
    same(await js(`document.querySelector('#grid .book').offsetWidth`), 134, 'a book is 134 wide at 480');

    // ---- search
    await tap(id('find')); await type('salt');
    same(await titles('#found'), ['Old Salt', 'The Salt Road', 'Basalt'], 'words that start a word come first');
    await type('basalt'); same(await titles('#found'), ['Basalt'], 'one match');
    await type('cafe novak'); same(await titles('#found'), ['Café Lanterns'], 'accents do not matter');
    await type('северный'); same(await titles('#found'), ['Северный ветер'], 'other scripts');
    await type('zzz'); is((await js(`${id('found')}.innerText`)).includes('No matches.'), 'no matches'); await type('salt'); await shot('search');
    is(!(await js(`T.calls.some(c => /browse|searchSource|get$/.test(c[0]))`)), 'the search never asks a server');
    await js('back()'); is(await js(`${id('q')}.hidden`), 'Back closes the search');

    // ---- favorites
    await tap(id('heart')); await tap(tile('Old Salt')); await tap(tile('Basalt')); await tap(tile('Basalt')); await shot('picking'); await js('back()');
    await tap(tabOf('favs')); same(await titles('#grid'), ['Old Salt'], 'one favorite, and one taken back');
    await js(`Native.removeBook(T.books.find(b => b.title === 'Old Salt').id); onLibrary()`);
    is((await js(`${id('grid')}.innerText`)).includes('Not on this device'), 'a favorite stays when its book is gone');
    await tap(tile('Old Salt')); is(await js(`!${id('card')}.hidden`), 'it says how to get the book'); await js('back()'); is(await js(`${id('card')}.hidden`), 'Back closes the card');
    await tap(id('find')); await type('old salt'); is((await js(`${id('found')}.innerText`)).includes('Favorites'), 'the search finds it too'); await js('back()');
    await js(`T.books.push(T.bk(9, 'Old  Salt', 'Quill, Mira')); T.save(); onLibrary()`);
    is((await js(`${id('grid')}.innerText`)).includes('New'), 'another copy of the same book counts as the favorite');
    await load(); await tap(tabOf('favs')); same((await titles('#grid')).length, 1, 'favorites are kept after a restart');

    // ---- removing
    await tap(tabOf('here')); await tap(tile('Basalt'), 'right'); is((await js(`${id('card')}.innerText`)).includes('Remove “Basalt”'), 'holding a book asks first'); await shot('remove');
    await tap(button('Keep')); is(!!(await js(`!!${tile('Basalt')}`)), 'kept'); await tap(tile('Basalt'), 'right'); await tap(button('Remove')); is(await js(`!${tile('Basalt')}`), 'removed');

    const finger = async (s, ms, dy) => { const [x, y] = await js(`(() => { const r = ${s}.getBoundingClientRect(); return [r.left + 60, r.top + 60]; })()`); await cdp('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] }); if (dy) await cdp('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x, y: y + dy }] }); await nap(ms); await cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] }); await nap(80); };
    await js(`${id('library')}.scrollTop = 200`);
    await finger(tile('Café'), 700); is((await js(`${id('card')}.innerText`)).includes('Remove “Café') && !(await st()).book, 'a finger that holds asks, and does not open'); await js('back()');
    await finger(tile('Café'), 700, 40); is(await js(`${id('card')}.hidden`), 'a finger that scrolls does not ask');

    // ---- files that are not taken, and a book opened from another app
    await js(`onAdded({ ok: [], bad: [{ name: 'notes.txt', code: 'not_epub' }, { name: '', code: 'locked' }] })`);
    is((await js(`${id('card')}.innerText`)).includes('“notes.txt” is not an EPUB, Kindle or PDF book.'), 'says what was wrong'); await shot('bad'); await tap(button('Close'));
    await js(`onAdded({ ok: [T.books[0].id], bad: [], show: true, open: true })`); await idle(); same((await st()).book, 'The Salt Road', 'an opened book opens');

    // ---- the reader
    const first = `(() => { const c = ${id('c')}.getBoundingClientRect(), v = ${id('view')}.getBoundingClientRect(); for (const p of document.querySelectorAll('#c p')) for (const r of p.getClientRects()) if (r.left >= 0 && r.left < innerWidth) return +/\\d+/.exec(p.textContent)[0]; })()`;
    const shows = n => js(`[...document.querySelectorAll('#c p')].filter(p => p.textContent.replace(/\\u00ad/g, '').startsWith('Paragraph ${n}.')).some(p => [...p.getClientRects()].some(r => r.left >= 0 && r.left < innerWidth))`);
    same(await js(`${id('c')}.offsetWidth`), 404, 'the text is 404 wide at 480'); await shot('reader');
    for (let i = 0; i < 4; i++) await at(450, 400);
    const here = await js(first); is((await st()).page === 4, 'four pages on'); is(here > 3, 'the place moved');
    for (const [w, h] of [[1280, 800], [768, 480], [360, 640], [480, 768]]) {
      await size(w, h); same(await js(`${id('c')}.offsetWidth`), Math.min(680, w - 76), 'text width at ' + w);
      is(await shows(here), `the place is kept at ${w}x${h}`); if (w > 1000) await shot('reader-1280');
      is(await js(`(() => { const r = [...document.querySelectorAll('#c p')].flatMap(p => [...p.getClientRects()]).filter(r => r.right > 0 && r.left < innerWidth); return r.every(r => r.left >= 0 && r.right <= innerWidth); })()`), 'one page at a time at ' + w);
    }
    same((await st()).page, 4, 'the same page after turning back');
    await at(240, 400); is(await js(`!${id('sheet')}.hidden`), 'the middle shows the controls'); await shot('sheet');
    await tap(`document.querySelector('[data-t=night]')`); await shot('night'); await tap(id('larger')); await nap(100); is(await shows(here), 'the place is kept in larger type');
    await tap(`document.querySelector('[data-f=vollkorn]')`); await until(`JSON.parse(state()).font === 'vollkorn'`); is(await shows(here), 'the place is kept in another font');
    await tap(id('mark')); is(await js(`${id('mark')}.className`) === 'on', 'bookmarked'); await tap(id('contents')); is((await js(`${id('list')}.innerText`)).includes('Bookmarks'), 'the bookmark is listed'); await js('back()'); await js('back()');
    const left = await st(); await js('save()'); await load(); await tap(tile('The Salt Road')); await idle(); const again = await st();
    same([again.chap, again.page, again.size, again.font], [left.chap, left.page, left.size, left.font], 'the place and the type after a restart'); await js('back()');
    await size(800, 360); await tap(tile('The Salt Road')); await idle(); await at(400, 180); is(await js(`${id('sheet')}.getBoundingClientRect().top >= 0`), 'the controls fit a low screen'); await js('back()'); await js('back()'); await size(480, 768);

    // ---- places do not count the hyphens the app adds, so they stay right when the hyphens change
    await js(`localStorage.removeItem('s:places')`); await load(); await tap(tile('The Salt Road')); await idle(); for (let i = 0; i < 7; i++) await at(450, 400); await js('save()');
    const kept = () => js(`JSON.parse(localStorage['s:places'])[T.books.find(b => b.title === 'The Salt Road').id]`), plain = `${id('c')}.textContent.replace(/\\u00ad/g, '')`;
    const top = await js(`(() => { const v = ${id('view')}.getBoundingClientRect(), r = document.caretRangeFromPoint(v.left + 39, v.top + 8), w = document.createTreeWalker(${id('c')}, 4); w.currentNode = r.startContainer; let t = r.startContainer.data.slice(r.startOffset); while (t.length < 90 && w.nextNode()) t += w.currentNode.data; return t.replace(/\\u00ad/g, '').slice(0, 30); })()`);
    is(await js(`/\\u00ad/.test(${id('c')}.textContent)`), 'the chapter has hyphens'); const o1 = (await kept()).o; is(o1 > 500, 'the place is deep in the chapter'); same(await js(`${plain}.substr(${o1}, 30)`), top, 'the stored place is the first text of the page');
    await js(`${id('mark')}.onclick()`); const m1 = (await kept()).marks; same([m1.length, m1[0].o, m1[0].t.startsWith(top.trim())], [1, o1, true], 'a bookmark has the same place and text');
    bare = true; await load(); await tap(tile('The Salt Road')); await idle(); is(!(await js(`/\\u00ad/.test(${id('c')}.textContent)`)), 'now without hyphens');
    is(await js(`(() => { let n = ${o1}; const w = document.createTreeWalker(${id('c')}, 4); while (w.nextNode()) { if (w.currentNode.length > n) { const r = document.createRange(); r.setStart(w.currentNode, n); r.setEnd(w.currentNode, n + 1); const x = r.getBoundingClientRect(); return x.left >= 0 && x.right <= innerWidth; } n -= w.currentNode.length; } })()`), 'the same text is on the screen'); same(await js(`${id('mark')}.className`), 'on', 'and the bookmark still shows');
    bare = false; await js('while (back()); 1'); await js(`(() => { const p = JSON.parse(localStorage['s:places']); for (const k in p) { p[k].s = 0; p[k].o = 9e6; } localStorage['s:places'] = JSON.stringify(p); })()`); await load(); await tap(tile('The Salt Road')); await idle(); const end = await st(); same(end.page, end.pages - 1, 'a place past the end opens the last page'); await js('while (back()); 1');

    // ---- tabs for online.js, and Offline
    await js(`window.asked = []; window.onOnlineTab = t => asked.push(t)`);
    await tap(tabOf('servers')); same(await js('asked'), ['servers'], 'online.js draws its tab'); is(await js(`${id('local')}.hidden && !${id('servers')}.hidden`), 'only its section shows');
    await js(`onAdded({ ok: [T.books[0].id], bad: [] })`); same(await js('Shelf.tab()'), 'servers', 'a download leaves the person where they are');
    await tap(id('offline')); is(await js(`!${id('off')}.hidden && ${id('servers')}.hidden && ${id('offline')}.getAttribute('aria-pressed') === 'true'`), 'Offline closes the online tabs'); await shot('offline');
    await tap(tabOf('free')); same(await js('asked'), ['servers'], 'nothing is asked while Offline is on');
    await load(); is(await js('Native.offline() && ' + id('offline') + `.className === 'on'`), 'Offline is kept after a restart');
    await js(`window.asked = []; window.onOnlineTab = t => asked.push(t)`); await tap(tabOf('free')); await tap(id('goonline')); same(await js('asked'), ['free'], 'turning it off shows the tab');
    await js(`window.card1 = Shelf.card({ text: 'Where is it?', fields: [{ id: 'a', label: 'Address', value: 'x' }, { id: 'p', label: 'Password', type: 'password', hidden: true }], buttons: [{ label: 'Add', main: true, go: v => { window.got = v; card1.say('No'); return true; } }, { label: 'Not now' }] })`);
    await tap(button('Add')); same(await js('got'), { a: 'x', p: '' }, 'the card gives its values'); is(await js(`!${id('card')}.hidden`), 'and stays when asked to'); await tap(button('Not now')); is(await js(`${id('card')}.hidden`), 'and closes');
    same(await js(`['$','el','tile','cover','card','openBook','drawLibrary','get','put','books'].filter(k => typeof Shelf[k] !== 'function')`), [], 'window.Shelf');

    // ---- book servers
    await load(); await js(`T.calls = []`);
    const net = () => js(`T.calls.filter(c => /^(addSource|browse|searchSource|get|cancel|removeSource|getLink)$/.test(c[0]))`), text = box => js(`${id(box)}.innerText`);
    const press = (box, t) => `[...document.querySelectorAll('#${box} button')].find(b => b.textContent.includes('${t}'))`, answer = r => js(`T.answer(${JSON.stringify(r)})`).then(() => nap(40));
    const entry = (kind, title, files, more) => Object.assign({ h: 'e' + title.length, kind, title, author: 'Nora Lind', note: '', files: files || [], got: '' }, more);
    const feed = (title, entries, next, search) => ({ state: 'feed', title, search: !!search, next: next || '', entries });
    await tap(tabOf('servers')); same(await net(), [], 'opening the tab does not connect'); await shot('servers-empty');
    await tap(press('servers', 'Add a book server')); await tap(button('Add')); same(await net(), [], 'an empty address is not sent');
    const field = (i, v) => js(`(() => { const e = document.querySelectorAll('#card input')[${i}]; e.value = ${JSON.stringify(v)}; e.oninput && e.oninput(); })()`), logins = () => js(`[2, 3].map(i => document.querySelectorAll('#card label')[i].hidden)`);
    await field(0, 'https://books.example'); same(await logins(), [false, false], 'a web address offers the login'); await field(2, 'ann'); await field(3, 'pw');
    await field(0, 'http://192.168.1.20:8083'); same(await logins(), [true, true], 'a home address does not'); await shot('server-add'); await tap(button('Add'));
    same((await net())[0].slice(0, 5), ['addSource', 'http://192.168.1.20:8083', '', '', ''], 'a home address never gets the login that was typed');
    await answer({ state: 'error', code: 'no_answer', message: 'The server did not answer.' }); is((await text('card')).includes('did not answer'), 'a problem is said on the card');
    await tap(button('Add')); await js(`T.servers = [{ id: 's1', name: 'Home <b>shelf</b>', kind: 'home', address: 'http://192.168.1.20:8083/opds', login: false }]`); await answer({ state: 'source', source: { id: 's1', name: 'Home <b>shelf</b>' } });
    is(await js(`${id('card')}.hidden`), 'the card closes'); is((await text('servers')).includes('Home <b>shelf</b>'), 'the server is listed, and its name is only text'); await shot('servers');
    await js(`T.calls = []`); await tap(press('servers', 'Home')); same((await net())[0].slice(0, 3), ['browse', 's1', ''], 'a tap opens it'); await shot('servers-wait');
    await answer(feed('Home', [entry('nav', 'Recently added'), entry('nav', 'Authors')], '', true)); await shot('server');
    await js(`document.querySelector('#servers input').value = 'tide'`); await tap(press('servers', 'Recently added'));
    const big = [{ h: 'f1', label: '', size: 2e6 }];
    await answer(feed('Recently added', [entry('book', 'The Long Tide', big), entry('book', 'Old Maps', [{ h: 'f2', label: 'Small', size: 1e5 }, { h: 'f3', label: 'Large', size: 9e6 }]), entry('other', 'A Comic', [], { note: 'No EPUB' }), entry('book', 'The Salt Road', big, { author: 'Ines Calder', got: await js(`T.books.find(b => b.title === 'The Salt Road').id`) }), entry('book', 'A Map of Small Hours', big, { author: await js(`(T.books.find(b => b.title.startsWith('A Map')) || {}).author || 'x'`), title: await js(`(T.books.find(b => b.title.startsWith('A Map')) || { title: 'A Map' }).title`) })], 'n1')); await shot('server-books');
    const on = (box, t) => `[...document.querySelectorAll('#${box} .book')].find(b => b.getAttribute('aria-label').startsWith('${t}'))`, says = (box, t) => js(`${on(box, t)}.querySelector('.s').textContent`);
    const sign = (box, t) => `(p => p.className === 'cell' ? p.querySelector('.sign') : null)(${on(box, t)}.parentNode)`, signed = async (box, t) => js(`(n => n ? n.className + ': ' + n.getAttribute('aria-label') : '')(${sign(box, t)})`);
    same(await signed('servers', 'The Long Tide'), 'sign get: Download The Long Tide', 'a book that is not here has the arrow'); same(await signed('servers', 'The Salt Road'), 'sign here: On this device, open The Salt Road', 'one that is here has the check'); same(await says('servers', 'The Salt Road'), 'On this device', 'and says so');
    same(await signed('servers', 'A Comic'), '', 'one that cannot be read has no sign'); same((await signed('servers', 'A Map')).slice(0, 8), 'sign get', 'the same title alone does not count as having it'); same(await says('servers', 'A Map'), 'Same title here', 'but it is said');
    const spot = e => js(`(() => { const r = ${e}.getBoundingClientRect(), c = ${e}.parentNode.querySelector('.cover').getBoundingClientRect(); return [r.width, r.height, Math.round(c.right - r.right), Math.round(c.bottom - r.bottom)]; })()`); same(await spot(sign('servers', 'The Long Tide')), [44, 44, 6, 6], 'the sign sits where the heart does');
    await js(`T.calls = []`); await tap(sign('servers', 'Old Maps')); same((await net()).pop().slice(0, 3), ['get', 's1', 'f2'], 'the arrow gets the first file without asking'); await answer({ state: 'progress', done: 4e4, all: 1e5 });
    same(await signed('servers', 'Old Maps'), 'sign coming: Downloading 40%, tap to cancel', 'the ring says how far it is'); same(await js(`${sign('servers', 'Old Maps')}.querySelector('.far').getAttribute('stroke-dasharray').split(' ')[0] | 0`), 25, 'and is drawn that far'); await shot('ring');
    await tap(sign('servers', 'Old Maps')); same((await net()).pop()[0], 'cancel', 'a tap on the ring cancels'); await answer({ state: 'error', code: 'cancelled', message: 'Cancelled.' }); same((await signed('servers', 'Old Maps')).slice(0, 8), 'sign get', 'and the arrow is back'); same(await says('servers', 'Old Maps'), 'Tap to get', 'without a complaint');
    await tap(press('servers', 'Show more')); same((await net()).pop().slice(0, 3), ['browse', 's1', 'n1'], 'the next page'); await answer(feed('', [entry('book', 'Winter Ferry', big, { id: 'w1' }), entry('book', 'Winter Ferry', big, { id: 'w2' })]));
    same((await js(`document.querySelectorAll('#servers .book').length`)), 7, 'is added to the list');
    const ferries = () => js(`[...document.querySelectorAll('#servers .sign')].slice(-2).map(n => n.className).join()`); await tap(`[...document.querySelectorAll('#servers .sign')].pop()`); await answer({ state: 'progress', done: 1e6, all: 2e6 });
    same(await ferries(), 'sign get,sign coming', 'another edition with the same title does not show the ring'); await answer({ state: 'error', code: 'no_answer', message: 'Cut off.' });
    same(await js(`[...document.querySelectorAll('#servers .book .s')].slice(-2).map(n => n.textContent).join()`), '1.9 MB,Failed, tap to retry', 'nor the failure'); is(!(await js(`!!${press('servers', 'Show more')}`)), 'and was the last');
    await tap(on('servers', 'A Comic')); is((await text('card')).includes('No EPUB'), 'a book without an EPUB says so'); await js('back()');
    await tap(on('servers', 'Old Maps')); await shot('choose'); await tap(button('Large, 8.6 MB')); same((await net()).pop().slice(0, 3), ['get', 's1', 'f3'], 'the file that was chosen');
    await answer({ state: 'progress', done: 45e5, all: 9e6 }); is((await text('servers')).includes('Getting “Old Maps”, 50%'), 'progress'); await shot('getting');
    await js(`T.calls = []`); await tap(on('servers', 'Winter Ferry')); same(await net(), [], 'one download at a time');
    await js(`T.books.push(T.bk(9, 'Old Maps', 'Nora Lind')); T.save()`); await answer({ state: 'got', id: await js(`T.books.find(b => b.title === 'Old Maps').id`) }); same(await says('servers', 'Old Maps'), 'On this device', 'a book that arrived says so'); same((await signed('servers', 'Old Maps')).slice(0, 9), 'sign here', 'and has the check'); await shot('signs'); same(await js('Shelf.tab()'), 'servers', 'and the list stays');
    await tap(on('servers', 'The Long Tide')); await answer({ state: 'error', code: 'no_answer', message: 'Cut off.' }); same(await says('servers', 'The Long Tide'), 'Failed, tap to retry', 'a download that failed can be tried again'); same((await signed('servers', 'The Long Tide')).slice(0, 8), 'sign get', 'with the arrow');
    await tap(on('servers', 'The Long Tide')); await tap(press('servers', 'Cancel')); same((await net()).pop()[0], 'cancel', 'Cancel reaches the app'); await answer({ state: 'error', code: 'cancelled', message: 'Cancelled.' }); is(!(await text('servers')).includes('Getting'), 'and ends it');
    await js(`T.calls = []`); await tap(on('servers', 'The Salt Road')); await idle(); same((await st()).book, 'The Salt Road', 'a book that is here opens'); same(await net(), [], 'without connecting'); await js('back()'); is((await text('servers')).includes('Winter Ferry'), 'and the list is still there');
    is(await js('back()'), 'Back goes up'); same(await js(`document.querySelector('#servers input').value`), 'tide', 'and the typed words are kept');
    await js(`document.querySelector('#servers form').onsubmit(new Event('x'))`); same((await net()).pop().slice(0, 3), ['searchSource', 's1', 'tide'], 'search'); const old = await js('T.last'); await js('back()');
    same((await net()).pop().slice(0, 2), ['cancel', old], 'Back stops a list that is loading'); await js(`onNet('${old}', ${JSON.stringify(feed('Late', [entry('book', 'Late Book')]))})`); is(!(await text('servers')).includes('Late Book'), 'and its late answer is not shown');
    await js('back()'); await tap(press('servers', 'Home')); is(await js('back()'), 'Back while the first list loads stays in the app'); is(!(await text('servers')).includes('Connecting'), 'and the wait is over'); await tap(press('servers', 'Remove')); await js(`T.servers = []`); await tap(button('Remove')); same((await net()).pop(), ['removeSource', 's1'], 'a server can be removed'); is((await text('servers')).startsWith('Get books from a server'), 'and is gone');

    // ---- free books
    await js(`T.calls = []`); await tap(tabOf('free')); same(await net(), [], 'opening the tab does not connect'); await shot('free');
    for (const [t, n] of [['Project Gutenberg', 'gutenberg'], ['Standard Ebooks', 'standard'], ['Internet Archive', 'archive'], ['ManyBooks', 'manybooks'], ['Open Libby', 'libby'], ['Terms of use', 'gutenberg-terms']]) { await tap(press('free', t)); same(await js(`T.calls.filter(c => c[0] === 'link').pop()[1]`), n, t); }
    await tap(press('free', 'Licenses')); await until(`!${id('card')}.hidden`); is((await text('card')).includes('SIL OPEN FONT LICENSE'), 'the licenses can be read'); await shot('licenses'); await js('back()');
    await js(`document.querySelector('#free input').value = 'sea'; document.querySelector('#free form').onsubmit(new Event('x'))`); same((await net()).pop().slice(0, 3), ['searchSource', 'gutenberg', 'sea'], 'search Project Gutenberg');
    await answer(feed('Books', [entry('book', 'The Sea Book', [], { h: 'g1' })], 'g2', true)); await shot('free-found'); await tap(on('free', 'The Sea Book')); same((await net()).pop().slice(0, 3), ['browse', 'gutenberg', 'g1'], 'the files of one book');
    await answer(feed('The Sea Book', [entry('book', 'The Sea Book', [{ h: 'g3', label: 'No pictures', size: 2e5 }, { h: 'g4', label: 'With pictures', size: 5e6 }])])); await tap(button('No pictures, 195 KB')); same((await net()).pop().slice(0, 3), ['get', 'gutenberg', 'g3'], 'gets the one that was chosen'); await answer({ state: 'got', id: 'y' });
    is(await js('back()'), 'Back from the results'); same(await js('back()'), false, 'Back from the first screen leaves the app');
    // ---- a link from another app
    await js('T.calls = []'); await js(`onLink('')`); is((await text('card')).includes('no link'), 'a share without a link'); await js('back()');
    await tap(tabOf('here')); await tap(tile('The Salt Road')); await idle(); await js(`onLink('https://books.example/a.epub')`); same(await js('[Shelf.tab(), JSON.parse(state()).book]'), ['free', null], 'a link closes the open book'); same((await net()).pop().slice(0, 2), ['getLink', 'https://books.example/a.epub'], 'and is handed to the app');
    await answer({ state: 'progress', done: 5, all: 10 }); is((await text('free')).includes('Getting the book, 50%'), 'its progress');
    await js(`onLink('https://books.example/b.epub')`); is((await text('card')).includes('still coming'), 'a second link waits'); await js('back()');
    await answer({ state: 'got', id: await js('T.books[0].id') }); await idle(); same((await st()).book, await js('T.books[0].title'), 'the book opens'); await js('back()');
    await js(`onLink('https://books.example/page')`); await answer({ state: 'error', code: 'not_epub', message: 'x' }); is((await text('card')).includes('not an EPUB or Kindle book'), 'a link to a page says what to do'); await shot('link-page'); await js('back()');
    await js(`onLink('https://books.example/d.epub')`); await answer({ state: 'error', code: 'no_answer', message: 'Cut off.' }); is((await text('card')).includes('Cut off.') && await js(`!!${button('Try again')}`), 'a link that was cut off offers another try');
    await tap(tabOf('here')); await js('T.calls = []'); await js(`onLink('https://books.example/d.epub')`); await tap(tabOf('here')); await answer({ state: 'error', code: 'damaged', message: 'Damaged.' }); await js('T.calls = []'); await tap(button('Try again')); same((await net()).map(c => c.slice(0, 2)), [['getLink', 'https://books.example/d.epub']], 'and asks for the same link again, once'); same(await js('[Shelf.tab(), ' + id('card') + '.hidden]'), ['free', true], 'on the tab that shows how far it is'); await answer({ state: 'error', code: 'not_found', message: 'Gone.' }); is((await text('card')).includes('Gone.') && !await js(`!!${button('Try again')}`), 'a page that is missing offers none'); await js('back()');
    await js(`onLink('https://books.example/d.epub')`); await answer({ state: 'error', code: 'away', message: 'Stopped.' }); is(await js(`!!${button('Try again')}`), 'a link that stopped because the app left the screen offers another try'); await js('back()');
    for (const [w, h] of [[360, 640], [480, 768], [1280, 800]]) { await size(w, h); for (const t of ['servers', 'free']) { await tap(tabOf(t)); is(await js(`${id('library')}.scrollWidth <= innerWidth`), t + ' fits at ' + w); await shot(t + '-' + w); } } await size(480, 768);

    // ---- a page that is only a picture keeps its place in every layout
    pic = true; await load(); await tap(tabOf('here')); await js(`localStorage.removeItem('s:places')`); await load(); await tap(tile(await js('T.books[0].title'))); await idle();
    const seen = () => js(`(() => { const r = document.querySelector('#c img').getBoundingClientRect(); return r.left >= 0 && r.right <= innerWidth && r.width > 0; })()`);
    for (let i = 0; i < 12 && !await seen(); i++) await at(450, 400); is(await seen(), 'the picture page');
    await js('back()'); await js(`document.querySelector('#now #go').click()`); await idle(); is(await seen(), 'kept after closing the book');
    for (const [w, h] of [[768, 480], [480, 768], [1280, 800], [360, 640], [480, 768]]) { await size(w, h); await nap(150); is(await seen(), `the picture is kept at ${w}x${h}`); }
    await js(`${id('mark')}.onclick()`); for (const b of ['larger', 'larger', 'smaller']) { await js(`${id(b)}.onclick()`); await nap(100); is(await seen(), 'kept in ' + b + ' type'); }
    is(await js(`${id('mark')}.className`) === 'on', 'its bookmark still shows'); await js(`${id('mark')}.onclick()`); same(await js(`JSON.parse(localStorage['s:places'])[T.books[0].id].marks.length`), 0, 'and a tap removes it');
    await js(`document.querySelector('[data-f=newsreader]').click()`); await nap(400); is(await seen(), 'kept in another font'); await at(450, 400); is(!(await seen()), 'and the next page is text'); await js('while (back()); 1'); pic = false;

    // ---- a part that cannot be read must not finish the book
    same(errors, [], 'no errors so far');
    await tap(tabOf('here')); const first2 = await js('T.books[0].title'); await tap(tile(first2)); await idle(); await js('seek.value = 999; seek.onchange()'); await idle(); broken = true; await js('back()');
    await js(`(() => { const p = JSON.parse(localStorage['s:places']); for (const k in p) { p[k].s = 1; p[k].done = false; p[k].p = .5; } localStorage['s:places'] = JSON.stringify(p); })()`); await load(); await tap(tile(first2)); await idle();
    is((await text('c')).includes('could not be read'), 'a part that is missing says so'); await js('save()'); await js('back()'); is(!(await js(`${tile(first2)}.innerText`)).includes('Finished'), 'and the book is not finished'); broken = false; same(errors.splice(0), ['chapter failed Error: missing b.html'], 'and only that part failed');

    // ---- stored values that are damaged never stop the app
    broken = false; const keep1 = await js(`JSON.stringify(T.books[0].id)`).then(JSON.parse), okPlace = { s: 0, o: 0, k: -1, p: .4, n: 5, done: false, marks: [], hl: [] }, okFav = { id: keep1, title: 'Kept', author: 'K', t: 1 };
    const half = { settings: { size: 22, font: 'x; color: red' }, places: { [keep1]: okPlace, nonsense: 1 }, favs: [okFav, { id: 5 }] }, kept1 = { settings: 'JSON.parse(state()).size === 22', places: `Shelf.status(T.books[0]) === '40%'`, favs: `Shelf.get('favs', []).length === 1` };
    for (const k of ['settings', 'places', 'favs']) for (const text of ['true', k === 'favs' ? '{}' : '[]', '{"a":', JSON.stringify(half[k])]) {
      await js(`for (const x of ['settings', 'places', 'favs']) { localStorage.removeItem('s:' + x); localStorage.removeItem('s:bad-' + x); } localStorage['s:${k}'] = ${JSON.stringify(text)}`); await load();
      is(await js(`document.querySelectorAll('#grid .book').length === T.books.length`), `the shelf draws with ${k} ${text.slice(0, 9)}`); same(await js(`localStorage['s:bad-${k}']`), text, 'the raw text is kept');
      if (text.length > 9) is(await js(kept1[k]), 'and the good part of ' + k + ' is used');
      await tap(`document.querySelector('#grid .book')`); await idle(); is(!!(await st()).book, 'a book opens'); await js('while (back()); 1');
    }
    await js(`localStorage['s:places'] = '7'`); await load(); await js(`localStorage['s:places'] = '8'`); await load(); same(await js(`localStorage['s:bad-places']`), '7', 'only the first damaged text is kept');

    // ---- the screen stays on
    const stays = () => js(`(T.calls.filter(c => c[0] === 'awake').pop() || [])[1]`);
    await js(`for (const x of ['settings', 'places', 'favs']) { localStorage.removeItem('s:' + x); localStorage.removeItem('s:bad-' + x); }`); await load(); await js('window.idleMs = 200'); await tap(`document.querySelector('#grid .book')`); await idle(); await nap(400); same(await stays(), false, 'a book nobody touches lets the screen go off');
    await js('window.idleMs = 0'); await at(450, 400); same(await stays(), true, 'a touch keeps it on again'); await js('while (back()); 1'); same(await stays(), false, 'closing the book ends it');
    await js(`onLink('https://books.example/c.epub')`); same(await stays(), true, 'a book that is coming keeps it on'); await tap(tabOf('here')); await tap(`document.querySelector('#grid .book')`); await idle(); await answer({ state: 'error', code: 'reading', message: 'x' }); same(await stays(), true, 'reading still keeps it on'); await js('while (back()); 1'); same(await stays(), false, 'and then nothing does');
    await js(`onLink('https://books.example/c.epub')`); await answer({ state: 'error', code: 'no_answer', message: 'Cut off.' }); same(await stays(), false, 'nor after a link that failed'); await js('back()');
    // The switch "Keep the screen on": off keeps what is above, on holds the screen for as long as a book is open.
    await js(`localStorage.removeItem('s:settings')`); await load(); await js('window.idleMs = 1500'); await tap(`document.querySelector('#grid .book')`); await idle(); await at(240, 400);
    same(await js(`${id('stayon')}.getAttribute('aria-pressed')`), 'false', 'the switch is off at first'); same(await js(`localStorage['s:settings'] || ''`), '', 'and nothing is stored');
    await tap(id('stayon')); same(await js(`${id('stayon')}.getAttribute('aria-pressed')`), 'true', 'it turns on'); same(await js(`JSON.parse(localStorage['s:settings']).awake`), true, 'and is stored');
    await nap(1900); same(await stays(), true, 'no touch for a while and the screen is still held, also by the timer from before'); await js('while (back()); 1'); same(await stays(), false, 'closing the book lets it go');
    await tap(`document.querySelector('#grid .book')`); await idle(); same(await stays(), true, 'a book that opens holds the screen at once'); await js('while (back()); 1');
    await load(); await js('window.idleMs = 200'); await tap(`document.querySelector('#grid .book')`); await idle(); await nap(500); same(await stays(), true, 'after a restart it is still on'); await at(240, 400); same(await js(`${id('stayon')}.getAttribute('aria-pressed')`), 'true', 'and shows on');
    await tap(id('stayon')); same(await js(`JSON.parse(localStorage['s:settings']).awake`), false, 'turned off and stored'); same(await stays(), true, 'the screen is held until the quiet time ends'); await nap(500); same(await stays(), false, 'and then it goes, as before'); await js('while (back()); 1');
    await js(`localStorage['s:settings'] = '{"awake":"yes","size":22}'`); await load(); await tap(`document.querySelector('#grid .book')`); await idle(); await at(240, 400); same(await js(`${id('stayon')}.getAttribute('aria-pressed')`), 'false', 'a damaged value means off'); await js('while (back()); 1');
    await js(`localStorage.removeItem('s:settings')`); await load();

    // ---- editions, and what a screen reader hears
    await tap(tabOf('free')); await js(`document.querySelector('#free input').value = 'alice'; document.querySelector('#free form').onsubmit(new Event('x'))`); await answer(feed('Books', [entry('book', 'Alice', [], { id: 'x', num: '11' }), entry('book', 'Looking', [], { id: 'y', num: '12' }), entry('book', 'Nobody', [], { id: 'z', num: '' })], 'g2', true));
    same(await says('free', 'Alice'), 'Tap to get', 'one edition has no number'); await tap(press('free', 'Show more')); await answer(feed('', [entry('book', 'Alice', [{ h: 'a2', label: '', size: 4e6 }], { id: 'w', num: '28885' }), entry('book', 'Nobody', [], { id: 'v', num: '' })]));
    same(await js(`[...document.querySelectorAll('#free .book')].map(b => b.getAttribute('aria-label'))`), ['Alice, Nora Lind, No. 11, Tap to get', 'Looking, Nora Lind, Tap to get', 'Nobody, Nora Lind, Tap to get', 'Alice, Nora Lind, No. 28885, 3.8 MB', 'Nobody, Nora Lind, Tap to get'], 'two editions have theirs'); await shot('editions');
    await js(`window.heard = []; new MutationObserver(() => heard.push(${id('said')}.textContent)).observe(${id('said')}, { childList: true })`); await tap(`[...document.querySelectorAll('#free .sign')][3]`);
    for (let i = 0; i <= 100; i += 4) await js(`T.answer({ state: 'progress', done: ${i}, all: 100 })`); await answer({ state: 'got', id: 'q' });
    same(await js(`heard.filter(Boolean)`), ['Getting \u201cAlice\u201d\u2026', 'Getting \u201cAlice\u201d, 28%', 'Getting \u201cAlice\u201d, 52%', 'Getting \u201cAlice\u201d, 76%', '\u201cAlice\u201d is on this device. You can read it offline.'], 'progress is heard five times'); await js('back()');
    const nameless = () => js(`[...document.querySelectorAll('button,input')].filter(e => e.offsetParent && !(e.getAttribute('aria-label') || e.textContent.trim() || (e.closest('label') && e.closest('label').textContent.trim()))).map(e => e.outerHTML)`);
    for (const t of ['favs', 'servers', 'free', 'here']) { await tap(tabOf(t)); same(await nameless(), [], 'everything has a name in ' + t); same(await js(`[...document.querySelectorAll('#tabs [aria-pressed=true]')].map(b => b.dataset.tab).join()`), t, 'the open tab is marked'); is(!/tablet/i.test(await js(`document.body.innerText + [...document.querySelectorAll('[aria-label]')].map(e => e.getAttribute('aria-label')).join()`)), 'nothing says tablet in ' + t); }
    await tap(tabOf('servers')); await tap(press('servers', 'Add a book server')); same(await nameless(), [], 'and in a card'); same(await js(`[${id('card')}.getAttribute('aria-modal'), document.activeElement.tagName]`), ['true', 'INPUT'], 'a card takes the focus'); await tap(button('Not now')); is(await js(`document.activeElement.textContent === 'Add a book server'`), 'and gives it back');
    await js('document.activeElement.blur()'); await js(`onLink('')`); await js('back()'); is(await js('document.activeElement === document.body'), 'a card that came by itself leaves it at the page');
    await tap(tabOf('here')); await tap(`document.querySelector('#grid .book')`); await idle(); await at(240, 400); same(await nameless(), [], 'and in the reader'); const p0 = (await st()).page; await tap(id('next')); await nap(250); same((await st()).page, p0 + 1, 'Next page'); await tap(id('prev')); await nap(250); same((await st()).page, p0, 'Previous page');
    await js(`seek.value = 0; seek.onchange()`); await idle(); await tap(id('prev')); await idle(); same([(await st()).chap, (await st()).page], [0, 0], 'nothing comes before the first page'); await js(`(async () => { const s = () => JSON.parse(state()); while (s().page < s().pages - 1) next.click(); })()`); await tap(id('next')); await idle(); same([(await st()).chap, (await st()).page], [1, 0], 'and the next chapter after the last'); await shot('sheet-buttons'); await js('while (back()); 1');

    // ---- About, and the backup
    await js('T.calls = []'); await tap(id('info')); same(await text('version'), 'Version 1.0.0', 'the version'); same(await nameless(), [], 'names in About'); await shot('about');
    await tap(id('source')); same(await js(`T.calls.filter(c => c[0] === 'link').pop()`), ['link', 'source'], 'the source code'); await tap(id('licenses')); await until(`!${id('card')}.hidden`); is((await text('card')).includes('SIL OPEN FONT LICENSE'), 'the licenses'); await js('back()'); is(await js(`!${id('about')}.hidden && back() && ${id('about')}.hidden`), 'Back closes About');
    await js(`(() => { const b = T.books[0]; b.origin = 'https://books.example/o'; T.servers = [{ id: 's9', name: 'Secret', kind: 'web', address: 'https://books.example' }]; T.save(); })()`); await js(`localStorage['s:favs'] = JSON.stringify([${JSON.stringify(okFav)}])`); await load(); await tap(`document.querySelector('#grid .book')`); await idle(); await at(450, 400); await js('while (back()); 1');
    const stored = () => js(`['places', 'favs', 'settings'].map(k => localStorage['s:' + k] || '')`), before = await stored(); await tap(id('info')); await tap(id('keep')); is((await text('card')).includes('not encrypted'), 'it says what a backup is'); await shot('backup-save'); await tap(button('Not now')); is(!(await js(`T.calls.some(c => c[0] === 'saveBackup')`)), 'Not now saves nothing');
    await tap(id('keep')); await tap(button('Save a backup')); is(await js(`T.calls.some(c => c[0] === 'saveBackup') && !T.calls.some(c => c[0] === 'writeBackup')`), 'first the place, then the text'); await js('onBackup({ chosen: true })'); const file = await js(`T.calls.filter(c => c[0] === 'writeBackup').pop()[1]`), inside = JSON.parse(file); is(Object.keys(inside.places).length === 1 && inside.favs.length === 1 && inside.books.length > 0, 'the file has the reading data'); is(!/books\.example|Secret|origin/.test(file), 'and no server'); same(await stored(), before, 'saving changes nothing here');
    await js(`onBackup({ saved: true })`); same((await text('card')).split('\n')[0], 'The backup is saved.', 'saved'); await js(`onBackup({ saved: false })`); is((await text('card')).includes('could not be saved'), 'not saved'); await js('back()');
    const give = async (code, body) => { backup = { code, body }; await js(`onBackup({ picked: true, key: 7 })`); await until(`!${id('card')}.hidden`); await nap(60); };
    for (const [code, body, want] of [[200, 'hello', 'is not a Shelf Contained backup'], [200, file.replace('"version":1', '"version":2'), 'newer version'], [413, '', 'too large'], [404, '', 'could not be restored']]) { await give(code, body); is((await text('card')).includes(want), 'refused: ' + want); await js('back()'); }
    is(!(await js(`T.calls.some(c => c[0] === 'storeAll')`)), 'a refused file stores nothing'); same(await stored(), before, 'and changes nothing');
    inside.made = new Date(2026, 11, 19, 12).getTime(); inside.places['00000000000000aa'] = okPlace; inside.favs.push({ id: 'net New one\nSomeone', title: 'New one', author: 'Someone', t: 3 }); const both = JSON.stringify(inside);
    await js('T.full = true'); await give(200, both); is((await text('card')).startsWith('Backup from 19 Dec 2026: 2 books with places, 0 bookmarks, 0 highlights, 2 favorites.'), 'what is in it'); await shot('backup-restore'); await tap(button('Restore')); is((await text('card')).includes('Nothing was changed'), 'no room'); same(await stored(), before, 'and truly nothing'); await js('back()'); await js('T.full = false');
    await give(200, both); await tap(button('Restore')); same((await text('card')).split('\n')[0], 'Restored: 1 place, 0 bookmarks, 0 highlights and 1 favorite were added.', 'restored'); is(await js(`'00000000000000aa' in JSON.parse(localStorage['s:places'])`), 'the place is stored'); await js('while (back()); 1'); await tap(tabOf('favs')); is((await titles('#grid')).includes('New one'), 'the favorite shows at once');
    await give(200, both); await tap(button('Restore')); is((await text('card')).includes('already here'), 'a second time adds nothing'); await js('while (back()); 1'); await tap(tabOf('here')); await js('T.servers = []');

    // ---- nothing is lost at the edges
    const A1 = await js('T.books[0].id'), putPlace = more => js(`(() => { const p = JSON.parse(localStorage['s:places'] || '{}'); p['${A1}'] = Object.assign({ s: 0, o: 0, k: -1, p: 0, n: 9e12, done: false, marks: [], hl: [] }, ${JSON.stringify(more)}); localStorage['s:places'] = JSON.stringify(p); })()`), mine = () => js(`JSON.parse(localStorage['s:places'])['${A1}']`), openA = async () => { await load(); await js(`Shelf.openBook(T.books[0])`); await idle(); };
    await putPlace({ marks: Array.from({ length: 500 }, (_, i) => ({ s: 1, o: i, k: -1, p: .9, t: 'm' + i })) }); await openA(); await js(`${id('mark')}.onclick()`); is((await text('card')).includes('500 bookmarks, and that is the most'), 'a full book says so'); same((await mine()).marks.length, 500, 'and loses none'); await js('while (back()); 1');
    await putPlace({ marks: [{ s: 99, o: 3, k: -1, p: .5, t: 'Elsewhere' }] }); await openA(); await js(`${id('contents')}.onclick()`); await tap(`[...document.querySelectorAll('#list button')].find(b => b.textContent.startsWith('Elsewhere'))`); is((await text('card')).includes('not in this copy'), 'a bookmark in a part that is not here'); await js('back()'); same((await st()).busy, false, 'the book still turns'); await js('while (back()); 1');
    await putPlace({}); await openA(); await js(`(() => { const s = () => JSON.parse(state()); while (s().page < s().pages - 1) next.click(); next.click(); ${id('home')}.click(); })()`); is((await mine()).o > 0 || (await mine()).s > 0, 'leaving in the middle of a chapter change keeps the last page'); await idle().catch(() => 0);
    await js(`onBackup({ picked: true, key: 8 }); onBackup({ picked: false, key: 9 })`); await nap(200); is((await text('card')).includes('could not be restored'), 'only the file chosen last counts'); await js('while (back()); 1');

    wrapped = true; await putPlace({}); await openA(); const spots = [], many = (await st()).pages; is(many > 4, 'one paragraph over many pages');
    for (let i = 1; i < many; i++) { await js('next.click(); save()'); spots.push([i, (await mine()).o]); }
    const shown = []; for (const [i, o] of spots) { await js('while (back()); 1'); await putPlace({ o }); await openA(); shown.push((await st()).page); } same(shown, spots.map(s => s[0]), 'every page is found again in a paragraph with line breaks');
    is(spots.every((s, i) => !i || s[1] > spots[i - 1][1]), 'the places go forward');
    await js('while (back()); 1'); await putPlace({ hl: [{ s: 0, a: 10, b: 9e5, p: 0, t: 'all' }] }); await openA(); is(await js(`!!${id('c')}.querySelector('td mark.hl') && !${id('c')}.querySelector('tr > mark, table > mark, tbody > mark')`), 'a highlight over a table stays in its cells'); wrapped = false; await js('while (back()); 1');

    // ---- read aloud. A fake engine answers, so there is no sound, and the page does what a person would see.
    wrapped = false; await putPlace({}); await openA(); await at(240, 400);
    // The volume buttons turn pages when the person wants that. Android asks the page, and gets a no when something lies over it.
    same(await js(`[${id('keys')}.getAttribute('aria-pressed'), T.calls.filter(c => c[0] === 'volumeTurns').pop()[1]]`), ['false', false], 'the volume buttons are left alone at first'); await tap(id('keys')); same(await js(`[${id('keys')}.getAttribute('aria-pressed'), T.calls.filter(c => c[0] === 'volumeTurns').pop()[1], JSON.parse(localStorage['s:settings']).keys]`), ['true', true, true]);
    const pv = (await st()).page; same(await js('volumeKey(1)'), true); await nap(250); same((await st()).page, pv + 1); same(await js('volumeKey(-1)'), true); await nap(250); same((await st()).page, pv); await at(240, 400); await js(`${id('contents')}.click()`); same(await js('volumeKey(1)'), false, 'the contents lie over the page'); await js(`${id('closetoc')}.click()`); await tap(id('keys')); same(await js(`T.calls.filter(c => c[0] === 'volumeTurns').pop()[1]`), false); await js('back()'); await at(240, 400);
    await js(`Shelf.read.rest()`); same(await js('volumeKey(1)'), false, 'after the sleep timer a button does not lose the sentence'); await js(`document.dispatchEvent(new Event('touchstart'))`); same(await js('volumeKey(1) && volumeKey(-1)'), true, 'after a touch it turns again'); await nap(700); is(/page 1 of/.test(await js(`${id('said')}.textContent`)), 'a screen reader hears the page'); await at(240, 400);
    const spotOf = () => js(`(() => { const t = ${id('top')}, h = t.hidden; t.hidden = false; const x = ${id('listen')}.getBoundingClientRect().left; t.hidden = h; return x; })()`), playAt = await spotOf();
    const listen = id('listen'), heardSay = ev => js(`onSpeech(Object.assign({ s: T.session }, ${JSON.stringify(ev)}))`), spoken = () => js('T.spoke.slice()');
    same(await js(`[${id('voices')}.hidden, ${id('wait')}.hidden]`), [true, true], 'nothing about voices shows before Play');
    is(!(await js(`T.calls.some(c => /^speak/.test(c[0]))`)), 'the speech engine is not touched until Play'); same(await js(`${listen}.getAttribute('aria-pressed')`), 'false', 'Play is not pressed');
    await tap(listen); same(await js('[T.lang, T.calls.filter(c => c[0] === "speakStart").length, ' + id('top') + '.hidden]'), ['en', 1, true], 'Play starts the engine in the language of the book and hides the bars'); same(await js(`${listen}.getAttribute('aria-pressed')`), 'true', 'Play is pressed'); same(await js(`[${id('wait')}.hidden, ${id('wait')}.textContent]`), [false, 'Getting the voice ready\u2026'], 'it says that it takes a while'); await shot('aloud-wait');
    await heardSay({ ready: true, max: 4000, voice: 'x' }); let sp = await spoken(); same(sp.length, 2, 'two pieces to start with'); is(/^Part /.test(sp[0].t) && /^Paragraph 0\./.test(sp[1].t), 'the heading is a piece of its own: ' + JSON.stringify(sp.map(x => x.t)));
    const run = async (limit) => { for (let i = 0; i < limit; i++) { let q = await spoken(); if (!q[i]) { await nap(200); q = await spoken(); } if (!q[i]) break; await heardSay({ start: q[i].id }); await heardSay({ done: q[i].id }); } };
    same(await js(`${id('wait')}.hidden`), false, 'also when the engine is ready but silent'); await heardSay({ start: sp[0].id }); same(await js(`${id('wait')}.textContent`), 'Reading aloud', 'until the first words');
    // The boxes behind the sentence that is spoken lie on its letters, also after a turn of the page and in another layout, and the text itself is not touched.
    const lit = () => js(`(() => { const h = ${id('heard')}; if (h.hidden) return ''; const c = ${id('c')}, seen = [...h.children].map(b => b.getBoundingClientRect()), r = document.createRange(), w = document.createTreeWalker(c, NodeFilter.SHOW_TEXT); let n, t = ''; while ((n = w.nextNode())) for (let i = 0; i < n.length; i++) { r.setStart(n, i); r.setEnd(n, i + 1); const q = r.getClientRects()[0]; if (!q || !q.width) continue; const x = (q.left + q.right) / 2, y = (q.top + q.bottom) / 2; if (seen.some(s => x > s.left && x < s.right && y > s.top && y < s.bottom)) t += n.data[i]; } return t.replace(/\\s|\u00ad/g, ''); })()`), bare1 = t => t.replace(/\s/g, '');
    same(await lit(), bare1(sp[0].t), 'the heading is shown while it is spoken'); same(await js(`${id('c')}.querySelectorAll('mark').length`), 0, 'without a change in the text');
    await heardSay({ done: sp[0].id }); for (let k = 1; (await st()).page < 1 && k < 40; k++) { const q = (await spoken())[k]; await heardSay({ start: q.id }); if (k === 1) { same(await lit(), bare1(q.t), 'then the next piece, in the middle of the turn or not'); await shot('aloud-lit'); } if ((await st()).page) { same(await lit(), bare1(q.t), 'right after a turn'); await nap(300); same(await lit(), bare1(q.t), 'and when it is over'); await size(360, 640); await nap(300); same(await lit(), bare1(q.t), 'and on another screen'); await size(480, 768); await nap(300); } else await heardSay({ done: q.id }); }
    await at(240, 400); same(await js(`[...${id('nap')}.children].filter(b => b.className === 'on').map(b => b.textContent)`), ['Off'], 'the sleep timer is off at first'); await tap(`document.querySelector('#nap [data-m="30"]')`); same(await js(`${id('wait')}.textContent`), 'Reading aloud, 30 min left', 'and shows how long it reads'); same(await js(`[...${id('nap')}.children].filter(b => b.getAttribute('aria-pressed') === 'true').map(b => b.textContent)`), ['30 min']); await shot('aloud-nap'); await size(320, 640); await shot('aloud-nap-small'); is(await js(`[...${id('nap')}.children].every(b => b.scrollWidth <= b.clientWidth + 1)`), 'the buttons hold their words on a small phone'); await size(480, 768); await tap(`document.querySelector('#nap [data-m="0"]')`); same(await js(`${id('wait')}.textContent`), 'Reading aloud'); await at(240, 200);
    await run(40); const turned = await st(); is(turned.page > 0, 'the page turned along'); const sq = await spoken(), lastSaid = sq[Math.min(39, sq.length - 1)].t, para = /^Paragraph (\d+)\./.exec(lastSaid);
    await nap(500); is(!!para && await shows(+para[1]), 'the piece that is spoken is on the page: ' + lastSaid.slice(0, 20)); await nap(900); is((await mine()).o > 0, 'and the place is saved');
    await size(360, 640); await nap(400); same(await js(`${listen}.getAttribute('aria-pressed')`), 'true', 'a turned screen does not end the reading'); await size(480, 768); await nap(300);
    same(await js(`${id('voices')}.hidden`), false, 'Voices shows after the first Play'); same(await spotOf(), playAt, 'and Play stays where it was');
    await js(`${id('next')}.click()`); same(await lit(), '', 'no sentence is shown'); same(await js(`${id('wait')}.hidden`), true, 'nothing is said at the top when nothing reads'); same(await js('[T.stopped, ' + listen + '.getAttribute("aria-pressed")]'), [1, 'false'], 'turning the page by hand ends the reading');
    await js(`${listen}.click()`); await heardSay({ ready: true, max: 4000 }); await heardSay({ start: (await spoken())[0].id }); same((await spoken()).length, 3, 'it goes on from the page that is shown'); await js(`${listen}.click()`); same(await js('T.stopped'), 2, 'Play again is Pause');
    await js(`${listen}.click()`); await heardSay({ fail: 'no_voice' }); is((await text('card')).includes('No voice for the language of this book (en)'), 'a missing voice is explained'); same(await js(`${listen}.getAttribute('aria-pressed')`), 'false', 'and Play is back'); await js('back()');
    await js(`${listen}.click()`); await heardSay({ fail: 'network_only' }); is((await text('card')).includes('does not use one'), 'online voices are refused with a reason'); await js('back()');
    await js(`${listen}.click()`); await heardSay({ ready: true, max: 4000 }); await js('window.idleMs = 300'); await run(400); const over = await st(); same(over.chap, 1, 'it goes on in the next chapter'); await nap(600); same(await stays(), false, 'the screen may sleep ten minutes after the last piece, not never'); await js('window.idleMs = 0');
    same([over.page, (await mine()).done, await js(`${listen}.getAttribute('aria-pressed')`)], [over.pages - 1, true, 'false'], 'a book that was read to the end is finished'); await js(`${id('home')}.click()`); await js('while (back()); 1');
    {
    const on2 = () => js(`${listen}.getAttribute('aria-pressed') === 'true'`), play = async () => { await js(`${listen}.click()`); await heardSay({ ready: true, max: 4000 }); }, go = async i => heardSay({ start: (await spoken())[i].id }), end = async i => heardSay({ done: (await spoken())[i].id }), reopen = async (place, book) => { await js('while (back()); 1'); await putPlace(place || {}); await load(); await js((book || '') + '; Shelf.openBook(T.books[0])'); await idle(); };
    const visible = t => js(`(() => { const r = document.createRange(), w = document.createTreeWalker(${id('c')}, 4); let n; while ((n = w.nextNode())) { const i = n.data.replace(/\\u00ad/g, '').indexOf(${JSON.stringify(t)}); if (i >= 0) { r.setStart(n, 0); r.setEnd(n, 1); const b = r.getClientRects()[0]; return b.left >= 0 && b.right <= innerWidth; } } return null; })()`);

    // The text is larger, smaller or in another typeface, and the piece that is spoken stays on the page. A turn by hand after it still ends the reading.
    await reopen(); await play(); for (let i = 0; i < 14; i++) await go(i); const now14 = (await spoken())[13].t;
    /* Its start, or its end when the clock has turned the page in the middle of it. */ const block = /^Paragraph \d+\./.test(now14) ? now14 : (await spoken())[12].t; for (const b of ['larger', 'larger', 'larger', 'smaller']) { await js(`${id(b)}.onclick()`); await nap(60); is(await on2() && (await visible(block.slice(0, 12)) || await visible(block.slice(-12))), 'reading goes on in ' + b + ' type'); }
    await js(`document.querySelector('[data-f=vollkorn]').click()`); await go(14); await go(15); is(await on2(), 'a piece that starts while the typeface loads does not end it'); await until(`JSON.parse(state()).font === 'vollkorn'`); await nap(60); is(await on2(), 'nor the new typeface'); { const q = (await spoken()), k = /^Para/.test(q[15].t) ? 15 : 14; is(await visible(q[k].t.slice(0, 13)), 'and the page follows'); }
    await size(360, 640); await js(`${id('next')}.click()`); same(await on2(), false, 'a turn by hand after a new layout ends it'); await size(480, 768); await js(`document.querySelector('[data-f=literata]').click()`); await nap(200);

    // Where the person goes wins, from the first moment on.
    parts['b.html'] = { html: '<p>Second part here. It has words.</p>', wait: 400 }; parts['a.html'] = { html: '<p>First part. Two sentences.</p>' };
    await reopen(); await js('T.stopped = 0'); await play(); await go(0); await go(1); await js(`${id('contents')}.onclick()`); same(await on2(), true, 'a look at the contents does not end it'); await js(`[...document.querySelectorAll('#list button')].find(b => b.textContent === 'Two').click()`); same([await on2(), await js('T.stopped')], [false, 1], 'a jump ends it at once, while the chapter still loads'); await end(1); await idle(); same((await st()).chap, 1, 'and the jump arrives');
    for (const [what, how] of [['a place on the bar', 'seek.value = 900; seek.onchange()'], ['a match of the search', `onFound(0, [{ s: 1, k: 0, g: 0, a: '', m: 'Second', z: '' }], 0); document.querySelector('#hits button').click()`], ['Back', `${id('home')}.click()`]]) { await reopen(); await play(); await go(0); await js(how); same(await on2(), false, what + ' ends it at once'); await nap(450); await js(`${id('hits')}.textContent = ''`); }
    // The next chapter loads by itself, and a tap during that time ends the reading too. The place is kept when the first words are spoken.
    await reopen(); await load(); await openA(); await play(); await go(0); await go(1); await end(1); await nap(50); await js('next.click()'); same(await on2(), false, 'a turn while the next chapter loads'); await nap(700);
    await reopen(); await play(); await go(0); await go(1); await end(1); await until('JSON.parse(state()).chap === 1'); await idle(); await js('save()'); same([(await mine()).s, (await mine()).done], [0, false], 'a chapter that was only opened by the reading is not yet the place'); await until('T.spoke.length > 2'); await go(2); same([(await mine()).s, (await mine()).done], [1, true], 'it is from its first words on');

    // Until those words, closing the book keeps the old place: after a fault of the engine, after a stop, or at once. A turn by hand makes it the place.
    const opened = async hl => { await reopen({ hl: hl || [] }); await play(); await go(0); await go(1); await end(1); await until('JSON.parse(state()).chap === 1'); await idle(); await until('T.spoke.length > 2'); };
    for (const [what, how] of [['closing', '1'], ['a fault', `onSpeech({ s: T.session, err: T.spoke[2].id })`], ['a lost sound', `onSpeech({ s: T.session, stopped: 'focus' })`]]) { await opened(); await js(`${how}; while (back()); 1`); same([(await mine()).s, (await mine()).done], [0, false], what + ' before the first words keeps the old place'); }
    // After a tap on Stop the chapter on the screen is the place, also when it was still loading. But nobody read it, so the book is not finished.
    await opened(); await js(`${listen}.click(); save()`); same([(await mine()).s, (await mine()).done], [1, false], 'a stop before the first words'); await js('while (back()); 1'); same([(await mine()).s, (await mine()).done], [1, false], 'and then closing');
    await reopen(); await js('Shelf.read.open(1); Shelf.read.stopped()'); await until('JSON.parse(state()).chap === 1'); await idle(); same([(await mine()).s, (await mine()).done], [1, false], 'a stop while it loads');
    await opened(); await js('next.click(); while (back()); 1'); same([(await mine()).s, (await mine()).done], [1, true], 'a turn by hand at the end of the book counts');
    await opened(); await js('while (back()); Shelf.openBook(T.books[0])'); await idle(); await js('next.click()'); await idle(); same((await mine()).s, 1, 'and the next time it is open its places are saved as ever');

    // A selection ends the reading, and belongs to its chapter.
    const old2 = { s: 1, a: 0, b: 11, p: .9, t: 'Second part' }, word = `(() => { const r = document.createRange(), n = document.createTreeWalker(${id('c')}, 4).nextNode(); r.setStart(n, 0); r.setEnd(n, 3); const b = r.getClientRects()[0]; return [b.left + 5, b.top + 5]; })()`;
    const hold = async () => { const [x, y] = await js(word); await cdp('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x, y }] }); await nap(600); await cdp('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] }); };
    await reopen({ hl: [old2] }); await js('T.stopped = 0'); await play(); await go(0); await go(1); await hold(); same([await js(`${id('pick')}.hidden`), await on2(), await js('T.stopped')], [false, false, 1], 'a selection ends the reading'); await end(1); await nap(600); same((await st()).chap, 0, 'and no chapter comes');
    await js(`${id('pickyes')}.click()`); same((await mine()).hl.map(h => [h.s, h.t]), [[0, 'First'], [1, 'Second part']], 'the highlight is in its own chapter, and the other one stays');
    await play(); await go(0); await js(`${id('c')}.querySelector('mark.hl').click()`); same([await js(`${id('pickyes')}.textContent`), await on2()], ['Remove highlight', false], 'so does a tap on a highlight'); await js(`${id('pickno')}.click()`);
    await reopen({ hl: [old2] }); await hold(); await js('Shelf.read.open(1)'); await until('JSON.parse(state()).chap === 1'); await idle(); same([await js(`${id('pick')}.hidden`), (await mine()).hl], [true, [old2]], 'a selection does not outlive its chapter');

    // What is said: words apart at line breaks, no small letters twice, whole words, a language with an underscore. The positions are the stored ones.
    parts['a.html'] = { html: '<p>ice<br/>cream and \u00bd</p>tail<hr/>rule<p><ruby>\u6f22<rp>(</rp><rt>kan</rt><rp>)</rp></ruby>\u5b57 ends.</p><table><tr><td>\u00be</td><td>* * *</td><td>extraordinary</td></tr></table>' };
    await reopen({}, `T.tongue = 'en_US'`); await play(); same(await js('T.lang'), 'en-US', 'an underscore in the language'); for (let i = 0; i < 5; i++) { await go(i); if (i === 3) same(await lit(), '\u6f22\u5b57ends.', 'the small letters beside a word are not said, so they are not marked'); } same((await spoken()).map(x => x.t), ['ice cream and \u00bd', 'tail', 'rule', '\u6f22\u5b57 ends.', '\u00be', 'extraordinary'], 'what is said');
    is(await js(`(() => { const r = Speak.read(${id('c')}), t = ${id('c')}.textContent.replace(/\\u00ad/g, ''); return r.text.length === t.length && [...r.text].every((x, i) => x === '\\u00ad' || x === t[i]); })()`), 'the positions are those of the stored places');

    // Play on a picture after the last words goes on in the next chapter, and the page does not turn back.
    parts['p.html'] = { html: '<p><img src="p.svg"/></p>' }; parts['a.html'] = { html: '<p>The end.</p><p style="break-before:column"><img src="p.svg"/></p>' };
    await reopen(); await js('next.click()'); await nap(300); const pic = await st(); is(pic.pages > 1 && pic.page === pic.pages - 1 && pic.chap === 0, 'a page with only a picture'); await play(); await until('T.spoke.length > 0'); same([(await spoken())[0].t, (await st()).chap], ['Second part here.', 1], 'nothing is said twice');

    // The sentence that was spoken last is kept with the place of the book, so Play goes on there tomorrow. load() is a restart of the app, and opens nothing by itself.
    const at0 = async () => { await play(); await until('T.spoke.length > 0'); return (await spoken())[0].t; }, restart = async () => { await load(); await js('Shelf.openBook(T.books[0])'); await idle(); }, where = t => js(`(() => { const w = document.createTreeWalker(${id('c')}, 4); let n; while ((n = w.nextNode())) { const map = [], bare = [...n.data].filter((x, i) => x !== '\\u00ad' && map.push(i)).join(''), i = bare.indexOf(${JSON.stringify(t)}); if (i < 0) continue; const r = document.createRange(); r.setStart(n, map[i]); r.setEnd(n, map[i] + 1); const b = r.getClientRects()[0]; return b.left >= 0 && b.right <= innerWidth; } return null; })()`), sentence = async k => { for (let i = 0; i <= k; i++) await go(i); return (await spoken())[k].t; };
    const talk = Array.from({ length: 60 }, (_, i) => `Sentence number ${i} of this part is here.`).join(' '); parts['a.html'] = { html: '<p>' + talk + '</p>' }; parts['b.html'] = { html: '<p>' + talk.replace(/number/g, 'count') + '</p>' };
    await reopen(); await play(); let now5 = await sentence(5); const p5 = (await st()).page; await js(`${listen}.click()`); same(await at0(), now5, 'Stop and Play goes on at the sentence');
    await js(`${listen}.click(); while (back()); 1`); await js('Shelf.openBook(T.books[0])'); await idle(); same(await at0(), now5, 'also after the book was closed'); await js(`${listen}.click()`); await restart(); same([(await st()).page, await at0()], [p5, now5], 'and after a restart of the app');
    // Nobody tapped Stop: the app was ended while it read. A few seconds may be lost, and no more.
    await reopen(); await play(); now5 = await sentence(4); await nap(5300); await load(); await js('Shelf.openBook(T.books[0])'); await idle(); same(await at0(), now5, 'the app was ended in the middle of it');
    // The moment in the sound of the sentence is kept with it, for each book its own. The key names the sound, and Android compares it.
    const K1 = 'a'.repeat(32) + '.5000', K2 = 'b'.repeat(32) + '.6000', now0 = async () => { const p = (await spoken())[0]; return [p.t, p.ms, p.key]; }, atMs = (ms, key) => js(`T.at = { id: T.spoke[T.last].id, ms: ${ms}, key: '${key}' }`), upTo = async k => { const t = await sentence(k); await js('T.last = ' + k); return t; }, openB = async i => { await js(`while (back()); Shelf.openBook(T.books[${i}])`); await idle(); };
    await reopen(); await play(); now5 = await upTo(5); await atMs(2345, K1); await js(`${listen}.click(); T.at = null`); await at0(); same(await now0(), [now5, 2345, K1], 'Stop and Play goes on in the middle'); await js(`${listen}.click()`); await restart(); await at0(); same(await now0(), [now5, 2345, K1], 'and after a restart');
    await atMs(0, K1).catch(() => {}); await reopen(); await play(); now5 = await upTo(4); await atMs(1111, K1); await js('save()'); await atMs(2222, K1); await nap(10300); await load(); await js('Shelf.openBook(T.books[0])'); await idle(); await at0(); same(await now0(), [now5, 2222, K1], 'ended while it read: the last look, ten seconds ago at most');
    await reopen(); await play(); now5 = await upTo(3); await js('save()'); await heardSay({ stopped: 'screen', id: (await spoken())[3].id, ms: 777, key: K1 }); await restart(); await at0(); same(await now0(), [now5, 777, K1], 'Home');
    if (await js('T.books.length > 1 && T.books[1].kind !== "pdf"')) {
      await reopen(); await play(); const inA = await upTo(5); await atMs(1500, K1); await js(`${listen}.click(); T.at = null`); await openB(1); await play(); const inB = await upTo(2); await atMs(900, K2); await openB(0); await js('T.at = null');
      await at0(); same(await now0(), [inA, 1500, K1], 'the first book goes on at its own moment'); await js(`${listen}.click()`); await openB(1); await at0(); same(await now0(), [inB, 900, K2], 'and the second at its own'); await js(`${listen}.click()`); await load(); await openB(1); await at0(); same(await now0(), [inB, 900, K2], 'also after a restart'); await js(`${listen}.click()`); await openB(0); await at0(); same(await now0(), [inA, 1500, K1], 'both of them');
    } else is(false, 'the test shelf has two books');
    await reopen(); await play(); await upTo(3); await atMs(1500, K1); await js(`${listen}.click(); T.at = null; ${id('next')}.onclick()`); await nap(800); await restart(); await at0(); same((await now0()).slice(1), [0, ''], 'a turn by hand forgets the moment too');
    await reopen(); await play(); now5 = await upTo(5); await atMs(2345, K1); await js(`${listen}.click(); T.at = null`); await nap(300); broken = true; await restart(); is((await text('c')).includes('could not be read'), 'the chapter cannot be read this time'); await js('save()'); broken = false; same(errors.splice(0), ['chapter failed Error: missing a.html'], 'and only that is an error'); await restart(); await at0(); same(await now0(), [now5, 2345, K1], 'and the next time it goes on at its moment');
    // Home: the page saves first, and one more sentence can begin before the voice stops. Timers stand still then, so nothing but the end of the reading saves it.
    await reopen(); await play(); await sentence(2); await js('save()'); await go(3); now5 = (await spoken())[3].t; await heardSay({ stopped: 'screen' }); await restart(); same(await at0(), now5, 'the last sentence before the app left the screen');
    // On a later page, and in another layout. The sentence is always on the page that opens, and on the page that Play shows.
    await reopen(); await play(); let i9 = 0; while ((await st()).page < 1) await go(i9++); await go(i9++); now5 = await sentence(i9); await js(`${listen}.click()`); await size(320, 480); await nap(200); await js('save()'); await restart(); is(await where(now5), 'a smaller screen opens at the page of the sentence: ' + now5); same(await at0(), now5, 'and Play says it');
    await js(`${listen}.click()`); for (let i = 0; i < 4; i++) await js(`${id('larger')}.onclick()`); same(await at0(), now5, 'larger letters'); await go(0); is(await where(now5), 'and its page shows'); await js(`${listen}.click()`); for (let i = 0; i < 4; i++) await js(`${id('smaller')}.onclick()`); await size(480, 768);
    // Whoever goes somewhere else means it, also when it leads back to the same page. A selection is no move.
    for (const [what, how] of [['a turn and back', `${id('next')}.onclick(); ${id('prev')}.onclick()`], ['a jump in the contents', `[...document.querySelectorAll('#list button')].find(b => b.textContent === 'One').click()`], ['the bar', 'seek.value = 0; seek.onchange()'], ['a match of the search', `onFound(0, [{ s: 0, k: 0, g: 0, a: '', m: 'Sentence', z: '' }], 0); document.querySelector('#hits button').click()`]]) {
      await reopen(); await play(); now5 = await sentence(3); await js(`${listen}.click()`); await js(`${id('contents')}.onclick()`); await js(how); await nap(100); await idle(); await nap(800); same((await mine()).said, undefined, what + ' forgets the sentence'); await restart(); same((await at0()).slice(0, 17), 'Sentence number 0', what + ' starts at the page'); await js(`${id('hits')}.textContent = ''`);
    }
    // A swipe that leads nowhere forgets nothing: before the first page, and while the book still opens.
    await reopen(); await play(); now5 = await sentence(3); await js(`${listen}.click(); ${id('prev')}.onclick()`); await nap(800); await restart(); same(await at0(), now5, 'a turn before the first page');
    await js(`${listen}.click()`); await load(); await js(`Shelf.openBook(T.books[0]); ${id('next')}.onclick()`); await idle(); same(await at0(), now5, 'a turn while the book opens');
    await reopen({ s: 1, said: { s: 1, a: 100000 } }); await js('save()'); same([(await st()).page, (await mine()).done, (await mine()).said], [0, false, undefined], 'a damaged sentence moves nothing'); is((await st()).pages > 1, 'in a chapter of several pages');
    // The chapter is over, and the book was closed before the first words of the next: the last sentence is the place. After a tap on Stop there, the next chapter is.
    parts['a.html'] = { html: '<p>First part. Two sentences.</p>' }; await opened(); await js('while (back()); 1'); await restart(); same([(await st()).chap, await at0()], [0, 'Two sentences.'], 'closed between two chapters'); await opened(); await js(`${listen}.click()`); await restart(); same([(await st()).chap, (await at0()).slice(0, 16)], [1, 'Sentence count 0'], 'stopped between two chapters');
    await reopen({ said: { s: 1, a: 45 } }); same(await at0(), 'First part.', 'a sentence of another chapter is not used');
    parts['b.html'] = { html: '<p>Second part here. It has words.</p>' };

    // Parts without words are not opened, and a book without any says so and stays where it is.
    parts['p.html'] = { html: '<p><img src="p.svg"/></p>' }; parts['a.html'] = { html: '<p>Only this.</p>' };
    await reopen({}, `T.parts = ['a', 'p', 'p', 'b']`); await play(); await go(0); await end(0); await until('T.spoke.length > 1'); same([(await st()).chap, (await spoken())[1].t], [3, 'Second part here.'], 'past two parts with only pictures');
    await reopen({ s: 1 }, `T.parts = ['p', 'p', 'p']`); await play(); await until(`!${id('card')}.hidden`); is((await text('card')).startsWith('Nothing to read aloud here.'), 'a book of pictures says so'); same([(await st()).chap, (await mine()).s, (await mine()).done, await on2()], [1, 1, false, false], 'and stays where it was, unfinished');

    // The Voices card.
    const TIP = 'Robot voice? Get a better one, free and offline: 1. Install SherpaTTS from F-Droid. 2. Open it once so it can grab a voice. 3. Tap Choose voice below, then pick SherpaTTS.', labels = () => js(`[...document.querySelectorAll('#card button')].map(b => b.textContent)`);
    // One tap on the line at the top stops the reading, and the bars stay away.
    parts['a.html'] = undefined; await reopen(); await js(`${listen}.click()`); await heardSay({ ready: true, max: 4000 }); await heardSay({ start: (await spoken())[0].id }); const halts = await js('T.stopped || 0'); await tap(id('wait'));
    same(await js(`[T.stopped, ${id('top')}.hidden, ${id('wait')}.hidden, ${listen}.getAttribute('aria-pressed')]`), [halts + 1, true, true, 'false'], 'one tap at the top stops it');
    // A long chapter paints only the pages near the one that shows, and what is hidden still answers for its place.
    parts['a.html'] = { html: '<div><section>' + Array.from({ length: 400 }, (_, i) => `<p>Number ${i}. The tide came in slowly and the harbor lights answered one another across the water, and nobody spoke.</p>`).join('') + '</section></div>' }; await reopen();
    const painted = () => js(`(() => { const all = [...document.querySelectorAll('#c p')], v = document.getElementById('view').getBoundingClientRect(), on = p => [...p.getClientRects()].some(r => r.right > v.left && r.left < v.right); return [all.length, all.filter(p => getComputedStyle(p).visibility === 'visible').length, all.filter(p => on(p) && getComputedStyle(p).visibility !== 'visible').length]; })()`);
    const few = async what => { const [all, seen, lost] = await painted(); is(all === 400 && seen > 0 && seen < 100 && lost === 0, what + ': ' + [all, seen, lost]); };
    await few('the first page'); for (let i = 0; i < 5; i++) await js(`${id('next')}.onclick()`); await nap(300); await few('five pages on'); const far = await st();
    await js(`(() => { const s = ${id('seek')}; s.value = 400; s.dispatchEvent(new Event('input')); s.dispatchEvent(new Event('change')); })()`); await nap(500); await few('a jump'); is((await st()).page !== far.page, 'the jump moved');
    // Where the next page starts, asked of the real layout, and the turn in the middle of a piece that the clock makes. Long waits are cut short here.
    await js(`(() => { const s = ${id('seek')}; s.value = 0; s.dispatchEvent(new Event('input')); s.dispatchEvent(new Event('change')); })()`); await nap(400);
    const edges = []; for (let i = 0; i < 6; i++) { edges.push(await js(`Shelf.read.pageOf(Shelf.read.edge()) - Shelf.read.where().page`)); await js(`${id('next')}.onclick()`); await nap(60); } same(edges, [1, 1, 1, 1, 1, 1], 'the edge is on the next page');
    await js(`(() => { const s = ${id('seek')}; s.value = 400; s.dispatchEvent(new Event('input')); s.dispatchEvent(new Event('change')); })()`); await nap(500);
    // A picture that comes late and that nobody waits for pushes the text pages away. No text on the page may stay hidden.
    await js(`(() => { const i = new Image(); i.style.cssText = 'display:block;height:500px'; const p = document.querySelectorAll('#c p')[0]; p.parentNode.insertBefore(i, p); for (let k = 0; k < 6; k++) { const d = i.cloneNode(); p.parentNode.insertBefore(d, p); } i.src = '/book/x/late.svg'; })()`); await nap(600); await few('a late picture');
    await js('T.explore = true'); await js(`${id('next')}.onclick()`); await nap(300); same((await painted())[1], 400, 'a screen reader that starts in the middle of a chapter gets all of it at the next turn'); await js('T.explore = false');
    await js('T.explore = true'); await size(640, 360); await nap(500); same((await painted())[1], 400, 'a screen reader gets the whole chapter'); await js('T.explore = false'); await size(480, 768); await nap(500);
    await size(640, 360); await nap(500); await few('a turned screen'); await size(480, 768); await nap(500);
    // Text of its own next to blocks, boxes in boxes, a hidden block and floats: whatever is on the page shows, on every page.
    parts['a.html'] = { html: Array.from({ length: 60 }, (_, i) => `<div>Loose words ${i} that stand beside a block and go on for a while so that they fill a line or two.<p>Number ${i}. The tide came in slowly and the harbor lights answered one another across the water.</p></div><section><div><p style="display:none">Gone</p><p style="float:right;width:40%">A float ${i}</p><p>Inner ${i}. Nobody spoke for a long while after that, and the water was still.</p></div></section><ul><li>First ${i}</li><li>Second ${i}</li></ul>`).join('') }; await reopen();
    const gone = () => js(`(() => { const v = document.getElementById('view').getBoundingClientRect(), w = document.createTreeWalker(document.getElementById('c'), 4), bad = []; let n; while ((n = w.nextNode())) { if (!/\\S/.test(n.data)) continue; const r = document.createRange(); r.selectNodeContents(n); if ([...r.getClientRects()].some(q => q.width && q.right > v.left && q.left < v.right) && getComputedStyle(n.parentNode).visibility !== 'visible') bad.push(n.data.slice(0, 20)); } return bad; })()`);
    await js(`document.head.appendChild(Object.assign(document.createElement('style'), { id: 'noslide', textContent: '#c.turn{transition:none!important}' })); 1`); const many = (await st()).pages, missing = [], edges2 = [];
    // Where a page starts, found the slow way, letter run by letter run from the start of the chapter.
    const slow = () => js(`(() => { const c = document.getElementById('c'), p = Shelf.read.where().page + 1, pg = q => Math.floor((q.left - c.getBoundingClientRect().left + 1) / innerWidth), w = document.createTreeWalker(c, 4), r = document.createRange(); let n, seen = 0; while ((n = w.nextNode())) { const d = n.data, bare = d.replace(/\\u00ad/g, '').length; if (/\\S/.test(d)) { r.selectNodeContents(n); const q = r.getClientRects(); if (q.length && pg(q[q.length - 1]) >= p) { for (let i = 0, k = 0; i < d.length; i++) { r.setStart(n, i); r.setEnd(n, i + 1); const b = r.getClientRects()[0]; if (b && pg(b) >= p) return [seen + k, Shelf.read.edge()]; if (d[i] !== '\\u00ad') k++; } } } seen += bare; } return [seen, Shelf.read.edge()]; })()`); for (let i = 0; i < many - 1; i++) { missing.push(...await gone()); const [x, y] = await slow(); if (Math.abs(x - y) > 1) edges2.push([i, x, y]); await js(`${id('next')}.onclick()`); await nap(15); } is(many > 15, 'a chapter of many pages: ' + many); await nap(300); same([...missing, ...await gone()], [], 'no text on a page is hidden'); same(edges2, [], 'the quick search finds the same start of every page');
    // Tables put text out of the order of the pages: the cells of a row stand side by side over many pages, and a very wide one runs over the pages after it.
    const some = (n, f) => Array.from({ length: n }, (_, i) => f(i)).join(''), line = i => `<p>Line ${i}. The <i>tide</i> came in <b>slowly</b> and the harbor lights <em>answered</em> one another across the water.</p>`;
    for (const [what, html, whole] of [['a tall row', line(0) + `<table><tr><td>${some(60, line)}</td><td>${some(60, line)}</td><td>${some(20, line)}</td></tr></table>` + some(40, line), false], ['a wide table', some(8, i => some(4, line) + `<table><tr>${some(8, k => `<td>Unbreakable${'x'.repeat(40)}${k}</td>`)}</tr></table>` + some(6, line)), true]]) {
      parts['a.html'] = { html }; await reopen(); await js(`document.getElementById('noslide') || document.head.appendChild(Object.assign(document.createElement('style'), { id: 'noslide', textContent: '#c.turn{transition:none!important}' })); 1`);
      const n = (await st()).pages, lost = [], off = []; for (let i = 0; i < n - 1; i++) { lost.push(...await gone()); const [x, y] = await slow(); if (Math.abs(x - y) > 1) off.push([i, x, y]); await js(`${id('next')}.onclick()`); await nap(15); }
      is(n > 8, what + ' has many pages: ' + n); same(lost.slice(0, 3), [], what + ' hides no text'); same(off.slice(0, 3), [], what + ' keeps the right place on every page'); is(await js(`${id('view')}.classList.contains('dim')`) === !whole, what + (whole ? ' is painted whole' : ' still hides what is far'));
    }
    await js(`document.getElementById('noslide').remove()`);
    // Words without an end of a sentence: a piece has to run over the end of the page, and the clock turns it. Long waits are cut short here.
    parts['a.html'] = { html: '<p>' + 'the tide came in slowly and nobody spoke '.repeat(80) + '</p>' }; await reopen(); await js(`(() => { const real = setTimeout; window.setTimeout = (f, ms) => real(f, ms > 900 ? ms / 40 : ms); })()`);
    const was = (await st()).page; await js(`${listen}.click()`); await heardSay({ ready: true, max: 4000 }); let turnedAt = was;
    for (let i = 0; i < 10 && (await st()).page === was; i++) { await heardSay({ start: (await spoken())[i].id }); turnedAt = (await st()).page; await nap(700); }
    same([turnedAt, (await st()).page > was], [was, true], 'the page turns in the middle of a piece');
    parts['a.html'] = undefined; await reopen(); await js(`${listen}.click()`); await at(240, 400); await tap(id('voices')); const BACK = '\n\nChoose voice opens the settings of Android. The Back button of your device brings you here again.'; same(await js(`${id('card')}.firstChild.textContent`), 'Voices\nGetting the voice ready\u2026\n\n' + TIP + BACK, 'the state, the tip and the way back');
    const mainly = () => js(`[...document.querySelectorAll('#card button.yes')].map(b => b.textContent)`); same(await mainly(), ['Choose voice'], 'a voice has to be chosen while none has spoken');
    await js('back()'); await heardSay({ ready: true, max: 4000 }); await heardSay({ start: (await spoken())[0].id }); await at(240, 400); await tap(id('voices')); is((await text('card')).includes('A voice works on this device already.'), 'a voice that spoke is enough'); same(await mainly(), ['Close'], 'and Close comes first'); same(await labels(), ['Choose voice', 'F-Droid', 'Google Cloud voice', 'Close'], 'its buttons'); await shot('voices');
    await heardSay({ ready: true, max: 4000 }); await go(0); is((await text('card')).includes('Reading aloud.'), 'the card hears that it reads'); await tap(button('Choose voice')); is(await js(`T.calls.some(c => c[0] === 'chooseVoice') && ${id('card')}.hidden`), 'Choose voice');
    await tap(id('voices')); await tap(button('F-Droid')); same(await js(`T.calls.filter(c => c[0] === 'link').pop()`), ['link', 'sherpa'], 'F-Droid'); await js('T.bare = true'); await tap(id('voices')); await tap(button('Choose voice')); is((await text('card')).includes('no settings for voices'), 'a device without them'); await js('back()'); await tap(id('voices')); await tap(button('F-Droid')); is((await text('card')).includes('no browser'), 'or without a browser'); await js('back()'); await js('T.bare = false');
    await js('T.old = true'); await tap(id('voices')); same(await labels(), ['Google Cloud voice', 'Close'], 'an older device with a voice that speaks has nothing to choose'); is((await text('card')).includes('then Text-to-speech output.') && !(await text('card')).includes('Choose voice'), 'and the card says where to change it'); is(!(await text('card')).includes('Sherpa'), 'nor its name'); await js('back()'); await js('T.old = false'); same(await on2(), true, 'a look at the card does not end the reading');
    for (const [w, h] of [[320, 568], [640, 360]]) { await size(w, h); is(await js(`[...document.querySelectorAll('#top button')].every(b => { const r = b.getBoundingClientRect(); return !r.width || r.left >= 0 && r.right <= innerWidth; })`), 'the bar holds Voices at ' + w); await shot('aloud-bar-' + w); await tap(id('voices')); is(await js(`(r => r.top >= 0 && r.bottom <= innerHeight && ${id('card')}.scrollWidth <= ${id('card')}.clientWidth)(${id('card')}.getBoundingClientRect())`), 'the card fits at ' + w); await shot('voices-' + w); await js('back()'); } await size(480, 768);

    // The card of the Google voice. Its buttons only ask for windows of Android, and the fingerprint is there before any key.
    const card = () => text('card'), asked = () => js(`T.calls.filter(c => c[0] === 'googleAsk').map(c => c[1])`), google = g => js(`T.google = ${JSON.stringify(g)}; onGoogle()`);
    await js('T.google = {}'); await tap(id('voices')); await tap(button('Google Cloud voice')); same(await labels(), ['Turn on', 'Add a key', 'Copy SHA-1', 'Change the limit', 'Close'], 'before there is a key');
    is(/Off\. It needs a key/.test(await card()) && (await card()).includes('Package name: io.github.abe238.reader') && (await card()).includes('SHA-1: AB:AB:') && (await card()).includes('0 of 3,500,000 characters, on this device only'), 'what it says: ' + await card()); await shot('google-off');
    for (const l of ['Turn on', 'Add a key', 'Copy SHA-1', 'Change the limit']) await tap(button(l)); same(await asked(), ['on', 'key', 'copy', 'limit'], 'and what it asks for'); is(await js(`!${id('card')}.hidden`), 'the card stays'); same(await js(`T.calls.filter(c => /key|consent/i.test(c[0])).length`), 0, 'the page never holds a key');
    await google({ on: true, key: true, used: 1234567, limit: 3000000, size: 5 * 1048576 }); same(await labels(), ['Turn off', 'Change the key', 'Copy SHA-1', 'Change the limit', 'Remove key', 'Delete all clips', 'Close'], 'it hears what was decided'); is((await card()).includes('1,234,567 of 3,000,000') && (await card()).includes('5.0 MB'), 'with the count'); await shot('google-on');
    await js(`T.calls = []`); for (const l of ['Turn off', 'Change the key', 'Remove key', 'Delete all clips']) await tap(button(l)); same(await asked(), ['off', 'key', 'remove', 'clear'], 'the other buttons');
    for (const [w, h] of [[320, 568], [640, 360]]) { await size(w, h); is(await js(`(r => r.top >= 0 && r.bottom <= innerHeight && ${id('card')}.scrollWidth <= ${id('card')}.clientWidth)(${id('card')}.getBoundingClientRect())`), 'the card of Google fits at ' + w); await shot('google-' + w); } await size(480, 768);
    await js('back()'); await js('onGoogle()'); is(await js(`${id('card')}.hidden`), 'a late answer does not open it again');
    // While it reads, the count shows. A failure is explained, and the voice of the device goes on.
    await reopen(); await js('T.google = { used: 1234567 }'); await js(`${listen}.click()`); same(await js('T.device'), false, 'Play may use Google'); await heardSay({ ready: true, max: 1200, voice: 'en-US-Wavenet-A' }); await go(0); same(await js(`[${id('wait')}.hidden, ${id('wait')}.textContent]`), [false, 'Google voice, 1,234,567 characters used this month'], 'the small line'); await shot('google-reads'); await end(0);
    const lost = (await spoken())[1].t; await heardSay({ fallback: 'no_answer', id: (await spoken())[1].id }); is((await card()).startsWith('Google did not answer. The voice of your device reads on until the next Play.'), 'why: ' + await card()); same(await js(`[T.device, ${id('wait')}.textContent]`), [true, 'Getting the voice ready\u2026'], 'the other voice'); await shot('google-fell'); await js('back()');
    same(await on2(), true, 'it goes on'); await heardSay({ ready: true, max: 4000, voice: 'x' }); same((await spoken())[0].t, lost, 'with the piece that failed'); await go(0); same(await js(`${id('wait')}.textContent`), 'Reading aloud', 'and no count'); await js(`${listen}.click()`);
    delete parts['b.html']; delete parts['p.html']; await js('while (back()); 1'); wrapped = true;
    }

    // ---- keys
    const press2 = async (key, code, shift) => { for (const type of ['keyDown', 'keyUp']) await cdp('Input.dispatchKeyEvent', { type, key, code: key, windowsVirtualKeyCode: code, nativeVirtualKeyCode: code, modifiers: shift ? 8 : 0, text: type === 'keyDown' && code === 13 ? '\r' : undefined }); await nap(120); };
    await putPlace({}); await openA(); await press2('ArrowRight', 39); same((await st()).page, 1, 'an arrow key turns the page'); await press2('PageUp', 33); same((await st()).page, 0, 'and back'); await press2('Enter', 13); same(await js(`[${id('top')}.hidden, document.activeElement.id]`), [false, 'home'], 'Enter shows the bars'); is(await js(`getComputedStyle(document.activeElement).outlineStyle !== 'none'`), 'and the focus can be seen'); await press2('Enter', 13); is(await js(`${id('reader')}.hidden`), 'Enter on the arrow closes the book');
    await tap(tabOf('servers')); await tap(press('servers', 'Add a book server')); for (let i = 0; i < 9; i++) { await press2('Tab', 9); is(await js(`${id('card')}.contains(document.activeElement)`), 'Tab stays in the question'); } await press2('Tab', 9, true); is(await js(`${id('card')}.contains(document.activeElement)`), 'also backward');
    await at(20, 740); is(await js(`!${id('card')}.hidden`), 'a tap beside a form keeps it'); await js('back()'); await tap(tabOf('here')); await js(`Shelf.card({ text: 'x' })`); await at(20, 740); is(await js(`${id('card')}.hidden && ${id('veil')}.hidden`), 'a tap beside a plain question closes it');
    await js(`window.heard = []; new MutationObserver(() => heard.push(${id('said')}.textContent)).observe(${id('said')}, { childList: true })`); await tap(tabOf('free')); await js(`document.querySelector('#free input').value = 'zz'; document.querySelector('#free form').onsubmit(new Event('x'))`); await answer(feed('Books', [entry('book', 'Far', [{ h: 'f1', label: '', size: 4e6 }], { id: 'f' })], 'g9')); await tap(`document.querySelector('#free .sign')`); await tap(tabOf('here')); await answer({ state: 'error', code: 'no_answer', message: 'The server stopped answering.' }); same(await js('heard.pop()'), 'The server stopped answering.', 'a failed download is heard on another tab'); await js('back()'); await tap(tabOf('free')); await js('while (back()); 1'); await tap(tabOf('here'));

    // ---- small and wide screens
    for (const [w, h] of [[320, 568], [640, 360], [1280, 800]]) {
      await size(w, h); const whole = async (sel, what) => same(await js(`[...document.querySelectorAll('${sel}')].filter(e => e.offsetParent).filter(e => { const r = e.getBoundingClientRect(); return r.left < -.5 || r.right > innerWidth + .5 || e.scrollWidth > e.clientWidth + 1; }).map(e => (e.id || e.className || e.tagName) + ' ' + e.textContent.slice(0, 20))`), [], `${what} fits at ${w}x${h}`);
      for (const t of ['favs', 'servers', 'free', 'here']) { await tap(tabOf(t)); await whole('#library,.bar button,.bar h1,#tabs,#tabs button,.sub button,#now .side,.all,.rows button,.seek button', t); await shot(`fit-${t}-${w}`); }
      is(await js(`(() => { const r = document.createRange(); r.selectNodeContents(document.querySelector('#library h1')); return r.getBoundingClientRect().right + 4; })() <= ${id('offline')}.getBoundingClientRect().left`), 'the title is clear of Offline at ' + w); await tap(tabOf('free')); is((await text('free')).includes('tap EPUB or EPUB3'), 'it says what to tap on a website'); await js(`document.querySelector('#free .hint').scrollIntoView()`); await shot('hint-' + w); await tap(tabOf('here'));
      await tap(id('heart')); await whole('.bar button,.bar h1', 'picking'); await tap(id('heart')); await tap(id('info')); await whole('#about,.bar button,#about button', 'About'); is(await js(`${id('closeabout')}.getBoundingClientRect().top >= 0`), 'About can be closed'); await shot('fit-about-' + w); await js('back()');
      await tap(tabOf('servers')); await tap(press('servers', 'Add a book server')); await whole('#card,#card input,#card button', 'a card'); is(await js(`${id('card')}.getBoundingClientRect().bottom <= innerHeight`), 'a card stays on the screen'); await shot('fit-card-' + w); await js('back()');
      await tap(tabOf('here')); await tap(`document.querySelector('#grid .book')`); await idle(); await at(w / 2, h / 2); await whole('#top,#top button,#sheet,#sheet button,#sheet input', 'the reader'); is(await js(`${id('sheet')}.getBoundingClientRect().top >= ${id('top')}.getBoundingClientRect().bottom - 1`), 'the two bars do not overlap'); await shot('fit-reader-' + w); await js('while (back()); 1');
    } await size(480, 768);

    // ---- an empty shelf
    await js(`T.books = []; T.save(); localStorage.removeItem('s:places')`); await load(); await tap(tabOf('here')).catch(() => {});
    is((await js(`${id('empty')}.innerText`)).startsWith('Your library is empty'), 'the empty shelf'); await shot('empty');
    await tap(id('addbig')); await tap(id('sample')); same(await js(`T.calls.filter(c => /^add/.test(c[0])).map(c => c[0])`), ['addBooks', 'addSample'], 'its buttons'); await tap(id('findfree')); same(await js('Shelf.tab()'), 'free', 'find free books');
    same(errors, [], 'no errors on the page');
  } catch (e) { failed++; console.error('FAIL ' + e.stack); }
  clearTimeout(quit); chrome.kill(); await new Promise(r => { chrome.on('exit', r); setTimeout(r, 3000); });
  fs.rmSync(dir, { recursive: true, force: true, maxRetries: 5, retryDelay: 200 });
  console.log(`${done} checks, ${failed} failed`); process.exit(failed ? 1 : 0);
})();
