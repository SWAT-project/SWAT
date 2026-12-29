#!/usr/bin/env python3
"""Compile the drivers of drivers/drivers.json and check their oracles concretely, before any exploration.
usage: validate.py [ID ...] [--port P] [--no-compile] [--jobs N]

For every entry (default: all): compile the driver (with swatprobe/Oracle.java) with javac --release 8 -proc:none (no annotation
processors from the classpath, e.g. lombok)
against the vulnerable version's classes and classpath into $PROBE_DIR/explore/cls/d<ID>, and check that it
compiles against the fixed version too; then run it once per input under the agent (explore.py with
--iters 1 and the input as --seed; with the entry's --sinks for a sink oracle):
  vulnerable version: every input of "violate" must give a violation, the seed must not;
  fixed version:      the seed, every input of "violate" and every input of "fixed_clean" must not.
A run that crashed (NoClassDefFoundError, an exception out of main) counts as not as expected.
A run violates if TargetDriver records a violation (the driver's SWAT-PROBE-VIOLATION marker or SWAT's
"SWAT sink violation" line). An input is passed as main's args[0] (explore.py --seed); the driver parses
it (a char input is its first char).
Inputs:  drivers/drivers.json and drivers/**.java (next to this script), $PROBE_DIR/builds/<VID>/{vuln,fixed}/,
         javac of JDK 17 ($JAVAC, default /usr/lib/jvm/java-17-openjdk-amd64/bin/javac), explore.py's inputs.
Outputs: $PROBE_DIR/explore/cls/d<ID>/ (classes), $PROBE_DIR/explore/runs/<VID>-<ver>-val<k>/ (explore.py),
         $PROBE_DIR/results/validation/<ID>.json (one record per run; ok = all as expected).
Ports: P + 10*k for run k of the batch (default 21000; keep them >= 20000, away from the SV-COMP harness).
"""
import argparse, concurrent.futures, json, os, shutil, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))
REPO_PROBE = os.path.abspath(os.path.join(HERE, '..'))
JAVAC = os.environ.get('JAVAC', '/usr/lib/jvm/java-17-openjdk-amd64/bin/javac')
W = PROBE_DIR
ap = argparse.ArgumentParser()
ap.add_argument('ids', nargs='*')
ap.add_argument('--port', type=int, default=21000)
ap.add_argument('--no-compile', action='store_true')
ap.add_argument('--jobs', type=int, default=4)
a = ap.parse_args()
manifest = json.load(open(f'{REPO_PROBE}/drivers/drivers.json'))
ids = a.ids or [k for k in manifest if not k.startswith('_')]


def classpath(e, ver):
    d = f'{W}/builds/{e["vid"]}/{ver}'
    cp = [f'{d}/classes'] + [x for x in open(f'{d}/cp.txt').read().strip().split(':') if x]
    return cp + [os.path.expandvars(x) for x in e.get('extra_cp', [])]


def compile_driver(i, e):
    srcs = [f'{REPO_PROBE}/drivers/{e["source"]}', f'{REPO_PROBE}/drivers/swatprobe/Oracle.java']
    out = f'{W}/explore/cls/d{i}'
    for ver, dest in (('vuln', out), ('fixed', f'{W}/explore/cls/d{i}-fixedcheck')):
        os.makedirs(dest, exist_ok=True)
        r = subprocess.run([JAVAC, '--release', '8', '-nowarn', '-proc:none', '-encoding', 'UTF-8', '-cp', ':'.join(classpath(e, ver)),
                            '-d', dest] + srcs, capture_output=True, text=True)
        if r.returncode != 0:
            return f'javac against {ver}: {r.stderr.strip()[-1500:]}'
    return None


def run(i, e, ver, inp, k):
    tag = f'val{k}'
    cmd = [sys.executable, f'{HERE}/explore.py', e['vid'], ver, e['driver'], e['sym'], e['include'], str(a.port + 10 * k), tag,
           '--cls', f'd{i}', '--iters', '1', '--time', str(e.get('validate_time', 240)), '--seed', inp]
    if e.get('sinks'):
        cmd += ['--sinks', e['sinks']]
    if e.get('jdk17_compat'):
        cmd.append('--jdk17-compat')
    if e.get('extra'):
        cmd += ['--extra', e['extra']]
    if e.get('extra_cp'):
        cmd += ['--extra-cp', ':'.join(os.path.expandvars(x) for x in e['extra_cp'])]
    out = f'{W}/explore/runs/{e["vid"]}-{ver}-{tag}'
    if os.path.isdir(out):
        shutil.rmtree(out)  # explore.py appends to explorer.log
    t0 = time.time()
    r = subprocess.run(cmd, capture_output=True, text=True, env=dict(os.environ, PROBE_DIR=W))
    try:
        res = json.loads(r.stdout.strip().split('\n')[-1])
    except (ValueError, IndexError):
        res = {'error': (r.stdout + r.stderr)[-800:]}
    console = open(f'{out}/console.txt', errors='replace').read() if os.path.exists(f'{out}/console.txt') else ''
    log = open(f'{out}/explorer.log', errors='replace').read() if os.path.exists(f'{out}/explorer.log') else ''
    marker = [l.strip()[:300] for l in (console + log).split('\n') if 'SWAT-PROBE-VIOLATION' in l or 'SWAT sink violation:' in l]
    violated = res.get('verdict') == 'Verdict.VIOLATION' or res.get('violations_found', 0) > 0
    # A run that crashed (a class missing from the classpath, an exception out of main) proves nothing
    crash = [l.strip()[:300] for l in console.split('\n') if 'Exception in thread "main"' in l or 'NoClassDefFoundError' in l
             or 'ClassNotFoundException' in l or 'Unrecoverable' in l]
    return {'ver': ver, 'input': inp, 'violated': violated, 'crashed': crash[:3], 'verdict': res.get('verdict'), 'line': marker[0] if marker else None,
            'errors': res.get('errors') or res.get('error'), 'secs': round(time.time() - t0, 1), 'run_dir': out}


results = {}
jobs, k = [], 0
for i in ids:
    e = manifest[i]
    if not a.no_compile:
        err = compile_driver(i, e)
        if err:
            results[i] = {'ok': False, 'compile_error': err, 'when': time.strftime('%Y-%m-%d %H:%M')}
            print(i, 'COMPILE ERROR', err[:400])
            continue
    plan = [('vuln', e['seed'], False)] + [('vuln', x, True) for x in e['violate']]
    plan += [('fixed', x, False) for x in [e['seed']] + e['violate'] + e.get('fixed_clean', [])]
    for ver, inp, expect in plan:
        jobs.append((i, e, ver, inp, expect, k))
        k += 1

by_id = {}
with concurrent.futures.ThreadPoolExecutor(a.jobs) as pool:
    futs = {pool.submit(run, i, e, ver, inp, kk): (i, expect) for i, e, ver, inp, expect, kk in jobs}
    for f in concurrent.futures.as_completed(futs):
        i, expect = futs[f]
        r = f.result()
        r['expected_violation'] = expect
        r['as_expected'] = r['violated'] == expect and not r['crashed']
        by_id.setdefault(i, []).append(r)
        print(i, r['ver'], repr(r['input'])[:60], 'violated' if r['violated'] else 'clean', 'OK' if r['as_expected'] else 'UNEXPECTED',
              r['verdict'], (r['line'] or '')[:120], flush=True)

for i, runs in by_id.items():
    runs.sort(key=lambda r: (r['ver'] != 'vuln', r['input']))
    results[i] = {'ok': all(r['as_expected'] for r in runs), 'runs': runs, 'when': time.strftime('%Y-%m-%d %H:%M')}
os.makedirs(f'{W}/results/validation', exist_ok=True)
for i, r in results.items():
    json.dump(r, open(f'{W}/results/validation/{i}.json', 'w'), indent=1)
for i in ids:
    if i in results:
        print(i, 'OK' if results[i]['ok'] else 'NOT OK')
