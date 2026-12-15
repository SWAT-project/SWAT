#!/usr/bin/env python3
"""Aggregate counts of the deployability matrix (built, runnable, reproduces, agent outcome, mode (c)).

Inputs:  $PROBE_DIR/builds/*/build.json, $PROBE_DIR/runs/*/*/result.json, meta.json.
Outputs: one line per count with the entry numbers on stdout (results/final_counts.txt).
"""
import json, os
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
W = PROBE_DIR
meta = json.load(open(f'{W}/meta.json'))
def r(v, n):
    p = f'{W}/runs/{v}/{n}/result.json'
    return json.load(open(p)) if os.path.exists(p) else None
def oc(x):
    if x is None: return None
    if x.get('rc') == 'timeout': return 'timeout'
    if not x.get('run'): return 'crash'
    return 'F' if x['failed'] else 'P'
c = {k: [] for k in ['built', 'not_built', 'runnable', 'repro', 'repro_wa', 'no_repro', 'b_both', 'b_finished', 'b_unchanged', 'b_changed', 'b_crash', 'c_ran', 'c_sym', 'c_cl']}
for i in range(1, 80):
    v = f'VUL4J-{i}'
    b = json.load(open(f'{W}/builds/{v}/build.json')) if os.path.exists(f'{W}/builds/{v}/build.json') else None
    ok = bool(b) and all(os.path.isdir(f'{W}/builds/{v}/{ver}/{k}') for ver in ('vuln', 'fixed') for k in ('classes', 'test-classes')) and b['fixed'].get('rc') in (0, 1)
    (c['built'] if ok else c['not_built']).append(i)
    pv, pf, bv, bf = r(v, 'vuln-plain'), r(v, 'fixed-plain'), r(v, 'vuln-b'), r(v, 'fixed-b')
    if oc(pv) in ('F', 'P') and oc(pf) in ('F', 'P'):
        c['runnable'].append(i)
        if (oc(pv), oc(pf)) == ('F', 'P'):
            (c['repro_wa'] if meta.get(v, {}).get('workaround') else c['repro']).append(i)
        else:
            c['no_repro'].append(i)
    if bv and bf and oc(pv) in ('F', 'P') and oc(pf) in ('F', 'P'):
        c['b_both'].append(i)
        if oc(bv) in ('F', 'P') and oc(bf) in ('F', 'P'):
            c['b_finished'].append(i)
            (c['b_unchanged'] if (oc(bv), oc(bf)) == (oc(pv), oc(pf)) else c['b_changed']).append(i)
        else:
            c['b_crash'].append(i)
    cv, cf = r(v, 'vuln-c'), r(v, 'fixed-c')
    if cv:
        c['c_ran'].append(i)
        if (cv.get('sym_branches') or 0) + ((cf or {}).get('sym_branches') or 0) > 0: c['c_sym'].append(i)
        if (cv.get('context_loss') or 0) + ((cf or {}).get('context_loss') or 0) > 0: c['c_cl'].append(i)
for k, vv in c.items():
    print(f'{k}: {len(vv)} {vv}')
