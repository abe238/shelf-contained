// Fails on JavaScript and CSS that Chrome 60 does not know. Run: node app/src/test/js/syntax.test.js
// A plain word search outside comments, strings and regular expressions. It is no parser, so a new construct needs a new line below.
const fs = require('fs'), path = require('path'), dir = path.join(__dirname, '../../main/assets/');
const JS = [[/=>/, '=>'], [/\b(let|const|class|async|await)\b/, ''], [/\?\.(?!\d)/, '?.'], [/\?\?/, '??'], [/`/, 'a backtick'], [/\.\.\./, '...'], [/\.(flat|flatMap|matchAll|replaceAll|fromEntries|finally|allSettled|at)\(/, '']];
const CSS = [[/display:\s*(inline-)?grid/, ''], [/(^|[;{\s-])gap:/, 'gap:'], [/\b(min|max|clamp|env)\(/, ''], [/\binset:/, ''], [/aspect-ratio/, ''], [/:(is|where|has|focus-visible|focus-within)\b/, '']];
const blank = s => s.replace(/[^\n]/g, ' ');
// A slash starts a regular expression after one of these, and divides after anything else.
const bareJs = s => s.replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*|'(?:\\.|[^'\\\n])*'|"(?:\\.|[^"\\\n])*"|([(,=:[!&|?{};\n]\s*|\breturn\s+)\/(?:\\.|\[(?:\\.|[^\]\\\n])*\]|[^\/\\\n[])+\/[gimuy]*/g, (m, lead) => (lead || '') + blank(m.slice((lead || '').length)));
const bareCss = s => s.replace(/\/\*[\s\S]*?\*\/|"[^"\n]*"|'[^'\n]*'|url\([^)]*\)/g, blank);
function find(name, text) {
  const css = name.endsWith('.css'), bad = [];
  (css ? bareCss : bareJs)(text).split('\n').forEach((l, i) => (css ? CSS : JS).forEach(([r, word]) => { const m = r.exec(l); if (m) bad.push(`${name}:${i + 1}: ${word || m[0].trim()} is too new for Chrome 60`); }));
  return bad;
}
// The check itself has to work.
const all = [['a.js', 'const x = 1;'], ['a.js', 'f(() => 1)'], ['a.js', 'a?.b'], ['a.js', 'var a = b ?? c'], ['a.js', 'var t = `x`'], ['a.js', 'async function f() {}'], ['a.css', '.a{gap: 4px}'], ['a.css', '.a{display:grid}'], ['a.css', '.a{width:min(1px,2px)}']];
const fine = [['a.js', "var a = 'let it => be'; // const\nvar r = /=>`/g, b = a ? .5 : 1; s.replace(/'/g, '`')"], ['a.css', '/* gap: */ .a{max-width:calc(1px + 2px)}']];
for (const [n, t] of all) if (!find(n, t).length) { console.log('the check misses: ' + t); process.exit(1); }
for (const [n, t] of fine) if (find(n, t).length) { console.log('the check is wrong about: ' + t); process.exit(1); }
const bad = ['app.js', 'online.js', 'pdf.js', 'backup.js', 'speak.js', 'app.css'].reduce((a, f) => a.concat(find(f, fs.readFileSync(dir + f, 'utf8'))), []);
if (bad.length) { console.log(bad.join('\n')); process.exit(1); }
console.log('syntax.test.js: ok');
