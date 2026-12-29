import argparse
import os
import sys
import threading
from urllib.request import Request
import logging
import uvicorn
from fastapi import FastAPI
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

import log
from constraint.ConstraintController import ConstraintController
from solutions.SolutionController import SolutionController
from coverage.BranchCoverageController import BranchCoverageController
from coverage.SimpleInstructionCoverageController import SimpleInstructionCoverageController
from endpoints.EndpointController import EndpointController

from driver.TargetDriver import TargetDriver, jdk17_compat_jars, JDK17_COMPAT_ARGS
from driver.PassiveDriver import PassiveDriver
from driver.SVCompDriver import SVCompDriver
from driver.HTTPDriver import HTTPDriver
from driver.SimpleDriver import SimpleDriver
from svcomp import Sinks

sys.setrecursionlimit(10000000)
logging.basicConfig(level=logging.INFO)

class SymbolicExplorer:

    app = FastAPI(debug=True)

    def __init__(self, args: argparse.Namespace):
        self.args = args

        self.constraint_controller = ConstraintController()
        self.app.include_router(self.constraint_controller.router)

        self.solution_controller = SolutionController()
        self.app.include_router(self.solution_controller.router)

        self.branch_coverage_controller = BranchCoverageController()
        self.app.include_router(self.branch_coverage_controller.router)

        self.instr_coverage_controller = SimpleInstructionCoverageController()
        self.app.include_router(self.instr_coverage_controller.router)

        self.endpoint_controller = EndpointController()
        self.app.include_router(self.endpoint_controller.router)


    def run_active(self):
        driver = TargetDriver(self.args)
        driver.run()

    def run_passive(self):
        driver = PassiveDriver(args)
        driver.run_dse(True)


    def run_sv_comp(self):
        driver = SVCompDriver(args)
        try:
            driver.run()
        except BaseException:
            # The driver reports UNKNOWN for a failed exploration itself; this catches what fails
            # around it. Without it the HTTP server would keep the process alive until the time limit.
            log.get_logger().exception('[SVCOMP] The SV-COMP driver failed')
            if not driver.verdict_reported:
                log.get_verdict_logger().info(f'[VERDICT {driver.verification_category.value}] == DONT-KNOW')
            for handler in log.get_logger().handlers:
                handler.flush()
            os._exit(1)

    def run_http(self):
        driver = HTTPDriver(self.args)
        driver.run()

    def run_simple(self):
        driver = SimpleDriver(self.args)
        driver.run()

    @staticmethod
    @app.get("/health")
    async def health():
        return {"message": "An apple a day ..."}

    @staticmethod
    @app.exception_handler(RequestValidationError)
    async def validation_exception_handler(request: Request, exc: RequestValidationError):
        errors = exc.errors()
        details = []
        for error in errors:
            details.append({
                "loc": error.get('loc', []),
                "msg": error.get('msg', ''),
                "type": error.get('type', '')
            })
        response_content = {
            "detail": "Validation Error",
            "errors": details,
            "method": request.method,
            "path": request.url.path,
        }
        print(f"Request validation error: {response_content}")
        return JSONResponse(status_code=422, content=response_content)

    @staticmethod
    @app.exception_handler(StarletteHTTPException)
    async def http_exception_handler(request: Request, exc: StarletteHTTPException):
        response_content = {
            "detail": exc.detail,
            "method": request.method,
            "path": request.url.path,
            "suggestion": "Check the URL and method for correctness."
        }
        print(f"HTTP Exception: {response_content}")
        return JSONResponse(status_code=exc.status_code, content=response_content)

    # def init(self):
    #     args = self.parser.parse_args()
    #     if args.mode == 'active':
    #         self.run_svcomp()
    #     elif args.mode == 'passive':
    #         pass


def init_args(parser: argparse.ArgumentParser):
    parser.add_argument("-m", "--mode", choices=['passive', 'annotation', 'args', 'sv-comp', 'http', 'simple'], default='annotation',
                             help="Choose the desired mode")
    parser.add_argument("-t", "--target", help="Full path to the target JAR or class name")
    parser.add_argument("-prp", "--property", help="Which property to verify")
    parser.add_argument("-s", "--symbolicvars", nargs='+', help="The types and amount of the symbolic "
                                                                     "variables")
    parser.add_argument("-cp", "--classpath", nargs='+', help="List of paths to include in the classpath")
    parser.add_argument("-l", "--logdir", help="Logging directory", default="logs")
    parser.add_argument("-a", "--agent", help="Directory of the agent")
    parser.add_argument("-jp", "--java_path", help="Path to the java executable", default="java")
    parser.add_argument("-c", "--config", help="Directory of the config")
    parser.add_argument("-z3", "--z3dir", help="Directory of the z3 Java Binding")
    parser.add_argument("-p", "--port", help="The port to use for the server", default=8078)
    parser.add_argument("-i", "--ip_addr", help="IP address to Listen on", default="127.0.0.1")
    parser.add_argument("--optimize", action="store_true", help="Enable Z3 optimizer to minimize variable values (slower but may produce simpler solutions)", default=False)
    parser.add_argument("--no-fp-tactic", action="store_true", help="Solve queries with floating-point terms with Z3's default solver only, instead of its qffp tactic (eager bit-blasting of floating point) first", default=False)
    parser.add_argument("--log-smt-formulas", action="store_true", help="Log SMT formulas and models to disk for debugging", default=False)
    parser.add_argument("--sa-file", help="Path to a file with static pre-analysis results for informing branch exploration (optional)")
    parser.add_argument("--sa-path", help="Path to the static pre-analysis tool for informing branch exploration (optional): a cfg-extraction checkout, whose build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar is run")
    parser.add_argument("--sa-jar", help="The static pre-analysis tool's jar itself (cfg-extraction's fat jar, as in the SV-COMP archive), instead of --sa-path (optional; sv-comp and http mode)")
    parser.add_argument("--sa-no-callback-targets", action="store_true", help="Do not count library calls as possible asserts when application code that library code may call back (overrides of library methods, lambdas) can reach an assert. Unsound: an assert reached only through such a callback can then give a false SAFE", default=False)
    parser.add_argument("--console-log-level", choices=["DEBUG", "INFO", "WARNING", "ERROR"], default="INFO", help="Lowest level of the explorer's log lines on the console (explorer.log and verdict.log always get DEBUG and up)")
    parser.add_argument("--prefer-short-strings", action="store_true", default=False, help="Shrink each string input of a solution to the shortest length the query allows")
    parser.add_argument("--search-order", choices=["dfs", "shallow", "coverage", "coverage-dfs", "generational"], default="coverage", help="Order in which the open branches are tried (default: coverage): dfs (pre-order of the execution tree), shallow (closest to the root first), coverage (sides no trace took yet first, then shallow), coverage-dfs (the same, then dfs), generational (coverage, then the branches of the traces that covered the most first)")
    parser.add_argument("--sa-rank-distance", action="store_true", help="Try branches closest to an assert (by static pre-analysis graph distance) first, instead of in plain DFS order", default=False)
    parser.add_argument("--no-executor-cds", action="store_true", help="Do not share the classes the executor JVMs load through a class data sharing (AppCDS) archive dumped during the run (sv-comp mode)", default=False)
    parser.add_argument("--no-prefer-small-models", action="store_true", help="Use a solver's solution as it is, also if it has extreme integral inputs (by default such a solution is re-solved with the inputs bounded first)", default=False)
    parser.add_argument("--no-loop-summaries", action="store_true", help="Do not let the executor merge diamonds and counting loops into formulas (loop summaries; sets -DloopSummaries=false)", default=False)
    parser.add_argument("--no-sa-slicing", action="store_true", help="Do not use the static pre-analysis' relevance analysis: flip branches that cannot affect a target too, and keep their constraints in every query", default=False)
    parser.add_argument("--no-loop-state-matching", action="store_true", help="Flip branches below a loop-head state that was already reached at a smaller position too (the executor reports loop-head states if its config sets loopStateMatching)", default=False)
    parser.add_argument("--solver-rlimit", type=int, default=0, help="Z3 resource limit (rlimit) for the first query of each branch (sv-comp, annotation and args mode); a branch that runs out is retried later with a growing limit. 0 (default): unlimited")
    parser.add_argument("--precheck-jar", default=None, help="cfg-extraction's cfg-extractor-precheck.jar for the property pre-check (default: next to symbolic-explorer in the SV-COMP archive, else ../cfg-extraction/build/libs/)")
    parser.add_argument("--user-facts", action="store_true", help="Use the hand-written facts in the program's source (de.uzl.its.swat.annotations: @Irrelevant, @Target, Swat.beginIrrelevant/endIrrelevant/summary). They are trusted; a SAFE verdict that relied on them says so in the log and stats.json (user_facts). Never for SV-COMP", default=False)
    parser.add_argument("--sinks", default=None, help="Sink checks (sv-comp, annotation and args mode): a sink list file (cfg-extraction's SinkList format) or 'default' (command, SQL and path injection). The executor checks the arguments of each listed call and a run that passes an attack (the canary escaping the argument's syntax) prints 'SWAT sink violation' and throws an AssertionError: a violation (sv-comp: of valid-assert, and of no-injection.prp, whose only violations they are and which implies --sinks default; no other property is allowed with --sinks). The static pre-analysis marks the sink calls as targets; it needs prepared classes (annotation and args mode: --prepare-classes). The property pre-check is off. SAFE needs the pre-analysis graph (its check of calls through owners the list does not name). See svcomp/Sinks.py")
    parser.add_argument("--no-prepare-classes", action="store_true", help="Do not apply SWAT's semantic rewrites to the classpath ahead of time (sv-comp mode); the static analysis then sees the classes on disk and the agent rewrites every class at load time", default=False)
    parser.add_argument("--no-property-precheck", action="store_true", help="Do not run the static property pre-check (sv-comp mode), which can prove no-runtime-exception (no uncaught RuntimeException is possible) or valid-assert (no AssertionError is ever created) for the whole program", default=False)
    parser.add_argument("--divergence-retries", type=int, default=3, help="How often a branch is re-solved (with the failed solutions excluded) when the run of its solution does not reach it, before it is given up on, which rules out SAFE (sv-comp, annotation and args mode)")
    parser.add_argument("--approximate-rlimit", type=int, default=250_000_000, help="Z3 resource limit for a query over an approximate Math model (sv-comp, annotation and args mode; about one to one and a half minutes); one that runs out is given up on, which rules out SAFE as the model does anyway. 0: no limit beyond --solver-rlimit")
    parser.add_argument("--parallel-sa", action="store_true", help="Run the static pre-analysis in the background and use it once it is ready (sv-comp mode). By default exploration waits for it: running it in parallel makes runs nondeterministic", default=False)

    # SV-COMP resource budget, shared by the explorer and all executor JVMs (sv-comp mode). The
    # defaults are the competition's limits (bench-defs swat.xml); a lower cgroup memory limit wins.
    parser.add_argument("--memory-limit", type=int, default=15000,
                        help="Memory limit of the whole run in MB (10^6 bytes); the executor heap is derived from it")
    parser.add_argument("--cpu-limit", type=float, default=900,
                        help="CPU time limit of the whole run in seconds; exploration stops with UNKNOWN shortly before it")
    parser.add_argument("--cpu-used", type=float, default=0.0,
                        help="CPU seconds the run used before the explorer started (e.g. compiling the task)")

    # SV-COMP witness arguments: the explorer writes the violation witness from the trace of the
    # violating execution (needs the task's input files and property file as given to the verifier)
    parser.add_argument("--witness-dir", default="witness",
                        help="Directory for witness.yml/witness.graphml, relative to the working directory (sv-comp mode)")
    parser.add_argument("--witness-input", nargs='+', default=[],
                        help="The task's input files/directories exactly as given to the verifier")
    parser.add_argument("--witness-property", help="Path to the property file of the task")
    parser.add_argument("--witness-base-dir",
                        help="Directory relative witness input paths are resolved against (default: the working directory)")
    parser.add_argument("--producer-version", default="unknown", help="Producer version recorded in the witness")

    # HTTP-specific arguments
    parser.add_argument("--host", help="HTTP target host", default="localhost")  
    parser.add_argument("--http-port", help="HTTP target port", type=int, default=8080)
    parser.add_argument("-u", "--url-template", help="URL template with symbolic variables (e.g., /api/path/<int_0>?x=<float_1>)")
    parser.add_argument("--http-method", choices=['GET', 'POST', 'PUT', 'DELETE'], default='GET', help="HTTP method")
    parser.add_argument("--sa-entry", help="The method the static pre-analysis graph starts at, as pkg.Class#method (http mode: the endpoint method; default: main of --target). Annotation and args mode: pkg.Class#method or a method of --target, passed to the extractor as given; default: the PARAMETER window if its pattern names one method, else main of --target; an entry other than main has a caller the graph does not show unless --sa-assert-oracle")
    parser.add_argument("--time-limit", type=float, default=0, help="Wall-clock limit in seconds for the exploration (http, annotation and args mode); 0: none")
    parser.add_argument("--stop-on-violation", action="store_true", default=False, help="End the exploration at the first violation (http mode)")

    # Arguments of the target runs in annotation and args mode (TargetDriver)
    parser.add_argument("--max-iterations", type=int, default=150, help="Most runs of the target (annotation and args mode)")
    parser.add_argument("--run-timeout", type=float, default=0, help="Kill a run of the target that takes longer than this many seconds; the exploration then ends UNKNOWN (annotation and args mode). 0 (default): no limit")
    parser.add_argument("--jvm-heap", default="32g", help="Heap of the target's JVM, as for -Xmx (annotation and args mode)")
    parser.add_argument("--jvm-args", default="", help="More options for the target's JVM, split like a shell command line, e.g. --jvm-args='-Xss16m -Dinstrumentation.transformer=PARAMETER' (annotation and args mode; in http mode only its -D options count: the server's, for the executor's instrumentation scope the static pre-analysis gets)")
    parser.add_argument("--jdk17-compat", action="store_true", default=False, help="Annotation and args mode: open the JDK packages old reflection libraries need (driver/jdk17-compat.args, 22 --add-opens) and append JAXB 2.3 (symbolic-executor/lib/jdk17-compat/*.jar, from ./gradlew :symbolic-executor:copyJdk17CompatJars) to the target's classpath and the static pre-analysis'; the verdict then holds for that JVM configuration. Not in sv-comp mode")
    parser.add_argument("--target-args", default="", help="Program arguments for the target, split like a shell command line (annotation and args mode; in args mode they come before the symbolic values)")
    parser.add_argument("--violation-marker", default=None, help="A run violates the property if its output contains this text (annotation and args mode). Default: if it exits with an error and its output contains java.lang.AssertionError. The static pre-analysis is used with it only with --sa-assert-oracle")
    parser.add_argument("--solver-timeout", type=float, default=60, help="Wall-clock limit in seconds of a query without a resource limit (annotation and args mode: every query without --solver-rlimit, and the unlimited lone retry with it); one that runs out is given up on, which rules out SAFE. 0: none. Queries never run past --time-limit")
    parser.add_argument("--sa-assert-oracle", action="store_true", default=False, help="Annotation and args mode: the property is an AssertionError thrown in the call tree of the static pre-analysis' entry (a --violation-marker line is printed only where one is thrown, and nothing the entry's caller does afterwards decides it). Then the graph may treat returning from the entry as reaching no target, and is used with --violation-marker. Without it, an entry other than main of --target is taken to have an unknown caller that may still violate the property (less pruning and slicing), and --violation-marker turns the pre-analysis off")
    parser.add_argument("--prepare-classes", action="store_true", default=False, help="Annotation and args mode: apply SWAT's semantic rewrites to the directories of --classpath ahead of time (as sv-comp mode does by default, with the -D options of --jvm-args), into <logdir>/prepared; the runs and the static pre-analysis then get the prepared classes, so the graph describes the code the executor runs. If it fails, both use the original classpath")
    parser.add_argument("--sa-whole-classpath", action="store_true", default=False, help="Let the static pre-analysis expand every class on the classpath, as before 2026-12, instead of only those the executor instruments (its instrumentation scope, passed to the extractor as --instrumented-include/--instrumented-exclude; the rest is library code). For comparison: classes the executor does not instrument then desync the walk")
    parser.add_argument("--sa-timeout", type=float, default=120, help="Time limit in seconds for the static pre-analysis that --sa-path runs in annotation and args mode")


def check_args(parser: argparse.ArgumentParser, args: argparse.Namespace) -> None:
    """Rejects option combinations that cannot work (parser.error exits)."""
    if getattr(args, 'jdk17_compat', False):
        if args.mode == 'sv-comp':
            # A task's behaviour is JDK 17's: opening packages or adding JAXB removes exceptions
            # (InaccessibleObjectException, NoClassDefFoundError) that may be the violation
            parser.error('--jdk17-compat is not allowed in sv-comp mode: it changes the behaviour of the task')
        elif args.mode in ('annotation', 'args'):
            try:
                jdk17_compat_jars()
            except FileNotFoundError as e:
                parser.error(str(e))
        else:
            # E.g. http mode: SWAT does not start the server
            print(f'Warning: --jdk17-compat has no effect in {args.mode} mode, which does not start the target: '
                  f'pass @{JDK17_COMPAT_ARGS} on its java command line', file=sys.stderr)
    if Sinks.is_no_injection(args) and args.mode != 'sv-comp':
        parser.error(f'{Sinks.NO_INJECTION} is an sv-comp property (other modes: --sinks)')
    if getattr(args, 'sinks', None):
        if args.mode not in ('sv-comp', 'annotation', 'args'):
            parser.error(f'--sinks is not supported in {args.mode} mode')
        if args.mode == 'sv-comp' and os.path.basename(args.property or '') not in Sinks.PROPERTIES:
            # A failed check throws an AssertionError, which ends its path without being a violation
            # of another property: whatever it would have run (e.g. a RuntimeException) is never seen
            parser.error(f'--sinks needs the property {" or ".join(Sinks.PROPERTIES)} in sv-comp mode '
                         f'(not {args.property})')
        if args.sinks != 'default':
            if not os.path.isfile(args.sinks):
                parser.error(f'--sinks: no such file: {args.sinks}')
            args.sinks = os.path.abspath(args.sinks)


if __name__ == '__main__':

    # Parse arguments
    parser = argparse.ArgumentParser(description="The symbolic explorer")
    init_args(parser=parser)
    args = parser.parse_args()
    check_args(parser, args)
    
    # Initialize loggers
    log.initialize_loggers(args.logdir, console_level=getattr(logging, args.console_log_level))
    if args.mode == 'sv-comp':
        # The module loggers' DEBUG/INFO lines on stdout (several per branch and query) were 500 MB
        # in 900 s on MinePump: CPU time, and memory in a BenchExec container. The explorer's own
        # log (explorer.log) is not affected.
        logging.getLogger().setLevel(logging.WARNING)

    # Set configuration flags in Database
    from data.Database import Database
    Database.instance().optimize_solutions = args.optimize
    Database.instance().log_smt_formulas = args.log_smt_formulas
    Database.instance().fp_tactic = not args.no_fp_tactic
    Database.instance().prefer_short_strings = args.prefer_short_strings
    Database.instance().args = args  # Store args for access to logdir

    s = SymbolicExplorer(args)

    if args.mode == "annotation" or args.mode == "args":
        thread = threading.Thread(target=s.run_active)
    elif args.mode == "passive":
        thread = threading.Thread(target=s.run_passive)
    elif args.mode == "sv-comp":
        thread = threading.Thread(target=s.run_sv_comp)
    elif args.mode == "http":
        thread = threading.Thread(target=s.run_http)
    elif args.mode == "simple":
        thread = threading.Thread(target=s.run_simple)
    else:
        print("Invalid mode.")
        sys.exit(1)

    thread.start()

    uvicorn.run(s.app, host=args.ip_addr, port=int(args.port))
