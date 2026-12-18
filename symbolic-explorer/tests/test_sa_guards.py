"""
Unit tests for when the static pre-analysis may prune at all: only under valid-assert, and only for
programs that run no application code outside main's call tree (other threads, shutdown hooks,
uncaught-exception handlers).

Run from symbolic-explorer/:
    python3 -m unittest tests.test_sa_guards -v
"""

import os
import sys
import tempfile
import unittest
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.StaticAnalysisGraph.SAGraph import is_interesting
from svcomp.StaticPreAnalysis import StaticPreAnalysis, SAStatus
from tests.test_sa_walk import GraphBuilder, branch_node, candidates, keyed, leaf

HOOK = "virtualinvoke $r1.<java.lang.Runtime: void addShutdownHook(java.lang.Thread)>($r2)"


def hook_graph(hook_statement=HOOK, expanded=False, callbacks=True):
    """
    main: hk (a library call); if (x > 5) flag = 1; return  -- the shutdown hook asserts flag != 1.
    The extractor marks the library call an assertion point, as a callback reaches an assert.

        e0 -> hk -> b: FALSE -> s (flag = 1) -> x (exit), TRUE -> x
    With `expanded`, hk is an application method the graph calls into instead (callee k0 -> kx).
    """
    g = (GraphBuilder().node('e0').node('hk', assertion=callbacks).nodes_('r', 'b', 's').node('x', exit=True)
         .edge('e0', 'hk').edge('r', 'b').branch('b', 's', 'x').edge('s', 'x'))
    g.nodes[1]['statement'] = hook_statement
    if expanded:
        g.node('k0').node('kx', exit=True).edge('k0', 'kx').call('hk', 'k0', 'r', ['kx'])
    else:
        g.edge('hk', 'r')
    if callbacks:
        g.metadata['callbacksReachingAssert'] = ['<H: void run()>']
    return g


class AfterMainTest(unittest.TestCase):

    def test_leaving_main_is_interesting_when_a_callback_reaches_an_assert(self):
        # Both sides of b only lead to main's exit; the hook runs after it.
        n = hook_graph().load().nodes
        self.assertTrue(is_interesting(n['b'].next_fallthrough, None))
        self.assertTrue(is_interesting(n['b'].next_branched, None))

    def test_leaving_main_is_not_interesting_without_such_a_callback(self):
        n = hook_graph(callbacks=False).load().nodes
        self.assertFalse(is_interesting(n['b'].next_fallthrough, None))
        self.assertFalse(is_interesting(n['b'].next_branched, None))


class OpenEntryTest(unittest.TestCase):
    """An entry with a caller the graph does not show (TargetDriver's PARAMETER window): the caller
    may still decide the property once the entry returns or throws."""

    def graph(self, open_entry):
        # drive: if (x > 10) return 42; else return 0;  -- the caller asserts the result != 42
        return (GraphBuilder().node('e0').node('b').node('r42', exit=True).node('r0', exit=True)
                .edge('e0', 'b').branch('b', 'r0', 'r42').load(open_entry=open_entry).nodes)

    def test_leaving_an_open_entry_is_interesting(self):
        n = self.graph(True)
        self.assertTrue(is_interesting(n['b'].next_fallthrough, None))
        self.assertTrue(is_interesting(n['b'].next_branched, None))

    def test_dfs_keeps_the_other_side_of_an_open_entry(self):
        # One run took x <= 10 (returned 0): x > 10 (return 42) is still a candidate
        for open_entry, expected in ((True, {'b'}), (False, set())):
            g = (GraphBuilder().node('e0').node('b').node('r42', exit=True).node('r0', exit=True)
                 .edge('e0', 'b').branch('b', 'r0', 'r42').load(open_entry=open_entry))
            self.assertEqual(candidates(branch_node('b', skipped=leaf(), key='b'), keyed(g)), expected, open_entry)

    def test_leaving_main_is_not(self):
        n = self.graph(False)
        self.assertFalse(is_interesting(n['b'].next_fallthrough, None))
        self.assertFalse(is_interesting(n['b'].next_branched, None))

    def test_an_exception_leaving_an_open_entry_is_interesting(self):
        g = (GraphBuilder().node('e0').node('b').node('x').node('u', chain=['java.lang.IllegalStateException'])
             .node('spin').edge('e0', 'b').branch('b', 'spin', 'x').edge('x', 'u', 'THROW').edge('spin', 'spin'))
        self.assertTrue(is_interesting(g.load(open_entry=True).nodes['x'], None))
        self.assertFalse(is_interesting(g.load(open_entry=False).nodes['x'], None))
        # A side that never leaves the entry stays uninteresting
        self.assertFalse(is_interesting(g.load(open_entry=True).nodes['spin'], None))


class AsyncEntryTest(unittest.TestCase):

    def sites(self, statement, expanded=False):
        return hook_graph(statement, expanded).load().async_entry_sites()

    def test_library_calls_that_run_code_elsewhere(self):
        for statement in [
            HOOK,
            "virtualinvoke $r1.<java.lang.Thread: void start()>()",
            "virtualinvoke $r1.<Main$Worker: void start()>()",  # a Thread subclass
            "interfaceinvoke $r1.<java.lang.Thread$Builder: java.lang.Thread start(java.lang.Runnable)>($r2)",
            "staticinvoke <java.lang.Thread: void setDefaultUncaughtExceptionHandler(java.lang.Thread$UncaughtExceptionHandler)>($r1)",
            "interfaceinvoke $r1.<java.util.concurrent.ExecutorService: java.util.concurrent.Future submit(java.lang.Runnable)>($r2)",
            "staticinvoke <java.util.concurrent.CompletableFuture: java.util.concurrent.CompletableFuture runAsync(java.lang.Runnable)>($r1)",
            "virtualinvoke $r1.<java.util.Timer: void schedule(java.util.TimerTask,long)>($r2, 1L)",
        ]:
            self.assertEqual(len(self.sites(statement)), 1, statement)

    def test_other_calls(self):
        for statement in [
            "virtualinvoke $r1.<java.util.regex.Matcher: int start()>()",
            "virtualinvoke $r1.<java.lang.Thread: void join()>()",
            "virtualinvoke $r1.<java.io.PrintStream: void println(java.lang.String)>($r2)",
            "$r1 = new java.lang.Thread",
        ]:
            self.assertEqual(self.sites(statement), [], statement)

    def test_application_methods_of_the_same_name_do_not_count(self):
        self.assertEqual(self.sites("virtualinvoke $r1.<Main$Task: void execute()>()", expanded=True), [])

    def test_library_classes_of_the_classpath_that_run_code_elsewhere(self):
        # With the executor's instrumentation scope, such a class is a library leaf: the extractor
        # lists it in libraryAsyncEntries (cfg-extraction ApplicationScope)
        g = hook_graph(statement_ok())
        self.assertEqual(g.load().async_entry_sites(), [])
        g.metadata['libraryAsyncEntries'] = ['com.google.Pool']
        self.assertEqual(g.load().async_entry_sites(), ['library class: com.google.Pool'])


class PropertyGuardTest(unittest.TestCase):

    def run_sa(self, prop, graph=None):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, 'graph.json')
            (graph or hook_graph(statement_ok())).save(path)
            args = SimpleNamespace(sa_file=path, sa_path=None, property=prop, parallel_sa=False,
                                   logdir=d, target='Main')
            sa = StaticPreAnalysis(args)
            sa.start()
            sa.wait()
            return sa, sa.take_graph()

    def test_valid_assert_loads_the_graph(self):
        sa, graph = self.run_sa('valid-assert.prp')
        self.assertEqual(sa.status, SAStatus.LOADED)
        self.assertIsNotNone(graph)

    def test_no_runtime_exception_uses_its_own_target_points(self):
        g = hook_graph(statement_ok())
        assertion = g.asserts[0]
        site = next(n['id'] for n in g.nodes if n['id'] != assertion)
        g.metadata['runtimeExceptionPointIds'] = [site]
        sa, graph = self.run_sa('no-runtime-exception.prp', g)
        self.assertEqual(sa.status, SAStatus.LOADED)
        self.assertTrue(graph.nodes[site].isTarget)
        self.assertFalse(graph.nodes[assertion].isTarget)

    def test_no_runtime_exception_needs_a_graph_with_its_target_points(self):
        sa, graph = self.run_sa('no-runtime-exception.prp')  # an older extractor's graph
        self.assertEqual(sa.status, SAStatus.FAILED)
        self.assertIsNone(graph)

    def test_other_properties_load_nothing(self):
        for prop in ['no-deadlock.prp', None]:
            sa, graph = self.run_sa(prop)
            self.assertEqual(sa.status, SAStatus.DISABLED, prop)
            self.assertIsNone(graph)
            self.assertFalse(sa.stats(None)['enabled'])
            self.assertTrue(sa.stats(None)['requested'])

    def test_graph_with_code_outside_mains_call_tree_is_not_used(self):
        sa, graph = self.run_sa('valid-assert.prp', hook_graph())
        self.assertEqual(sa.status, SAStatus.REJECTED)
        self.assertIsNone(graph)
        self.assertIn('addShutdownHook', sa.stats(None)['rejected_reason'])

    def test_graph_with_library_async_entries_is_not_used(self):
        g = hook_graph(statement_ok())
        g.metadata['libraryAsyncEntries'] = ['com.google.Pool']
        sa, graph = self.run_sa('valid-assert.prp', g)
        self.assertEqual(sa.status, SAStatus.REJECTED)
        self.assertIsNone(graph)
        self.assertIn('com.google.Pool', sa.stats(None)['rejected_reason'])


def statement_ok():
    return "virtualinvoke $r1.<java.io.PrintStream: void println(java.lang.String)>($r2)"


if __name__ == '__main__':
    unittest.main()
