package de.uzl.its.swat.instrument.instruction;

import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.TrackingGuard;
import de.uzl.its.swat.common.exceptions.InstrumentationException;
import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.coverage.BranchCoverage;
import de.uzl.its.swat.instrument.GlobalStateForInstrumentation;
import de.uzl.its.swat.instrument.TryCatchBlock;
import de.uzl.its.swat.instrument.Utils;
import de.uzl.its.swat.metadata.ClassDepot;
import de.uzl.its.swat.symbolic.loopstate.LoopHeadProbes;
import de.uzl.its.swat.symbolic.summary.SummaryProbes;
import de.uzl.its.cfg.loops.LoopSummaries;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import de.uzl.its.swat.metadata.ClassDepotInstrumentation;
import org.objectweb.asm.*;

/** A visitor to visit a Java method */
public class InstructionMethodAdapter extends MethodVisitor implements Opcodes {
    boolean isInit;
    boolean isStatic;
    boolean isSuperInitCalled;
    boolean calledNew = false;
    private boolean seenCode = false;

    private final GlobalStateForInstrumentation instrumentationState;
    private final ClassDepotInstrumentation classDepot = ClassDepot.getInstrumentationInstance();
    private final String methodName;
    private final String desc;
    private final String owner;
    // private final String parentCname;
    private long clinitInvokeId = -1;

    List<String> setFieldMethods = Arrays.asList("set", "setBoolean", "setByte", "setChar", "setDouble",
            "setFloat", "setInt", "setLong", "setShort");
    List<String> getFieldMethods = Arrays.asList("get", "getBoolean", "getByte", "getChar", "getDouble",
            "getFloat", "getInt", "getLong", "getShort");

    private final Config config = Config.instance();

    /**
     * Constructor that calls the super from the default MethodVisitor and sets some locals
     *
     * @param mv The MethodVisitor that should be used
     * @param isInit Determines if the method is an initializer method
     * @param instrumentationState The current state of instrumentation
     * @param methodName The Method name
     */
    public InstructionMethodAdapter(
            MethodVisitor mv,
            boolean isInit,
            boolean isStatic,
            GlobalStateForInstrumentation instrumentationState,
            String methodName,
            String desc,
            String owner) {
        super(ASM9, mv);
        this.isInit = isInit;
        this.isStatic = isStatic;
        this.isSuperInitCalled = false;

        this.instrumentationState = instrumentationState;
        this.methodName = methodName;
        this.owner = owner;
        this.desc = desc;
    }

    /** The current source line, and how many instructions of each kind each line has had (see BranchKeys). */
    private int line = -1;
    private final java.util.Map<String, Integer> keyOrdinals = new java.util.HashMap<>();

    /**
     * Names the instruction being visited for the trace (see {@link de.uzl.its.swat.instrument.BranchKeys}):
     * every instruction that reports a branch or pushes a frame. Called before its instrumentation
     * allocates its iid.
     */
    /** Hand-written irrelevance facts (user facts, see de.uzl.its.swat.facts.UserFacts): of the class, the method, the open region. */
    private String classFact = null;
    private String methodFact = null;
    private String regionFact = null;

    public void setClassFact(String fact) {
        classFact = fact;
    }

    @Override
    public org.objectweb.asm.AnnotationVisitor visitAnnotation(String adesc, boolean visible) {
        if (config.isUserFacts() && de.uzl.its.swat.facts.UserFacts.IRRELEVANT.equals(adesc)) {
            methodFact = "@Irrelevant " + owner + "." + methodName + desc;
        }
        if (config.isUserFacts() && de.uzl.its.swat.facts.UserFacts.NOT_CALLED_BACK.equals(adesc)) {
            de.uzl.its.swat.facts.UserFacts.registerNotCalledBack(de.uzl.its.swat.common.Util.formatClassName(owner),
                    de.uzl.its.swat.common.Util.formatMethodName(owner, methodName, desc));
        }
        return super.visitAnnotation(adesc, visible);
    }

    /** Opens or closes a Swat.beginIrrelevant/endIrrelevant region at a call to the markers. */
    private void markRegion(String calledOwner, String name, String calledDesc) {
        if (!config.isUserFacts() || !calledOwner.equals(de.uzl.its.swat.facts.UserFacts.SWAT) || !calledDesc.equals("()V")) {
            return;
        }
        if (name.equals("beginIrrelevant")) {
            regionFact = "Swat.beginIrrelevant " + owner + "." + methodName + desc + " line " + line;
        } else if (name.equals("endIrrelevant")) {
            regionFact = null;
        }
    }

    private void nameInstruction(String kind) {
        if (owner.startsWith("de/uzl/its/swat/")) {
            return; // SWAT's helpers: the graph has their branches inline in the caller, without keys
        }
        String fact = regionFact != null ? regionFact : methodFact != null ? methodFact : classFact;
        if (fact != null) {
            instrumentationState.setPendingFact(fact);
        }
        String group = line + "|" + kind;
        int ordinal = keyOrdinals.merge(group, 1, Integer::sum) - 1;
        instrumentationState.setPendingKey(owner + "." + methodName + desc + "|" + group + "|" + ordinal);
    }

    private static String branchKindOf(int opcode) {
        if ((opcode >= IALOAD && opcode <= SALOAD) || (opcode >= IASTORE && opcode <= SASTORE)) {
            return "arr";
        }
        if (opcode == IDIV || opcode == IREM || opcode == LDIV || opcode == LREM) {
            return "div";
        }
        return null;
    }

    /** Starts the visit of the method's code, if any (i.e. non abstract method). */
    @Override
    public void visitCode() {
        GlobalStateForInstrumentation.instance.setActiveInstrumentation(true);
        seenCode = true;
        // ToDo: Understand why or whether visitCode at the beginning is correct (rather than at the
        // end)
        mv.visitCode();

        long mIdx = ClassDepot.getInstrumentationInstance().getMethodIdxForInstrumentation(owner, methodName, desc);
        instrumentationState.setMid(mIdx);

        if (methodName.equals("<clinit>")) {
            if (config.isLoopStateMatching() && !owner.startsWith("de/uzl/its/swat/")) {
                LoopHeadProbes.emitClassInit(mv, owner);
            }
            int cIdx = classDepot.getClassIndex(this.owner);
            String clinit_desc = "(JIJ)V"; // (long iid, int cIdx, long invokeId)
            addJpushInsn(mv, instrumentationState.incAndGetId());
            addBipushInsn(mv, cIdx);
            clinitInvokeId = instrumentationState.incAndGetInvokeId();
            addJpushInsn(mv, clinitInvokeId);
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "CLINIT",
                    clinit_desc,
                    false);

        } else {
            addSpecialInsn(mv, 0);
        }
    }

    private static void addJpushInsn(MethodVisitor mv, long val) {
        Utils.addJpushInsn(mv, val);
    }

    /** The method's loop heads (see LoopHeadProbes), by the label that starts each. */
    private java.util.Map<Label, LoopHeadProbes.Head> loopHeads = java.util.Map.of();

    public void setLoopHeads(java.util.Map<Label, LoopHeadProbes.Head> loopHeads) {
        this.loopHeads = loopHeads;
    }

    /**
     * The method's call sites with loop facts (see LoopHeadProbes), by their ordinal among its
     * method calls; the calls seen so far; and the site of the call being instrumented.
     */
    private java.util.Map<Integer, LoopHeadProbes.Call> loopCalls = java.util.Map.of();
    private int callOrdinal = 0;
    private LoopHeadProbes.Call loopCall;

    public void setLoopCalls(java.util.Map<Integer, LoopHeadProbes.Call> loopCalls) {
        this.loopCalls = loopCalls;
    }

    /**
     * The method's loop summaries (see SummaryProbes): plans by jump ordinal, join ids by label; and
     * the jumps seen so far.
     */
    private java.util.Map<Integer, LoopSummaries.Plan> summaryPlans = java.util.Map.of();
    private java.util.Map<Label, Integer> summaryJoins = java.util.Map.of();
    private int jumpOrdinal = 0;

    public void setLoopSummaries(java.util.Map<Integer, LoopSummaries.Plan> plans, java.util.Map<Label, Integer> joins) {
        this.summaryPlans = plans;
        this.summaryJoins = joins;
    }

    /**
     * At a loop head, probes the state; at a join, merges the pending diamonds. The probes go
     * through the processor like instructions, so the symbolic execution, which lags one instruction
     * behind, handles them once the jump that led here has been recorded.
     */
    @Override
    public void visitLabel(Label label) {
        super.visitLabel(label);
        LoopHeadProbes.Head head = loopHeads.get(label);
        if (head != null) {
            LoopHeadProbes.emitProbe(mv, config.getInstrumentationDispatcher(), instrumentationState.incAndGetId(), head);
        }
        Integer join = summaryJoins.get(label);
        if (join != null) {
            SummaryProbes.emitJoinProbe(mv, config.getInstrumentationDispatcher(), instrumentationState.incAndGetId(), join);
        }
    }
    /** Push a value onto the stack. */
    private static void addBipushInsn(MethodVisitor mv, int val) {
        Utils.addBipushInsn(mv, val);
    }

    /** Add a GETVALUE call to synchronize the top stack with that of the symbolic stack. */
    private void addValueReadInsn(MethodVisitor mv, String desc, String methodNamePrefix) {
        Utils.addValueReadInsn(mv, desc, methodNamePrefix);
    }

    /** Add a special probe instruction. */
    private void addSpecialInsn(MethodVisitor mv, int val) {
        Utils.addSpecialInsn(mv, val);
    }

    private void addInsn(MethodVisitor mv, String insn, boolean exception, int opcode) {
        String desc = "(J)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        mv.visitMethodInsn(INVOKESTATIC, config.getInstrumentationDispatcher(), insn, desc, false);
        mv.visitInsn(opcode);
    }

    /** Add var insn and its instrumentation code. */
    private void addVarInsn(MethodVisitor mv, int var, String insn, int opcode) {
        String desc = "(JI)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addBipushInsn(mv, var);
        mv.visitMethodInsn(INVOKESTATIC, config.getInstrumentationDispatcher(), insn, desc, false);

        mv.visitVarInsn(opcode, var);
    }

    private void addTypeInsn(MethodVisitor mv, String type, int opcode, String name) {
        String desc = "(JLjava/lang/String;)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        mv.visitLdcInsn(type);
        mv.visitMethodInsn(INVOKESTATIC, config.getInstrumentationDispatcher(), name, desc, false);
        mv.visitTypeInsn(opcode, type);
    }

    /**
     * Visits a line number declaration.
     *
     * @param lineNumber- a line number. This number refers to the source file from which the class
     *     was compiled.
     * @param label- the first instruction corresponding to this line number.
     */
    @Override
    public void visitLineNumber(int lineNumber, Label label) {
        line = lineNumber;
        mv.visitLineNumber(lineNumber, label);
    }

    /**
     * Visits a zero operand instruction.
     *
     * @param opcode - the opcode of the instruction to be visited. This opcode is either NOP,
     *     ACONST_NULL, ICONST_M1, ICONST_0, ICONST_1, ICONST_2, ICONST_3, ICONST_4, ICONST_5,
     *     LCONST_0, LCONST_1, FCONST_0, FCONST_1, FCONST_2, DCONST_0, DCONST_1, IALOAD, LALOAD,
     *     FALOAD, DALOAD, AALOAD, BALOAD, CALOAD, SALOAD, IASTORE, LASTORE, FASTORE, DASTORE,
     *     AASTORE, BASTORE, CASTORE, SASTORE, POP, POP2, DUP, DUP_X1, DUP_X2, DUP2, DUP2_X1,
     *     DUP2_X2, SWAP, IADD, LADD, FADD, DADD, ISUB, LSUB, FSUB, DSUB, IMUL, LMUL, FMUL, DMUL,
     *     IDIV, LDIV, FDIV, DDIV, IREM, LREM, FREM, DREM, INEG, LNEG, FNEG, DNEG, ISHL, LSHL, ISHR,
     *     LSHR, IUSHR, LUSHR, IAND, LAND, IOR, LOR, IXOR, LXOR, I2L, I2F, I2D, L2I, L2F, L2D, F2I,
     *     F2L, F2D, D2I, D2L, D2F, I2B, I2C, I2S, LCMP, FCMPL, FCMPG, DCMPL, DCMPG, IRETURN,
     *     LRETURN, FRETURN, DRETURN, ARETURN, RETURN, ARRAYLENGTH, ATHROW, MONITORENTER, or
     *     MONITOREXIT.
     */
    @Override
    public void visitInsn(int opcode) {
        String kind = branchKindOf(opcode);
        if (kind != null) {
            nameInstruction(kind);
        }
        boolean ex;
        switch (opcode) {
            case NOP:
                ex = false;
                addInsn(mv, "NOP", ex, opcode);
                break;
            case ACONST_NULL:
                ex = false;
                addInsn(mv, "ACONST_NULL", ex, opcode);
                break;
            case ICONST_M1:
                ex = false;
                addInsn(mv, "ICONST_M1", ex, opcode);
                break;
            case ICONST_0:
                ex = false;
                addInsn(mv, "ICONST_0", ex, opcode);
                break;
            case ICONST_1:
                ex = false;
                addInsn(mv, "ICONST_1", ex, opcode);
                break;
            case ICONST_2:
                ex = false;
                addInsn(mv, "ICONST_2", ex, opcode);
                break;
            case ICONST_3:
                ex = false;
                addInsn(mv, "ICONST_3", ex, opcode);
                break;
            case ICONST_4:
                ex = false;
                addInsn(mv, "ICONST_4", ex, opcode);
                break;
            case ICONST_5:
                ex = false;
                addInsn(mv, "ICONST_5", ex, opcode);
                break;
            case LCONST_0:
                ex = false;
                addInsn(mv, "LCONST_0", ex, opcode);
                break;
            case LCONST_1:
                ex = false;
                addInsn(mv, "LCONST_1", ex, opcode);
                break;
            case FCONST_0:
                ex = false;
                addInsn(mv, "FCONST_0", ex, opcode);
                break;
            case FCONST_1:
                ex = false;
                addInsn(mv, "FCONST_1", ex, opcode);
                break;
            case FCONST_2:
                ex = false;
                addInsn(mv, "FCONST_2", ex, opcode);
                break;
            case DCONST_0:
                ex = false;
                addInsn(mv, "DCONST_0", ex, opcode);
                break;
            case DCONST_1:
                ex = false;
                addInsn(mv, "DCONST_1", ex, opcode);
                break;
            case IALOAD:
                ex = true;
                addInsn(mv, "IALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "I", "GETVALUE_");
                break;
            case LALOAD:
                ex = true;
                addInsn(mv, "LALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "J", "GETVALUE_");
                break;
            case FALOAD:
                ex = true;
                addInsn(mv, "FALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "F", "GETVALUE_");
                break;
            case DALOAD:
                ex = true;
                addInsn(mv, "DALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "D", "GETVALUE_");
                break;
            case AALOAD:
                ex = true;
                addInsn(mv, "AALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "Ljava/lang/Object;", "GETVALUE_");
                break;
            case BALOAD:
                ex = true;
                addInsn(mv, "BALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "B", "GETVALUE_");
                break;
            case CALOAD:
                ex = true;
                addInsn(mv, "CALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "C", "GETVALUE_");
                break;
            case SALOAD:
                ex = true;
                addInsn(mv, "SALOAD", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "S", "GETVALUE_");
                break;
            case IASTORE:
                ex = true;
                addInsn(mv, "IASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case LASTORE:
                ex = true;
                addInsn(mv, "LASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case FASTORE:
                ex = true;
                addInsn(mv, "FASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case DASTORE:
                ex = true;
                addInsn(mv, "DASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case AASTORE:
                ex = true;
                addInsn(mv, "AASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case BASTORE:
                ex = true;
                addInsn(mv, "BASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case CASTORE:
                ex = true;
                addInsn(mv, "CASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case SASTORE:
                ex = true;
                addInsn(mv, "SASTORE", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case POP:
                ex = false;
                addInsn(mv, "POP", ex, opcode);
                break;
            case POP2:
                ex = false;
                addInsn(mv, "POP2", ex, opcode);
                break;
            case DUP:
                ex = false;
                addInsn(mv, "DUP", ex, opcode);
                break;
            case DUP_X1:
                ex = false;
                addInsn(mv, "DUP_X1", ex, opcode);
                break;
            case DUP_X2:
                ex = false;
                addInsn(mv, "DUP_X2", ex, opcode);
                break;
            case DUP2:
                ex = false;
                addInsn(mv, "DUP2", ex, opcode);
                break;
            case DUP2_X1:
                ex = false;
                addInsn(mv, "DUP2_X1", ex, opcode);
                break;
            case DUP2_X2:
                ex = false;
                addInsn(mv, "DUP2_X2", ex, opcode);
                break;
            case SWAP:
                ex = false;
                addInsn(mv, "SWAP", ex, opcode);
                break;
            case IADD:
                ex = false;
                addInsn(mv, "IADD", ex, opcode);
                break;
            case LADD:
                ex = false;
                addInsn(mv, "LADD", ex, opcode);
                break;
            case FADD:
                ex = false;
                addInsn(mv, "FADD", ex, opcode);
                break;
            case DADD:
                ex = false;
                addInsn(mv, "DADD", ex, opcode);
                break;
            case ISUB:
                ex = false;
                addInsn(mv, "ISUB", ex, opcode);
                break;
            case LSUB:
                ex = false;
                addInsn(mv, "LSUB", ex, opcode);
                break;
            case FSUB:
                ex = false;
                addInsn(mv, "FSUB", ex, opcode);
                break;
            case DSUB:
                ex = false;
                addInsn(mv, "DSUB", ex, opcode);
                break;
            case IMUL:
                ex = false;
                addInsn(mv, "IMUL", ex, opcode);
                break;
            case LMUL:
                ex = false;
                addInsn(mv, "LMUL", ex, opcode);
                break;
            case FMUL:
                ex = false;
                addInsn(mv, "FMUL", ex, opcode);
                break;
            case DMUL:
                ex = false;
                addInsn(mv, "DMUL", ex, opcode);
                break;
            case IDIV:
                ex = true;
                addInsn(mv, "IDIV", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case LDIV:
                ex = true;
                addInsn(mv, "LDIV", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case FDIV:
                ex = false;
                addInsn(mv, "FDIV", ex, opcode);
                break;
            case DDIV:
                ex = false;
                addInsn(mv, "DDIV", ex, opcode);
                break;
            case IREM:
                ex = true;
                addInsn(mv, "IREM", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case LREM:
                ex = true;
                addInsn(mv, "LREM", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case FREM:
                ex = false;
                addInsn(mv, "FREM", ex, opcode);
                break;
            case DREM:
                ex = false;
                addInsn(mv, "DREM", ex, opcode);
                break;
            case INEG:
                ex = false;
                addInsn(mv, "INEG", ex, opcode);
                break;
            case LNEG:
                ex = false;
                addInsn(mv, "LNEG", ex, opcode);
                break;
            case FNEG:
                ex = false;
                addInsn(mv, "FNEG", ex, opcode);
                break;
            case DNEG:
                ex = false;
                addInsn(mv, "DNEG", ex, opcode);
                break;
            case ISHL:
                ex = false;
                addInsn(mv, "ISHL", ex, opcode);
                break;
            case LSHL:
                ex = false;
                addInsn(mv, "LSHL", ex, opcode);
                break;
            case ISHR:
                ex = false;
                addInsn(mv, "ISHR", ex, opcode);
                break;
            case LSHR:
                ex = false;
                addInsn(mv, "LSHR", ex, opcode);
                break;
            case IUSHR:
                ex = false;
                addInsn(mv, "IUSHR", ex, opcode);
                break;
            case LUSHR:
                ex = false;
                addInsn(mv, "LUSHR", ex, opcode);
                break;
            case IAND:
                ex = false;
                addInsn(mv, "IAND", ex, opcode);
                break;
            case LAND:
                ex = false;
                addInsn(mv, "LAND", ex, opcode);
                break;
            case IOR:
                ex = false;
                addInsn(mv, "IOR", ex, opcode);
                break;
            case LOR:
                ex = false;
                addInsn(mv, "LOR", ex, opcode);
                break;
            case IXOR:
                ex = false;
                addInsn(mv, "IXOR", ex, opcode);
                break;
            case LXOR:
                ex = false;
                addInsn(mv, "LXOR", ex, opcode);
                break;
            case I2L:
                ex = false;
                addInsn(mv, "I2L", ex, opcode);
                break;
            case I2F:
                ex = false;
                addInsn(mv, "I2F", ex, opcode);
                break;
            case I2D:
                ex = false;
                addInsn(mv, "I2D", ex, opcode);
                break;
            case L2I:
                ex = false;
                addInsn(mv, "L2I", ex, opcode);
                break;
            case L2F:
                ex = false;
                addInsn(mv, "L2F", ex, opcode);
                break;
            case L2D:
                ex = false;
                addInsn(mv, "L2D", ex, opcode);
                break;
            case F2I:
                ex = false;
                addInsn(mv, "F2I", ex, opcode);
                break;
            case F2L:
                ex = false;
                addInsn(mv, "F2L", ex, opcode);
                break;
            case F2D:
                ex = false;
                addInsn(mv, "F2D", ex, opcode);
                break;
            case D2I:
                ex = false;
                addInsn(mv, "D2I", ex, opcode);
                break;
            case D2L:
                ex = false;
                addInsn(mv, "D2L", ex, opcode);
                break;
            case D2F:
                ex = false;
                addInsn(mv, "D2F", ex, opcode);
                break;
            case I2B:
                ex = false;
                addInsn(mv, "I2B", ex, opcode);
                break;
            case I2C:
                ex = false;
                addInsn(mv, "I2C", ex, opcode);
                break;
            case I2S:
                ex = false;
                addInsn(mv, "I2S", ex, opcode);
                break;
            case LCMP:
                ex = false;
                addInsn(mv, "LCMP", ex, opcode);
                break;
            case FCMPL:
                ex = false;
                addInsn(mv, "FCMPL", ex, opcode);
                break;
            case FCMPG:
                ex = false;
                addInsn(mv, "FCMPG", ex, opcode);
                break;
            case DCMPL:
                ex = false;
                addInsn(mv, "DCMPL", ex, opcode);
                break;
            case DCMPG:
                ex = false;
                addInsn(mv, "DCMPG", ex, opcode);
                break;
            case IRETURN:
                ex = true;
                addInsn(mv, "IRETURN", ex, opcode);
                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case LRETURN:
                ex = true;
                addInsn(mv, "LRETURN", ex, opcode);
                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case FRETURN:
                ex = true;
                addInsn(mv, "FRETURN", ex, opcode);
                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case DRETURN:
                ex = true;
                addInsn(mv, "DRETURN", ex, opcode);
                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case ARETURN:
                ex = true;
                addInsn(mv, "ARETURN", ex, opcode);
                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case RETURN:
                ex = true;
                // addInsn(mv, "RETURN", ex, opcode);
                String desc = "(J)V";
                addJpushInsn(mv, instrumentationState.incAndGetId());
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "RETURN", desc, false);
                if (methodName.equals("<clinit>")) {
                    addJpushInsn(mv, instrumentationState.incAndGetId());
                    addJpushInsn(mv, clinitInvokeId);
                    mv.visitMethodInsn(
                            INVOKESTATIC,
                            config.getInstrumentationDispatcher(),
                            "INVOKECLINIT_END",
                            "(JJ)V",
                            false);
                }
                mv.visitInsn(opcode);

                // addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case ARRAYLENGTH:
                ex = true;
                addInsn(mv, "ARRAYLENGTH", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "I", "GETVALUE_");
                break;
            case ATHROW:
                ex = true;
                addInsn(mv, "ATHROW", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case MONITORENTER:
                ex = true;
                addInsn(mv, "MONITORENTER", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case MONITOREXIT:
                ex = true;
                addInsn(mv, "MONITOREXIT", ex, opcode);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            default: throw new InstrumentationException("Unknown instruction opcode " + opcode);
        }
    }

    /**
     * Visits a local variable instruction. A local variable instruction is an instruction that
     * loads or stores the value of a local variable.
     *
     * @param opcode the opcode of the local variable instruction to be visited. This opcode is
     *     either ILOAD, LLOAD, FLOAD, DLOAD, ALOAD, ISTORE, LSTORE, FSTORE, DSTORE, ASTORE or RET.
     * @param var the operand of the instruction to be visited. This operand is the index of a local
     *     variable.
     */
    @Override
    public void visitVarInsn(int opcode, int var) {
        switch (opcode) {
            case ILOAD:
                addVarInsn(mv, var, "ILOAD", opcode);
                addValueReadInsn(mv, "I", "GETVALUE_");
                break;
            case LLOAD:
                addVarInsn(mv, var, "LLOAD", opcode);
                addValueReadInsn(mv, "J", "GETVALUE_");
                break;
            case FLOAD:
                addVarInsn(mv, var, "FLOAD", opcode);
                addValueReadInsn(mv, "F", "GETVALUE_");
                break;
            case DLOAD:
                addVarInsn(mv, var, "DLOAD", opcode);
                addValueReadInsn(mv, "D", "GETVALUE_");
                break;
            case ALOAD:
                addVarInsn(mv, var, "ALOAD", opcode);
                if (!(var == 0 && isInit && !isSuperInitCalled)) {
                    addValueReadInsn(mv, "Ljava/lang/Object;", "GETVALUE_");
                }
                break;
            case ISTORE:
                addVarInsn(mv, var, "ISTORE", opcode);
                break;
            case LSTORE:
                addVarInsn(mv, var, "LSTORE", opcode);
                break;
            case FSTORE:
                addVarInsn(mv, var, "FSTORE", opcode);
                break;
            case DSTORE:
                addVarInsn(mv, var, "DSTORE", opcode);
                break;
            case ASTORE:
                addVarInsn(mv, var, "ASTORE", opcode);
                break;
            case RET:
                addVarInsn(mv, var, "RET", opcode);
                break;
            default:
                throw new InstrumentationException("Unknown var insn");
        }
    }

    /**
     * Visits an instruction with a single int operand.
     *
     * @param opcode the opcode of the instruction to be visited. This opcode is either BIPUSH,
     *     SIPUSH or NEWARRAY.
     * @param operand the operand of the instruction to be visited. When opcode is BIPUSH, operand
     *     value should be between Byte.MIN_VALUE and Byte.MAX_VALUE. When opcode is SIPUSH, operand
     *     value should be between Short.MIN_VALUE and Short.MAX_VALUE. When opcode is NEWARRAY,
     *     operand value should be one of Opcodes.T_BOOLEAN, Opcodes.T_CHAR, Opcodes.T_FLOAT,
     *     Opcodes.T_DOUBLE, Opcodes.T_BYTE, Opcodes.T_SHORT, Opcodes.T_INT or Opcodes.T_LONG.
     */
    @Override
    public void visitIntInsn(int opcode, int operand) {
        if (opcode == NEWARRAY) {
            nameInstruction("newarr");
        }
        String desc = "(JI)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        switch (opcode) {
            case BIPUSH:
                addBipushInsn(mv, operand);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "BIPUSH", desc, false);
                break;
            case SIPUSH:
                addBipushInsn(mv, operand);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "SIPUSH", desc, false);
                break;
            case NEWARRAY:
                addBipushInsn(mv, operand);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "NEWARRAY",
                        desc,
                        false);
                mv.visitIntInsn(opcode, operand);
                addSpecialInsn(mv, 0); // for non-exceptional path
                return;
            default:
                throw new InstrumentationException("Unknown int instruction opcode " + opcode);
        }
        mv.visitIntInsn(opcode, operand);
    }

    /**
     * Visits a type instruction. A type instruction is an instruction that takes the internal name
     * of a class as parameter.
     *
     * @param opcode the opcode of the type instruction to be visited. This opcode is either NEW,
     *     ANEWARRAY, CHECKCAST or INSTANCEOF.
     * @param type the operand of the instruction to be visited. This operand must be the internal
     *     name of an object or array class (see Type.getInternalName()).
     */
    @Override
    public void visitTypeInsn(int opcode, String type) {
        switch (opcode) {
            case NEW:
                String desc = "(JLjava/lang/String;I)V";
                addJpushInsn(mv, instrumentationState.incAndGetId());
                mv.visitLdcInsn(type);
                int cIdx = classDepot.getClassIndex(type);
                addBipushInsn(mv, cIdx);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "NEW", desc, false);

                mv.visitTypeInsn(opcode, type);
                addSpecialInsn(mv, 0); // for non-exceptional path

                calledNew = true;
                break;
            case ANEWARRAY:
                nameInstruction("newarr");
                addTypeInsn(mv, type, opcode, "ANEWARRAY");
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case CHECKCAST:
                addTypeInsn(mv, type, opcode, "CHECKCAST");
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            case INSTANCEOF:
                addTypeInsn(mv, type, opcode, "INSTANCEOF");
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, "I", "GETVALUE_");
                break;
            default:
                throw new InstrumentationException("Unknown type instruction opcode " + opcode);
        }
    }

    /**
     * Visits a field instruction. A field instruction is an instruction that loads or stores the
     * value of a field of an object.
     *
     * @param opcode the opcode of the type instruction to be visited. This opcode is either
     *     GETSTATIC, PUTSTATIC, GETFIELD or PUTFIELD.
     * @param owner the internal name of the field's owner class (see Type.getInternalName()).
     * @param name the field's name.
     * @param desc the field's descriptor (see Type).
     */
    @Override
    public void visitFieldInsn(int opcode, String owner, String name, String desc) {
        String d = "(JILjava/lang/String;Ljava/lang/String;)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        int cIdx = classDepot.getClassIndex(owner);
        addBipushInsn(mv, cIdx);
        switch (opcode) {
            case GETSTATIC:
                mv.visitLdcInsn(name);
                mv.visitLdcInsn(desc);

                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "GETSTATIC", d, false);

                mv.visitFieldInsn(opcode, owner, name, desc);
                addSpecialInsn(mv, 0); // for non-exceptional path

                addValueReadInsn(mv, owner + ":" + name + ":" + desc, "GETVALUE_");
                break;
            case PUTSTATIC:
                mv.visitLdcInsn(name);
                mv.visitLdcInsn(desc);

                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "PUTSTATIC", d, false);

                mv.visitFieldInsn(opcode, owner, name, desc);
                addSpecialInsn(mv, 0); // for non-exceptional path

                break;
            case GETFIELD:
                mv.visitLdcInsn(name);
                mv.visitLdcInsn(desc);

                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "GETFIELD", d, false);
                mv.visitFieldInsn(opcode, owner, name, desc);
                addSpecialInsn(mv, 0); // for non-exceptional path
                addValueReadInsn(mv, owner + ":" + name + ":" + desc, "GETVALUE_");
                break;
            case PUTFIELD:
                mv.visitLdcInsn(name);
                mv.visitLdcInsn(desc);

                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "PUTFIELD", d, false);
                mv.visitFieldInsn(opcode, owner, name, desc);
                addSpecialInsn(mv, 0); // for non-exceptional path
                break;
            default:
                throw new InstrumentationException("Unknown field access opcode " + opcode);
        }
    }

    private String getMethodNameByOpcode(int opcode) {
        return switch (opcode) {
            case INVOKESPECIAL -> "INVOKESPECIAL";
            case INVOKESTATIC -> "INVOKESTATIC";
            case INVOKEINTERFACE -> "INVOKEINTERFACE";
            case INVOKEVIRTUAL -> "INVOKEVIRTUAL";
            case INVOKEDYNAMIC -> "INVOKEDYNAMIC";
            default -> throw new InstrumentationException("Unknown method access opcode " + opcode);
        };
    }

    @SuppressWarnings("unused")
    public static String getInitDescriptorFromParameterList(Class<?>[] constructorParameters) {

        StringBuilder initDescriptor = new StringBuilder("(");
        if (constructorParameters != null) {
            for (Class<?> p : constructorParameters) {
                String internalName = Type.getType(p).getDescriptor();
                initDescriptor.append(internalName);
            }
        }
        return initDescriptor.append(")V").toString();
    }

    // First implementation only works for constructors without parameters
    private void handleClassCreationByReflection(long invokeSpecialInvokeId) {

        // get class name
        mv.visitInsn(SWAP);
        // DUP for getDeclaringClass
        mv.visitInsn(DUP);
        // DUP for Constructor Parameters
        mv.visitInsn(DUP);

        mv.visitMethodInsn(
                INVOKEVIRTUAL,
                "java/lang/reflect/Constructor",
                "getParameterTypes",
                "()[Ljava/lang/Class;",
                false);
        mv.visitMethodInsn(
                INVOKESTATIC,
                "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                "getInitDescriptorFromParameterList",
                "([Ljava/lang/Class;)Ljava/lang/String;",
                false);

        // Getting java/lang/Class object to retrieve constructor
        mv.visitInsn(SWAP);

        mv.visitMethodInsn(
                INVOKEVIRTUAL,
                "java/lang/reflect/Constructor",
                "getDeclaringClass",
                "()Ljava/lang/Class;",
                false);
        mv.visitMethodInsn(
                INVOKESTATIC,
                "org/objectweb/asm/Type",
                "getInternalName",
                "(Ljava/lang/Class;)Ljava/lang/String;",
                false);

        // Type name for NEW is on the stack; we duplicate because we need it to get the cidx
        mv.visitInsn(DUP);
        // Duplicating once more for the invoke special call at the end
        mv.visitInsn(DUP);

        long reflectNewId = instrumentationState.incAndGetId();
        addJpushInsn(mv, reflectNewId);
        // Duplicating the ID before the type name on the stack
        mv.visitInsn(DUP2_X2);
        // Afterward the ID on top of the stack can be discarded
        mv.visitInsn(POP2);

        // Finally, get the ClassDepot instance and put the cIdx on the stack
        mv.visitMethodInsn(
                INVOKESTATIC,
                "de/uzl/its/swat/metadata/ClassDepot",
                "getRuntimeInstance",
                "()Lde/uzl/its/swat/metadata/ClassDepotRuntime;",
                false);
        mv.visitInsn(SWAP);
        mv.visitMethodInsn(
                INVOKEINTERFACE,
                "de/uzl/its/swat/metadata/ClassDepotRuntime",
                "getClassIndex",
                "(Ljava/lang/String;)I",
                true);

        String descriptorNew = "(JLjava/lang/String;I)V";

        addJpushInsn(mv, instrumentationState.incAndGetId());
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "SWAP", "(J)V", false);

        addJpushInsn(mv, instrumentationState.incAndGetId());
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "POP", "(J)V", false);

        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "NEW", descriptorNew, false);
        addSpecialInsn(mv, 0);

        addJpushInsn(mv, instrumentationState.incAndGetId());
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "DUP_X1", "(J)V", false);
        addJpushInsn(mv, instrumentationState.incAndGetId());
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "SWAP", "(J)V", false);

        // [args, constructor, descriptor, type] -> [args, constructor, descriptor, type, args]:
        // the concrete args go to UNPACK_INVOKE_PARAMETER too
        mv.visitInsn(DUP2_X2); // [descriptor, type, args, constructor, descriptor, type]
        mv.visitInsn(POP2);    // [descriptor, type, args, constructor]
        mv.visitInsn(DUP2_X2); // [args, constructor, descriptor, type, args, constructor]
        mv.visitInsn(POP);     // [args, constructor, descriptor, type, args]
        addJpushInsn(mv, instrumentationState.incAndGetId());
        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "UNPACK_INVOKE_PARAMETER",
                "([Ljava/lang/Object;J)V",
                false);

        // Filling the stack for INVOKESPECIAL, we should already have owner string on the stack,
        // however, we have
        // to move the instruction id and invoke id in front of that
        // And before doing that, we swap the descriptor and classname
        mv.visitInsn(SWAP);

        long reflectInvokeSpecialId = instrumentationState.incAndGetId();
        addJpushInsn(mv, reflectInvokeSpecialId);
        mv.visitInsn(DUP2_X2);
        mv.visitInsn(POP2);

        addJpushInsn(mv, invokeSpecialInvokeId);
        mv.visitInsn(DUP2_X2);
        mv.visitInsn(POP2);

        String invokeSpecialMethodName = "<init>";

        mv.visitLdcInsn(invokeSpecialMethodName);
        // mv.visitLdcInsn(invokeSpecialMethodDesc);
        // Function name must and descriptor must be swapped.
        mv.visitInsn(SWAP);
        // There is another signature which additionally includes the method id, not implemented yet

        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "INVOKESPECIAL",
                "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
                false);

        mv.visitInsn(SWAP);
    }

    @SuppressWarnings("unused")
    public static MethodInvokeInformationHolder methodInvokeReceiver(
            Method m, Object obj, Object[] args) {
        String methodDescriptor = Type.getMethodDescriptor(m);
        String methodName = m.getName();
        // Class[] argTypes = m.getParameterTypes();
        // Class returnType = m.getReturnType();
        // ToDo: Do we have to add an L prefix?

        boolean isStatic = Modifier.isStatic(m.getModifiers());

        String owner;
        if (isStatic) {
            owner = Type.getInternalName(m.getDeclaringClass());
        } else if (obj == null) {
            // Method.invoke throws the target's NullPointerException right after this helper.
            // The shadow call below would not match it: stop tracking (or halt, exitOnError).
            new ErrorHandler().handleRuntimeError("Method.invoke of instance method " + m + " with a null receiver",
                    new NullPointerException("null receiver for " + m));
            owner = Type.getInternalName(m.getDeclaringClass());
        } else {
            owner = Type.getInternalName(obj.getClass());
        }

        return new MethodInvokeInformationHolder(
                methodName, methodDescriptor, owner, m, obj, args);
    }

    @SuppressWarnings("unused")
    public static Method createSymbolicInvokeVirtualViaMethodInvoke(
            MethodInvokeInformationHolder info) {
        String dispatcherName = Config.instance().getInstrumentationDispatcher();
        Method invokeVirtualMethod = null;
        try {
            Class<?> dispatcherClass = Class.forName(dispatcherName.replace("/", "."));
            invokeVirtualMethod =
                    dispatcherClass.getMethod(
                            "INVOKEVIRTUAL",
                            long.class,
                            long.class,
                            String.class,
                            String.class,
                            String.class);
        } catch (Exception e) {
            throw new InstrumentationException(e);
        }

        return invokeVirtualMethod;
    }

    private void handleMethodInvokeCall(long invokeId, long iid) {
        mv.visitMethodInsn(
                INVOKESTATIC,
                "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                "methodInvokeReceiver",
                "(Ljava/lang/reflect/Method;Ljava/lang/Object;[Ljava/lang/Object;)Lde/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder;",
                false);
        mv.visitInsn(DUP);
        mv.visitInsn(DUP);
        // Prepare stack for invoke call
        mv.visitMethodInsn(
                INVOKESTATIC,
                "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                "createSymbolicInvokeVirtualViaMethodInvoke",
                "(Lde/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder;)Ljava/lang/reflect/Method;",
                false);
        // place owner (java.lang.reflect.Method object) for invokevirtual via method.invoke
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        // place first parameter for invoke virtual
        mv.visitInsn(ACONST_NULL);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        // place second parameter for invoke virtual on the stack, this in a varargs array of
        // java/lang/Objects
        mv.visitInsn(ICONST_5);
        mv.visitTypeInsn(ANEWARRAY, "java/lang/Object");
        mv.visitInsn(DUP);
        // Add first parameter of the dispatchers invokevirtual to the array
        mv.visitInsn(ICONST_0);
        mv.visitLdcInsn(iid);
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
        mv.visitInsn(AASTORE);
        mv.visitInsn(DUP);
        // Add the second parameter of the dispatchers invokevirtual
        mv.visitInsn(ICONST_1);
        mv.visitLdcInsn(invokeId);
        mv.visitMethodInsn(INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false);
        mv.visitInsn(AASTORE);

        // Add the third parameter of the dispatchers invokevirtual to the array
        // (owner)
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitInsn(DUP_X1);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "owner",
                "Ljava/lang/String;");
        mv.visitInsn(SWAP);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(SWAP);
        mv.visitInsn(ICONST_2);
        mv.visitInsn(SWAP);
        mv.visitInsn(AASTORE);
        // place  fourth parameter of the dispatchers invokevirtual in the array
        // (name)
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitInsn(DUP_X1);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "methodName",
                "Ljava/lang/String;");
        mv.visitInsn(SWAP);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(SWAP);
        mv.visitInsn(ICONST_3);
        mv.visitInsn(SWAP);
        mv.visitInsn(AASTORE);
        // place the fifth parameter of the dispatchers invokevirtual in the array
        // (desc)
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitInsn(DUP_X1);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "methodDescriptor",
                "Ljava/lang/String;");
        mv.visitInsn(SWAP);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(SWAP);
        mv.visitInsn(ICONST_4);
        mv.visitInsn(SWAP);
        mv.visitInsn(AASTORE);

        mv.visitInsn(SWAP);
        mv.visitInsn(POP);

        mv.visitMethodInsn(
                INVOKEVIRTUAL,
                "java/lang/reflect/Method",
                "invoke",
                "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;",
                false);
        // Drop null return value as the called method returns null
        mv.visitInsn(POP);

        // restore stack for 'normal' execution
        mv.visitInsn(DUP);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "methodObject",
                "Ljava/lang/reflect/Method;");
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitInsn(DUP);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "ownerObject",
                "Ljava/lang/Object;");
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitFieldInsn(
                GETFIELD,
                "de/uzl/its/swat/instrument/instruction/MethodInvokeInformationHolder",
                "argObjects",
                "[Ljava/lang/Object;");
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.ObjectSetFieldInformationHolder setObjectFieldReceiver(
            Field f, Object target, Object member) {
        return new SetFieldInformationHolder.ObjectSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.BooleanSetFieldInformationHolder setBooleanFieldReceiver(
            Field f, Object target, boolean member) {
        return new SetFieldInformationHolder.BooleanSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.ByteSetFieldInformationHolder setByteFieldReceiver(
            Field f, Object target, byte member) {
        return new SetFieldInformationHolder.ByteSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.CharSetFieldInformationHolder setCharFieldReceiver(
            Field f, Object target, char member) {
        return new SetFieldInformationHolder.CharSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.DoubleSetFieldInformationHolder setDoubleFieldReceiver(
            Field f, Object target, double member) {
        return new SetFieldInformationHolder.DoubleSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.FloatSetFieldInformationHolder setFloatFieldReceiver(
            Field f, Object target, float member) {
        return new SetFieldInformationHolder.FloatSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.IntSetFieldInformationHolder setIntFieldReceiver(
            Field f, Object target, int member) {
        return new SetFieldInformationHolder.IntSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.LongSetFieldInformationHolder setLongFieldReceiver(
            Field f, Object target, long member) {
        return new SetFieldInformationHolder.LongSetFieldInformationHolder(f, target, member);
    }

    @SuppressWarnings("unused")
    public static SetFieldInformationHolder.ShortSetFieldInformationHolder setShortFieldReceiver(
            Field f, Object target, short member) {
        return new SetFieldInformationHolder.ShortSetFieldInformationHolder(f, target, member);
    }

    private void handleFieldSetFieldCall(String owner, String name, String desc, long invokeId) {
        boolean isWideOperand = false;

        if (name.equals("set")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setObjectFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;Ljava/lang/Object;)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ObjectSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setBoolean")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setBooleanFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;Z)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BooleanSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setByte")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setByteFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;B)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ByteSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setChar")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setCharFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;C)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$CharSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setDouble")) {
            isWideOperand = true;
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setDoubleFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;D)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$DoubleSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setFloat")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setFloatFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;F)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$FloatSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setInt")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setIntFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;I)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$IntSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setLong")) {
            isWideOperand = true;
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setLongFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;J)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$LongSetFieldInformationHolder;",
                    false);
        } else if (name.equals("setShort")) {
            mv.visitMethodInsn(INVOKESTATIC,
                    "de/uzl/its/swat/instrument/instruction/InstructionMethodAdapter",
                    "setShortFieldReceiver",
                    "(Ljava/lang/reflect/Field;Ljava/lang/Object;S)Lde/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ShortSetFieldInformationHolder;",
                    false);
        }

        mv.visitInsn(DUP);

        mv.visitLdcInsn(owner);
        mv.visitInsn(SWAP);
        mv.visitLdcInsn(name);
        mv.visitInsn(SWAP);
        mv.visitLdcInsn(desc);
        mv.visitInsn(SWAP);

        mv.visitInsn(DUP);
        mv.visitFieldInsn(GETFIELD,
                "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BaseSetFieldInformationHolder",
                "f",
                "Ljava/lang/reflect/Field;");
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getName", "()Ljava/lang/String;", false);
        mv.visitInsn(SWAP);
        mv.visitInsn(DUP);
        mv.visitFieldInsn(GETFIELD,
                "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BaseSetFieldInformationHolder",
                "f",
                "Ljava/lang/reflect/Field;");
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getDeclaringClass", "()Ljava/lang/Class;", false);
        mv.visitMethodInsn(
                INVOKESTATIC,
                "org/objectweb/asm/Type",
                "getInternalName",
                "(Ljava/lang/Class;)Ljava/lang/String;",
                false);
        mv.visitInsn(SWAP);
        if (isWideOperand) {
            mv.visitInsn(ICONST_1);
        } else {
            mv.visitInsn(ICONST_0);
        }
        mv.visitInsn(SWAP);
        mv.visitFieldInsn(GETFIELD,
                "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BaseSetFieldInformationHolder",
                "f",
                "Ljava/lang/reflect/Field;");
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getModifiers", "()I", false);
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);
        mv.visitMethodInsn(INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "SET_FIELD_REFLECTION",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;ZIJJ)V",
                false);

        mv.visitInsn(DUP);
        mv.visitFieldInsn(GETFIELD,
                "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BaseSetFieldInformationHolder",
                "f",
                "Ljava/lang/reflect/Field;");
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitInsn(DUP);
        mv.visitFieldInsn(GETFIELD,
                "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BaseSetFieldInformationHolder",
                "target",
                "Ljava/lang/Object;");
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        if (name.equals("set")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ObjectSetFieldInformationHolder",
                    "member", "Ljava/lang/Object;");
        } else if (name.equals("setBoolean")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$BooleanSetFieldInformationHolder",
                    "member", "Z");
        } else if (name.equals("setByte")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ByteSetFieldInformationHolder",
                    "member", "B");
        } else if (name.equals("setChar")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$CharSetFieldInformationHolder",
                    "member", "C");
        } else if (name.equals("setDouble")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$DoubleSetFieldInformationHolder",
                    "member", "D");
        } else if (name.equals("setFloat")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$FloatSetFieldInformationHolder",
                    "member", "F");
        } else if (name.equals("setInt")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$IntSetFieldInformationHolder",
                    "member", "I");
        } else if (name.equals("setLong")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$LongSetFieldInformationHolder",
                    "member", "J");
        } else if (name.equals("setShort")) {
            mv.visitFieldInsn(GETFIELD, "de/uzl/its/swat/instrument/instruction/SetFieldInformationHolder$ShortSetFieldInformationHolder",
                    "member", "S");
        }

        // No invokevirtual with set and get reflection calls
        // ToDo: Is there a nicer way which includes INVOKEVIRTUAL?
        // addJpushInsn(mv, instrumentationState.incAndGetId());
        // addJpushInsn(mv, invokeId);
        // mv.visitLdcInsn(owner);
        // mv.visitLdcInsn(name);
        // mv.visitLdcInsn(desc);
        // mv.visitMethodInsn(
        //         INVOKESTATIC,
        //         config.getInstrumentationDispatcher(),
        //         "INVOKEVIRTUAL",
        //         "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
        //         false);
    }

    private void handleFieldGetFieldCall(String owner, String name, String desc, long invokeId) {
        // Initial stack layout:
        //
        // Field
        // Object (field holder)

        mv.visitInsn(SWAP);
        mv.visitInsn(DUP);

        mv.visitLdcInsn(owner);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitLdcInsn(name);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);
        mv.visitLdcInsn(desc);
        mv.visitInsn(DUP_X1);
        mv.visitInsn(POP);

        mv.visitInsn(DUP);
        mv.visitInsn(DUP);

        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getName", "()Ljava/lang/String;", false);
        mv.visitInsn(DUP_X2);
        mv.visitInsn(POP);
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getDeclaringClass", "()Ljava/lang/Class;", false);
        mv.visitMethodInsn(
                INVOKESTATIC,
                "org/objectweb/asm/Type",
                "getInternalName",
                "(Ljava/lang/Class;)Ljava/lang/String;",
                false);
        mv.visitInsn(SWAP);
        mv.visitMethodInsn(INVOKEVIRTUAL, "java/lang/reflect/Field", "getModifiers", "()I", false);
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);

        mv.visitMethodInsn(INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "GET_FIELD_REFLECTION",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;IJJ)V",
                false);

        mv.visitInsn(SWAP);

        // No invokevirtual with set and get reflection calls
        // ToDo: Is there a nicer way which includes INVOKEVIRTUAL?
        // addJpushInsn(mv, instrumentationState.incAndGetId());
        // addJpushInsn(mv, invokeId);
        // mv.visitLdcInsn(owner);
        // mv.visitLdcInsn(name);
        // mv.visitLdcInsn(desc);
        // mv.visitMethodInsn(
        //         INVOKESTATIC,
        //         config.getInstrumentationDispatcher(),
        //         "INVOKEVIRTUAL",
        //         "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V",
        //        false);
    }

    private boolean isFieldSetFieldMethod(String method) {
        return setFieldMethods.contains(method);
    }

    private boolean isFieldGetFieldMethod(String method) {
        return getFieldMethods.contains(method);
    }

    /**
     * Records a StackOverflowError that reaches the exception handler of a call site in
     * TrackingGuard.targetOverflowed, before the exception is reported to SWAT. Expects the
     * throwable on top of the operand stack and leaves it there. No call and no branch: on an
     * exhausted stack a call could replace the exception in flight.
     *
     * <pre>targetOverflowed |= (throwable instanceof StackOverflowError)</pre>
     */
    private void addStackOverflowCheck(MethodVisitor mv) {
        String guard = Type.getInternalName(TrackingGuard.class);
        mv.visitInsn(DUP);
        mv.visitTypeInsn(INSTANCEOF, "java/lang/StackOverflowError");
        mv.visitFieldInsn(GETSTATIC, guard, "targetOverflowed", "Z");
        mv.visitInsn(IOR);
        mv.visitFieldInsn(PUTSTATIC, guard, "targetOverflowed", "Z");
    }

    private void addMethodWithTryCatch(
            int opcode, String owner, String name, String desc, boolean itf) {

        long invokeId = instrumentationState.incAndGetInvokeId();

        TryCatchBlock tcb = new TryCatchBlock(new Label(),new Label(), new Label(), new Label(), null);
        if (owner.equals("java/lang/reflect/Constructor") && name.equals("newInstance")) {
            Utils.addTryCatchBlock(mv, true, tcb);
            handleClassCreationByReflection(invokeId);
            Utils.addTryCatchBlock(mv, false, tcb);
        } else if (owner.equals("java/lang/reflect/Method") && name.equals("invoke")) {
            // [method, receiver, args]: the concrete args go to UNPACK_INVOKE_PARAMETER too
            mv.visitInsn(DUP);
            addJpushInsn(mv, instrumentationState.incAndGetId());
            Utils.addTryCatchBlock(mv, true, tcb);
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "UNPACK_INVOKE_PARAMETER",
                    "([Ljava/lang/Object;J)V",
                    false);
            handleMethodInvokeCall(invokeId, instrumentationState.incAndGetId());
            Utils.addTryCatchBlock(mv, false, tcb);
        } else if (owner.equals("java/lang/reflect/Field") && isFieldSetFieldMethod(name)) {
            Utils.addTryCatchBlock(mv, true, tcb);
            handleFieldSetFieldCall(owner, name, desc, invokeId);
            Utils.addTryCatchBlock(mv, false, tcb);
        } else if (owner.equals("java/lang/reflect/Field") && isFieldGetFieldMethod(name)) {
            Utils.addTryCatchBlock(mv, true, tcb);
            handleFieldGetFieldCall(owner, name, desc, invokeId);
            Utils.addTryCatchBlock(mv, false, tcb);
        } else {
            String d = "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V";
            long iid = instrumentationState.incAndGetId();
            if (loopCall != null) {
                // Before the INVOKE probe, so that the caller's frame is still the active one
                LoopHeadProbes.emitCallProbe(mv, config.getInstrumentationDispatcher(),
                        instrumentationState.incAndGetId(), loopCall, iid);
                loopCall = null;
            }
            addJpushInsn(mv, iid);

            addJpushInsn(mv, invokeId);
            mv.visitLdcInsn(owner);
            mv.visitLdcInsn(name);
            mv.visitLdcInsn(desc);
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    getMethodNameByOpcode(opcode),
                    d,
                    false);
        }
        // Wrap the method call in a try-catch block
        Label start = new Label();
        Label handler = new Label();
        Label end = new Label();
        Label jumpTarget = new Label();

        new TryCatchBlock(start, end, handler, jumpTarget, null).visit(mv);

        mv.visitLabel(start);

        mv.visitMethodInsn(opcode, owner, name, desc, itf);
        mv.visitLabel(end);

        mv.visitJumpInsn(GOTO, jumpTarget);
        mv.visitLabel(handler);
        addStackOverflowCheck(mv);

        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);
        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "INVOKEMETHOD_EXCEPTION",
                "(JJ)V",
                false);
        mv.visitInsn(ATHROW);

        mv.visitLabel(jumpTarget);

        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);
        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "INVOKEMETHOD_END",
                "(JJ)V",
                false);

        addValueReadInsn(mv, owner + ":" + name + ":" + desc, "GETVALUE_");
    }

    /**
     * Visits an invokedynamic instruction.
     *
     * @param name the method's name.
     * @param desc the method's descriptor (see Type).
     * @param bsm the bootstrap method.
     * @param bsmArgs the bootstrap method constant arguments. Each argument must be an Integer,
     *     Float, Long, Double, String, Type, Handle or ConstantDynamic value. This method is
     *     allowed to modify the content of the array so a caller should expect that this array may
     *     change.
     */
    @Override
    public void visitInvokeDynamicInsn(String name, String desc, Handle bsm, Object... bsmArgs) {
        nameInstruction("call:" + name + desc);
        String d = "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;)V";
        // increment and pushes the instruction id to the stack using the mv
        addJpushInsn(mv, instrumentationState.incAndGetId());

        long invokeId = instrumentationState.incAndGetInvokeId();
        addJpushInsn(mv, invokeId);

        // load the owner to the stack (param 1)
        mv.visitLdcInsn(bsm.getOwner());
        // load the name to the stack (param 2)
        mv.visitLdcInsn(name);
        // load the description to the stack (param 3)
        mv.visitLdcInsn(desc);
        // load the lambda method description (param 4.1)
        mv.visitLdcInsn(Arrays.toString(bsmArgs));
        // call de.uzl.its.swat.logger.DJVM (default)
        mv.visitMethodInsn(
                INVOKESTATIC, // opcode
                config.getInstrumentationDispatcher(), // owner
                getMethodNameByOpcode(INVOKEDYNAMIC), // name
                d, // desc
                false); // is interface?

        // Wrap the method call in a try-catch block
        Label begin = new Label();
        Label handler = new Label();
        Label end = new Label();
        Label jumpTarget = new Label();

        new TryCatchBlock(begin, end, handler, jumpTarget, null).visit(mv);

        mv.visitLabel(begin); // for adding try catch?
        mv.visitInvokeDynamicInsn(name, desc, bsm, bsmArgs); // calling the actual method
        mv.visitLabel(end);
        mv.visitJumpInsn(GOTO, jumpTarget); // still try catch

        mv.visitLabel(handler);
        addStackOverflowCheck(mv);
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);
        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "INVOKEMETHOD_EXCEPTION",
                "(JJ)V",
                false);
        mv.visitInsn(ATHROW);

        mv.visitLabel(jumpTarget);
        // mv.visitLabel(end);
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addJpushInsn(mv, invokeId);
        mv.visitMethodInsn(
                INVOKESTATIC,
                config.getInstrumentationDispatcher(),
                "INVOKEMETHOD_END",
                "(JJ)V",
                false);

        addValueReadInsn(mv, bsm.getOwner() + ":" + name + ":" + desc, "GETVALUE_");
    }

    /**
     * Visits a method instruction. A method instruction is an instruction that invokes a method.
     *
     * @param opcode the opcode of the type instruction to be visited. This opcode is either
     *     INVOKEVIRTUAL, INVOKESPECIAL, INVOKESTATIC or INVOKEINTERFACE.
     * @param owner the internal name of the method's owner class (see Type.getInternalName()).
     * @param name the method's name.
     * @param desc the method's descriptor (see Type).
     * @param itf if the method's owner class is an interface.
     */
    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String desc, boolean itf) {
        markRegion(owner, name, desc);
        nameInstruction("call:" + name + desc);
        LoopHeadProbes.Call site = loopCalls.get(callOrdinal++);
        // Only calls into application code can reach a loop head whose state is hashed
        loopCall = site != null && !owner.startsWith("de/uzl/its/swat/")
                && de.uzl.its.swat.common.Util.shouldInstrument(owner) ? site : null;
        if (opcode == INVOKESPECIAL && name.equals("<init>")) {
            if (isInit) {
                // This code is already inside an init method.
                //
                // Constructor calls to <init> method of the super class. If this is the
                // case, there is no need to wrap the method call in try catch block as
                // it uses uninitialized this object.
                isSuperInitCalled = true;

                // if (!desc.equals("()V") || true) {
                addSpecialInsn(mv, 420);

                String d = "(JJLjava/lang/String;Ljava/lang/String;Ljava/lang/String;)V";
                // increment and pushes the instruction id to the stack using the mv
                addJpushInsn(mv, instrumentationState.incAndGetId());

                long invokeId = instrumentationState.incAndGetInvokeId();
                addJpushInsn(mv, invokeId);

                mv.visitLdcInsn(owner);
                mv.visitLdcInsn(name);
                mv.visitLdcInsn(desc);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        getMethodNameByOpcode(opcode),
                        d,
                        false);

                mv.visitMethodInsn(opcode, owner, name, desc, itf);

                addJpushInsn(mv, instrumentationState.incAndGetId());
                addJpushInsn(mv, invokeId);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "INVOKEMETHOD_END",
                        "(JJ)V",
                        false);
                addValueReadInsn(mv, owner + ":" + name + ":" + desc, "GETVALUE_");

                addSpecialInsn(mv, 421);
                // } else {
                //  mv.visitMethodInsn(opcode, owner, name, desc, itf);
                // }

                //
                calledNew = false;

            } else {
                addMethodWithTryCatch(opcode, owner, name, desc, itf);
                if (calledNew) {
                    calledNew = false;
                    addValueReadInsn(mv, "Ljava/lang/Object;", "GETVALUE_");
                }
            }
        } else {
            addMethodWithTryCatch(opcode, owner, name, desc, itf);
        }
    }

    @Override
    public void visitJumpInsn(int opcode, Label label) {
        if (opcode != GOTO && opcode != JSR) {
            nameInstruction("if");
        }
        long iid3;
        String desc = "(JI)V";
        addJpushInsn(mv, iid3 = instrumentationState.incAndGetId());
        LoopSummaries.Plan summary = summaryPlans.get(jumpOrdinal++);
        if (summary != null) {
            SummaryProbes.register(iid3, summary);
        }

        addBipushInsn(mv, System.identityHashCode(label)); // label.getOffset()
        switch (opcode) {
            case IFEQ:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFEQ", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFNE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFNE", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFLT:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFLT", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFGE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFGE", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFGT:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFGT", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFLE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFLE", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPEQ:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPEQ",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPNE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPNE",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPLT:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPLT",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPGE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPGE",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPGT:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPGT",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ICMPLE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ICMPLE",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ACMPEQ:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ACMPEQ",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IF_ACMPNE:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IF_ACMPNE",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case GOTO:
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "GOTO", desc, false);
                mv.visitJumpInsn(opcode, label);
                break;
            case JSR:
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "JSR", desc, false);
                mv.visitJumpInsn(opcode, label);
                break;
            case IFNULL:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC, config.getInstrumentationDispatcher(), "IFNULL", desc, false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            case IFNONNULL:
                BranchCoverage.addBranch(iid3);
                mv.visitMethodInsn(
                        INVOKESTATIC,
                        config.getInstrumentationDispatcher(),
                        "IFNONNULL",
                        desc,
                        false);
                mv.visitJumpInsn(opcode, label);
                addSpecialInsn(mv, 1); // for true path
                break;
            default:
                throw new InstrumentationException("Unknown jump opcode " + opcode);
        }
    }

    @Override
    public void visitLdcInsn(Object cst) {

        String desc = "(J";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        mv.visitLdcInsn(cst);
        if (cst instanceof Integer) {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "I)V",
                    false);
        } else if (cst instanceof Long) {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "J)V",
                    false);
        } else if (cst instanceof Float) {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "F)V",
                    false);
        } else if (cst instanceof Double) {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "D)V",
                    false);
        } else if (cst instanceof String) {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "Ljava/lang/String;)V",
                    false);
        } else {
            mv.visitMethodInsn(
                    INVOKESTATIC,
                    config.getInstrumentationDispatcher(),
                    "LDC",
                    desc + "Ljava/lang/Object;)V",
                    false);
        }
        mv.visitLdcInsn(cst);
        addSpecialInsn(mv, 0); // for non-exceptional path
    }

    @Override
    public void visitIincInsn(int var, int increment) {

        String desc = "(JII)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());
        addBipushInsn(mv, var);
        addBipushInsn(mv, increment);
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "IINC", desc, false);
        mv.visitIincInsn(var, increment);
    }

    @Override
    public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
        nameInstruction("switch");
        long iid3;

        String desc = "(JIII[I[I)V"; // Add an extra array for case values
        addJpushInsn(mv, iid3 = instrumentationState.incAndGetId());

        BranchCoverage.addBranch(iid3);
        addBipushInsn(mv, min);
        addBipushInsn(mv, max);
        addBipushInsn(mv, System.identityHashCode(dflt)); // label.getOffset()

        addBipushInsn(mv, labels.length);
        mv.visitIntInsn(NEWARRAY, T_INT); // Creates an array with `labels.length` size

        for (int i = 0; i < labels.length; i++) {
            mv.visitInsn(DUP); // Duplicate the reference to the labels' array
            addBipushInsn(mv, i);
            addBipushInsn(mv, System.identityHashCode(labels[i])); // label.getOffset()
            mv.visitInsn(IASTORE);
        }
        addBipushInsn(mv, labels.length);
        mv.visitIntInsn(NEWARRAY, T_INT); // Creates a second array for case values

        for (int i = 0; i < labels.length; i++) {
            mv.visitInsn(DUP); // Duplicate the reference to the case values' array
            addBipushInsn(mv, i);
            addBipushInsn(mv, min + i); // Store the case value
            mv.visitInsn(IASTORE);
        }

        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "TABLESWITCH", desc, false);
        mv.visitTableSwitchInsn(min, max, dflt, labels);
    }

    @Override
    public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
        nameInstruction("switch");
        long iid3;

        String desc = "(JI[I[I)V";
        addJpushInsn(mv, iid3 = instrumentationState.incAndGetId());

        addBipushInsn(mv, System.identityHashCode(dflt)); // label.getOffset()

        addBipushInsn(mv, keys.length);
        mv.visitIntInsn(NEWARRAY, T_INT);
        for (int i = 0; i < keys.length; i++) {
            mv.visitInsn(DUP);
            addBipushInsn(mv, i);
            addBipushInsn(mv, keys[i]);
            mv.visitInsn(IASTORE);
        }

        addBipushInsn(mv, labels.length);
        mv.visitIntInsn(NEWARRAY, T_INT);
        for (int i = 0; i < labels.length; i++) {
            if (i != 0) {
                iid3 = instrumentationState.incAndGetId();
            }

            mv.visitInsn(DUP);
            addBipushInsn(mv, i);
            addBipushInsn(mv, System.identityHashCode(labels[i])); // label.getOffset()
            mv.visitInsn(IASTORE);
        }

        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "LOOKUPSWITCH", desc, false);
        mv.visitLookupSwitchInsn(dflt, keys, labels);
    }

    @Override
    public void visitMultiANewArrayInsn(String desc, int dims) {
        nameInstruction("newarr");
        String d = "(JLjava/lang/String;I)V";
        addJpushInsn(mv, instrumentationState.incAndGetId());

        mv.visitLdcInsn(desc);
        addBipushInsn(mv, dims);
        mv.visitMethodInsn(
                INVOKESTATIC, config.getInstrumentationDispatcher(), "MULTIANEWARRAY", d, false);
        mv.visitMultiANewArrayInsn(desc, dims);
        addSpecialInsn(mv, 0); // for non-exceptional path
    }
    @Override
    public void visitEnd() {
        mv.visitEnd();
        if(seenCode) {
            GlobalStateForInstrumentation.instance.setActiveInstrumentation(false);
        }
    }
}
