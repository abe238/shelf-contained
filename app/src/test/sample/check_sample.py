# Checks app/src/main/assets/sample.epub. Run: python3 -I app/src/test/sample/check_sample.py
# Only the standard library. Writes only to a temp folder.
import os, re, struct, subprocess, sys, tempfile, zipfile
import xml.etree.ElementTree as ET

root = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', '..', '..'))
epub = os.path.join(root, 'app', 'src', 'main', 'assets', 'sample.epub')
fails = []

def check(ok, what):
    if not ok:
        fails.append(what)
        print('FAIL', what)

z = zipfile.ZipFile(epub)
infos = z.infolist()
check(z.testzip() is None, 'zip is intact')
check(infos[0].filename == 'mimetype', 'mimetype is the first entry')
check(infos[0].compress_type == zipfile.ZIP_STORED and not infos[0].extra, 'mimetype is stored with no extra field')
check(z.read('mimetype') == b'application/epub+zip', 'mimetype text is exact')
names = [i.filename for i in infos]
check(len(names) == len(set(names)), 'no duplicate names')
check(all('..' not in n and not n.startswith('/') for n in names), 'no unsafe names')

# Every XML-like file is well formed and has no DOCTYPE.
for n in names:
    if n.endswith(('.xml', '.xhtml', '.opf', '.ncx')):
        data = z.read(n)
        check(b'<!DOCTYPE' not in data, n + ' has no DOCTYPE')
        try:
            ET.fromstring(data)
        except ET.ParseError as e:
            check(False, n + ' is well formed: ' + str(e))

ns = {'c': 'urn:oasis:names:tc:opendocument:xmlns:container', 'o': 'http://www.idpf.org/2007/opf', 'dc': 'http://purl.org/dc/elements/1.1/', 'h': 'http://www.w3.org/1999/xhtml'}
cont = ET.fromstring(z.read('META-INF/container.xml'))
opf_path = cont.find('.//c:rootfile', ns).get('full-path')
check(opf_path in names, 'container points to a real package file')
opf = ET.fromstring(z.read(opf_path))
base = os.path.dirname(opf_path)
check(opf.get('version') == '3.0', 'package is EPUB 3')
check(opf.findtext('.//dc:title', namespaces=ns) == 'A Small Book About Reading Offline', 'title')
check(opf.findtext('.//dc:creator', namespaces=ns) == 'Shelf Contained', 'author')
check(opf.findtext('.//dc:language', namespaces=ns) == 'en', 'language is en')
check(bool(opf.findtext('.//dc:identifier', namespaces=ns)), 'identifier exists')
check(bool(opf.findall('.//o:meta[@property="dcterms:modified"]', ns)), 'dcterms:modified exists')

items = {i.get('id'): i for i in opf.findall('o:manifest/o:item', ns)}
for i in items.values():
    check((base + '/' + i.get('href')).lstrip('/') in names, 'manifest file exists: ' + i.get('href'))
check(any('nav' in (i.get('properties') or '').split() for i in items.values()), 'a nav item exists')
check(any('cover-image' in (i.get('properties') or '').split() for i in items.values()), 'a cover-image item exists')
spine = [r.get('idref') for r in opf.findall('o:spine/o:itemref', ns)]
check(len(spine) == 4 and all(s in items for s in spine), 'four chapters in the spine')

# Nav links resolve to spine files.
nav = [i for i in items.values() if 'nav' in (i.get('properties') or '').split()][0]
navdoc = ET.fromstring(z.read(base + '/' + nav.get('href')))
links = [a.get('href') for a in navdoc.iter('{%s}a' % ns['h'])]
check(len(links) == 4 and all((base + '/' + l) in names for l in links), 'nav has four working links')

# Cover is a real PNG.
cov = [i for i in items.values() if 'cover-image' in (i.get('properties') or '').split()][0]
png = z.read(base + '/' + cov.get('href'))
check(png[:8] == b'\x89PNG\r\n\x1a\n', 'cover has the PNG signature')
w, h = struct.unpack('>II', png[16:24])
check((w, h) == (600, 900), 'cover is 600 x 900')

# Text: about 1,500 words, no em dash.
words = 0
for s in spine:
    doc = z.read(base + '/' + items[s].get('href')).decode('utf-8')
    check('\u2014' not in doc and '\u2013' not in doc, 'no dash characters in ' + s)
    text = ' '.join(t for t in ET.fromstring(doc.encode('utf-8')).itertext())
    words += len(re.findall(r"[A-Za-z0-9][A-Za-z0-9'\u2019.:/-]*", text))
check(1300 <= words <= 1800, 'about 1,500 words, found %d' % words)

# The committed file is exactly what the script builds.
with tempfile.TemporaryDirectory() as d:
    out = os.path.join(d, 'again.epub')
    r = subprocess.run(['bash', os.path.join(root, 'tools', 'sample.sh'), out], capture_output=True, text=True)
    check(r.returncode == 0, 'sample.sh runs: ' + r.stderr)
    if r.returncode == 0:
        # Names, order, sizes and CRCs, not raw bytes: deflate output can differ between zlib builds.
        def sig(path):
            return [(i.filename, i.compress_type, i.file_size, i.CRC) for i in zipfile.ZipFile(path).infolist()]
        check(sig(out) == sig(epub), 'sample.epub has the same entries as tools/sample.sh output')

print('sample: %d words, %d files' % (words, len(names)))
if fails:
    sys.exit(1)
print('check_sample.py: ok')
