#!/usr/bin/env python3
"""Merges every JSON file in assets/questions/ into assets/data.js (the format the app reads).

Each file looks like {"meta": {...}, "mcqs": [...]}. Questions are merged by "id": if two files
have the same id, the file that comes later in name order wins. Progress in the app is saved by
id, so adding a new file (e.g. December) never loses anything.

Run from the repo root:  python3 tool/make_data.py
"""
import glob, json, os, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..')
ASSETS = os.path.join(ROOT, 'overlay', 'android', 'app', 'src', 'main', 'assets')
QDIR = os.path.join(ASSETS, 'questions')
SETS = ['core', 'filler', 'static']
TOPIC_ORDER = ["Appointments", "Awards", "Summits/Events", "RBI/Banking", "Government Schemes", "Sports", "Economy", "Miscellaneous"]


def fail(msg):
    print('ERROR: ' + msg)
    sys.exit(1)


files = sorted(glob.glob(os.path.join(QDIR, '*.json')))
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
months = {}
for q in qs:
    months.setdefault(str(q['month_order']), q['month'])
topics = [t for t in TOPIC_ORDER if any(q['topic'] == t for q in qs)] + sorted({q['topic'] for q in qs} - set(TOPIC_ORDER))
subtopics = sorted({q['subtopic'] for q in qs if q.get('subtopic')})
ti = {t: i for i, t in enumerate(topics)}
si = {s: i for i, s in enumerate(subtopics)}

# compact rows: [id, month_order, set, q_no, topic, question, options, answer_index, explanation, high_yield, subtopic]
rows = [[q['id'], q['month_order'], SETS.index(q['set']), q['q_no'], ti[q['topic']], q['question'], q['options'],
         q['answer_index'], q['explanation'], 1 if q.get('high_yield') else 0,
         si[q['subtopic']] if q.get('subtopic') else -1] for q in qs]
bank = {'title': 'IBPS Clerk Mains 2026 MCQ bank', 'total': len(rows), 'months': months, 'topics': topics,
        'subtopics': subtopics, 'sets': SETS, 'q': rows}
out = os.path.join(ASSETS, 'data.js')
with open(out, 'w', encoding='utf-8') as fh:
    fh.write('window.BANK=' + json.dumps(bank, ensure_ascii=False, separators=(',', ':')) + ';\n')
print(f'data.js: {len(rows)} questions, {len(months)} months, {len(subtopics)} subtopics')
