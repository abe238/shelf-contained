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
id="$$-$(date +%s)"  # Android 10 does not always empty the log. Without this, the good end of the last run could pass for this one.
sh input keyevent 224  # The screen on.
sh am start -n $app/.PdfTest --es run "$run" --es id "$id" "$@" | grep -i error && exit 1
drawing() { sh "ps -A 2>/dev/null; ps" | awk -v a="$app:pdf" 'index($NF, a) == 1 && !seen[$2]++ { n++ } END { print n + 0 }'; }
ranked=""; counted=0; counts=""
for ((i = 0; i < 600; i++)); do
  "$adb" -s "$serial" logcat -d -v raw -s PdfTest </dev/null | tr -d '\r' | awk -v b="begin $id" 'on; $0 == b { on = 1 }' > "$out"
  if [ -z "$ranked" ] && set -- $(sed -n 's/^rank //p' "$out") && [ $# -eq 2 ]; then
    service="$(sh cat /proc/$1/oom_score_adj)"; mine="$(sh cat /proc/$2/oom_score_adj)"; uid="$(sh "grep Uid /proc/$1/status" | awk '{ print $2 }')"
    ranked="ok"; [ "$service" -gt "$mine" ] && [ $((uid % 100000)) -ge 99000 ] || ranked="FAILED"
    ranked="$ranked rank and uid from outside: oom_score_adj $service, the app has $mine, uid $uid"
  fi
  want="$(sed -n 's/^count //p' "$out" | sed -n "$((counted + 1))p")"
  if [ -n "$want" ]; then
    counted=$((counted + 1)); n="$(drawing)"
    [ "$n" = "$want" ] && counts="$counts"$'\n'"ok processes while it waits: $n" || counts="$counts"$'\n'"FAILED: $n processes instead of $want"
  fi
  grep -q '^DONE' "$out" && break
  [ $((i % 10)) -ne 9 ] || [ -n "$(app_pid)" ] || { echo "FAILED: the app is gone"; break; }
  sleep 1
done
grep -v '^-----' "$out"
rc=0
[ -z "$ranked" ] || echo "$ranked"
[ -z "$counts" ] || echo "${counts#?}"
[ "$counted" = "$(grep -c '^count ' "$out")" ] || { echo "FAILED: only $counted times the processes were counted"; rc=1; }
case "$ranked$counts" in *FAILED*) rc=1 ;; esac
grep -q '^DONE 0 failed' "$out" || { echo "FAILED: not done, or with errors"; rc=1; }
# The app itself must be found by the same look, or "gone" would say nothing.
here="$(app_pid)"
[ -n "$here" ] && [ "$(sh "[ -d /proc/$here ] && echo yes")" = yes ] || { echo "FAILED: cannot see processes here"; rc=1; }
for p in $(sed -n 's/^pid \([0-9]*\) .*/\1/p' "$out"); do
  if [ "$(sh "[ -d /proc/$p ] && echo yes")" = yes ]; then echo "FAILED: process $p is still there"; rc=1; else echo "ok process $p is gone"; fi
done
# Only the screen of "web" stays open with a PDF. Nothing else may be left, whoever started it.
left="$(drawing)"
most=0; grep -q '^end web' "$out" && most=1
if [ "$left" -le $most ]; then echo "ok processes left: $left"; else echo "FAILED: $left processes left"; rc=1; fi
exit $rc
