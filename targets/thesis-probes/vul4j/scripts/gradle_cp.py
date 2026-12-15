#!/usr/bin/env python3
"""Compute the test runtime classpath of a Gradle Vul4J entry (current tree) into both cp.txt files.

usage:   gradle_cp.py VUL4J-<n>...
Inputs:  $PROBE_DIR/proj/VUL4J-<n> (built), cfg/benchmark.init.gradle, cfg/cp.gradle, JDK 8.
Outputs: $PROBE_DIR/builds/VUL4J-<n>/{vuln,fixed}/cp.txt (the same classpath for both versions).
"""
import csv, os, re, subprocess, sys
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
JDK8_HOME = os.environ.get('JDK8_HOME', os.path.expanduser('~/.sdkman/candidates/java/8.0.514.0+1-tem'))
W = PROBE_DIR
rows = {x['vul_id']: x for x in csv.DictReader(open(f'{W}/cfg/vul4j_dataset.csv'))}
for V in sys.argv[1:]:
    v = rows[V]; P = f'{W}/proj/{V}'
    m = re.search(r'(:[\w:.-]+):test\b', v['test_all_cmd']) or re.search(r'(:[\w:.-]+):test\b', v['test_cmd'])
    gmod = m.group(1) if m else ''
    jdk = JDK8_HOME
    env = dict(os.environ, JAVA_HOME=jdk, PATH=f'{jdk}/bin:' + os.environ['PATH'])
    cmd = f"./gradlew --no-daemon -I {W}/cfg/benchmark.init.gradle -I {W}/cfg/cp.gradle -PbenchmarkBuild=true {gmod}:probeClasspath"
    r = subprocess.run(cmd, shell=True, cwd=P, env=env, capture_output=True, text=True, timeout=1800)
    mod = v['failing_module'] if v['failing_module'] not in ('root', '') else '.'
    f = os.path.join(P, mod, 'probe-classpath.txt')
    if r.returncode == 0 and os.path.exists(f):
        cp = open(f).read().strip()
        for ver in ('vuln', 'fixed'):
            if os.path.isdir(f'{W}/builds/{V}/{ver}'):
                open(f'{W}/builds/{V}/{ver}/cp.txt', 'w').write(cp)
        print(V, gmod, 'cp entries', len(cp.split(':')))
    else:
        print(V, gmod, 'FAILED', r.returncode, (r.stdout + r.stderr)[-400:])
