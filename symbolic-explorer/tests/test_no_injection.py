"""
Unit tests for the no-injection property (svcomp/Sinks.py): only the sink oracle's line is a
violation, the program's own AssertionError ends its path like any uncaught exception, the property
implies the default sink list and no pre-check, and the static pre-analysis prunes towards the
graph's sinkPointIds, with callbacksReachingSink (not callbacksReachingAssert) as its callback flag.

It imports the driver, which needs the explorer's dependencies; run it with the harness venv, from
symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_no_injection -v
"""
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.StaticAnalysisGraph.SAGraph import SAGraph, is_interesting
from driver import SVCompDriver as svcomp
from svcomp import Sinks
from svcomp.PropertyPreCheck import PropertyPreCheck
from svcomp.StaticPreAnalysis import SA_TARGETS, StaticPreAnalysis
from tests.test_sinks import LINE, UNCAUGHT

PROGRAM_ASSERT = 'Exception in thread "main" java.lang.AssertionError: boom'
UNCAUGHT_CHECKED = '[SWAT] Uncaught top-level checked exception in symbolic execution'


class NoInjectionOptionsTest(unittest.TestCase):

    def test_the_property_implies_the_default_list(self):
        self.assertEqual(Sinks.spec(SimpleNamespace(property='no-injection.prp')), 'default')
        self.assertEqual(Sinks.spec(SimpleNamespace(property='no-injection.prp', sinks=None)), 'default')
        self.assertEqual(Sinks.spec(SimpleNamespace(property='no-injection.prp', sinks='x.txt')), os.path.abspath('x.txt'))
        self.assertIsNone(Sinks.spec(SimpleNamespace(property='valid-assert.prp', sinks=None)))
        self.assertEqual(Sinks.jvm_defines(SimpleNamespace(property='no-injection.prp')), ['-Dsinks=default'])
        self.assertEqual(Sinks.extractor_args(SimpleNamespace(property='no-injection.prp')), ['--sinks', 'default'])

    def test_no_precheck(self):
        args = SimpleNamespace(no_property_precheck=False, property='no-injection.prp', sinks=None)
        check = PropertyPreCheck(args, 'no-injection.prp')
        self.assertFalse(check.enabled)
        self.assertEqual(check.reason, 'sink checks are on')

    def test_target_selection(self):
        self.assertEqual(SA_TARGETS['no-injection.prp'], 'sinkPointIds')
        args = SimpleNamespace(property='no-injection.prp', sa_file=None, sa_path='/cfg', sa_jar=None, target=None,
                               logdir='/tmp', classpath=['/cp'])
        sa = StaticPreAnalysis(args)
        self.assertEqual(sa.targets, 'sinkPointIds')
        self.assertTrue(sa.property_supported)
        self.assertTrue(sa.enabled)
        self.assertEqual(StaticPreAnalysis(SimpleNamespace(**{**vars(args), 'property': 'valid-assert.prp'})).targets,
                         'assertionPointIds')
        self.assertFalse(StaticPreAnalysis(SimpleNamespace(**{**vars(args), 'property': 'no-deadlock.prp'})).property_supported)

    def test_the_harness_runs_the_pre_analysis_under_no_injection(self):
        sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..', '..', 'targets', 'sv-comp', 'scripts'))
        try:
            from lib.command_gen import generate_command
            from lib.dtypes import ExpectedVerdict, VerificationCategory
        except ImportError as e:  # the harness' own dependencies
            self.skipTest(f'harness modules not importable: {e}')
        finally:
            sys.path.pop(0)
        with tempfile.TemporaryDirectory() as d:
            os.makedirs(os.path.join(d, 'task'))
            task = {'category': VerificationCategory('no-injection.prp'), 'verdict': ExpectedVerdict.SAFE,
                    'file_path': Path(d) / 'task.yml', 'input_files': ['task/'],
                    'command': None, 'result': None, 'benchmark_root': Path(d),
                    'user_facts': False, 'sinks': None}
            cmd = generate_command(task, Path(d) / 'logs', port=20700)
        self.assertIn('--sa-path', cmd)
        self.assertEqual(cmd[cmd.index('-prp') + 1], 'no-injection.prp')


class NoInjectionVerdictTest(unittest.TestCase):

    def setUp(self):
        self.tree = SimpleNamespace(execution_errors=[], symbolic_vars={'I_0'}, uncaught_exceptions=0,
                                    symbolic_context_loss=False)
        self.abnormal = 0
        db = SimpleNamespace(
            record_execution_error=lambda endpoint_id, kind, message: self.tree.execution_errors.append({'kind': kind}),
            record_uncaught_exception=lambda endpoint_id: setattr(self.tree, 'uncaught_exceptions', self.tree.uncaught_exceptions + 1),
            mark_last_leaf_abnormal=lambda endpoint_id: setattr(self, 'abnormal', self.abnormal + 1),
            get_tree=lambda endpoint_id: self.tree,
            get_execution_errors=lambda endpoint_id, kind: [],
            count_symbolic_vars=lambda endpoint_id: len(self.tree.symbolic_vars),
            get_witness_data=lambda endpoint_id: None,
            is_stack_overflow_trace=lambda endpoint_id, trace_id: False)
        patcher = mock.patch.object(svcomp.Database, 'instance', return_value=db)
        patcher.start()
        self.addCleanup(patcher.stop)
        self.driver = svcomp.SVCompDriver.__new__(svcomp.SVCompDriver)
        self.driver.state = svcomp.State()
        self.driver.verification_category = svcomp.VerificationCategory('no-injection.prp')
        self.driver.args = SimpleNamespace(property='no-injection.prp', sinks=None)

    def step(self, output):
        return self.driver.determine_next_step(svcomp.ExecutionStatus.SUCCESS, output)

    def test_a_sink_violation_is_a_violation(self):
        self.assertEqual(self.step(['before', LINE, 'caught it']), svcomp.Action.REPORTVERDICT)
        self.assertEqual(self.driver.state.verdict, svcomp.Verdict.VIOLATION)
        self.assertTrue(self.driver.is_violation_line(LINE))
        self.assertTrue(self.driver.is_violation_line(UNCAUGHT))

    def test_the_programs_own_assert_is_no_violation_but_ends_its_path(self):
        self.assertEqual(self.step([PROGRAM_ASSERT, UNCAUGHT_CHECKED]), svcomp.Action.SYMBOLICNEXT)
        self.assertNotEqual(self.driver.state.verdict, svcomp.Verdict.VIOLATION)
        self.assertFalse(self.driver.is_violation_line(PROGRAM_ASSERT))
        # Recorded, so that there is no SAFE, and the path ended abnormally (dfs, Relevance)
        self.assertEqual(self.tree.uncaught_exceptions, 1)
        self.assertEqual(self.abnormal, 1)

    def test_swat_internal_errors_stay_internal(self):
        self.step(['java.lang.AssertionError: [SWAT] broken'])
        self.assertEqual(self.driver.state.verdict, svcomp.Verdict.UNKNOWN)

    def test_valid_assert_still_counts_the_programs_assert(self):
        self.driver.verification_category = svcomp.VerificationCategory.VALID_ASSERT_PRP
        self.driver.args = SimpleNamespace(property='valid-assert.prp', sinks='default')
        self.step([PROGRAM_ASSERT, UNCAUGHT_CHECKED])
        self.assertEqual(self.driver.state.verdict, svcomp.Verdict.VIOLATION)


def graph_file(d, metadata):
    """main: e0 -> b: FALSE -> s (sink call) -> x, TRUE -> a (the program's assert) -> x."""
    nodes = [{'id': i, 'statement': i, 'stmtType': 'X', 'lineNumber': -1} for i in ('e0', 'b', 's', 'a', 'x')]
    edges = [{'source': 'e0', 'target': 'b', 'type': 'NORMAL'},
             {'source': 'b', 'target': 's', 'type': 'FALSE_BRANCH'},
             {'source': 'b', 'target': 'a', 'type': 'TRUE_BRANCH'},
             {'source': 's', 'target': 'x', 'type': 'NORMAL'},
             {'source': 'a', 'target': 'x', 'type': 'NORMAL'}]
    path = os.path.join(d, 'g.json')
    with open(path, 'w') as f:
        json.dump({'nodes': nodes, 'edges': edges, 'entryNodeId': 'e0', 'exitNodeIds': ['x'],
                   'metadata': {'assertionPointIds': ['s', 'a'], 'sinkPointIds': ['s'], 'sinks': {},
                                'unlistedSinkOverrides': [], **metadata}}, f)
    return path


class SinkPointIdsGraphTest(unittest.TestCase):

    def load(self, targets, **metadata):
        with tempfile.TemporaryDirectory() as d:
            g = SAGraph()
            g.load_json_graph(graph_file(d, metadata), targets, slicing=False)
            return g

    def test_only_the_sink_points_are_targets(self):
        g = self.load('sinkPointIds')
        self.assertTrue(g.nodes['s'].isTarget)
        self.assertFalse(g.nodes['a'].isTarget)
        self.assertTrue(is_interesting(g.nodes['s'], None))
        self.assertFalse(is_interesting(g.nodes['a'], None))
        g = self.load('assertionPointIds')
        self.assertTrue(g.nodes['a'].isTarget)

    def test_a_graph_without_sink_points_cannot_be_used(self):
        with tempfile.TemporaryDirectory() as d:
            path = graph_file(d, {})
            with open(path) as f:
                data = json.load(f)
            del data['metadata']['sinkPointIds']
            with open(path, 'w') as f:
                json.dump(data, f)
            with self.assertRaises(KeyError):
                SAGraph().load_json_graph(path, 'sinkPointIds', slicing=False)

    def test_the_callback_flag_of_each_target_list(self):
        # A callback reaching an assert keeps main's exit interesting under valid-assert only
        g = self.load('sinkPointIds', callbacksReachingAssert=['<H: void run()>'])
        self.assertFalse(g.entry_node.graph_index.callbacks_reach_assert)
        self.assertFalse(is_interesting(g.nodes['a'], None))
        g = self.load('assertionPointIds', callbacksReachingAssert=['<H: void run()>'])
        self.assertTrue(g.entry_node.graph_index.callbacks_reach_assert)
        g = self.load('sinkPointIds', callbacksReachingSink=['<H: void run()>'])
        self.assertTrue(g.entry_node.graph_index.callbacks_reach_assert)
        self.assertTrue(is_interesting(g.nodes['a'], None))
        # A method reference to a sink is such a callback, for either list
        for targets in ('sinkPointIds', 'assertionPointIds'):
            g = self.load(targets, sinkMethodRefs=['Main.main -> java/io/File.<init>(Ljava/lang/String;)V'])
            self.assertTrue(g.entry_node.graph_index.callbacks_reach_assert, targets)
        g = self.load('runtimeExceptionPointIds', runtimeExceptionPointIds=[], callbacksReachingSink=['x'])
        self.assertFalse(g.entry_node.graph_index.callbacks_reach_assert)


if __name__ == '__main__':
    unittest.main()
