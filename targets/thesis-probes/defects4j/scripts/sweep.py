#!/usr/bin/env python3
"""Deployability sweep: run Defects4J trigger tests with and without the SWAT agent.

usage: sweep.py MODE BUG... (BUG as in bugs.txt with '-', e.g. Cli-32; MODE: a17, a11, b0, b0noea, b1, c, cf)
  a17/a11 : no agent, JDK 17 / JDK 11, buggy and fixed
  b0      : agent, PARAMETER with a pattern that matches nothing (instrumentation only), solver NONE,
            exitOnError, -ea, buggy and fixed (transformer NONE would disable the agent)
  b0noea  : same without -ea, buggy
  b1      : agent, PARAMETER on the trigger test methods (tracking over the whole test), PRINT, -ea, buggy
  c       : agent, PARAMETER on the patched method, PRINT, exitOnError=false, -ea, buggy
  cf      : same on fixed
  reparse MODE : recompute the trace counts of MODE from the saved stdout.txt files

Inputs:  $PROBE_DIR/bugs/<bug>/{b,f} and the exported metadata (scripts/checkout.sh), the compiled
         runner in $PROBE_DIR/runner, the SWAT agent jar.
Outputs: $PROBE_DIR/sweep/<mode>/<bug>-<v>/{swat.cfg,stdout.txt,result.json}, one summary line per run.
"""
import json, os, subprocess, sys, time, re, resource
HERE = os.path.dirname(os.path.abspath(__file__))
PROBE_DIR = os.path.abspath(os.environ.get('PROBE_DIR', os.path.join(HERE, '..')))       # work directory: a copy of this probe directory
SWAT_DIR = os.path.abspath(os.environ.get('SWAT_DIR', os.path.join(HERE, '../../../..')))  # SWAT checkout (default: the repo of this script)
CFG_DIR = os.path.abspath(os.environ.get('CFG_DIR', os.path.join(SWAT_DIR, '../cfg-extraction')))  # cfg-extraction checkout, jars built
D4J_HOME = os.environ.get('D4J_HOME', f'{PROBE_DIR}/defects4j')
JDK11_HOME = os.environ.get('JDK11_HOME', f'{PROBE_DIR}/jdk11')
JAVA17 = os.environ.get('JAVA17', '/usr/lib/jvm/java-17-openjdk-amd64/bin/java')
W = PROBE_DIR
SWAT = SWAT_DIR
AGENT = os.environ.get('SWAT_AGENT', f'{SWAT}/symbolic-executor/lib/symbolic-executor.jar')
Z3 = f'{SWAT}/libs/java-library-path'
JDK17 = JAVA17
JDK11 = f'{JDK11_HOME}/bin/java'
JUNIT4 = f'{D4J_HOME}/framework/projects/lib/junit-4.12-hamcrest-1.3.jar'
RUNNER = f'{W}/runner'
EXCL = ('org/springframework/boot/loader:de/uzl/its/swat:de/uzl/its/symbolic:com/intellij:com/fasterxml:sun:jdk:'
        'org/h2:org/sosy_lab:java:javax:com/sun:org/apache:com/microsoft:com/google:org/w3c:org/jcp:'
        'org/objectweb/asm:apple/security:org/slf4j:shadow')
PKG = {'Chart': 'org/jfree', 'Cli': 'org/apache/commons/cli', 'Closure': 'com/google/javascript',
       'Codec': 'org/apache/commons/codec', 'Collections': 'org/apache/commons/collections4',
       'Compress': 'org/apache/commons/compress', 'Csv': 'org/apache/commons/csv', 'Gson': 'com/google/gson',
       'JacksonCore': 'com/fasterxml/jackson/core', 'JacksonDatabind': 'com/fasterxml/jackson/databind',
       'JacksonXml': 'com/fasterxml/jackson/dataformat/xml', 'Jsoup': 'org/jsoup',
       'JxPath': 'org/apache/commons/jxpath', 'Lang': 'org/apache/commons/lang', 'Math': 'org/apache/commons/math3',
       'Mockito': 'org/mockito:org/mockitousage', 'Time': 'org/joda/time'}
METHOD = {'Chart-24': 'getPaint', 'Cli-32': 'findWrapPos', 'Closure-73': 'strEscape', 'Codec-9': 'encodeBase64',
          'Collections-22': 'putAll', 'Compress-27': 'parseOctal', 'Csv-2': 'get', 'Gson-15': 'value',
          'JacksonCore-5': '_parseIndex', 'JacksonDatabind-57': 'readValues', 'JacksonXml-3': 'nextTextValue',
          'Jsoup-34': 'nextIndexOf', 'JxPath-5': 'compareNodePointers', 'Lang-51': 'toBoolean',
          'Math-3': 'linearCombination', 'Mockito-38': 'toStringEquals', 'Time-7': 'parseInto'}
CP_DROP = {'JxPath': 'xerces'}
# JDK 17: cglib's ClassLoader.defineClass reflection needs java.lang opened
EXTRA_OPTS = {'Mockito': ['--add-opens', 'java.base/java.lang=ALL-UNNAMED']}
TIMEOUT = int(os.environ.get('SWEEP_TIMEOUT', '600'))

def meta(bug, v, prop):
    p = f'{W}/bugs/{bug}/{v}.{prop}.txt'
    return open(p).read().strip() if os.path.exists(p) else ''

def write_cfg(path, logdir, pkg, transformer, solver, exit_on_error, pattern=''):
    with open(path, 'w') as f:
        f.write(f"""logging.directory={logdir}
logging.classes=false
logging.debug=false
logging.level=WARN
logging.disableShadowStackLogging=true
logging.disableSymbolicExecutionLogging=true
logging.toConsole=true
logging.invocations=true
explorer.host=localhost
explorer.port={os.environ.get('SWEEP_PORT', '16999')}
instrumentation.checkClassAdapter=false
instrumentation.dispatcher=de.uzl.its.swat.symbolic.dispatcher.SymbolicInstructionDispatcher
instrumentation.prefix=SWAT
instrumentation.includePackages={pkg}
instrumentation.excludePackages={EXCL}
instrumentation.instructionIds=true
instrumentation.transformer={transformer}
instrumentation.parameter.symbolicPattern={pattern}
exitOnError={'true' if exit_on_error else 'false'}
coverageType=NONE
solver.mode={solver}
loopStateMatching=false
loopSummaries=false
deadlockWatchdog=true
""")

def is_sym(b):
    c = b.get('constraint')
    return b.get('type') == 'Branch' and c not in (None, '(assert true)', '(assert false)') and not b.get('concreteOnly')

def parse_traces(out):
    traces, dec, i = [], json.JSONDecoder(), 0
    while True:
        j = out.find('\n{\n', i)
        if j < 0:
            break
        try:
            obj, end = dec.raw_decode(out, j + 1)
            if isinstance(obj, dict) and 'trace' in obj:
                traces.append(obj)
            i = end
        except Exception:
            i = j + 2
    res = {}
    if not traces:
        return res
    br = lambda t: [b for b in (t.get('trace') or []) if b.get('type') == 'Branch']
    res['n_traces'] = len(traces)
    res['branches'] = sum(len(br(t)) for t in traces)
    res['callback_branches'] = sum(1 for t in traces for b in br(t) if b.get('callback'))
    res['sym_branches'] = sum(1 for t in traces for b in br(t) if is_sym(b))
    res['max_sym_branches_per_trace'] = max(sum(1 for b in br(t) if is_sym(b)) for t in traces)
    res['inputs'] = sum(len(t.get('inputs') or []) for t in traces)
    res['input_types'] = sorted({str(x.get('type')) for t in traces for x in (t.get('inputs') or [])})
    res['ctx_loss'] = sum(1 for t in traces if t.get('symbolicContextLoss'))
    res['prec_loss'] = sum(1 for t in traces if t.get('symbolicPrecisionLoss'))
    res['approx'] = sum(1 for t in traces if t.get('approximateModel'))
    res['violation'] = sum(1 for t in traces if t.get('violation'))
    inv = {}
    for t in traces:
        for m in t.get('missingInvocations') or []:
            if m.get('isSymbolic') or m.get('contextLoss'):
                k = f"{m['owner']}.{m['name']}{m['desc']}" + (' [ctx-loss]' if m.get('contextLoss') else '')
                inv[k] = inv.get(k, 0) + m.get('count', 1)
    res['sym_missing_invocations'] = dict(sorted(inv.items(), key=lambda x: -x[1])[:15])
    return res

def run(bug, v, mode, java, agent_opts, outdir):
    os.makedirs(outdir, exist_ok=True)
    entries = meta(bug, v, 'cp.test').split(':')
    drop = CP_DROP.get(bug.split('-')[0])
    if drop:  # JDK 9+: classes in packages of JDK modules (org.w3c.dom.ls in xerces) cannot load from the classpath
        entries = [e for e in entries if drop not in e]
    cp = ':'.join([RUNNER, JUNIT4] + entries)
    tests = meta(bug, v, 'tests.trigger').split()
    cmd = [java, '-Xmx4g', '-Djava.awt.headless=true', *EXTRA_OPTS.get(bug.split('-')[0], []), *agent_opts, '-cp', cp, 'D4JRunner', *tests]
    t0 = time.time(); r0 = resource.getrusage(resource.RUSAGE_CHILDREN)
    try:
        p = subprocess.run(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=TIMEOUT,
                           cwd=f'{W}/bugs/{bug}/{v}')
        out, rc = p.stdout.decode(errors='replace'), p.returncode
    except subprocess.TimeoutExpired as e:
        out, rc = (e.stdout or b'').decode(errors='replace'), 'TIMEOUT'
    wall = time.time() - t0; r1 = resource.getrusage(resource.RUSAGE_CHILDREN)
    cpu = (r1.ru_utime - r0.ru_utime) + (r1.ru_stime - r0.ru_stime)
    open(f'{outdir}/stdout.txt', 'w').write(' '.join(cmd) + '\n' + out)
    res = {'bug': bug, 'v': v, 'mode': mode, 'rc': rc, 'wall': round(wall, 2), 'cpu': round(cpu, 2),
           'results': [l[len('D4J-RESULT '):] for l in out.splitlines() if l.startswith('D4J-RESULT ')]}
    # SWAT errors
    errs = [l for l in out.splitlines() if 'SWAT Exception' in l or 'ASSERTION FAILED' in l
            or 'Exception in thread' in l or 'MethodTooLarge' in l or 'VerifyError' in l
            or 'InaccessibleObject' in l or 'NoClassDefFoundError' in l]
    res['errors'] = errs[:8]; res['n_errors'] = len(errs)
    first_exc = [l for l in out.splitlines() if re.match(r'^\S*(Exception|Error)\b', l.strip())]
    res['first_exc_lines'] = first_exc[:5]
    # traces (PRINT): pretty-printed TraceDTO JSON objects, each starting with a line "{"
    res.update(parse_traces(out))
    json.dump(res, open(f'{outdir}/result.json', 'w'), indent=1)
    return res

def reparse(mode):
    import glob
    for d in sorted(glob.glob(f'{W}/sweep/{mode}/*')):
        r = json.load(open(f'{d}/result.json'))
        for k in list(r):
            if k in ('n_traces','branches','sym_branches','inputs','ctx_loss','prec_loss','approx','sym_missing_invocations','max_sym_branches_per_trace','callback_branches','input_types','violation'):
                del r[k]
        r.update(parse_traces(open(f'{d}/stdout.txt', errors='replace').read()))
        json.dump(r, open(f'{d}/result.json', 'w'), indent=1)
        extra = {k: r[k] for k in ('n_traces', 'branches', 'callback_branches', 'sym_branches', 'max_sym_branches_per_trace', 'inputs', 'input_types', 'ctx_loss', 'prec_loss') if k in r}
        print(os.path.basename(d), extra, r.get('sym_missing_invocations'))

def main():
    if sys.argv[1] == 'reparse':
        return reparse(sys.argv[2])
    mode, bugs = sys.argv[1], sys.argv[2:]
    for bug in bugs:
        proj = bug.split('-')[0]
        pkg = PKG[proj]
        versions = {'a17': 'bf', 'a11': 'bf', 'b0': 'bf', 'b0noea': 'b', 'b1': 'b', 'c': 'b', 'cf': 'f'}[mode]
        for v in versions:
            if not os.path.exists(f'{W}/bugs/{bug}/{v}/.compiled'):
                print(f'{bug} {v}: not compiled'); continue
            outdir = f'{W}/sweep/{mode}/{bug}-{v}'
            if mode in ('a17', 'a11'):
                r = run(bug, v, mode, JDK17 if mode == 'a17' else JDK11, [], outdir)
            else:
                os.makedirs(outdir, exist_ok=True)
                cfg = f'{outdir}/swat.cfg'
                if mode in ('b0', 'b0noea'):
                    write_cfg(cfg, f'{outdir}/logs', pkg, 'PARAMETER', 'NONE', True, 'none/NoSuchClass:none')
                elif mode == 'b1':
                    tests = meta(bug, v, 'tests.trigger').split()
                    bycls = {}
                    for t in tests:
                        c, m = t.split('::'); bycls.setdefault(c.replace('.', '/'), []).append(m)
                    pat = ','.join(f"{c}:{'|'.join(ms)}" for c, ms in bycls.items())
                    write_cfg(cfg, f'{outdir}/logs', pkg, 'PARAMETER', 'PRINT', True, pat)
                else:
                    cls = meta(bug, v, 'classes.modified').split()[0].replace('.', '/')
                    write_cfg(cfg, f'{outdir}/logs', pkg, 'PARAMETER', 'PRINT', False, f'{cls}:{METHOD[bug]}')
                opts = [f'-Dconfig.path={cfg}', f'-javaagent:{AGENT}', f'-Djava.library.path={Z3}']
                if mode != 'b0noea':
                    opts.append('-ea')
                r = run(bug, v, mode, JDK17, opts, outdir)
            short = {k: r[k] for k in ('rc', 'wall', 'cpu', 'n_errors') if k in r}
            extra = {k: r[k] for k in ('n_traces', 'branches', 'callback_branches', 'sym_branches', 'inputs', 'ctx_loss', 'prec_loss') if k in r}
            print(f"{mode} {bug}-{v} {short} {extra} {r['results']} {r['errors'][:2]}", flush=True)

if __name__ == '__main__':
    main()
