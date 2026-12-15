#!/usr/bin/env python3
"""Markdown results table: one row per task, columns per configuration (the tables of README.md).

Input:  run directories, labelled; the first label's run gives the SA columns (SA time, graph
        size, walk, slowest query).
Output: the Markdown table on stdout.
Usage:  mdtable.py label=run_dir[,run_dir2...] ...   (later run dirs fill tasks missing in earlier ones)
"""
import json, sys, os, glob, re
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import analyze

def load(spec):
    label, dirs = spec.split('=', 1)
    rows = {}
    for d in dirs.split(','):
        for r in analyze.main(d):
            if r['rounds'] is None or (r['rounds'] <= 1 and r['exec_errors'] and r['sa_status'] in (None, 'disabled') and r.get('cpu', 0) < 10):
                continue  # placeholder rows (task had no classes yet)
            rows.setdefault(r['task'], r)
    return label, rows

def expected(task):
    return 'VIOL' if '_false' in task or 'drag-parser' in task else 'SAFE'

def v(r):
    if r is None:
        return '-'
    s = {'VIOLATION': 'VIOL', 'SAFE': 'SAFE', 'UNKNOWN': 'UNK'}.get(r['verdict'], str(r['verdict']))
    return f"{s} {r['rounds']} ({r.get('wall') or round(r['cpu'] or 0)})"

cfgs = [load(a) for a in sys.argv[1:]]
tasks = sorted(set(t for _, rows in cfgs for t in rows))
hdr = ['task', 'exp'] + [l for l, _ in cfgs] + ['ctx loss', 'SA s / nodes', 'pruned/branches, masked, lost (sa)', 'slowest query (sa)']
print('| ' + ' | '.join(hdr) + ' |')
print('|' + '---|' * len(hdr))
for t in tasks:
    sa = cfgs[0][1].get(t)
    w = (sa or {}).get('walk') or {}
    cells = [t.replace('_valid-assert', '').replace('_no-runtime-exception', ' (nre)'), expected(t)] + [v(rows.get(t)) for _, rows in cfgs]
    ctx = 'yes' if any((rows.get(t) or {}).get('ctx_loss') for _, rows in cfgs) else 'no'
    cells += [ctx, f"{(sa or {}).get('sa_s')} / {(sa or {}).get('graph_nodes')}",
              f"{w.get('max_pruned')}/{w.get('last_branches')}, {w.get('max_masked')}, {w.get('max_lost')}" if w else '-',
              (f"{sa['solver']['top'][0][0]} s ({sa['solver']['top'][0][2]})" if sa and sa['solver']['top'] else '-')]
    print('| ' + ' | '.join(str(c) for c in cells) + ' |')
