// Run: node app/src/test/js/backup.test.js
// The rules for stored values and for the backup file. Uses invented books and no files.
const assert = require('assert'), fs = require('fs'), path = require('path'), B = require('../../main/assets/backup.js'), eq = assert.deepStrictEqual;
const A = '3f9a1c0b7d2e4a68', C = '0123456789abcdef', copy = v => JSON.parse(JSON.stringify(v));
// The example in the plan is the same one, so the page and the code cannot drift apart.
const html = fs.readFileSync(path.join(__dirname, '../../../../docs/CONTEXT.html'), 'utf8'), from = html.indexOf('{', html.indexOf('id="backup"')), say = html.slice(from, html.indexOf('</pre>', from)).replace(/<[^>]+>/g, '').replace(/&quot;/g, '"').replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&amp;/g, '&');
const example = JSON.parse(say), mark = (o, p = .1, t = 'm') => ({ s: 1, o, k: -1, p, t }), hl = (a, b, t = 'h', s = 1) => ({ s, a, b, p: .2, t }), at = (o, more) => Object.assign({ s: 1, o, k: -1, p: .3, n: 5, done: false, marks: [], hl: [] }, more);

// ---- what may be stored
for (const k of ['places', 'favs', 'settings']) eq(B[k](example[k]), { value: example[k], dropped: false });
for (const bad of [true, null, undefined, 7, 'x']) { eq(B.places(bad), { value: {}, dropped: true }); eq(B.favs(bad), { value: [], dropped: true }); eq(B.settings(bad), { value: {}, dropped: true }); }
eq(B.places([]), { value: {}, dropped: true }); eq(B.favs({}), { value: [], dropped: true }); eq(B.settings([]), { value: {}, dropped: true });
eq(B.places({ [A]: { s: 0, o: 0, p: 0 } }), { value: { [A]: { s: 0, o: 0, k: -1, p: 0, n: 0, done: false, marks: [], hl: [] } }, dropped: false }, 'missing fields get their usual value');
const good = { [A]: at(9) }, left = (v, want) => eq(B.places(v), { value: want, dropped: true });
for (const bad of [{ s: -1 }, { s: 1.5 }, { o: '9' }, { o: 16777217 }, { k: -2 }, { p: 1.1 }, { p: null }, { s: undefined }]) left(Object.assign({}, good, { [C]: at(9, bad) }), good);
left(Object.assign(JSON.parse('{"__proto__":{"s":1}}'), good), good); left(Object.assign({ 'x y': at(9), [A.toUpperCase()]: at(9), [C]: 5 }, good), good); assert.strictEqual({}.s, undefined);
left({ [A]: at(9, { n: -1, done: 'yes', marks: {}, hl: 'x' }) }, { [A]: at(9, { n: 0 }) });
left({ [A]: at(9, { marks: [mark(1), mark(-1), null, mark(2)], hl: [hl(4, 4), hl(1, 2), hl(5, 3)] }) }, { [A]: at(9, { marks: [mark(1), mark(2)], hl: [hl(1, 2)] }) });
const many = (n, f) => Array.from({ length: n }, (_, i) => f(i));
left({ [A]: at(9, { marks: many(501, mark) }) }, { [A]: at(9, { marks: many(500, mark) }) }); left({ [A]: at(9, { hl: many(2001, i => hl(i * 3, i * 3 + 1)) }) }, { [A]: at(9, { hl: many(2000, i => hl(i * 3, i * 3 + 1)) }) });
left({ [A]: at(9, { marks: [mark(1, .1, 'x'.repeat(300))] }) }, { [A]: at(9, { marks: [mark(1, .1, 'x'.repeat(200))] }) }); left({ [A]: at(9, { marks: [mark(1, .1, 'x'.repeat(199) + '\u{1F4D6}')] }) }, { [A]: at(9, { marks: [mark(1, .1, 'x'.repeat(199))] }) });
assert.strictEqual(Object.keys(B.places(Object.fromEntries(many(5001, i => [i.toString(16).padStart(16, '0'), at(1)]))).value).length, 5000);
const fav = { id: A, title: 'T', author: '', t: 1 };
for (const bad of [{ id: 'net' }, { id: 'web x y' }, { id: 5 }, { title: '' }, { title: 'x'.repeat(301) }, { author: null }]) eq(B.favs([fav, Object.assign({}, fav, bad)]), { value: [fav], dropped: true });
eq(B.favs([Object.assign({}, fav, { t: 'x', extra: 1 })]), { value: [Object.assign({}, fav, { t: 0 })], dropped: true });
eq(B.settings({ size: 14, font: 'x; color: red', theme: 'night', bright: 2, warm: '1', sort: 'title', other: 1 }), { value: { theme: 'night', sort: 'title' }, dropped: true });
eq(B.settings({ bright: 0, warm: 1, size: 27 }), { value: { size: 27, bright: 0, warm: 1 }, dropped: false });
eq(B.settings({ awake: true }), { value: { awake: true }, dropped: false }); eq(B.settings({ awake: false, size: 19 }), { value: { awake: false, size: 19 }, dropped: false });
eq(B.settings({ keys: true }), { value: { keys: true }, dropped: false }); eq(B.settings({ keys: 1 }), { value: {}, dropped: true });
for (const bad of ['true', 1, null, [], {}]) eq(B.settings({ awake: bad, size: 19 }), { value: { size: 19 }, dropped: true });
eq(B.merge({ places: {}, favs: [], settings: {} }, B.read(B.make({}, [], { size: 19, awake: true }, [], 1).text).data, false).settings, { size: 19, awake: true });

// ---- making and reading
const made = B.make(example.places, example.favs, example.settings, example.books.map(b => Object.assign({ origin: 'https://books.example/secret', size: 5 }, b)), example.made);
eq(JSON.parse(made.text), example, 'the file has the fields of the plan and nothing else');
eq(B.read(made.text).data, { made: example.made, places: example.places, favs: example.favs, settings: example.settings, books: example.books }); eq(B.read(say).counts, { books: 1, marks: 1, hl: 1, favs: 2 });
const alter = o => JSON.stringify(Object.assign(copy(example), o));
eq(B.read(alter({ version: 2 })), { error: 'newer' });
for (const t of ['', '1', 'null', '[]', '{}', say.slice(0, 200), '\ufeff' + say, alter({ app: 'other' }), alter({ app: undefined }), alter({ version: 0 }), alter({ version: '1' }), alter({ version: 1.5 }), alter({ places: [] }), alter({ favs: {} }), alter({ settings: undefined })]) eq(B.read(t), { error: 'not_backup' }, t.slice(0, 60));
assert(!('extra' in B.read(alter({ extra: 1 })).data)); eq(B.read(alter({ made: 'x', books: 5 })).data.made, 0);
eq(B.read(' '.repeat(B.MAX + 1)), { error: 'too_big' }); eq(B.read('é'.repeat(B.MAX / 2 + 1)), { error: 'too_big' }); eq(B.read(say + ' '.repeat(B.MAX - say.length)).error, undefined);
const heavy = Object.fromEntries(many(20, i => [i.toString(16).padStart(16, '0'), at(1, { hl: many(2000, n => hl(n * 3, n * 3 + 1, '漢'.repeat(60))) })])); eq(B.make(heavy, [], {}, [], 1), { error: 'too_big' });

const long = Object.fromEntries(many(2, i => [i.toString(16).padStart(16, '0'), at(1, { hl: many(1500, n => hl(n * 3, n * 3 + 1, 'w'.repeat(1500))) })])); eq(B.read(B.make(long, [], {}, [], 1).text).data.places['0000000000000001'].hl[0].t.length, 500);

// ---- merging
const side = (places, favs = [], settings = {}) => ({ places, favs, settings }), none = { places: 0, marks: 0, hl: 0, favs: 0 }, plain = r => { const x = Object.assign({}, r); assert.strictEqual(x.skipped, 0); delete x.skipped; return x; };
const join = (mine, theirs, have = true) => { // Every merge also proves that the inputs stay as they were and that a second time adds nothing.
  const a = copy(mine), b = copy(theirs), r = B.merge(mine, theirs, have); eq(mine, a); eq(theirs, b);
  const again = B.merge({ places: r.places, favs: r.favs, settings: r.settings }, theirs, true); eq([again.places, again.favs, again.settings, again.added], [r.places, r.favs, r.settings, none], 'a second time'); eq(B.places(r.places).dropped, false); return r;
};
const file = { places: example.places, favs: example.favs, settings: example.settings };
eq(plain(join(side({}), file, false)), Object.assign({ added: { places: 1, marks: 1, hl: 1, favs: 2 } }, file)); eq(plain(join(file, side({}))), Object.assign({ added: none }, file)); eq(join(side({}, [], { size: 20 }), file).settings, { size: 20 });
let r = join(side({ [A]: at(50, { p: .9, n: 9, done: true }) }), side({ [A]: at(10) })); eq(r.places[A], at(50, { p: .9, n: 9, done: true, marks: [{ s: 1, o: 10, k: -1, p: .3, t: 'Place from backup' }] })); eq(r.added, Object.assign({}, none, { marks: 1 }));
eq(join(side({ [A]: at(50) }), side({ [A]: at(50, { p: .31 }) })).added, none); eq(join(side({ [A]: at(50) }), side({ [A]: at(0, { s: 0, p: 0 }) })).added, none, 'the start of a book is no place worth a bookmark');
eq(join(side({ [A]: { s: 1, o: 5, p: .3, n: 1 } }), side({ [A]: at(5, { marks: [mark(7)] }) })).places[A].marks, [mark(7)], 'a place from an older version without lists');
r = join(side({ [A]: at(5, { marks: [mark(1, .5, 'mine')] }) }), side({ [A]: at(5, { marks: [mark(1, .5, 'theirs'), mark(2, .4)] }) })); eq(r.places[A].marks, [mark(2, .4), mark(1, .5, 'mine')]);
r = join(side({ [A]: at(0, { s: 0, p: 0 }) }), side({ [A]: at(40, { p: .6, done: true }) })); eq([r.places[A].o, r.places[A].p, r.places[A].done, r.added.places, r.places[A].marks], [40, .6, true, 1, []], 'a book that was only opened gets the place of the file');
r = join(side({ [A]: at(0, { s: 0, k: 3, p: .6 }) }), side({ [A]: at(40, { p: .2 }) })); eq([r.places[A].s, r.places[A].o, r.places[A].k, r.added.places, r.places[A].marks.length], [0, 0, 3, 0, 1], 'the fourth picture of a chapter without text is a place, not the start');
// ---- the sentence that was read aloud last
const said = { s: 1, a: 77 }; eq(B.places({ [A]: at(9, { said }) }), { value: { [A]: at(9, { said }) }, dropped: false }); eq(B.places({ [A]: at(9, { said: Object.assign({ x: 1 }, said) }) }).value[A].said, said);
for (const bad of [null, 5, [], {}, { s: 1 }, { s: -1, a: 2 }, { s: 1, a: 1.5 }, { s: 1, a: 1e9 }, { s: '1', a: 2 }]) eq(B.places({ [A]: at(9, { said: bad }) }), { value: { [A]: at(9) }, dropped: true }, 'a damaged one goes, and the place stays');
const V = 'c'.repeat(32) + '.5100', exact = { s: 1, a: 77, ms: 2345, v: V, e: 90 }; eq(B.places({ [A]: at(9, { said: exact }) }), { value: { [A]: at(9, { said: exact }) }, dropped: false }, 'the moment in its sound'); eq(B.places({ [A]: at(9, { said: { s: 1, a: 77, ms: 5, v: 'c'.repeat(32) + V } }) }).dropped, false, 'and in that of the Google voice');
for (const bad of [{ ms: -1 }, { ms: 1.5 }, { ms: 1e9 }, { ms: '5' }, { v: 'x' }, { v: 5 }, { v: undefined }, { ms: undefined }, { v: '../' + V }, { v: 'c'.repeat(32) }, { v: V + '.1' }]) eq(B.places({ [A]: at(9, { said: Object.assign({}, exact, { e: undefined }, bad) }) }), { value: { [A]: at(9, { said }) }, dropped: true }, 'a damaged moment goes, and the sentence stays');
eq(B.places({ [A]: at(9, { said: Object.assign({}, exact, { e: 77 }) }) }), { value: { [A]: at(9, { said: { s: 1, a: 77, ms: 2345, v: V } }) }, dropped: true }, 'a page turn before the sentence'); eq(join(side({}), side({ [A]: at(9, { said: exact }) })).places[A].said, exact, 'it comes with the place from a backup');
const mine0 = more => side({ [A]: at(0, Object.assign({ s: 0, p: 0 }, more)) }); eq(join(side({}), side({ [A]: at(9, { said }) })).places[A].said, said, 'it comes with the place'); eq(join(mine0(), side({ [A]: at(9, { said }) })).places[A].said, said);
eq(join(mine0(), side({ [A]: at(0, { s: 0, p: 0, said: { s: 0, a: 60 } }) })).added.places, 1, 'a sentence on the first page counts as restored');
eq('said' in join(side({ [A]: at(5) }), side({ [A]: at(9, { said }) })).places[A], false, 'not without the place'); eq(join(side({ [A]: at(5, { said }) }), side({ [A]: at(9, { said: { s: 1, a: 3 } }) })).places[A].said, said, 'the one here stays');
eq('said' in join(mine0({ said: { s: 0, a: 0 } }), side({ [A]: at(9) })).places[A], false, 'a first sentence is no place to lose'); eq(join(mine0({ said: { s: 0, a: 0, ms: 22000, v: V } }), side({ [A]: at(9) })).places[A].said.ms, 22000, 'but the middle of it is'); r = join(mine0({ said: { s: 0, a: 60 } }), side({ [A]: at(9) })); eq([r.places[A].o, r.places[A].said, r.places[A].marks.length], [0, { s: 0, a: 60 }, 1], 'a later one is');

const lights = (mine, theirs) => join(side({ [A]: at(5, { hl: mine }) }), side({ [A]: at(5, { hl: theirs }) })).places[A].hl;
eq(lights([hl(10, 20, 'short')], [hl(15, 30, 'longer')]), [hl(10, 30, 'longer')]); eq(lights([hl(10, 20, 'a')], [hl(20, 25, 'b')]), [hl(10, 25, 'a')], 'touching'); eq(lights([hl(10, 40, 'a')], [hl(15, 20, 'b')]), [hl(10, 40, 'a')]);
eq(lights([hl(10, 20, 'a'), hl(30, 45, 'b')], [hl(18, 33, 'c')]), [hl(10, 45, 'b')], 'one that bridges two'); eq(lights([hl(10, 20)], [hl(10, 20, 'x', 0), hl(21, 22)]), [hl(10, 20, 'x', 0), hl(10, 20), hl(21, 22)]);
r = join(side({ [A]: at(5, { marks: many(499, mark) }) }), side({ [A]: at(9, { marks: [mark(900), mark(901)] }) })); eq([r.places[A].marks.length, r.added.marks, r.skipped], [500, 1, 1], 'what does not fit is counted');
eq(lights([hl(10, 20, 'ten here..')], [hl(1, 10, 'nine'), hl(20, 35, 'fifteen')]), lights([hl(10, 20, 'ten here..')], [hl(20, 35, 'fifteen'), hl(1, 10, 'nine')]), 'the order in the file does not matter'); eq(lights([hl(10, 20, 'ten')], [hl(1, 10, 'nine'), hl(20, 35, 'fifteen')]), [hl(1, 35, 'fifteen')]);
eq(lights([], [hl(1, 5, 'a'), hl(5, 20, 'b')]), [hl(1, 20, 'b')], 'touching ones in the file'); eq(join(side({}), side({ [A]: at(5, { marks: [mark(1), mark(1, .1, 'again')] }) })).places[A].marks, [mark(1)], 'twice in the file');
r = join(side({ [A]: at(5, { hl: many(2000, i => hl(10 + i * 4, 12 + i * 4)) }) }), side({ [A]: at(5, { hl: [hl(0, 3), hl(11, 15)] }) })); eq([r.places[A].hl.length, r.skipped], [2000, 0], 'one that bridges two makes room');
r = join(side({ [A]: at(5, { hl: many(2000, i => hl(10 + i * 4, 12 + i * 4)) }) }), side({ [A]: at(5, { hl: [hl(0, 3)] }) })); eq([r.places[A].hl.length, r.skipped, r.added.hl], [2000, 1, 0]);
const f = (id, title, author) => ({ id, title, author, t: 1 });
eq(join(side({}, [f(A, 'Old  Salt', 'Quill, Mira')]), side({}, [f(C, 'old salt', 'Mira Quill'), f(A, 'Other', 'X'), f('net N\nY', 'N', 'Y'), f(C, 'N', '')])).favs.map(x => x.title), ['Old  Salt', 'N', 'N'], 'one without an author is never the same by name');
assert(B.keyOf({ title: 'C#', author: 'A' }) !== B.keyOf({ title: 'C', author: 'A' })); eq(B.keyOf({ title: 'x' }), '');
console.log('backup.test.js: ok');
