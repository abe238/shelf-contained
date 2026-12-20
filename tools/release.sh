#!/bin/bash
# Makes the two files of a release, the signed app and its checksum, in a folder outside this repository.
# It never tags, pushes or publishes. Run: tools/release.sh FOLDER WEBSITE_FOLDER
# The website folder is a checkout of abe238/shelf-contained-site. A release stops when the README, the guides or the website are stale.
# Needs the four SHELF_ signing variables that app/build.gradle reads, JAVA_HOME and ANDROID_HOME.
set -euo pipefail
stop() { echo "release.sh: $1" >&2; exit 1; }
[ $# -eq 2 ] || stop "give one folder for the two files, and the folder of the website"
site="$(cd "$2" && pwd -P)" || stop "cannot open the folder of the website"
[ -f "$site/index.html" ] && [ -f "$site/llms.txt" ] || stop "$site is not the website"
made=""; [ -d "$1" ] || made=1
mkdir -p "$1" || stop "cannot make the folder $1"
out="$(cd "$1" && pwd -P)"
cd "$(dirname "$0")/.."
root="$(pwd -P)"
case "$out/" in "$root"/*) [ -z "$made" ] || rmdir "$out"; stop "the folder must be outside this repository" ;; esac

[ -z "$(git status --porcelain)" ] || stop "there are changes that are not committed"
commit="$(git rev-parse HEAD)"
git fetch -q --tags origin main || stop "cannot ask origin for its tags and its main branch"
[ "$(git rev-parse FETCH_HEAD)" = "$commit" ] || stop "this is not the newest commit of main on origin"
same() { [ "$(git rev-parse HEAD)" = "$commit" ] || stop "another commit was checked out while this ran"; }
number() { sed -n "s/^ *$1 *=* *'\{0,1\}\([0-9.]*\)'\{0,1\} *$/\1/p"; }
name="$(number versionName < app/build.gradle)"
code="$(number versionCode < app/build.gradle)"
[ -n "$name" ] && [ -n "$code" ] || stop "app/build.gradle has no version that this script can read"
git rev-parse -q --verify "refs/tags/v$name" > /dev/null && stop "the tag v$name exists already"
last="$(git tag --list 'v*' --sort=-v:refname | head -n 1)"
if [ -n "$last" ]; then
  was="$(git show "$last:app/build.gradle" | number versionCode)"
  [ "$code" -gt "${was:-0}" ] || stop "versionCode $code is not larger than $was in $last"
fi
file="$out/shelf-contained.apk"  # Always the same name, so one link finds the newest release.
[ ! -e "$file" ] && [ ! -e "$file.sha256" ] || stop "$file or its checksum exists already"
command -v shasum > /dev/null || stop "shasum is missing"
signer=""
for t in "${ANDROID_HOME:-}"/build-tools/*/; do [ -x "${t}apksigner" ] && [ -x "${t}aapt2" ] && signer="$t"; done
[ -n "$signer" ] || stop "apksigner is missing: set ANDROID_HOME"

python3 -I tools/fresh.py "$site" || stop "the README, the guides or the website are stale: see above"
[ -z "$last" ] || tools/speed/gate.sh "${last#v}" || stop "this version is slower than $last, or nobody measured it on a real device"
tools/check.sh || stop "a check failed"
same
./gradlew --no-daemon -q clean assembleRelease || stop "the release app could not be built"
app=app/build/outputs/apk/release/app-release.apk
cert="$("${signer}apksigner" verify --print-certs "$app" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p')"
[ "$cert" = "$(cat app/release-cert.sha256)" ] || stop "the app is signed with another key than app/release-cert.sha256"
package="$("${signer}aapt2" dump badging "$app" | sed -n "s/^package: name='\([^']*\)' versionCode='\([^']*\)' versionName='\([^']*\)'.*/\1 \2 \3/p")"
"${signer}aapt2" dump badging "$app" > "$out/.badging"; debug="$(grep -c '^application-debuggable' "$out/.badging" || true)"; rm "$out/.badging"
[ "$debug" = 0 ] || stop "the app is a debug build"
[ "$package" = "io.github.abe238.reader $code $name" ] || stop "the app says it is $package"
python3 -I tools/fresh.py "$site" "$app" || stop "the README, the guides or the website are stale: see above"
[ -z "$(git status --porcelain)" ] || stop "the build changed files in this repository"
same

cp "$app" "$file"
(cd "$out" && shasum -a 256 shelf-contained.apk > shelf-contained.apk.sha256)
echo "version $name ($code), commit $commit"
cat "$file.sha256"
echo "Push the website first or right after, so that it does not lag behind."
echo "To publish it, after looking at both files and writing the release notes to NOTES.md:"
echo "  git tag v$name $commit && git push origin v$name"
echo "  gh release create v$name --verify-tag --title \"Shelf Contained $name\" --notes-file NOTES.md '$file' '$file.sha256'"
