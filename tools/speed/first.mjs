// Measures the very first Play on a real device: node tools/speed/first.mjs SERIAL OLD_VERSION [ROUNDS]. Run speed.mjs before it, because this adds its lines to result.txt.
// Both copies are made with copy.gradle and -Psound=yes: the old version with the suffix .oldplay, this code with .newplay. Set the media volume of the device to 0 first.
// Every round begins as on the first day: the copy forgets everything, the speech app is ended, a book with a long first sentence is opened, and Play is tapped.
// What counts is the moment at which the mixer of Android takes the first sound. The speech app reports its start before it has any.
import { execFileSync, spawn } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
const [serial, old, rounds = 10] = process.argv.slice(2), here = fileURLToPath(new URL('.', import.meta.url)), ADB = process.env.ADB || 'adb', PORT = 9335, ID = 'io.github.abe238.reader', BOOK = `/sdcard/Download/shelf-first-${process.pid}-${Date.now()}.epub`;
if (!serial || !old) { console.error('first.mjs: give the serial of the device and the version of the old copy'); process.exit(1); }
const adb = (...a) => execFileSync(ADB, ['-s', serial, ...a], { encoding: 'utf8', timeout: 30000 }).replace(/\r/g, ''), nap = ms => new Promise(r => setTimeout(r, ms));
const quiet = () => { const m = /STREAM_MUSIC:[\s\S]*?Current:(.*)/.exec(adb('shell', 'dumpsys audio')); const d = /STREAM_MUSIC:[\s\S]*?Devices: (.*)/.exec(adb('shell', 'dumpsys audio')); return !!m && !!d && d[1].trim() === 'speaker' && /\(speaker\): 0\b/.test(m[1]); };
if (!quiet()) { console.error('first.mjs: the sound does not go to the speaker alone, or its volume is not 0'); process.exit(1); }
const engine = adb('shell', 'settings get secure tts_default_synth').trim();
let ws, n = 0; const waits = {};
const js = expression => new Promise((ok, no) => { const id = ++n, t = setTimeout(() => no(new Error('the page did not answer')), 20000); waits[id] = d => { clearTimeout(t); delete waits[id]; d.result && !d.result.exceptionDetails ? ok(d.result.result.value) : no(new Error(JSON.stringify(d).slice(0, 300))); }; ws.send(JSON.stringify({ id, method: 'Runtime.evaluate', params: { expression, awaitPromise: true, returnByValue: true } })); });
async function until(what) { for (let i = 0; i < 400; i++) { if (await js(what)) return; await nap(50); } throw new Error('waited 20 s: ' + what); }
// The first look after the tap in which a new track is active and has given samples, less the time of those samples.
function heard(text, tap) {
  const before = new Set();
  for (const look of text.replace(/\r/g, '').split('@ ').slice(1)) {
    const l = look.split('\n'), at = +l[0] * 1000 - tap; let end = -1;
    for (const row of l) {
      if (/\bActive\b.*Server/.test(row)) { end = row.indexOf('Server') + 6; continue; }
      const m = /(\d+)\s+(yes|no)\s+(\d+)/.exec(row); if (end < 0 || !m) continue;
      const id = m[1] + ' ' + m[3], samples = parseInt(row.slice(0, end).trim().split(/\s+/).pop(), 16), rate = +(/\b(8000|11025|16000|22050|24000|32000|44100|48000)\b/.exec(row) || [])[1];
      if (at < 0) before.add(id); else if (!before.has(id) && m[2] === 'yes' && samples > 0 && rate) return Math.round(at - samples * 1000 / rate);
    }
  }
  throw new Error('no sound in 15 seconds');
}
// 16 seconds of looks: version 1.4.0 needed more than 8 on the tablet, and a shorter window left out just the slow ones.
async function round(k) {
  const name = `${ID}.${k}`;
  adb('shell', `am force-stop ${name}; am force-stop ${engine}; pm clear ${name}; pm grant ${name} android.permission.READ_EXTERNAL_STORAGE`);
  adb('shell', `am start -W -a android.intent.action.VIEW -t application/epub+zip -d file://${BOOK} -n ${name}/${ID}.MainActivity`); await nap(4000);
  const pid = adb('shell', 'ps').split('\n').map(l => l.trim().split(/\s+/)).find(w => w[w.length - 1] === name)[1];
  adb('forward', `tcp:${PORT}`, `localabstract:webview_devtools_remote_${pid}`);
  ws = new WebSocket((await (await fetch(`http://127.0.0.1:${PORT}/json`)).json())[0].webSocketDebuggerUrl);
  await new Promise((ok, no) => { ws.onopen = ok; ws.onerror = () => no(new Error('no connection to the page')); }); ws.onmessage = m => { const d = JSON.parse(m.data); if (waits[d.id]) waits[d.id](d); };
  await until('!JSON.parse(state()).busy && JSON.parse(state()).chap >= 0'); await nap(500);
  let text = ''; const looks = spawn(ADB, ['-s', serial, 'shell', 'e=$(($(date +%s)+16)); while [ ${EPOCHREALTIME%.*} -lt $e ]; do echo "@ $EPOCHREALTIME"; dumpsys media.audio_flinger | grep -A8 "Tracks of which"; done']);
  looks.stdout.on('data', d => text += d); const end = new Promise(ok => looks.on('close', ok)); await nap(700);
  const tap = await js(`document.getElementById('listen').click(); Date.now()`); await end; ws.close(); adb('shell', 'am force-stop ' + name);
  return heard(text, tap);
}
const got = { oldplay: [], newplay: [] };
adb('push', here + 'first.epub', BOOK);
try {
  for (let i = 0, lost = 0; i < rounds; i++) for (const k of i % 2 ? ['newplay', 'oldplay'] : ['oldplay', 'newplay']) for (let done = false; !done;) try {
    if (!quiet()) { lost = 99; throw new Error('somebody turned the sound on'); }
    got[k].push(await round(k)); console.log(k, got[k][got[k].length - 1]); done = true;
  } catch (e) { if (++lost > 6) throw e; console.log('again: ' + String(e.message).split('\n')[0]); await nap(3000); execFileSync(ADB, ['-s', serial, 'wait-for-device'], { timeout: 60000 }); }
} finally { try { adb('forward', '--remove', `tcp:${PORT}`); } catch (e) { } try { adb('shell', 'rm -f ' + BOOK); } catch (e) { console.error('not tidied up: ' + e.message); } }
const lines = [`first old ${got.oldplay.join(' ')}`, `first new ${got.newplay.join(' ')}`]; console.log(lines.join('\n'));
if (process.env.DRY) process.exit(0);
const file = here + 'result.txt', was = readFileSync(file, 'utf8'), tree = execFileSync('git', ['rev-parse', 'HEAD:app/src/main'], { cwd: here, encoding: 'utf8' }).trim();
if (!was.includes(`\nold ${old}\ncode ${tree}\n`) || execFileSync('git', ['status', '--porcelain', '--', ':/app/src'], { cwd: here, encoding: 'utf8' })) throw new Error('result.txt is about other code: commit, and run speed.mjs first');
writeFileSync(file, was.split('\n').filter(l => l && !/^first /.test(l)).concat(lines).join('\n') + '\n');
process.exit(0);
