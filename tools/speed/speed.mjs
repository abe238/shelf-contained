// Compares this code with the release before on a real device: node tools/speed/speed.mjs SERIAL OLD_VERSION [ROUNDS]
// Both are debug copies made with copy.gradle: the old one with the suffix .base, this code with .bench. Install both, and allow them to read files.
// It opens the same book with one very long chapter in each, by turns, ten times, and writes what each round measured to tools/speed/result.txt, which tools/speed/gate.sh judges.
import { execFileSync } from 'node:child_process';
import { writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
const [serial, old, rounds = 10] = process.argv.slice(2), here = fileURLToPath(new URL('.', import.meta.url)), ADB = process.env.ADB || 'adb', PORT = 9334, ID = 'io.github.abe238.reader';
if (!serial || !old) { console.error('speed.mjs: give the serial of the device and the version of the old copy'); process.exit(1); }
const adb = (...a) => execFileSync(ADB, ['-s', serial, ...a], { encoding: 'utf8', timeout: 30000 }), nap = ms => new Promise(r => setTimeout(r, ms));
const median = a => a.slice().sort((x, y) => x - y)[a.length >> 1];
async function page(expression) {
  const t = (await (await fetch(`http://127.0.0.1:${PORT}/json`)).json())[0], ws = new WebSocket(t.webSocketDebuggerUrl);
  await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = () => no(new Error('no connection to the page')); });
  const r = await new Promise((ok, no) => { setTimeout(() => no(new Error('the page did not answer')), 40000).unref(); ws.onmessage = m => ok(JSON.parse(m.data)); ws.onclose = () => no(new Error('the link went away')); ws.send(JSON.stringify({ id: 1, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } })); });
  ws.close(); if (!r.result || r.result.exceptionDetails) throw new Error(JSON.stringify(r).slice(0, 300)); return r.result.result.value;
}
// A turn ends with the second frame after it, so the work of drawing is in it. The chapter is left and opened again for the time to open it.
const RUN = `(async () => {
  const id = x => document.getElementById(x), nap = ms => new Promise(r => setTimeout(r, ms)), st = () => JSON.parse(state()), frames = () => new Promise(r => requestAnimationFrame(() => requestAnimationFrame(r)));
  const until = async f => { for (let i = 0; i < 2000; i++) { if (f()) return; await nap(10); } throw new Error('waited 20 s: ' + state()); };
  const seek = v => { const s = id('seek'); s.value = v; s.dispatchEvent(new Event('input')); s.dispatchEvent(new Event('change')); };
  await until(() => !st().busy && st().pages > 100); seek(300); await nap(1200);
  const turns = []; for (let i = 0; i < 10; i++) { const t = performance.now(); id('next').onclick(); await frames(); turns.push(performance.now() - t); await nap(500); }
  seek(1000); await until(() => !st().busy); await nap(800); const open = [];
  for (let n = 0; n < 3; n++) {
    while (st().chap === 0) { id('next').onclick(); await nap(300); } await nap(800); while (st().page > 0) { id('prev').onclick(); await nap(300); }
    const t = performance.now(); id('prev').onclick(); await until(() => st().chap === 0 && !st().busy); await frames(); open.push(performance.now() - t); await nap(600);
  }
  return { turns, open };
})()`;
const got = { base: [], bench: [] };
adb('push', here + 'long.epub', '/sdcard/Download/shelf-speed.epub');
try {
  for (let i = 0, lost = 0; i < rounds; i++) for (const k of i % 2 ? ['bench', 'base'] : ['base', 'bench']) for (let done = false; !done;) try {
    const n = `${ID}.${k}`; adb('shell', `am force-stop ${n}; am start -W -a android.intent.action.VIEW -t application/epub+zip -d file:///sdcard/Download/shelf-speed.epub -n ${n}/${ID}.MainActivity`); await nap(5000);
    const pid = adb('shell', 'ps').split(/\r?\n/).map(l => l.trim().split(/\s+/)).find(w => w[w.length - 1] === n)[1];
    adb('forward', `tcp:${PORT}`, `localabstract:webview_devtools_remote_${pid}`);
    const r = await page(RUN), about = adb('shell', `dumpsys meminfo ${n}`), memory = +/TOTAL\s+(\d+)/.exec(about)[1];
    got[k].push({ turn: median(r.turns), open: median(r.open), memory }); console.log(k, r.turns.map(Math.round).join(' '), '| open', r.open.map(Math.round).join(' '), '| memory', memory, about.split(/\r?\n/).map(l => /^\s*(\S.*?)\s+(\d+)\s+\d+\s+\d+\s+\d+/.exec(l)).filter(m => m && m[2] > 300 && m[1] !== 'TOTAL').map(m => m[1] + ' ' + m[2]).join(', '));
    adb('shell', `am force-stop ${n}`); done = true;
  } catch (e) { if (++lost > 6) throw e; console.log('again: ' + String(e.message).split('\n')[0]); await nap(5000); execFileSync(ADB, ['-s', serial, 'wait-for-device'], { timeout: 60000 }); } // A cable can fail for a moment. Nothing of that round was counted.
} finally { try { adb('forward', '--remove', `tcp:${PORT}`); adb('shell', 'rm -f /sdcard/Download/shelf-speed.epub'); } catch (e) { console.error('not tidied up: ' + e.message); } }
const tree = execFileSync('git', ['rev-parse', 'HEAD:app/src/main'], { cwd: here, encoding: 'utf8' }).trim();
if (execFileSync('git', ['status', '--porcelain', '--', ':/app/src/main'], { cwd: here, encoding: 'utf8' })) throw new Error('app/src/main has changes that are not committed');
const lines = ['turn', 'open', 'memory'].flatMap(m => ['base', 'bench'].map(k => `${m} ${k === 'base' ? 'old' : 'new'} ${got[k].map(x => Math.round(x[m])).join(' ')}`));
writeFileSync(here + 'result.txt', `# Written by tools/speed/speed.mjs: what was measured, the release before or this code, and one number for each round. Milliseconds, and KB for memory.\nold ${old}\ncode ${tree}\n${lines.join('\n')}\n`);
console.log(lines.join('\n'));
