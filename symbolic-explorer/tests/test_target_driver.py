"""
Unit tests for TargetDriver's verdict (annotation and args mode): SAFE only when the search is
exhausted and nothing rules it out, UNKNOWN by default, and a run that sends no trace never ends in
SAFE (nor in a failed assert that leaves the explorer hanging). A run that misses the branch side its
solution was solved for is re-solved, and SAFE needs every such side reached.

Needs the explorer's dependencies, so run it with the harness venv, from symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_target_driver -v
"""

import io
import json
import logging
import os
import sys
import tempfile
import threading
import unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.BinaryExecutionTree.Tree import Tree
from driver import TargetDriver as target
from strategy import DFS
from solver.SolverHandler import SATResult


class FakeDatabase:
    def __init__(self):
        self.tree = Tree(0)
        self.endpoints = []
        self.traces = 0
        self.dropped, self.retired = [], []
        self.covered = set()  # (ident, side) the last walk found covered

    def get_endpoints(self):
        return list(self.endpoints)

    def trace_count(self):
        return self.traces

    def get_tree(self, endpoint_id):
        return self.tree

    def record_execution_error(self, endpoint_id, kind, message):
        self.tree.record_execution_error(kind, message)

    def get_violations(self, endpoint_id):
        return []

    def add_violation(self, endpoint_id, sym_vars):
        pass

    def drop_solution(self, gid):
        self.dropped.append(gid)

    def retire_branch(self, gid):
        self.retired.append(gid)

    def projected_covered(self, endpoint_id, ident, branched):
        return (ident, branched) in self.covered


class TargetDriverTest(unittest.TestCase):

    def setUp(self):
        # Module-wide switches the driver sets
        slicing, matching = DFS.SLICING, Tree.LOOP_STATE_MATCHING

        def restore():
            DFS.SLICING, Tree.LOOP_STATE_MATCHING = slicing, matching
        self.addCleanup(restore)
        self.db = FakeDatabase()
        patcher = mock.patch.object(target.Database, 'instance', return_value=self.db)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.driver = target.TargetDriver(SimpleNamespace(mode='annotation', sa_file=None, sa_path=None,
                                                          sa_rank_distance=False, search_order='coverage',
                                                          max_iterations=150, time_limit=0, run_timeout=0,
                                                          violation_marker=None, divergence_retries=1))
        self.driver.build_command = lambda: ['java']
        self.driver.branch_log = io.StringIO()
        # Each run "sends" the traces given for it
        self.runs = []
        self.run_target = self.driver.run_command_with_timeout

        def run(cmd):
            status, traces, *reach = self.runs.pop(0)
            if traces:
                self.db.endpoints = ['0']
                self.db.traces += traces
                # The run takes the side its solution was solved for, unless told otherwise
                pending = self.driver.pending_target
                if pending is not None and (not reach or reach[0]):
                    node, branched = pending[0], pending[1]
                    setattr(node, 'branched' if branched else 'skipped', SimpleNamespace())
            return status, []
        self.driver.run_command_with_timeout = run

    def explore(self, runs, rounds, sliced=()):
        """Runs exec with the given runs ((status, traces sent[, whether it reaches the side its
        solution was solved for, default yes])) and, per round, the solver's result for each branch
        the round offers: a result, or (gid, result) to offer the tree node gid again. Branches in
        `sliced` have a sliced query."""
        self.runs = list(runs)
        rounds = [list(r) for r in rounds]
        self.nodes = {}
        self.solver_calls = []

        def node(gid):
            if gid not in self.nodes:
                # A tree node whose skipped side a trace took, so the branched side is open
                self.nodes[gid] = SimpleNamespace(id=gid, gid=gid, inputs=[], branched=None, skipped=SimpleNamespace(),
                                                  ident=('sig', gid), sliced_query=gid in sliced, result=None)
            return self.nodes[gid]

        def select_branch(**kwargs):
            offered = []
            for i, r in enumerate(rounds.pop(0) if rounds else []):
                gid, result = r if isinstance(r, tuple) else (100 * len(self.solver_calls) + i + 1, r)
                n = node(gid)
                n.result = result
                offered.append(n)
            return offered

        def solve_branch(branch, **kw):
            self.solver_calls.append((branch.gid, kw))
            # A result, or a function of the query's arguments
            return (branch.result(kw) if callable(branch.result) else branch.result), {}
        with mock.patch.object(target.StrategyService, 'select_branch', side_effect=select_branch), \
                mock.patch.object(target.StrategyService, 'is_symbolic_branch', return_value=True), \
                mock.patch.object(target.StrategyService, 'solve_branch', side_effect=solve_branch), \
                mock.patch.object(target.Z3Handler, 'retry_constraints', side_effect=lambda failed: ['exclude'] * len(failed)):
            return self.driver.exec()

    def test_exhausted_search_is_safe(self):
        self.assertEqual(self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[SATResult.UNSAT]]),
                         target.Verdict.SAFE)

    def test_solver_giving_up_on_a_branch_is_unknown(self):
        # Before: only the last branch's result counted, so UNKNOWN then UNSAT was SAFE
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[SATResult.UNKNOWN, SATResult.UNSAT]])
        self.assertEqual(verdict, target.Verdict.UNKNOWN)
        self.assertFalse(self.driver.exhausted)

    def test_context_loss_rules_out_safe(self):
        self.db.tree.record_context_loss()
        self.assertEqual(self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[]]), target.Verdict.UNKNOWN)

    def test_sa_desync_rules_out_safe(self):
        self.db.tree.record_execution_error('sa_desync', 'x')
        self.assertEqual(self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[]]), target.Verdict.UNKNOWN)

    def test_first_run_without_a_trace_is_unknown(self):
        # There is no endpoint to explore: no failed assert, no SAFE
        self.assertEqual(self.explore([(target.ExecutionStatus.SUCCESS, 0)], []), target.Verdict.UNKNOWN)

    def test_later_run_without_a_trace_rules_out_safe(self):
        # The second run's solution was not covered, then the search runs out of branches
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 0)],
                               [[SATResult.SAT], [SATResult.UNSAT]])
        self.assertTrue(self.driver.exhausted)
        self.assertEqual(verdict, target.Verdict.UNKNOWN)
        self.assertEqual([e['kind'] for e in self.db.tree.execution_errors], ['no_trace'])

    def test_crashed_run_is_unknown(self):
        # E.g. subprocess could not encode the command line: the solution is lost
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.CRASH, 0)],
                               [[SATResult.SAT], [SATResult.UNSAT]])
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_violation_stays(self):
        self.assertEqual(self.explore([(target.ExecutionStatus.VIOLATION, 1)], []), target.Verdict.VIOLATION)

    def test_iteration_limit_is_unknown(self):
        self.driver.args.max_iterations = 1
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[SATResult.SAT]])
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_run_missing_its_side_rules_out_safe(self):
        # The run of branch 1's solution takes the other side; with no retry left, DFS never offers
        # branch 1 again (it counts as claimed), so an exhausted search proves nothing
        self.driver.args.divergence_retries = self.driver.divergence_retries = 0
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1, False)],
                               [[(1, SATResult.SAT)], [(2, SATResult.UNSAT)]])
        self.assertTrue(self.driver.exhausted)
        self.assertEqual(verdict, target.Verdict.UNKNOWN)
        self.assertEqual(self.db.dropped, [])

    def test_run_reaching_its_side_allows_safe(self):
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1)],
                               [[(1, SATResult.SAT)], [(2, SATResult.UNSAT)]])
        self.assertEqual(verdict, target.Verdict.SAFE)

    def test_divergence_is_resolved_without_the_failed_solution(self):
        # The second run misses branch 1, which is offered again and re-solved with the failed
        # solution excluded; the third run reaches it
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1, False),
                                (target.ExecutionStatus.SUCCESS, 1)],
                               [[(1, SATResult.SAT)], [(1, SATResult.SAT)], [(2, SATResult.UNSAT)]])
        self.assertEqual(self.db.dropped, [1])
        self.assertEqual([kw.get('extra_exprs') for gid, kw in self.solver_calls if gid == 1], [None, ['exclude']])
        self.assertEqual(verdict, target.Verdict.SAFE)

    def test_divergence_without_another_solution_rules_out_safe(self):
        # The re-solve finds no other solution: that proves nothing, the branch is retired
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1, False)],
                               [[(1, SATResult.SAT)], [(1, SATResult.UNSAT)]])
        self.assertEqual(self.db.retired, [1])
        self.assertTrue(self.driver.exhausted)
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_sliced_solution_reached_on_another_path(self):
        # A sliced query's run may take other irrelevant decisions: the side counts once the walk
        # finds it covered on a path with the same relevant decisions
        self.db.covered = {(('sig', 1), True)}
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1, False)],
                               [[(1, SATResult.SAT)], [(2, SATResult.UNSAT)]], sliced={1})
        self.assertEqual(self.db.dropped, [])
        self.assertEqual(verdict, target.Verdict.SAFE)

    def test_sliced_solution_not_reached_rules_out_safe(self):
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1, False)],
                               [[(1, SATResult.SAT)], [(2, SATResult.UNSAT)]], sliced={1})
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_default_queries_are_unchanged(self):
        # No rlimit: the 60 s timeout as before, every branch once
        self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[SATResult.UNSAT, SATResult.UNSAT]])
        self.assertEqual([kw for _, kw in self.solver_calls],
                         [dict(solver_timeout_ms=60000, solver_rlimit=None, approximate_rlimit=None)] * 2)

    def test_solver_timeout_and_approximate_rlimit(self):
        self.driver.args.solver_timeout = 5
        self.driver.args.approximate_rlimit = 250
        self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[SATResult.UNSAT]])
        self.assertEqual(self.solver_calls[0][1], dict(solver_timeout_ms=5000, solver_rlimit=None, approximate_rlimit=250))
        # The timeout never reaches past --time-limit
        self.driver.args.solver_timeout = 0
        self.driver.args.time_limit = 1000
        self.assertTrue(999_000 < self.driver.solver_timeout_ms() <= 1_000_000)

    def test_rlimit_escalation(self):
        # Branch 1 needs 5x the base limit, 2 is UNSAT: 1 runs out, 2 is decided, then 1 is retried
        # alone and unlimited (with the plain timeout)
        self.driver.escalation = target.RlimitEscalation(1000)
        needs_more = lambda kw: SATResult.LIMIT if kw['solver_rlimit'] is not None else SATResult.SAT
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1), (target.ExecutionStatus.SUCCESS, 1)],
                               [[(1, needs_more), (2, SATResult.UNSAT)], [(3, SATResult.UNSAT)]])
        self.assertEqual([(gid, kw['solver_rlimit'], kw['solver_timeout_ms']) for gid, kw in self.solver_calls],
                         [(1, 1000, None), (2, 1000, None), (1, None, 60000), (3, 1000, None)])
        self.assertEqual(verdict, target.Verdict.SAFE)

    def test_limit_up_to_the_maximum_is_unknown(self):
        self.driver.escalation = target.RlimitEscalation(1000)
        self.driver.escalation.level = {1: 40, 2: 40}
        verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[(1, SATResult.LIMIT), (2, SATResult.LIMIT)]])
        self.assertFalse(self.driver.exhausted)
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_deadline_interrupts_a_query(self):
        # The query runs two checks (a sliced query: full, then sliced); the deadline interrupts
        # both, and the interrupted query, which looks like LIMIT, is given up on, not retried
        context = SimpleNamespace(event=threading.Event(), count=0)

        def interrupt():
            context.count += 1
            context.event.set()
        context.interrupt = interrupt

        def two_checks(kw):
            for _ in range(2):
                self.assertTrue(context.event.wait(10))
                context.event.clear()
            return SATResult.LIMIT
        self.driver.escalation = target.RlimitEscalation(1000)
        self.driver.args.time_limit = 0.3
        with mock.patch.object(target, 'get_constraint_cache', return_value=SimpleNamespace(shared_context=context)), \
                mock.patch('strategy.SolverEscalation.REFIRE_S', 0.05):
            verdict = self.explore([(target.ExecutionStatus.SUCCESS, 1)], [[(1, two_checks), (2, SATResult.UNSAT)]])
        self.assertGreaterEqual(context.count, 2)
        self.assertEqual([gid for gid, _ in self.solver_calls], [1])
        self.assertEqual(self.driver.escalation.level, {})
        self.assertFalse(self.driver.exhausted)
        self.assertEqual(verdict, target.Verdict.UNKNOWN)

    def test_violation_marker(self):
        self.driver.args.violation_marker = 'PROBE-VIOLATION'
        status, _ = self.run_target([sys.executable, '-c', 'print("PROBE-VIOLATION")'])
        self.assertEqual(status, target.ExecutionStatus.VIOLATION)
        # Without the marker an AssertionError is not a violation
        status, _ = self.run_target([sys.executable, '-c', 'print("java.lang.AssertionError"); exit(1)'])
        self.assertEqual(status, target.ExecutionStatus.ERROR)

    def test_sink_violation_line(self):
        # With --sinks the oracle's line is a violation, also when the program caught the error
        self.driver.args.sinks = 'default'
        status, _ = self.run_target([sys.executable, '-c', 'print("SWAT sink violation: path at x: ../PWN")'])
        self.assertEqual(status, target.ExecutionStatus.VIOLATION)
        self.driver.args.sinks = None
        status, _ = self.run_target([sys.executable, '-c', 'print("SWAT sink violation: path at x: ../PWN")'])
        self.assertEqual(status, target.ExecutionStatus.SUCCESS)

    def test_run_timeout_kills_the_run(self):
        self.driver.args.run_timeout = 0.5
        status, _ = self.run_target([sys.executable, '-c', 'import time; time.sleep(30)'])
        self.assertEqual(status, target.ExecutionStatus.TIMEOUT)


class FakeGraph:
    """An SAGraph that records how it was loaded."""
    loads: list = []
    async_sites: list = []
    entry_method = '<a.Harness: void drive(java.lang.String)>'
    opened: list = []  # whether the entry was taken to have an unknown caller, per load

    def __init__(self):
        self.relevance_stats = SimpleNamespace(as_dict=lambda: {'irrelevant_branches': 3})
        self.entry_node = None

    def load_json_graph(self, path, slicing=True, open_entry=False):
        FakeGraph.loads.append((path, slicing))
        FakeGraph.opened.append(open_entry(FakeGraph.entry_method) if callable(open_entry) else open_entry)

    def async_entry_sites(self):
        return list(FakeGraph.async_sites)


class PreAnalysisTest(unittest.TestCase):
    """Where TargetDriver's pre-analysis graph starts, how the extractor is run and loaded."""

    def setUp(self):
        slicing, matching = DFS.SLICING, Tree.LOOP_STATE_MATCHING

        def restore():
            DFS.SLICING, Tree.LOOP_STATE_MATCHING = slicing, matching
        self.addCleanup(restore)
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        FakeGraph.loads, FakeGraph.async_sites, FakeGraph.opened = [], [], []
        FakeGraph.entry_method = '<a.Harness: void drive(java.lang.String)>'
        patcher = mock.patch.object(target, 'SAGraph', FakeGraph)
        patcher.start()
        self.addCleanup(patcher.stop)
        # No executor to ask for the instrumentation scope (see the scope tests)
        self.scope = None
        patcher = mock.patch.object(target, 'resolve_scope', side_effect=lambda *a, **k: (self.scope, 'test'))
        self.resolve_scope = patcher.start()
        self.addCleanup(patcher.stop)

    def driver(self, **kw):
        args = dict(mode='annotation', target='pkg.Main', classpath=['cp1', 'cp2'], logdir=self.tmp.name,
                    sa_file=None, sa_path='/x/cfg-extraction', sa_jar=None, sa_entry=None, sa_timeout=5,
                    sa_no_callback_targets=False, jvm_args='', config=None)
        args.update(kw)
        return target.TargetDriver(SimpleNamespace(**args))

    def config(self, text):
        path = os.path.join(self.tmp.name, 'swat.cfg')
        with open(path, 'w') as f:
            f.write(text)
        return path

    def test_entry_defaults_to_main(self):
        self.assertEqual(self.driver().sa_entry(), ('pkg.Main', 'main'))

    def test_entry_from_the_parameter_window(self):
        d = self.driver(jvm_args='-Xss16m -Dinstrumentation.transformer=PARAMETER '
                                 '-Dinstrumentation.parameter.symbolicPattern=a/b/Harness:drive')
        self.assertEqual(d.sa_entry(), ('a.b.Harness', 'drive'))

    def test_entry_from_the_config_file(self):
        d = self.driver(config=self.config('# probe\ninstrumentation.transformer=PARAMETER\n'
                                           'instrumentation.parameter.symbolicPattern = a/Harness:drive\n'))
        self.assertEqual(d.sa_entry(), ('a.Harness', 'drive'))
        # The JVM option wins over the file, as in the executor
        d = self.driver(config=d.args.config, jvm_args='-Dinstrumentation.parameter.symbolicPattern=a/Other:run')
        self.assertEqual(d.sa_entry(), ('a.Other', 'run'))

    def test_pattern_naming_no_single_method_falls_back_to_main(self):
        for pattern in ('a/Harness:drive.*', 'a/Harness:drive,a/Other:run', 'a/Harness'):
            d = self.driver(jvm_args=f'-Dinstrumentation.transformer=PARAMETER -Dinstrumentation.parameter.symbolicPattern={pattern}')
            self.assertEqual(d.sa_entry(), ('pkg.Main', 'main'), pattern)
        # Without the PARAMETER transformer the pattern means nothing
        d = self.driver(jvm_args='-Dinstrumentation.parameter.symbolicPattern=a/Harness:drive')
        self.assertEqual(d.sa_entry(), ('pkg.Main', 'main'))

    def test_sa_entry_is_passed_as_given(self):
        jvm = '-Dinstrumentation.transformer=PARAMETER -Dinstrumentation.parameter.symbolicPattern=a/Harness:drive'
        self.assertEqual(self.driver(jvm_args=jvm, sa_entry='a.Harness#drive(Ljava/lang/String;)V').sa_entry(),
                         ('a.Harness', 'drive(Ljava/lang/String;)V'))
        self.assertEqual(self.driver(sa_entry='test').sa_entry(), ('pkg.Main', 'test'))

    def run_extractor(self, d, names=('Harness_drive_interprocedural.json',)):
        calls = []

        def run(cmd, check, timeout):
            calls.append(cmd)
            for name in names:
                open(os.path.join(cmd[4], name), 'w').close()
        with mock.patch.object(target.subprocess, 'run', side_effect=run):
            d.load_sa_graph()
        return calls

    def test_extractor_command(self):
        d = self.driver(jvm_args='-Dinstrumentation.transformer=PARAMETER -Dinstrumentation.parameter.symbolicPattern=a/Harness:drive',
                        sa_no_callback_targets=True)
        # A graph left from an earlier run is not taken for this one's
        empty = d.sa_graph
        os.makedirs(os.path.join(self.tmp.name, 'sa'))
        open(os.path.join(self.tmp.name, 'sa', 'Main_main_interprocedural.json'), 'w').close()
        [cmd] = self.run_extractor(d)
        out = os.path.join(self.tmp.name, 'sa')
        self.assertEqual(cmd, ['java', '-jar', '/x/cfg-extraction/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar',
                               f'{os.path.abspath("cp1")}:{os.path.abspath("cp2")}', out, 'a.Harness', 'drive', 'inter',
                               '--no-callback-targets', '--callback-rta-roots=pkg.Main.main([Ljava/lang/String;)V'])
        self.assertEqual(FakeGraph.loads, [(os.path.join(out, 'Harness_drive_interprocedural.json'), True)])
        self.assertIsNot(d.sa_graph, empty)
        # Extra arguments go last
        with mock.patch.object(target.subprocess, 'run',
                               side_effect=lambda cmd, check, timeout: open(os.path.join(cmd[4], 'H_m_interprocedural.json'), 'w').close()) as run:
            d._run_extractor(('a.H', 'm'), ['--x', 'y'])
        self.assertEqual(run.call_args[0][0][-2:], ['--x', 'y'])

    def test_extractor_gets_the_instrumentation_scope(self):
        from svcomp.InstrumentationScope import Scope
        self.scope = Scope(('a',), ('java', 'org/apache'), 'helper')
        d = self.driver(jvm_args='-Xss16m -Dinstrumentation.includePackages=a', java_path='java', agent='agent.jar',
                        config='swat.cfg')
        [cmd] = self.run_extractor(d, names=('Main_main_interprocedural.json',))
        self.assertEqual(cmd[-2:], ['--instrumented-include=a', '--instrumented-exclude=java:org/apache'])
        # Asked with the runs' configuration: their -D options, the prepared scope if there is one
        args, prepared, java, agent, config, defines = self.resolve_scope.call_args[0]
        self.assertIs(args, d.args)
        self.assertEqual((prepared, java, agent, config, defines),
                         (None, 'java', 'agent.jar', 'swat.cfg', ['-Dinstrumentation.includePackages=a']))

    def test_callback_rta_roots_are_the_code_before_the_window(self):
        # A window runs in a fresh JVM after main of --target: that is what may create callback objects
        d = self.driver()
        self.assertEqual(d.callback_rta_roots(('a.Harness', 'drive')),
                         ['--callback-rta-roots=pkg.Main.main([Ljava/lang/String;)V'])
        self.assertEqual(d.callback_rta_roots(('a.Harness', 'drive(Ljava/lang/String;)V')),
                         ['--callback-rta-roots=pkg.Main.main([Ljava/lang/String;)V'])
        # main itself: the extractor's own roots
        self.assertEqual(d.callback_rta_roots(('pkg.Main', 'main')), [])
        self.assertEqual(d.callback_rta_roots(('pkg.Main', 'main([Ljava/lang/String;)V')), [])
        # A test runner runs code before the test the graph cannot see; a jar's main class is unknown
        for runner in ('org.junit.runner.JUnitCore', 'org.junit.platform.console.ConsoleLauncher', 'org.testng.TestNG',
                       'junit.textui.TestRunner', 'app.jar'):
            self.assertEqual(self.driver(target=runner).callback_rta_roots(('a.Harness', 'drive')), [], runner)

    def test_sa_jar_replaces_sa_path(self):
        [cmd] = self.run_extractor(self.driver(sa_path=None, sa_jar='/a/cfg-extractor.jar'))
        self.assertEqual(cmd[2], '/a/cfg-extractor.jar')

    def test_no_graph_file_means_no_graph(self):
        d = self.driver()
        empty = d.sa_graph
        self.run_extractor(d, names=())
        self.assertIs(d.sa_graph, empty)

    def test_async_entries_reject_the_graph(self):
        FakeGraph.async_sites = ['n1: java.lang.Thread.start']
        d = self.driver(sa_file='g.json', sa_path=None)
        empty = d.sa_graph
        d.load_sa_graph()
        self.assertEqual(FakeGraph.loads, [('g.json', True)])
        self.assertIs(d.sa_graph, empty)

    def test_no_sa_slicing(self):
        d = self.driver(sa_file='g.json', sa_path=None, no_sa_slicing=True, no_loop_state_matching=True)
        self.assertFalse(DFS.SLICING)
        self.assertFalse(Tree.LOOP_STATE_MATCHING)
        with self.assertLogs(target.logger, 'INFO') as logs:
            d.load_sa_graph()
        self.assertEqual(FakeGraph.loads, [('g.json', False)])
        self.assertTrue(any("Relevance: {'irrelevant_branches': 3}" in line for line in logs.output))

    def test_an_entry_other_than_main_has_an_unknown_caller(self):
        # The window's caller may assert on what drive returns: leaving drive must not prune
        self.driver(sa_file='g.json', sa_path=None).load_sa_graph()
        FakeGraph.entry_method = '<pkg.Main: void main(java.lang.String[])>'
        self.driver(sa_file='g.json', sa_path=None).load_sa_graph()
        self.assertEqual(FakeGraph.opened, [True, False])

    def test_an_assert_oracle_in_the_entry_closes_it(self):
        self.driver(sa_file='g.json', sa_path=None, sa_assert_oracle=True).load_sa_graph()
        self.assertEqual(FakeGraph.opened, [False])

    def test_a_violation_marker_needs_an_assert_oracle(self):
        # The marker line is no target point of the graph: without the promise that an
        # AssertionError is thrown with it, the graph is not used
        d = self.driver(sa_file='g.json', sa_path=None, violation_marker='VIOLATION')
        empty = d.sa_graph
        with self.assertLogs(target.logger, 'WARNING'):
            d.load_sa_graph()
        self.assertEqual(FakeGraph.loads, [])
        self.assertIs(d.sa_graph, empty)
        d = self.driver(sa_file='g.json', sa_path=None, violation_marker='VIOLATION', sa_assert_oracle=True)
        d.load_sa_graph()
        self.assertEqual(FakeGraph.loads, [('g.json', True)])
        self.assertIsNot(d.sa_graph, empty)

    def test_sinks_need_prepared_classes(self):
        # The graph of unprepared classes lacks the sink checks: the extractor is not run
        d = self.driver(sa_file=None, sa_path='/x/cfg-extraction', sinks='default')
        with mock.patch.object(d, '_run_extractor') as run, self.assertLogs(target.logger, 'WARNING'):
            d.load_sa_graph()
        run.assert_not_called()
        self.assertEqual(FakeGraph.loads, [])
        # A given graph is used (SAFE then needs it to have been built with the sinks)
        self.driver(sa_file='g.json', sa_path=None, sinks='default').load_sa_graph()
        self.assertEqual(FakeGraph.loads, [('g.json', True)])

    def test_slicing_by_default(self):
        self.driver()
        self.assertTrue(DFS.SLICING)
        self.assertTrue(Tree.LOOP_STATE_MATCHING)


class Jdk17CompatTest(unittest.TestCase):
    """--jdk17-compat: the --add-opens @argfile before the user's JVM options, JAXB last on the
    classpath of the runs and of the extractor, an error without the jars, never in sv-comp mode."""

    BASE = ['java', '-Xmx4g', '-Dconfig.path=swat.cfg', '-Dexplorer.port=9600', '-javaagent:agent.jar',
            '-Djava.library.path=z3', '-Dsolver.mode=HTTP', '-Dagent.logging.level=DEBUG', '-ea']

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.jar_dir = os.path.join(self.tmp.name, 'jdk17-compat')
        os.makedirs(self.jar_dir)
        for name in ('jaxb-impl.jar', 'jaxb-api.jar'):
            open(os.path.join(self.jar_dir, name), 'w').close()
        patcher = mock.patch.object(target, 'JDK17_COMPAT_JAR_DIR', self.jar_dir)
        patcher.start()
        self.addCleanup(patcher.stop)

    def driver(self, **kw):
        args = dict(mode='annotation', java_path='java', jvm_heap='4g', config='swat.cfg', port=9600,
                    agent='agent.jar', z3dir='z3', jvm_args='-Xss16m -Dk=v', target='pkg.Main',
                    classpath=['cp1', 'cp2'], target_args='a b', logdir=self.tmp.name, sa_file=None,
                    sa_path='/x/cfg-extraction', sa_jar=None, sa_entry=None, sa_timeout=5,
                    sa_no_callback_targets=False)
        args.update(kw)
        return target.TargetDriver(SimpleNamespace(**args))

    def jars(self):
        return [os.path.join(self.jar_dir, 'jaxb-api.jar'), os.path.join(self.jar_dir, 'jaxb-impl.jar')]

    def test_off_leaves_the_command_unchanged(self):
        expected = self.BASE + ['-Xss16m', '-Dk=v', '-cp', 'cp1:cp2', 'pkg.Main', 'a', 'b']
        self.assertEqual(self.driver().build_command(), expected)
        self.assertEqual(self.driver(jdk17_compat=False).build_command(), expected)

    def test_on_adds_the_argfile_and_jaxb_last(self):
        cmd = self.driver(jdk17_compat=True).build_command()
        self.assertEqual(cmd, self.BASE + [f'@{target.JDK17_COMPAT_ARGS}', '-Xss16m', '-Dk=v',
                                           '-cp', ':'.join(['cp1', 'cp2'] + self.jars()), 'pkg.Main', 'a', 'b'])
        self.assertTrue(os.path.isfile(target.JDK17_COMPAT_ARGS))

    def test_jar_target_gets_the_opens_only(self):
        d = self.driver(jdk17_compat=True, target='app.jar', classpath=None)
        with self.assertLogs(target.logger, 'WARNING') as logs:
            cmd = d.build_command()
        self.assertEqual(cmd, self.BASE + [f'@{target.JDK17_COMPAT_ARGS}', '-Xss16m', '-Dk=v', '-jar', 'app.jar', 'a', 'b'])
        self.assertTrue(any('JAXB is not added' in line for line in logs.output))

    def test_missing_jars_are_an_error(self):
        for name in os.listdir(self.jar_dir):
            os.remove(os.path.join(self.jar_dir, name))
        with self.assertRaisesRegex(FileNotFoundError, 'copyJdk17CompatJars'):
            self.driver(jdk17_compat=True)
        # Without the option the jars are not needed
        self.driver()

    def test_extractor_gets_the_same_classpath(self):
        d = self.driver(jdk17_compat=True)
        calls = []

        def run(cmd, check, timeout):
            calls.append(cmd)
            open(os.path.join(cmd[4], 'Main_main_interprocedural.json'), 'w').close()
        with mock.patch.object(target.subprocess, 'run', side_effect=run), \
                mock.patch.object(target, 'SAGraph', FakeGraph):
            d.load_sa_graph()
        self.assertEqual(calls[0][3], ':'.join(os.path.abspath(p) for p in ['cp1', 'cp2'] + self.jars()))

    def test_argfile_is_the_probes_union(self):
        """One --add-opens per line, no duplicates, exactly the 22 of the Vul4J probe's opens2.txt
        (the union of every probe's flags)."""
        with open(target.JDK17_COMPAT_ARGS) as f:
            lines = [line.strip() for line in f if line.strip() and not line.startswith('#')]
        for line in lines:
            self.assertRegex(line, r'^--add-opens=[a-z.]+/[A-Za-z0-9_.]+=ALL-UNNAMED$')
        self.assertEqual(len(lines), len(set(lines)))
        opens2 = os.path.join(os.path.dirname(__file__), '..', '..', 'targets', 'thesis-probes', 'vul4j', 'cfg', 'opens2.txt')
        with open(opens2) as f:
            self.assertEqual(set(lines), set(f.read().split()))
        self.assertEqual(len(lines), 22)

    def check_args(self, *argv):
        # Importing it configures the root logger (logging.basicConfig): undone for the other tests
        root = logging.getLogger()
        handlers, level = list(root.handlers), root.level
        try:
            import SymbolicExplorer
        finally:
            root.handlers[:] = handlers
            root.setLevel(level)
        parser = SymbolicExplorer.argparse.ArgumentParser()
        SymbolicExplorer.init_args(parser)
        args = parser.parse_args(list(argv))
        with mock.patch.object(SymbolicExplorer, 'jdk17_compat_jars', target.jdk17_compat_jars), \
                mock.patch('sys.stderr', new_callable=io.StringIO) as err:
            try:
                SymbolicExplorer.check_args(parser, args)
            except SystemExit as e:
                return e.code, err.getvalue()
        return None, err.getvalue()

    def test_rejected_in_sv_comp_mode(self):
        code, err = self.check_args('-m', 'sv-comp', '--jdk17-compat')
        self.assertEqual(code, 2)
        self.assertIn('not allowed in sv-comp mode', err)
        self.assertEqual(self.check_args('-m', 'sv-comp'), (None, ''))

    def test_option_checks_by_mode(self):
        self.assertEqual(self.check_args('-m', 'annotation', '--jdk17-compat'), (None, ''))
        code, err = self.check_args('-m', 'http', '--jdk17-compat')
        self.assertIsNone(code)
        self.assertIn('no effect in http mode', err)
        for name in os.listdir(self.jar_dir):
            os.remove(os.path.join(self.jar_dir, name))
        code, err = self.check_args('-m', 'args', '--jdk17-compat')
        self.assertEqual(code, 2)
        self.assertIn('copyJdk17CompatJars', err)


SWAT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
AGENT = os.path.join(SWAT, 'symbolic-executor', 'lib', 'symbolic-executor.jar')
SVCOMP_CONFIG = os.path.join(SWAT, 'targets', 'sv-comp', 'sv-comp.cfg')
BENCH = os.path.join(SWAT, 'targets', 'sv-comp', 'sv-benchmarks', 'java')


class PrepareClassesTest(unittest.TestCase):
    """--prepare-classes: Prepare with the target JVM's -D options; the runs and the extractor get
    the prepared classpath; off by default; a failure keeps the original classpath."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)

    def driver(self, **kw):
        args = dict(mode='annotation', java_path='java', jvm_heap='4g', config='swat.cfg', port=9600,
                    agent='agent.jar', z3dir='z3', target='pkg.Main', classpath=['cp1', 'cp.jar'], target_args='',
                    logdir=self.tmp.name, sa_file=None, sa_path='/x/cfg-extraction', sa_jar=None, sa_entry=None,
                    sa_timeout=5, sa_no_callback_targets=False, user_facts=True,
                    jvm_args='-Xss16m -Dinstrumentation.transformer=PARAMETER -DexitOnError=true')
        args.update(kw)
        return target.TargetDriver(SimpleNamespace(**args))

    def prepare(self, d, result=None, returncode=0):
        out = os.path.join(self.tmp.name, 'prepared')
        if result is None:
            result = {'classpath': [os.path.join(out, '0'), os.path.abspath('cp.jar')], 'prepared': 3}
        proc = SimpleNamespace(returncode=returncode, stdout=json.dumps(result) + '\n', stderr='boom')
        with mock.patch('svcomp.ClassPreparation.subprocess.run', return_value=proc) as run:
            d.prepare_classes()
        return run

    def test_off_by_default(self):
        d = self.driver()
        with mock.patch('svcomp.ClassPreparation.subprocess.run') as run:
            d.prepare_classes()
        run.assert_not_called()
        self.assertEqual(d.classpath(), ['cp1', 'cp.jar'])

    def test_prepare_command_has_the_jvm_defines(self):
        d = self.driver(prepare_classes=True)
        run = self.prepare(d)
        cmd = run.call_args[0][0]
        self.assertEqual(cmd, ['java', '-Xmx1g', '-Dconfig.path=swat.cfg', '-Dinstrumentation.transformer=PARAMETER',
                               '-cp', 'agent.jar', 'de.uzl.its.swat.prepare.Prepare', os.path.join(self.tmp.name, 'prepared'),
                               os.path.abspath('cp1'), os.path.abspath('cp.jar')])
        # --user-facts is not what the runs get (TargetDriver passes no -DuserFacts), exitOnError never
        self.assertNotIn('-DuserFacts=true', cmd)

    def test_runs_and_extractor_get_the_prepared_classpath(self):
        d = self.driver(prepare_classes=True)
        self.prepare(d)
        prepared = [os.path.join(self.tmp.name, 'prepared', '0'), os.path.abspath('cp.jar')]
        self.assertEqual(d.classpath(), prepared)
        cmd = d.build_command()
        self.assertEqual(cmd[cmd.index('-cp') + 1], ':'.join(prepared))
        calls = []

        def run(cmd, check, timeout):
            calls.append(cmd)
            open(os.path.join(cmd[4], 'Main_main_interprocedural.json'), 'w').close()
        with mock.patch.object(target.subprocess, 'run', side_effect=run), \
                mock.patch.object(target, 'SAGraph', FakeGraph):
            d.load_sa_graph()
        self.assertEqual(calls[0][3], ':'.join(prepared))

    def test_failure_keeps_the_original_classpath(self):
        d = self.driver(prepare_classes=True)
        self.prepare(d, returncode=1)
        self.assertEqual(d.preparation.status, 'failed')
        self.assertEqual(d.classpath(), ['cp1', 'cp.jar'])
        # A result that does not name every entry is a failure too
        d = self.driver(prepare_classes=True)
        self.prepare(d, result={'classpath': ['x']})
        self.assertEqual(d.classpath(), ['cp1', 'cp.jar'])

    def test_jar_target_is_not_prepared(self):
        d = self.driver(prepare_classes=True, target='app.jar', classpath=None)
        with mock.patch('svcomp.ClassPreparation.subprocess.run') as run, self.assertLogs(target.logger, 'WARNING'):
            d.prepare_classes()
        run.assert_not_called()

    @unittest.skipUnless(os.path.isfile(AGENT) and os.path.isdir(BENCH), 'needs the agent jar and sv-benchmarks')
    def test_real_preparation_uses_the_runs_configuration(self):
        """The prepared classes carry the configuration hash of the target's JVM, -D options
        included, so the agent there accepts them (a mismatch halts it)."""
        task = os.path.join(BENCH, 'jbmc-regression', 'aastore_aaload1')
        hashes = []
        for jvm_args in ('', '-Dinstrumentation.transformer=PARAMETER -Dinstrumentation.includePackages=Main'):
            d = self.driver(prepare_classes=True, agent=AGENT, config=SVCOMP_CONFIG, classpath=[task], jvm_args=jvm_args)
            d.prepare_classes()
            self.assertEqual(d.preparation.status, 'prepared', d.preparation.reason)
            with open(os.path.join(self.tmp.name, 'prepared', 'prepared.json')) as f:
                hashes.append(json.load(f)['config'])
            self.assertTrue(os.path.isfile(os.path.join(d.classpath()[0], 'Main.class')))
        self.assertNotEqual(hashes[0], hashes[1])


if __name__ == '__main__':
    unittest.main()
