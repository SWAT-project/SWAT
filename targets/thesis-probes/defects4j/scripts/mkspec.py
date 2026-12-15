#!/usr/bin/env python3
"""Write the exploration specs of the four explored bugs (seed drivers) for d4j_explore.py.

Inputs:  $PROBE_DIR/bugs/<bug>/{b,f}.cp.test.txt (checkout.sh), the compiled seeds in $PROBE_DIR/seeds/<bug>/classes.
Outputs: $PROBE_DIR/explore/specs/<bug>.cfg (executor config template, @PORT@/@LOGDIR@ filled in by
         d4j_explore.py) and <bug>-{b,f}.json (main class, classpath, SA entry, oracle). The JUnit-driver
         spec of Cli-32 is in specs/Cli-32T-{b,f}.json.in (envsubst).
"""
import json, os, sys
sys.path.insert(0, os.path.dirname(__file__))
from sweep import W, meta, EXCL, PKG, CP_DROP
BUGS = {
 'Lang-51': ('org.apache.commons.lang.BooleanUtils', 'toBoolean', 'java.lang.StringIndexOutOfBoundsException', 'BooleanUtils.toBoolean', 'org.apache.commons.lang.Seed'),
 'Cli-32': ('org.apache.commons.cli.HelpFormatter', 'findWrapPos', 'java.lang.StringIndexOutOfBoundsException', 'HelpFormatter.findWrapPos', 'org.apache.commons.cli.Seed'),
 'JacksonCore-5': ('com.fasterxml.jackson.core.JsonPointer', '_parseIndex', 'java.lang.NumberFormatException', 'JsonPointer._parseIndex', 'com.fasterxml.jackson.core.Seed'),
 'Gson-15': ('com.google.gson.stream.JsonWriter', 'value', 'java.lang.IllegalArgumentException', 'JsonWriter.value', 'com.google.gson.stream.Seed'),
}
for bug, (cls, m, exc, frame, main) in BUGS.items():
    for v in 'bf':
        d = f'{W}/explore/specs'; os.makedirs(d, exist_ok=True)
        cfg = f'{d}/{bug}.cfg'
        open(cfg, 'w').write(f"""logging.directory=@LOGDIR@
logging.level=WARN
logging.disableShadowStackLogging=true
logging.disableSymbolicExecutionLogging=true
logging.toConsole=true
explorer.host=localhost
explorer.port=@PORT@
explorer.traceURI=constraints/submit
instrumentation.dispatcher=de.uzl.its.swat.symbolic.dispatcher.SymbolicInstructionDispatcher
instrumentation.prefix=SWAT
instrumentation.includePackages={PKG[bug.split('-')[0]]}
instrumentation.excludePackages={EXCL}
instrumentation.instructionIds=true
instrumentation.transformer=PARAMETER
instrumentation.parameter.symbolicPattern={cls.replace('.', '/')}:{m}
exitOnError=false
coverageType=NONE
solver.mode=HTTP
loopStateMatching=false
loopSummaries=false
deadlockWatchdog=true
""")
        cp = [f'{W}/seeds/{bug}/classes'] + [e for e in meta(bug, v, 'cp.test').split(':')]
        spec = {'main': main, 'cp': cp, 'cfg': cfg, 'sa_entry': f'{cls}#{m}', 'oracle_exc': exc, 'oracle_frame': frame,
                'sa_cp': cp}
        json.dump(spec, open(f'{d}/{bug}-{v}.json', 'w'), indent=1)
print('ok')
