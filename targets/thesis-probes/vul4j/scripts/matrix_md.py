#!/usr/bin/env python3
"""Deployability matrix as markdown + aggregate counts.

Inputs:  $PROBE_DIR/builds/*/build.json, $PROBE_DIR/runs/*/*/{result.json,stdout.txt}, meta.json,
         cfg/vul4j_dataset.csv.
Outputs: the markdown table (the README's section 2) and the aggregate counts on stdout;
         $PROBE_DIR/matrix-full.json (results/matrix-full.json).
"""
import csv, json, os, re, glob
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
W = PROBE_DIR
rows = {x['vul_id']: x for x in csv.DictReader(open(f'{W}/cfg/vul4j_dataset.csv'))}
meta = json.load(open(f'{W}/meta.json'))
vids = [f'VUL4J-{i}' for i in range(1, 80)]
def r(v, name):
    p = f'{W}/runs/{v}/{name}/result.json'
    return json.load(open(p)) if os.path.exists(p) else None
def oc(x):
    if x is None: return '-'
    if x.get('rc') == 'timeout': return 'timeout'
    if 'run' not in x or x.get('run') in (None, 0):
        return 'crash'
    return 'F' if x['failed'] else 'P'
def swat_exc(x, v, name):
    if x is None: return 0
    p = f'{W}/runs/{v}/{name}/stdout.txt'
    if not os.path.exists(p): return 0
    t = open(p, errors='replace').read()
    return len(set(re.findall(r'\[SWAT Exception\]: ([^(@\n]{0,70})', t)))
def kinds(v, name):
    p = f'{W}/runs/{v}/{name}/stdout.txt'
    if not os.path.exists(p): return []
    t = open(p, errors='replace').read()
    k = []
    if 'MethodTooLargeException' in t: k.append('MethodTooLarge')
    if 'JSR/RET' in t: k.append('JSR/RET')
    if 'UNPACK_INVOKE_PARAMETER' in t: k.append('UNPACK_INVOKE_PARAMETER')
    if 'Error visiting Instruction MULTIANEWARRAY' in t: k.append('MULTIANEWARRAY')
    if 'VALUE FETCH' in t: k.append('VALUE FETCH: shadow address mismatch')
    if 'Concrete value of the StringBuilder does not match' in t: k.append('StringBuilder mismatch')
    if 'Error visiting Instruction INVOKESPECIAL' in t: k.append('INVOKESPECIAL')
    if 'Cannot peek at the top operand' in t: k.append('empty operand stack')
    if 'TestTimedOutException' in t: k.append('JUnit timeout')
    if 'Unrecoverable exception' in t: k.append('unrecoverable')
    if 'NoSuchMethodError' in t and 'Intrinsics.liftValue' in t: k.append('liftValue(T[]) missing')
    if 'Not implemented: <init> in de.uzl.its.swat.symbolic.value.reference.ObjectValue' in t: k.append('String[] input not encodable')
    if 'has illegal modifiers' in t: k.append('SWAT method added to an interface (ClassFormatError)')
    return k
out, agg = [], {}
def inc(k): agg[k] = agg.get(k, 0) + 1
for v in vids:
    b = json.load(open(f'{W}/builds/{v}/build.json')) if os.path.exists(f'{W}/builds/{v}/build.json') else None
    built = bool(b and b.get('vuln', {}).get('classes') and b['vuln'].get('rc') in (0, 1) and os.path.isdir(f'{W}/builds/{v}/vuln/test-classes'))
    fixed_built = bool(b and b.get('fixed', {}).get('classes') and os.path.isdir(f'{W}/builds/{v}/fixed/test-classes'))
    if b is None and not os.path.isdir(f'{W}/proj/{v}'):
        continue
    inc('attempted')
    pv, pf, bv, bf, be, cv, cf = (r(v, n) for n in ('vuln-plain', 'fixed-plain', 'vuln-b', 'fixed-b', 'vuln-bea', 'vuln-c', 'fixed-c'))
    a = f"{oc(pv)}/{oc(pf)}"
    bb = f"{oc(bv)}/{oc(bf)}"
    if built: inc('built')
    if pv: inc('a_ran')
    repro = oc(pv) == 'F' and oc(pf) == 'P'
    if repro: inc('a_reproduces')
    unchanged = pv and bv and oc(pv) == oc(bv) and (pf is None or oc(pf) == oc(bf))
    if bv:
        inc('b_ran')
        if unchanged: inc('b_unchanged')
        if oc(bv) == 'crash' or oc(bf) == 'crash': inc('b_crash')
    ks = sorted(set(kinds(v, 'vuln-b') + kinds(v, 'fixed-b') + kinds(v, 'vuln-c') + kinds(v, 'fixed-c')))
    nexc = swat_exc(bv, v, 'vuln-b') + swat_exc(bf, v, 'fixed-b')
    if nexc: inc('b_swat_exc')
    slow = round(bv['test_ms'] / max(pv['test_ms'], 1), 1) if bv and pv and bv.get('test_ms') and pv.get('test_ms') else None
    sym = meta.get(v, {}).get('sym')
    def cstr(c):
        if c is None: return ''
        if not c.get('n_traces'): return f"0 traces"
        return f"{c['n_traces']} tr, {c.get('sym_branches')} sym br, ctx-loss {c.get('context_loss')}, prec-loss {c.get('precision_loss')}"
    cl = sorted(set(list((cv or {}).get('context_loss_methods', {}) or {}) + list((cf or {}).get('context_loss_methods', {}) or {})))
    if cv: inc('c_ran')
    if cv and (cv.get('sym_branches') or 0) > 0: inc('c_sym')
    if cv and (cv.get('context_loss') or 0) == 0 and (cv.get('sym_branches') or 0) > 0: inc('c_sym_noloss_vuln')
    out.append(dict(v=v, cve=rows[v]['cve_id'], cwe=rows[v]['cwe_id'], proj=rows[v]['repo_slug'], bs=rows[v]['build_system'],
                    build=('ok' if built and fixed_built else ('vuln only' if built else 'FAIL')), a=a, wa=(meta.get(v, {}).get('workaround', '') + ' ' + meta.get(v, {}).get('note', '')).strip(),
                    b=bb, slow=slow, br=(bv or {}).get('branches'), exc=nexc, kinds=', '.join(ks),
                    sym=(sym.split(':')[0].split('/')[-1] + '.' + sym.split(':')[1]) if sym else '', c_na=meta.get(v, {}).get('c_na', ''),
                    cv=cstr(cv), cf=cstr(cf), cl=', '.join(m.replace('java/', 'j/').split('/')[-1] if False else m for m in cl[:4])))
json.dump({'rows': out, 'agg': agg}, open(f'{W}/matrix-full.json', 'w'), indent=1)
print('| ID | CVE | CWE | project | build | (a) JDK17 vuln/fixed | workaround | (b) agent vuln/fixed | slowdown | traced branches (b) | SWAT errors | (c) symbolic method | (c) vuln | (c) fixed | context loss in |')
print('|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|')
for o in out:
    print(f"| {o['v'].replace('VUL4J-','')} | {o['cve']} | {o['cwe']} | {o['proj']} | {o['build']} | {o['a']} | {o['wa']} | {o['b']} | {o['slow'] or ''} | {o['br'] or ''} | {o['kinds'] or ('-' if not o['exc'] else str(o['exc']))} | {o['sym'] or ('n/a: ' + o['c_na'] if o['c_na'] else '')} | {o['cv']} | {o['cf']} | {o['cl']} |")
print()
print(agg)
