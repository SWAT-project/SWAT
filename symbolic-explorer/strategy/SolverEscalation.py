"""
Solver resource limits per branch, and a wall-clock deadline for Z3 queries.

RlimitEscalation: with a base rlimit, every branch's first query gets that many Z3 resource units.
A branch that runs out (LIMIT) is skipped for now and retried with RLIMIT_GROWTH times the limit
once every cheaper query has been tried, up to MAX_RLIMIT. The limit only lets cheap queries go
first: a branch that runs out even at MAX_RLIMIT, or that the solver cannot decide, is given up on,
which rules out SAFE.

This is the loop of SVCompDriver.solve_candidates, without the resource budget, the divergence
retries and prefer_small, which the caller's `solve` and `stop` take over. TargetDriver uses it;
SVCompDriver keeps its own copy until it is moved here with a harness run of its own.

DeadlineInterrupt: interrupts Z3 queries on a context once a deadline has passed. A query can run
more than one check (a sliced query: the full query first, then the sliced one; see
StrategyService.solve_branch), so it interrupts again every REFIRE_S while the query is still
running past the deadline, as ResourceBudget does for "a check started since".
"""
from __future__ import annotations

import threading
import time
from typing import Any, Callable

from solver.SolverHandler import SATResult

import log
logger = log.get_logger()

# As in SVCompDriver: each time a branch's query runs out of its resource limit, the limit for that
# branch grows by this factor, up to MAX_RLIMIT (the largest value Z3 accepts).
RLIMIT_GROWTH = 5
MAX_RLIMIT = 2**32 - 1
# How often DeadlineInterrupt interrupts again while a query runs past the deadline (seconds)
REFIRE_S = 1.0

# solve(branch, rlimit) -> (result, solution, interrupted)
Solve = Callable[[Any, 'int | None'], 'tuple[SATResult, dict, bool]']


class RlimitEscalation:
    """Per-branch resource limits that grow each time a branch's query runs out of its limit."""

    def __init__(self, base: int | None):
        self.base = base or None  # None (or 0): unlimited, every query once
        self.level: dict[int, int] = {}  # how often each branch (by gid) ran out of its limit
        self.limit_hits = 0  # queries that ran out of their resource limit

    def limit_for(self, branch) -> int | None:
        """The resource limit for the next query of this branch: the base limit, grown by
        RLIMIT_GROWTH for each time the branch already ran out of it (None: unlimited)."""
        if not self.base:
            return None
        return min(self.base * RLIMIT_GROWTH ** self.level.get(branch.gid, 0), MAX_RLIMIT)

    def solve_candidates(self, candidates: list, solve: Solve,
                         stop: Callable[[], bool] = lambda: False) -> tuple[Any, dict, bool]:
        """Solves the candidate branches until one is SAT.

        Returns the branch and its solution, or (None, {}, gave_up) if none is SAT, where gave_up
        says whether the solver failed to decide some branch, so that no SAFE verdict may follow.
        `stop` is checked before each query; once it is true, the result is (None, {}, True).

        Branches are taken in order of how often they ran out already (a stable sort, so the
        caller's order otherwise), choice branches after the program's own branches of the same
        level. After a full pass the ones that ran out are tried again with their grown limit; a
        retry pass left with a single branch solves it without a limit, as escalating it step by
        step would only redo the same work. An interrupted query is given up on, not escalated.
        """
        gave_up = False
        pending = sorted(candidates, key=lambda b: (self.level.get(b.gid, 0), bool(getattr(b, 'choice', False))))
        retry = False
        while pending:
            limited = []
            alone = retry and len(pending) == 1
            for branch in pending:
                if stop():
                    return None, {}, True
                rlimit = None if alone else self.limit_for(branch)
                sat, sol, interrupted = solve(branch, rlimit)
                if interrupted:
                    logger.info(f'[SYMBOLIC EXPLORATION] Query for branch {branch.id} was interrupted, giving up on it')
                    gave_up = True
                    continue
                if sat == SATResult.SAT:
                    return branch, sol, gave_up
                if sat == SATResult.LIMIT:
                    self.limit_hits += 1
                    if rlimit is None or rlimit >= MAX_RLIMIT:
                        logger.info(f'[SYMBOLIC EXPLORATION] Branch {branch.id} exceeds even the largest resource limit, giving up on it')
                        gave_up = True
                        continue
                    self.level[branch.gid] = self.level.get(branch.gid, 0) + 1
                    logger.info(f'[SYMBOLIC EXPLORATION] Branch {branch.id} ran out of resource limit {rlimit}, '
                                f'retrying later with {self.limit_for(branch)}')
                    limited.append(branch)
                elif sat == SATResult.UNKNOWN:
                    logger.info(f'[SYMBOLIC EXPLORATION] Solver could not decide branch {branch.id}')
                    gave_up = True
                elif sat != SATResult.UNSAT:
                    # Anything else is no decision either
                    logger.info(f'[SYMBOLIC EXPLORATION] No decision ({sat}) for branch {branch.id}')
                    gave_up = True
                else:
                    logger.debug(f'[SYMBOLIC EXPLORATION] No solution ({sat}) found for branch {branch.id}')
            pending = limited
            retry = True
        return None, {}, gave_up


class DeadlineInterrupt:
    """Context manager: interrupts `context` (a z3.Context, or anything with interrupt()) once
    time.perf_counter() passes `deadline`, and again every `refire_s` until the block ends.
    `fired` tells afterwards whether it interrupted. Without a deadline it does nothing.

    Read `fired` before the query's result: an interrupted check with an rlimit and no timeout
    can look like LIMIT (or UNKNOWN), which must not be escalated or taken for a decision."""

    def __init__(self, context, deadline: float | None, refire_s: float | None = None):
        self.context = context
        self.deadline = deadline
        self.refire_s = REFIRE_S if refire_s is None else refire_s
        self.fired = False
        self._done = threading.Event()
        self._thread: threading.Thread | None = None

    def __enter__(self) -> 'DeadlineInterrupt':
        if self.deadline is not None:
            self._thread = threading.Thread(target=self._run, name='solver-deadline', daemon=True)
            self._thread.start()
        return self

    def __exit__(self, *exc) -> None:
        self._done.set()
        if self._thread is not None:
            self._thread.join()

    def _run(self) -> None:
        delay = max(0.0, self.deadline - time.perf_counter())
        while not self._done.wait(delay):
            self.fired = True
            try:
                self.context.interrupt()
            except Exception as e:  # an interrupt that fails leaves the query to its own limits
                logger.warning(f'[SOLVER] Could not interrupt the query at the deadline: {e}')
            delay = self.refire_s
