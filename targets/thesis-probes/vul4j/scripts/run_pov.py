#!/usr/bin/env python3
"""Run a Vul4J PoV test (single methods) under JDK 17, optionally with the SWAT agent in PRINT mode.
usage: run_pov.py VID ver mode [--sym Class:method] [--include a/b:c/d] [--tests T...] [--extra -Dk=v ...]
mode: plain | b (agent, test method as window, no -ea) | bea (b with -ea:de.uzl.its...) | c (agent, PARAMETER on --sym)

Inputs:  $PROBE_DIR/builds/<VID>/<ver>/ (build_one.py), meta.json (per entry: symbolic method, include
         packages, tests, JVM flags, workarounds), cfg/probe.cfg, runner/classes (ProbeRunner), JUnit,
         hamcrest and JAXB jars in $PROBE_DIR/m2repo, the SWAT agent ($SWAT_AGENT). PROBE_JVM and
         PROBE_JAXB add JVM flags and JAXB (retry_wa.sh).
Outputs: $PROBE_DIR/runs/<VID>/<ver>-<mode><tag>/{cmd.txt,stdout.txt,result.json,traces-sample.json}
         (test outcome and time; with the agent: traces, symbolic branches, context loss, SWAT errors).
"""
import argparse, csv, glob, json, os, re, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
SWAT_DIR = os.path.abspath(os.environ.get('SWAT_DIR', os.path.join(HERE, '../../../..')))  # SWAT checkout (default: the repo of this script)
JAVA17 = os.environ.get('JAVA17', '/usr/lib/jvm/java-17-openjdk-amd64/bin/java')
W = PROBE_DIR
SWAT = os.environ.get('SWAT_TREE', SWAT_DIR)
AGENT = os.environ.get('SWAT_AGENT', f'{SWAT}/symbolic-executor/lib/symbolic-executor.jar')
Z3 = f'{SWAT}/libs/java-library-path'
J17 = JAVA17
ap = argparse.ArgumentParser()
ap.add_argument('vid'); ap.add_argument('ver'); ap.add_argument('mode')
ap.add_argument('--sym', default=None); ap.add_argument('--include', default=None)
ap.add_argument('--tests', nargs='*', default=None); ap.add_argument('--extra', nargs='*', default=[])
ap.add_argument('--timeout', type=int, default=900); ap.add_argument('--tag', default='')
ap.add_argument('--jvm', nargs='*', default=[])
a = ap.parse_args()
meta = json.load(open(f'{W}/meta.json')).get(a.vid, {})
rows = {x['vul_id']: x for x in csv.DictReader(open(f'{W}/cfg/vul4j_dataset.csv'))}
tests = a.tests or meta.get('tests') or rows[a.vid]['failing_tests'].split(',')
include = a.include or meta.get('include')
if not include:  # default: the first three package components of the PoV test class
    include = '/'.join(tests[0].split('#')[0].split('.')[:-1][:3])
fw_default = 'junit4'
try:  # framework from the test source's imports
    tcls = tests[0].split('#')[0]
    srcs = glob.glob(f"{W}/proj/{a.vid}/**/{tcls.replace('.', '/')}.java", recursive=True)
    if srcs:
        t = open(srcs[0], errors='replace').read()
        fw_default = 'testng' if 'org.testng' in t else ('junit5' if 'org.junit.jupiter' in t else 'junit4')
except Exception:
    pass
d = f'{W}/builds/{a.vid}/{a.ver}'
M2 = f'{W}/m2repo'
JAXB = [f'{M2}/javax/xml/bind/jaxb-api/2.3.1/jaxb-api-2.3.1.jar', f'{M2}/com/sun/xml/bind/jaxb-impl/2.3.3/jaxb-impl-2.3.3.jar',
        f'{M2}/com/sun/xml/bind/jaxb-core/2.3.0.1/jaxb-core-2.3.0.1.jar', f'{M2}/javax/activation/activation/1.1.1/activation-1.1.1.jar']
fw = meta.get('fw', fw_default)
cp = [f'{W}/runner/classes'] if fw == 'junit4' else []
if fw == 'junit4':
    cp += [f'{M2}/junit/junit/4.13.2/junit-4.13.2.jar', f'{M2}/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar']
cp += [f'{d}/test-classes', f'{d}/classes'] + [e for e in open(f'{d}/cp.txt').read().strip().split(':') if e]
cp += meta.get('extra_cp', [])
if os.environ.get('PROBE_JAXB') or meta.get('jaxb'):
    cp += JAXB
if fw == 'junit5':
    cp.append(f'{M2}/org/junit/platform/junit-platform-console-standalone/' + meta.get('j5console', '1.9.3') + '/junit-platform-console-standalone-' + meta.get('j5console', '1.9.3') + '.jar')
out = f'{W}/runs/{a.vid}/{a.ver}-{a.mode}{a.tag}'
os.makedirs(out, exist_ok=True)
cmd = [J17, '-Xmx6g', '-Xss16m'] + meta.get('jvm', []) + a.jvm + os.environ.get('PROBE_JVM', '').split()
if a.mode != 'plain':
    sym = a.sym or meta.get('sym')
    inc = include
    if a.mode in ('b', 'bea'):
        # the symbolic window is the (first) test method itself: everything it runs is traced
        c0, m0 = tests[0].split('#') if '#' in tests[0] else (tests[0], '.*')
        m0 = re.sub(r'\[.*$', '', m0)
        sym = meta.get('bsym') or (c0.replace('.', '/') + ':' + m0)
        tpkg = '/'.join(c0.split('.')[:-1])
        inc = inc + ('' if any(tpkg.startswith(i) for i in inc.split(':')) else ':' + tpkg)
    cmd += [f'-javaagent:{AGENT}', f'-Djava.library.path={Z3}', f'-Dconfig.path={W}/cfg/probe.cfg',
            f'-Dlogging.directory={out}/swatlogs', f'-Dinstrumentation.includePackages={inc}',
            f'-Dinstrumentation.parameter.symbolicPattern={sym}', '-XX:TieredStopAtLevel=1']
    if a.mode == 'bea':
        cmd += ['-ea:de.uzl.its...']
    cmd += a.extra
if fw == 'junit4':
    cmd += ['-cp', ':'.join(cp), 'ProbeRunner'] + tests
elif fw == 'testng':
    cls = sorted({t.split('#')[0] for t in tests})
    cmd += ['-cp', ':'.join(cp), 'org.testng.TestNG', '-d', f'{out}/testng-out', '-testclass', ','.join(cls),
            '-methods', ','.join(t.replace('#', '.') for t in tests if '#' in t)]
elif fw == 'junit5':
    cmd += ['-cp', ':'.join(cp), 'org.junit.platform.console.ConsoleLauncher', '--disable-banner', '--details=summary',
            '--fail-if-no-tests'] + [f'--select-method={t}' for t in tests]
open(f'{out}/cmd.txt', 'w').write(' '.join(cmd) + '\n')
t0 = time.time()
try:
    mod = rows[a.vid]['failing_module']
    cwd = os.path.join(W, 'proj', a.vid, '' if mod in ('root', '') else mod)
    if meta.get('cwd'):
        cwd = os.path.join(W, 'proj', a.vid, meta['cwd'])
    p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=a.timeout, cwd=cwd)
    rc, txt = p.returncode, p.stdout.decode('utf-8', 'replace')
except subprocess.TimeoutExpired as e:
    rc, txt = 'timeout', (e.stdout or b'').decode('utf-8', 'replace')
wall = round(time.time() - t0, 2)
open(f'{out}/stdout.txt', 'w').write(txt)
res = {'vid': a.vid, 'ver': a.ver, 'mode': a.mode, 'rc': rc, 'wall': wall, 'tests': tests}
m = re.search(r'PROBE-RESULT run=(\d+) failed=(\d+) ignored=(\d+) ms=(\d+)', txt)
if m:
    res.update(run=int(m[1]), failed=int(m[2]), test_ms=int(m[4]))
elif fw == 'testng':
    m = re.search(r'Total tests run: (\d+), (?:Passes: \d+, )?Failures: (\d+), Skips: (\d+)', txt)
    if m:
        res.update(run=int(m[1]), failed=int(m[2]) + int(m[3]), test_ms=int(wall * 1000))
elif fw == 'junit5':
    m1 = re.search(r'(\d+) tests successful', txt); m2 = re.search(r'(\d+) tests failed', txt)
    if m1 and m2:
        res.update(run=int(m1[1]) + int(m2[1]), failed=int(m2[1]), test_ms=int(wall * 1000))
res['failures'] = [l for l in txt.split('\n') if l.startswith('PROBE-FAILURE') and '  at ' not in l][:5]
# traces printed in PRINT mode
traces = []
dec = json.JSONDecoder()
pos = 0
while True:
    i = txt.find('\n{', pos)
    if i < 0:
        break
    try:
        obj, end = dec.raw_decode(txt, i + 1)
        if isinstance(obj, dict) and 'trace' in obj:
            traces.append(obj)
        pos = end
    except Exception:
        pos = i + 2
res['n_traces'] = len(traces)
if traces:
    def issym(b):
        return b.get('type') == 'Branch' and not b.get('concreteOnly') and b.get('constraint') not in (None, '(assert true)')
    br = sum(1 for t in traces for b in (t.get('trace') or []) if b.get('type') == 'Branch')
    sbr = sum(1 for t in traces for b in (t.get('trace') or []) if issym(b))
    res['callback_branches'] = sum(1 for t in traces for b in (t.get('trace') or []) if b.get('type') == 'Branch' and b.get('callback'))
    res['branches'] = br; res['sym_branches'] = sbr
    res['traces_with_sym'] = sum(1 for t in traces if any(issym(b) for b in (t.get('trace') or [])))
    res['inputs'] = max(len(t.get('inputs') or []) for t in traces)
    res['context_loss'] = sum(1 for t in traces if t.get('symbolicContextLoss'))
    res['precision_loss'] = sum(1 for t in traces if t.get('symbolicPrecisionLoss'))
    cl = {}
    sym_missing = {}
    for t in traces:
        for inv in t.get('missingInvocations') or []:
            k = inv['owner'] + '.' + inv['name']
            if inv.get('contextLoss'):
                cl[k] = cl.get(k, 0) + inv.get('count', 1)
            elif inv.get('isSymbolic'):
                sym_missing[k] = sym_missing.get(k, 0) + inv.get('count', 1)
    res['context_loss_methods'] = dict(sorted(cl.items(), key=lambda x: -x[1])[:15])
    res['symbolic_uninstrumented_calls'] = dict(sorted(sym_missing.items(), key=lambda x: -x[1])[:15])
    json.dump(traces[:3] + ([max(traces, key=lambda t: sum(1 for b in t.get('trace') or [] if issym(b)))] if traces else []), open(f'{out}/traces-sample.json', 'w'))
# error signatures
sigs = ['MethodTooLargeException', 'VerifyError', 'ClassFormatError', 'NoClassDefFoundError', 'InaccessibleObjectException',
        'IllegalAccessError', 'StackOverflowError', 'OutOfMemoryError', 'ASSERTION FAILED', 'SWATException', 'InstrumentationException',
        'NotImplementedException', 'UnsupportedOperationException', 'NullPointerException', 'ClassCastException', 'java.lang.AssertionError: [SWAT',
        'Exception in thread', 'Error during', 'ErrorHandler']
logtxt = txt
for f in glob.glob(f'{out}/swatlogs/**/*', recursive=True):
    if os.path.isfile(f):
        try:
            logtxt += open(f, errors='replace').read()
        except Exception:
            pass
res['sigs'] = {s: logtxt.count(s) for s in sigs if logtxt.count(s)}
errl = [l.strip()[:300] for l in logtxt.split('\n') if (' ERROR ' in l or 'ERROR]' in l or '[ERROR' in l) ]
res['swat_errors'] = errl[:8]
res['n_swat_errors'] = len(errl)
json.dump(res, open(f'{out}/result.json', 'w'), indent=1)
print(json.dumps({k: v for k, v in res.items() if k not in ('swat_errors',)}))
