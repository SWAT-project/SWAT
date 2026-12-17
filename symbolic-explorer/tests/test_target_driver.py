"""
Unit tests for TargetDriver's verdict (annotation and args mode): SAFE only when the search is
exhausted and nothing rules it out, UNKNOWN by default, and a run that sends no trace never ends in
SAFE (nor in a failed assert that leaves the explorer hanging). A run that misses the branch side its
solution was solved for is re-solved, and SAFE needs every such side reached.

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
            return branch.result, {}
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
        self.assertEqual([kw for gid, kw in self.solver_calls if gid == 1], [{}, {'extra_exprs': ['exclude']}])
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
