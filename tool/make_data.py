#!/usr/bin/env python3
"""Merges every JSON file in assets/questions/ into assets/data.js and every test file in assets/tests/ into
assets/tests.js (the formats the app reads).

Question files look like {"meta": {...}, "mcqs": [...]}. Questions are merged by "id": if two files have the
same id, the file that comes later in name order wins. Progress in the app is saved by id, so adding a new file
(e.g. December) never loses anything.

Test files (assets/tests/) hold mock tests {"mocks": [...]} and Most Probable sets {"sets": [...]}. Every question
in them must already exist in the question bank (same id); the app looks the question up by id, so the test file
only needs to list which ids go in which test, with their marks / period / static group.

Files in SUPERSEDED are old versions that a newer file replaces; they are skipped even if still in the folder.

Run from the repo root:  python3 tool/make_data.py
"""
import glob, json, os, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
ASSETS = os.path.join(ROOT, 'overlay', 'android', 'app', 'src', 'main', 'assets')
QDIR = os.path.join(ASSETS, 'questions')
TDIR = os.path.join(ASSETS, 'tests')
# order matters: the app stores the index of the set in data.js, never in saved progress
SETS = ['core', 'filler', 'static', 'oliveboard', 'mock', 'doubtful']
TOPIC_ORDER = ["Appointments", "Awards", "Summits/Events", "RBI/Banking", "Government Schemes", "Sports", "Economy", "Miscellaneous"]
PERIODS = ['Static', 'Nov-Dec', 'Sep-Oct', 'Jun-Aug', 'Feb-May']
SECTIONS = ['A', 'B']


SUPERSEDED = {
    'IBPS_Clerk_CA_MCQ_Bank_2026.json', 'IBPS_Clerk_Static_GK_MCQ_Bank.json', 'IBPS_Clerk_MCQ_Bank_v7.json',  # -> bank v10
    'IBPS_Clerk_MCQ_Bank_v8.json',
    'IBPS_Clerk_Mains_49_GA_Mocks.json', 'IBPS_Clerk_100_GA_Practice_Sets.json',                           # -> 30 mocks, Most Probable
    'IBPS_Clerk_Most_Probable_4x150.json',                                                                # -> 4 x 300
}


def fail(msg):
    print('ERROR: ' + msg)
    sys.exit(1)


files = [f for f in sorted(glob.glob(os.path.join(QDIR, '*.json'))) if os.path.basename(f) not in SUPERSEDED]
if not files:
    fail('no .json files in ' + QDIR)

merged, origin = {}, {}
for path in files:
    name = os.path.basename(path)
    try:
        with open(path, encoding='utf-8') as fh:
            d = json.load(fh)
    except Exception as e:
        fail(f'{name} is not valid JSON: {e}')
    mcqs = d.get('mcqs') if isinstance(d, dict) else None
    if not isinstance(mcqs, list):
        fail(f'{name} has no "mcqs" list')
    for i, q in enumerate(mcqs):
        where = f'{name} question {i + 1} ({q.get("id")})'
        for k in ('id', 'month', 'month_order', 'set', 'q_no', 'topic', 'question', 'options', 'answer_index', 'explanation'):
            if k not in q:
                fail(f'{where}: missing "{k}"')
        if q['set'] not in SETS:
            fail(f'{where}: set "{q["set"]}" is not one of {SETS}')
        opts = q['options']
        if not isinstance(opts, list) or len(opts) < 2:
            fail(f'{where}: options must be a list')
        if not (0 <= q['answer_index'] < len(opts)):
            fail(f'{where}: answer_index out of range')
        if q['id'] in merged and origin[q['id']] != name:
            print(f'note: {q["id"]} from {name} replaces the one in {origin[q["id"]]}')
        merged[q['id']] = q
        origin[q['id']] = name
    print(f'{name}: {len(mcqs)} questions')

qs = sorted(merged.values(), key=lambda q: (q['month_order'], q['q_no'], q['id']))
# IBPS dropped the 2-mark statement section: every question is 1.25 marks, so the old label is shortened
for q in qs:
    if q.get('subtopic'):
        q['subtopic'] = q['subtopic'].replace(' (2-mark style)', '').strip()
months = {}
for q in qs:
    months.setdefault(str(q['month_order']), q['month'])
topics = [t for t in TOPIC_ORDER if any(q['topic'] == t for q in qs)] + sorted({q['topic'] for q in qs} - set(TOPIC_ORDER))
subtopics = sorted({q['subtopic'] for q in qs if q.get('subtopic')})
ti = {t: i for i, t in enumerate(topics)}
si = {s: i for i, s in enumerate(subtopics)}

# compact rows: [id, month_order, set, q_no, topic, question, options, answer_index, explanation, high_yield, subtopic
#                (, review_reason, original month)   <- only for "Doubtful – Review" questions
def row(q):
    r = [q['id'], q['month_order'], SETS.index(q['set']), q['q_no'], ti[q['topic']], q['question'], q['options'],
         q['answer_index'], q['explanation'], 1 if q.get('high_yield') else 0,
         si[q['subtopic']] if q.get('subtopic') else -1]
    if q.get('review_reason'):
        r += [q['review_reason'], q.get('original_month') or '']
    return r
rows = [row(q) for q in qs]
bank = {'title': 'IBPS Clerk Mains 2026 MCQ bank', 'total': len(rows), 'months': months, 'topics': topics,
        'subtopics': subtopics, 'sets': SETS, 'q': rows}
out = os.path.join(ASSETS, 'data.js')
with open(out, 'w', encoding='utf-8') as fh:
    fh.write('window.BANK=' + json.dumps(bank, ensure_ascii=False, separators=(',', ':')) + ';\n')
print(f'data.js: {len(rows)} questions, {len(months)} months, {len(subtopics)} subtopics')


# ---------- tests ----------
def test_rows(name, tname, t, default_marks):
    """-> compact test: {n, t, d, m, q: [[id, section index, marks, period index], ...]}"""
    where = f'{name} {tname}'
    need = ('questions', 'duration_minutes', 'total_marks') if 'mock_no' in t else ('questions',)
    for k in need:
        if k not in t:
            fail(f'{where}: missing "{k}"')
    qrows, total = [], 0
    for i, q in enumerate(t['questions']):
        w = f'{where} question {i + 1} ({q.get("id")})'
        if q.get('id') not in merged:
            fail(f'{w}: id is not in the question bank')
        sec = q.get('section')
        if sec is not None and sec not in SECTIONS:
            fail(f'{w}: section "{sec}" is not one of {SECTIONS}')
        marks = q.get('marks', default_marks)
        if not isinstance(marks, (int, float)) or marks <= 0:
            fail(f'{w}: bad marks')
        per = q.get('period')
        if per is not None and per not in PERIODS:
            fail(f'{w}: period "{per}" is not one of {PERIODS}')
        total += marks
        qrows.append([q['id'], SECTIONS.index(sec) if sec else -1, marks, PERIODS.index(per) if per else -1])
    t.setdefault('total_marks', total)          # Most Probable files may leave the total out
    if abs(total - t['total_marks']) > 1e-9:
        fail(f'{where}: marks add up to {total}, file says {t["total_marks"]}')
    return qrows


tests = {'periods': PERIODS, 'groups': [], 'mocks': [], 'mp': []}
for path in sorted(glob.glob(os.path.join(TDIR, '*.json'))):
    name = os.path.basename(path)
    if name in SUPERSEDED:
        print(f'{name}: skipped (replaced by a newer file)')
        continue
    try:
        with open(path, encoding='utf-8') as fh:
            d = json.load(fh)
    except Exception as e:
        fail(f'{name} is not valid JSON: {e}')
    if isinstance(d.get('mocks'), list):
        for m in d['mocks']:
            tests['mocks'].append({'n': m['mock_no'], 't': m.get('title') or f'GA Mock {m["mock_no"]}',
                                   'd': m['duration_minutes'], 'm': m['total_marks'],
                                   'q': test_rows(name, f'mock {m["mock_no"]}', m, 1)})
        print(f'{name}: {len(d["mocks"])} mocks')
    elif isinstance(d.get('sets'), list):
        # Most Probable sets: q rows get a 5th value, the index of static_group in tests['groups'] (-1 = none)
        for s in d['sets']:
            qr = test_rows(name, f'set {s["set_no"]}', s, s.get('marks_per_question', 1.25))
            for row, q in zip(qr, s['questions']):
                g = q.get('static_group')
                if g and g not in tests['groups']:
                    tests['groups'].append(g)
                row.append(tests['groups'].index(g) if g else -1)
            tests['mp'].append({'n': s['set_no'], 't': s.get('title') or f'Most Probable {s["set_no"]}',
                                'cv': s.get('covers') or '', 'm': s['total_marks'], 'q': qr})
        print(f'{name}: {len(d["sets"])} Most Probable sets')
    else:
        fail(f'{name} has neither a "mocks" nor a "sets" list')
for k in ('mocks', 'mp'):
    nums = [t['n'] for t in tests[k]]
    if len(nums) != len(set(nums)):
        fail(f'duplicate numbers in {k}')
    tests[k].sort(key=lambda t: t['n'])
with open(os.path.join(ASSETS, 'tests.js'), 'w', encoding='utf-8') as fh:
    fh.write('window.TESTS=' + json.dumps(tests, ensure_ascii=False, separators=(',', ':')) + ';\n')
print(f'tests.js: {len(tests["mocks"])} mocks, {len(tests["mp"])} Most Probable sets')
