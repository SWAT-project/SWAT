#!/usr/bin/env python3
"""Build the vulnerable and the fixed version of one Vul4J entry with its own compile command,
snapshot the failing module's classes and its test classpath (own-project jars copied).

usage:   build_one.py VUL4J-<n>   (FORCE_JDK7=1 builds compliance level 7 with JDK 7 and Maven 3.3.9: Struts' apt)
Inputs:  $PROBE_DIR/proj/VUL4J-<n> (a `vul4j checkout`), cfg/vul4j_dataset.csv and cfg/benchmark.init.gradle
         (copied from the Vul4J repository), cfg/cp.gradle, maven-settings.xml (Vul4J's maven_conf/settings.xml),
         JDK 8 and 11 (JDK 7 and Maven 3.3.9 for FORCE_JDK7).
Outputs: $PROBE_DIR/builds/VUL4J-<n>/{vuln,fixed}/{classes,test-classes,cp.txt,jars/}, build logs, build.json;
         Maven artifacts in $PROBE_DIR/m2repo.
"""
import csv, json, os, re, shutil, subprocess, sys, time
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
JDK7_HOME = os.environ.get('JDK7_HOME', os.path.expanduser('~/.sdkman/candidates/java/7.0.352.0-zulu'))
JDK8_HOME = os.environ.get('JDK8_HOME', os.path.expanduser('~/.sdkman/candidates/java/8.0.514.0+1-tem'))
JDK11_HOME = os.environ.get('JDK11_HOME', os.path.expanduser('~/.sdkman/candidates/java/11.0.33.1+1-tem'))
MAVEN339_HOME = os.environ.get('MAVEN339_HOME', f'{PROBE_DIR}/tools/apache-maven-3.3.9')
W = PROBE_DIR
VID = sys.argv[1]
rows = {x['vul_id']: x for x in csv.DictReader(open(f'{W}/cfg/vul4j_dataset.csv'))}
v = rows[VID]
P = f'{W}/proj/{VID}'
B = f'{W}/builds/{VID}'
os.makedirs(B, exist_ok=True)
jdk = JDK11_HOME if int(v['compliance_level']) > 8 else JDK8_HOME
MVN_BIN = ''
if os.environ.get('FORCE_JDK7') and int(v['compliance_level']) <= 7:
    jdk = JDK7_HOME
    MVN_BIN = f'{MAVEN339_HOME}/bin:'  # Maven 3.8 needs Java 8
env = dict(os.environ, JAVA_HOME=jdk, PATH=MVN_BIN + f'{jdk}/bin:' + os.environ['PATH'], VUL4J_GIT=f'{W}/cfg',
           MAVEN_OPTS='-Xmx3g')
MVN_EXTRA = f'-s {W}/maven-settings.xml -Dmaven.repo.local={W}/m2repo'
mod = v['failing_module'] if v['failing_module'] not in ('root', '') else '.'
status = {'vul_id': VID, 'jdk': jdk}

def run(cmd, log, timeout=3600):
    t = time.time()
    with open(log, 'w') as f:
        r = subprocess.run(cmd, shell=True, cwd=P, env=env, stdout=f, stderr=subprocess.STDOUT, timeout=timeout)
    return r.returncode, round(time.time() - t, 1)

def mvnify(cmd, offline=False):
    return re.sub(r'\bmvn\b', 'mvn ' + MVN_EXTRA + (' -o' if offline else ''), cmd)

def snapshot(ver, t0):
    d = f'{B}/{ver}'
    if os.path.exists(d):
        shutil.rmtree(d)
    os.makedirs(d)
    for kind, rel in (('classes', v['src_classes']), ('test-classes', v['test_classes'])):
        src = os.path.normpath(os.path.join(P, mod, rel))
        if os.path.isdir(src):
            shutil.copytree(src, f'{d}/{kind}')
    cp = ''
    if v['build_system'] == 'Maven':
        pl = '' if mod == '.' else f'-pl {mod}'
        if VID == 'VUL4J-66':
            pl = ''
        cpf = f'{d}/cp.raw'
        cwd_mod = ''
        cmd = mvnify(f'mvn org.apache.maven.plugins:maven-dependency-plugin:' + ('2.10' if jdk == JDK7_HOME else '3.6.1') + f':build-classpath -Dmdep.outputFile={cpf} {pl} ' + v['cmd_options'])
        if VID == 'VUL4J-66':
            cmd = 'cd testsuite/unit-tests && ' + cmd
        rc, _ = run(cmd, f'{d}/cp.log', 900)
        if rc == 0 and os.path.exists(cpf):
            entries = open(cpf).read().strip().split(':')
            out = []
            os.makedirs(f'{d}/jars', exist_ok=True)
            for e in entries:
                # jars this build installed (own modules): copy, the other version overwrites them
                if e.startswith(f'{W}/m2repo') and os.path.exists(e) and os.path.getmtime(e) >= t0:
                    dst = f'{d}/jars/' + os.path.basename(e)
                    shutil.copy(e, dst)
                    out.append(dst)
                else:
                    out.append(e)
            cp = ':'.join(out)
    if v['build_system'] == 'Gradle':
        gmod = '' if mod == '.' else ':' + mod.replace('/', ':')
        rc, _ = run(f"./gradlew --no-daemon -I {W}/cfg/benchmark.init.gradle -I {W}/cfg/cp.gradle -PbenchmarkBuild=true {gmod}:probeClasspath",
                    f'{d}/cp.log', 1800)
        f = os.path.join(P, mod, 'probe-classpath.txt')
        if rc == 0 and os.path.exists(f):
            cp = open(f).read().strip()
    open(f'{d}/cp.txt', 'w').write(cp)
    return os.path.isdir(f'{d}/classes') and os.path.isdir(f'{d}/test-classes'), len(cp.split(':')) if cp else 0

cc = v['compile_cmd'] + ' ' + v['cmd_options']
if v['build_system'] == 'Maven':
    cc = mvnify(v['compile_cmd']) + ' ' + v['cmd_options']
    if ';' in v['compile_cmd']:
        cc = ' ; '.join(mvnify(c) + ' ' + v['cmd_options'] for c in v['compile_cmd'].split(';'))
else:
    cc = v['compile_cmd'].replace('$VUL4J_GIT', f'{W}/cfg')

subprocess.run('git checkout -q -f HEAD 2>/dev/null; git log --oneline -1', shell=True, cwd=P)
# vulnerable = the commit 'vulnerable'; fixed = 'human_patch'
revs = subprocess.run("git log --all --format='%H %s'", shell=True, cwd=P, capture_output=True, text=True).stdout.split('\n')
rev = {}
for l in revs:  # newest first: a re-committed human_patch (benchmark patch applied) wins
    if l.strip():
        rev.setdefault(l.split(' ', 1)[1], l.split(' ', 1)[0])
for ver, msg in (('vuln', 'vulnerable'), ('fixed', 'human_patch')):
    subprocess.run(f'git checkout -q -f {rev[msg]}', shell=True, cwd=P, check=True)
    if VID == 'VUL4J-76':
        # build workaround: the kotlin-maven-plugin has no version and resolves to the newest (needs JDK 17)
        subprocess.run("sed -i 's#<artifactId>kotlin-maven-plugin</artifactId>#<artifactId>kotlin-maven-plugin</artifactId><version>${kotlin.version}</version>#' retrofit/pom.xml", shell=True, cwd=P, check=True)
    t0 = time.time() - 5
    cmd = cc
    if ver == 'fixed' and v['build_system'] == 'Maven':
        cmd = mvnify(v['compile_cmd'], offline=True) + ' ' + v['cmd_options']
        if ';' in v['compile_cmd']:
            cmd = ' ; '.join(mvnify(c, True) + ' ' + v['cmd_options'] for c in v['compile_cmd'].split(';'))
    try:
        rc, dt = run(cmd, f'{B}/build-{ver}.log', 3600)
    except subprocess.TimeoutExpired:
        rc, dt = 'timeout', 3600
    ok, ncp = snapshot(ver, t0)
    status[ver] = {'rc': rc, 'secs': dt, 'classes': ok, 'cp_entries': ncp}
    print(VID, ver, status[ver], flush=True)
json.dump(status, open(f'{B}/build.json', 'w'), indent=1)
