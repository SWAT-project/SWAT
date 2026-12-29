"""
Unit tests for the relevance analysis (Relevance.py) and its use in dfs (slicing).

Graphs are built as the extractor's JSON, with data-flow facts, and loaded through
SAGraph.load_json_graph(); trees are built by hand as in test_sa_walk.

Run from symbolic-explorer/:
    python3 -m unittest tests.test_relevance -v
"""

import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), '..'))

from data.BinaryExecutionTree.Leaf import Leaf
from data.BinaryExecutionTree.Tree import Tree
from strategy.DFS import dfs
from strategy.StrategyService import StrategyService
from tests.test_sa_walk import GraphBuilder, branch_node, keyed, leaf

ASSERTION_CHAIN = ['java.lang.AssertionError', 'java.lang.Error', 'java.lang.Throwable']
ISE_CHAIN = ['java.lang.IllegalStateException', 'java.lang.RuntimeException', 'java.lang.Exception',
             'java.lang.Throwable']


class FactGraph(GraphBuilder):
    """A GraphBuilder whose nodes carry data-flow facts and a method."""

    # Set by _PackedSets: load() moves the global locations of every list of the facts into
    # location sets (dataflowFacts version 2), see packed().
    pack_sets = False

    def __init__(self):
        super().__init__()
        self.metadata['dataflowFacts'] = 1

    def load(self, open_entry=False):
        if not FactGraph.pack_sets or 'dataflowFacts' not in self.metadata:
            return super().load(open_entry)
        nodes, metadata = self.nodes, self.metadata
        self.nodes, self.metadata = packed(nodes, metadata)
        try:
            return super().load(open_entry)
        finally:
            self.nodes, self.metadata = nodes, metadata

    def at(self, id, method='main', dataflow=(), control=(), terminates=False, call=None, **kw):
        self.node(id, **kw)
        n = self.nodes[-1]
        n['metadata'] = f'method: {method}'
        if dataflow:
            n['dataflow'] = [[list(w), list(r)] for w, r in dataflow]
        if control:
            n['control'] = list(control)
        if terminates:
            n['terminates'] = True
        if call is not None:
            n['call'] = call
        return self


def packed(nodes, metadata):
    """
    The graph's nodes and metadata with the global locations of each list of the facts in location
    sets: the list keeps its locals and refers to a set `s<k>` holding its first global location and
    a reference to a set `s<k>i` with the others (a set referring to a set).
    """
    from data.StaticAnalysisGraph.Relevance import is_local
    sets = dict(metadata.get('locationSets', {}))
    out = []
    for n in nodes:
        if 'dataflow' in n:
            pairs = []
            for pair in n['dataflow']:
                new = []
                for locs in pair:
                    glob = [l for l in locs if not is_local(l)]
                    if not glob:
                        new.append(list(locs))
                        continue
                    k = len(sets)
                    sets[f's{k}i'] = glob[1:]
                    sets[f's{k}'] = [glob[0], f'@s{k}i']
                    new.append([l for l in locs if is_local(l)] + [f'@s{k}'])
                pairs.append(new)
            n = dict(n, dataflow=pairs)
        out.append(n)
    return out, dict(metadata, dataflowFacts=2, locationSets=sets)


def example(body=None, extra=None):
    """
    The design example:

        val = nondet();
        for (i = 0; i < 100; i++) { if (i < val) print(i); }   // h, b, p
        assert val != C;                                       // a, ae

    `body` replaces the facts of the print node p, `extra(builder)` adds more nodes and edges.
    """
    g = FactGraph()
    g.at('v', dataflow=[(['l:val', 'g:input'], ['g:input'])])
    g.at('i0', dataflow=[(['l:i'], [])])
    g.at('h', control=['l:i'])
    g.at('b', control=['l:i', 'l:val'])
    g.at('p', **(body or {'dataflow': [(['g:out'], ['l:i'])]}))
    g.at('inc', dataflow=[(['l:i'], ['l:i'])])
    g.at('a', control=['l:val'])
    g.at('ae', assertion=True, dataflow=[(['l:e'], [])])
    g.at('thr', dataflow=[(['g:exc'], ['l:e'])])
    g.at('unc', chain=ASSERTION_CHAIN)
    g.at('ret', exit=True)
    g.edge('v', 'i0').edge('i0', 'h')
    g.branch('h', 'b', 'a')            # i >= 100: leave the loop
    g.branch('b', 'p', 'inc')          # i >= val: skip the print
    g.edge('p', 'inc').edge('inc', 'h')
    g.branch('a', 'ae', 'ret')         # val != C: no assertion error
    g.edge('ae', 'thr').edge('thr', 'unc', 'THROW')
    if extra is not None:
        extra(g)
    return g


def irrelevant(g):
    return {n.id for n in g.nodes.values() if n.is_branch() and n.irrelevant}


class RelevanceTest(unittest.TestCase):

    def test_the_loop_of_the_example_is_irrelevant(self):
        g = example().load()
        self.assertEqual(irrelevant(g), {'h', 'b'})
        self.assertEqual({n.id for n in g.nodes['b'].region}, {'p'})
        self.assertIn('main|l:val', _rel(g))
        self.assertNotIn('main|l:i', _rel(g))

    def test_writing_what_the_assert_reads_is_relevant(self):
        g = example({'dataflow': [(['l:val'], ['l:i'])]}).load()
        self.assertEqual(irrelevant(g), set())

    def test_reading_input_is_relevant(self):
        # val is an input, so the input cursor is relevant: reading another input in the region
        # shifts which input val gets.
        g = example({'dataflow': [(['l:x', 'g:input'], ['g:input'])]}).load()
        self.assertEqual(irrelevant(g), set())

    def test_ending_the_program_is_relevant(self):
        g = example({'terminates': True}).load()
        self.assertEqual(irrelevant(g), set())

    def test_an_irrelevant_write_through_a_relevant_branch_is_relevant(self):
        # The region writes x, which decides whether the assert is reached.
        def extra(g):
            g.at('gx', control=['l:x'])
            g.edges = [e for e in g.edges if not (e['source'] == 'h' and e['target'] == 'a')]
            g.edge('h', 'gx', 'TRUE_BRANCH')
            g.branch('gx', 'a', 'ret')
        g = example({'dataflow': [(['l:x'], ['l:i'])]}, extra).load()
        self.assertEqual(irrelevant(g), set())

    def test_a_callee_writing_a_relevant_field_is_relevant(self):
        # p calls m(), which writes f; the assert's guard reads f.
        def extra(g):
            g.at('me', method='m', dataflow=[(['f:f:int'], [])])
            g.at('mx', method='m', exit=True)
            g.edge('me', 'mx')
            g.at('rs', dataflow=[])
            g.edges = [e for e in g.edges if not (e['source'] == 'p')]
            g.call('p', 'me', 'rs', callee_exits=['mx'])
            g.edge('rs', 'inc')
            g.at('rf', dataflow=[(['l:val'], ['f:f:int'])])
            g.edges = [e for e in g.edges if not (e['source'] == 'v')]
            g.edge('v', 'rf').edge('rf', 'i0')
        g = example({'call': {'args': [], 'base': []}}, extra).load()
        self.assertEqual(irrelevant(g), set())

    def test_a_callee_writing_an_unread_field_is_irrelevant(self):
        def extra(g):
            g.at('me', method='m', dataflow=[(['f:log:int'], ['f:log:int'])])
            g.at('mx', method='m', exit=True)
            g.edge('me', 'mx')
            g.at('rs')
            g.edges = [e for e in g.edges if not (e['source'] == 'p')]
            g.call('p', 'me', 'rs', callee_exits=['mx'])
            g.edge('rs', 'inc')
        g = example({'call': {'args': [['l:i']], 'base': []}}, extra).load()
        self.assertEqual(irrelevant(g), {'h', 'b'})

    def test_an_exception_a_caller_catches_and_survives_is_relevant(self):
        # p calls m(), which may throw an exception that main catches and then goes on.
        def extra(g):
            g.at('me', method='m', control=['p:0'])
            g.at('mt', method='m')
            g.at('mu', method='m', chain=ISE_CHAIN)
            g.at('mx', method='m', exit=True)
            g.branch('me', 'mx', 'mt')
            g.edge('mt', 'mu', 'THROW')
            g.at('rs')
            g.at('hd', dataflow=[(['l:c'], ['g:exc'])])
            g.edges = [e for e in g.edges if not (e['source'] == 'p')]
            g.call('p', 'me', 'rs', callee_exits=['mx'], handlers={'java.lang.IllegalStateException': 'hd'})
            g.edge('rs', 'inc').edge('hd', 'a')
            g.edge('mu', 'hd', 'EXCEPTIONAL_RETURN')
        g = example({'call': {'args': [['l:i']], 'base': []}}, extra).load()
        self.assertEqual(irrelevant(g) & {'h', 'b'}, set())

    def test_an_exception_nobody_catches_is_irrelevant(self):
        # As above, but nothing catches it: the program ends with an uncaught exception.
        def extra(g):
            g.at('me', method='m', control=['p:0'])
            g.at('mt', method='m')
            g.at('mu', method='m', chain=ISE_CHAIN)
            g.at('mx', method='m', exit=True)
            g.branch('me', 'mx', 'mt')
            g.edge('mt', 'mu', 'THROW')
            g.at('rs')
            g.edges = [e for e in g.edges if not (e['source'] == 'p')]
            g.call('p', 'me', 'rs', callee_exits=['mx'])
            g.edge('rs', 'inc')
        g = example({'call': {'args': [['l:i']], 'base': []}}, extra).load()
        self.assertEqual(irrelevant(g), {'h', 'b', 'me'})

    def test_what_decides_a_caught_exception_is_relevant(self):
        # sa-soundness/npe-catch-local: box = b == 7 ? null : new Box(); try { r = box.v; }
        # catch (NullPointerException e) { assert ... }. The dereference is an implicit branch.
        g = FactGraph()
        g.at('in', dataflow=[(['l:b', 'g:input'], ['g:input'])])
        g.at('t', control=['l:b'])
        g.at('nul', dataflow=[(['l:box'], [])])
        g.at('new', dataflow=[(['l:box'], [])])
        g.at('deref', dataflow=[(['l:r'], ['l:box', 'f:v:int'])])
        g.at('hd', dataflow=[(['l:e'], ['g:exc'])])
        g.at('ae', assertion=True)
        g.at('ret', exit=True)
        g.edge('in', 't')
        g.branch('t', 'new', 'nul')
        g.edge('nul', 'deref').edge('new', 'deref')
        g.edge('deref', 'ret').edge('deref', 'hd', 'EXCEPTION')
        g.edge('hd', 'ae').edge('ae', 'ret')
        self.assertEqual(irrelevant(g.load()), set())

    @staticmethod
    def dispatch(circle, square, result=None, after=None):
        """
        r = b == 3 ? new Circle() : new Square(); x = r.area(); then `after` (default: return).
        The call has two callees, so r decides which one runs. `circle` and `square` add a
        callee's nodes (entry ce or se) and return its exits.
        """
        g = FactGraph()
        g.at('v', dataflow=[(['l:b', 'g:input'], ['g:input'])])
        g.at('bb', control=['l:b'])
        g.at('rc', dataflow=[(['l:r'], [])])
        g.at('rq', dataflow=[(['l:r'], [])])
        g.at('cs', call={'args': [], 'base': ['l:r'], 'result': result})
        g.at('rsite')
        g.at('ret', exit=True)
        g.edge('v', 'bb')
        g.branch('bb', 'rq', 'rc')
        g.edge('rc', 'cs').edge('rq', 'cs')
        for entry, body in (('ce', circle), ('se', square)):
            g.call('cs', entry, 'rsite', callee_exits=body(g))
        if after is None:
            g.edge('rsite', 'ret')
        else:
            after(g)
        return g

    @staticmethod
    def returning(name, dataflow):
        """A callee `name` (entry {name}e) with one statement, which then returns."""
        def body(g):
            g.at(f'{name}e', method=name, dataflow=dataflow)
            g.at(f'{name}x', method=name, exit=True)
            g.edge(f'{name}e', f'{name}x')
            return [f'{name}x']
        return body

    @staticmethod
    def assert_on(control):
        """After the call: if (<control>) assert false."""
        def after(g):
            g.at('gx', control=control)
            g.at('ae', assertion=True, dataflow=[(['l:e'], [])])
            g.at('thr', dataflow=[(['g:exc'], ['l:e'])])
            g.at('unc', chain=ASSERTION_CHAIN)
            g.edge('rsite', 'gx')
            g.branch('gx', 'ret', 'ae')
            g.edge('ae', 'thr').edge('thr', 'unc', 'THROW')
        return after

    def test_a_receiver_that_decides_a_result_the_assert_reads_is_relevant(self):
        # relevance-soundness/dispatch-result: Circle.area returns 1, Square.area 2, and the
        # assert's guard reads the result.
        g = self.dispatch(self.returning('c', [(['ret'], [])]), self.returning('s', [(['ret'], [])]),
                          result='l:x', after=self.assert_on(['l:x'])).load()
        self.assertEqual(irrelevant(g), set())
        self.assertIn('main|l:r', _rel(g))

    def test_a_receiver_that_decides_whether_a_callee_with_a_target_runs_is_relevant(self):
        # sa-soundness/receiver-reused-slot: the assert is in Circle.area only.
        def circle(g):
            g.at('ce', method='c', assertion=True, dataflow=[(['l:e'], [])])
            g.at('cthr', method='c', dataflow=[(['g:exc'], ['l:e'])])
            g.at('cunc', method='c', chain=ASSERTION_CHAIN)
            g.edge('ce', 'cthr').edge('cthr', 'cunc', 'THROW')
            return []

        def square(g):
            g.at('se', method='s', exit=True)
            return ['se']
        g = self.dispatch(circle, square).load()
        self.assertEqual(irrelevant(g), set())

    def test_a_receiver_that_decides_a_callee_write_the_assert_reads_is_relevant(self):
        # Only Circle.area writes the field the assert's guard reads.
        g = self.dispatch(self.returning('c', [(['f:hit:int'], [])]), self.returning('s', [(['ret'], [])]),
                          after=self.assert_on(['f:hit:int'])).load()
        self.assertEqual(irrelevant(g), set())

    def test_a_receiver_whose_callees_only_differ_in_unread_state_is_irrelevant(self):
        log = [(['f:log:int'], ['f:log:int'])]
        g = self.dispatch(self.returning('c', log), self.returning('s', log),
                          after=self.assert_on(['l:b'])).load()
        self.assertEqual(irrelevant(g), {'bb'})

    def test_without_facts_nothing_is_irrelevant(self):
        g = example()
        g.metadata.pop('dataflowFacts')
        self.assertEqual(irrelevant(g.load()), set())


def window(body_dataflow=(), throws=False):
    """
    A PARAMETER window with no target of its own (the oracle is in its caller):

        drive(x) { if (x > 10) <body> else r = 0; dead = 1; return r; }    // b, s, z, d, rt

    `body_dataflow` are the facts of the then-side s (default: r = 42); with `throws`, s throws an
    IllegalStateException that drive does not catch.
    """
    g = FactGraph()
    g.at('e', method='drive', dataflow=[(['l:r'], [])])
    g.at('b', method='drive', control=['p:0'])
    g.at('s', method='drive', dataflow=list(body_dataflow) or [(['l:r'], [])])
    g.at('z', method='drive', dataflow=[(['l:r'], [])])
    g.at('d', method='drive', control=['p:1'])
    g.at('dd', method='drive', dataflow=[(['l:dead'], [])])
    g.at('rt', method='drive', exit=True, dataflow=[(['ret'], ['l:r'])])
    g.edge('e', 'b').branch('b', 'z', 's').edge('z', 'd')
    if throws:
        g.at('u', method='drive', chain=ISE_CHAIN)
        g.edge('s', 'u', 'THROW')
    else:
        g.edge('s', 'd')
    g.branch('d', 'rt', 'dd').edge('dd', 'rt')
    return g


class OpenEntryTest(unittest.TestCase):
    """An entry whose caller the graph does not show may have its oracle there (GraphIndex.open_entry)."""

    def test_the_result_decides_in_the_caller(self):
        self.assertEqual(irrelevant(window().load()), {'b', 'd'})
        self.assertEqual(irrelevant(window().load(open_entry=True)), {'d'})

    def test_state_left_behind_decides_in_the_caller(self):
        g = window([(['f:f:int'], ['f:src:int'])])
        self.assertEqual(irrelevant(g.load()), {'b', 'd'})
        self.assertEqual(irrelevant(g.load(open_entry=True)), {'d'})
        # what the state is computed from is read too
        self.assertNotIn('f:f:int', _rel(g.load()))
        opened = g.load(open_entry=True)
        self.assertLessEqual({'f:f:int', 'f:src:int'}, _rel(opened, opened.entry_node))

    def test_an_exception_the_caller_may_catch_decides_there(self):
        g = window(throws=True)
        self.assertEqual(irrelevant(g.load()), {'b', 'd'})
        self.assertEqual(irrelevant(g.load(open_entry=True)), {'d'})

    def test_open_entry_from_the_entry_method(self):
        seen = []

        def is_open(method):
            seen.append(method)
            return True
        g = window().load(open_entry=is_open)
        self.assertEqual(seen, ['drive'])
        self.assertTrue(g.entry_node.graph_index.open_entry)
        self.assertEqual(irrelevant(g), {'d'})


def _rel(g, open_entry=None):
    """The relevant locations of `g`."""
    from data.StaticAnalysisGraph.Relevance import Relevance
    r = Relevance(g.nodes.values(), open_entry=open_entry)
    r.compute()
    return r.relevant_locations


def link(*nodes):
    """Sets the parents of a hand-built path or tree."""
    for n in nodes:
        for c in (n.skipped, n.branched):
            if c is not None:
                c.parent = n


def facts_example(fact_on=('b', 'p')):
    """
    Hand-written irrelevance facts (user facts):

        x = nondet();
        if (x > 0) flag = 1;        // c, cs
        if (flag) log();            // b, p: log writes library state  (b, p: covered by fact F)
        if (lib()) assert false;    // a, ae: the assertion reads library state

    Without the fact, b is relevant (its region writes what the assertion reads), so flag is, and c.
    """
    g = FactGraph()
    g.at('v', dataflow=[(['l:x', 'g:input'], ['g:input'])])
    g.at('c', control=['l:x'])
    g.at('cs', dataflow=[(['l:flag'], [])])
    g.at('b', control=['l:flag'])
    g.at('p', dataflow=[(['g:lib'], ['g:lib'])])
    g.at('a', control=['g:lib'])
    g.at('ae', assertion=True, dataflow=[(['l:e'], [])])
    g.at('thr', dataflow=[(['g:exc'], ['l:e'])])
    g.at('unc', chain=ASSERTION_CHAIN)
    g.at('ret', exit=True)
    g.edge('v', 'c')
    g.branch('c', 'cs', 'b')
    g.edge('cs', 'b')
    g.branch('b', 'p', 'a')
    g.edge('p', 'a')
    g.branch('a', 'ae', 'ret')
    g.edge('ae', 'thr').edge('thr', 'unc', 'THROW')
    for n in g.nodes:
        if n['id'] in fact_on:
            n['userFact'] = 'F'
    return g


class UserFactsTest(unittest.TestCase):

    def test_without_facts_the_example_is_relevant(self):
        g = facts_example(fact_on=()).load()
        self.assertEqual(irrelevant(g), set())
        self.assertFalse(any(n.irrelevant_assuming for n in g.nodes.values()))

    def test_a_branch_that_only_feeds_irrelevant_code_is_irrelevant_assuming_the_fact(self):
        g = facts_example().load()
        self.assertEqual(irrelevant(g), set())  # nothing without the fact
        self.assertTrue(g.nodes['c'].irrelevant_assuming)
        self.assertEqual({n.id for n in g.nodes['c'].region}, {'cs'})
        self.assertFalse(g.nodes['b'].irrelevant_assuming)  # the fact's own branch: applied by the executor
        self.assertFalse(g.nodes['a'].irrelevant_assuming)
        self.assertEqual(g.entry_node.graph_index.user_facts, frozenset({'F'}))
        self.assertEqual(g.relevance_stats.as_dict()['irrelevant_assuming'], 1)

    def test_a_fact_whose_code_has_a_target_is_refuted(self):
        g = facts_example(fact_on=('a', 'ae')).load()
        self.assertEqual(g.entry_node.graph_index.refuted_facts, frozenset({'F'}))
        self.assertEqual(g.entry_node.graph_index.user_facts, frozenset())
        self.assertFalse(any(n.irrelevant_assuming for n in g.nodes.values()))

    def test_a_target_on_a_line_near_a_region_refutes_it(self):
        # The extractor could not tell by line whether the assertion is in the region: it is near
        g = facts_example(fact_on=('b',))
        for n in g.nodes:
            if n['id'] in ('a', 'ae'):
                n['userFactNear'] = 'F'
        g = g.load()
        self.assertEqual(g.entry_node.graph_index.refuted_facts, frozenset({'F'}))

    def test_a_refuted_facts_merged_flag_does_not_honor_a_loop_summary(self):
        g = keyed(facts_example(fact_on=('a', 'ae')).load())
        g.nodes['a'].summary_ok = True  # as if the graph allowed a conditional loop summary here
        a = branch_node('a', branched=leaf(), key='a')
        a.user_fact = 'F'
        a.merged = True  # set by the executor for the (refuted) fact, not by a summary
        b = branch_node('b', branched=a, key='b')
        c = branch_node('c', branched=b, key='c')
        link(c, b)
        link(b, a)
        found = dfs(Tree(), c, set(), set(), g.entry_node)
        self.assertIn('a', [n.id for n in found])

    def test_dfs_slices_assuming_the_fact_and_counts_it(self):
        # One path: c not taken, b (covered by F, applied by the executor) not taken, then a.
        g = keyed(facts_example().load())
        a = branch_node('a', branched=leaf(), key='a')
        b = branch_node('b', branched=a, key='b')
        b.user_fact = 'F'
        c = branch_node('c', branched=b, key='c')
        link(c, b)
        link(b, a)
        tree = Tree()
        found = dfs(tree, c, set(), set(), g.entry_node)
        self.assertEqual([n.id for n in found], ['a'])  # c sliced assuming F, b merged by F
        self.assertEqual(tree.relied_facts, {'F'})

    def test_dfs_does_not_count_a_fact_the_relevance_analysis_confirms(self):
        # F covers b, but without the library write in p the analysis slices b by itself.
        g = facts_example()
        for n in g.nodes:
            if n['id'] == 'p':
                n['dataflow'] = [[['g:out'], []]]
        g = keyed(g.load())
        self.assertTrue(g.nodes['b'].irrelevant)
        a = branch_node('a', branched=leaf(), key='a')
        b = branch_node('b', branched=a, key='b')
        b.user_fact = 'F'
        c = branch_node('c', branched=b, key='c')
        link(c, b)
        link(b, a)
        tree = Tree()
        dfs(tree, c, set(), set(), g.entry_node)
        self.assertEqual(tree.relied_facts, set())

    def test_dfs_ignores_a_refuted_fact(self):
        g = keyed(facts_example(fact_on=('a', 'ae')).load())
        a = branch_node('a', branched=leaf(), key='a')
        a.user_fact = 'F'  # the executor applied it, but the graph refuted it
        a.merged = True  # as the executor flags it
        b = branch_node('b', branched=a, key='b')
        c = branch_node('c', branched=b, key='c')
        link(c, b)
        link(b, a)
        tree = Tree()
        found = dfs(tree, c, set(), set(), g.entry_node)
        self.assertIn('a', [n.id for n in found])  # a decision again
        self.assertEqual(tree.relied_facts, set())


class SlicingTest(unittest.TestCase):

    def setUp(self):
        self.g = keyed(example().load())

    def iteration(self, took_print, rest, name):
        """h (stay in the loop), then b, printing or not, then `rest` (the next tree node)."""
        if took_print:
            b = branch_node(f'b{name}', skipped=rest, key='b')
        else:
            b = branch_node(f'b{name}', branched=rest, key='b')
        h = branch_node(f'h{name}', skipped=b, key='h')
        b.constraint = {b.trace_id: f'(declare-fun val () Int) (assert (< i{name} val))'}
        link(h, b)
        return h

    def assert_tail(self, name, end):
        a = branch_node(f'a{name}', branched=end, key='a')  # val != C: the assert not reached
        a.constraint = {a.trace_id: '(declare-fun val () Int) (assert (distinct val 3))'}
        h = branch_node(f'hx{name}', branched=a, key='h')
        link(h, a)
        return h, a

    def test_the_loop_is_not_flipped_and_its_constraints_are_left_out(self):
        tail, a = self.assert_tail('', leaf())
        root = self.iteration(False, self.iteration(True, tail, '1'), '0')
        tree = Tree()
        found = dfs(tree, root, set(), set(), self.g.entry_node)
        self.assertEqual([n.id for n in found], ['a'])
        # One trace took the whole path: only the b nodes have symbolic constraints.
        n = a
        while n is not None:
            n.constraint = {'T': c for c in n.constraint.values()}
            n.trace_id = 'T'
            n = n.parent
        dropped = []
        self.assertEqual(StrategyService.collect_path_constrains(a, dropped), [])
        self.assertEqual({d.id for d in dropped}, {'b0', 'b1'})

    def test_paths_that_differ_only_in_irrelevant_decisions_are_one(self):
        # Two paths: print in iteration 0 or not, then leave; each reaches the assert unflipped.
        tail1, a1 = self.assert_tail('1', leaf())
        tail2, a2 = self.assert_tail('2', leaf())
        b = branch_node('b0', skipped=tail1, branched=tail2, key='b')
        root = branch_node('h0', skipped=b, key='h')
        link(root, b)
        found = dfs(Tree(), root, set(), set(), self.g.entry_node)
        self.assertEqual([n.id for n in found], ['a1'])
        # Once one of them was flipped, the other is covered.
        a1.skipped = leaf()
        found = dfs(Tree(), root, set(), set(), self.g.entry_node)
        self.assertEqual(found, [])

    def test_a_branch_the_graph_has_no_node_for_poisons_the_region(self):
        # A callback runs in the print and branches: the region of b is not what the graph says.
        tail, a = self.assert_tail('', leaf())
        cb = branch_node('cb', skipped=tail, key=None, callback=True)
        b = branch_node('b0', skipped=cb, key='b')
        root = branch_node('h0', skipped=b, key='h')
        link(root, b, cb)
        tree = Tree()
        found = dfs(tree, root, set(), set(), self.g.entry_node)
        self.assertTrue(b.poisoned)
        self.assertTrue(tree.walk['poisoned'])
        found = dfs(tree, root, set(), set(), self.g.entry_node)  # as select_branch does
        self.assertEqual({n.id for n in found}, {'h0', 'b0', 'a', 'cb'})
        self.assertFalse(b.sliced)

    def test_an_abnormal_end_in_the_region_poisons_it(self):
        end = leaf()
        end.abnormal = True
        b = branch_node('b0', skipped=end, key='b')
        root = branch_node('h0', skipped=b, key='h')
        link(root, b)
        b.abnormal_below = root.abnormal_below = True
        tree = Tree()
        dfs(tree, root, set(), set(), self.g.entry_node)
        self.assertTrue(b.poisoned)
        self.assertTrue(root.poisoned)

    def test_a_closed_region_is_not_poisoned(self):
        # The callback comes after the loop, outside every region.
        cb = branch_node('cb', skipped=leaf(), key=None, callback=True)
        a = branch_node('a', branched=cb, key='a')
        hx = branch_node('hx', branched=a, key='h')
        b = branch_node('b0', skipped=hx, key='b')
        root = branch_node('h0', skipped=b, key='h')
        link(root, b, hx, a, cb)
        tree = Tree()
        dfs(tree, root, set(), set(), self.g.entry_node)
        self.assertFalse(b.poisoned)
        self.assertFalse(root.poisoned)


class _ForcedHubs:
    """Mixin: every data dependency with more than one written and read location goes through a
    hub (Relevance._compute), as only large ones (a library call that may call back) do otherwise.
    The tests of the class it is mixed into must give the same results."""

    def setUp(self):
        from data.StaticAnalysisGraph import Relevance as module
        self._hub_size = module.HUB_PAIR_SIZE
        module.HUB_PAIR_SIZE = 0
        super().setUp()

    def tearDown(self):
        from data.StaticAnalysisGraph import Relevance as module
        module.HUB_PAIR_SIZE = self._hub_size
        super().tearDown()


class RelevanceWithHubsTest(_ForcedHubs, RelevanceTest):
    pass


class OpenEntryWithHubsTest(_ForcedHubs, OpenEntryTest):
    pass


class UserFactsWithHubsTest(_ForcedHubs, UserFactsTest):
    pass


class HubTest(_ForcedHubs, unittest.TestCase):

    def test_a_large_dependency_makes_what_it_reads_relevant_only_with_what_it_writes(self):
        # p writes g:out and g:x from l:i and g:y: neither is read by the assert, so l:i stays
        # irrelevant; once the assert reads g:x, l:i and g:y are relevant through the hub
        body = {'dataflow': [(['g:out', 'g:x'], ['l:i', 'g:y'])]}
        g = example(body=body).load()
        self.assertEqual(irrelevant(g), {'h', 'b'})
        self.assertNotIn('main|l:i', _rel(g))
        self.assertFalse(any(l.startswith('\0') for l in _rel(g)), 'a hub in the relevant locations')

        def reads_x(g):
            g.nodes[[n['id'] for n in g.nodes].index('a')]['control'] = ['l:val', 'g:x']
        g = example(body=body, extra=reads_x).load()
        self.assertEqual(irrelevant(g), set())
        self.assertIn('main|l:i', _rel(g))
        self.assertIn('g:y', _rel(g))
        self.assertFalse(any(l.startswith('\0') for l in _rel(g)), 'a hub in the relevant locations')


class _PackedSets:
    """Mixin: the graphs keep their global locations in location sets (packed()), which Relevance
    does not expand. The tests of the class it is mixed into must give the same results."""

    def setUp(self):
        FactGraph.pack_sets = True
        super().setUp()

    def tearDown(self):
        FactGraph.pack_sets = False
        super().tearDown()


class RelevanceWithSetsTest(_PackedSets, RelevanceTest):
    pass


class OpenEntryWithSetsTest(_PackedSets, OpenEntryTest):
    pass


class UserFactsWithSetsTest(_PackedSets, UserFactsTest):
    pass


class HubWithSetsTest(_PackedSets, HubTest):
    pass


class LocationSetsTest(unittest.TestCase):
    """Location sets (dataflowFacts version 2, cfg-extraction LocationSets)."""

    def test_expansion_keeps_the_first_occurrence_in_order(self):
        from data.StaticAnalysisGraph.SAGraph import expand_locations
        sets = {'a': ('g:lib', 'f:x:int', '@b'), 'b': ('f:y:int', 'g:lib', '*')}
        self.assertEqual(expand_locations(['f:y:int', '@a', 'l:r'], sets), ('f:y:int', 'g:lib', 'f:x:int', '*', 'l:r'))
        with self.assertRaises(ValueError):
            expand_locations(['@c'], {'c': ('@d',), 'd': ('@c',)})

    def test_an_unknown_version_of_the_facts_slices_nothing(self):
        g = example()
        self.assertEqual(irrelevant(g.load()), {'h', 'b'})
        g.metadata['dataflowFacts'] = 3
        self.assertEqual(irrelevant(g.load()), set())

    def test_an_empty_set_is_nothing(self):
        # The target reads only an empty set (through another set): nothing is relevant, so what a
        # write to anything reads is not either, as with the sets expanded
        for sets in ({'e': []}, {'e': ['@f'], 'f': []}):
            g = FactGraph()
            g.at('w', dataflow=[(['*'], ['l:i'])])
            g.at('t', assertion=True, dataflow=[(['l:e'], ['@e'])])
            g.at('ret', exit=True)
            g.edge('w', 't').edge('t', 'ret')
            g.metadata.update(dataflowFacts=2, locationSets=sets)
            self.assertEqual(_rel(g.load()), set())

    def test_a_set_with_a_local_is_rejected(self):
        g = example()
        g.metadata.update(dataflowFacts=2, locationSets={'s0': ['l:i']})
        with self.assertRaises(ValueError):
            g.load()

    def test_a_library_call_that_may_write_anything_through_a_set(self):
        # p calls the library, which may call back into anything (ANY in the callbacks' set): it
        # may write val, so the loop is relevant, as with the set expanded
        for sets in ({'cb': ['*', 'f:f:int']}, {'cb': ['f:f:int', '@any'], 'any': ['*']}):
            g = example({'dataflow': [(['g:lib', '@cb'], ['l:i', '@cb'])]})
            g.metadata.update(dataflowFacts=2, locationSets=sets)
            self.assertEqual(irrelevant(g.load()), set())
        g = example({'dataflow': [(['g:lib', '@cb'], ['l:i', '@cb'])]})
        g.metadata.update(dataflowFacts=2, locationSets={'cb': ['f:f:int', 'g:lib']})
        self.assertEqual(irrelevant(g.load()), {'h', 'b'})

    def test_a_set_read_by_the_assert_makes_what_its_writers_read_relevant(self):
        # p writes the set from l:i; the assert reads the set (through a call reading it): all of
        # it, so l:i becomes relevant, and a set nobody relevant reads leaves l:i irrelevant
        def reads(read):
            def extra(g):
                g.nodes[[n['id'] for n in g.nodes].index('ae')]['dataflow'] = [[['l:e'], read]]
            return extra
        for read, relevant in ((['@cb'], True), (['f:g:int'], True), (['f:h:int'], False), (['@other'], False)):
            g = example({'dataflow': [(['g:out', '@cb'], ['l:i'])]}, reads(read))
            g.metadata.update(dataflowFacts=2, locationSets={'cb': ['f:f:int', 'f:g:int'], 'other': ['f:h:int']})
            g = g.load()
            self.assertEqual('main|l:i' in _rel(g), relevant, read)
            self.assertFalse(any(l.startswith('\0') for l in _rel(g)), 'a hub in the relevant locations')
            if relevant:
                self.assertTrue({'f:f:int', 'f:g:int'} <= _rel(g) or read == ['f:g:int'])


if __name__ == '__main__':
    unittest.main()
