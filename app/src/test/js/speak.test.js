// Run: node app/src/test/js/speak.test.js
// Read aloud: the cutting of a chapter into pieces, the controller against a fake page and a fake speech engine, and a source check that
// nothing can make a sound by accident. Uses invented text. Makes no sound, writes no file and needs no device.
const assert = require('assert'), fs = require('fs'), path = require('path'), Speak = require('../../main/assets/speak.js'), eq = assert.deepStrictEqual;
const main = path.join(__dirname, '../../main');
const of = (text, breaks = [], gaps = []) => ({ text, breaks, gaps: Object.assign(Object.create(null), ...gaps.map(g => ({ [g]: true }))) });
const chunks = (r, from = 0, max = 400) => { const next = Speak.cursor(r, from, max), out = []; for (let p; (p = next());) out.push(p); return out; };
const cut = (text, max = 400, breaks = [], from = 0) => chunks(of(text, breaks), from, max).map(p => text.slice(p.a, p.b));

// ---- sentences
eq(cut('It was late. The harbor was quiet! Was anyone there? Nobody.'), ['It was late.', 'The harbor was quiet!', 'Was anyone there?', 'Nobody.']);
eq(cut('Mr. Quill and Dr. Lind met St. Anne. J. R. Hale wrote 3.14 in a.b form. Done'), ['Mr. Quill and Dr. Lind met St. Anne.', 'J. R. Hale wrote 3.14 in a.b form.', 'Done']);
eq(cut('He said, \u201cGo home.\u201d She said \u201cNo!\u201d (Maybe.) Fine\u2026 Then left.'), ['He said, \u201cGo home.\u201d', 'She said \u201cNo!\u201d', '(Maybe.)', 'Fine\u2026', 'Then left.']);
eq(cut('\u3053\u3093\u306b\u3061\u306f\u3002\u3055\u3088\u3046\u306a\u3089\uff01'), ['\u3053\u3093\u306b\u3061\u306f\u3002', '\u3055\u3088\u3046\u306a\u3089\uff01'], 'a sentence of Japanese needs no space after it');
eq(cut('  \n  Spaces\n\n  between \t words.   And more.  \n'), ['Spaces\n\n  between \t words.', 'And more.']);
eq(cut(''), []); eq(cut('   '), []); eq(cut('* * *   . . .  \u2014'), [], 'nothing to say');
eq(Speak.say(of('a  b\n c'), { a: 0, b: 7 }), 'a b c', 'the text for the engine has plain spaces');

// ---- positions: every piece is a range of the text, in order, and says what is there
const book = ('The tide came in slowly and the lights answered one another across the water, and nobody on the quay spoke. '.repeat(30)) + 'Last one here.';
for (const max of [20, 50, 400, 4000]) {
  const ps = chunks(of(book), 0, max); let at = 0;
  ps.forEach(p => { assert(p.a >= at && p.b > p.a && p.b - p.a <= Math.max(20, max), 'piece ' + p.a + '-' + p.b + ' at max ' + max); assert(!/^\s|\s$/.test(book.slice(p.a, p.b))); at = p.b; });
  eq(ps.map(p => book.slice(p.a, p.b)).join('').replace(/\s/g, ''), book.replace(/\s/g, ''), 'nothing is lost at max ' + max);
}
{ const from = 2400, ps = chunks(of(book), from, 400); assert(ps[0].a >= from && ps[0].a - from < 5); }
{ const t = 'x'.repeat(5000); const ps = chunks(of(t), 0, 400); assert(ps.every(p => p.b - p.a <= 400) && ps.map(p => p.b - p.a).reduce((a, b) => a + b) === 5000, 'a long run without a space is cut at the limit'); }
{ const t = 'ab \ud83d\ude00'.repeat(300), ps = chunks(of(t), 0, 21); assert(ps.every(p => !/[\ud800-\udbff]$/.test(t.slice(p.a, p.b)) && !/^[\udc00-\udfff]/.test(t.slice(p.a, p.b))), 'no emoji is cut in two'); }
eq(cut('word '.repeat(30).trim(), 40).every(s => s.length <= 40 && !/^\s|\s$/.test(s)), true, 'cut at spaces');
for (const bad of ['.', '....', 'Mr.', 'a'.repeat(1e6), '. '.repeat(1e5), 'Dr. '.repeat(1e5), '\u201c.\u201d '.repeat(1e5)]) { const t0 = Date.now(); chunks(of(bad), 0, 400); assert(Date.now() - t0 < 3000, 'too slow for ' + bad.slice(0, 8)); }

// ---- what has a name is said, what is only an ornament is not
for (const t of ['\u00bd', '\u00be', '\u3007', '\u2460', '5', '\u20ac', '\u0416', '\u6f22']) eq(cut(t), [t], t + ' is said');
for (const t of ['* * *', '\u2042', '\u2022', '\u2014', '###', '\u2766', '\u25c6 \u25c6', '\u3002', '\u201c\u201d', '\u00ad\u00ad']) eq(cut(t), [], t + ' is not');
// Words that stand apart with no space between them, and small letters that read() covered.
eq(Speak.say(of('icecream', [], [3]), { a: 0, b: 8 }), 'ice cream'); eq(cut('a', 400), ['a']);
{ const r = of('One line.Another line', [], [9]); eq(chunks(r).map(p => Speak.say(r, p)), ['One line.', 'Another line'], 'a sentence can end at a line break'); }
{ const r = of('\u6f22\u00ad\u00ad\u00ad\u5b57 ends.\u00ad\u00ad'); eq(chunks(r).map(p => Speak.say(r, p)), ['\u6f22\u5b57 ends.'], 'covered letters are not said'); eq(chunks(r)[0], { a: 0, b: 11 }, 'and the positions stay'); }
// The start of the word.
{ const ws = (t, from, breaks, gaps) => Speak.wordStart(of(t, breaks, gaps), from); eq([ws('An extraordinary', 8), ws('An extraordinary', 3), ws('An extraordinary', 2), ws('An', 0)], [3, 3, 2, 0]);
  eq(ws('Part OneThen', 10, [8]), 8, 'never over a block'); eq(ws('icecream', 5, [], [3]), 3, 'nor over a line break'); eq(ws('\u3053\u3093\u306b\u3061\u306f', 3), 3, 'a script without spaces stays'); eq(ws('x'.repeat(500), 300), 300, 'nor far'); eq(ws('end\u2014start', 6), 4, 'a dash is an end'); eq(ws('The end.', 8), 8, 'after the last letter there is no word'); }

// ---- places where a block starts
{ const t = 'Part 1Paragraph 0. It goes on.Second one'; eq(cut(t, 400, [6, 30]), ['Part 1', 'Paragraph 0.', 'It goes on.', 'Second one'].map(x => x), 'a heading without a stop is one piece');
  eq(cut('One two three four. Five', 400, [10]).length, 3, 'a sentence never runs over a block'); eq(cut('One', 400, [0, 0, 50]), ['One'], 'breaks outside the text'); }

// ---- the controller, against a fake page and a fake engine
const PAGE = 40, CHAPTERS = [
  'First chapter. It has some sentences in it, and each one is short enough. The tide came in. The lights answered.',
  '   ',
  'Third chapter, reached after a part with no words. It also has two sentences. And a third one follows, to be sure that it is long enough for a second page.'];
function world(opts = {}) {
  const w = { devices: [], clouds: [], whys: [], chap: 0, page: 0, busy: false, said: [], turned: [], stops: 0, starts: [], messages: [], playing: false, awake: 0, hid: 0, lang: opts.lang === undefined ? 'en' : opts.lang, session: 0, bad: opts.bad || {}, texts: opts.texts || CHAPTERS, peeks: [], opens: [], saved: [], unheard: false, timers: [], clock: 1000, last: null, mark: null, from: [], at: null };
  const pageOf = o => Math.floor(o / PAGE);
  w.env = {
    wait: (ms, f) => { const x = { ms, f }; w.timers.push(x); return () => { w.timers = w.timers.filter(y => y !== x); }; }, time: () => w.clock,
    native: { until: ms => { w.until = ms; }, start: (l, how) => { w.starts.push(l); w.devices.push(!!how); w.how = how; return w.refuse ? 0 : ++w.session; }, say: (n, id, t, ms, key) => { w.said.push({ n, id, t }); w.from.push([ms, key]); }, stop: () => { w.stops++; return w.at; }, where: () => w.at },
    page: {
      now: () => w.busy ? null : { id: 'b1', chap: w.chap, n: w.texts.length, page: w.page, from: opts.from || w.page * PAGE, said: w.last && w.last[0] === w.chap ? w.last[1] : -1, mark: w.mark, lang: w.lang, root: w.texts[w.chap], bad: !!w.bad[w.chap] },
      where: () => w.busy ? null : { chap: w.chap, page: w.page }, pageOf: o => (w.pageOf || pageOf)(o), edge: () => (w.page + 1) * PAGE,
      turn: p => { w.turned.push(p); w.page = Math.min(opts.most || 99, p); },
      peek: i => Promise.resolve().then(() => { w.peeks.push(i); return { root: w.texts[i], bad: !!w.bad[i] }; }),
      open: i => { w.opens.push(i); w.busy = true; return new Promise(r => setTimeout(r, opts.slow || 0)).then(() => { if (!w.busy) return; w.busy = false; w.chap = i; w.page = 0; w.unheard = true; }); },
      stopped: () => { w.ended = (w.ended || 0) + 1; }, spoke: a => { w.last = [w.chap, a]; w.mark = null; }, moment: (ms, key) => { w.mark = Object.assign(w.mark || {}, { ms, key }); }, turned: e => { w.mark = Object.assign(w.mark || {}, { e }); }, began: () => { if (w.unheard) w.saved.push([w.chap, w.page]); w.unheard = false; }, keep: () => w.saved.push([w.chap, w.page]),
      hide: () => { w.hid++; }, hear: (a, b) => { w.lit = a < 0 ? null : w.texts[w.chap].slice(a, b); }, rest: () => { w.rests = (w.rests || 0) + 1; }
    },
    read: x => of(x.root), lang: () => w.lang,
    ui: { playing: (on, waiting, why) => { w.playing = on; w.waiting = !!waiting; w.whys.push(why || ''); }, say: t => w.messages.push(t), awake: (g, stay) => { w.awake++; w.clouds.push(!!g); w.stay = stay; }, slept: () => { w.slept = (w.slept || 0) + 1; } }
  };
  w.c = Speak.controller(w.env);
  w.ev = o => w.c.event(Object.assign({ s: w.session }, o));
  w.tick = () => new Promise(r => setTimeout(r, 20));
  w.ready = () => { w.c.toggle(); w.ev({ ready: true, max: 4000, voice: 'x' }); };
  return w;
}
const fire = w => { const x = w.timers.shift(); w.clock += x.ms; x.f(); };
const ids = w => w.said.map(x => x.id);

(async () => { // The sleep timer, and the sentence that is shown.
  const K = 'a'.repeat(32) + '.5000', nap = w => w.timers.filter(t => t.ms === 15 * 60000), rest = w => [w.playing, w.slept, w.rests, w.ended, w.c.until()];
  let w = world(); w.ready(); eq(w.lit, undefined, 'nothing shows before the first sound'); w.ev({ start: '1:0', ms: 0 }); eq(w.lit, 'First chapter.'); w.ev({ done: '1:0' }); w.ev({ start: '1:1', ms: 0 }); eq(w.lit, 'It has some sentences in it, and each one is short enough.'); w.c.laid(); assert(/^It has/.test(w.lit), 'drawn again in a new layout'); w.c.left(); eq(w.lit, null, 'gone at the end');
  w = world(); w.c.nap(15); eq(w.timers.length, 0, 'chosen before Play, nothing runs yet'); w.ready(); eq([nap(w).length, w.c.until()], [1, { nap: 15, min: 15 }]); w.ev({ start: '1:0', ms: 0 }); w.clock += 5.5 * 60000; eq(w.c.until().min, 10);
  w.c.toggle(); eq([nap(w).length, w.c.until()], [0, { nap: 15, min: 0 }], 'a stop keeps the choice'); w.ready(); w.ev({ start: '1:0', ms: 0 }); eq([nap(w).length, w.c.until().min], [1, 15], 'and Play begins the whole time again');
  const ended = w.ended; w.at = { id: '2:0', ms: 1234, key: K }; w.at.id = '1:0'; nap(w)[0].f(); eq(rest(w), [false, 1, 1, ended + 1, { nap: 0, min: 0 }], 'it stops, once'); eq(w.mark, { ms: 1234, key: K }, 'and keeps the moment'); w.at = null; w.ready(); eq(nap(w).length, 0, 'the next Play has no timer');
  w = world(); w.ready(); w.c.nap(15); eq(nap(w).length, 1, 'chosen while it reads, it begins now'); w.c.nap(0); eq(nap(w).length, 0); w.c.nap(15); w.ev({ fallback: 'file', id: '1:0' }); eq([nap(w).length, w.c.until().min], [1, 15], 'another voice does not begin it again');
  // To the end of the chapter: the next one with words is opened, and nothing of it is spoken.
  const through = async w => { for (let k = 0; k < w.said.length; k++) { const id = w.said[k].id; if (id[0] !== '1') break; w.ev({ start: id, ms: 0 }); w.ev({ done: id }); } await w.tick(); };
  // Android has the time as well, and ends the reading when the timers of a page in the dark come too late.
  w = world(); w.ready(); eq(w.until, 0); w.ev({ start: '1:0' }); eq(w.stay, true, 'the screen stays on for who reads along'); w.c.nap(15); eq(w.until, 900000); w.ev({ start: '1:1' }); eq(w.stay, false, 'and may go dark with a sleep timer');
  w.ev({ stopped: 'timer', id: '1:1', ms: 700, key: K }); eq([rest(w), nap(w).length, w.until, w.stops], [[false, 1, 1, 1, { nap: 0, min: 0 }], 0, 0, 0], 'the sleep timer of Android is that of the page'); eq(w.mark, { ms: 700, key: K });
  w = world(); w.c.nap(15); w.ready(); w.ev({ fallback: 'file', id: '1:0' }); w.ev({ ready: true, max: 400 }); w.ev({ start: '2:0' }); eq(w.stay, true, 'a voice that ends with the screen keeps it on');
  w = world(); w.c.nap(15); w.ready(); w.ev({ start: '1:0' }); w.ev({ stopped: 'remote', id: '1:0', ms: 500, key: K }); eq([w.playing, w.ended, w.saved.length, w.stops, w.c.until().nap], [false, 1, 0, 0, 15], 'Stop on the lock screen is the button Stop'); eq(w.mark, { ms: 500, key: K });
  w = world(); w.c.nap(-1); w.ready(); await through(w); eq([w.chap, w.opens, rest(w), w.said.some(x => x.id[0] === '2'), w.messages], [2, [2], [false, 1, 1, 1, { nap: 0, min: 0 }], false, []]);
  w = world({ texts: [CHAPTERS[0]] }); w.c.nap(-1); w.ready(); await through(w); eq([w.chap, w.opens, rest(w).slice(0, 3)], [0, [], [false, 1, 1]], 'the last chapter');
  w = world({ texts: ['  ', CHAPTERS[0]] }); w.c.nap(-1); w.ready(); await w.tick(); eq([w.chap, w.playing, w.said.length > 0], [1, true, true], 'a chapter without words is not the one that ends');
})().catch(e => { console.error(e); process.exit(1); });
(async () => { // The moment in the sound of a sentence.
  const K = 'a'.repeat(32) + '.5000', J = 'b'.repeat(32) + '.6000';
  let w = world(); w.ready(); eq(w.from[0], [0, ''], 'the first time from the first letter'); w.ev({ start: '1:0', ms: 0 }); w.ev({ done: '1:0' }); w.ev({ start: '1:1', ms: 0 });
  w.at = { id: '1:1', ms: 2345, key: K }; w.c.toggle(); eq([w.last, w.mark], [[0, 15], { ms: 2345, key: K }], 'Stop keeps where the sound was');
  w.ready(); eq([w.said[w.said.length - 2].t, w.from[w.from.length - 2], w.from[w.from.length - 1]], ['It has some sentences in it, and each one is short enough.', [2345, K], [0, '']], 'and Play goes on there, with the next piece from its start');
  w.at = null; w.ev({ start: '1:0', ms: 2045 }); eq(w.mark, { ms: 2045, key: K }, 'known again at once'); w.ev({ stopped: 'focus', id: '1:0', ms: 3000, key: K }); eq(w.mark, { ms: 3000, key: K }, 'another app takes the sound');
  w.ready(); w.ev({ start: '1:0', ms: 0 }); eq(w.mark, null, 'another voice has another sound: it began at the first letter'); w.c.tell(); eq(w.mark, null, 'and nobody knows where it is');
  w.at = { id: '1:0', ms: 700, key: J }; eq(w.c.tell(), true); eq(w.mark, { ms: 700, key: J }, 'asked while it reads');
  w.at = { id: '1:1', ms: 50, key: K }; w.c.tell(); eq([w.last[1], w.mark], [74, { ms: 50, key: K }], 'the news of the next piece can be on the way still'); w.at = { id: '9:0', ms: 5, key: K }; w.c.tell(); eq(w.mark.ms, 50, 'a piece of another chapter says nothing');
  w.at = null; w.c.toggle(); eq(w.c.tell(), false, 'nothing is read');
  // The page was turned in the middle of the sentence. It goes on there, and the clock for the next turn counts from the start of the sentence.
  w = world({ texts: ['A long sentence that goes on and on over the end of the page and then over the end of the next page too, and on.'] }); w.ready(); w.ev({ start: '1:0', ms: 0 }); eq(w.timers[0].ms, 40 * 65); w.clock += w.timers[0].ms; w.timers[0].f(); eq([w.page, w.mark.e], [1, 40], 'the turn is kept');
  w.at = { id: '1:0', ms: 3000, key: K }; w.c.toggle(); eq(w.mark, { ms: 3000, key: K, e: 40 }); w.ready(); w.turned = []; w.ev({ start: '1:0', ms: 2700 }); eq([w.page, w.turned, w.last[1], w.mark.e], [1, [], 0, 40], 'the page stays'); eq(w.timers[w.timers.length - 1].ms, 80 * 65 - 2700, 'the next turn comes as much earlier');
  w.at = null; w.c.toggle(); w.ready(); w.ev({ start: '1:0', ms: 0 }); eq([w.page, w.mark], [0, null], 'from the first letter it is on the page of the first letter');
  // A sound file that cannot be made: Android speaks from there, and nobody is told.
  w = world(); w.ready(); w.ev({ start: '1:0', ms: 0 }); w.ev({ done: '1:0' }); w.ev({ fallback: 'file', id: '1:1' }); eq([w.how, w.messages, w.playing], [2, [], true]); w.ev({ ready: true, max: 4000, voice: 'x' }); eq([w.said[w.said.length - 2].t.slice(0, 11), w.from[w.from.length - 2]], ['It has some', [0, '']]); w.ev({ start: '2:0', ms: 0 }); eq(w.whys.pop(), '');
  // The moment of the device's voice is not lost when the Google voice fails at the first piece, only when it had begun.
  for (const began of [false, true]) { w = world(); w.last = [0, 15]; w.mark = { ms: 2345, key: K }; w.c.toggle(); w.ev({ ready: true, max: 1200, voice: 'en-US-Wavenet-A' }); eq(w.from[0], [2345, K]); if (began) w.ev({ start: '1:0', ms: 0 }); w.ev({ fallback: 'quota', id: '1:0' }); w.from = []; w.ev({ ready: true, max: 4000, voice: 'x' }); eq(w.from[0], began ? [0, ''] : [2345, K]); if (!began) { w.ev({ start: '2:0', ms: 2045 }); eq(w.mark, { ms: 2045, key: K }); } }
  w = world(); w.ready(); w.ev({ start: '1:0', ms: 0 }); w.at = { id: '1:0', ms: 900, key: K }; w.c.tell(); w.at = null; w.ev({ done: '1:0' }); w.ev({ fallback: 'file', id: '1:1' }); w.c.toggle(); eq([w.last, w.mark], [[0, 15], null], 'a sentence that was heard whole is not read again');
  // The Google voice that fails gives the rest to the voice of the device, as files.
  w = world(); w.c.toggle(); w.ev({ ready: true, max: 1200, voice: 'en-US-Wavenet-A' }); w.ev({ start: '1:0', ms: 0 }); w.ev({ fallback: 'no_answer', id: '1:1' }); eq([w.how, w.messages.length], [1, 1]); w = world(); w.c.toggle(); w.ev({ fallback: 'offline', id: '' }); eq([w.how, w.messages.length], [1, 1]);
})().catch(e => { console.error(e); process.exit(1); });
(async () => {
  // Play: the first pieces are handed over at once, and no more than two wait behind the one that is spoken.
  let w = world(); w.ready();
  assert(w.playing && w.hid === 1 && w.starts.length === 1 && w.starts[0] === 'en', 'play starts the engine with the language of the book');
  eq(ids(w), ['1:0', '1:1'], 'two pieces to start with'); eq(w.said[0].t, 'First chapter.');
  w.ev({ start: '1:0' }); eq(ids(w), ['1:0', '1:1', '1:2'], 'one more when one starts'); assert(w.awake === 1);
  w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); eq(ids(w).length, 4);
  // The page turns along, by position.
  const pieces = chunks(of(CHAPTERS[0]), 0, 400); assert(pieces.some(p => Math.floor(p.a / PAGE) > 0), 'the test chapter is longer than a page');
  const last = pieces.length - 1; for (let k = 2; k <= last; k++) { w.ev({ done: '1:' + (k - 1) }); w.ev({ start: '1:' + k }); }
  eq(w.page, Math.floor(pieces[last].a / PAGE), 'the page of the piece that is spoken'); assert(w.turned.length >= 1 && w.playing, 'turning along does not end the reading');
  // The chapter ends: the empty one is skipped, the third opens, and a new run of pieces starts.
  w.ev({ done: '1:' + last }); await w.tick();
  eq([w.chap, w.playing], [2, true], 'goes on in the next chapter, past one with no words'); eq(w.said[w.said.length - 2].id, '3:0'); eq(w.said[w.said.length - 2].t, 'Third chapter, reached after a part with no words.');
  assert(w.stops === 0, 'no stop while it goes on');
  // A late piece of the old chapter is ignored.
  const n = w.said.length; w.ev({ start: '1:0' }); w.ev({ done: '1:2' }); eq(w.said.length, n, 'late answers of an earlier chapter');
  // The end of the book.
  const p2 = chunks(of(CHAPTERS[2]), 0, 400); for (let k = 0; k < p2.length; k++) { w.ev({ start: '3:' + k }); w.ev({ done: '3:' + k }); } await w.tick();
  eq([w.playing, w.stops, w.messages], [false, 1, []], 'the end of the book stops the engine and the button'); eq(w.page, Math.floor((p2[p2.length - 1].b - 1) / PAGE), 'the page of the last letter'); eq(w.saved.pop(), [2, w.page], 'which is saved');
  eq(w.opens, [2], 'the chapter with no words was never opened');

  // Stops: a tap on the button, and what the app reports.
  w = world(); w.ready(); w.c.toggle(); eq([w.playing, w.stops, w.ended], [false, 1, 1], 'tap again');
  for (const why of ['screen', 'book', 'focus', 'noisy']) { w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ stopped: why }); eq([w.playing, w.stops], [false, 0], why + ' ends it without a second stop'); }
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ err: '1:0' }); eq([w.playing, w.stops, w.messages.length], [false, 1, 1], 'an error of the engine');

  // Late news of an earlier reading: stop, play again at once.
  w = world(); w.ready(); const first = w.session; w.c.toggle(); w.c.toggle(); eq(w.session, first + 1, 'a new session'); w.c.event({ s: first, stopped: 'pause' }); w.c.event({ s: first, ready: true, max: 400 });
  const before = w.said.length; assert(w.playing && before === 2, 'what the first reading says after it ended does not touch the second');
  w.ev({ ready: true, max: 400 }); eq(w.said.length, before + 2); w.ev({ ready: true, max: 400 }); eq(w.said.length, before + 2, 'a second ready does not start the pieces again');

  // The engine is still starting when the person stops.
  w = world(); w.c.toggle(); w.c.toggle(); w.ev({ ready: true, max: 400 }); w.c.event({ s: 1, ready: true, max: 400 }); eq([w.said.length, w.playing], [0, false], 'stop during the start');
  // A sentence that runs over the end of the page: the page turns in the middle of it, by the clock.
  w = world(); w.ready(); w.ev({ start: '1:0' }); eq(w.timers.length, 0, 'a sentence that stays on its page'); w.ev({ start: '1:1' }); eq(w.timers.map(x => x.ms), [(PAGE - pieces[1].a) * 65], 'when its letters reach the next page');
  fire(w); eq([w.turned, w.timers.length, w.playing], [[1], 0, true], 'the page turns while it is spoken'); w.c.laid(); eq(w.page, 1, 'and a new layout does not turn it back');
  w.c.toggle(); w.said.length = 0; w.ready(); eq(w.said[0].t, 'It has some sentences in it, and each one is short enough.', 'the next Play starts that sentence again');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.ev({ done: '1:1' }); eq(w.timers.length, 0, 'a sentence that is over turns nothing any more');
  // Smaller pages in the middle of the sentence: every page comes, one after the other, and none is skipped.
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); { let size = 10; const at = o => Math.floor(o / size); w.pageOf = at; w.env.page.edge = () => (w.page + 1) * size; w.c.laid(); w.turned.length = 0; while (w.timers.length) fire(w); eq(w.turned, [2, 3, 4, 5, 6, 7], 'a new layout plans the turns again'); }
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.c.toggle(); eq(w.timers.length, 0, 'a stop calls the turn off');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.c.left(); eq(w.timers.length, 0, 'so does a page that is turned by hand');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.clock += 58 * 100; w.ev({ start: '1:2' }); w.ev({ start: '1:3' }); assert(w.timers.length === 0 || w.timers[0].ms > 0, 'never in the past');
  { const long = 'A sentence of sixty letters or so, to see how fast this goes. '; w = world({ texts: [long.repeat(6)] }); w.ready(); w.ev({ start: '1:0' }); const first = w.timers[0].ms; w.clock += 61 * 130; w.ev({ start: '1:1' }); w.clock += 61 * 130; w.page = 3; w.ev({ start: '1:2' }); w.page = 3; w.clock += 61 * 130; w.ev({ start: '1:3' }); const n = (PAGE * (w.page + 1) - 62 * 3) * 65; assert(w.timers[0].ms > n * 1.4, 'a slow voice turns the page later: ' + first + ' ' + w.timers[0].ms + ' ' + n); }
  w = world(); w.refuse = true; w.c.toggle(); eq([w.playing, w.messages.length], [false, 1], 'the engine could not be started');

  // Reasons the app gives for refusing: each one has a message of its own, and the button is back.
  for (const code of ['no_engine', 'no_voice', 'network_only', 'engine', 'unknown']) { w = world({ lang: 'pt-BR' }); w.c.toggle(); w.ev({ fail: code }); eq([w.playing, w.messages.length], [false, 1], code); }
  w = world({ lang: 'pt-BR' }); w.c.toggle(); w.ev({ fail: 'no_voice' }); assert(/pt-BR/.test(w.messages[0]), 'the message names the language');
  w = world({ lang: '' }); w.c.toggle(); w.ev({ fail: 'network_only' }); assert(/online voices/.test(w.messages[0]) && /does not use one/.test(w.messages[0]) && !/\(\)/.test(w.messages[0]), 'the message says why, and has no empty brackets');
  assert(new Set(['no_engine', 'no_voice', 'network_only', 'engine'].map(c => { const v = world(); v.c.toggle(); v.ev({ fail: c }); return v.messages[0]; })).size === 4, 'four different messages');

  // The person goes to another place: the reading ends at once, and is not pulled back. The page says so, and the pages are never compared.
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.c.left(); eq([w.playing, w.stops], [false, 1], 'a turn of the page'); w.c.left(); eq(w.stops, 1, 'once');
  w = world(); w.c.toggle(); w.c.left(); eq([w.playing, w.stops], [false, 1], 'a turn while the engine starts');
  w = world({ most: 3 }); w.pageOf = () => 7; w.ready(); w.ev({ start: '1:0' }); eq([w.playing, w.said.length], [true, 3], 'a place past the last page does not end it');
  // A jump that loads while the chapter ends wins over the next chapter.
  w = world({ texts: ['One.', 'Two.', 'Three.'] }); w.ready(); w.ev({ start: '1:0' }); w.c.left(); w.busy = true; w.ev({ done: '1:0' }); await w.tick(); eq([w.opens, w.peeks, w.playing], [[], [], false], 'the jump of the person stands');
  w = world({ texts: ['One.', 'Two.', 'Three.'], slow: 10 }); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); await Promise.resolve(); await Promise.resolve(); await Promise.resolve(); eq([w.opens, w.busy], [[1], true], 'the next chapter loads'); w.c.left(); await w.tick(); eq([w.playing, w.said.length, w.saved], [false, 1, [[0, 0]]], 'a turn while the next chapter loads ends it too');

  // A new layout: the page goes to the piece that is spoken, also when that piece began while there was no page.
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.pageOf = o => Math.floor(o / 5); w.c.laid(); eq([w.playing, w.page], [true, Math.floor(pieces[1].a / 5)], 'larger letters');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.busy = true; w.ev({ start: '1:1' }); w.ev({ start: '1:2' }); w.ev({ start: '1:3' }); eq([w.playing, w.page], [true, 0], 'another typeface loads'); w.busy = false; w.c.laid(); eq(w.page, Math.floor(pieces[3].a / PAGE), 'and then the page follows');
  w = world({ texts: ['One.', 'Two.'] }); w.ready(); w.ev({ start: '1:0' }); w.busy = true; w.ev({ done: '1:0' }); await w.tick(); eq(w.opens, [], 'the chapter ends while the typeface loads'); w.busy = false; w.c.laid(); await w.tick(); eq([w.opens, w.said[1].t], [[1], 'Two.'], 'and goes on after it');
  w = world(); w.c.toggle(); w.busy = true; w.ev({ ready: true, max: 400 }); eq(w.playing, true); w.busy = false; w.c.laid(); eq(w.said.length, 2, 'the engine is ready while the typeface loads');
  w = world(); w.c.toggle(); w.busy = true; w.ev({ ready: true, max: 400 }); w.c.left(); w.busy = false; w.c.laid(); eq([w.said.length, w.playing], [0, false], 'nothing is left over after a stop');

  // The last piece is longer than a page: the page ends at its last letter, so the book counts as read.
  w = world({ texts: ['word '.repeat(70).trim() + '.'] }); w.ready(); w.ev({ start: '1:0' }); eq(w.page, 0); w.ev({ done: '1:0' }); eq([w.page, w.saved], [8, [[0, 8]]], 'the last letter'); await w.tick(); eq([w.playing, w.messages], [false, []]);

  // An engine that says done without start goes on, and says the last one twice without harm.
  w = world(); w.ready(); for (let k = 0; k < pieces.length; k++) w.ev({ done: '1:' + k }); w.ev({ done: '1:' + (pieces.length - 1) }); await w.tick(); eq([w.opens, w.chap, w.playing], [[2], 2, true], 'done without start');

  // Waiting, until the first words.
  w = world(); w.c.toggle(); eq([w.playing, w.waiting], [true, true]); w.ev({ ready: true, max: 400 }); eq(w.waiting, true, 'ready is not yet speaking'); w.ev({ start: '1:0' }); eq([w.playing, w.waiting], [true, false]); w.c.toggle(); w.c.toggle(); w.c.toggle(); eq([w.playing, w.waiting], [false, false]);

  // The page begins inside a word: the word is said whole, and the page does not turn back to it.
  w = world({ texts: ['An extraordinary thing. Then more.'], from: 8 }); w.page = 1; w.pageOf = o => o < 8 ? 0 : 1; w.ready(); eq(w.said[0].t, 'extraordinary thing.'); w.ev({ start: '1:0' }); eq([w.page, w.turned], [1, []], 'no turn back');

  // Pieces are made when they are needed.
  { const r = of('A short one. '.repeat(1e6)); let seen = 0; const text = r.text; r.text = { length: text.length, charAt: i => { seen = Math.max(seen, i); return text.charAt(i); }, slice: (a, b) => text.slice(a, b) }; const next = Speak.cursor(r, 0, 400); next(); next(); assert(seen < 1000, 'two pieces look at ' + seen + ' letters'); }

  // Where it goes on: from the page, or from where it was stopped when the page is the same.
  w = world(); w.page = 1; w.ready(); eq(w.said[0].t, Speak.say(of(CHAPTERS[0]), chunks(of(CHAPTERS[0]), PAGE, 400)[0]), 'from the first letter of the page');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); w.c.toggle(); w.said.length = 0; w.ready(); eq(w.said[0].t, Speak.say(of(CHAPTERS[0]), pieces[1]), 'from the piece that was spoken');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); w.c.toggle(); w.said.length = 0; w.env.page.now = () => ({ id: 'other', chap: 0, n: 3, page: 0, from: 0, said: -1, lang: 'en', root: CHAPTERS[0] }); w.ready(); eq(w.said[0].t, 'First chapter.', 'another book starts at its page');

  // Where the last piece started is with the page, which forgets it at a move and keeps it for another day. page.test.js has the moves.
  for (const stopped of [true, false]) { w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); eq(w.last, [0, pieces[1].a], 'the page hears of every piece'); if (stopped) w.c.toggle(); w.c.left(); eq(w.playing, false); }
  { const kept = w.last; w = world(); w.last = kept; w.ready(); eq(w.said[0].t, Speak.say(of(CHAPTERS[0]), pieces[1]), 'a new start of the app goes on at the piece'); }
  w = world(); w.last = [2, 5]; w.ready(); eq(w.said[0].t, 'First chapter.', 'a piece of another chapter does not count');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ stopped: 'screen' }); eq([w.playing, w.saved.length], [false, 1], 'the page saves when the app stops the reading');
  // In another layout the piece is on another page than the one that shows. Play goes to it.
  w = world(); const far = pieces[pieces.length - 1]; w.last = [0, far.a]; w.ready(); eq(w.said[0].t, Speak.say(of(CHAPTERS[0]), far)); w.ev({ start: '1:0' }); eq(w.page, Math.floor(far.a / PAGE), 'and its page shows');
  // A picture after the last words: nothing is said again, and no page turns back.
  w = world({ texts: ['The end.', 'Two.'], from: 8 }); w.page = 1; w.ready(); await w.tick(); eq([w.said.map(x => x.t), w.turned, w.chap], [['Two.'], [], 1], 'Play on the last picture goes on in the next chapter');

  // Late news. An earlier piece does not turn the page back. Speaker.java keeps the late errors to itself.
  w = world(); w.ready(); w.pageOf = o => Math.floor(o / 10); w.ev({ start: '1:0' }); w.ev({ start: '1:1' }); w.ev({ start: '1:2' }); { const at = w.page, n = w.turned.length, kept = w.said.length; w.ev({ start: '1:0' }); w.ev({ start: '1:2' }); w.ev({ done: '1:0' }); eq([w.page, w.turned.length, w.said.length], [at, n, kept], 'a late start'); w.ev({ start: '1:3' }); assert(w.page > at && w.playing, 'and it goes on'); }
  w = world({ texts: ['One.', 'Two. Three.'] }); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); await w.tick(); w.ev({ err: '1:0' }); eq([w.chap, w.playing, w.messages.length], [1, false, 1], 'Speaker.java has let go of the engine when it tells of an error, so each one ends the reading');

  // A chapter that could not be read is skipped, not read out.
  w = world({ bad: { 0: true } }); w.ready(); await w.tick(); eq([w.chap, w.said[0].id], [2, '3:0'], 'skipped, and the empty one after it too');

  // Nothing to read: it says so, and neither the page nor the place has moved.
  const NOTHING = 'Nothing to read aloud here.';
  w = world({ texts: ['...', ' '] }); w.ready(); await w.tick(); eq([w.playing, w.stops, w.said.length, w.messages, w.opens, w.saved], [false, 1, 0, [NOTHING], [], []], 'a book of pictures');
  w = world({ texts: Array(300).fill('* * *') }); w.ready(); await w.tick(); eq([w.peeks.length, w.messages, w.chap, w.saved], [11, [NOTHING], 0, []], 'ten are skipped, and the search ends at the next');
  w = world({ texts: [...Array(11).fill(''), 'Words.'] }); w.ready(); await w.tick(); eq([w.chap, w.saved], [11, []], 'words after ten that are skipped, and no place until they are spoken'); w.ev({ start: '3:0' }); eq(w.saved, [[11, 0]], 'then it is kept');
  w = world({ texts: ['Hi.', ...Array(300).fill('')] }); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); await w.tick(); eq([w.peeks.length, w.messages, w.chap, w.playing], [11, [NOTHING], 0, false], 'also after words');
  w = world({ texts: ['Hi.', '', ''] }); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); await w.tick(); eq([w.messages, w.chap, w.playing], [[], 0, false], 'empty parts at the end of a book are no complaint');

  // ---- the Google voice gives up, and the voice of the device goes on at the first letter of the piece that failed
  const G = 'en-US-Wavenet-A', google = w => { w.c.toggle(); w.ev({ ready: true, max: 1200, voice: G }); }, device = (w, max = 400) => w.ev({ ready: true, max, voice: 'x' });
  // Every piece can be the one: what was heard before and after is the whole chapter, once. With another length of the pieces too.
  for (const max of [400, 25]) for (let bad = 0; bad < pieces.length; bad++) {
    w = world({ texts: [CHAPTERS[0]] }); google(w); const heard = []; eq(w.devices, [false]);
    for (let k = 0; k < bad; k++) { w.ev({ start: '1:' + k }); heard.push(w.said.find(x => x.id === '1:' + k).t); w.ev({ done: '1:' + k }); }
    const page = w.page, turns = w.turned.length; w.said.length = 0; w.ev({ fallback: 'billing', id: '1:' + bad });
    eq([w.playing, w.waiting, w.devices, w.stops], [true, true, [false, true], 0], 'the voice of the device is asked for'); assert(/billing is off/.test(w.messages[0]) && /reads on until the next Play/.test(w.messages[0]) && w.messages.length === 1, 'and the reason is told once');
    w.c.event({ s: w.session - 1, done: '1:' + bad }); eq(w.said, [], 'the old engine is not heard any more'); device(w, max); eq(w.waiting, true); eq([w.page, w.turned.length], [page, turns], 'the page stays');
    for (let i = 0; i < w.said.length; i++) { w.ev({ start: w.said[i].id }); heard.push(w.said[i].t); w.ev({ done: w.said[i].id }); } await w.tick();
    eq(heard.join(' '), CHAPTERS[0], 'no word is lost or said twice, from piece ' + bad); eq([w.playing, w.messages.length], [false, 1]); assert(w.whys.some(x => /billing is off/.test(x)), 'the card can say why');
  }
  // The word that began on the page before: cut at the same letter again, and the page does not turn back.
  w = world({ texts: ['An extraordinary thing. Then more.'], from: 8 }); w.page = 1; w.pageOf = o => o < 8 ? 0 : 1; google(w); w.ev({ fallback: 'server', id: '1:0' }); device(w); eq(w.said[2].t, 'extraordinary thing.'); w.ev({ start: w.said[2].id }); eq([w.page, w.turned], [1, []]);
  // A failure inside a long sentence, where the Google voice had cut it: exactly that letter, also when a word is cut in two.
  w = world({ texts: ['x'.repeat(900)] }); google(w); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ fallback: 'server', id: '1:1' }); w.said.length = 0; device(w); eq(w.said.map(x => x.t.length), [400, 100], 'the rest of 900 after 400');
  // Before it was ready: from the start of the page.
  w = world(); w.c.toggle(); w.ev({ fallback: 'offline', id: '' }); eq([w.playing, w.waiting, w.devices], [true, true, [false, true]]); device(w); eq(w.said[0].t, 'First chapter.'); w.ev({ start: w.said[0].id }); eq([w.waiting, w.clouds], [false, [false]]);
  // In the third chapter, and then on to its end.
  w = world(); google(w); for (let k = 0; k < pieces.length; k++) { w.ev({ start: '1:' + k }); w.ev({ done: '1:' + k }); } await w.tick(); w.ev({ start: '3:0' }); w.ev({ done: '3:0' }); w.ev({ fallback: 'quota', id: '3:1' }); w.said.length = 0; device(w); eq([w.chap, w.said[0].t], [2, 'It also has two sentences.']);
  // The next Play tries Google again. The same reason is told again only after the Google voice was heard.
  w = world(); const twice = () => { w.c.toggle(); w.ev({ fallback: 'limit', id: '' }); w.c.toggle(); }; twice(); twice(); eq([w.devices, w.messages.length], [[false, true, false, true], 1], 'the same reason once'); google(w); w.ev({ start: w.said[0].id }); eq(w.clouds, [true], 'the count shows'); w.c.toggle(); twice(); eq(w.messages.length, 2);
  // No voice on the device either: both reasons. An unknown piece ends the reading, and so does a stop while the other voice starts.
  w = world(); w.c.toggle(); w.ev({ fallback: 'no_answer', id: '' }); w.ev({ fail: 'no_voice' }); eq(w.playing, false); assert(/^Google did not answer\. No voice for the language/.test(w.messages[1]), w.messages[1]);
  w = world(); google(w); w.ev({ fallback: 'server', id: '9:9' }); eq([w.playing, w.devices], [false, [false]]);
  w = world(); google(w); w.ev({ fallback: 'server', id: '1:0' }); w.c.left(); const quiet0 = w.said.length; device(w); eq([w.playing, w.said.length], [false, quiet0]);
  w = world(); google(w); w.refuse = true; w.ev({ fallback: 'server', id: '1:0' }); eq([w.playing, w.messages], [false, []], 'the app left the screen');
  // Another typeface loads while the other voice gets ready.
  w = world(); google(w); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ fallback: 'server', id: '1:1' }); w.busy = true; w.said.length = 0; device(w); eq([w.playing, w.said.length], [true, 0]); w.busy = false; w.c.laid(); eq(w.said[0].t, CHAPTERS[0].slice(pieces[1].a, pieces[1].b));

  // ---- nothing can make a sound by accident. The debug app has no code that plays, and that is a matter of folders, so the folders are read.
  const code = t => t.replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, ''), walk = d => !fs.existsSync(d) ? [] : fs.readdirSync(d, { withFileTypes: true }).reduce((a, f) => a.concat(f.isDirectory() ? walk(path.join(d, f.name)) : /\.(java|kt)$/.test(f.name) ? [path.join(d, f.name)] : []), []);
  const PLAYS = /\.(speak|playEarcon|playSilence|playSilentUtterance)\(|MediaPlayer|AudioTrack|SoundPool|ToneGenerator|RingtoneManager|AsyncPlayer|AAudio|Vibrator/, root = path.join(__dirname, '../..');
  const plays = set => walk(path.join(root, set, 'java')).filter(f => PLAYS.test(code(fs.readFileSync(f, 'utf8')))).map(f => path.basename(f)), names = set => walk(path.join(root, set, 'java')).map(f => path.basename(f)).sort();
  eq(plays('main'), [], 'no playing code in main, which every build has'); eq(plays('debug'), [], 'none in the debug build'); eq(plays('release').sort(), ['ClipPlayer.java', 'DeviceVoice.java'], 'and two classes in the release');
  const PDF = ['PdfFiles.java', 'PdfHooks.java', 'PdfTest.java']; // The test screen for PDFs is only in the debug build.
  eq(names('debug').filter(f => !PDF.includes(f)), names('release'), 'each other class of one build has its twin in the other'); assert(walk(path.join(root, 'main', 'java')).length > 20, 'the folders are where this test looks');
  assert(/synthesizeToFile\(/.test(code(fs.readFileSync(walk(path.join(root, 'main', 'java')).find(f => /DeviceClips/.test(f)), 'utf8'))), 'the voice of the device is written into files, in every build');
  const wire = set => fs.readFileSync(walk(path.join(root, set, 'java')).find(f => /Wire/.test(f)), 'utf8'); assert(/https:\/\/localhost:8443/.test(wire('debug')) && !/localhost|dial|fake/.test(wire('release')), 'a debug build cannot reach Google, and a release knows nothing of the server for tests');
  const assets = fs.readdirSync(path.join(main, 'assets')).filter(f => /\.(js|html)$/.test(f)).map(f => fs.readFileSync(path.join(main, 'assets', f), 'utf8'));
  assert(assets.every(t => !/speechSynthesis|SpeechSynthesisUtterance|new Audio\(|<audio|AudioContext/.test(t)), 'the page has no sound of its own');
  console.log('speak.test.js: ok');
})().catch(e => { console.error(e); process.exit(1); });
