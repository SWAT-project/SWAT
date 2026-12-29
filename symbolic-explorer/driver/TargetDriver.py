import glob
import os
import re
import shlex
import signal
import subprocess
import threading
import time
from contextlib import contextmanager
from enum import Enum

from data.Database import Database
from driver.SymbolicStorage import SymbolicStorage, DataTypes
from driver.SVCompDriver import escape_java_string, INCOMPLETE_SEARCH_ERRORS, DIVERGENCE_RETRIES
from data.StaticAnalysisGraph.SAGraph import SAGraph
from data.BinaryExecutionTree.Tree import Tree
from strategy import DFS
from svcomp.StaticPreAnalysis import EXTRACTOR_JAR
from svcomp.ClassPreparation import ClassPreparation
from svcomp.InstrumentationScope import resolve as resolve_scope, extractor_args as extractor_scope_args
from svcomp import Sinks

import log
logger = log.get_logger()
from solver.SolverHandler import SATResult, Z3Handler
from strategy.StrategyService import StrategyService
from strategy.SolverEscalation import RlimitEscalation, DeadlineInterrupt
from solver.ConstraintCache import get_constraint_cache


class ExecutionStatus(Enum):
    SUCCESS = 1
    ERROR = 2
    TIMEOUT = 3
    CRASH = 4
    VIOLATION = 5


class Verdict(Enum):
    VIOLATION = "== ERROR"
    SAFE = "== OK"
    UNKNOWN = "== DONT-KNOW"
    NO_SYMBOLIC_VARS = "== NON-SYMBOLIC"


class Action(Enum):
    RANDOMNEXT = 1
    SYMBOLICNEXT = 2
    REPORTVERDICT = 3


class INPUTTYPE(Enum):
    RANDOM = 1
    SYMBOLIC = 2
    MAGIC = 3


class State:
    def __init__(self):
        # SAFE only once the search is exhausted and nothing rules it out (TargetDriver.final_verdict)
        self.verdict = Verdict.UNKNOWN


# Wall-clock limit of a query without an rlimit (--solver-timeout), in seconds
DEFAULT_SOLVER_TIMEOUT_S = 60

# A plain Java identifier: a PARAMETER pattern's method part that names one method, not a regex
JAVA_IDENTIFIER = re.compile(r'[A-Za-z_$][A-Za-z0-9_$]*')
PARAMETER_PATTERN_KEY = 'instrumentation.parameter.symbolicPattern'
# Main classes of test runners: what they run before a test (the runner itself, @Before methods,
# rules) is open-ended, so the callback RTA gets no roots for an entry they run (see callback_rta_roots)
TEST_RUNNER_PREFIXES = ('org.junit.', 'junit.', 'org.testng.')
TRANSFORMER_KEY = 'instrumentation.transformer'

# --jdk17-compat: the --add-opens @argfile, and the JAXB jars (./gradlew :symbolic-executor:copyJdk17CompatJars)
JDK17_COMPAT_ARGS = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'jdk17-compat.args')
JDK17_COMPAT_JAR_DIR = os.path.normpath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..',
                                                    'symbolic-executor', 'lib', 'jdk17-compat'))


def jdk17_compat_jars() -> list[str]:
    """The JAXB jars --jdk17-compat appends to the target's classpath. Missing ones are an error:
    java ignores missing -cp entries, so a run without them would only fail inside the target."""
    jars = sorted(glob.glob(os.path.join(JDK17_COMPAT_JAR_DIR, '*.jar')))
    if not jars:
        raise FileNotFoundError(f'--jdk17-compat: no JAXB jars in {JDK17_COMPAT_JAR_DIR}; '
                                f'run ./gradlew :symbolic-executor:copyJdk17CompatJars')
    return jars


def read_properties(path: str | None) -> dict[str, str]:
    """The key/value lines of an executor config file (java.util.Properties syntax, without line
    continuations and escapes); empty if there is none."""
    props: dict[str, str] = {}
    if not path or not os.path.isfile(path):
        return props
    with open(path, encoding='utf-8', errors='replace') as f:
        for line in f:
            line = line.strip()
            if not line or line[0] in '#!':
                continue
            match = re.match(r'([^=:\s]+)\s*[=:\s]\s*(.*)', line)
            if match:
                props[match.group(1)] = match.group(2).strip()
    return props


class TargetDriver:
    def __init__(self, args):
        self.state = State()
        self.sym_storage = SymbolicStorage()
        self.endpoint_id = None
        self.args = args
        self.branch_log = None  # Log file for branches
        self.sa_graph = SAGraph() # static analysis graph
        self.exhausted = False  # every symbolic branch was tried and found UNSAT
        self.start_time = time.perf_counter()
        # Divergence (see check_divergence): the branch the next run's solution was solved for, as
        # (the tree's node, whether its branched side is the open one, the solution, whether the
        # solution came from a sliced query)
        self.pending_target: tuple[object, bool, dict, bool] | None = None
        # Every branch side a solution was taken for, as (node, branched side). DFS never offers a
        # solved branch again, so a side no run reached would stay unexplored for good: SAFE needs
        # each of them reached (see final_verdict).
        self.solved_sides: list[tuple[object, bool]] = []
        # The solutions of each branch (by gid) whose runs did not reach it
        self.failed_solutions: dict[int, list[dict]] = {}
        self.divergence_retries = getattr(args, 'divergence_retries', DIVERGENCE_RETRIES)
        # Per-branch solver resource limits (--solver-rlimit; none by default)
        self.escalation = RlimitEscalation(getattr(args, 'solver_rlimit', 0))
        # Module-wide switches, as SVCompDriver sets them
        self.slicing = not getattr(args, 'no_sa_slicing', False)
        DFS.SLICING = self.slicing
        Tree.LOOP_STATE_MATCHING = not getattr(args, 'no_loop_state_matching', False)
        # JDK 17 compatibility (--jdk17-compat): the verdict holds for the JVM configuration it makes
        self.jdk17_compat = bool(getattr(args, 'jdk17_compat', False))
        self.compat_jars = jdk17_compat_jars() if self.jdk17_compat else []
        if self.jdk17_compat:
            with open(JDK17_COMPAT_ARGS, encoding='utf-8') as f:
                opens = sum(1 for line in f if line.strip().startswith('--add-opens'))
            logger.info(f'[EXPLORER] JDK 17 compatibility: {opens} --add-opens from {JDK17_COMPAT_ARGS}, '
                        f'JAXB: {", ".join(os.path.basename(j) for j in self.compat_jars)}')
        # Class preparation (--prepare-classes, see prepare_classes): the prepared classpath once it succeeded
        self.prepared_classpath: list[str] | None = None
        self.preparation = ClassPreparation(args, classpath=self.original_classpath(), defines=self.jvm_defines(),
                                            enabled=bool(getattr(args, 'prepare_classes', False)), user_facts=False)

    def original_classpath(self) -> list[str]:
        """--classpath, followed by the JAXB jars with --jdk17-compat: last, so a target's own JAXB wins."""
        classpath = list(getattr(self.args, 'classpath', None) or [])
        return classpath + self.compat_jars if classpath else classpath

    def classpath(self) -> list[str]:
        """The classpath of the runs and the extractor: the prepared one once class preparation
        succeeded (see prepare_classes), else the original one."""
        if self.prepared_classpath is not None:
            return list(self.prepared_classpath)
        return self.original_classpath()

    def jvm_defines(self) -> list[str]:
        """The -D options of --jvm-args: with -Dconfig.path, the executor's configuration."""
        return [a for a in shlex.split(getattr(self.args, 'jvm_args', '') or '') if a.startswith('-D')]

    def prepare_classes(self) -> None:
        """--prepare-classes: SWAT's semantic rewrites applied once, ahead of time, as in sv-comp mode
        (svcomp/ClassPreparation.py), with the target JVM's configuration, so that the extractor
        analyses the code the executor runs (JSR inlined, reference comparisons and no-cache
        rewritten). If it fails, the runs and the extractor use the original classpath."""
        if not self.preparation.enabled:
            return
        if self.args.target.endswith('.jar') or not self.args.classpath:
            logger.warning('[EXPLORER] --prepare-classes needs a class target with --classpath: not preparing classes')
            return
        self.prepared_classpath = self.preparation.run()

    def build_command(self) -> list[str]:
        """Builds the Java command list with given parameters."""
        cmd = [
            self.args.java_path,
            f'-Xmx{self.args.jvm_heap}',
            f'-Dconfig.path={self.args.config}',
            # The executor sends its traces to this explorer, whatever port the config names
            f'-Dexplorer.port={self.args.port}',
            f'-javaagent:{self.args.agent}',
            f"-Djava.library.path={self.args.z3dir}",
            '-Dsolver.mode=HTTP',
            '-Dagent.logging.level=DEBUG',
            '-ea',  # Enable assertions
            # Before --jvm-args, so the user's options still come last
            *([f'@{JDK17_COMPAT_ARGS}'] if self.jdk17_compat else []),
            # Sink checks (--sinks, svcomp/Sinks.py)
            *Sinks.jvm_defines(self.args),
            *shlex.split(self.args.jvm_args),
        ]

        # Add target
        if self.args.target.endswith('.jar'):
            if self.jdk17_compat:
                logger.warning('[EXPLORER] --jdk17-compat: java ignores -cp for a jar target, so JAXB is not added '
                               '(the --add-opens still apply)')
            cmd.extend(['-jar', self.args.target])
        else:
            # Assume target is a class name with classpath provided
            classpath = self.classpath()
            if classpath:
                cmd.extend(['-cp', ':'.join(classpath), self.args.target])
            else:
                logger.error('[EXPLORE] No classpath provided for class target')
                cmd.extend([self.args.target])
        cmd.extend(shlex.split(self.args.target_args))

        return cmd

    def add_values(self, cmd: list[str]) -> list[str]:
        cmd = cmd.copy()
        """Adds the symbolic values to the Java command."""
        for var in self.sym_storage.vars.values():
            if var.newValue is None:
                val = var.value
            else:
                val = var.newValue
                var.value = var.newValue
            if val is None:
                # Neither a solver value nor a concrete fallback is known; skipping the
                # assignment lets the executor keep the target's original value instead
                # of crashing on parsing a literal 'None'.
                logger.error(f'[EXPLORER] No value known for {var.dType.value}_{var.idx}, skipping assignment')
                continue
            if self.args.mode == "args":
                cmd.append(f'{val}')
            else:
                if var.dType == DataTypes.STRING:
                    # Undone by the executor's Intrinsics.injectAssignment(String)
                    val = escape_java_string(val)
                cmd.insert(1, f'-Dswat.assignment.{var.dType.value}_{var.idx}={val}')
        return cmd

    def run_command_with_timeout(self, cmd: list[str], timeout: float | None = None) -> tuple[ExecutionStatus, dict]:
        """
        Executes the given command and returns the status and message. A run that takes longer
        than timeout seconds (default: --run-timeout; 0: no limit) is killed and ends as TIMEOUT.
        """

        logger.debug(f'[EXPLORER] Running command: {" ".join(cmd)}')
        logger.info(f'[EXPLORER] Java Output Begin')
        if timeout is None:
            timeout = self.args.run_timeout
        try:
            stdout = []
            killed = threading.Event()
            with subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, bufsize=1,
                                  universal_newlines=True) as proc:
                def kill():
                    killed.set()
                    proc.kill()
                # Reading the output blocks until the run ends, so a timer ends a run that hangs
                timer = threading.Timer(timeout, kill) if timeout else None
                if timer is not None:
                    timer.start()
                try:
                    for line in proc.stdout or []:
                        logger.info(f'[EXECUTOR] --> {line.strip()}', extra=log.RELAYED)
                        stdout.append(line)
                finally:
                    if timer is not None:
                        timer.cancel()
            logger.info(f'[EXPLORER] Java Output End')
            if killed.is_set():
                logger.info(f'[EXPLORER] The run took longer than {timeout} s and was killed')
                return ExecutionStatus.TIMEOUT, stdout
            for l in stdout:
                if '*** java.lang.instrument ASSERTION FAILED ***' in l:
                    return ExecutionStatus.ERROR, stdout
            if Sinks.spec(self.args) and any(Sinks.is_violation_line(l) for l in stdout):
                # The sink oracle's line, also when the program caught its AssertionError
                return ExecutionStatus.VIOLATION, stdout
            if self.args.violation_marker is not None:
                # The target's own oracle: an AssertionError may also come from elsewhere (a test
                # framework's assertions, SWAT's own asserts)
                if any(self.args.violation_marker in l for l in stdout):
                    return ExecutionStatus.VIOLATION, stdout
                return (ExecutionStatus.SUCCESS if proc.returncode == 0 else ExecutionStatus.ERROR), stdout
            if proc.returncode == 0:
                return ExecutionStatus.SUCCESS, stdout
            else:
                for l in stdout:
                    if "java.lang.AssertionError" in l:
                        return ExecutionStatus.VIOLATION, stdout
                return ExecutionStatus.ERROR, stdout
        except Exception as e:
            logger.critical(f'[EXPLORER] Exception: {e}')
            return ExecutionStatus.CRASH, str(e)

    def record_violation(self):
        """Records the violation in the database."""
        db = Database.instance()
        db.add_violation(endpoint_id=self.endpoint_id, sym_vars=list(self.sym_storage.vars.values()))

    def determine_next_step(self, status: ExecutionStatus, stdout: list[str]) -> Action:
        """Determines the next step based on the execution status."""
        match status:
            case ExecutionStatus.SUCCESS:
                return Action.SYMBOLICNEXT
            case ExecutionStatus.VIOLATION:
                self.record_violation()
                logger.info(f'[EXPLORER] Violation recorded!')
                self.state.verdict = Verdict.VIOLATION
                # return Action.SYMBOLICNEXT
                return Action.REPORTVERDICT
            case ExecutionStatus.TIMEOUT:
                logger.info(f'[EXPLORER] Timeout!')
                if self.state.verdict != Verdict.VIOLATION:
                    self.state.verdict = Verdict.UNKNOWN
                return Action.REPORTVERDICT
            case ExecutionStatus.CRASH:
                logger.info(f'[EXPLORER] Crash!')
                if self.state.verdict != Verdict.VIOLATION:
                    self.state.verdict = Verdict.UNKNOWN
                return Action.REPORTVERDICT
            case ExecutionStatus.ERROR:
                logger.info(f'[EXPLORER] Error!')
                if self.state.verdict != Verdict.VIOLATION:
                    self.state.verdict = Verdict.UNKNOWN
                return Action.REPORTVERDICT

        raise Exception(f'Unknown execution status: {status}')

    def retrieve_solution(self):
        possible_branches = StrategyService.select_branch(endpoint_id=self.endpoint_id, sa_node=self.sa_graph.entry_node,
                                                         rank_by_distance=self.args.sa_rank_distance,
                                                         search_order=self.args.search_order)
        logger.info(f'[EXPLORER] Found {len(possible_branches)} possible branches')
        candidates = [b for b in possible_branches if StrategyService.is_symbolic_branch(b)]
        branch, sol, gave_up = self.escalation.solve_candidates(candidates, self._solve_one, stop=self.out_of_time)

        if branch is not None:
            sol_viz = {key: val.get('plain_value', val.get('encoded_value'))
                      for key, val in sol.items()}
            logger.info(f'[EXPLORER] Solved branch {branch.id}')
            logger.info(f'[EXPLORER] Solution: {sol_viz}')

            # The branch is the tree's own node: it gets its other side once a run reaches it
            side = branch.branched is None
            self.pending_target = (branch, side, sol, bool(getattr(branch, 'sliced_query', False)))
            self.solved_sides.append((branch, side))
            # Register the solution in symbolic storage
            self.sym_storage.register_inputs(branch.inputs)
            self.sym_storage.store_solution(sol)
            return Action.SYMBOLICNEXT

        if gave_up:
            logger.info(f'[EXPLORER] No solution found, but the solver gave up on some branch or time ran out')
        else:
            logger.info(f'[EXPLORER] No symbolic branch found or UNSAT')
            self.exhausted = True
        return Action.REPORTVERDICT

    def deadline(self) -> float | None:
        """When --time-limit ends (time.perf_counter()), or None without one."""
        return self.start_time + self.args.time_limit if self.args.time_limit else None

    def solver_timeout_ms(self) -> int | None:
        """The wall-clock limit of a query without an rlimit: --solver-timeout (0: none), at most
        the time left before --time-limit."""
        timeout_s = getattr(self.args, 'solver_timeout', DEFAULT_SOLVER_TIMEOUT_S)
        deadline = self.deadline()
        if deadline is not None:
            left = max(deadline - time.perf_counter(), 0.001)
            timeout_s = min(timeout_s, left) if timeout_s else left
        return max(int(timeout_s * 1000), 1) if timeout_s else None

    def _solve_one(self, branch, rlimit: int | None) -> tuple[SATResult, dict, bool]:
        """One query for the branch: (result, solution, whether the deadline interrupted it).

        With an rlimit the query has no timeout, as in sv-comp mode: Z3 reports running out of
        the rlimit as LIMIT only then (Z3Handler._unknown), and LIMIT is what lets the branch be
        retried later. The wall time is bounded by the --time-limit deadline instead."""
        timeout_ms = None if rlimit is not None else self.solver_timeout_ms()
        kwargs = dict(solver_timeout_ms=timeout_ms, solver_rlimit=rlimit,
                      approximate_rlimit=getattr(self.args, 'approximate_rlimit', None) or None)
        failed = self.failed_solutions.get(branch.gid)
        with DeadlineInterrupt(get_constraint_cache().shared_context, self.deadline()) as deadline:
            if failed:
                # Re-solve without the solutions whose runs missed it (see check_divergence)
                sat, sol = StrategyService.solve_branch(branch, extra_exprs=Z3Handler.retry_constraints(failed), **kwargs)
            else:
                sat, sol = StrategyService.solve_branch(branch, **kwargs)
        interrupted = deadline.fired

        if self.branch_log is None:
            self.branch_log = open("branches.log", "w")
        branch_id = branch.id & 0xFFFFFFFFFFFFFFFF
        print(f"Branch 0x{branch_id:016x} ({branch_id}) {'interrupted' if interrupted else sat}", flush=True, file=self.branch_log)

        if failed and sat == SATResult.UNSAT and not interrupted:
            # UNSAT under the retry constraints proves nothing (and is not recorded): the branch
            # is retired, its side stays unreached, and final_verdict rules out SAFE.
            logger.warning(f'[EXPLORER] Branch {branch.id}: no solution left besides the ones whose runs missed it, giving up on it')
            Database.instance().retire_branch(branch.gid)
        return sat, sol, interrupted

    def run(self):
        verdict = self.exec()
        logger.info(f'[EXPLORER] Verdict: {verdict}')
        self.kill_current_process()

    def exec(self):
        """Runs the symbolic execution on the given testcase."""
        
        logger.info(f'[EXPLORER] Beginning testcase analysis')
        # Register symbolic variables (in case of cmd line argument mode)
        if self.args.mode == "args":
            self.sym_storage.register_vars(self.args.symbolicvars)
            self.sym_storage.init_values()
        # Before the command: the runs get the prepared classpath
        self.prepare_classes()
        # Build the command to execute target
        base_cmd = self.build_command()
        
        self.load_sa_graph()
        
        
        # Main execution loop
        iteration = 1
        while iteration <= self.args.max_iterations:
            if self.out_of_time():
                logger.info(f'[EXPLORER] Time limit of {self.args.time_limit} s reached')
                break
            logger.info('')
            logger.info('='*70)
            logger.info(f'ITERATION {iteration}')
            logger.info('='*70)

            # Add the symbolic values
            cmd = self.add_values(base_cmd)
            # Run the command
            traces_before = Database.instance().trace_count()
            status, output = self.run_command_with_timeout(cmd)
            # Determine the next step
            next_step = self.determine_next_step(status, output)
            # Select the (only!) endpoint. Before the first trace there is none: the run failed
            # before it reached symbolic code, so there is nothing to explore.
            endpoints = Database.instance().get_endpoints()
            if len(endpoints) != 1:
                logger.error(f'[EXPLORER] Expected the traces of one endpoint, got {len(endpoints)}: stopping')
                break
            self.endpoint_id = endpoints[0]
            received_trace = Database.instance().trace_count() > traces_before
            if status != ExecutionStatus.VIOLATION and not received_trace:
                # E.g. the executor failed to send its trace: the branch this run's input was solved
                # for may be uncovered, so the search can no longer show SAFE
                logger.warning(f'[EXPLORER] Run {iteration} sent no trace')
                Database.instance().record_execution_error(self.endpoint_id, 'no_trace', f'run {iteration} sent no trace')
            if received_trace and status != ExecutionStatus.VIOLATION:
                self.check_divergence()
            self.pending_target = None

            # Visualize DB tree
            # print("Plotting DB Tree...", flush=True)
            # Database.instance().get_tree(self.endpoint_id).plot_tree(iteration)
            
            iteration += 1

            if next_step == Action.REPORTVERDICT:
                break

            if next_step == Action.SYMBOLICNEXT:
                logger.info(f'[EXPLORER] Next step: SYMBOLIC EXPLORATION')

                next_step = self.retrieve_solution()
                if next_step == Action.REPORTVERDICT:
                    break

        self.state.verdict = self.final_verdict()
        logger.info(f'[EXPLORER] Symbolic execution terminated after {iteration-1} iterations, '
                    f'search {"exhausted" if self.exhausted else "not exhausted"}')
        violations = Database.instance().get_violations(self.endpoint_id)
        logger.info(f'[EXPLORER] Found {len(violations)} violations')
        if len(violations) > 0:
            for v in violations:
                logger.info(f'[EXPLORER] Violation: {[vv.__str__() for vv in v]}')
        
        return self.state.verdict

    def jvm_property(self, key: str) -> str | None:
        """The executor config value of `key` as the target's JVM gets it: a -D option of
        --jvm-args wins over the config file (as in the executor's Config.readString)."""
        value = None
        for arg in shlex.split(getattr(self.args, 'jvm_args', '') or ''):
            if arg.startswith(f'-D{key}='):
                value = arg[len(key) + 3:]
        if value is not None:
            return value
        return read_properties(getattr(self.args, 'config', None)).get(key)

    def parameter_window(self) -> tuple[str, str] | None:
        """The class and method of the PARAMETER window, if the transformer is PARAMETER and its
        pattern names one method (a single `pkg/Class:method` entry whose method part is a plain
        name, not a regex)."""
        if (self.jvm_property(TRANSFORMER_KEY) or '').strip() != 'PARAMETER':
            return None
        entries = [e for e in (self.jvm_property(PARAMETER_PATTERN_KEY) or '').split(',') if e]
        if len(entries) != 1:
            return None
        parts = entries[0].split(':')
        if len(parts) != 2 or not parts[0] or not JAVA_IDENTIFIER.fullmatch(parts[1]):
            return None
        return parts[0].replace('/', '.'), parts[1]

    def sa_entry(self) -> tuple[str, str]:
        """The class and method the pre-analysis graph starts at, which must be where the executor
        starts tracing. --sa-entry `pkg.Class#method` or `method` (of --target), passed to the
        extractor as given; else the PARAMETER window's method if the pattern names one; else main
        of --target."""
        sa_entry = getattr(self.args, 'sa_entry', None)
        if sa_entry:
            entry_class, sep, entry_method = sa_entry.rpartition('#')
            return (entry_class if sep else self.args.target), entry_method
        window = self.parameter_window()
        if window is not None:
            return window
        if (self.jvm_property(TRANSFORMER_KEY) or '').strip() == 'PARAMETER':
            logger.warning(f'[EXPLORER] The PARAMETER pattern does not name one method: the pre-analysis graph '
                           f'starts at main of {self.args.target} (give the window with --sa-entry)')
        return self.args.target, 'main'

    def extractor_jar(self) -> str:
        """--sa-jar, else the fat jar of the --sa-path checkout."""
        return getattr(self.args, 'sa_jar', None) or os.path.join(self.args.sa_path, EXTRACTOR_JAR)

    def _run_extractor(self, entry: tuple[str, str], extra_args: list[str] | None = None) -> str:
        """Runs the extractor on the runs' classpath from `entry` (class, method) and returns the graph
        file. It writes into a directory of its own, so whatever it names the file, the graph is
        the one `*_interprocedural.json` there."""
        if not self.args.classpath:
            raise ValueError('the static pre-analysis needs --classpath')
        out_dir = os.path.abspath(os.path.join(self.args.logdir, 'sa'))
        os.makedirs(out_dir, exist_ok=True)
        for old in glob.glob(os.path.join(out_dir, '*_interprocedural.json')):
            os.remove(old)
        cmd = ['java', '-jar', self.extractor_jar(),
               ':'.join(os.path.abspath(p) for p in self.classpath()), out_dir, *entry, 'inter',
               *(['--no-callback-targets'] if getattr(self.args, 'sa_no_callback_targets', False) else []),
               *(extra_args or [])]
        logger.info(f'[EXPLORER] Running static pre-analysis from {entry[0]}.{entry[1]}: {" ".join(cmd)}')
        subprocess.run(cmd, check=True, timeout=self.args.sa_timeout)
        graphs = glob.glob(os.path.join(out_dir, '*_interprocedural.json'))
        if len(graphs) != 1:
            raise FileNotFoundError(f'expected one *_interprocedural.json in {out_dir}, found {len(graphs)}')
        return graphs[0]

    def callback_rta_roots(self, entry: tuple[str, str]) -> list[str]:
        """The extractor's --callback-rta-roots for `entry`: the code that runs before it in the
        target's JVM (a fresh one per run), main of --target. The extractor's callback RTA (which
        callbacks count: only those into objects the program may create) applies to a main entry by
        itself, and to no other entry without roots, which then keeps every callback. None for a
        -jar target (its main class is not known here) or a test runner (open-ended)."""
        target = self.args.target
        entry_class, entry_method = entry
        if entry_class == target and entry_method.split('(')[0] == 'main':
            return []
        if target.endswith('.jar'):
            return []
        if target.startswith(TEST_RUNNER_PREFIXES):
            logger.info(f'[EXPLORER] {target} runs code before the entry that the static pre-analysis cannot '
                        f'see: every callback counts')
            return []
        return [f'--callback-rta-roots={target}.main([Ljava/lang/String;)V']

    def extractor_args(self, entry: tuple[str, str]) -> list[str]:
        """The extractor's options besides the entry: the roots of its callback RTA
        (callback_rta_roots), and the executor's instrumentation scope
        (svcomp/InstrumentationScope.py; from class preparation, else the helper with the runs'
        -D options; none with --sa-whole-classpath)."""
        roots = self.callback_rta_roots(entry) + Sinks.extractor_args(self.args)
        scope, why = resolve_scope(self.args, self.preparation.scope, getattr(self.args, 'java_path', None),
                                   getattr(self.args, 'agent', None), getattr(self.args, 'config', None),
                                   self.jvm_defines())
        if scope is None:
            logger.info(f'[EXPLORER] The static pre-analysis expands the whole classpath ({why})')
            return roots
        logger.info(f'[EXPLORER] Instrumentation scope ({scope.source}): include {list(scope.include)}, '
                    f'exclude {list(scope.exclude)}')
        return roots + extractor_scope_args(scope)

    def open_entry(self, method: str | None) -> bool:
        """Whether the graph's entry `method` (its signature) has a caller the graph does not show,
        which may decide the property after the entry returns or throws (SAGraph.GraphIndex): unless
        --sa-assert-oracle says the oracle is an AssertionError thrown in the entry's call tree,
        every entry but main of --target."""
        if getattr(self.args, 'sa_assert_oracle', False):
            return False
        return method != f'<{self.args.target}: void main(java.lang.String[])>'

    def load_sa_graph(self) -> None:
        """Loads the pre-analysis graph (--sa-file, or the extractor's from --sa-path/--sa-jar), if
        any. Without one, or if it cannot be used, the search runs without pruning."""
        try:
            if not (self.args.sa_file or self.args.sa_path or getattr(self.args, 'sa_jar', None)):
                return
            if getattr(self.args, 'violation_marker', None) is not None and not getattr(self.args, 'sa_assert_oracle', False):
                # The graph's targets are AssertionErrors: a marker line printed elsewhere is none,
                # so the graph could prune the branches that decide it
                logger.warning(f'[EXPLORER] Not using the static pre-analysis: with --violation-marker it needs '
                               f'--sa-assert-oracle (the marker is printed only where an AssertionError is thrown)')
                return
            if self.args.sa_file:
                path = self.args.sa_file
            elif Sinks.spec(self.args) and self.prepared_classpath is None:
                # The graph of unprepared classes lacks the sink checks the runs execute
                logger.warning('[EXPLORER] Not using the static pre-analysis: with --sinks it needs prepared classes '
                               '(--prepare-classes, which must succeed)')
                return
            else:
                entry = self.sa_entry()
                start = time.perf_counter()
                path = self._run_extractor(entry, self.extractor_args(entry))
                logger.info(f'[EXPLORER] Static pre-analysis: extractor {time.perf_counter() - start:.2f}s')
            graph = SAGraph()
            start = time.perf_counter()
            graph.load_json_graph(path, slicing=self.slicing, open_entry=self.open_entry)
            logger.info(f'[EXPLORER] Static pre-analysis: loading the graph {time.perf_counter() - start:.2f}s')
            if graph.entry_node is not None and graph.entry_node.graph_index.open_entry:
                logger.info(f'[EXPLORER] The pre-analysis entry {graph.entry_node.method} has a caller the graph '
                            f'does not show: leaving it counts as reaching a target (see --sa-assert-oracle)')
            async_sites = graph.async_entry_sites()
            if async_sites:
                # As in sv-comp mode: an assert on another thread is on no path the walk follows
                logger.warning(f'[EXPLORER] Not using the static pre-analysis graph: application code may run '
                               f'outside the entry\'s call tree: {", ".join(async_sites[:5])}')
                return
            self.sa_graph = graph
            logger.info(f'[EXPLORER] Loaded static pre-analysis graph {path}')
            if graph.relevance_stats is not None:
                logger.info(f'[EXPLORER] Relevance: {graph.relevance_stats.as_dict()}')
        except Exception as e:
            logger.error(f'[EXPLORER] Failed to get static pre-analysis information. Exception of type {type(e).__name__}: {e}')

    @staticmethod
    def side_reached(node, branched: bool) -> bool:
        """Whether some run took the given side of the tree's node."""
        return (node.branched if branched else node.skipped) is not None

    def check_divergence(self) -> None:
        """Checks that the last run took the side of the branch its solution was solved for.

        If not, the branch is re-solved with the failed solutions excluded (see retrieve_solution),
        up to divergence_retries times. A solution from a sliced query may lead the run to the side
        on another path with the same relevant decisions, which only the next walk can tell; that,
        and a branch whose retries ran out, is left to final_verdict, which rules out SAFE while
        the side is unreached.
        """
        if self.pending_target is None:
            return
        node, branched, sol, sliced = self.pending_target
        if self.side_reached(node, branched):
            return
        if sliced:
            logger.info(f'[EXPLORER] The run did not take the side of branch {node.id} its sliced query was solved for; '
                        f'it counts once a path with the same relevant decisions reaches it')
            return
        failed = self.failed_solutions.setdefault(node.gid, [])
        failed.append(sol or {})
        if len(failed) <= self.divergence_retries:
            logger.warning(f'[EXPLORER] Diverged from branch {node.id}: the run did not take the side its solution was '
                           f'solved for. Re-solving it without the failed solutions ({len(failed)}/{self.divergence_retries}).')
            Database.instance().drop_solution(node.gid)
        else:
            logger.warning(f'[EXPLORER] Diverged from branch {node.id}, giving up on it after {len(failed)} solutions')

    def unreached_solved_sides(self) -> list:
        """The branches a solution was taken for whose side no run has reached, not even on a path
        with the same relevant decisions (see dfs: covered)."""
        db = Database.instance()
        unreached, seen = [], set()
        for node, branched in self.solved_sides:
            if (id(node), branched) in seen or self.side_reached(node, branched):
                continue
            seen.add((id(node), branched))
            ident = getattr(node, 'ident', None)
            if ident is not None and db.projected_covered(self.endpoint_id, ident, branched):
                continue
            unreached.append(node)
        return unreached

    def out_of_time(self) -> bool:
        return bool(self.args.time_limit) and time.perf_counter() - self.start_time > self.args.time_limit

    def final_verdict(self) -> Verdict:
        """
        The verdict: VIOLATION once a run violated the property; SAFE only if the search is
        exhausted and no trace lost symbolic context or precision, the SA walk stayed in step,
        every run's path is in the tree and every branch side a solution was solved for was
        reached; UNKNOWN otherwise.
        """
        if self.state.verdict == Verdict.VIOLATION or not self.exhausted or self.endpoint_id is None:
            return self.state.verdict
        tree = Database.instance().get_tree(self.endpoint_id)
        reasons = []
        if tree.symbolic_context_loss:
            reasons.append('symbolic context loss')
        if tree.symbolic_precision_loss:
            reasons.append('symbolic precision loss')
        if tree.reference_semantic_change:
            reasons.append('reference semantic change')
        if any(e.get('kind') == 'sa_desync' for e in tree.execution_errors):
            reasons.append('the SA walk fell out of step with the execution (see [DFS] SA desync)')
        incomplete = sorted({e.get('kind') for e in tree.execution_errors if e.get('kind') in INCOMPLETE_SEARCH_ERRORS})
        if incomplete:
            reasons.append(f'the search is incomplete ({", ".join(incomplete)})')
        if self.sa_graph.entry_node is not None:
            refuting = self.sa_graph.refuted_by_callbacks(tree.callbacks)
            if refuting:
                reasons.append(f'a run refuted the static pre-analysis: {"; ".join(refuting[:5])}')
        if Sinks.spec(self.args):
            refusal = Sinks.safe_refusal(self.sa_graph if self.sa_graph.entry_node is not None else None,
                                         self.preparation.failed)
            if refusal:
                reasons.append(f'sinks: {refusal}')
        unreached = self.unreached_solved_sides()
        if unreached:
            reasons.append(f'no run reached the side of branch(es) {[n.id for n in unreached]} their solutions were solved for')
        if reasons:
            logger.warning(f'[EXPLORER] The search is exhausted, but not SAFE: {"; ".join(reasons)}')
            return Verdict.UNKNOWN
        return Verdict.SAFE

    def kill_current_process(self):
        pid = os.getpid()
        os.kill(pid, signal.SIGTERM)  # Send termination signal
        # os.kill(pid, signal.SIGKILL)  # Use this for a more forceful kill if needed
