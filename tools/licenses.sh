#!/bin/bash
# Builds app/src/main/assets/licenses.txt (shown under Free books, Licenses) from LICENSE, NOTICE, THIRD_PARTY_LICENSES.md and licenses/.
# Run: tools/licenses.sh           writes the file
#      tools/licenses.sh --check   exits 1 if the file is out of date
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/app/src/main/assets/licenses.txt"
tmp="$(mktemp)"
trap 'rm -f "$tmp"' EXIT
{
  echo "Licenses"
  echo "========"
  echo
  echo "NOTICE"
  echo "------"
  cat "$root/NOTICE"
  echo
  # The same words as in THIRD_PARTY_LICENSES.md, so the two cannot drift apart.
  sed -n '/^## Hyphenation patterns/,/^## Build and test tools/p' "$root/THIRD_PARTY_LICENSES.md" | sed '$d'
  for f in figtree literata newsreader vollkorn; do
    echo "Font: $f"
    echo "----------"
    cat "$root/licenses/$f-OFL.txt"
    echo
  done
  echo "Apache License 2.0 (Shelf Contained)"
  echo "------------------------------------"
  cat "$root/LICENSE"
} > "$tmp"
if [ "${1:-}" = "--check" ]; then
  cmp -s "$tmp" "$out" || { echo "licenses.txt is out of date: run tools/licenses.sh" >&2; exit 1; }
  echo "licenses.txt is up to date"
else
  cp "$tmp" "$out"
  echo "wrote $out ($(wc -c < "$out") bytes)"
fi
