// Run: node app/src/test/js/gate.test.js
// tools/speed/gate.sh must stop a version that got worse, however little, and let the noise of the device pass.
const fs = require('fs'), os = require('os'), path = require('path'), { spawnSync } = require('child_process');
const root = path.join(__dirname, '../../../..'), file = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'gate-')), 'result.txt');
const code = spawnSync('git', ['rev-parse', 'HEAD:app/src/main'], { cwd: root, encoding: 'utf8' }).stdout.trim();
const fine = { turn: ['86 90 80 87 88', '88 89 82 85 90'], open: ['1480 1500 1490 1480 1470', '1470 1490 1500 1480 1480'], memory: ['72000 72100 72000 72050 72020', '72010 72090 72010 72040 72030'], first: ['1010 990 1005 1000 995', '1000 995 1010 990 1005'] };
if (!code) { console.log('gate.test.js: skipped, this folder is not a git checkout'); process.exit(0); }
let failed = 0;
function gate(what, ok, change, head = `old 1.0\ncode ${code}`) {
  const m = Object.assign({}, fine, change);
  fs.writeFileSync(file, head + '\n' + Object.keys(m).map(k => `${k} old ${m[k][0]}\n${k} new ${m[k][1]}\n`).join(''));
  const r = spawnSync('bash', [path.join(root, 'tools/speed/gate.sh'), '1.0', file], { encoding: 'utf8' });
  if ((r.status === 0) !== ok) { failed++; console.error('FAIL ' + what + '\n' + r.stderr); }
}
gate('equal', true, {});
gate('better', true, { memory: ['73000 73100 73000 73050 73020', '70000 70100 70000 70050 70020'] });
gate('noise of the device', true, { memory: ['71661 72429 71599 72213 72523', '68363 72380 72389 72710 73610'] });
gate('4% more memory, which the old limit of a tenth let through', false, { memory: ['73100 72416 72355 72765 72490', '76115 75246 75131 74681 75372'] });
gate('1% slower in every round', false, { open: ['1480 1500 1490 1480 1470', '1495 1516 1504 1495 1484'] });
gate('a later first word', false, { first: ['1010 990 1005 1000 995', '1710 1690 1705 1700 1695'] });
gate('nobody measured the first word', false, { first: ['', ''] });
gate('too noisy to tell', false, { turn: ['60 120 70 130 90', '120 60 130 70 91'] });
gate('four rounds', false, { turn: ['86 90 80 87', '86 90 80 87'] });
gate('a missing number', false, { turn: ['86 90 80 87 88', '86 90 80 87'] });
gate('no number', false, { turn: ['86 90 80 87 88', '86 90 80 87 x'] });
gate('another version', false, {}, `old 0.9\ncode ${code}`);
gate('other code', false, {}, 'old 1.0\ncode 0000');
fs.rmSync(path.dirname(file), { recursive: true });
console.log(failed ? `gate: ${failed} failed` : 'gate.test.js: ok'); process.exit(failed ? 1 : 0);
