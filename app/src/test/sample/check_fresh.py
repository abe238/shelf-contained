"""Checks tools/fresh.py: it lets a release pass that tells everything, and stops one for each thing that is missing."""
import pathlib
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[4] / 'tools'))
import fresh  # noqa: E402

GOOD = dict(
    version='2.0.0', sdk=23, readme='Android 6.0 EPUB. Version 2.0.0 was tested. It sings.', install='Android 6.0. Version 2.0.0 was tested.',
    changes='# Changes\n\n## 2.0.0\n\n## 1.0.0\n', context='01-a.png', page='<p>Version 2.0.0. Android 6. EPUB. It <b>sings</b>. 0.4 MB</p><!-- coming soon -->',
    llms='Newest version: 2.0.0 Android 6.0 EPUB sings 0.4 MB', facts='# note\n1.0.0 | books | \\bEPUB\\b\n2.0.0 | singing | it sings|sings\n', megabytes='0.4', pictures=['01-a.png'])
BAD = {
    'old changelog': dict(changes='# Changes\n\n## 1.0.0\n'), 'old README': dict(readme=GOOD['readme'].replace('2.0.0', '1.0.0')),
    'old guide': dict(install='Android 6.0. Version 1.0.0 was tested.'), 'old website': dict(page=GOOD['page'].replace('2.0.0', '1.0.0')),
    'old llms.txt': dict(llms=GOOD['llms'].replace('2.0.0', '1.0.0')), 'soon': dict(page=GOOD['page'] + '<span>Coming soon</span>'),
    'feature only in a comment': dict(page=GOOD['page'].replace('It <b>sings</b>', '<!-- it sings -->')), 'format gone': dict(readme=GOOD['readme'].replace('EPUB', '')),
    'no fact for this version': dict(facts='1.0.0 | books | EPUB\n'), 'another size': dict(megabytes='0.5'), 'another Android': dict(sdk=26),
    'picture not shown': dict(pictures=['01-a.png', '02-b.png']),
}
wrong = [] if not fresh.problems(**GOOD) else ['a good release was stopped: %s' % fresh.problems(**GOOD)]
wrong += ['not noticed: ' + name for name, change in BAD.items() if not fresh.problems(**dict(GOOD, **change))]
print('\n'.join(wrong) or 'ok fresh: 1 good release passes, %d stale ones are stopped' % len(BAD))
sys.exit(bool(wrong))
