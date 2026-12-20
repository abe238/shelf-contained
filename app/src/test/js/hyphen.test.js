// Plain node, no packages. Run: node app/src/test/js/hyphen.test.js
var assert = require('assert');
var fs = require('fs');
var path = require('path');
var vm = require('vm');

var file = path.join(__dirname, '..', '..', 'main', 'assets', 'lib', 'hyphen.js');
var src = fs.readFileSync(file, 'utf8');
var win = {};
vm.runInNewContext(src, { window: win });
var h = win.hyphenator;

function hy(w) { return h.hyphenate(w).join('-'); }

assert.strictEqual(typeof h.hyphenate, 'function');

// Known results from the published patterns.
assert.strictEqual(hy('hyphenation'), 'hy-phen-ation');
assert.strictEqual(hy('international'), 'in-ter-na-tional');
assert.strictEqual(hy('reading'), 'read-ing');
assert.strictEqual(hy('Hyphenation'), 'Hy-phen-ation');     // case kept
assert.strictEqual(hy('HYPHENATION'), 'HY-PHEN-ATION');
// Exceptions list: forced breaks and forced no-breaks.
assert.strictEqual(hy('associate'), 'as-so-ciate');
assert.strictEqual(hy('present'), 'present');
assert.strictEqual(hy('project'), 'project');
assert.strictEqual(hy('table'), 'ta-ble');

// Left minimum 2, right minimum 3: no part of the first or last piece is shorter.
['a', 'ab', 'abc', 'abcd', 'abcde', 'abcdef', 'rhythm', 'strengthening', 'understanding', 'extraordinarily'].forEach(function (w) {
  var p = h.hyphenate(w);
  assert.strictEqual(p.join(''), w);
  if (p.length > 1) {
    assert.ok(p[0].length >= 2, w + ' first part');
    assert.ok(p[p.length - 1].length >= 3, w + ' last part');
  }
});
assert.strictEqual(hy('ab'), 'ab');

// Anything that is not plain A to Z comes back whole.
['', 'x', "wouldn't", 'co-operation', 'naïve', 'abc123def', 'under\u00ADstand'].forEach(function (w) {
  assert.strictEqual(JSON.stringify(h.hyphenate(w)), JSON.stringify([w]));
});

// Joining the parts always gives the word back, and every part is non-empty, on a spread of words.
var seed = 7;
function next() { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed; }
var letters = 'abcdefghijklmnopqrstuvwxyz';
for (var i = 0; i < 3000; i++) {
  var len = 1 + next() % 16, w = '';
  for (var j = 0; j < len; j++) w += letters.charAt(next() % 26);
  var parts = h.hyphenate(w);
  assert.strictEqual(parts.join(''), w);
  parts.forEach(function (p) { assert.ok(p.length > 0); });
}

// The file stays small and in the old WebView syntax (Chrome 52: no arrow functions, let, const, classes, template strings).
assert.ok(Buffer.byteLength(src) < 40000, 'hyphen.js is ' + Buffer.byteLength(src) + ' bytes');
var code = src.replace(/'[^'\n]{1000,}'/g, "''").replace(/\/\*[\s\S]*?\*\//g, '');
assert.ok(!/=>|\blet\b|\bconst\b|\bclass\b|`/.test(code), 'uses syntax newer than Chrome 52');

// The upstream notice is kept.
assert.ok(/Gerard D\.C\. Kuiken/.test(src) && /copyright notice and this notice are preserved/.test(src));

// The built file matches the script and the upstream .tex (rebuild check).
var cp = require('child_process');
var check = cp.spawnSync(process.execPath, [path.join(__dirname, '..', '..', '..', '..', 'tools', 'hyphen.mjs'), '--check'], { encoding: 'utf8' });
assert.strictEqual(check.status, 0, check.stderr);

console.log('hyphen.test.js: ok');
