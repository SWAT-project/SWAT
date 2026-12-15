"""
Unit tests for TargetDriver's verdict (annotation and args mode): SAFE only when the search is
exhausted and nothing rules it out, UNKNOWN by default, and a run that sends no trace never ends in
SAFE (nor in a failed assert that leaves the explorer hanging).

Needs the explorer's dependencies, so run it with the harness venv, from symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_target_driver -v
"""

import io
import os
import sys
import unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.BinaryExecutionTree.Tree import Tree
from driver import TargetDriver as target
from solver.SolverHandler import SATResult


class FakeDatabase:
    def __init__(self):
        self.tree = Tree(0)
        self.endpoints = []
        self.traces = 0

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


class TargetDriverTest(unittest.TestCase):

    def setUp(self):
        self.db = FakeDatabase()
        patcher = mock.patch.object(target.Database, 'instance', return_value=self.db)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.driver = target.TargetDriver(SimpleNamespace(mode='annotation', sa_file=None, sa_path=None,
                                                          sa_rank_distance=False, search_order='coverage',
                                                          max_iterations=150, time_limit=0, run_timeout=0,
                                                          violation_marker=None))
        self.driver.build_command = lambda: ['java']
        self.driver.branch_log = io.StringIO()
        # Each run "sends" the traces given for it
        self.runs = []
        self.run_target = self.driver.run_command_with_timeout

        def run(cmd):
            status, traces = self.runs.pop(0)
            if traces:
                self.db.endpoints = ['0']
                self.db.traces += traces
            return status, []
        self.driver.run_command_with_timeout = run

    def explore(self, runs, rounds):
        """Runs exec with the given runs ((status, traces sent)) and, per round, the solver's
        result for each branch the round offers."""
        self.runs = list(runs)
        rounds = [list(r) for r in rounds]

        def select_branch(**kwargs):
            return [SimpleNamespace(id=1, inputs=[], result=r) for r in (rounds.pop(0) if rounds else [])]

        def solve_branch(branch):
            return branch.result, {}
        with mock.patch.object(target.StrategyService, 'select_branch', side_effect=select_branch), \
                mock.patch.object(target.StrategyService, 'is_symbolic_branch', return_value=True), \
                mock.patch.object(target.StrategyService, 'solve_branch', side_effect=solve_branch):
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

    def test_violation_marker(self):
        self.driver.args.violation_marker = 'PROBE-VIOLATION'
        status, _ = self.run_target([sys.executable, '-c', 'print("PROBE-VIOLATION")'])
        self.assertEqual(status, target.ExecutionStatus.VIOLATION)
        # Without the marker an AssertionError is not a violation
        status, _ = self.run_target([sys.executable, '-c', 'print("java.lang.AssertionError"); exit(1)'])
        self.assertEqual(status, target.ExecutionStatus.ERROR)

    def test_run_timeout_kills_the_run(self):
        self.driver.args.run_timeout = 0.5
        status, _ = self.run_target([sys.executable, '-c', 'import time; time.sleep(30)'])
        self.assertEqual(status, target.ExecutionStatus.TIMEOUT)


if __name__ == '__main__':
    unittest.main()
