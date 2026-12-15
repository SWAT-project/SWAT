#!/usr/bin/env python3
"""Scan Defects4J metadata: per bug, trigger-test exception types and patch size/hunk contexts.

usage:   scan_bugs.py OUT.json   (the probe wrote $PROBE_DIR/bugs.json)
Inputs:  $D4J_HOME/framework/projects/<P>/{active-bugs.csv,trigger_tests/,patches/}
Outputs: OUT.json, one record per active bug (835 in v3.0.1); used to pick bugs.txt by hand.
"""
import csv, os, re, sys, json
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))
D4J_HOME = os.environ.get('D4J_HOME', f'{PROBE_DIR}/defects4j')
FW = f'{D4J_HOME}/framework/projects'
out = []
for p in sorted(os.listdir(FW)):
    ab = os.path.join(FW, p, 'active-bugs.csv')
    if not os.path.isfile(ab):
        continue
    for row in csv.DictReader(open(ab)):
        bid = row['bug.id']
        tt = os.path.join(FW, p, 'trigger_tests', bid)
        tests, excs = [], []
        if os.path.exists(tt):
            lines = open(tt, errors='replace').read().splitlines()
            for i, l in enumerate(lines):
                if l.startswith('--- '):
                    tests.append(l[4:].strip())
                    exc = lines[i+1].split(':')[0].strip() if i+1 < len(lines) else ''
                    excs.append(exc)
        patch = os.path.join(FW, p, 'patches', f'{bid}.src.patch')
        plus = minus = 0; files = set(); hunks = []
        if os.path.exists(patch):
            for l in open(patch, errors='replace'):
                if l.startswith('+++ '): files.add(l[4:].strip()[2:]); continue
                if l.startswith('--- '): continue
                if l.startswith('@@'):
                    hunks.append(l.split('@@')[-1].strip()[:80]); continue
                if l.startswith('+') : plus += 1
                elif l.startswith('-'): minus += 1
        out.append(dict(p=p, id=bid, ntests=len(tests), excs=sorted(set(excs)), files=len(files),
                        plus=plus, minus=minus, hunks=hunks[:3], tests=tests[:3]))
json.dump(out, open(sys.argv[1], 'w'), indent=1)
