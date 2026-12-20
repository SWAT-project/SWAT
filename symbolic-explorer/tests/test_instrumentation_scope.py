"""
Unit tests for the executor's instrumentation scope handed to the extractor
(svcomp/InstrumentationScope.py): read from class preparation or the executor's helper main, never
reimplemented; turned into --instrumented-include/--instrumented-exclude; off with
--sa-whole-classpath; wired into the sv-comp pre-analysis, TargetDriver and HTTP mode.

Run from symbolic-explorer/ (the helper and preparation tests need the agent jar,
./gradlew :symbolic-executor:copyJar):
    ../targets/sv-comp/scripts/.venv/bin/python3 -m unittest tests.test_instrumentation_scope -v
"""

import json
import os
import shutil
import sys
import tempfile
import unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from svcomp import InstrumentationScope as scope_mod
from svcomp.InstrumentationScope import Scope, extractor_args, from_prepare, parse, query, resolve
from svcomp.ClassPreparation import ClassPreparation
from tests.test_static_pre_analysis import _args, _capture_extractor_cmd
from svcomp.StaticPreAnalysis import StaticPreAnalysis

SWAT = os.path.abspath(os.path.join(os.path.dirname(__file__), '..', '..'))
AGENT = os.path.join(SWAT, 'symbolic-executor', 'lib', 'symbolic-executor.jar')
CONFIG = os.path.join(SWAT, 'targets', 'sv-comp', 'sv-comp.cfg')
BENCH = os.path.join(SWAT, 'targets', 'sv-comp', 'sv-benchmarks', 'java')


class ScopeTest(unittest.TestCase):

    def test_parse(self):
        self.assertEqual(parse({'include': ['a/b'], 'exclude': ['java', 'javax']}, 'helper'),
                         Scope(('a/b',), ('java', 'javax'), 'helper'))
        for bad in (None, [], {'include': []}, {'include': 'a', 'exclude': []}, {'include': [1], 'exclude': []}):
            self.assertIsNone(parse(bad, 'helper'), bad)

    def test_prepare_result_is_read_tolerantly(self):
        self.assertEqual(from_prepare({'classpath': [], 'instrumentation': {'include': [], 'exclude': ['java']}}),
                         Scope((), ('java',), 'prepare'))
        # An older agent's Prepare reports none
        self.assertIsNone(from_prepare({'classpath': []}))
        self.assertIsNone(from_prepare(None))

    def test_extractor_args(self):
        self.assertEqual(extractor_args(Scope(('a/b', 'c'), ('java', 'org/apache'), 'helper')),
                         ['--instrumented-include=a/b:c', '--instrumented-exclude=java:org/apache'])
        # No includes: "" (the extractor's [""] matches like an empty list)
        self.assertEqual(extractor_args(Scope((), ('java',), 'helper')),
                         ['--instrumented-include=', '--instrumented-exclude=java'])
        # No excludes: left out, since "" would be [""], which excludes everything
        self.assertEqual(extractor_args(Scope(('a',), (), 'helper')), ['--instrumented-include=a'])

    def test_whole_classpath(self):
        prepared = Scope((), ('java',), 'prepare')
        with mock.patch.object(scope_mod, 'query') as q:
            self.assertEqual(resolve(SimpleNamespace(sa_whole_classpath=True), prepared, 'java', 'a.jar', 'c'),
                             (None, '--sa-whole-classpath'))
            self.assertEqual(resolve(SimpleNamespace(), prepared, 'java', 'a.jar', 'c'), (prepared, None))
        q.assert_not_called()

    def test_helper_failure_means_no_scope(self):
        scope, why = query('java', '/no/such/agent.jar', None)
        self.assertIsNone(scope)
        self.assertIn('exit status', why)
        self.assertEqual(query('java', None, None), (None, 'no agent jar'))

    @unittest.skipUnless(os.path.isfile(AGENT), 'needs the agent jar')
    def test_helper_reads_the_executors_configuration(self):
        scope, why = query('java', AGENT, CONFIG)
        self.assertIsNone(why)
        self.assertEqual(scope.include, ())
        self.assertIn('java', scope.exclude)
        self.assertIn('org/sosy_lab', scope.exclude)
        # A -D option of the target's JVM wins over the file, as in the executor
        scope, _ = query('java', AGENT, CONFIG, ['-Dinstrumentation.includePackages=a/b:c',
                                                 '-Dinstrumentation.excludePackages=x'])
        self.assertEqual((scope.include, scope.exclude), (('a/b', 'c'), ('x',)))

    @unittest.skipUnless(os.path.isfile(AGENT) and os.path.isdir(BENCH), 'needs the agent jar and sv-benchmarks')
    def test_prepare_reports_the_same_scope(self):
        logdir = tempfile.mkdtemp(prefix='test-scope-')
        self.addCleanup(shutil.rmtree, logdir, True)
        task = os.path.join(BENCH, 'jbmc-regression', 'aastore_aaload1')
        prep = ClassPreparation(SimpleNamespace(agent=AGENT, config=CONFIG, java_path='java', logdir=logdir,
                                                classpath=[task]))
        self.assertIsNotNone(prep.run(), prep.reason)
        helper, _ = query('java', AGENT, CONFIG)
        self.assertEqual((prep.scope.include, prep.scope.exclude), (helper.include, helper.exclude))
        self.assertEqual(prep.scope.source, 'prepare')

    def test_prepare_scope_survives_an_unusable_classpath(self):
        logdir = tempfile.mkdtemp(prefix='test-scope-')
        self.addCleanup(shutil.rmtree, logdir, True)
        result = {'classpath': ['a', 'b', 'extra'], 'instrumentation': {'include': [], 'exclude': ['java']}}
        proc = SimpleNamespace(returncode=0, stdout='log line\n' + json.dumps(result) + '\n', stderr='')
        prep = ClassPreparation(SimpleNamespace(agent='a.jar', config='c', java_path='java', logdir=logdir,
                                                classpath=['a', 'b']))
        with mock.patch('svcomp.ClassPreparation.subprocess.run', return_value=proc):
            self.assertIsNone(prep.run())
        self.assertEqual(prep.status, 'failed')
        self.assertEqual(prep.scope, Scope((), ('java',), 'prepare'))


class StaticPreAnalysisScopeTest(unittest.TestCase):

    def test_the_extractor_gets_the_scope(self):
        sa = StaticPreAnalysis(_args())
        _, cmd = _capture_extractor_cmd(sa)
        self.assertFalse(any(a.startswith('--instrumented-') for a in cmd))
        self.assertIsNone(sa.stats(None)['scope'])
        sa.scope = Scope((), ('java', 'org/sosy_lab'), 'prepare')
        _, cmd = _capture_extractor_cmd(sa)
        self.assertEqual(cmd[-2:], ['--instrumented-include=', '--instrumented-exclude=java:org/sosy_lab'])
        self.assertEqual(sa.stats(None)['scope'], 'prepare')

    def test_no_scope_under_no_runtime_exception(self):
        # A RuntimeException inside a classpath class outside the scope would be lost as a target
        # (the class is a library leaf, and the pre-check's cannotRaise leaves it to the callee)
        sa = StaticPreAnalysis(_args(property='no-runtime-exception.prp'))
        sa.scope = Scope((), ('java', 'org/sosy_lab'), 'prepare')
        _, cmd = _capture_extractor_cmd(sa)
        self.assertFalse(any(a.startswith('--instrumented-') for a in cmd))
        self.assertIsNone(sa.stats(None)['scope'])
        self.assertIn('no-runtime-exception', sa.stats(None)['scope_reason'])


class SVCompDriverScopeTest(unittest.TestCase):
    """SVCompDriver takes the scope from class preparation, else asks the helper."""

    def run_testcase_prefix(self, prepared_scope, **kw):
        from driver import SVCompDriver as sv
        args = dict(property='valid-assert.prp', sa_jar='/sa/x.jar', sa_path=None, sa_file=None, classpath=['/cp'],
                    logdir=tempfile.gettempdir(), target='Main', sa_entry=None, no_sa_slicing=False,
                    sa_no_callback_targets=False, parallel_sa=False)
        args.update(kw)
        driver = sv.SVCompDriver.__new__(sv.SVCompDriver)
        driver.args = SimpleNamespace(**args)
        driver.sa = StaticPreAnalysis(driver.args)
        driver.preparation = SimpleNamespace(run=lambda: None, scope=prepared_scope, prepared_dirs=[])

        class Stop(Exception):
            pass
        driver.precheck = SimpleNamespace(run=mock.Mock(side_effect=Stop))
        with mock.patch.object(scope_mod, 'query', return_value=(Scope(('h',), ('x',), 'helper'), None)) as q:
            with self.assertRaises(Stop):
                driver.run_testcase('java', '/agent.jar', '/swat.cfg', '/z3', 9700, ['/cp'])
        return driver.sa, q

    def test_scope_from_preparation(self):
        sa, q = self.run_testcase_prefix(Scope((), ('java',), 'prepare'))
        self.assertEqual(sa.scope, Scope((), ('java',), 'prepare'))
        q.assert_not_called()

    def test_scope_from_the_helper(self):
        sa, q = self.run_testcase_prefix(None)
        self.assertEqual(sa.scope.source, 'helper')
        self.assertEqual(q.call_args[0][:3], ('java', '/agent.jar', '/swat.cfg'))

    def test_whole_classpath(self):
        sa, q = self.run_testcase_prefix(Scope((), ('java',), 'prepare'), sa_whole_classpath=True)
        self.assertIsNone(sa.scope)
        self.assertEqual(sa.stats(None)['scope_reason'], '--sa-whole-classpath')

    def test_a_graph_file_needs_no_scope(self):
        sa, q = self.run_testcase_prefix(None, sa_file='g.json', sa_jar=None)
        self.assertIsNone(sa.scope)
        q.assert_not_called()


if __name__ == '__main__':
    unittest.main()
