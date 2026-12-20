// Turns pages inside the web page and measures it. Old JavaScript only, so that it runs in every WebView.
var ratio = window.devicePixelRatio || 1, waits = {}, token = 0, shown = 0, night = false, ready = {}, spare = [];
function now() { return performance.now(); }
function say(s) { document.getElementById('say').textContent = s; Native.log(s); }
function onDrawn(t, code, w, h) { var f = waits[t]; delete waits[t]; f(code, w, h); }

/** Brings page n into a hidden element and calls back with the element and the times of each step. */
function fetchPage(n, ahead, then) {
  var t = ++token, t0 = now();
  waits[t] = function (code, w, h) {
    var t1 = now();
    if (code) { then(null, code); return; }
    var x = new XMLHttpRequest();
    x.open('GET', 'https://reader.local/rgba/' + t);
    x.responseType = 'arraybuffer';
    x.onload = function () {
      var t2 = now(), c = spare.pop() || document.createElement('canvas');
      if (c.width != w || c.height != h) { c.width = w; c.height = h; }
      var g = c.getContext('2d'), d;
      try { d = new ImageData(new Uint8ClampedArray(x.response), w, h); } catch (old) { d = g.createImageData(w, h); d.data.set(new Uint8ClampedArray(x.response)); }
      g.putImageData(d, 0, 0);
      // Giving the pixels away frees them now. Left to the garbage collector they grew to 350 MB on Android 6.
      var gone = new MessageChannel();
      gone.port1.postMessage(x.response, [x.response]);
      gone.port1.close();
      gone.port2.close();
      c.night = false;
      dress(c);
      place(c, w, h);
      then(c, { draw: t1 - t0, load: t2 - t1, put: now() - t2 });
    };
    x.send();
  };
  Native.draw(n, ahead, t);
}
function place(e, w, h) { e.style.width = w / ratio + 'px'; e.style.height = h / ratio + 'px'; document.body.insertBefore(e, document.getElementById('say')); }
/** White minus the color, done once on the picture itself. The same again takes it back. */
function dress(c) {
  if (c.night == night) return;
  var g = c.getContext('2d');
  g.globalCompositeOperation = 'difference';
  g.fillStyle = '#fff';
  g.fillRect(0, 0, c.width, c.height);
  c.night = night;
}
function painted(then) { requestAnimationFrame(function () { requestAnimationFrame(then); }); }
function show(n, then) {
  var t0 = now(), had = !!ready[n];
  function swap(e, times) {
    if (!e) { say('page ' + n + ' code ' + times); if (then) then(null); return; }
    ready[n] = e;
    e.style.visibility = 'visible';
    for (var k in ready) if (k != n) ready[k].style.visibility = 'hidden';
    painted(function () {
      var all = now() - t0;
      shown = n;
      for (var k in ready) if (k < n - 1 || k > n + 1) { ready[k].style.visibility = 'hidden'; spare.push(ready[k]); delete ready[k]; }
      if (then) then({ had: had, all: all, times: times }); else say('page ' + (n + 1) + (had ? ' ready ' : ' not ready ') + Math.round(all) + ' ms');
      if (!then && !ready[n + 1]) fetchPage(n + 1, true, function (e) { if (e) ready[n + 1] = e; });
    });
  }
  if (had) swap(ready[n]); else fetchPage(n, false, swap);
}
document.addEventListener('click', function (e) {
  var x = e.clientX / innerWidth;
  if (x > .35 && x < .65) { night = !night; for (var k in ready) dress(ready[k]); return; }
  show(Math.max(0, shown + (x < .5 ? -1 : 1)));
});

function stats(l) { l.sort(function (a, b) { return a - b; }); return Math.round(l[l.length >> 1]) + '/' + Math.round(l[Math.floor(l.length * .9)]) + '/' + Math.round(l[l.length - 1]); }
/** turns: pages with the next one drawn ahead, then as many without. Times are middle/90%/worst in ms. */
function measure(turns, done) {
  var ahead = [], cold = [], draw = [], load = [], put = [], n = 0, bad = 0;
  function step() {
    if (n >= turns) return finish();
    var go = function () { show(n, function (r) {
      if (!r) bad++; else if (r.had) ahead.push(r.all); else { cold.push(r.all); draw.push(r.times.draw); load.push(r.times.load); put.push(r.times.put); }
      n++;
      Native.turned(n);
      setTimeout(step, 30);
    }); };
    if (n % 2 || ready[n]) go(); else if (n % 4) fetchPage(n, true, function (e) { if (e) ready[n] = e; setTimeout(go, 60); }); else go();
  }
  function finish() {
    for (var k in ready) { ready[k].style.visibility = 'hidden'; spare.push(ready[k]); } ready = {};
    say('turns ' + turns + ' bad ' + bad + ' | ready ' + stats(ahead) + ' | not ready ' + stats(cold) + ' = draw ' + stats(draw) + ' load ' + stats(load) + ' put ' + stats(put));
    done(bad);
  }
  step();
}
/** One color of the page that is shown, as the canvas holds it. */
function pixel(x, y) { var c = ready[shown], d = c.getContext('2d').getImageData(x, y, 1, 1).data; return [d[0], d[1], d[2], d[3]].join(); }
Native.up();
