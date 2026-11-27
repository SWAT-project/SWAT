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
 * reached and the merge is in place.
 */
class MergerSpec extends Specification {

    static final long DIAMOND = 0x7000_0001L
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
}
