#!/bin/bash
# gate.sh LAST_VERSION [RESULT]: fails unless result.txt is about exactly this code, was compared with the last release, and nothing got worse.
# Equal or better is the rule, so no fixed allowance. The two versions ran by turns, and the differences of the rounds say how much the device varies by itself:
# worse is an average difference that is larger than chance explains (one-sided t test, 97.5%). A run too noisy to see a change of 5% counts as not measured.
set -euo pipefail
cd "$(dirname "$0")"; f="${2:-result.txt}"
stop() { echo "speed: $1" >&2; exit 1; }
[ -f "$f" ] || stop "there is no $f: run tools/speed/speed.mjs on a real device"
[ "$(sed -n 's/^old //p' "$f")" = "$1" ] || stop "the comparison is not with $1"
[ "$(sed -n 's/^code //p' "$f")" = "$(git rev-parse HEAD:../../app/src/main 2>/dev/null || git rev-parse "HEAD:app/src/main")" ] || stop "the code has changed since it was measured"
awk -v last="$1" '
  BEGIN { split("12.71 4.30 3.18 2.78 2.57 2.45 2.36 2.31 2.26 2.23 2.20 2.18 2.16 2.14 2.13 2.12 2.11 2.10 2.09", t, " "); split("turn open memory first", want, " ") }
  ($1 == "turn" || $1 == "open" || $1 == "memory" || $1 == "first") && ($2 == "old" || $2 == "new") { if (($1, $2) in n) twice = 1; n[$1, $2] = NF - 2; for (i = 3; i <= NF; i++) { if ($i !~ /^[1-9][0-9]*$/) wrong = 1; v[$1, $2, i - 2] = $i } }
  END {
    if (twice || wrong) { print "speed: the result holds something that is no measurement"; exit 1 }
    for (k = 1; k <= 4; k++) {
      m = want[k]; c = n[m, "old"]; if (c < 5 || c != n[m, "new"]) { print "speed: " m " needs at least 5 rounds of both versions"; bad = 1; continue }
      a = d = q = 0; for (i = 1; i <= c; i++) { a += v[m, "old", i] / c; d += (v[m, "new", i] - v[m, "old", i]) / c }
      for (i = 1; i <= c; i++) q += (v[m, "new", i] - v[m, "old", i] - d) ^ 2
      band = (c - 1 > 19 ? 2.09 : t[c - 1]) * sqrt(q / (c - 1) / c)
      say = sprintf("%s %.0f, was %.0f in %s: %+.1f%%, noise %.1f%%, %d rounds", m, a + d, a, last, 100 * d / a, 100 * band / a, c)
      if (d > band) { print "speed: WORSE, " say; bad = 1 } else if (band > a / 20) { print "speed: too noisy, measure more rounds: " say; bad = 1 } else print "speed: " say
    }
    exit bad
  }' "$f" >&2 || stop "equal or better than $1 is not shown"
