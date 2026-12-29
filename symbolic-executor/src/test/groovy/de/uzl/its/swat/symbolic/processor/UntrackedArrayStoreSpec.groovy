package de.uzl.its.swat.symbolic.processor

import de.uzl.its.swat.symbolic.instruction.BASTORE
import de.uzl.its.swat.symbolic.instruction.CASTORE
import de.uzl.its.swat.symbolic.instruction.DASTORE
import de.uzl.its.swat.symbolic.instruction.FASTORE
import de.uzl.its.swat.symbolic.instruction.IASTORE
import de.uzl.its.swat.symbolic.instruction.Instruction
import de.uzl.its.swat.symbolic.instruction.LASTORE
import de.uzl.its.swat.symbolic.instruction.NOP
import de.uzl.its.swat.symbolic.instruction.SASTORE
import de.uzl.its.swat.symbolic.value.Value
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.DoubleValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.FloatValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.ByteValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.CharValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.LongValue
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.ShortValue
import de.uzl.its.swat.symbolic.value.reference.ObjectValue
import de.uzl.its.swat.thread.ThreadHandler
import spock.lang.Unroll

/**
 * A value stored into a primitive array SWAT does not track (its shadow is a plain ObjectValue)
 * is dropped, and a later load of the element is concrete. A symbolic value stored there must
 * record a symbolic context loss (else {@code u[i] = x; if (u[i] > 5)} is a concrete branch and
 * the path could end SAFE); a concrete value, or a store into a null array (an NPE, nothing is
 * stored), must not.
 */
class UntrackedArrayStoreSpec extends BaseSymbolicInstructionProcessorSpec {

    @Unroll
    def "#op of a #kind value into #array records context loss: #loss"() {
        given:
        // The class of the other processor specs: a new class index would shift their iids
        def ctx = setupTestContext("de.uzl.its.swat.test.TestClass", "main")
        int address = array == "a null array" ? ObjectValue.ADDRESS_NULL : 4711
        pushOperand(new ObjectValue(solverContext, "[" + desc, new IntValue(solverContext, 0), address))
        pushOperand(new IntValue(solverContext, 0))
        Value val = valueOf(desc)
        if (kind == "symbolic") {
            val.MAKE_SYMBOLIC()
        }
        pushOperand(val, desc == "J" || desc == "D")
        long base = ((long) ctx.classIndex << 35) | ((long) ctx.methodIdx << 24)
        Instruction inst = create(op, base | 1)
        ThreadHandler.setCurrentInstruction(ctx.threadId, inst)

        when:
        new SymbolicInstructionProcessor().processInstruction(new NOP(base | 2))

        then:
        ThreadHandler.getSymbolicTraceHandler(ctx.threadId).symbolicTrace.symbolicContextLoss == loss

        where:
        op        | desc | kind       | array              || loss
        "IASTORE" | "I"  | "symbolic" | "an untracked one" || true
        "IASTORE" | "I"  | "concrete" | "an untracked one" || false
        "IASTORE" | "I"  | "symbolic" | "a null array"     || false
        "BASTORE" | "B"  | "symbolic" | "an untracked one" || true
        "BASTORE" | "B"  | "concrete" | "an untracked one" || false
        "CASTORE" | "C"  | "symbolic" | "an untracked one" || true
        "SASTORE" | "S"  | "symbolic" | "an untracked one" || true
        "LASTORE" | "J"  | "symbolic" | "an untracked one" || true
        "LASTORE" | "J"  | "concrete" | "an untracked one" || false
        "FASTORE" | "F"  | "symbolic" | "an untracked one" || true
        "DASTORE" | "D"  | "symbolic" | "an untracked one" || true
        "DASTORE" | "D"  | "concrete" | "an untracked one" || false
    }

    private Value valueOf(String desc) {
        switch (desc) {
            case "I": return new IntValue(solverContext, 7)
            case "B": return new ByteValue(solverContext, (byte) 7)
            case "C": return new CharValue(solverContext, (char) 7)
            case "S": return new ShortValue(solverContext, (short) 7)
            case "J": return new LongValue(solverContext, 7L)
            case "F": return new FloatValue(solverContext, 7.0f)
            case "D": return new DoubleValue(solverContext, 7.0d)
        }
        throw new IllegalArgumentException(desc)
    }

    private static Instruction create(String op, long iid) {
        switch (op) {
            case "IASTORE": return new IASTORE(iid)
            case "BASTORE": return new BASTORE(iid)
            case "CASTORE": return new CASTORE(iid)
            case "SASTORE": return new SASTORE(iid)
            case "LASTORE": return new LASTORE(iid)
            case "FASTORE": return new FASTORE(iid)
            case "DASTORE": return new DASTORE(iid)
        }
        throw new IllegalArgumentException(op)
    }
}
