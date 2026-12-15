#!/usr/bin/env python3
"""cfg-extraction with the PoV test method as entry: time, size, targets.

usage:   sa_tests.py VUL4J-<n>...
Inputs:  $PROBE_DIR/builds/<VID>/vuln/{classes,test-classes}, meta.json, cfg/vul4j_dataset.csv,
         cfg-extraction's fat jar in $CFG_DIR/build/libs.
Outputs: $PROBE_DIR/sa/tests/<VID>/ (graph, extractor.log), one JSON line per entry,
         $PROBE_DIR/sa/tests/summary-<pid>.json. results/sa.json summarises the probe's graphs.
"""
import csv, glob, json, os, re, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
SWAT_DIR = os.path.abspath(os.environ.get('SWAT_DIR', os.path.join(HERE, '../../../..')))  # SWAT checkout (default: the repo of this script)
CFG_DIR = os.path.abspath(os.environ.get('CFG_DIR', os.path.join(SWAT_DIR, '../cfg-extraction')))  # cfg-extraction checkout, jars built
JAVA17 = os.environ.get('JAVA17', '/usr/lib/jvm/java-17-openjdk-amd64/bin/java')
W = PROBE_DIR
EX = f'{CFG_DIR}/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar'
J17 = JAVA17
rows = {x['vul_id']: x for x in csv.DictReader(open(f'{W}/cfg/vul4j_dataset.csv'))}
meta = json.load(open(f'{W}/meta.json'))
res = []
for v in sys.argv[1:]:
    d = f'{W}/builds/{v}/vuln'
    if not os.path.isdir(f'{d}/classes'):
        continue
    t = (meta.get(v, {}).get('tests') or rows[v]['failing_tests'].split(','))[0]
    if '#' not in t:
        continue
    cls, m = t.split('#'); m = re.sub(r'\[.*$', '', m)
    o = f'{W}/sa/tests/{v}'
    os.makedirs(o, exist_ok=True)
    cp = f'{d}/test-classes:{d}/classes'
    t0 = time.time()
    try:
        p = subprocess.run([J17, '-Xmx12g', '-jar', EX, cp, o, cls, m, 'inter'], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=600)
        rc = p.returncode; out = p.stdout.decode(errors='replace')
    except subprocess.TimeoutExpired:
        rc, out = 'timeout', ''
    dt = round(time.time() - t0, 1)
    open(f'{o}/extractor.log', 'w').write(out)
    r = {'vid': v, 'entry': f'{cls}#{m}', 'rc': rc, 'secs': dt}
    g = glob.glob(f'{o}/*_interprocedural.json')
    if g:
        gr = json.load(open(g[0])); md = gr['metadata']
        r.update(nodes=len(gr['nodes']), edges=len(gr['edges']), methods=md.get('methodCount'), asserts=len(md.get('assertionPointIds', [])),
                 rte=len(md.get('runtimeExceptionPointIds', [])), callbacks=len(md.get('callbacksReachingAssert', [])), incomplete=md.get('isIncomplete'),
                 incomplete_nodes=sum(1 for n in gr['nodes'] if n.get('incomplete')))
    else:
        r['err'] = [l for l in out.split('\n') if 'Exception' in l or 'ERROR' in l][:3]
    res.append(r)
    print(json.dumps(r), flush=True)
json.dump(res, open(f'{W}/sa/tests/summary-{os.getpid()}.json', 'w'), indent=1)
