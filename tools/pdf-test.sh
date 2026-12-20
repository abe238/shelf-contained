#!/bin/bash
# Runs the PDF test screen of the debug app on one device, and checks from outside that the processes it ended are gone.
# Run: tools/pdf-test.sh SERIAL [tests with commas, or all] [more arguments for "am start", such as --es file novel.pdf --ei turns 100]
# The debug app must be on the device already. It has the name of the real app: if Android refuses it because of its signature, do NOT
# remove the app that is there, or its books and places are gone. This script stops the app and empties the log of the device.
# A file of your own: adb push x.pdf /data/local/tmp/ && adb shell run-as io.github.abe238.reader cp /data/local/tmp/x.pdf files/pdftest/
[ $# -ge 1 ] || { echo "usage: tools/pdf-test.sh SERIAL [tests] [am arguments]" >&2; exit 2; }
serial="$1"; run="${2:-all}"; shift; [ $# -gt 0 ] && shift
app=io.github.abe238.reader
adb="${ADB:-adb}"
sh() { "$adb" -s "$serial" shell "$@" </dev/null | tr -d '\r'; }
app_pid() { sh "ps -A 2>/dev/null; ps" | awk -v a=$app '$NF == a { print $2; exit }'; }
out="$(mktemp "${TMPDIR:-/tmp}/pdf-test.XXXXXX")" || exit 1
trap 'rm -f "$out"' EXIT

sh am force-stop $app
"$adb" -s "$serial" logcat -c
sh input keyevent 224  # The screen on.
sh am start -n $app/.PdfTest --es run "$run" "$@" | grep -i error && exit 1
ranked=""
for ((i = 0; i < 600; i++)); do
  "$adb" -s "$serial" logcat -d -v raw -s PdfTest </dev/null | tr -d '\r' > "$out"
  if [ -z "$ranked" ] && set -- $(sed -n 's/^rank //p' "$out") && [ $# -eq 2 ]; then
    ranked="oom_score_adj: service $(sh cat /proc/$1/oom_score_adj), app $(sh cat /proc/$2/oom_score_adj)"
  fi
  grep -q '^DONE' "$out" && break
  [ $((i % 10)) -ne 9 ] || [ -n "$(app_pid)" ] || { echo "FAILED: the app is gone"; break; }
  sleep 1
done
grep -v '^-----' "$out"
[ -z "$ranked" ] || echo "$ranked"
rc=0
grep -q '^DONE 0 failed' "$out" || { echo "FAILED: not done, or with errors"; rc=1; }
# The app itself must be found by the same look, or "gone" would say nothing.
here="$(app_pid)"
[ -n "$here" ] && [ "$(sh "[ -d /proc/$here ] && echo yes")" = yes ] || { echo "FAILED: cannot see processes here"; rc=1; }
for p in $(sed -n 's/^pid \([0-9]*\) .*/\1/p' "$out"); do
  if [ "$(sh "[ -d /proc/$p ] && echo yes")" = yes ]; then echo "FAILED: process $p is still there"; rc=1; else echo "ok process $p is gone"; fi
done
exit $rc
