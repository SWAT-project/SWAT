#!/usr/bin/env python3
"""Test-seeded exploration of one driver with TargetDriver.
usage: explore.py VID ver driverClass symPattern include port tag [--sa graph.json] [--rank] [--cls DIR]
                  [--time T] [--iters N] [--junit Class#method...] [--marker M] [--extra '-Dk=v ...']
                  [--rlimit R] [--solver-timeout S] [--jdk17-compat] [--sa-path DIR] [--sa-entry Class#method]
                  [--sinks LIST] [--seed ARG] [--extra-cp CP]

Runs SymbolicExplorer.py -m annotation (TargetDriver) on the driver class with a PARAMETER window on
symPattern. Style 1: the compiled driver in $PROBE_DIR/explore/cls/<DIR> (drivers/), oracle = the
marker line. Style 2 (--junit): ProbeRunner runs the PoV test as the driver.
TargetDriver's settings are passed as its command-line options (--jvm-args, --violation-marker,
--target-args, --max-iterations, --time-limit, --run-timeout, --jvm-heap). Added after the probe ran:
--rlimit (TargetDriver's --solver-rlimit escalation), --solver-timeout, --jdk17-compat (the standard
--add-opens set and JAXB; needs ./gradlew :symbolic-executor:copyJdk17CompatJars), --sinks (SWAT's
sink checks as the oracle, with class preparation: their "SWAT sink violation" line is a violation
besides the marker), --seed (style 1: the driver's argument instead of its benign default), --sa-path (the
extractor run by TargetDriver, from the PARAMETER window unless --sa-entry names another method; with
a graph, style 1 passes --sa-assert-oracle, without which TargetDriver does not use a graph with the
marker oracle, so style 2 runs without SA). The probe passed them as
the SWAT_* environment variables its patched TargetDriver read (SWAT_EXTRA_JVM, ...), plus
-Dinstrumentation.parameter.assignments=true, which is no longer needed. The probe ran an agent jar
built with its patches; the default here is the branch's jar.
Set SWAT_DIR when running from a copy of this directory: the default holds only inside the repository.
Inputs:  $PROBE_DIR/builds/<VID>/<ver>/ (build_one.py), cfg/probe.cfg, a graph from cfg-extraction
         for --sa (entry: <driver> drive inter), the harness venv in $SWAT_DIR.
Outputs: $PROBE_DIR/explore/runs/<VID>-<ver>-<tag>/{cmd.txt,console.txt,explorer.log,result.json}
         (verdict, runs, exhausted, why not SAFE, last walk, desyncs, divergences, solutions). results/explore.json collects the probe's.
"""
import argparse, json, os, re, shlex, subprocess, time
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
ap.add_argument('--rlimit', type=int, default=0, help="TargetDriver's --solver-rlimit (0: none)")
ap.add_argument('--solver-timeout', type=float, default=None, help="TargetDriver's --solver-timeout in s (default: its own, 60)")
ap.add_argument('--jdk17-compat', action='store_true', help="TargetDriver's --jdk17-compat")
ap.add_argument('--sa-path', default=None, help='a cfg-extraction checkout for TargetDriver to run the extractor of (instead of --sa)')
ap.add_argument('--sa-entry', default=None, help="TargetDriver's --sa-entry (default: the PARAMETER window)")
ap.add_argument('--sinks', default=None, help="TargetDriver's --sinks (with --prepare-classes, which SA needs then)")
ap.add_argument('--seed', default=None, help="style 1: the driver's argument (main's args[0]) instead of its benign default")
ap.add_argument('--extra-cp', default='', help='more classpath entries (colon-separated) after the build\'s cp.txt')
a = ap.parse_args()
n = a.vid.split('-')[1]
d = f'{W}/builds/{a.vid}/{a.ver}'
cp = ([f'{W}/runner/classes', f'{W}/m2repo/junit/junit/4.13.2/junit-4.13.2.jar', f'{W}/m2repo/org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar', f'{d}/test-classes'] if a.junit else [f'{W}/explore/cls/' + (a.cls or n)]) + [f'{d}/classes'] + [e for e in open(f'{d}/cp.txt').read().strip().split(':') if e] + [e for e in a.extra_cp.split(':') if e]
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
elif a.seed is not None:
    target_opts.append('--target-args=' + shlex.quote(a.seed))
if a.rlimit:
    target_opts.append(f'--solver-rlimit={a.rlimit}')
if a.solver_timeout is not None:
    target_opts.append(f'--solver-timeout={a.solver_timeout}')
if a.jdk17_compat:
    target_opts.append('--jdk17-compat')
if a.sinks:
    target_opts += [f'--sinks={a.sinks}', '--prepare-classes']
env = dict(os.environ)
cmd = [PY, f'{SWAT}/symbolic-explorer/SymbolicExplorer.py', '-m', 'annotation', '-t', a.driver, '-cp'] + cp + [
       '-a', AGENT, '-c', f'{W}/cfg/probe.cfg', '-z3', f'{SWAT}/libs/java-library-path',
       '-p', a.port, '-l', out, '-jp', JAVA17, '--console-log-level', 'WARNING'] + target_opts
if a.sa:
    cmd += ['--sa-file', a.sa]
elif a.sa_path:
    cmd += ['--sa-path', a.sa_path]
if a.sa_entry:
    cmd += ['--sa-entry', a.sa_entry]
if (a.sa or a.sa_path) and not a.junit:
    # The style-1 drivers throw the AssertionError with the marker inside drive(), and main does
    # nothing after it: TargetDriver may then use the graph with the marker oracle and treat
    # returning from drive as reaching no target
    cmd += ['--sa-assert-oracle']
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
# TargetDriver.exec and final_verdict (the probe's patched driver wrote 'terminated after N iterations,
# T s, exhausted=B' and 'downgraded to UNKNOWN: ...'); the time is 'wall'
m = re.findall(r'terminated after (\d+) iterations, search (exhausted|not exhausted)', log)
if m: res.update(iterations=int(m[-1][0]), exhausted=m[-1][1] == 'exhausted')
res['violations_found'] = len(re.findall(r'Violation recorded', log))
res['downgrade'] = re.findall(r'The search is exhausted, but not SAFE: (.*)', log)
res['solver_gave_up'] = 'the solver gave up on some branch or time ran out' in log
res['divergences'] = log.count('] Diverged from branch')
m = re.findall(r'\[DFS\] Walk: (.*)', log); res['last_walk'] = m[-1] if m else None
res['desync'] = log.count('SA desync')
res['solutions'] = re.findall(r'Solution: (.*)', log)[:12]
res['n_solved'] = log.count('Solved branch')
res['errors'] = [l[:200] for l in log.split('\n') if ' ERROR ' in l or 'CRITICAL' in l][:6]
json.dump(res, open(f'{out}/result.json', 'w'), indent=1)
print(json.dumps(res))
