#!/usr/bin/env python3
"""Spring probe: the tables of the report, from the probe's result files.

Derived from the script that assembled the original report from a template; the template and the
patch appendix are gone, the table code is unchanged. It prints, as markdown:
- per batch, one row per run with all columns (tables.py), in the order of the report;
- the loop-summary comparison (runs with loopSummaries/loopStateMatching against the same endpoint
  and mode without them);
- the SA sweep summary per SUT.

    report_tables.py [out.md]        (default: stdout)

Input: WORK_DIR (default: the current directory) with runs/<batch>/results.json and
sa-sweep/<sut>.json, as emb_run.py and sa_sweep.py write them. WORK_DIR=<this dir>/results uses the
probe's own results. The loop table checks explorer.log for "repeated loop-head state" (loop-state
matching); run logs are not included in results/, so there it prints "n/a".
"""
import json, os, statistics as st, sys, tempfile
from pathlib import Path
sys.path.insert(0, str(Path(__file__).parent))
from tables import table

W = Path(os.environ.get('WORK_DIR', '.'))
def load(p): return json.loads((W / p).read_text())
def tab(rows):
    with tempfile.NamedTemporaryFile('w', suffix='.json', delete=False) as f:
        json.dump(rows, f)
    return table([f.name])

real = load('runs/real/results.json')
extra = load('runs/extra/results.json')
T = {
 'rest-ncs': tab(load('runs/ncs/results.json')),
 'rest-scs, first driver': tab(load('runs/scs/results.json')),
 'rest-scs, fixed driver': tab(load('runs/scs-v2/results.json')),
 'restcountries, first driver': tab([r for r in real if r['label'].startswith('rc-')]),
 'restcountries, fixed driver': tab(load('runs/rc-v2/results.json')),
 'features-service': tab(load('runs/features/results.json')),
 'proxyprint (first driver)': tab([r for r in real if r['label'].startswith('pp-')]),
 'market': tab([r for r in real if r['label'].startswith('mk-')] + [r for r in extra if r['label'].startswith('mk-additem')]),
 'session-service': tab(load('runs/session/results.json')),
 'petclinic-rest': tab(load('runs/petclinic/results.json')),
 'rest-scs with -XDstringConcat=inline': tab([dict(r, label=r['label'].replace('-inline','')) for r in load('runs/scs-inline/results.json')]),
}
# loops: compare with the same endpoint and mode without the loop keys
base = {r['label']: r for r in load('runs/ncs/results.json') + load('runs/rc-v2/results.json') + load('runs/scs-v2/results.json')}
rows = ['| endpoint, mode | without loop keys: req / solver / nodes / sides | with loop keys: req / solver / nodes / sides | merged (last walk) | loop-state pruned |', '|---|---|---|---|---|']
for r in load('runs/ncs-loops/results.json') + [x for x in extra if x['label'].endswith('-loops')]:
    b = base.get(r['label'][:-len('-loops')], {})
    logf = W / 'runs' / ('ncs-loops' if r['label'].startswith('ncs') else 'extra') / r['label'] / 'explorer.log'
    log = logf.read_text(errors='replace') if logf.exists() else None
    lsp = 'n/a' if log is None else 'yes' if 'repeated loop-head state' in log else 'no'
    f = lambda x: f"{x.get('requests')} / {x.get('solver_calls')} / {(x.get('tree') or {}).get('nodes')} / {(x.get('tree') or {}).get('covered_sides')}" if x else 'n/a'
    rows.append(f"| {r['label'][:-len('-loops')]} | {f(b)} | {f(r)} | {(r.get('last_walk') or {}).get('merged', 0)} | {lsp} |")
T['Loop summaries and loop-state matching'] = '\n'.join(rows)
# SA sweep
rows = ['| SUT | endpoints | extracted | extract s (median / max) | nodes (median / max) | methods (median / max) | endpoints with valid-assert targets (all from incomplete nodes) | RTE targets (median / max) | rejected (async) | NRE: all branches irrelevant |',
        '|---|---|---|---|---|---|---|---|---|---|']
for sut in ['ncs', 'scs', 'restcountries', 'features', 'market', 'proxyprint']:
    rs = load(f'sa-sweep/{sut}.json'); ok = [r for r in rs if 'nodes' in r]
    mm = lambda k: f"{st.median([r.get(k) or 0 for r in ok]):g} / {max(r.get(k) or 0 for r in ok):g}"
    va = sum(1 for r in ok if r.get('assert_points', 0) > 0)
    vainc = sum(1 for r in ok if r.get('assert_points', 0) > 0 and r.get('assert_points') == r.get('incomplete'))
    rej = sum(1 for r in ok if r.get('async_nre', 0) > 0)
    withbr = [r for r in ok if (r.get('relevance_nre') or {}).get('branches')]
    allirr = sum(1 for r in withbr if r['relevance_nre']['irrelevant'] == r['relevance_nre']['branches'])
    rows.append(f"| {sut} | {len(rs)} | {len(ok)} | {mm('extract_s')} | {mm('nodes')} | {mm('methods')} | {va} ({vainc}) | {mm('rte_points')} | {rej} | {allirr} of {len(withbr)} with branches |")
T['SA sweep'] = '\n'.join(rows)
text = '\n\n'.join(f'## {k}\n\n{v}' for k, v in T.items()) + '\n'
if len(sys.argv) > 1:
    Path(sys.argv[1]).write_text(text)
    print('written', sys.argv[1], len(text.splitlines()), 'lines')
else:
    print(text)
