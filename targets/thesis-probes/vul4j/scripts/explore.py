#!/usr/bin/env python3
"""Test-seeded exploration of one driver with TargetDriver.
usage: explore.py VID ver driverClass symPattern include port tag [--sa graph.json] [--rank] [--cls DIR]
                  [--time T] [--iters N] [--junit Class#method...] [--marker M] [--extra '-Dk=v ...']

Runs SymbolicExplorer.py -m annotation (TargetDriver) on the driver class with a PARAMETER window on
symPattern. Style 1: the compiled driver in $PROBE_DIR/explore/cls/<DIR> (drivers/), oracle = the
marker line. Style 2 (--junit): ProbeRunner runs the PoV test as the driver.
TargetDriver's settings are passed as its command-line options (--jvm-args, --violation-marker,
--target-args, --max-iterations, --time-limit, --run-timeout, --jvm-heap). The probe passed them as
the SWAT_* environment variables its patched TargetDriver read (SWAT_EXTRA_JVM, ...), plus
-Dinstrumentation.parameter.assignments=true, which is no longer needed. The probe ran an agent jar
built with its patches; the default here is the branch's jar.
Set SWAT_DIR when running from a copy of this directory: the default holds only inside the repository.
Inputs:  $PROBE_DIR/builds/<VID>/<ver>/ (build_one.py), cfg/probe.cfg, a graph from cfg-extraction
         for --sa (entry: <driver> drive inter), the harness venv in $SWAT_DIR.
Outputs: $PROBE_DIR/explore/runs/<VID>-<ver>-<tag>/{cmd.txt,console.txt,explorer.log,result.json}
         (verdict, runs, time, last walk, desyncs, solutions). results/explore.json collects the probe's.
"""
import argparse, json, os, re, subprocess, time
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
SWAT_DIR = os.path.abspath(os.environ.get('SWAT_DIR', os.path.join(HERE, '../../../..')))  # SWAT checkout (default: the repo of this script)
JAVA17 = os.environ.get('JAVA17', '/usr/lib/jvm/java-17-openjdk-amd64/bin/java')
W = PROBE_DIR
SWAT = SWAT_DIR
AGENT = os.environ.get('SWAT_AGENT', f'{SWAT}/symbolic-executor/lib/symbolic-executor.jar')
PY = f'{SWAT}/targets/sv-comp/scripts/.venv/bin/python3'
ap = argparse.ArgumentParser()
for x in ('vid', 'ver', 'driver', 'sym', 'include', 'port', 'tag'):
    ap.add_argument(x)
ap.add_argument('--sa'); ap.add_argument('--rank', action='store_true'); ap.add_argument('--time', type=int, default=600)
ap.add_argument('--iters', type=int, default=300); ap.add_argument('--extra', default=''); ap.add_argument('--cls', default=None); ap.add_argument('--junit', nargs='*', default=None); ap.add_argument('--marker', default='SWAT-PROBE-VIOLATION')
a = ap.parse_args()
n = a.vid.split('-')[1]
d = f'{W}/builds/{a.vid}/{a.ver}'
cp = ([f'{W}/runner/classes', f'{W}/m2repo/junit/junit/4.13.2/junit-4.13.2.jar', f'{W}/m2repo/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar', f'{d}/test-classes'] if a.junit else [f'{W}/explore/cls/' + (a.cls or n)]) + [f'{d}/classes'] + [e for e in open(f'{d}/cp.txt').read().strip().split(':') if e]
out = f'{W}/explore/runs/{a.vid}-{a.ver}-{a.tag}'
os.makedirs(out, exist_ok=True)
# This branch takes TargetDriver's settings as options, not as the probe's SWAT_* variables
jvm_args = ' '.join([f'-Dinstrumentation.transformer=PARAMETER', f'-Dinstrumentation.includePackages={a.include}',
                     f'-Dinstrumentation.parameter.symbolicPattern={a.sym}',
                     f'-Dlogging.directory={out}/swatlogs', '-XX:TieredStopAtLevel=1', '-Xss16m'] + a.extra.split())
target_opts = [f'--jvm-args={jvm_args}', f'--violation-marker={a.marker}', f'--max-iterations={a.iters}',
               f'--time-limit={a.time}', '--run-timeout=120', '--jvm-heap=4g']
if a.junit:
    target_opts.append('--target-args=' + ' '.join(a.junit))
env = dict(os.environ)
cmd = [PY, f'{SWAT}/symbolic-explorer/SymbolicExplorer.py', '-m', 'annotation', '-t', a.driver, '-cp'] + cp + [
       '-a', AGENT, '-c', f'{W}/cfg/probe.cfg', '-z3', f'{SWAT}/libs/java-library-path',
       '-p', a.port, '-l', out, '-jp', JAVA17, '--console-log-level', 'WARNING'] + target_opts
if a.sa:
    cmd += ['--sa-file', a.sa]
if a.rank:
    cmd += ['--sa-rank-distance']
open(f'{out}/cmd.txt', 'w').write(' '.join(cmd) + '\n')
t0 = time.time()
with open(f'{out}/console.txt', 'w') as f:
    try:
        subprocess.run(cmd, cwd=out, env=env, stdout=f, stderr=subprocess.STDOUT, timeout=a.time + 300)
    except subprocess.TimeoutExpired:
        pass
wall = round(time.time() - t0, 1)
log = open(f'{out}/explorer.log', errors='replace').read() if os.path.exists(f'{out}/explorer.log') else ''
res = {'vid': a.vid, 'ver': a.ver, 'tag': a.tag, 'wall': wall}
m = re.findall(r'Verdict: (Verdict\.\w+)', log); res['verdict'] = m[-1] if m else None
m = re.findall(r'terminated after (\d+) iterations, ([\d.]+) s, exhausted=(\w+)', log)
if m: res.update(iterations=int(m[-1][0]), secs=float(m[-1][1]), exhausted=m[-1][2])
res['violations_found'] = len(re.findall(r'Violation recorded', log))
res['downgrade'] = re.findall(r'downgraded to UNKNOWN: (.*)', log)
m = re.findall(r'\[DFS\] Walk: (.*)', log); res['last_walk'] = m[-1] if m else None
res['desync'] = log.count('SA desync')
res['solutions'] = re.findall(r'Solution: (.*)', log)[:12]
res['n_solved'] = log.count('Solved branch')
res['errors'] = [l[:200] for l in log.split('\n') if ' ERROR ' in l or 'CRITICAL' in l][:6]
json.dump(res, open(f'{out}/result.json', 'w'), indent=1)
print(json.dumps(res))
