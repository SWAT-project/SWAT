#!/usr/bin/env python3
"""Run cfg-extraction with the patched method as entry for each bug; record time, size, targets.

usage:   sa_sweep.py BUG [CLASS METHOD [TAG]]   (default: the patched class and method, tag "method")
Inputs:  $PROBE_DIR/bugs/<bug>/b.* (checkout.sh), cfg-extraction's fat jar in $CFG_DIR/build/libs.
Outputs: $PROBE_DIR/sa/<tag>/<bug>-b/{*_interprocedural.json,extractor.log,sa_result.json}.
         results/sa.json in this directory summarises the probe's graphs.
"""
import json, os, subprocess, sys, time, glob, resource
sys.path.insert(0, os.path.dirname(__file__))
from sweep import W, meta, CP_DROP, METHOD, CFG_DIR, JAVA17
JAR = f'{CFG_DIR}/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar'
JAVA = JAVA17
def run(bug, entry_cls=None, entry_m=None, tag='method', v='b', extra=()):
    out = f'{W}/sa/{tag}/{bug}-{v}'
    os.makedirs(out, exist_ok=True)
    cp = [e for e in meta(bug, v, 'cp.test').split(':') if not (CP_DROP.get(bug.split('-')[0]) and CP_DROP[bug.split('-')[0]] in e)]
    cls = entry_cls or meta(bug, v, 'classes.modified').split()[0]
    m = entry_m or METHOD[bug]
    cmd = [JAVA, '-Xmx8g', '-jar', JAR, ':'.join(cp), out, cls, m, 'inter', *extra]
    t0 = time.time()
    try:
        p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=900)
        rc, log = p.returncode, p.stdout.decode(errors='replace')
    except subprocess.TimeoutExpired as e:
        rc, log = 'TIMEOUT', (e.stdout or b'').decode(errors='replace')
    wall = time.time() - t0
    open(f'{out}/extractor.log', 'w').write(' '.join(cmd) + '\n' + log)
    res = {'bug': bug, 'entry': f'{cls}#{m}', 'rc': rc, 'wall': round(wall, 1)}
    g = glob.glob(f'{out}/*_interprocedural.json')
    if g:
        d = json.load(open(g[0]))
        meta_keys = {k: v for k, v in d.items() if not isinstance(v, (list, dict))}
        res['graph'] = os.path.basename(g[0])
        res['scalars'] = meta_keys
        for k in ('assertionPointIds', 'runtimeExceptionPointIds', 'nodes', 'incompleteNodeIds', 'asyncEntrySites'):
            if k in d and isinstance(d[k], (list, dict)):
                res[f'n_{k}'] = len(d[k])
        res['keys'] = sorted(d.keys())
    res['log_tail'] = [l for l in log.splitlines() if 'WARN' in l or 'ERROR' in l or 'Exception' in l][:6]
    json.dump(res, open(f'{out}/sa_result.json', 'w'), indent=1)
    print(json.dumps({k: res[k] for k in res if k not in ('keys', 'log_tail')}), res['log_tail'][:2], flush=True)
if __name__ == '__main__':
    run(sys.argv[1], *(sys.argv[2:4] if len(sys.argv) > 3 else []), *( [sys.argv[4]] if len(sys.argv) > 4 else []))
