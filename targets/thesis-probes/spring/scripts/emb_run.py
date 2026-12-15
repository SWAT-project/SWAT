#!/usr/bin/env python3
"""
Spring probe: runs SWAT's HTTP mode on endpoints of Spring Boot SUTs, with and without SA,
several jobs in parallel (one slot = one app port + one explorer port, all in 18100-18299).

Input: a job file (jobs/*.json), a list of jobs. A job is a dict: label, jar, cfg, template, entry
(pkg.Class#method), mode (nosa | sa | sa-nre; the code also has sa-nre-noslice and nosa-nre,
which the report does not use), optional agent (jar), java_opts (list), app_args
(list), setup (requests sent once before exploring), host (user:password@localhost for Basic
auth), sa_cp (extra classpath entries for the extractor), time_limit, search_order. ${VAR} in the
job file is replaced from the environment (PROBE_DIR, WORK_DIR, EMB_DIR, *_AUTH).

Output, per job: <out>/<label>/ with app.log, explorer.log, http_stats.json and result.json;
per batch: <out>/results.json (the input of tables.py) and the extracted SA classpath in
<out>/classes/.

Mode sa-nre passes -prp no-runtime-exception.prp; the 5xx oracle that makes this mode report
VIOLATION came from the probe's driver patch (patches/probe-swat.diff), see README.md.

    emb_run.py jobs/ncs.json --slots 3 --base-port 18120 --out $WORK_DIR/runs/ncs

Environment: SWAT_DIR (default: the repository this script is in), CFG_DIR (cfg-extraction
checkout, default $SWAT_DIR/../cfg-extraction), PROBE_DIR (default: the parent of this script's
directory), WORK_DIR (default: the current directory), EMB_DIR, PROBE_CPUS (CPU list for taskset,
default: no pinning; the probe used 40-63).
"""
import argparse
import json
import os
import signal
import subprocess
import sys
import threading
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ROOT = Path(os.environ.get('SWAT_DIR') or Path(__file__).resolve().parents[4])
# used as ${PROBE_DIR} and ${WORK_DIR} in the job files
os.environ.setdefault('PROBE_DIR', str(Path(__file__).resolve().parents[1]))
os.environ.setdefault('WORK_DIR', os.getcwd())
EXPLORER = ROOT / 'symbolic-explorer' / 'SymbolicExplorer.py'
AGENT = ROOT / 'symbolic-executor' / 'lib' / 'symbolic-executor.jar'
Z3_DIR = ROOT / 'libs' / 'java-library-path'
CFG_EXTRACTION = Path(os.environ.get('CFG_DIR') or ROOT.parent / 'cfg-extraction')
PY = ROOT / 'targets' / 'sv-comp' / 'scripts' / '.venv' / 'bin' / 'python3'
TASKSET = ['taskset', '-c', os.environ['PROBE_CPUS']] if os.environ.get('PROBE_CPUS') else []


def instrumented_packages(cfg: Path) -> list[str]:
    for line in cfg.read_text().splitlines():
        if line.strip().startswith('instrumentation.includePackages='):
            return [p.strip() for p in line.split('=', 1)[1].split(':') if p.strip()]
    return []


_extract_lock = threading.Lock()


def sa_classpath(jar: Path, cfg: Path, out: Path) -> list[Path]:
    """BOOT-INF/classes plus the BOOT-INF/lib jars with classes in an instrumented package."""
    dest = out / 'classes' / jar.stem
    marker = dest / '.extracted'
    packages = instrumented_packages(cfg)
    with _extract_lock:
        if not marker.exists() or marker.stat().st_mtime < jar.stat().st_mtime:
            with zipfile.ZipFile(jar) as z:
                for name in z.namelist():
                    if (name.startswith('BOOT-INF/classes/') and name.endswith('.class')) or \
                            (name.startswith('BOOT-INF/lib/') and name.endswith('.jar')):
                        z.extract(name, dest)
            marker.touch()
    cp = [dest / 'BOOT-INF' / 'classes']
    for lib in sorted((dest / 'BOOT-INF' / 'lib').glob('*.jar')):
        with zipfile.ZipFile(lib) as z:
            if any(n.startswith(p) for n in z.namelist() for p in packages):
                cp.append(lib)
    return cp


def start_app(job, app_port, explorer_port, logfile: Path, timeout=240):
    cmd = TASKSET + ['java', f'-Xmx{job.get("heap", "4g")}', f'-Dconfig.path={Path(job["cfg"]).resolve()}',
                     f'-Dexplorer.port={explorer_port}', '-Dsolver.mode=HTTP',
                     f'-Djava.library.path={Z3_DIR}', f'-javaagent:{job.get("agent", AGENT)}', '-ea',
                     *job.get('java_opts', []),
                     '-jar', str(Path(job['jar']).resolve()), f'--server.port={app_port}', *job.get('app_args', [])]
    log = open(logfile, 'w')
    t0 = time.time()
    proc = subprocess.Popen(cmd, stdout=log, stderr=subprocess.STDOUT, cwd=logfile.parent, start_new_session=True)
    while time.time() - t0 < timeout:
        if proc.poll() is not None:
            return proc, None, f'exited with {proc.returncode}'
        text = logfile.read_text(errors='replace')
        if 'Started ' in text:
            return proc, round(time.time() - t0, 1), None
        if 'Application startup failed' in text or 'APPLICATION FAILED TO START' in text or 'Halting...' in text:
            return proc, None, 'startup failed'
        time.sleep(0.5)
    return proc, None, f'not started within {timeout}s'


def stop(proc):
    if proc.poll() is None:
        try:
            os.killpg(proc.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
    proc.wait()


def graph_stats(run_dir: Path) -> dict:
    out = {}
    for g in run_dir.glob('*_interprocedural.json'):
        try:
            d = json.loads(g.read_text())
        except Exception as e:
            return {'error': repr(e)}
        m = d.get('metadata', {})
        out = {'nodes': len(d.get('nodes', [])), 'edges': len(d.get('edges', [])),
               'methods': m.get('methodCount'),
               'assert_points': len(m.get('assertionPointIds', []) or []),
               'rte_points': len(m.get('runtimeExceptionPointIds', []) or []),
               'incomplete': sum(1 for n in d.get('nodes', []) if n.get('isIncomplete')),
               'branches': sum(1 for n in d.get('nodes', []) if n.get('stmtType') in ('JIfStmt', 'JSwitchStmt'))}
    return out


def app_log_stats(app_log: Path) -> dict:
    text = app_log.read_text(errors='replace') if app_log.exists() else ''
    lines = text.splitlines()
    return {'app_log_lines': len(lines),
            'swat_errors': sum(1 for l in lines if 'SWAT' in l and ('ERROR' in l or 'Exception' in l)),
            'context_loss_lines': sum(1 for l in lines if 'context loss' in l.lower()),
            'error_lines': sum(1 for l in lines if ' ERROR ' in l or '[ERROR' in l)}


def run_job(job, slot, base_port, out: Path):
    app_port = base_port + 2 * slot
    explorer_port = app_port + 1
    run_dir = out / job['label']
    run_dir.mkdir(parents=True, exist_ok=True)
    for f in ('http_stats.json', 'explorer.log'):
        (run_dir / f).unlink(missing_ok=True)
    res = {'label': job['label'], 'mode': job['mode'], 'template': job['template'], 'entry': job['entry']}
    proc, startup, err = start_app(job, app_port, explorer_port, run_dir / 'app.log')
    res['startup_s'] = startup
    if err:
        stop(proc)
        res['error'] = 'app ' + err
        res.update(app_log_stats(run_dir / 'app.log'))
        (run_dir / 'result.json').write_text(json.dumps(res, indent=2))
        return res
    limit = job.get('time_limit', 150)
    # setup requests (e.g. EMB's /admin/seed), sent once before the exploration
    import urllib.request
    res['setup'] = []
    for method, path in job.get('setup', []):
        try:
            req = urllib.request.Request(f'http://localhost:{app_port}{path}', method=method, data=b'' if method != 'GET' else None)
            with urllib.request.urlopen(req, timeout=120) as r:
                res['setup'].append(f'{method} {path}: {r.status}')
        except Exception as e:
            res['setup'].append(f'{method} {path}: {e!r}')
    try:
        cmd = TASKSET + [str(PY), str(EXPLORER), '-m', 'http', '--http-port', str(app_port),
                         '-u', job['template'], '-p', str(explorer_port), '-l', str(run_dir),
                         '--time-limit', str(limit), '--search-order', job.get('search_order', 'coverage')]
        if job.get('host'):
            cmd += ['--host', job['host']]
        if job['mode'] in ('sa', 'sa-nre', 'sa-nre-noslice', 'nosa-nre'):
            if job['mode'] != 'nosa-nre':
                cp = sa_classpath(Path(job['jar']).resolve(), Path(job['cfg']).resolve(), out)
                cp += [Path(p) for p in job.get('sa_cp', [])]
                cmd += ['--sa-path', str(CFG_EXTRACTION), '--sa-entry', job['entry'], '-cp', *map(str, cp)]
            if job['mode'] != 'sa':
                cmd += ['-prp', 'no-runtime-exception.prp']
            if job['mode'] == 'sa-nre-noslice':
                cmd += ['--no-sa-slicing']
        with open(run_dir / 'explorer.out', 'w') as o:
            subprocess.run(cmd, stdout=o, stderr=subprocess.STDOUT, cwd=ROOT / 'symbolic-explorer',
                           timeout=limit + 400)
    except subprocess.TimeoutExpired:
        res['error'] = 'explorer timeout'
    finally:
        stop(proc)
    sf = run_dir / 'http_stats.json'
    stats = json.loads(sf.read_text()) if sf.exists() else {'verdict': 'NO_STATS'}
    res.update(stats)
    res['graph'] = graph_stats(run_dir)
    res.update(app_log_stats(run_dir / 'app.log'))
    (run_dir / 'result.json').write_text(json.dumps(res, indent=2))
    return res


def line(r):
    sa = r.get('sa') or {}
    t = r.get('tree') or {}
    w = r.get('last_walk') or {}
    g = r.get('graph') or {}
    return (f"{r['label']:34} start={r.get('startup_s')}s verdict={r.get('verdict')} req={r.get('requests')} "
            f"solver={r.get('solver_calls')} 5xx={r.get('server_errors')} viol={r.get('violations')} "
            f"nodes={t.get('nodes')} sides={t.get('covered_sides')} wall={r.get('wall_s')} "
            f"sa={sa.get('status')}/{(sa.get('duration_s') or 0):.1f}s g={g.get('nodes')}n/{g.get('rte_points')}rte "
            f"pruned={w.get('pruned_sides')} desync={r.get('sa_desyncs')} ctxloss={r.get('symbolic_context_loss')} "
            f"err={r.get('error')}")


def main():
    p = argparse.ArgumentParser()
    p.add_argument('jobs')
    p.add_argument('--slots', type=int, default=3)
    p.add_argument('--base-port', type=int, default=18120)
    p.add_argument('--out', required=True)
    p.add_argument('--only', nargs='*')
    a = p.parse_args()
    assert 18100 <= a.base_port and a.base_port + 2 * a.slots <= 18299
    out = Path(a.out).resolve()
    out.mkdir(parents=True, exist_ok=True)
    jobs = json.loads(os.path.expandvars(Path(a.jobs).read_text()))
    if a.only:
        jobs = [j for j in jobs if any(o in j['label'] for o in a.only)]
    free = list(range(a.slots))
    lock = threading.Lock()
    results = []

    def worker(job):
        with lock:
            slot = free.pop()
        try:
            r = run_job(job, slot, a.base_port, out)
        except Exception as e:
            r = {'label': job['label'], 'mode': job['mode'], 'error': repr(e)}
        finally:
            with lock:
                free.append(slot)
        print(line(r), flush=True)
        with lock:
            results.append(r)
            (out / 'results.json').write_text(json.dumps(results, indent=2))
        return r

    with ThreadPoolExecutor(a.slots) as ex:
        list(ex.map(worker, jobs))


if __name__ == '__main__':
    main()
