#!/usr/bin/env python3
"""Stops a release when the README, the guides or the website still tell the old story. tools/release.sh runs it.

Run: tools/fresh.py WEBSITE_FOLDER [APP_FILE]
WEBSITE_FOLDER holds index.html and llms.txt. With APP_FILE the size on the website is checked as well.
"""
import html
import os
import re
import sys

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')


def read(*path):
    with open(os.path.join(*path), encoding='utf-8') as f:
        return f.read()


def words(page):
    """What a person sees of a page."""
    page = re.sub(r'(?s)<!--.*?-->|<(script|style)\b.*?</\1>', ' ', page)
    return re.sub(r'\s+', ' ', html.unescape(re.sub(r'<[^>]+>', ' ', page)))


def problems(version, sdk, readme, install, changes, context, page, llms, facts, megabytes=None, pictures=()):
    bad = []
    top = re.search(r'^## (\S+)', changes, re.M)
    if not top or top[1] != version:
        bad.append('CHANGELOG.md does not start with ' + version)
    for name, text in (('README.md', readme), ('docs/INSTALL.md', install)):
        if 'Version %s was tested' % version not in text:
            bad.append(name + ' does not say "Version %s was tested"' % version)
    site = words(page)
    if 'Version ' + version + '.' not in site:
        bad.append('index.html of the website does not say "Version %s."' % version)
    if 'Newest version: ' + version not in llms:
        bad.append('llms.txt of the website does not say "Newest version: %s"' % version)
    if re.search('coming soon|lands soon', site, re.I):
        bad.append('index.html of the website says that something is coming soon')
    android = {23: '6'}.get(sdk)  # A new minSdk needs its Android version here.
    for name, text in (('README.md', readme), ('docs/INSTALL.md', install), ('index.html', site), ('llms.txt', llms)):
        if not android or not re.search(r'Android %s(\.0)?\b' % android, text):
            bad.append('%s does not name the oldest Android that the app runs on (API %d)' % (name, sdk))
    own = 0
    for line in facts.splitlines():
        if not line.strip() or line.startswith('#'):
            continue
        since, what, pattern = (p.strip() for p in line.split(' | ', 2))
        own += since == version
        for name, text in (('README.md', readme), ('index.html', site), ('llms.txt', llms)):
            if not re.search(pattern, text, re.I):
                bad.append('%s does not mention: %s (since %s)' % (name, what, since))
    if not own:
        bad.append('tools/facts.txt has no line for ' + version)
    if megabytes is not None:
        for name, text in (('index.html', site), ('llms.txt', llms)):
            for said in re.findall(r'(\d+\.\d) MB', text):
                if said != megabytes:
                    bad.append('%s says %s MB, and the app has %s' % (name, said, megabytes))
    for p in pictures:
        if p not in readme and p not in context:
            bad.append('docs/CONTEXT.html does not show docs/screenshots/' + p)
    return bad


def main(site, app=None):
    gradle = read(root, 'app/build.gradle')
    version = re.search(r"versionName\s*=?\s*'([^']+)'", gradle)[1]
    sdk = int(re.search(r'minSdk\s*=?\s*(\d+)', gradle)[1])
    bad = problems(version, sdk, read(root, 'README.md'), read(root, 'docs/INSTALL.md'), read(root, 'CHANGELOG.md'), read(root, 'docs/CONTEXT.html'),
                   read(site, 'index.html'), read(site, 'llms.txt'), read(root, 'tools/facts.txt'),
                   '%.1f' % (os.path.getsize(app) / 1e6) if app else None, sorted(os.listdir(os.path.join(root, 'docs/screenshots'))))
    for b in bad:
        print('stale: ' + b)
    print('README, guides and website are %s for %s' % ('STALE' if bad else 'up to date', version))
    return 1 if bad else 0


if __name__ == '__main__':
    if len(sys.argv) not in (2, 3):
        sys.exit(__doc__)
    sys.exit(main(*sys.argv[1:]))
