#!/bin/bash
# Builds app/src/main/assets/sample.epub from tools/sample/. Same input gives the same bytes.
# The mimetype file goes first and is stored, not compressed, as the EPUB rules require.
# The cover is drawn by tools/cover.py and is kept in tools/sample/OEBPS/images/cover.png.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
out="${1:-$here/../app/src/main/assets/sample.epub}"
python3 -I - "$here/sample" "$out" <<'PY'
import os, sys, zipfile

src, out = sys.argv[1], sys.argv[2]
STAMP = (2026, 12, 19, 0, 0, 0)

names = []
for base, dirs, files in os.walk(src):
    dirs.sort()
    for f in sorted(files):
        if f == '.DS_Store':
            continue
        names.append(os.path.relpath(os.path.join(base, f), src).replace(os.sep, '/'))
names.sort()
if 'mimetype' not in names:
    sys.exit('mimetype is missing')
names.remove('mimetype')
names.insert(0, 'mimetype')

tmp = out + '.part'
with zipfile.ZipFile(tmp, 'w') as z:
    for n in names:
        info = zipfile.ZipInfo(n, STAMP)
        info.create_system = 3
        info.external_attr = 0o644 << 16
        info.compress_type = zipfile.ZIP_STORED if n == 'mimetype' else zipfile.ZIP_DEFLATED
        with open(os.path.join(src, n), 'rb') as f:
            z.writestr(info, f.read(), compresslevel=9)
os.replace(tmp, out)
print('wrote %s (%d bytes, %d files)' % (out, os.path.getsize(out), len(names)))
PY
