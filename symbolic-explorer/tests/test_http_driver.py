"""
Unit tests for HTTPDriver on requests that never reach the endpoint: such a request (e.g. a 404 for
an empty path segment) leaves the branch it was solved for uncovered, so it rules out SAFE; and a
path segment string is solved for values that can reach the endpoint.

Needs the explorer's dependencies, so run it with the harness venv, from symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_http_driver -v
"""

import os
import sys
import unittest
from types import SimpleNamespace
from unittest import mock

import z3

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.BinaryExecutionTree.Tree import Tree
from driver import HTTPDriver as http


class HTTPDriverTest(unittest.TestCase):

    def setUp(self):
        self.tree = Tree(0)
        self.witness = None
        db = SimpleNamespace(get_tree=lambda endpoint_id: self.tree,
                             get_witness_data=lambda endpoint_id: self.witness)
        patcher = mock.patch.object(http.Database, 'instance', return_value=db)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.driver = http.HTTPDriver.__new__(http.HTTPDriver)
        self.driver.args = SimpleNamespace(stop_on_violation=False)
        self.driver.state = http.State()
        self.driver.endpoint_id = '0'
        self.driver.last_trace_id = None
        self.driver.stats = {'server_errors': 0, 'no_trace': 0}
        self.driver.sa_graph = http.SAGraph()
        self.driver.url_template = '/api/pat/<string_18>/<int_3>?q=<string_19>'
        self.driver.parsed_url_vars = self.driver._parse_url_template()

    def test_path_segments_and_query_parameters(self):
        self.assertEqual(self.driver.path_segment_inputs(), ['java/lang/String_18'])

    def test_request_without_a_trace_rules_out_safe(self):
        self.assertEqual(self.driver.determine_next_step(http.ExecutionStatus.SUCCESS, {'status_code': 404}),
                         http.Action.SYMBOLICNEXT)
        self.assertEqual(self.driver.stats['no_trace'], 1)
        self.driver.state.verdict = http.Verdict.SAFE  # the search ran out of branches
        self.assertEqual(self.driver.final_verdict(), http.Verdict.UNKNOWN)

    def test_request_with_a_trace_keeps_safe(self):
        self.witness = {'trace_id': 't1', 'violation': None}
        self.driver.determine_next_step(http.ExecutionStatus.SUCCESS, {'status_code': 200})
        self.assertEqual(self.driver.stats['no_trace'], 0)
        self.driver.state.verdict = http.Verdict.SAFE
        self.assertEqual(self.driver.final_verdict(), http.Verdict.SAFE)

    def test_a_callback_the_graph_ruled_out_rules_out_safe(self):
        from tests.test_callback_refutation import APPEND_KEY, graph
        self.witness = {'trace_id': 't1', 'violation': None}
        self.driver.determine_next_step(http.ExecutionStatus.SUCCESS, {'status_code': 200})
        self.driver.state.verdict = http.Verdict.SAFE
        self.driver.sa_graph = graph()
        self.tree.callbacks.add(f'Main$Item.toString()Ljava/lang/String; {APPEND_KEY}')
        with self.assertLogs(http.logger, 'WARNING'):
            self.assertEqual(self.driver.final_verdict(), http.Verdict.UNKNOWN)

    def test_path_segment_domain(self):
        for value, outside in (('', True), ('.', True), ('..', True), ('a/b', True), ('...', False), ('a b', False)):
            with self.subTest(value=value):
                sol = {'java/lang/String_18': {'encoded_value': value}}
                self.assertEqual(self.driver.outside_path_segment_domain(sol), outside)
        # a query parameter may be anything
        self.assertFalse(self.driver.outside_path_segment_domain({'java/lang/String_19': {'encoded_value': ''}}))

    def test_path_segment_domain_constraints(self):
        branch = SimpleNamespace(inputs=[SimpleNamespace(name='java/lang/String_18'),
                                         SimpleNamespace(name='java/lang/String_19')])
        exprs = self.driver.path_segment_domain(branch)
        ctx = exprs[0].ctx
        s = z3.String('java/lang/String_18', ctx=ctx)
        for value, sat in (('', z3.unsat), ('..', z3.unsat), ('a/b', z3.unsat), ('ab', z3.sat)):
            with self.subTest(value=value):
                solver = z3.Solver(ctx=ctx)
                solver.add(*exprs, s == z3.StringVal(value, ctx=ctx))
                self.assertEqual(solver.check(), sat)


if __name__ == '__main__':
    unittest.main()
