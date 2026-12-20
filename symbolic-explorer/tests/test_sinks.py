"""
Unit tests for sink checks (--sinks, svcomp/Sinks.py): the oracle's line is a violation under
valid-assert (also when the program caught the error), SWAT's own errors stay internal, the
property pre-check is off, SAFE needs a graph built with sinks that finds no unlisted owner, and
class preparation appends the oracle.

It imports the driver, which needs the explorer's dependencies; run it with the harness venv, from
symbolic-explorer/:
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_sinks -v
The preparation test needs the agent jar (./gradlew :symbolic-executor:copyJar).
"""
import os
import shutil
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from driver import SVCompDriver as svcomp
from svcomp import Sinks
from svcomp.ClassPreparation import ClassPreparation
from svcomp.PropertyPreCheck import PropertyPreCheck

SWAT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
AGENT = os.path.join(SWAT, 'symbolic-executor', 'lib', 'symbolic-executor.jar')
CONFIG = os.path.join(SWAT, 'targets', 'sv-comp', 'sv-comp.cfg')

LINE = 'SWAT sink violation: path at java/io/File.<init>(Ljava/lang/String;)V in Main.main line 7: /srv/../PWN'
UNCAUGHT = 'Exception in thread "main" java.lang.AssertionError: ' + LINE


class SinksOptionTest(unittest.TestCase):
    """In sv-comp mode --sinks goes only with valid-assert and no-injection: under another property
    (no-runtime-exception) a failed check's AssertionError would end its path unseen, before the
    violation behind it."""

    def check_args(self, *argv):
        import io
        import logging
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
        with mock.patch('sys.stderr', new_callable=io.StringIO) as err:
            try:
                SymbolicExplorer.check_args(parser, args)
            except SystemExit as e:
                return e.code, err.getvalue()
        return None, err.getvalue()

    def test_sinks_with_other_properties_are_rejected(self):
        for prp in ('no-runtime-exception.prp', 'no-deadlock.prp'):
            code, err = self.check_args('-m', 'sv-comp', '-prp', prp, '--sinks', 'default')
            self.assertEqual(code, 2, prp)
            self.assertIn('--sinks needs the property', err)
        code, _ = self.check_args('-m', 'sv-comp', '--sinks', 'default')
        self.assertEqual(code, 2)

    def test_sinks_with_assertion_properties_are_accepted(self):
        for prp in ('valid-assert.prp', 'no-injection.prp'):
            self.assertEqual(self.check_args('-m', 'sv-comp', '-prp', prp, '--sinks', 'default'), (None, ''))
        self.assertEqual(self.check_args('-m', 'sv-comp', '-prp', 'no-injection.prp'), (None, ''))
        self.assertEqual(self.check_args('-m', 'sv-comp', '-prp', 'no-runtime-exception.prp'), (None, ''))
        # Annotation and args mode: the property is the run's marker or AssertionError
        self.assertEqual(self.check_args('-m', 'annotation', '--sinks', 'default'), (None, ''))


class SinksModuleTest(unittest.TestCase):

    def test_spec(self):
        self.assertIsNone(Sinks.spec(SimpleNamespace()))
        self.assertEqual(Sinks.spec(SimpleNamespace(sinks='default')), 'default')
        self.assertEqual(Sinks.spec(SimpleNamespace(sinks='x.txt')), os.path.abspath('x.txt'))
        self.assertEqual(Sinks.jvm_defines(SimpleNamespace(sinks='default')), ['-Dsinks=default'])
        self.assertEqual(Sinks.extractor_args(SimpleNamespace(sinks='default')), ['--sinks', 'default'])
        self.assertEqual(Sinks.jvm_defines(SimpleNamespace(sinks=None)), [])

    def test_violation_lines(self):
        self.assertTrue(Sinks.is_violation_line(LINE))
        self.assertTrue(Sinks.is_violation_line(UNCAUGHT))
        self.assertFalse(Sinks.is_violation_line('echo: the SWAT sink violation check passed'))
        self.assertFalse(Sinks.is_violation_line('java.lang.AssertionError: [SWAT] internal'))

    def test_safe_refusal(self):
        graph = lambda metadata: SimpleNamespace(json_graph={'metadata': metadata})
        self.assertIn('no static pre-analysis graph', Sinks.safe_refusal(None))
        self.assertIn('without sinks', Sinks.safe_refusal(graph({'assertionPointIds': []})))
        self.assertIn('unlisted owner', Sinks.safe_refusal(graph({'sinks': {}, 'unlistedSinkOverrides': ['a -> b']})))
        self.assertIsNone(Sinks.safe_refusal(graph({'sinks': {}, 'unlistedSinkOverrides': []})))
        # A class preparation failed on is in the graph without its checks
        self.assertIsNone(Sinks.safe_refusal(graph({'sinks': {}, 'unlistedSinkOverrides': []}), []))
        self.assertIn('class preparation failed', Sinks.safe_refusal(
            graph({'sinks': {}, 'unlistedSinkOverrides': []}), ['pkg/Big: org.objectweb.asm.MethodTooLargeException']))

    def test_precheck_is_off_with_sinks(self):
        check = PropertyPreCheck(SimpleNamespace(no_property_precheck=False, sinks='default'), 'valid-assert.prp')
        self.assertFalse(check.enabled)
        self.assertFalse(check.run())
        self.assertEqual(check.stats()['status'], 'disabled')
        self.assertTrue(PropertyPreCheck(SimpleNamespace(no_property_precheck=False), 'valid-assert.prp').enabled)


class SinkVerdictTest(unittest.TestCase):

    def setUp(self):
        self.tree = SimpleNamespace(execution_errors=[], symbolic_vars={'I_0'}, uncaught_exceptions=0,
                                    symbolic_context_loss=False)
        db = SimpleNamespace(
            record_execution_error=lambda endpoint_id, kind, message: self.tree.execution_errors.append({'kind': kind}),
            record_uncaught_exception=lambda endpoint_id: None,
            mark_last_leaf_abnormal=lambda endpoint_id: None,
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
        self.driver.verification_category = svcomp.VerificationCategory.VALID_ASSERT_PRP

    def step(self, output, sinks='default'):
        self.driver.args = SimpleNamespace(sinks=sinks)
        return self.driver.determine_next_step(svcomp.ExecutionStatus.SUCCESS, output)

    def test_a_caught_sink_violation_is_a_violation(self):
        self.assertEqual(self.step(['before', LINE, 'caught it']), svcomp.Action.REPORTVERDICT)
        self.assertEqual(self.driver.state.verdict, svcomp.Verdict.VIOLATION)
        self.assertTrue(self.driver.is_violation_line(LINE))

    def test_without_sinks_the_line_is_program_output(self):
        self.assertEqual(self.step([LINE], sinks=None), svcomp.Action.SYMBOLICNEXT)
        self.assertNotEqual(self.driver.state.verdict, svcomp.Verdict.VIOLATION)

    def test_swat_internal_errors_stay_internal(self):
        self.step(['java.lang.AssertionError: [SWAT] broken'])
        self.assertEqual(self.driver.state.verdict, svcomp.Verdict.UNKNOWN)


@unittest.skipUnless(os.path.isfile(AGENT), 'needs the agent jar')
class SinkPreparationTest(unittest.TestCase):

    def setUp(self):
        self.logdir = tempfile.mkdtemp(prefix='test-sinks-')
        self.classes = os.path.join(self.logdir, 'classes')
        os.makedirs(self.classes)

    def tearDown(self):
        shutil.rmtree(self.logdir, ignore_errors=True)

    def test_the_oracle_is_appended_to_the_prepared_classpath(self):
        args = SimpleNamespace(agent=AGENT, config=CONFIG, java_path='java', logdir=self.logdir,
                               classpath=[self.classes], sinks='default')
        prep = ClassPreparation(args)
        self.assertIn('-Dsinks=default', prep.command())
        prepared = prep.run()
        self.assertEqual(prep.status, 'prepared', prep.reason)
        self.assertEqual(len(prepared), 2)
        self.assertTrue(os.path.isfile(os.path.join(prepared[1], 'de', 'uzl', 'its', 'sinkcheck', 'SinkChecks.class')))

    def test_without_sinks_nothing_is_appended(self):
        args = SimpleNamespace(agent=AGENT, config=CONFIG, java_path='java', logdir=self.logdir,
                               classpath=[self.classes])
        prepared = ClassPreparation(args).run()
        self.assertEqual(len(prepared), 1)


if __name__ == '__main__':
    unittest.main()
