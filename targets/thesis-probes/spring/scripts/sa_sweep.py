#!/usr/bin/env python3
"""
Spring probe: runs cfg-extraction on every endpoint method of a Spring Boot SUT (Spring MVC
mapping annotations or JAX-RS method annotations in the application's classes) and records the
extraction time, graph size, target points (valid-assert, no-runtime-exception), incomplete nodes,
relevance (slicing) results and whether the explorer would reject the graph (async entry sites).

Input: the SUT's boot jar and its SWAT cfg (cfg/*.cfg: includePackages selects the application
classes). Needs javap on the PATH and the extractor's fat jar (CFG_DIR/build/libs).
Output: <out dir>/<name>.json, one record per endpoint method (results/sa-sweep/ has the probe's),
and the graphs in <out dir>/<name>/<Class>_<method>/.

    sa_sweep.py <name> <jar> <cfg> <out dir>      (run with the explorer's venv python)

Environment: SWAT_DIR, CFG_DIR, PROBE_CPUS as for emb_run.py.

Known issue: javap prints class-level annotations after the methods, so a class-level mapping
annotation marks the class's last method as an endpoint. In the probe this added 4 non-endpoint
methods in market (lambdas and toDto).
"""
import json
import re
import subprocess
import sys
import time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent))
import emb_run  # noqa: E402
sys.path.insert(0, str(emb_run.ROOT / 'symbolic-explorer'))
from data.StaticAnalysisGraph.SAGraph import SAGraph  # noqa: E402

EXTRACTOR = str(emb_run.CFG_EXTRACTION / 'build' / 'libs' / 'cfg-extractor-1.0-SNAPSHOT-all.jar')
ANN = re.compile(r'(org\.springframework\.web\.bind\.annotation\.(Request|Get|Post|Put|Delete|Patch)Mapping'
                 r'|javax\.ws\.rs\.(GET|POST|PUT|DELETE|PATCH))\b')


def endpoints(classes_dir: Path, packages: list[str]) -> list[tuple[str, str]]:
    out = []
    for cf in sorted(classes_dir.rglob('*.class')):
        rel = cf.relative_to(classes_dir).as_posix()
        if not any(rel.startswith(p) for p in packages) or '$' in rel:
            continue
        txt = subprocess.run(['javap', '-v', '-p', str(cf)], capture_output=True, text=True).stdout
        cname = rel[:-6].replace('/', '.')
        method = None
        for line in txt.splitlines():
            m = re.match(r'^  (?:[\w<>\[\],.$ ]+ )?([\w$<>]+)\((.*)\)( throws .*)?;$', line)
            if m:
                method = m.group(1)
                continue
            if method and ANN.search(line) and method not in ('<init>', '<clinit>'):
                if (cname, method) not in out:
                    out.append((cname, method))
    return out


def run_one(name, cp, cname, method, out: Path):
    d = out / name / f'{cname.rsplit(".", 1)[-1]}_{method}'
    d.mkdir(parents=True, exist_ok=True)
    t0 = time.time()
    p = subprocess.run([*emb_run.TASKSET, 'java', '-Xmx4g', '-jar', EXTRACTOR, ':'.join(map(str, cp)), str(d),
                        cname, method, 'inter'], capture_output=True, text=True, timeout=600)
    dt = round(time.time() - t0, 2)
    res = {'sut': name, 'endpoint': f'{cname}#{method}', 'extract_s': dt, 'rc': p.returncode}
    g = d / f'{cname.rsplit(".", 1)[-1]}_{method}_interprocedural.json'
    if not g.exists():
        res['error'] = (p.stderr or p.stdout)[-300:]
        return res
    res.update(emb_run.graph_stats(d))
    for prop, targets in (('va', 'assertionPointIds'), ('nre', 'runtimeExceptionPointIds')):
        try:
            sg = SAGraph()
            sg.load_json_graph(str(g), targets, slicing=True)
            res[f'async_{prop}'] = len(sg.async_entry_sites())
            rel = sg.relevance_stats.as_dict() if sg.relevance_stats is not None else None
            if isinstance(rel, dict):
                res[f'relevance_{prop}'] = {k: rel.get(k) for k in ('branches', 'irrelevant', 'all_relevant')}
        except Exception as e:  # noqa: BLE001
            res[f'load_error_{prop}'] = repr(e)[:200]
    return res


def main():
    name, jar, cfg, out = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4])
    out.mkdir(parents=True, exist_ok=True)
    cp = emb_run.sa_classpath(jar.resolve(), cfg.resolve(), out)
    eps = endpoints(cp[0], emb_run.instrumented_packages(cfg))
    print(f'{name}: {len(eps)} endpoints, classpath {[p.name for p in cp]}', flush=True)
    with ThreadPoolExecutor(6) as ex:
        results = list(ex.map(lambda e: run_one(name, cp, e[0], e[1], out), eps))
    (out / f'{name}.json').write_text(json.dumps(results, indent=1))
    for r in results:
        print(json.dumps(r), flush=True)


if __name__ == '__main__':
    main()
