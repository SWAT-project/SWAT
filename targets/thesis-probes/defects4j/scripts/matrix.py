#!/usr/bin/env python3
"""Deployability matrix from sweep/<mode>/<bug>-<v>/result.json.

Inputs:  $PROBE_DIR/bugs.txt, $PROBE_DIR/sweep/{a17,a11,b0,b0noea,b1,c}/<bug>-<v>/result.json (sweep.py)
Outputs: the markdown table on stdout (the README's table was edited from it by hand).
"""
import json, os, re, glob
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))
W = PROBE_DIR
def R(mode, bug, v):
    p = f'{W}/sweep/{mode}/{bug}-{v}/result.json'
    return json.load(open(p)) if os.path.exists(p) else None
def outcome(r):
    if r is None: return None
    res = r['results']
    if not res: return 'NORESULT'
    o = []
    for x in res:
        parts = x.split()
        st = parts[1]
        exc = parts[3].rstrip(':') if st == 'FAIL' and len(parts) > 3 else ''
        o.append(st + ('(' + exc.split('.')[-1] + ')' if exc else ''))
    return ','.join(o)
def tms(r):
    return sum(int(re.search(r' (\d+)ms', x).group(1)) for x in r['results']) if r and r['results'] else None
bugs = [l.strip().replace(':', '-') for l in open(f'{W}/bugs.txt')]
rows = []
print('| bug | (a) JDK17 buggy / fixed | same as JDK11 | (b0) -ea buggy / fixed | (b0) no -ea | b0 wall x / test x | (b1) whole-test tracking | b1 test x | b1 branches (cb) / ctx | (c) traces | (c) sym br (max/trace) | (c) inputs | (c) ctx / prec loss | (c) context lost in |')
print('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
for b in bugs:
    a17b, a17f, a11b, a11f = R('a17', b, 'b'), R('a17', b, 'f'), R('a11', b, 'b'), R('a11', b, 'f')
    b0b, b0f, b0n, b1, c = R('b0', b, 'b'), R('b0', b, 'f'), R('b0noea', b, 'b'), R('b1', b, 'b'), R('c', b, 'b')
    def st(r, ref):
        if r is None: return '-'
        o = outcome(r)
        err = ''
        if r['n_errors'] and any('SWAT' in e or 'MethodTooLarge' in e for e in r['errors']):
            m = [e for e in r['errors'] if 'MethodTooLarge' in e or 'Assertion' in e or 'Unpacking' in e or 'UNPACK' in e]
            err = ' **SWAT error**' + (' MTL' if any('MethodTooLarge' in e for e in r['errors']) else '')
        same = 'ok' if o == outcome(ref) else f'changed: {o}'
        rc = '' if r['rc'] in (0, 1) else f' rc={r["rc"]}'
        return f'{same}{rc}{err}'
    a = f'{outcome(a17b)} / {outcome(a17f)}'
    same11 = 'yes' if (outcome(a17b), outcome(a17f)) == (outcome(a11b), outcome(a11f)) else f'no ({outcome(a11b)} / {outcome(a11f)})'
    slow = f"{b0b['wall']/a17b['wall']:.1f} / {tms(b0b)/max(1,tms(a17b)):.1f}" if b0b and a17b and tms(b0b) else '-'
    b1x = f"{tms(b1)/max(1,tms(a17b)):.1f}" if b1 and tms(b1) else '-'
    b1br = f"{b1.get('branches','-')} ({b1.get('callback_branches','-')}) / {b1.get('ctx_loss','-')}" if b1 else '-'
    if c:
        inv = ', '.join(k.split('(')[0].replace('java/lang/', '').replace('java/util/', '') for k in (c.get('sym_missing_invocations') or {}))
        crow = f"{c.get('n_traces','-')} | {c.get('sym_branches','-')} ({c.get('max_sym_branches_per_trace','-')}) | {c.get('inputs','-')} {','.join(c.get('input_types',[]))} | {c.get('ctx_loss','-')} / {c.get('prec_loss','-')} | {inv or '-'}"
    else:
        crow = '- | - | - | - | -'
    print(f"| {b} | {a} | {same11} | {st(b0b, a17b)} / {st(b0f, a17f)} | {st(b0n, a17b)} | {slow} | {st(b1, a17b)} | {b1x} | {b1br} | {crow} |")
