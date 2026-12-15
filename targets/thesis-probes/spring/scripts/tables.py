#!/usr/bin/env python3
"""Spring probe: a markdown table (one row per run, all columns) from emb_run.py results.

    tables.py <results.json>...      e.g. tables.py results/runs/ncs/results.json

Input: results.json files written by emb_run.py. Output: the table on stdout
(report_tables.py uses it for results/endpoint-runs.md). Columns tree nodes / covered sides and the
context-loss sources come from fields that the probe's driver patch added to http_stats.json
(patches/probe-swat.diff); without it they stay empty.
"""
import json, sys
from pathlib import Path

def short(src):
    s = src.split('(')[0]
    return s.rsplit('/', 1)[-1].replace('$', '.')

def table(files):
    rows = ['| endpoint | mode | verdict | req | solver | nodes | sides | 5xx+viol | wall s | SA s | graph n / RTE | pruned | sliced | merged | desync | context-loss sources |',
            '|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|']
    res = []
    for f in files:
        res += json.loads(Path(f).read_text())
    order = {'nosa': 0, 'sa': 1, 'sa-nre': 2}
    res.sort(key=lambda r: (r['label'].rsplit('-' + r['mode'], 1)[0], order.get(r['mode'], 9)))
    for r in res:
        sa = r.get('sa') or {}
        t = r.get('tree') or {}
        w = r.get('last_walk') or {}
        g = r.get('graph') or {}
        ep = r['label'].rsplit('-' + r['mode'], 1)[0]
        mode = r['mode'] + (' (rejected)' if sa.get('status') == 'rejected' else '')
        sad = f"{sa['duration_s']:.1f}" if sa.get('duration_s') else ''
        gs = f"{g.get('nodes')} / {g.get('rte_points')}" if g else ''
        srcs = ', '.join(sorted({short(s) for s in r.get('context_loss_sources', [])}))
        if r.get('symbolic_context_loss') and not srcs:
            srcs = '(flag only)'
        err = r.get('server_errors') or 0
        viol = r.get('violations') or 0
        rows.append(f"| {ep} | {mode} | {r.get('verdict')} | {r.get('requests')} | {r.get('solver_calls')} | {t.get('nodes')} | {t.get('covered_sides')} | {err}+{viol} | {r.get('wall_s')} | {sad} | {gs} | {w.get('pruned_sides', '')} | {w.get('sliced', '')} | {w.get('merged', '')} | {r.get('sa_desyncs')} | {srcs} |")
    return '\n'.join(rows)

if __name__ == '__main__':
    print(table(sys.argv[1:]))
