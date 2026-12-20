// Run: node app/src/test/js/styles.test.js
// The cutter for a book's stylesheets: what it finds, and that a hostile stylesheet cannot hold up the app.
const assert = require('assert'), fs = require('fs'), path = require('path');
const app = fs.readFileSync(path.join(__dirname, '../../main/assets/app.js'), 'utf8'), from = app.indexOf('function rules(css)'), to = app.indexOf('  // Keeps only emphasis', from);
assert(from > 0 && to > from, 'app.js has no function rules(css)');
const rules = eval('(' + app.slice(from, to).trim() + ')'), eq = (css, want) => assert.deepStrictEqual(rules(css).map(r => [r[0].trim(), r[1].trim()]), want, css);
eq('@charset "u"; @import url(a.css); p.a { font-style: italic } /* } */ h1, h2 {text-align:center}', [['p.a', 'font-style: italic'], ['h1, h2', 'text-align:center']]);
eq('@media print { .x { font-weight: bold } .y{} } i{a:b}', [['.x', 'font-weight: bold'], ['.y', ''], ['i', 'a:b']]);
eq('/* never closed p{a:b}', [['/* never closed p', 'a:b']]); eq('p{a:b', []); eq('', []); eq('}}{{', []);
for (const bit of ['a', '@import ', '/*', '/**/', '{', '}', 'a{', 'a,', ';']) {
  const start = Date.now(); rules(bit.repeat(5e5 / bit.length)); assert(Date.now() - start < 2000, JSON.stringify(bit) + ' takes too long');
}
console.log('styles: ok');
