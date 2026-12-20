#!/bin/bash
# gate.sh LAST_VERSION [RESULT]: fails unless result.txt is about exactly this code, was compared with the last release, and nothing is more than a tenth slower or larger.
set -euo pipefail
cd "$(dirname "$0")"; f="${2:-result.txt}"
stop() { echo "speed: $1" >&2; exit 1; }
[ -f "$f" ] || stop "there is no $f: run tools/speed/speed.mjs on a real device"
[ "$(sed -n 's/^old //p' "$f")" = "$1" ] || stop "the comparison is not with $1"
[ "$(sed -n 's/^code //p' "$f")" = "$(git rev-parse HEAD:../../app/src/main 2>/dev/null || git rev-parse "HEAD:app/src/main")" ] || stop "the code has changed since it was measured"
for m in turn open memory; do
  read -r _ a b < <(grep "^$m [0-9][0-9]* [0-9][0-9]*\$" "$f") || stop "no numbers for $m"
  [ "$a" -gt 0 ] && [ "$b" -gt 0 ] || stop "$m has no real numbers"
  [ $((b * 10)) -le $((a * 11)) ] || stop "$m is worse than in $1: $b, was $a"
  echo "speed: $m $b, was $a in $1"
done
