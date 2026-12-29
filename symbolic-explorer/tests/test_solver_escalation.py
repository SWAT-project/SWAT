"""
Unit tests for strategy/SolverEscalation.py: RlimitEscalation (the cases of test_solver_rlimit, which
tests SVCompDriver's own copy of the loop) and DeadlineInterrupt.

Needs the explorer's dependencies, so run it with the harness venv, from symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_solver_escalation -v
"""

import os
import sys
import threading
import time
import unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from driver import SVCompDriver as svcomp
from solver.SolverHandler import SATResult, Z3Handler
from strategy import SolverEscalation as esc

BASE = 1000


def branch(gid, choice=False):
    return SimpleNamespace(gid=gid, id=gid, choice=choice)


class FakeSolver:
    """Decides branch gid when given at least needed[gid] resources, with verdict results[gid];
    the queries of the gids in `interrupted` are interrupted."""

    def __init__(self, needed, results, interrupted=()):
        self.needed, self.results, self.interrupted, self.calls = needed, results, interrupted, []

    def __call__(self, b, rlimit):
        self.calls.append((b.gid, rlimit))
        if b.gid in self.interrupted:
            # An interrupt with an rlimit and no timeout looks like running out of it
            return SATResult.LIMIT, {}, True
        if rlimit is not None and rlimit < self.needed.get(b.gid, 0):
            return SATResult.LIMIT, {}, False
        result = self.results[b.gid]
        return result, ({'x': 1} if result == SATResult.SAT else {}), False


class RlimitEscalationTest(unittest.TestCase):

    def test_constants_match_sv_comp_mode(self):
        self.assertEqual((esc.RLIMIT_GROWTH, esc.MAX_RLIMIT), (svcomp.RLIMIT_GROWTH, svcomp.MAX_RLIMIT))

    def test_choice_branches_come_after_program_branches(self):
        e = esc.RlimitEscalation(None)
        s = FakeSolver({}, {1: SATResult.SAT, 2: SATResult.SAT})
        found, sol, gave_up = e.solve_candidates([branch(1, choice=True), branch(2)], s)
        self.assertEqual(found.gid, 2)
        self.assertEqual(s.calls, [(2, None)])

    def test_cheap_queries_come_before_retries(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({1: 20 * BASE}, {1: SATResult.SAT, 2: SATResult.UNSAT, 3: SATResult.SAT})
        found, sol, gave_up = e.solve_candidates([branch(1), branch(2), branch(3)], s)
        self.assertEqual(found.gid, 3)
        self.assertEqual(sol, {'x': 1})
        self.assertEqual(s.calls, [(1, BASE), (2, BASE), (3, BASE)])
        self.assertEqual(e.level, {1: 1})

    def test_limit_grows_while_several_branches_compete(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({1: 20 * BASE, 2: 20 * BASE}, {1: SATResult.SAT, 2: SATResult.SAT})
        found, _, gave_up = e.solve_candidates([branch(1), branch(2)], s)
        self.assertEqual(found.gid, 1)
        self.assertEqual(s.calls, [(1, BASE), (2, BASE), (1, 5 * BASE), (2, 5 * BASE), (1, 25 * BASE)])
        self.assertEqual(e.limit_hits, 4)
        self.assertFalse(gave_up)

    def test_lone_retry_is_unlimited(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({1: 10**9}, {1: SATResult.SAT, 2: SATResult.UNSAT})
        found, _, _ = e.solve_candidates([branch(1), branch(2)], s)
        self.assertEqual(found.gid, 1)
        self.assertEqual(s.calls, [(1, BASE), (2, BASE), (1, None)])

    def test_first_pass_is_limited_even_for_a_single_candidate(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({}, {1: SATResult.SAT})
        e.solve_candidates([branch(1)], s)
        self.assertEqual(s.calls, [(1, BASE)])

    def test_escalated_branches_go_last_in_later_rounds(self):
        e = esc.RlimitEscalation(BASE)
        e.level = {1: 2}
        s = FakeSolver({}, {1: SATResult.SAT, 2: SATResult.SAT})
        found, _, _ = e.solve_candidates([branch(1), branch(2)], s)
        self.assertEqual(found.gid, 2)

    def test_all_unsat_allows_safe(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({1: 5 * BASE}, {1: SATResult.UNSAT, 2: SATResult.UNSAT})
        self.assertEqual(e.solve_candidates([branch(1), branch(2)], s), (None, {}, False))

    def test_unknown_anywhere_rules_out_safe(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({}, {1: SATResult.UNKNOWN, 2: SATResult.UNSAT})
        self.assertEqual(e.solve_candidates([branch(1), branch(2)], s), (None, {}, True))

    def test_limit_at_the_maximum_gives_up(self):
        e = esc.RlimitEscalation(BASE)
        e.level = {1: 40, 2: 40}  # far past MAX_RLIMIT
        s = FakeSolver({1: 2**40, 2: 2**40}, {1: SATResult.SAT, 2: SATResult.SAT})
        self.assertEqual(e.solve_candidates([branch(1), branch(2)], s), (None, {}, True))
        self.assertEqual(s.calls, [(1, esc.MAX_RLIMIT), (2, esc.MAX_RLIMIT)])

    def test_without_a_base_queries_are_unlimited(self):
        for base in (0, None):
            e = esc.RlimitEscalation(base)
            s = FakeSolver({1: 10**9}, {1: SATResult.SAT})
            e.solve_candidates([branch(1)], s)
            self.assertEqual(s.calls, [(1, None)])

    def test_stop_gives_up(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({}, {1: SATResult.UNSAT, 2: SATResult.SAT})
        stops = iter([False, True])
        self.assertEqual(e.solve_candidates([branch(1), branch(2)], s, stop=lambda: next(stops)), (None, {}, True))
        self.assertEqual(s.calls, [(1, BASE)])

    def test_interrupted_query_gives_up_without_escalating(self):
        e = esc.RlimitEscalation(BASE)
        s = FakeSolver({}, {1: SATResult.SAT, 2: SATResult.UNSAT}, interrupted={1})
        self.assertEqual(e.solve_candidates([branch(1), branch(2)], s), (None, {}, True))
        self.assertEqual(s.calls, [(1, BASE), (2, BASE)])
        self.assertEqual(e.level, {})
        self.assertEqual(e.limit_hits, 0)

    def test_limit_needs_a_query_without_timeout(self):
        # Why a limited query runs without a timeout: Z3 says "canceled" for either cause, so only
        # an rlimit alone can be told to have run out (and the branch escalated)
        self.assertEqual(Z3Handler._unknown('canceled', BASE, None, 0.0), SATResult.LIMIT)
        self.assertEqual(Z3Handler._unknown('canceled', BASE, 60000, 0.0), SATResult.UNKNOWN)


class FakeContext:
    def __init__(self):
        self.interrupts = 0
        self.interrupted = threading.Event()

    def interrupt(self):
        self.interrupts += 1
        self.interrupted.set()


class DeadlineInterruptTest(unittest.TestCase):

    def test_no_deadline_does_nothing(self):
        ctx = FakeContext()
        with esc.DeadlineInterrupt(ctx, None) as d:
            time.sleep(0.05)
        self.assertFalse(d.fired)
        self.assertEqual(ctx.interrupts, 0)

    def test_query_ending_before_the_deadline_is_not_interrupted(self):
        ctx = FakeContext()
        with esc.DeadlineInterrupt(ctx, time.perf_counter() + 5) as d:
            pass
        self.assertFalse(d.fired)
        self.assertEqual(ctx.interrupts, 0)

    def test_interrupts_again_while_past_the_deadline(self):
        # A sliced query runs two checks: the second one, started after the first interrupt, is
        # interrupted too
        ctx = FakeContext()
        with esc.DeadlineInterrupt(ctx, time.perf_counter() + 0.05, refire_s=0.05) as d:
            self.assertTrue(ctx.interrupted.wait(5))
            deadline = time.monotonic() + 5
            while ctx.interrupts < 3 and time.monotonic() < deadline:
                time.sleep(0.01)
        self.assertTrue(d.fired)
        self.assertGreaterEqual(ctx.interrupts, 3)
        count = ctx.interrupts
        time.sleep(0.15)
        self.assertEqual(ctx.interrupts, count)  # none after the block

    def test_deadline_already_past(self):
        ctx = FakeContext()
        with esc.DeadlineInterrupt(ctx, time.perf_counter() - 1) as d:
            self.assertTrue(ctx.interrupted.wait(5))
        self.assertTrue(d.fired)

    def test_interrupts_a_z3_check(self):
        # A real check on a real context, which the deadline interrupt ends; the next check on the
        # same context is not affected
        import z3
        ctx = z3.Context()
        ys = [z3.BitVec(f'y{i}', 128, ctx) for i in range(3)]
        s = z3.Solver(ctx=ctx)
        s.add(ys[0] * ys[1] * ys[2] == 0x123456789abcdef123456789abcdef1, *[y > 1 for y in ys])
        start = time.perf_counter()
        with esc.DeadlineInterrupt(ctx, start + 0.2) as d:
            result = s.check()
        if not d.fired:
            self.skipTest(f'the check ended before the deadline ({result})')
        self.assertEqual(result, z3.unknown)
        self.assertLess(time.perf_counter() - start, 10)
        x = z3.Int('x', ctx)
        s2 = z3.Solver(ctx=ctx)
        s2.add(x > 3)
        self.assertEqual(s2.check(), z3.sat)


if __name__ == '__main__':
    unittest.main()
