#!/usr/bin/env python3
"""
Spring probe: line/branch coverage (JaCoCo) of the requests SWAT sent. Starts the SUT with the
JaCoCo agent only (no SWAT agent), replays every request logged in the given explorer logs ("Sending
METHOD request to: URL" plus "Request body: ..."), dumps the coverage and reports it for the
application classes. Without --runs it measures startup coverage only (the baseline).

Input: the SUT's boot jar, its application classes (--classfiles, e.g. the BOOT-INF/classes that
emb_run.py extracted) and run directories of emb_run.py (--runs, glob patterns).
Output: <out>/<name>-<label>/coverage.json (results/cov/ has the probe's), report.csv, jacoco.exec.

    replay_cov.py --name ncs --jar J --includes 'org.restncs.*' --classfiles DIR [--classfiles JAR]
                  --runs 'runs/ncs/*-nosa' --port 18290 --out cov/ [--java-opt X] [--app-arg Y] [--setup POST /admin/seed]

Environment: JACOCO_DIR (default $WORK_DIR/tools, else ./tools) with
org.jacoco.agent-0.8.13-runtime.jar and org.jacoco.cli-0.8.13-nodeps.jar (Maven Central);
PROBE_CPUS as for emb_run.py.
"""
import argparse
import csv
import glob
import json
import os
import re
import subprocess
import time
import zipfile
from pathlib import Path

import requests

TOOLS = Path(os.environ.get('JACOCO_DIR') or Path(os.environ.get('WORK_DIR', '.')) / 'tools')
TASKSET = ['taskset', '-c', os.environ['PROBE_CPUS']] if os.environ.get('PROBE_CPUS') else []
AGENT = TOOLS / 'org.jacoco.agent-0.8.13-runtime.jar'
CLI = TOOLS / 'org.jacoco.cli-0.8.13-nodeps.jar'
SEND = re.compile(r'\[HTTP DRIVER\] Sending (\w+) request to: (\S+)')
BODY = re.compile(r'\[HTTP DRIVER\] Request body: (.*)$')


def requests_of(log: Path, port: int):
    out = []
    for line in log.read_text(errors='replace').splitlines():
        m = SEND.search(line)
        if m:
            url = re.sub(r'(http://(?:[^@/]*@)?localhost):\d+', rf'\g<1>:{port}', m.group(2))
            out.append([m.group(1), url, None])
            continue
        b = BODY.search(line)
        if b and out and out[-1][2] is None:
            out[-1][2] = json.loads(b.group(1))
    return out


def main():
    p = argparse.ArgumentParser()
    p.add_argument('--name', required=True)
    p.add_argument('--jar', required=True)
    p.add_argument('--includes', required=True)
    p.add_argument('--classfiles', action='append', required=True)
    p.add_argument('--runs', action='append', default=[])
    p.add_argument('--port', type=int, default=18290)
    p.add_argument('--out', required=True)
    p.add_argument('--java-opt', action='append', default=[])
    p.add_argument('--app-arg', action='append', default=[])
    p.add_argument('--setup', nargs=2, action='append', default=[])
    p.add_argument('--label', default='swat')
    a = p.parse_args()
    out = Path(a.out) / f'{a.name}-{a.label}'
    out.mkdir(parents=True, exist_ok=True)
    out = out.resolve()
    exec_file = out / 'jacoco.exec'
    exec_file.unlink(missing_ok=True)
    log = open(out / 'app.log', 'w')
    cmd = [*TASKSET, 'java', '-Xmx2g',
           f'-javaagent:{AGENT}=destfile={exec_file},includes={a.includes},output=file',
           *a.java_opt, '-jar', str(Path(a.jar).resolve()), f'--server.port={a.port}', *a.app_arg]
    proc = subprocess.Popen(cmd, stdout=log, stderr=subprocess.STDOUT, cwd=out)
    t0 = time.time()
    while time.time() - t0 < 180:
        if 'Started ' in (out / 'app.log').read_text(errors='replace'):
            break
        time.sleep(0.5)
    for method, path in a.setup:
        requests.request(method, f'http://localhost:{a.port}{path}', timeout=60)
    reqs = []
    for pattern in a.runs:
        for d in sorted(glob.glob(pattern)):
            reqs += requests_of(Path(d) / 'explorer.log', a.port)
    codes = {}
    for method, url, body in reqs:
        try:
            if isinstance(body, str):
                r = requests.request(method, url, data=body.encode(), headers={'Content-Type': 'text/plain; charset=utf-8'}, timeout=30)
            elif body is not None:
                r = requests.request(method, url, json=body, timeout=30)
            else:
                r = requests.request(method, url, timeout=30)
            codes[r.status_code] = codes.get(r.status_code, 0) + 1
        except Exception as e:  # noqa: BLE001
            codes[type(e).__name__] = codes.get(type(e).__name__, 0) + 1
    proc.terminate()  # the JaCoCo agent writes the exec file at JVM shutdown
    proc.wait(timeout=60)
    csv_file = out / 'report.csv'
    cf = []
    for c in a.classfiles:
        cf += ['--classfiles', c]
    subprocess.run(['java', '-jar', str(CLI), 'report', str(exec_file), *cf, '--csv', str(csv_file)],
                   check=True, capture_output=True)
    lines = [0, 0]
    branches = [0, 0]
    for row in csv.DictReader(open(csv_file)):
        lines[0] += int(row['LINE_COVERED'])
        lines[1] += int(row['LINE_COVERED']) + int(row['LINE_MISSED'])
        branches[0] += int(row['BRANCH_COVERED'])
        branches[1] += int(row['BRANCH_COVERED']) + int(row['BRANCH_MISSED'])
    res = {'sut': a.name, 'label': a.label, 'requests': len(reqs), 'status_codes': codes,
           'line_covered': lines[0], 'lines': lines[1], 'line_pct': round(100 * lines[0] / max(lines[1], 1), 1),
           'branch_covered': branches[0], 'branches': branches[1],
           'branch_pct': round(100 * branches[0] / max(branches[1], 1), 1)}
    (out / 'coverage.json').write_text(json.dumps(res, indent=1))
    print(json.dumps(res))


if __name__ == '__main__':
    main()
