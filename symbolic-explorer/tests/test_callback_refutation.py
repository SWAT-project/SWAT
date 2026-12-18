"""
Unit tests for the run-time check of the graph's callback assumptions (SAGraph.refuted_by_callbacks):
a callback from library code under a call site the extractor's no-callback model cleared
(noCallback), or into a method its callback RTA dropped (callbacksDroppedByRta), rules out SAFE.

Run from symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_callback_refutation -v
"""

import os
import sys
import unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.BinaryExecutionTree.Tree import Tree
from data.Database import Database
from data.StaticAnalysisGraph.SAGraph import CALLBACKS_OVERFLOWED, SAGraph, jvm_descriptor, method_key
from parse.DataTransferObjects import ConstraintRequest
from tests.test_sa_walk import GraphBuilder

MAIN = 'Main.main([Ljava/lang/String;)V'
APPEND_KEY = f'{MAIN}|12|call:append(Ljava/lang/String;)Ljava/lang/StringBuilder;|0'
PRINT_KEY = f'{MAIN}|13|call:println(Ljava/lang/String;)V|1'


def graph(dropped=None, open_key=False, unkeyed=False) -> SAGraph:
    """main: e0 -> append (noCallback) -> print (may call back) -> x; the last call is unkeyed or
    has an open ordinal if asked."""
    g = GraphBuilder().node('e0').node('append').node('print').node('ctor').node('x', exit=True) \
        .edge('e0', 'append').edge('append', 'print').edge('print', 'ctor').edge('ctor', 'x')
    for n in g.nodes:
        n['metadata'] = 'method: <Main: void main(java.lang.String[])>'
    append, print_, ctor = g.nodes[1], g.nodes[2], g.nodes[3]
    append.update(key=APPEND_KEY, noCallback=True,
                  statement='virtualinvoke $r1.<java.lang.StringBuilder: java.lang.StringBuilder append(java.lang.String)>("x")')
    print_.update(key=PRINT_KEY, statement='virtualinvoke $r2.<java.io.PrintStream: void println(java.lang.String)>("y")')
    ctor.update(statement='specialinvoke $r3.<java.lang.IllegalStateException: void <init>(java.lang.String)>("m")',
                noCallback=True)
    if open_key:
        ctor['key'] = f'{MAIN}|14|call:<init>(Ljava/lang/String;)V|*'
    elif not unkeyed:
        ctor['key'] = f'{MAIN}|14|call:<init>(Ljava/lang/String;)V|0'
    if dropped is not None:
        g.metadata['callbacksDroppedByRta'] = dropped
    return g.load()


class SignatureTest(unittest.TestCase):

    def test_descriptors(self):
        self.assertEqual(jvm_descriptor('int'), 'I')
        self.assertEqual(jvm_descriptor('java.lang.String[][]'), '[[Ljava/lang/String;')
        self.assertEqual(jvm_descriptor('a.B$C'), 'La/B$C;')

    def test_method_keys_as_the_executor_names_them(self):
        self.assertEqual(method_key('<a.Main$Item: java.lang.String toString()>'), 'a/Main$Item.toString()Ljava/lang/String;')
        self.assertEqual(method_key('<Main: void main(java.lang.String[])>'), MAIN)
        self.assertEqual(method_key('<a.B: void <init>(int,long[])>'), 'a/B.<init>(I[J)V')
        self.assertIsNone(method_key('not a signature'))
        self.assertIsNone(method_key(None))


class RefutedByCallbacksTest(unittest.TestCase):

    def test_callback_under_a_cleared_call_site(self):
        g = graph()
        self.assertEqual(g.refuted_by_callbacks({f'Main$Item.toString()Ljava/lang/String; {APPEND_KEY}'}),
                         [f'no-callback model: the library call {APPEND_KEY} called back into '
                          f'Main$Item.toString()Ljava/lang/String;'])
        # A call site the model did not clear may call back
        self.assertEqual(g.refuted_by_callbacks({f'Main$Out.write(I)V {PRINT_KEY}'}), [])
        # Another ordinal is another call
        self.assertEqual(g.refuted_by_callbacks({f'M.m()V {APPEND_KEY[:-1]}1'}), [])

    def test_call_sites_without_an_exact_key(self):
        ctor = f'{MAIN}|20|call:<init>(Ljava/lang/String;)V|3'
        # An open ordinal matches any; no key at all matches the method and call kind on any line
        for g in (graph(open_key=True), graph(unkeyed=True)):
            self.assertEqual(len(g.refuted_by_callbacks({f'Main$E.fillInStackTrace()Ljava/lang/Throwable; {ctor.replace("|20|", "|14|")}'})), 1)
        self.assertEqual(len(graph(unkeyed=True).refuted_by_callbacks({f'Main$E.f()V {ctor}'})), 1)
        self.assertEqual(graph(open_key=True).refuted_by_callbacks({f'Main$E.f()V {ctor}'}), [])
        self.assertEqual(graph(unkeyed=True).refuted_by_callbacks({f'Main$E.f()V Other.m()V|20|call:<init>(Ljava/lang/String;)V|0'}), [])

    def test_callback_into_a_method_the_rta_dropped(self):
        g = graph(dropped=['<Main$Item: java.lang.String toString()>'])
        refuted = g.refuted_by_callbacks({f'Main$Item.toString()Ljava/lang/String; {PRINT_KEY}', 'Main$Other.run()V -'})
        self.assertEqual(refuted, [f'callback RTA: Main$Item.toString()Ljava/lang/String; was called back (from {PRINT_KEY}), '
                                   f'but no object for it was found'])

    def test_unknown_call_site(self):
        # The library frame has no key: only the RTA check applies
        g = graph(dropped=['<Main$Item: java.lang.String toString()>'])
        self.assertEqual(len(g.refuted_by_callbacks({'Main$Item.toString()Ljava/lang/String; -'})), 1)
        self.assertEqual(graph().refuted_by_callbacks({'Main$Item.toString()Ljava/lang/String; -'}), [])

    def test_too_many_callbacks_to_check(self):
        self.assertEqual(len(graph().refuted_by_callbacks({CALLBACKS_OVERFLOWED})), 1)

    def test_a_graph_that_rules_out_nothing(self):
        g = GraphBuilder().node('e0').node('x', exit=True).edge('e0', 'x').load()
        self.assertEqual(g.refuted_by_callbacks({CALLBACKS_OVERFLOWED, f'M.m()V {APPEND_KEY}'}), [])
        self.assertEqual(SAGraph().refuted_by_callbacks({CALLBACKS_OVERFLOWED}), [])


class PlumbingTest(unittest.TestCase):

    def test_the_trace_carries_its_callbacks_to_the_tree(self):
        request = ConstraintRequest(trace=[], inputs=[], ufs=[], symbolicContextLoss=False, symbolicPrecisionLoss=False,
                                    callbacks=['A.m()V -'])
        self.assertEqual(request.callbacks, ['A.m()V -'])
        self.assertEqual(ConstraintRequest(trace=[], inputs=[], ufs=[], symbolicContextLoss=False,
                                           symbolicPrecisionLoss=False).callbacks, [])
        db = Database()
        db.add_trace('ep', 't1', [], [], [], False, False, callbacks=['A.m()V -'])
        db.add_trace('ep', 't2', [], [], [], False, False, callbacks=['B.n()V k', 'A.m()V -'])
        self.assertEqual(db.get_tree('ep').callbacks, {'A.m()V -', 'B.n()V k'})


class SVCompDriverTest(unittest.TestCase):

    def test_only_an_adopted_graph_is_checked(self):
        from driver import SVCompDriver as sv
        tree = Tree(0)
        tree.callbacks.add(f'Main$Item.toString()Ljava/lang/String; {APPEND_KEY}')
        driver = sv.SVCompDriver.__new__(sv.SVCompDriver)
        with mock.patch.object(sv.Database, 'instance', return_value=SimpleNamespace(get_tree=lambda e: tree)):
            driver.sa_graph = SAGraph()  # not adopted
            self.assertEqual(driver.refuting_callbacks(), [])
            driver.sa_graph = graph()
            self.assertEqual(len(driver.refuting_callbacks()), 1)


class TargetDriverVerdictTest(unittest.TestCase):

    def test_a_refuting_callback_rules_out_safe(self):
        from driver import TargetDriver as target
        tree = Tree(0)
        db = SimpleNamespace(get_tree=lambda e: tree, projected_covered=lambda *a: False)
        with mock.patch.object(target.Database, 'instance', return_value=db):
            d = target.TargetDriver(SimpleNamespace(mode='annotation', sa_file=None, sa_path=None, time_limit=0))
            d.exhausted, d.endpoint_id = True, 'ep'
            self.assertEqual(d.final_verdict(), target.Verdict.SAFE)
            d.sa_graph = graph()
            self.assertEqual(d.final_verdict(), target.Verdict.SAFE)
            tree.callbacks.add(f'Main$Item.toString()Ljava/lang/String; {APPEND_KEY}')
            with self.assertLogs(target.logger, 'WARNING') as logs:
                self.assertEqual(d.final_verdict(), target.Verdict.UNKNOWN)
            self.assertTrue(any('refuted the static pre-analysis' in line for line in logs.output))


if __name__ == '__main__':
    unittest.main()
