#!/bin/bash
# Runs every check of this repository at once and prints one result for the whole tree.
# Run: tools/check.sh                 all five groups
#      tools/check.sh --gradle --offline   arguments after --gradle go to Gradle
root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root" || exit 1

gradle_args=()
while [ $# -gt 0 ]; do
  case "$1" in
    --gradle)
      shift
      while [ $# -gt 0 ]; do gradle_args[${#gradle_args[@]}]="$1"; shift; done
      ;;
    *) echo "usage: tools/check.sh [--gradle <gradle arguments>]" >&2; exit 2 ;;
  esac
done

tmp="$(mktemp -d "${TMPDIR:-/tmp}/shelf-check.XXXXXX")" || exit 1
pids=()

# ---- stop the children if we are interrupted, and always remove the temp folder
stop_children() {
  local p alive i
  for p in ${pids[@]+"${pids[@]}"}; do
    kill -TERM -- "-$p" 2>/dev/null || kill -TERM "$p" 2>/dev/null
  done
  i=0
  while [ $i -lt 10 ]; do
    alive=0
    for p in ${pids[@]+"${pids[@]}"}; do kill -0 "$p" 2>/dev/null && alive=1; done
    [ $alive -eq 0 ] && break
    sleep 0.2 2>/dev/null || sleep 1
    i=$((i + 1))
  done
  for p in ${pids[@]+"${pids[@]}"}; do
    kill -KILL -- "-$p" 2>/dev/null || kill -KILL "$p" 2>/dev/null
  done
  wait 2>/dev/null
}
interrupted() {
  trap - EXIT INT TERM HUP
  stop_children
  rm -rf "$tmp"
  exit "$1"
}
trap 'rm -rf "$tmp"' EXIT
trap 'interrupted 130' INT
trap 'interrupted 143' TERM
trap 'interrupted 129' HUP

# ---- what each group needs before it can run
need_node() {
  command -v node >/dev/null 2>&1 || { echo "node is missing: install Node.js 22 or newer." >&2; return 1; }
}
need_python() {
  command -v python3 >/dev/null 2>&1 || { echo "python3 is missing: install Python 3." >&2; return 1; }
}
need_java() {
  command -v java >/dev/null 2>&1 || { [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; } || {
    echo "java is missing: install JDK 21 and set JAVA_HOME." >&2; return 1; }
}
need_sdk() {
  local dir=""
  if [ -n "${ANDROID_HOME:-}" ] && [ -d "$ANDROID_HOME" ]; then return 0; fi
  if [ -f local.properties ]; then
    dir="$(sed -n 's/^[[:space:]]*sdk\.dir[[:space:]]*=[[:space:]]*//p' local.properties | tail -n 1 | sed 's/[[:space:]]*$//')"
    case "$dir" in /*) ;; *) [ -n "$dir" ] && dir="$root/$dir" ;; esac
    [ -n "$dir" ] && [ -d "$dir" ] && return 0
  fi
  echo "Android SDK is missing: install the Android SDK (platform 36) and set ANDROID_HOME or sdk.dir in local.properties." >&2
  return 1
}
need_chrome() {
  local chrome="${CHROME:-}"
  if [ -z "$chrome" ]; then
    if [ "$(uname)" = Darwin ]; then chrome="/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
    else chrome="google-chrome"; fi
  fi
  [ -x "$chrome" ] || command -v "$chrome" >/dev/null 2>&1 || {
    echo "Google Chrome is missing: install Chrome or set CHROME to its path." >&2; return 1; }
}

# ---- the five groups
group_gradle() {
  need_java || return 1
  need_sdk || return 1
  if [ "${#gradle_args[@]}" -gt 0 ]; then
    ./gradlew -q testDebugUnitTest lintDebug assembleDebug compileReleaseJavaWithJavac testReleaseUnitTest --tests '*ClipPlayerTest' "${gradle_args[@]}" || return 1
  else
    ./gradlew -q testDebugUnitTest lintDebug assembleDebug compileReleaseJavaWithJavac testReleaseUnitTest --tests '*ClipPlayerTest' || return 1
  fi
  app_contents
}
# The app file just built holds every part of the page and no Kotlin.
app_contents() {
  local f rc=0 list
  list="$(python3 -I -m zipfile -l app/build/outputs/apk/debug/app-debug.apk)" || return 1
  for f in app/src/main/assets/*.js app/src/main/assets/lib/hyphen.js app/src/main/assets/sample.epub app/src/main/assets/index.html assets/licenses.txt; do
    case "$list" in *"assets/${f##*assets/} "*) ;; *) echo "missing in the app file: ${f##*assets/}"; rc=1 ;; esac
  done
  case "$list" in *kotlin/*) echo "the app file holds Kotlin"; rc=1 ;; esac
  silence || rc=1
  return $rc
}
# What was built, not what the source says: the debug app holds no call that plays and no way to Google's voice, and the release classes do, with nothing of the server for tests.
silence() {
  python3 -I - app/build/outputs/apk/debug/app-debug.apk app/build/intermediates/javac/release/compileReleaseJavaWithJavac/classes/io/github/abe238/reader <<'PY'
import pathlib, re, sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
dex = b''.join(z.read(n) for n in z.namelist() if re.fullmatch(r'classes\d*\.dex', n))
has = lambda name: bytes([len(name)]) + name + b'\0' in dex  # A name in a dex file: its length, the text, a zero.
bad = ['the debug app can play: ' + n.decode() for n in (b'speak', b'playEarcon', b'playSilentUtterance', b'Landroid/media/MediaPlayer;', b'Landroid/media/AudioTrack;', b'Landroid/media/SoundPool;') if has(n)]
if not has(b'synthesizeToFile'): bad.append('the debug app has no silent voice')
release = {p.name: p.read_bytes() for p in pathlib.Path(sys.argv[2]).rglob('*.class')}
if b'\x00\x05speak' not in release['DeviceVoice.class']: bad.append('the release voice does not speak')
if b'android/media/MediaPlayer' not in release['ClipPlayer.class']: bad.append('the release does not play clips')
if b'synthesizeToFile' not in release['DeviceClips.class']: bad.append('the release makes no sound files, so it cannot go on in the middle of a sentence')
fake = b'https://localhost:8443'
if fake not in dex: bad.append('the debug app has no server for tests')
bad += ['the release knows the server for tests: ' + n for n, b in release.items() if b'localhost' in b or b'fake-root' in b or n.startswith('Wire$')]
print('\n'.join(bad)); sys.exit(bool(bad))
PY
}
group_page() {
  need_node || return 1
  need_chrome || return 1
  node app/src/test/js/page.test.js
}
group_scripts() {
  local f rc=0
  need_node || return 1
  for f in app/src/test/js/*.test.js; do
    [ "$f" = app/src/test/js/page.test.js ] || node "$f" || rc=1
  done
  return $rc
}
group_sample() {
  need_python || return 1
  local rc=0
  python3 -I app/src/test/sample/check_sample.py || rc=1
  python3 -I app/src/test/sample/check_fresh.py || rc=1
  return $rc
}
group_licenses() {
  tools/licenses.sh --check
}

# ---- run them in parallel, each with its own output file
run_group() {
  local name="$1" start rc
  shift
  start="$(date +%s)"
  ( "$@" ) > "$tmp/$name.out" 2>&1
  rc=$?
  echo "$rc" > "$tmp/$name.rc"
  echo "$(( $(date +%s) - start ))" > "$tmp/$name.secs"
}

names=(gradle page scripts sample licenses)
before="$(git status --porcelain)"

set -m  # each background job in its own process group, so an interrupt can stop it and its children
for name in "${names[@]}"; do
  run_group "$name" "group_$name" &
  pids[${#pids[@]}]=$!
done
for p in "${pids[@]}"; do wait "$p"; done
set +m
pids=()

# ---- report every group
failed=0
for name in "${names[@]}"; do
  rc="$(cat "$tmp/$name.rc" 2>/dev/null || echo 1)"
  secs="$(cat "$tmp/$name.secs" 2>/dev/null || echo 0)"
  if [ "$rc" -eq 0 ]; then
    printf 'ok      %-8s %ss\n' "$name" "$secs"
  else
    failed=$((failed + 1))
    printf 'FAILED  %-8s %ss\n' "$name" "$secs"
    tail -n 30 "$tmp/$name.out"
  fi
done

# ---- the checks must leave the tree as they found it
after="$(git status --porcelain)"
if [ "$after" != "$before" ]; then
  failed=$((failed + 1))
  printf 'FAILED  %-8s\n' tree
  printf '%s\n' "$before" > "$tmp/before"
  printf '%s\n' "$after" > "$tmp/after"
  diff -u "$tmp/before" "$tmp/after" | tail -n 30
fi

if [ "$failed" -eq 0 ]; then
  echo "all checks passed"
  exit 0
fi
echo "$failed failed"
exit 1
