#!/usr/bin/env python3
"""Test-seeded exploration of a Defects4J bug with SWAT (PARAMETER mode + a TargetDriver subclass).

The executor runs a seed driver (a small main or a JUnit test via D4JRunner) whose call of the
patched method has symbolic parameters (instrumentation.transformer=PARAMETER). Each round reruns the
JVM with the solved parameter values (-Dswat.assignment.*). The oracle is the escape of a given
exception type from the patched method, read from the driver's output (SEED-EXC/SEED-AT lines or
D4J-RESULT/D4J-TRACE lines). On a hit the same assignments are replayed on the fixed version
(<bug>-f.json). Optional SA: cfg-extraction graph with the patched method as entry.

usage: d4j_explore.py SPEC.json --port P --out DIR [--sa] [--sa-rank-distance] [--max-iter N] [--time-limit S]
       (the probe: --time-limit 300, --max-iter 150; configurations nosa, --sa, --sa --sa-rank-distance).
       Give SPEC and --out as absolute paths: the script changes into symbolic-explorer/.
Inputs:  SPEC.json from mkspec.py (or specs/Cli-32T-*.json.in), the SWAT checkout in $SWAT_DIR (run it
         with the harness venv's python for z3 and fastapi), cfg-extraction in $CFG_DIR for --sa.
Outputs: DIR/d4j_stats.json (rounds, time to the hit, witness, fixed-version outcome, SA stats, last
         walk), DIR/explorer.log, DIR/swat.cfg. results/explore.json in this directory collects the probe's.

Written against TargetDriver as patched for the probe; on the fixed branch TargetDriver's interface
may differ.
"""
import argparse, json, os, sys, threading, time, subprocess, logging
HERE = os.path.dirname(os.path.abspath(__file__))
SWAT_DIR = os.path.abspath(os.environ.get('SWAT_DIR', os.path.join(HERE, '../../../..')))  # SWAT checkout (default: the repo of this script)
CFG_DIR = os.path.abspath(os.environ.get('CFG_DIR', os.path.join(SWAT_DIR, '../cfg-extraction')))
JAVA17 = os.environ.get('JAVA17', '/usr/lib/jvm/java-17-openjdk-amd64/bin/java')
EXPLORER = f'{SWAT_DIR}/symbolic-explorer'
sys.path.insert(0, EXPLORER)
os.chdir(EXPLORER)

ap = argparse.ArgumentParser()
ap.add_argument('spec'); ap.add_argument('--port', type=int, required=True)
ap.add_argument('--sa', action='store_true'); ap.add_argument('--sa-rank-distance', action='store_true')
ap.add_argument('--max-iter', type=int, default=150); ap.add_argument('--time-limit', type=float, default=600)
ap.add_argument('--out', required=True); ap.add_argument('--search-order', default='coverage')
ap.add_argument('--prp', default='no-runtime-exception.prp')
a = ap.parse_args()
spec = json.load(open(a.spec))
os.makedirs(a.out, exist_ok=True)

import log
log.initialize_loggers(a.out, console_level=logging.INFO)
logger = log.get_logger()
import SymbolicExplorer as SE
parser = argparse.ArgumentParser(); SE.init_args(parser)
args = parser.parse_args([])
args.mode = 'annotation'; args.port = a.port; args.logdir = a.out
args.java_path = JAVA17
args.agent = spec.get('agent', f'{SWAT_DIR}/symbolic-executor/lib/symbolic-executor.jar')
args.z3dir = f'{SWAT_DIR}/libs/java-library-path'
args.config = os.path.join(a.out, 'swat.cfg'); args.target = spec['main']; args.classpath = spec['cp']
args.search_order = a.search_order; args.sa_rank_distance = a.sa_rank_distance
args.property = a.prp
if a.sa:
    args.sa_jar = f'{CFG_DIR}/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar'
    args.sa_entry = spec['sa_entry']
    args.sa_classpath = spec.get('sa_cp', spec['cp'])
from data.Database import Database
Database.instance().args = args
Database.instance().fp_tactic = True
from strategy.StrategyService import StrategyService
try:
    StrategyService.search_order = a.search_order
except Exception:
    pass

open(args.config, 'w').write(open(spec['cfg']).read().replace('@PORT@', str(a.port)).replace('@LOGDIR@', os.path.join(a.out, 'exec-logs')))

from driver.TargetDriver import TargetDriver, ExecutionStatus, Verdict, Action
os.chdir(a.out)  # TargetDriver writes branches.log into the working directory

class D4JDriver(TargetDriver):
    def __init__(self, args):
        super().__init__(args)
        self.stats = {'rounds': 0, 'violation_round': None, 'violation_s': None, 'no_trace_rounds': 0,
                      'oracle_hits': [], 'outcomes': {}, 'solver_s': 0.0, 'exec_s': 0.0}
        self.t0 = time.time()

    def build_command(self, mem: int = 2):
        cp = ':'.join(self.args.classpath)
        return [self.args.java_path, f'-Xmx{mem}g', '-XX:TieredStopAtLevel=1', *spec.get('jvm_opts', []),
                f'-Dconfig.path={self.args.config}', f'-Dexplorer.port={self.args.port}',
                f'-javaagent:{self.args.agent}', f'-Djava.library.path={self.args.z3dir}', '-ea',
                '-cp', cp, spec['main'], *spec.get('main_args', [])]

    def oracle(self, stdout):
        exc, frame = spec['oracle_exc'], spec['oracle_frame']
        lines = [l.strip() for l in stdout]
        for i, l in enumerate(lines):
            if (l.startswith('SEED-EXC ') or ' FAIL ' in l and l.startswith('D4J-RESULT')) and exc in l:
                frames = []
                for m in lines[i + 1:i + 8]:
                    if m.startswith('SEED-AT') or m.startswith('D4J-TRACE'):
                        frames.append(m)
                # the exception escaped the patched method: its frame is among the top frames
                if any(frame in f for f in frames[:6]):
                    return l
        return None

    def outcome(self, stdout):
        for l in stdout:
            l = l.strip()
            if l.startswith('SEED-OK') or l.startswith('SEED-EXC') or l.startswith('D4J-RESULT'):
                return l.split(':')[0][:120]
        return 'none'

    def exec(self):
        logger.info('[D4J] Beginning exploration')
        base_cmd = self.build_command()
        if a.sa:
            from svcomp.StaticPreAnalysis import StaticPreAnalysis
            sa = StaticPreAnalysis(self.args)
            sa.classpath = self.args.sa_classpath
            t = time.time(); sa.start(); sa.wait(); g = sa.take_graph()
            self.stats['sa_s'] = round(time.time() - t, 1)
            self.stats['sa'] = sa.stats(0 if g is not None else None)
            if g is not None:
                self.sa_graph = g
                logger.info('[D4J] SA graph loaded')
            else:
                logger.info('[D4J] no SA graph')
        iteration = 0
        while iteration < a.max_iter and time.time() - self.t0 < a.time_limit:
            iteration += 1
            logger.info(f'=== D4J ITERATION {iteration}')
            cmd = self.add_values(base_cmd)
            te = time.time()
            status, output = self.run_command_with_timeout(cmd)
            self.stats['exec_s'] += time.time() - te
            self.stats.setdefault('status', {})
            self.stats['status'][status.name] = self.stats['status'].get(status.name, 0) + 1
            self.stats['rounds'] = iteration
            oc = self.outcome(output)
            self.stats['outcomes'][oc] = self.stats['outcomes'].get(oc, 0) + 1
            hit = self.oracle(output)
            if hit and self.stats['violation_round'] is None:
                self.stats['violation_round'] = iteration
                self.stats['violation_s'] = round(time.time() - self.t0, 1)
                self.stats['oracle_hits'].append(hit)
                self.stats['violation_inputs'] = {f'{v.dType.value}_{v.idx}': v.value for v in self.sym_storage.vars.values()}
                logger.info(f'[D4J] ORACLE HIT in round {iteration}: {hit}')
                # differential check: the same assignments on the fixed version (agent, no solver)
                fspec = a.spec.replace('-b.json', '-f.json')
                if os.path.exists(fspec):
                    fcp = ':'.join(json.load(open(fspec))['cp'])
                    fcmd = list(cmd)
                    i = fcmd.index('-cp'); fcmd[i + 1] = fcp
                    fcmd.insert(1, '-Dsolver.mode=NONE')
                    p = subprocess.run(fcmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
                    fout = p.stdout.decode(errors='replace').splitlines()
                    self.stats['fixed_outcome'] = self.outcome(fout)
                    self.stats['fixed_oracle'] = bool(self.oracle(fout))
                    self.stats['buggy_detail'] = hit[:200]
                self.state.verdict = Verdict.VIOLATION
                break
            endpoints = Database.instance().get_endpoints()
            if len(endpoints) != 1:
                self.stats['no_trace_rounds'] += 1
                logger.error(f'[D4J] {len(endpoints)} endpoints after round {iteration}')
                if not endpoints:
                    self.state.verdict = Verdict.UNKNOWN
                    break
            self.endpoint_id = endpoints[0]
            ts = time.time()
            nxt = self.retrieve_solution()
            self.stats['solver_s'] += time.time() - ts
            if nxt == Action.REPORTVERDICT:
                self.stats['exhausted'] = True
                break
        tree = Database.instance().get_tree(self.endpoint_id) if self.endpoint_id is not None else None
        if tree is not None:
            self.stats['ctx_loss'] = bool(tree.symbolic_context_loss)
            self.stats['prec_loss'] = bool(tree.symbolic_precision_loss)
            self.stats['sa_desyncs'] = sum(1 for e in tree.execution_errors if e.get('kind') == 'sa_desync')
        try:
            self.stats['last_walk'] = dict(StrategyService.walk_stats)
        except Exception:
            pass
        self.stats['wall_s'] = round(time.time() - self.t0, 1)
        self.stats['exec_s'] = round(self.stats['exec_s'], 1); self.stats['solver_s'] = round(self.stats['solver_s'], 1)
        self.stats['verdict'] = self.state.verdict.name
        json.dump(self.stats, open(os.path.join(a.out, 'd4j_stats.json'), 'w'), indent=1, default=str)
        logger.info(f'[D4J] STATS {json.dumps(self.stats, default=str)}')
        return self.state.verdict

def run_driver():
    try:
        D4JDriver(args).exec()
    except BaseException:
        logger.exception('[D4J] driver failed')
    finally:
        for h in logger.handlers:
            h.flush()
        os._exit(0)

s = SE.SymbolicExplorer(args)
threading.Thread(target=run_driver, daemon=True).start()
import uvicorn
uvicorn.run(s.app, host='127.0.0.1', port=a.port, log_level='warning')
