package de.uzl.its.swat.symbolic.summary

import de.uzl.its.cfg.loops.LoopSummaries
import de.uzl.its.swat.symbolic.shadow.Frame
import de.uzl.its.swat.symbolic.shadow.ShadowContext
import de.uzl.its.swat.symbolic.trace.BranchElement
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue
import org.objectweb.asm.Opcodes
import org.sosy_lab.common.ShutdownManager
import org.sosy_lab.common.configuration.Configuration
import org.sosy_lab.common.log.BasicLogManager
import org.sosy_lab.java_smt.SolverContextFactory
import org.sosy_lab.java_smt.api.BitvectorFormulaManager
import org.sosy_lab.java_smt.api.BooleanFormula
import org.sosy_lab.java_smt.api.SolverContext
import spock.lang.Shared
import spock.lang.Specification

/**
 * The Merger on a hand-built frame: a diamond's branch is flagged merged only once its join is
 * reached and the merge is in place, and a call that drops a merged value (Merger.concretized)
 * undoes the summaries it depends on.
 */
class MergerSpec extends Specification {

    static final long DIAMOND = 0x7000_0001L
    static final long HEAD = 0x7000_0002L
    static final long BACK = 0x7000_0003L
    static final long BIG = 0x7000_0004L
    static final int BIG_JOIN = 8
    static final int JOIN = 7

    @Shared SolverContext context
    @Shared BitvectorFormulaManager bv

    ShadowContext stack
    Frame frame
    Merger merger

    def setupSpec() {
        context = SolverContextFactory.createSolverContext(
                Configuration.defaultConfiguration(),
                BasicLogManager.create(Configuration.defaultConfiguration()),
                ShutdownManager.create().getNotifier(),
                SolverContextFactory.Solvers.Z3)
        bv = context.getFormulaManager().getBitvectorFormulaManager()
        // if (x < 5) c++ (javac: IF_ICMPGE join; IINC c 1; join:), x in slot 0, c in slot 2
        SummaryProbes.register(DIAMOND, new LoopSummaries.Diamond(
                [new LoopSummaries.Op(Opcodes.IINC, 2, 1)], [], JOIN, 0))
        // for (i = 0; i < n; i++) s += 4; n in slot 0, i in slot 2, s in slot 3
        def loop = new LoopSummaries.CountingLoop(2, 1, 0, 0, true, [2: 1, 3: 4], [:], true, false)
        SummaryProbes.register(HEAD, loop)
        SummaryProbes.register(BACK, new LoopSummaries.BackEdge(loop))
        // s > 8 ? 1 : 0 (javac: ILOAD s; BIPUSH 8; IF_ICMPLE L; ICONST_1; GOTO J; L: ICONST_0; J:)
        SummaryProbes.register(BIG, new LoopSummaries.Diamond(
                [new LoopSummaries.Op(Opcodes.LDC, 1, 0)], [new LoopSummaries.Op(Opcodes.LDC, 0, 0)], BIG_JOIN, 1))
    }

    def cleanupSpec() {
        context.close()
    }

    def setup() {
        stack = new ShadowContext()
        frame = new Frame("C", "m", 1)
        stack.pushFrame(frame)
        merger = new Merger(stack)
    }

    private IntValue symbolic(String name, int concrete) {
        new IntValue(context, concrete, bv.makeVariable(32, name))
    }

    private IntValue concrete(int c) {
        new IntValue(context, c)
    }

    private static BranchElement branch(boolean taken, BooleanFormula constraint, long iid) {
        new BranchElement(taken, constraint, iid)
    }

    /** Runs the diamond's if with x = 0 (it falls through), up to its join. */
    private BranchElement diamondUpToJoin(IntValue x) {
        frame.setLocal(0, x)
        frame.setLocal(1, concrete(5))
        frame.setLocal(2, concrete(0))
        BooleanFormula jumps = bv.greaterOrEquals(x.formula, bv.makeBitvector(32, 5), true)
        def b = branch(false, context.getFormulaManager().getBooleanFormulaManager().not(jumps), DIAMOND)
        merger.atBranch(DIAMOND, false, jumps, b, context)
        frame.setLocal(2, concrete(1)) // the fall-through side ran: c++
        return b
    }

    def "a diamond whose join is never reached keeps its constraint"() {
        when:
        def b = diamondUpToJoin(symbolic("x", 0))

        then:
        !b.merged
    }

    def "at its join a diamond's branch is flagged merged and the local gets the merge"() {
        when:
        def b = diamondUpToJoin(symbolic("x", 0))
        merger.atJoin(JOIN)

        then:
        b.merged
        (frame.getLocal(2) as IntValue).concrete == 1
        context.getFormulaManager().extractVariables((frame.getLocal(2) as IntValue).formula).containsKey("x")
    }

    def "a diamond whose execution differs from the summary is not merged, and keeps a fact's flag"() {
        when:
        def b = diamondUpToJoin(symbolic("x", 0))
        b.setMerged(preset)
        frame.setLocal(2, concrete(9)) // not what the summary computes
        merger.atJoin(JOIN)

        then:
        b.merged == preset
        (frame.getLocal(2) as IntValue).concrete == 9

        where:
        preset << [false, true]
    }

    def "a dropped value computed from a merged one undoes the summary; an unrelated one does not"() {
        given:
        def b = diamondUpToJoin(symbolic("x", 0))
        merger.atJoin(JOIN)
        def merged = frame.getLocal(2) as IntValue

        when:
        merger.concretized([symbolic("y", 3)])

        then:
        b.merged

        when:
        merger.concretized([merged.IADD(concrete(1))])

        then:
        !b.merged
    }

    /** Runs the counting loop with n = 2 to its exit; {@code during} runs in the second iteration. */
    private List<BranchElement> countingLoop(Closure during = {}) {
        IntValue n = symbolic("n", 2)
        frame.setLocal(1, concrete(0))
        frame.setLocal(0, n)
        frame.setLocal(2, concrete(0))
        frame.setLocal(3, concrete(0))
        def exits = bv.greaterOrEquals(concrete(0).formula, n.formula, true)
        def branches = []
        for (int k = 0; k < 2; k++) {
            def b = branch(false, exits, HEAD)
            branches << b
            merger.atBranch(HEAD, false, exits, b, context)
            if (k == 1) {
                during()
            }
            frame.setLocal(2, concrete(k + 1))
            frame.setLocal(3, concrete(4 * (k + 1)))
            merger.atGoto(BACK)
        }
        def last = branch(true, exits, HEAD)
        branches << last
        merger.atBranch(HEAD, true, exits, last, context)
        return branches
    }

    def "a counting loop's branches are flagged at its exit, with closed forms"() {
        when:
        def branches = countingLoop()

        then:
        branches.every { it.merged }
        (frame.getLocal(3) as IntValue).concrete == 8
        context.getFormulaManager().extractVariables((frame.getLocal(3) as IntValue).formula).containsKey("n")

        when: "its closed form reaches a call that drops it"
        merger.concretized([frame.getLocal(3)])

        then:
        branches.every { !it.merged }
    }

    def "a counting loop whose bound is dropped while it runs is not summarized"() {
        when:
        def branches = countingLoop { merger.concretized([symbolic("n", 2)]) }

        then:
        branches.every { !it.merged }
        (frame.getLocal(3) as IntValue).concrete == 8
        context.getFormulaManager().extractVariables((frame.getLocal(3) as IntValue).formula).isEmpty()
    }

    def "a dropped comparison of a closed form undoes the comparison's diamond, not the loop"() {
        given: "the loop (s = 8), then s > 8 ? 1 : 0 on the stack"
        def loop = countingLoop()
        def s = frame.getLocal(3) as IntValue
        BooleanFormula jumps = bv.lessOrEquals(s.formula, bv.makeBitvector(32, 8), true)
        def big = branch(true, jumps, BIG)
        merger.atBranch(BIG, true, jumps, big, context)
        frame.operandStack.add(concrete(0)) // the jump side ran: ICONST_0
        merger.atJoin(BIG_JOIN)
        def top = frame.peek() as IntValue

        expect:
        big.merged
        loop.every { it.merged }

        when: "the comparison is assumed"
        merger.concretized([top])

        then: "its condition is a constraint again; under it the value is the constant 0"
        !big.merged
        loop.every { it.merged }

        when: "the closed form itself is dropped"
        merger.concretized([s])

        then:
        loop.every { !it.merged }
    }

    def "undoAll unflags everything"() {
        when:
        def b = diamondUpToJoin(symbolic("x", 0))
        merger.atJoin(JOIN)
        def branches = countingLoop()
        merger.undoAll()

        then:
        !b.merged
        branches.every { !it.merged }
    }
}
