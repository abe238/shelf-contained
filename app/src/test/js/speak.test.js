// Run: node app/src/test/js/speak.test.js
// Read aloud: the cutting of a chapter into pieces, the controller against a fake page and a fake speech engine, and a source check that
// nothing can make a sound by accident. Uses invented text. Makes no sound, writes no file and needs no device.
const assert = require('assert'), fs = require('fs'), path = require('path'), Speak = require('../../main/assets/speak.js'), eq = assert.deepStrictEqual;
const main = path.join(__dirname, '../../main');
const cut = (text, max = 400, breaks = [], from = 0) => Speak.chunks(text, breaks, from, max).map(p => text.slice(p.a, p.b));

// ---- sentences
eq(cut('It was late. The harbor was quiet! Was anyone there? Nobody.'), ['It was late.', 'The harbor was quiet!', 'Was anyone there?', 'Nobody.']);
eq(cut('Mr. Quill and Dr. Lind met St. Anne. J. R. Hale wrote 3.14 in a.b form. Done'), ['Mr. Quill and Dr. Lind met St. Anne.', 'J. R. Hale wrote 3.14 in a.b form.', 'Done']);
eq(cut('He said, \u201cGo home.\u201d She said \u201cNo!\u201d (Maybe.) Fine\u2026 Then left.'), ['He said, \u201cGo home.\u201d', 'She said \u201cNo!\u201d', '(Maybe.)', 'Fine\u2026', 'Then left.']);
eq(cut('\u3053\u3093\u306b\u3061\u306f\u3002\u3055\u3088\u3046\u306a\u3089\uff01'), ['\u3053\u3093\u306b\u3061\u306f\u3002', '\u3055\u3088\u3046\u306a\u3089\uff01'], 'a sentence of Japanese needs no space after it');
eq(cut('  \n  Spaces\n\n  between \t words.   And more.  \n'), ['Spaces\n\n  between \t words.', 'And more.']);
eq(cut(''), []); eq(cut('   '), []); eq(cut('* * *   . . .  \u2014'), [], 'nothing to say');
eq(Speak.say('a  b\n c', { a: 0, b: 7 }), 'a b c', 'the text for the engine has plain spaces');

// ---- positions: every piece is a range of the text, in order, and says what is there
const book = ('The tide came in slowly and the lights answered one another across the water, and nobody on the quay spoke. '.repeat(30)) + 'Last one here.';
for (const max of [20, 50, 400, 4000]) {
  const ps = Speak.chunks(book, [], 0, max); let at = 0;
  ps.forEach(p => { assert(p.a >= at && p.b > p.a && p.b - p.a <= Math.max(20, max), 'piece ' + p.a + '-' + p.b + ' at max ' + max); assert(!/^\s|\s$/.test(book.slice(p.a, p.b))); at = p.b; });
  eq(ps.map(p => book.slice(p.a, p.b)).join('').replace(/\s/g, ''), book.replace(/\s/g, ''), 'nothing is lost at max ' + max);
}
{ const from = 2400, ps = Speak.chunks(book, [], from, 400); assert(ps[0].a >= from && ps[0].a - from < 5); }
{ const t = 'x'.repeat(5000); const ps = Speak.chunks(t, [], 0, 400); assert(ps.every(p => p.b - p.a <= 400) && ps.map(p => p.b - p.a).reduce((a, b) => a + b) === 5000, 'a long run without a space is cut at the limit'); }
{ const t = 'ab \ud83d\ude00'.repeat(300), ps = Speak.chunks(t, [], 0, 21); assert(ps.every(p => !/[\ud800-\udbff]$/.test(t.slice(p.a, p.b)) && !/^[\udc00-\udfff]/.test(t.slice(p.a, p.b))), 'no emoji is cut in two'); }
eq(cut('word '.repeat(30).trim(), 40).every(s => s.length <= 40 && !/^\s|\s$/.test(s)), true, 'cut at spaces');
for (const bad of ['.', '....', 'Mr.', 'a'.repeat(1e6), '. '.repeat(1e5), 'Dr. '.repeat(1e5), '\u201c.\u201d '.repeat(1e5)]) { const t0 = Date.now(); Speak.chunks(bad, [], 0, 400); assert(Date.now() - t0 < 3000, 'too slow for ' + bad.slice(0, 8)); }

// ---- places where a block starts
{ const t = 'Part 1Paragraph 0. It goes on.Second one'; eq(cut(t, 400, [6, 30]), ['Part 1', 'Paragraph 0.', 'It goes on.', 'Second one'].map(x => x), 'a heading without a stop is one piece');
  eq(cut('One two three four. Five', 400, [10]).length, 3, 'a sentence never runs over a block'); eq(cut('One', 400, [0, 0, 50]), ['One'], 'breaks outside the text'); }

// ---- the controller, against a fake page and a fake engine
const PAGE = 40, CHAPTERS = [
  'First chapter. It has some sentences in it, and each one is short enough. The tide came in. The lights answered.',
  '   ',
  'Third chapter, reached after a part with no words. It also has two sentences. And a third one follows, to be sure that it is long enough for a second page.'];
function world(opts = {}) {
  const w = { chap: 0, page: 0, busy: false, said: [], turned: [], stops: 0, starts: [], messages: [], playing: false, awake: 0, hid: 0, lang: opts.lang === undefined ? 'en' : opts.lang, session: 0, bad: opts.bad || {}, texts: opts.texts || CHAPTERS, pending: [] };
  const pageOf = o => Math.floor(o / PAGE), at = () => w.pending.splice(0);
  w.env = {
    native: { start: l => { w.starts.push(l); return w.refuse ? 0 : ++w.session; }, say: (n, id, t) => w.said.push({ n, id, t }), stop: () => { w.stops++; } },
    page: {
      now: () => w.busy ? null : { id: 'b1', chap: w.chap, n: w.texts.length, page: w.page, from: w.page * PAGE, lang: w.lang, text: w.texts[w.chap], root: null, bad: !!w.bad[w.chap] },
      where: () => w.busy ? null : { chap: w.chap, page: w.page }, pageOf,
      turn: p => { w.turned.push(p); w.page = p; w.c.moved(); },
      open: i => Promise.resolve().then(() => { w.chap = i; w.page = 0; w.c.moved(); }),
      hide: () => { w.hid++; }
    },
    breaks: () => [], lang: () => w.lang,
    ui: { playing: on => { w.playing = on; }, say: t => w.messages.push(t), awake: () => { w.awake++; } }
  };
  w.c = Speak.controller(w.env);
  w.ev = o => w.c.event(Object.assign({ s: w.session }, o));
  w.tick = () => new Promise(r => setTimeout(r, 5));
  w.ready = () => { w.c.toggle(); w.ev({ ready: true, max: 4000, voice: 'x' }); };
  return w;
}
const ids = w => w.said.map(x => x.id);
(async () => {
  // Play: the first pieces are handed over at once, and no more than two wait behind the one that is spoken.
  let w = world(); w.ready();
  assert(w.playing && w.hid === 1 && w.starts.length === 1 && w.starts[0] === 'en', 'play starts the engine with the language of the book');
  eq(ids(w), ['1:0', '1:1'], 'two pieces to start with'); eq(w.said[0].t, 'First chapter.');
  w.ev({ start: '1:0' }); eq(ids(w), ['1:0', '1:1', '1:2'], 'one more when one starts'); assert(w.awake === 1);
  w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); eq(ids(w).length, 4);
  // The page turns along, by position.
  const pieces = Speak.chunks(CHAPTERS[0], [], 0, 400); assert(pieces.some(p => Math.floor(p.a / PAGE) > 0), 'the test chapter is longer than a page');
  const last = pieces.length - 1; for (let k = 2; k <= last; k++) { w.ev({ done: '1:' + (k - 1) }); w.ev({ start: '1:' + k }); }
  eq(w.page, Math.floor(pieces[last].a / PAGE), 'the page of the piece that is spoken'); assert(w.turned.length >= 1 && w.playing, 'turning along does not end the reading');
  // The chapter ends: the empty one is skipped, the third opens, and a new run of pieces starts.
  w.ev({ done: '1:' + last }); await w.tick();
  eq([w.chap, w.playing], [2, true], 'goes on in the next chapter, past one with no words'); eq(w.said[w.said.length - 2].id, '3:0'); eq(w.said[w.said.length - 2].t, 'Third chapter, reached after a part with no words.');
  assert(w.stops === 0, 'no stop while it goes on');
  // A late piece of the old chapter is ignored.
  const n = w.said.length; w.ev({ start: '1:0' }); w.ev({ done: '1:2' }); eq(w.said.length, n, 'late answers of an earlier chapter');
  // The end of the book.
  const p2 = Speak.chunks(CHAPTERS[2], [], 0, 400); for (let k = 0; k < p2.length; k++) { w.ev({ start: '3:' + k }); w.ev({ done: '3:' + k }); } await w.tick();
  eq([w.playing, w.stops], [false, 1], 'the end of the book stops the engine and the button'); eq(w.page, Math.floor(p2[p2.length - 1].a / PAGE));

  // Stops: a tap on the button, and what the app reports.
  w = world(); w.ready(); w.c.toggle(); eq([w.playing, w.stops], [false, 1], 'tap again');
  for (const why of ['screen', 'book', 'focus', 'noisy']) { w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ stopped: why }); eq([w.playing, w.stops], [false, 0], why + ' ends it without a second stop'); }
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ err: '1:0' }); eq([w.playing, w.stops, w.messages.length], [false, 1, 1], 'an error of the engine');

  // Late news of an earlier reading: stop, play again at once.
  w = world(); w.ready(); const first = w.session; w.c.toggle(); w.c.toggle(); eq(w.session, first + 1, 'a new session'); w.c.event({ s: first, stopped: 'pause' }); w.c.event({ s: first, ready: true, max: 400 });
  const before = w.said.length; assert(w.playing && before === 2, 'what the first reading says after it ended does not touch the second');
  w.ev({ ready: true, max: 400 }); eq(w.said.length, before + 2); w.ev({ ready: true, max: 400 }); eq(w.said.length, before + 2, 'a second ready does not start the pieces again');

  // The engine is still starting when the person stops.
  w = world(); w.c.toggle(); w.c.toggle(); w.ev({ ready: true, max: 400 }); w.c.event({ s: 1, ready: true, max: 400 }); eq([w.said.length, w.playing], [0, false], 'stop during the start');
  w = world(); w.refuse = true; w.c.toggle(); eq([w.playing, w.messages.length], [false, 1], 'the engine could not be started');

  // Reasons the app gives for refusing: each one has a message of its own, and the button is back.
  for (const code of ['no_engine', 'no_voice', 'network_only', 'engine', 'unknown']) { w = world({ lang: 'pt-BR' }); w.c.toggle(); w.ev({ fail: code }); eq([w.playing, w.messages.length], [false, 1], code); }
  w = world({ lang: 'pt-BR' }); w.c.toggle(); w.ev({ fail: 'no_voice' }); assert(/pt-BR/.test(w.messages[0]), 'the message names the language');
  w = world({ lang: '' }); w.c.toggle(); w.ev({ fail: 'network_only' }); assert(/online voices/.test(w.messages[0]) && /does not use one/.test(w.messages[0]) && !/\(\)/.test(w.messages[0]), 'the message says why, and has no empty brackets');
  assert(new Set(['no_engine', 'no_voice', 'network_only', 'engine'].map(c => { const v = world(); v.c.toggle(); v.ev({ fail: c }); return v.messages[0]; })).size === 4, 'four different messages');

  // The person moves the page, or goes to another place: the reading ends, and is not pulled back.
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.page = 1; w.c.moved(); eq([w.playing, w.stops], [false, 1], 'a turn of the page'); w.page = 0; w.c.moved();
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.chap = 2; w.c.moved(); eq(w.playing, false, 'a jump to another chapter');
  w = world(); w.c.toggle(); w.page = 1; w.c.moved(); eq([w.playing, w.stops], [false, 1], 'a turn while the engine starts');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.env.page.where = () => ({ chap: 0, page: Math.floor(pieces[0].a / PAGE) }); w.c.moved(); assert(w.playing, 'a new layout that keeps the text where it was does not stop it');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.busy = true; w.c.moved(); eq(w.playing, false, 'a chapter that is loading');

  // Where it goes on: from the page, or from where it was stopped when the page is the same.
  w = world(); w.page = 1; w.ready(); eq(w.said[0].t, Speak.say(CHAPTERS[0], Speak.chunks(CHAPTERS[0], [], PAGE, 400)[0]), 'from the first letter of the page');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); w.c.toggle(); w.said.length = 0; w.ready(); eq(w.said[0].t, Speak.say(CHAPTERS[0], pieces[1]), 'from the piece that was spoken, when the page is the same');
  w = world(); w.ready(); w.ev({ start: '1:0' }); w.ev({ done: '1:0' }); w.ev({ start: '1:1' }); w.c.toggle(); w.said.length = 0; w.env.page.now = () => ({ id: 'other', chap: 0, n: 3, page: 0, from: 0, lang: 'en', text: CHAPTERS[0], root: null }); w.ready(); eq(w.said[0].t, 'First chapter.', 'another book starts at its page');

  // A chapter that could not be read is skipped, not read out.
  w = world({ bad: { 0: true } }); w.ready(); await w.tick(); eq([w.chap, w.said[0].id], [2, '3:0'], 'skipped, and the empty one after it too');

  // A book that has nothing to read stops by itself, without messages.
  w = world({ texts: ['...', ' '] }); w.ready(); await w.tick(); eq([w.playing, w.stops, w.said.length], [false, 1, 0], 'nothing to say');

  // ---- nothing can make a sound by accident. The debug app has no code that plays, and that is a matter of folders, so the folders are read.
  const code = t => t.replace(/\/\*[\s\S]*?\*\/|\/\/[^\n]*/g, ''), walk = d => !fs.existsSync(d) ? [] : fs.readdirSync(d, { withFileTypes: true }).reduce((a, f) => a.concat(f.isDirectory() ? walk(path.join(d, f.name)) : /\.(java|kt)$/.test(f.name) ? [path.join(d, f.name)] : []), []);
  const PLAYS = /\.(speak|playEarcon|playSilence|playSilentUtterance)\(|MediaPlayer|AudioTrack|SoundPool|ToneGenerator|RingtoneManager|AsyncPlayer|MediaSession|AAudio|Vibrator/, root = path.join(__dirname, '../..');
  const plays = set => walk(path.join(root, set, 'java')).filter(f => PLAYS.test(code(fs.readFileSync(f, 'utf8')))).map(f => path.basename(f)), names = set => walk(path.join(root, set, 'java')).map(f => path.basename(f)).sort();
  eq(plays('main'), [], 'no playing code in main, which every build has'); eq(plays('debug'), [], 'none in the debug build'); eq(plays('release'), ['DeviceVoice.java'], 'and one class in the release');
  eq(names('debug'), names('release'), 'each class of one build has its twin in the other'); assert(walk(path.join(root, 'main', 'java')).length > 20, 'the folders are where this test looks');
  const quiet = fs.readFileSync(walk(path.join(root, 'debug', 'java'))[0], 'utf8'); assert(/synthesizeToFile\(/.test(code(quiet)), 'the debug one writes files');
  const assets = fs.readdirSync(path.join(main, 'assets')).filter(f => /\.(js|html)$/.test(f)).map(f => fs.readFileSync(path.join(main, 'assets', f), 'utf8'));
  assert(assets.every(t => !/speechSynthesis|SpeechSynthesisUtterance|new Audio\(|<audio|AudioContext/.test(t)), 'the page has no sound of its own');
  console.log('speak.test.js: ok');
})().catch(e => { console.error(e); process.exit(1); });
