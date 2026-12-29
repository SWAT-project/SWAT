package de.uzl.its.swat.symbolic;

import static de.uzl.its.swat.symbolic.value.reference.ObjectValue.ADDRESS_NULL;
import static de.uzl.its.swat.symbolic.value.reference.ObjectValue.ADDRESS_UNKNOWN;
import static java.lang.Thread.currentThread;

import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.Util;
import de.uzl.its.swat.common.exceptions.*;
import de.uzl.its.swat.common.logging.GlobalLogger;
import de.uzl.its.swat.coverage.BranchCoverage;
import de.uzl.its.swat.instrument.GlobalStateForInstrumentation;
import de.uzl.its.swat.instrument.Intrinsics;
import de.uzl.its.swat.metadata.ClassDepot;
import de.uzl.its.swat.metadata.ClassDepotRuntime;
import de.uzl.its.swat.symbolic.instruction.*;
import de.uzl.its.swat.symbolic.loopstate.LoopStateMatcher;
import de.uzl.its.swat.symbolic.invoke.InvocationHandler;
import de.uzl.its.swat.symbolic.invoke.java.lang.NumberParsing;
import de.uzl.its.swat.symbolic.invoke.java.lang.StringCallBranches;
import de.uzl.its.swat.symbolic.processor.InstructionProcessor;
import de.uzl.its.swat.symbolic.processor.SymbolicInstructionProcessor;
import de.uzl.its.swat.symbolic.shadow.Frame;
import de.uzl.its.swat.symbolic.shadow.ShadowContext;
import de.uzl.its.swat.symbolic.trace.SymbolicTraceHandler;
import de.uzl.its.swat.symbolic.value.ContainerPlaceHolder;
import de.uzl.its.swat.symbolic.invoke.java.util.CollectionInvocation;
import de.uzl.its.swat.symbolic.value.PlaceHolder;
import de.uzl.its.swat.symbolic.value.Value;
import de.uzl.its.swat.symbolic.value.ValueFactory;
import de.uzl.its.swat.symbolic.value.ValueType;
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.DoubleValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.floatingpoint.FloatValue;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.*;
import de.uzl.its.swat.symbolic.value.reference.CapturingLambdaValue;
import de.uzl.its.swat.symbolic.value.reference.ObjectValue;
import de.uzl.its.swat.symbolic.value.reference.StringBuilderValue;
import de.uzl.its.swat.symbolic.value.reference.array.*;
import de.uzl.its.swat.symbolic.value.reference.lang.*;
import de.uzl.its.swat.symbolic.value.reference.regex.MatcherValue;
import de.uzl.its.swat.symbolic.value.reference.regex.PatternValue;
import de.uzl.its.swat.common.logging.records.InvocationEntry;
import de.uzl.its.swat.thread.ThreadHandler;

import java.lang.reflect.Modifier;
import java.util.*;
import lombok.Getter;
import org.objectweb.asm.Type;
import org.sosy_lab.java_smt.api.*;

public class SymbolicInstructionVisitor implements IVisitor {
    // The stack of stack frames (method stacks)
    @Getter
    private final ShadowContext stack; //Todo rename?

    /** Applies loop summaries (see symbolic/summary). */
    @Getter
    private final de.uzl.its.swat.symbolic.summary.Merger merger;
    // Counter for the number of times an instruction ID (IID) was seen, used for creating trackable
    // unique ids in loops etc.
    private final HashMap<Long, Long> iidCounter = new HashMap<>();
    // The handler for the symbolic trace that is sent to the symbolic explorer
    @Getter
    private final SymbolicTraceHandler symbolicTraceHandler;

    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();

    ClassDepotRuntime classDepot = ClassDepot.getRuntimeInstance();

    public SymbolicInstructionVisitor() throws NoThreadContextException {
        stack = new ShadowContext();
        merger = new de.uzl.its.swat.symbolic.summary.Merger(stack);
        symbolicTraceHandler = ThreadHandler.getSymbolicTraceHandler(currentThread().getId());
    }

    /**
     * Sets the next instruction to be executed
     *
     * @param inst The next instruction to be executed
     */
    public void setNextInst(Instruction inst) {
        stack.setNextInst(inst);
    }

    /**
     * Gets the next instruction to be executed
     *
     * @return The next instruction to be executed
     */
    public Instruction getNextInst() {
        return stack.getNextInst();
    }

    /**
     * Determines whether an exception triggered by looking for specific markers placed during
     * instrumentation. If the next instruction is not such a marker or special case, an exception
     * is assumed to have been triggered and the symbolic state is modified accordingly. Method
     * invocation exceptions are handled differently.
     *
     * @param inst The (next) instruction/ special marker after the instruction that could have
     *     caused an exception
     */
    /**
     * Marks, in the trace, an exception the static pre-analysis graph does not model precisely: one
     * SWAT reports no branch for (a null dereference, a cast, a library call that throws, an
     * Error). The explorer stops trusting the graph for the rest of such a path, because the graph
     * cannot say where the execution continues.
     */
    public static final String UNMODELLED_EXCEPTION = "UNMODELLED_EXCEPTION";

    /**
     * Marks, in the trace, that a method SWAT left uninstrumented runs (too large once
     * instrumented, see UntrackedMethodAdapter): its branches are not in the trace, so the
     * explorer's walk of the graph is lost there, as after an {@link #UNMODELLED_EXCEPTION}, and
     * finds its place again by key.
     */
    public static final String UNTRACKED_CODE = "UNTRACKED_CODE";

    /** Records the {@link #UNTRACKED_CODE} marker at the entry probe {@code iid}. */
    public void recordUntrackedCode(long iid) {
        symbolicTraceHandler.addSpecialElement(determineIid(iid), UNTRACKED_CODE);
    }

    /** A frame of an uninstrumented (library) method, not one of SWAT's own helpers. */
    private static boolean isLibraryFrame(Frame frame) {
        String cname = frame.getClassName();
        return cname != null && !cname.startsWith("de/uzl/its/swat/") && !cname.equals("LambdaFrame")
                && !cname.equals(ShadowContext.getINITIAL_FRAME_NAME())
                && !Util.shouldInstrument(Util.formatClassName(cname));
    }

    private void recordUnmodelledException(long iid) {
        symbolicTraceHandler.addSpecialElement(determineIid(iid), UNMODELLED_EXCEPTION);
    }

    private void checkAndSetException(Instruction inst) throws NoThreadContextException {
        symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), inst.getClass().getName());
        boolean arrayAccess = untrackedAccessModelled;
        untrackedAccessModelled = false;
        if (!((getNextInst() instanceof SPECIAL) && ((SPECIAL) getNextInst()).i == 0)
                && !(getNextInst() instanceof CLINIT)) {
            logger.info("Registered exception: {}", inst.getClass().getName());
            // An explicit throw and a failed access to a non-null array are modelled; the rest not.
            if (!(inst instanceof ATHROW) && !arrayAccess) {
                recordUnmodelledException(inst.iid);
            }
            stack.clearOperandStack();
            stack.pushOperand(PlaceHolder.instance); // ToDo: add more specific placeholder
        }
    }

    /** Throws an error or exception in the symbolic frame. */
    private void enforceException() throws NoThreadContextException {
        logger.info("Enforced exception triggered");
        stack.clearOperandStack();
        stack.pushOperand(PlaceHolder.instance); // ToDo: add more specific placeholder
    }

    /**
     * Is used to see if a branch was taken when a branching condition is encountered ToDo (Nils):
     * Is the check correct? Why would i return true if the next is not special?
     *
     * @return True if branch was taken, false otherwise
     */
    private boolean isBranchTaken() {
        // The false branch does not have the special instruction.
        if (getNextInst() instanceof SPECIAL special) {
            // See InstructionMethodAdapter,
            // 1 corresponds to the true branch.
            return special.i != 1;
            // return (special).i == 1;
        }
        return true; // false;
    }

    /**
     * Records the bounds check of an access to an array SWAT does not track, e.g. one returned by an
     * uninstrumented call. The static pre-analysis graph has a guard branch for every array access,
     * and the explorer walks it in step with the trace by position, so the check has to be in the
     * trace even without a symbolic array: as a concrete-only branch, taken iff the access completed
     * normally. (Any exception it throws counts as out of bounds, which is all the graph models.)
     *
     * @param inst The array load or store instruction
     */
    /** Whether a failed access to an untracked array is the one the graph models (see checkAndSetException). */
    private boolean untrackedAccessModelled = false;

    private void recordUntrackedBoundsCheck(Instruction inst, IntValue idx, ObjectValue<?, ?> array) throws NoThreadContextException, NotImplementedException {
        // If it fails, the graph has it as the bounds guard's failure, an
        // ArrayIndexOutOfBoundsException. That is right unless the array is null (a
        // NullPointerException) or an AASTORE stores a value of the wrong type (an
        // ArrayStoreException).
        untrackedAccessModelled = array.getAddress() != ObjectValue.ADDRESS_NULL && !(inst instanceof AASTORE);
        boolean completed = (getNextInst() instanceof SPECIAL special && special.i == 0) || getNextInst() instanceof CLINIT;
        symbolicTraceHandler.addConcreteBranch(completed, determineIid(inst.iid));
        // Neither the bounds nor the element of an untracked array depend on the index here, so
        // with a symbolic index other indices are never tried.
        recordConcreteObjectIndex(idx);
    }

    /**
     * A value stored into a primitive array SWAT does not track is dropped: a later load of the
     * element is concrete (or a fresh symbol for a named array). If the value depends on an input,
     * what the target derives from the element is lost to the trace, e.g. {@code u[i] = x; if
     * (u[i] > 5)} would be a concrete branch: record a symbolic context loss.
     *
     * A null array is skipped: the store throws a NullPointerException and stores nothing.
     *
     * @param array The array's shadow
     * @param val The stored value
     * @param inst The array store instruction
     */
    private void recordUntrackedStore(ObjectValue<?, ?> array, Value<?, ?> val, Instruction inst) {
        if (array.getAddress() == ObjectValue.ADDRESS_NULL) {
            return;
        }
        boolean symbolic;
        try {
            symbolic = val != null && val.isSymbolic();
        } catch (Throwable t) {
            symbolic = true;
        }
        if (symbolic) {
            logger.warn("[{}]: Symbolic value stored into an untracked array, causes context loss", inst);
            symbolicTraceHandler.recordSymbolicContextLoss();
        }
    }

    public boolean checkArrayBounds(Value<?, ?> ref, IntValue idx, long iid) throws NoThreadContextException {
        SWATAssert.check(ref instanceof AbstractArrayValue || ref instanceof ObjectArrayValue, "Unknown array type!");

        if (ref instanceof AbstractArrayValue<?, ?, ?, ?, ?> arr) {
            BooleanFormula constraint = arr.checkIndex(idx);
            boolean result = 0 <= idx.concrete && idx.concrete < arr.size.concrete;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(iid));
            return result;
        } else {
            ObjectArrayValue arr = (ObjectArrayValue) ref;
            BooleanFormula constraint = arr.checkIndex(idx);
            boolean result = 0 <= idx.concrete && idx.concrete < arr.size.concrete;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(iid));
            return result;
        }
    }

    /**
     * Loads a reference from an array and stores the reference on the symbolic stack ToDo (Nils):
     * Reference arrays are not symbolically tracked currently See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/58">...</a>
     *
     * @param inst The AALOAD instruction
     */
    public void visitAALOAD(AALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof ObjectArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    selectObjectIndex(arr, idx, inst.iid);
                    stack.pushOperand(arr.getElement(idx));
                } else {
                    enforceException();
                }
            } else if (ref instanceof ArrayArrayValue<?> arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(arr.getElement(idx));
                } else {
                    enforceException();
                }

            } else if (ref instanceof StringArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(arr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                stack.pushOperand(
                        ref.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Untracked arrays are not indexed symbolically at all, so with a symbolic index no other
     * element is ever tried. An exhausted search then proves nothing.
     */
    private void recordConcreteObjectIndex(IntValue idx) throws NotImplementedException {
        if (idx.isSymbolic()) {
            logger.warn("Untracked array accessed at a symbolic index; only the concrete element is tracked");
            symbolicTraceHandler.recordSymbolicPrecisionLoss();
        }
    }

    /** Arrays up to this length are searched for the element a symbolic index selects. */
    private static final int MAX_INDEX_CHOICE_LENGTH = 1 << 16;

    /**
     * An object array holds references (ObjectArrayValue), which have no formula, so an access at
     * a symbolic index can only use the element at the concrete index. To make the other elements
     * reachable, the access branches on which element the index selects: a binary search over
     * {@code [0, length)}, one branch {@code idx < mid} per step, each taken as the concrete index
     * says. The branches together pin the index to its concrete value, so the element is exact on
     * this path, and the explorer reaches every other element by flipping them. They come after the
     * bounds check, so they only split the in-bounds case.
     *
     * <p>Where the length is symbolic (the steps would differ between executions on the same path)
     * or too large to search, only the concrete element is tracked and precision loss recorded.
     *
     * @param arr The accessed array
     * @param idx The index, within bounds
     * @param iid The iid of the array instruction
     */
    private void selectObjectIndex(ObjectArrayValue arr, IntValue idx, long iid)
            throws NoThreadContextException, NotImplementedException {
        if (!idx.isSymbolic()) {
            return;
        }
        SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
        FormulaManager fmgr = context.getFormulaManager();
        try {
            // e.g. an element of a primitive array that only ever held concrete values
            if (fmgr.extractVariables(fmgr.simplify(idx.formula)).isEmpty()) {
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (arr.size.isSymbolic() || arr.size.concrete > MAX_INDEX_CHOICE_LENGTH) {
            logger.warn("Object array of symbolic or large length accessed at a symbolic index; only the concrete element is tracked");
            symbolicTraceHandler.recordSymbolicPrecisionLoss();
            return;
        }
        BitvectorFormulaManager bvmgr = fmgr.getBitvectorFormulaManager();
        long branchIid = determineIid(iid);
        int lo = 0;
        int hi = arr.size.concrete;
        int step = 0;
        while (hi - lo > 1) {
            int mid = lo + (hi - lo) / 2;
            boolean below = idx.concrete < mid;
            BooleanFormula constraint = bvmgr.lessThan(idx.formula, bvmgr.makeBitvector(32, mid), true);
            symbolicTraceHandler.addChoiceBranch(below, constraint, branchIid, "#idx" + step++);
            if (below) {
                hi = mid;
            } else {
                lo = mid;
            }
        }
    }

    /**
     * Stores a reference value into an array
     *
     * @param inst The ASTORE instruction
     */
    public void visitAASTORE(AASTORE inst) throws SymbolicInstructionException {
        try {
            ObjectValue<?, ?> val = stack.popOperand().asObjectValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof ObjectArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    selectObjectIndex(arr, idx, inst.iid);
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else if (ref instanceof ArrayArrayValue<?> arr
                    && val instanceof AbstractArrayValue<?, ?, ?, ?, ?> val2) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val2);
                } else {
                    enforceException();
                }
            } else if (ref instanceof ArrayArrayValue<?> arr
                    && val instanceof ObjectArrayValue row
                    && "[[Ljava/lang/String;".equals(arr.desc)) {
                // A String[] row created by ANEWARRAY stored into a MULTIANEWARRAY: the
                // multi-dimensional array holds its rows as StringArrayValues, so it stores a copy.
                // Writes through other references to the row do not reach the copy.
                StringArrayValue copy = toStringArrayValue(row);
                if (copy == null) {
                    recordUntrackedBoundsCheck(inst, idx, ref);
                    logger.warn("[AASTORE]: Unsupported row {} for multi-dimensional array", row);
                } else if (checkArrayBounds(arr, idx, inst.iid)) {
                    arr.storeElement(idx, copy);
                    logger.warn("[AASTORE]: Storing a copy of row {} in a multi-dimensional array causes context loss", row);
                    symbolicTraceHandler.recordSymbolicContextLoss();
                } else {
                    enforceException();
                }
            } else if (ref instanceof StringArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, (StringValue) val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[AASTORE]: Unknown array type: {}", ref.getClass().getSimpleName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Copies a String[] row into a StringArrayValue.
     *
     * @param row The row
     * @return The copy, or null if an element is not a String value (e.g. null)
     */
    private StringArrayValue toStringArrayValue(ObjectArrayValue row) throws NoThreadContextException {
        SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
        StringArrayValue copy = new StringArrayValue(context, row.size, row.getAddress());
        for (int i = 0; i < row.size.concrete; i++) {
            if (!(row.getField(i) instanceof StringValue element)) {
                return null;
            }
            copy.storeElement(new IntValue(context, i), element);
        }
        return copy;
    }

    /**
     * Pushes NULL onto the symbolic stack
     *
     * @param inst The ACONST_NULL instruction
     */
    public void visitACONST_NULL(ACONST_NULL inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNULLValue());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Fetches a reference from the symbolic locals and puts it onto the symbolic stack
     *
     * @param inst One on the ALOAD (ALOAD, ALOAD_0 - ALOAD_3) instructions
     */
    public void visitALOAD(ALOAD inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> value = stack.getLocal(inst.var);
            rememberReferenceRead(inst, null, value);
            stack.pushOperand(value);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Creates a new array of references and puts the array onto the symbolic stack.
     *
     * @param inst The ANEWARRAY instruction.
     */
    public void visitANEWARRAY(ANEWARRAY inst) throws SymbolicInstructionException {
        try {
            IntValue size = stack.popOperand().asIntValue();
            BooleanFormula constraint = size.checkPositive();
            boolean result = size.concrete >= 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));
            if (result) {
                stack.pushOperand(ValueFactory.createObjectArrayValue(inst.type, size));
                checkAndSetException(inst);
            } else {
                // NegativeArraySizeException, as for NEWARRAY
                enforceException();
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Takes the top value (has to be a reference) from the symbolic stack and sets it as the
     * symbolic return value
     *
     * @param inst The ARETURN instruction
     */
    public void visitARETURN(ARETURN inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "ARETURN");
            stack.setReturnValue(stack.popOperand());
            // checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Determines the size of an array and puts it onto the symbolic stack INFO: While the length is
     * tracked symbolically it is currently unclear to what effect that is useful See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/55">Issue</a>
     *
     * @param inst The ARRAYLENGTH instruction
     */
    public void visitARRAYLENGTH(ARRAYLENGTH inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> v = stack.popOperand();
            if (v instanceof AbstractArrayValue<?, ?, ?, ?, ?> arr) {
                stack.pushOperand(arr.size);
            } else if (v instanceof ObjectArrayValue arr) {
                stack.pushOperand(arr.getSize());
            } else if (v instanceof ObjectValue<?, ?> ref) {
                // if (ref.getFields() != null) {
                //     stack.pushOperand(ref.getNFields());     <---- This is currently removed to ensure no wrong value ends up on the stack see Issue #99
                // } else {
                stack.pushOperand(PlaceHolder.instance);
                // }

            } else {
                throw new SymbolicInstructionException(inst,
                        "Cannot determine the array length of a non array object: " + v);
            }
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores the top reference from the symbolic stack into the symbolic locals. The index of the
     * locals position is indicated by the instruction and not taken from the stack
     *
     * @param inst One of the ASTORE (ASTORE, ASTORE_0 - ASTORE_3) instructions. inst.var is the
     *     locals index
     */
    public void visitASTORE(ASTORE inst) throws SymbolicInstructionException {
        try {
            stack.setLocal(inst.var, stack.popOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Throws an error or exception in the symbolic frame. The symbolic stack is cleared and only a
     * reference to the exception remains on the symbolic stack. ToDo (Nils): Could some information
     * be saved here to record that an exception has occurred? See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/57">...</a>
     *
     * @param inst The ATHROW instruction
     */
    public void visitATHROW(ATHROW inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> top = stack.peekOperand();
            stack.clearOperandStack();
            stack.pushOperand(top);
            checkAndSetException(inst); // Todo: is that necessary here?
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Retrieves a boolean or byte from an array and puts it onto the symbolic stack
     *
     * @param inst The BALOAD instruction.
     */
    public void visitBALOAD(BALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof BooleanArrayValue barr) {
                boolean result = checkArrayBounds(barr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(barr.getElement(idx));
                } else {
                    enforceException();
                }
            } else if (arr instanceof ByteArrayValue barr) {
                boolean result = checkArrayBounds(barr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(barr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[BALOAD]: Unknown array type");
                stack.pushOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a boolean or byte into an array
     *
     * @param inst The BASTORE instruction.
     */
    public void visitBASTORE(BASTORE inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> val = stack.popOperand();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof BooleanArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val.asBooleanValue());
                } else {
                    enforceException();
                }
            } else if (ref instanceof ByteArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val.asByteValue());
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[BASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Pushes a byte onto the symbolic stack as an integer
     *
     * @param inst The BIPUSH instruction
     */
    public void visitBIPUSH(BIPUSH inst) throws SymbolicInstructionException {
        // ToDo (Nils): Some unforseen concequences because the byte is handled as an int?
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, inst.value));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Retrieves a char from an array and puts it onto the symbolic stack
     *
     * @param inst The CALOAD instruction.
     */
    public void visitCALOAD(CALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof CharArrayValue carr) {
                boolean result = checkArrayBounds(carr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(carr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[CALOAD]: Unknown array type");
                stack.pushOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a char into an array
     *
     * @param inst The CASTORE instruction.
     */
    public void visitCASTORE(CASTORE inst) throws SymbolicInstructionException {
        try {
            CharValue val = stack.popOperand().asCharValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof CharArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[CASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * No symbolic tracking needed here. Exceptions in case the object cannot be cast need to be
     * caught.
     *
     * @param inst The CHECKCAST instruction
     */
    public void visitCHECKCAST(CHECKCAST inst) throws SymbolicInstructionException {
        try {
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Casts a double value to a float and puts the result onto the symbolic stack
     *
     * @param inst The D2F instruction
     */
    public void visitD2F(D2F inst) throws SymbolicInstructionException {
        try {
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushOperand(d1.D2F());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Casts a double to an integer and puts the int onto the symbolic stack
     *
     * @param inst The D2I instruction
     */
    public void visitD2I(D2I inst) throws SymbolicInstructionException {
        try {
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushOperand(d1.D2I());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Casts a double to a long and puts the long onto the symbolic stack
     *
     * @param inst The D2L instruction
     */
    public void visitD2L(D2L inst) throws SymbolicInstructionException {
        try {
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.D2L());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Adds two doubles and pushes the result onto the symbolic stack
     *
     * @param inst The DADD instruction
     */
    public void visitDADD(DADD inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = (DoubleValue) stack.popWideOperand();
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DADD(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Retrieves a double from an array and puts it onto the symbolic stack
     *
     * @param inst The DALOAD instruction.
     */
    public void visitDALOAD(DALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof DoubleArrayValue darr) {
                boolean result = checkArrayBounds(darr, idx, inst.iid);
                if (result) {
                    stack.pushWideOperand(darr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[DALOAD]: Unknown array type");
                stack.pushWideOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a double into an array
     *
     * @param inst The DASTORE instruction.
     */
    public void visitDASTORE(DASTORE inst) throws SymbolicInstructionException {
        try {
            DoubleValue val = stack.popWideOperand().asDoubleValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof DoubleArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[DASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Compares two doubles and encodes the result as an integer that is put onto the symbolic stack
     *
     * @param inst The DCMPG instruction
     */
    public void visitDCMPG(DCMPG inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = stack.popWideOperand().asDoubleValue();
            DoubleValue d1 = stack.popWideOperand().asDoubleValue();
            stack.pushOperand(d1.DCMPG(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Compares two doubles and encodes the result as an integer that is put onto the symbolic stack
     *
     * @param inst The DCMPL instruction
     */
    public void visitDCMPL(DCMPL inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = stack.popWideOperand().asDoubleValue();
            DoubleValue d1 = stack.popWideOperand().asDoubleValue();
            stack.pushOperand(d1.DCMPL(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads the constant 0.0 onto the symbolic stack
     *
     * @param inst The DCONST_0 instruction
     */
    public void visitDCONST_0(DCONST_0 inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.doubleValue, 0.0));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads the constant 1.0 onto the symbolic stack
     *
     * @param inst The DCONST_1 instruction
     */
    public void visitDCONST_1(DCONST_1 inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.doubleValue, 1.0));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Divides two doubles and pushes the result onto the symbolic stack
     *
     * @param inst The DDIV instruction
     */
    public void visitDDIV(DDIV inst) throws SymbolicInstructionException {
        // ToDo (Nils):  What if one of the values is zero?
        try {
            DoubleValue d2 = (DoubleValue) stack.popWideOperand();
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DDIV(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a double from the symbolic locals onto the symbolic stack.
     *
     * @param inst One of the DLOAD instructions (DLOAD, DLOAD_0 - DLOAD_3)
     */
    public void visitDLOAD(DLOAD inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(stack.getWideLocal(inst.var));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Multiplies two doubles and pushes the result onto the symbolic stack
     *
     * @param inst The DMUL instruction
     */
    public void visitDMUL(DMUL inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = (DoubleValue) stack.popWideOperand();
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DMUL(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Negates a double and pushes the result onto the symbolic stack
     *
     * @param inst The DNEG instruction
     */
    public void visitDNEG(DNEG inst) throws SymbolicInstructionException {
        try {
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DNEG());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitDREM(DREM inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = (DoubleValue) stack.popWideOperand();
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DREM(d2, symbolicTraceHandler));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Sets the return value of the current symbolic frame to the double value on top of the
     * symbolic stack
     *
     * @param inst The DRETURN instruction
     */
    public void visitDRETURN(DRETURN inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "DRETURN");
            stack.setReturnValue(stack.popWideOperand());
            // checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores the top value from the symbolic stack (double) into a slot in the symbolic locals
     *
     * @param inst One of the DSTORE instructions (DSTORE, DSTORE_0 - DSTORE_3)
     */
    public void visitDSTORE(DSTORE inst) throws SymbolicInstructionException {
        try {
            stack.setWideLocal(inst.var, stack.popWideOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Subtracts two doubles and pushes the result onto the symbolic stack
     *
     * @param inst The DSUB instruction
     */
    public void visitDSUB(DSUB inst) throws SymbolicInstructionException {
        try {
            DoubleValue d2 = (DoubleValue) stack.popWideOperand();
            DoubleValue d1 = (DoubleValue) stack.popWideOperand();
            stack.pushWideOperand(d1.DSUB(d2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Duplicates the top value on the symbolic stack (only one word -> 8 bytes) | 1 | --> | 1 | | 1
     * |
     *
     * @param inst The DUP instruction
     */
    public void visitDUP(DUP inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(stack.peekOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Duplicates the top value on the symbolic stack (two words -> 16 bytes) | 1 | | 1 | | 2 | -->
     * | 2 | | 1 | | 2 |
     *
     * @param inst The DUP2 instruction
     */
    public void visitDUP2(DUP2 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(stack.peekWideOperand());
            stack.pushOperand(stack.peekWideOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Duplicate two words and insert them beneath a third word | 1 | | 1 | | 2 | --> | 2 | | 3 | |
     * 3 | | 1 | | 2 |
     *
     * @param inst The DUP2_X1 instruction
     */
    public void visitDUP2_X1(DUP2_X1 inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> word1 = stack.popOperand();
            Value<?, ?> word2 = stack.popOperand();
            Value<?, ?> word3 = stack.popOperand();
            stack.pushOperand(word2);
            stack.pushOperand(word1);
            stack.pushOperand(word3);
            stack.pushOperand(word2);
            stack.pushOperand(word1);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Duplicate two words and insert them beneath a fourth word | 1 | | 1 | | 2 | --> | 2 | | 3 | |
     * 3 | | 4 | | 4 | | 1 | | 2 |
     *
     * @param inst The DUP2_X2 instruction
     */
    public void visitDUP2_X2(DUP2_X2 inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> word1 = stack.popOperand();
            Value<?, ?> word2 = stack.popOperand();
            Value<?, ?> word3 = stack.popOperand();
            Value<?, ?> word4 = stack.popOperand();
            stack.pushOperand(word2);
            stack.pushOperand(word1);
            stack.pushOperand(word4);
            stack.pushOperand(word3);
            stack.pushOperand(word2);
            stack.pushOperand(word1);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Duplicate the top word and insert it beneath a second word | 1 | | 1 | | 2 | --> | 2 | | 1 |
     *
     * @param inst The DUP2_X1 instruction
     */
    public void visitDUP_X1(DUP_X1 inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> top = stack.popOperand();
            Value<?, ?> top2 = stack.popOperand();
            stack.pushOperand(top);
            stack.pushOperand(top2);
            stack.pushOperand(top);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }

    }

    /**
     * Duplicate the top word and insert it beneath the third word | 1 | | 1 | | 2 | --> | 2 | | 3 |
     * | 3 | | 1 |
     *
     * @param inst The DUP2_X1 instruction
     */
    public void visitDUP_X2(DUP_X2 inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> word1 = stack.popOperand();
            Value<?, ?> word2 = stack.popOperand();
            Value<?, ?> word3 = stack.popOperand();
            stack.pushOperand(word1);
            stack.pushOperand(word3);
            stack.pushOperand(word2);
            stack.pushOperand(word1);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Casts a float to a double and puts the result onto the symbolic stack
     *
     * @param inst The F2D instruction
     */
    public void visitF2D(F2D inst) throws SymbolicInstructionException {
        try {
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushWideOperand(f1.F2D());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Casts a float to an integer and puts the result onto the symbolic stack
     *
     * @param inst The F2I instruction
     */
    public void visitF2I(F2I inst) throws SymbolicInstructionException {
        try {
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.F2I());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitF2L(F2L inst) throws SymbolicInstructionException {
        try {
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushWideOperand(f1.F2L());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Adds two floats and adds the result onto the symbolic stack
     *
     * @param inst The FADD instruction
     */
    public void visitFADD(FADD inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FADD(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a float from an array and puts it onto the symbolic stack
     *
     * @param inst The FALOAD instruction
     */
    public void visitFALOAD(FALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof FloatArrayValue farr) {
                boolean result = checkArrayBounds(farr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(farr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[FALOAD]: Unknown array type");
                stack.pushOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a float into an array
     *
     * @param inst The FASTORE instruction
     */
    public void visitFASTORE(FASTORE inst) throws SymbolicInstructionException {
        try {
            FloatValue val = stack.popOperand().asFloatValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof FloatArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[FASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Compares two floats and encodes the result as an integer that is put onto the symbolic stack
     *
     * @param inst The FCMPG instruction
     */
    public void visitFCMPG(FCMPG inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FCMPG(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Compares two floats and encodes the result as an integer that is put onto the symbolic stack
     *
     * @param inst The FCMPL instruction
     */
    public void visitFCMPL(FCMPL inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FCMPL(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads the constant 0.0f as a float onto the symbolic stack
     *
     * @param inst The FCONST_0 instruction
     */
    public void visitFCONST_0(FCONST_0 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.floatValue, 0.0f));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads the constant 1.0f as a float onto the symbolic stack
     *
     * @param inst The FCONST_1 instruction
     */
    public void visitFCONST_1(FCONST_1 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.floatValue, 1.0f));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads the constant 2.0f as a float onto the symbolic stack
     *
     * @param inst The FCONST_2 instruction
     */
    public void visitFCONST_2(FCONST_2 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.floatValue, 2.0f));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Divides two floats and puts the result onto the symbolic stack
     *
     * @param inst The FDIV instruction
     */
    public void visitFDIV(FDIV inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FDIV(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a float from the symbolic locals onto the symbolic stack
     *
     * @param inst One of the FLOAD instructions (FLOAD, FLOAD_0 - FLOAD_3)
     */
    public void visitFLOAD(FLOAD inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(stack.getLocal(inst.var));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Multiplies two floats and puts the result onto the symbolic stack
     *
     * @param inst The FMUL instruction
     */
    public void visitFMUL(FMUL inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FMUL(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Negates a float and puts the result onto the symbolic stack
     *
     * @param inst The FNEG instruction
     */
    public void visitFNEG(FNEG inst) throws SymbolicInstructionException {
        try {
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FNEG());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the remaider of the divion of two flaots and puts the result onto the symbolic
     * stack WARNING: This is currently only the concrete value
     *
     * @param inst The FREM instruction
     */
    public void visitFREM(FREM inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FREM(f2, symbolicTraceHandler));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Sets the return value of the current symbolic frame to the float value on top of the symbolic
     * stack
     *
     * @param inst The FRETURN instruction
     */
    public void visitFRETURN(FRETURN inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "FRETURN");
            stack.setReturnValue(stack.popOperand());
            // checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts the float on top of the symbolic stack into one of the symbolic locals of the current
     * frame
     *
     * @param inst One of the FSTORE instructions (FSTORE, FSTORE_0 - FSTORE_3)
     */
    public void visitFSTORE(FSTORE inst) throws SymbolicInstructionException {
        try {
            stack.setLocal(inst.var, stack.popOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Subtracts two floats and puts the resulting FloatValuer onto the symbolic stack.
     *
     * @param inst The FSUB instruction.
     */
    public void visitFSUB(FSUB inst) throws SymbolicInstructionException {
        try {
            FloatValue f2 = stack.popOperand().asFloatValue();
            FloatValue f1 = stack.popOperand().asFloatValue();
            stack.pushOperand(f1.FSUB(f2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Fetches a field from an object instance and puts it onto the symbolic stack
     *
     * @param inst The GETFIELD instruction
     */
    public void visitGETFIELD(GETFIELD inst) throws SymbolicInstructionException {
        try {
            ObjectValue<?, ?> ref = stack.popOperand().asObjectValue();
            if (ref.getAddress() == ObjectValue.ADDRESS_NULL) {
                // The JVM throws a NullPointerException here: follow it like any other throwing
                // instruction instead of reading a field of null.
                stack.pushOperand(PlaceHolder.instance);
                checkAndSetException(inst);
                return;
            }

            int fieldIndex = classDepot.getFieldIndex(inst.cIdx, inst.name, false);

            Value<?, ?> val = ref.getField(fieldIndex);
            if (val == PlaceHolder.instance) {
                // Specific placeholder to attribute the concrete value in the following GETVALUE_
                val = new PlaceHolder(PlaceHolder.ValueOrigin.GETFIELD, inst, ref);
            }
            rememberReferenceRead(inst, ref, val);
            if (inst.desc.startsWith("D") || inst.desc.startsWith("J")) {
                stack.pushWideOperand(val);
            } else {
                stack.pushOperand(val);
            }
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    private Value<?, ?> fetchStaticField(GETSTATIC inst)
            throws ThreadAlreadyDisabledException, NoThreadContextException, ThreadAlreadyEnabledException,
            ClassNotFoundException {
        int runtimeFieldIndex = classDepot.getFieldIndex(inst.cIdx, inst.name, true);
        return ThreadHandler.getStaticField(
                currentThread().getId(), inst.cIdx, runtimeFieldIndex);
    }

    /**
     * Fetches a static field from an object and puts it onto the symbolic stack
     *
     * @param inst The GETSTATIC instruction
     */
    public void visitGETSTATIC(GETSTATIC inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.staticField(classDepot.getClassName(inst.cIdx));
            Value<?, ?> val;
            val = fetchStaticField(inst);
            if (val == PlaceHolder.instance) {
                // Specific placeholder to attribute the concrete value in the following GETVALUE_
                val = new PlaceHolder(PlaceHolder.ValueOrigin.GETSTATIC, inst, null);
            }
            rememberReferenceRead(inst, null, val);

            if (inst.desc.startsWith("D") || inst.desc.startsWith("J")) {
                stack.pushWideOperand(val);
            } else {
                stack.pushOperand(val);
            }
            // For static initializer
            // symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "GETSTATIC");

            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitGETVALUE_Object(GETVALUE_Object<?> inst) throws SymbolicInstructionException {
        try {
            visitGETVALUE_Object0(inst);
        } finally {
            lastReadInst = null;
            lastReadRef = null;
            lastReadValue = null;
        }
    }

    // The instruction that pushed the reference GETVALUE_Object checks (GETFIELD, GETSTATIC or
    // ALOAD, immediately before it), for the write-back of a resync; cleared by every GETVALUE_.
    private Instruction lastReadInst;
    private ObjectValue<?, ?> lastReadRef;
    private Value<?, ?> lastReadValue;

    private void rememberReferenceRead(Instruction inst, ObjectValue<?, ?> ref, Value<?, ?> value) {
        lastReadInst = inst;
        lastReadRef = ref;
        lastReadValue = value;
    }

    /**
     * The shadow of {@code inst}'s object in the heap, if there is one that may stand for it,
     * with its chars synchronised if it is a StringBuilder or StringBuffer.
     */
    private Value<?, ?> recoverFromHeap(GETVALUE_Object<?> inst, boolean isSymbolic) throws Exception {
        Value<?, ?> tmp = stack.getFromHeap(inst.address, inst.val);
        if ((tmp instanceof PatternValue pv && !pv.shadows(inst.val))
                || (tmp instanceof MatcherValue mv && !mv.shadows(inst.val))) {
            // A different object with the same identity hash: the regex shadows hold
            // exact concrete state, never reuse one for another object.
            tmp = null;
        }
        if (tmp == null) {
            return null;
        }
        if (isSymbolic) {
            tmp.MAKE_SYMBOLIC();
        }
        Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(currentThread().getId());
        shadowStateLogger.info("Recovered object from heap: {}", tmp);
        if (tmp instanceof StringBuilderValue sbv && inst.val instanceof CharSequence cs) {
            String chars = cs.toString();
            if (sbv.isUnknown() || sbv.getStringValue() == null) {
                // A change SWAT does not model left its chars unknown: take the concrete ones.
                sbv.resync(chars);
            } else if (!sbv.getStringValue().concrete.equals(chars)) {
                // Code SWAT does not track changed the buffer (e.g. StringWriter.write on the
                // buffer of getBuffer()): take the concrete chars
                sbv.resync(chars);
                recordShadowDivergence(inst, "StringBuilder chars changed untracked");
            }
        }
        return tmp;
    }

    /**
     * The shadow of a reference holds another object than the JVM ({@code stale}: another
     * address, or null): it missed a write of the reference by code SWAT does not track (another
     * thread, a library writing the field, reflection). Continue with a shadow of the concrete
     * object, as for a String or a primitive that diverged, and record the context loss. The
     * new shadow is written back to the field, static field or local the reference was read
     * from, so that the next read does not diverge again.
     */
    private void resyncReference(GETVALUE_Object<?> inst, Value<?, ?> stale, boolean isSymbolic, String what)
            throws Exception {
        stack.popOperand();
        Value<?, ?> fresh = recoverFromHeap(inst, isSymbolic);
        if (fresh == null) {
            fresh = ValueFactory.createObjectValue(inst.val, inst.address);
            if (isSymbolic) {
                fresh.MAKE_SYMBOLIC();
            }
            stack.putToHeap(inst.address, fresh, inst.val);
        }
        stack.pushOperand(fresh);
        String source = "";
        if (stale == lastReadValue) {
            if (lastReadInst instanceof GETFIELD gf && lastReadRef != null) {
                int fieldIndex = classDepot.getFieldIndex(gf.cIdx, gf.name, false);
                if (lastReadRef.getField(fieldIndex) == stale) {
                    lastReadRef.setField(fieldIndex, fresh);
                }
                source = " (field " + classDepot.getClassName(gf.cIdx) + "." + gf.name + ")";
            } else if (lastReadInst instanceof GETSTATIC gs) {
                setStaticField(fresh, gs.cIdx, gs.name);
                source = " (static field " + classDepot.getClassName(gs.cIdx) + "." + gs.name + ")";
            } else if (lastReadInst instanceof ALOAD al) {
                if (stack.getLocal(al.var) == stale) {
                    stack.setLocal(al.var, fresh);
                }
                source = " (local " + al.var + ")";
            }
        }
        recordShadowDivergence(inst, what + source + ": " + stale + " -> " + fresh);
    }

    private static final java.util.concurrent.atomic.AtomicInteger shadowDivergences =
            new java.util.concurrent.atomic.AtomicInteger();

    /**
     * Records that the shadow state diverged from the JVM and was taken from the concrete state:
     * a symbolic context loss, listed as the pseudo invocation {@code shadow-divergence} with the
     * class of the object. Logged for the first 100 divergences.
     */
    private void recordShadowDivergence(GETVALUE_Object<?> inst, String what) throws NoThreadContextException {
        if (shadowDivergences.incrementAndGet() <= 100) {
            logger.warn("[GETVALUE_Object] Shadow diverged from the JVM, taking the concrete object, causes context loss: {}",
                    what);
        }
        symbolicTraceHandler.recordSymbolicContextLoss();
        long threadId = currentThread().getId();
        String type = inst.val == null ? "null" : inst.val.getClass().getName();
        InvocationEntry entry = new InvocationEntry("shadow-divergence", type, "", false, -1, true);
        ThreadHandler.recordMissingInvocation(threadId, entry);
        ThreadHandler.recordContextLossInvocation(threadId, entry);
    }

    private void visitGETVALUE_Object0(GETVALUE_Object<?> inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> peek = stack.peekOperand();
            if (inst.val != null && (peek instanceof StringValue || peek instanceof BoxedValue<?>)) {
                // A String or boxed shadow whose value is not the object's is no key the exact
                // model of hash containers compares (see HashEntries.supported)
                boolean same = peek instanceof StringValue string
                        ? inst.val instanceof String s && s.equals(string.concrete)
                        : ((BoxedValue<?>) peek).getVal() != null && inst.val.equals(((BoxedValue<?>) peek).getVal().concrete);
                if (!same) {
                    ((ObjectValue<?, ?>) peek).valueUnknown = true;
                }
            }
            Value<?, ?> tmp;
            boolean isSymbolic = false;

            if (peek instanceof CapturingLambdaValue lambda && lambda.className == null && inst.val != null) {
                // Created by INVOKEDYNAMIC before the JVM named the generated class
                lambda.className = Util.formatClassName(inst.val.getClass().getName());
            }

            if (peek == PlaceHolder.symbolicInstance) {
                isSymbolic = true;
                peek = PlaceHolder.instance;
            }
            if (inst.i == 1) {
                isSymbolic = true;
            }

            /* if (peek instanceof LambdaPlaceHolder) {
                // remove the placeholder lambda value
                LambdaPlaceHolder lambdaPlaceHolder = (LambdaPlaceHolder) stack.popOperand();
                long key = lambdaPlaceHolder.getKey();
                int parentAddress = lambdaPlaceHolder.getParentAddress();
                // create a new object value (the return value from invoke dynamic)
                stack.pushOperand(ValueFactory.getLambdaObjectValue(inst.v, parentAddress, key));
            } else */

            if (peek instanceof ContainerPlaceHolder containerPlaceHolder) {
                stack.popOperand();
                stack.pushOperand(CollectionInvocation.resolve(
                        containerPlaceHolder, inst.val, inst.address, stack, symbolicTraceHandler));
            } else if (peek instanceof PlaceHolder placeHolder) {

                // remove the placeholder value
                stack.popOperand();
                // check if the object was created earlier and then reuse it
                tmp = recoverFromHeap(inst, isSymbolic);
                if (tmp != null) {
                    stack.pushOperand(tmp);
                } else if (inst.address == 0) {
                    SWATAssert.enforce(!isSymbolic, "Symbolic NULL object is not supported");
                    stack.pushOperand(ValueFactory.createNULLValue());
                } else {
                    tmp = ValueFactory.createObjectValue(inst.val, inst.address);
                    if (isSymbolic) {
                        tmp.MAKE_SYMBOLIC();
                    }
                    stack.pushOperand(tmp);
                    stack.putToHeap(inst.address, tmp, inst.val); // save the object for future use
                    if (placeHolder.origin == PlaceHolder.ValueOrigin.GETFIELD) {
                        ObjectValue<?, ?> ref = placeHolder.referenceValue;
                        GETFIELD gfInst = (GETFIELD) placeHolder.inst;

                        int fieldIndex = classDepot.getFieldIndex(gfInst.cIdx, gfInst.name, false);
                        ref.setField(fieldIndex, tmp);
                        Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(currentThread().getId());
                        shadowStateLogger.debug("Storing retrieved value in field {} of object {}",
                                gfInst.name, ref);
                    } else if (placeHolder.origin == PlaceHolder.ValueOrigin.GETSTATIC) {
                        GETSTATIC gsInst = (GETSTATIC) placeHolder.inst;
                        setStaticField(tmp, gsInst.cIdx, gsInst.name);
                        Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(currentThread().getId());
                        shadowStateLogger.debug("Storing retrieved value in field {}", gsInst.name);
                    }
                }
            } else if ((peek.asObjectValue()).getAddress() == ADDRESS_UNKNOWN) {
                // set the address of the object
                if (inst.address == 0) {
                    stack.popOperand();
                    stack.pushOperand(ValueFactory.createNULLValue());
                } else if (inst.val != null) {
                    if (inst.val instanceof String s) {
                        if (!inst.val.equals(peek.concrete)) {
                            // The shadow String diverged from the JVM (e.g. after a Reader call SWAT
                            // does not model filled a buffer). As for primitives, continue with the
                            // concrete value and record the context loss.
                            logger.warn("[GETVALUE_Object]: String on stack does not match expected value, causes context loss! Expected: {}, Actual: {}",
                                    inst.val, peek.concrete);
                            symbolicTraceHandler.recordSymbolicContextLoss();
                            stack.popOperand();
                            StringValue val = ValueFactory.createStringValue(s, inst.address);
                            stack.pushOperand(val);
                            stack.putToHeap(inst.address, val, s);
                        } else if (peek.formula == null) {
                            // TODO This needs to be cleaned up!
                            stack.popOperand();
                            StringValue val = ValueFactory.createStringValue(s, inst.address);
                            stack.pushOperand(val);
                            stack.putToHeap(inst.address, val, s);
                        } else {
                            (peek.asObjectValue()).setAddress(inst.address);
                            stack.putToHeap(inst.address, peek, inst.val);
                        }

                    } else {
                        if (peek instanceof MatcherValue mv) {
                            mv.bind(inst.val);
                        }
                        (peek.asObjectValue()).setAddress(inst.address);
                        stack.putToHeap(inst.address, peek, inst.val);
                    }
                } else {
                    // Need to obtain the Object address
                    (peek.asObjectValue()).setAddress(inst.address);
                    stack.putToHeap(inst.address, peek, inst.val);
                }
            } else if ((peek.asObjectValue()).getAddress() == ADDRESS_NULL) {
                if (inst.val != null) {
                    // The shadow missed a write of this reference (see resyncReference)
                    resyncReference(inst, peek, isSymbolic, "null shadow of a non-null reference");
                }
            } else {
                if (inst.val == null) {
                    logger.warn("Tolerating this case for INVOKEDYNAMIC, but could be error case");
                } else {
                    // Check if we're in delegation context
                    boolean inDelegation = false;
                    long threadId = Thread.currentThread().getId();
                    InstructionProcessor processor = ThreadHandler.getProcessor(threadId);
                    if (processor instanceof SymbolicInstructionProcessor sip) {
                        inDelegation = sip.isInDelegation();
                    }

                    // During delegation, object addresses can differ (e.g., PushbackReader vs IntReader)
                    // We need to replace the stack object with the actual delegated object
                    if (!inDelegation) {
                        if (peek.asObjectValue().getAddress() != inst.address) {
                            // The shadow missed a write of this reference (see resyncReference)
                            resyncReference(inst, peek, isSymbolic, "shadow of another object");
                        }
                    } else {
                        // In delegation context, fetch the actual delegated object and replace it on stack
                        if (peek.asObjectValue().getAddress() != inst.address) {
                            logger.debug(
                                    "Delegation detected: stack has @{}, instruction expects @{}. Fetching delegated object.",
                                    String.format("%08x", peek.asObjectValue().getAddress()),
                                    String.format("%08x", inst.address));

                            // Pop the wrapper object (e.g., PushbackReader)
                            stack.popOperand();

                            // Fetch the delegated object from the heap (e.g., IntReader)
                            Object heapObj = stack.getFromHeap(inst.address, inst.val);
                            if (heapObj instanceof Value<?, ?>) {
                                Value<?, ?> delegatedObject = (Value<?, ?>) heapObj;
                                // Push the delegated object onto the stack
                                stack.pushOperand(delegatedObject);
                                logger.debug("Replaced with delegated object: {}", delegatedObject);
                            } else if (inst.val != null) {
                                // If not in heap yet, create it from the instruction using ValueFactory
                                try {
                                    Value<?, ?> delegatedObject = de.uzl.its.swat.symbolic.value.ValueFactory
                                            .createObjectValue(inst.val, inst.address);
                                    stack.pushOperand(delegatedObject);
                                    stack.putToHeap(inst.address, delegatedObject, inst.val);
                                    logger.debug("Created new delegated object from instruction: {}", delegatedObject);
                                } catch (Exception e) {
                                    logger.error("Failed to create delegated object from instruction value", e);
                                    // Fall back to pushing peek back
                                    logger.warn("Could not create delegated object @{}, keeping original",
                                            String.format("%08x", inst.address));
                                    stack.pushOperand(peek);
                                }
                            } else {
                                // Fall back to pushing peek back
                                logger.warn("Could not find delegated object @{}, keeping original",
                                        String.format("%08x", inst.address));
                                stack.pushOperand(peek);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Artificial instruction used to fetch concrete boolean values
     *
     * @param inst The (artificial) GETVALUE_boolean instruction
     */
    public void visitGETVALUE_boolean(GETVALUE_boolean inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.booleanValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_byte instruction
     */
    public void visitGETVALUE_byte(GETVALUE_byte inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.byteValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_char instruction
     */
    public void visitGETVALUE_char(GETVALUE_char inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.charValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_double instruction
     */
    public void visitGETVALUE_double(GETVALUE_double inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.doubleValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_float instruction
     */
    public void visitGETVALUE_float(GETVALUE_float inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.floatValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_int instruction
     */
    public void visitGETVALUE_int(GETVALUE_int inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.intValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_long instruction
     */
    public void visitGETVALUE_long(GETVALUE_long inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.longValue);
    }

    /**
     * Artificial instruction used to fetch concrete values
     *
     * @param inst The (artificial) GETVALUE_short instruction
     */
    public void visitGETVALUE_short(GETVALUE_short inst) throws SymbolicInstructionException {
        visitGETVALUE_primitive(inst, ValueType.shortValue);
    }

    public void visitGETVALUE_void(GETVALUE_void inst) throws SymbolicInstructionException {
        // TODO: Why does the case exist if it does nothing?
    }

    /**
     * No symbolic tracking needed for the uncoditional jump.
     *
     * @param inst Either the GOTO or GOTO_w instruction
     */
    public void visitGOTO(GOTO inst) throws SymbolicInstructionException {
        try {
            merger.atGoto(inst.iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a byte and puts the result onto the symbolic stack
     *
     * @param inst The I2B instruction
     */
    public void visitI2B(I2B inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.I2B());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a char and puts the result onto the symbolic stack ToDo (Nils):
     * Symbolic information regarding the integer is currently lost here! See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/60">Issue
     * 60</a>
     *
     * @param inst The I2C instruction
     */
    public void visitI2C(I2C inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.I2C());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a double and puts the result onto the symbolic stack
     *
     * @param inst The I2D instruction
     */
    public void visitI2D(I2D inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushWideOperand(i1.I2D());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a float and puts the result onto the symbolic stack
     *
     * @param inst The I2F instruction
     */
    public void visitI2F(I2F inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.I2F());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a long and puts the result onto the symbolic stack
     *
     * @param inst The I2L instruction
     */
    public void visitI2L(I2L inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushWideOperand(i1.I2L());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Converts an integer to a short and puts the result onto the symbolic stack
     *
     * @param inst The I2S instruction
     */
    public void visitI2S(I2S inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.I2S());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Adds two integers and pushes the result onto the symbolic stack
     *
     * @param inst The IADD instruction
     */
    public void visitIADD(IADD inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IADD(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads an integer from an array and puts it onto the symbolic stack
     *
     * @param inst The IALOAD instruction
     */
    public void visitIALOAD(IALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof IntArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(arr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[IALOAD]: Unknown array type");
                stack.pushOperand(
                        ref.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise and of two integers in binary representation and puts the result onto
     * the symbolic stack
     *
     * @param inst The IAND instruction
     */
    public void visitIAND(IAND inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IAND(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores an integer into an array
     *
     * @param inst The IASTORE instruction
     */
    public void visitIASTORE(IASTORE inst) throws SymbolicInstructionException {
        try {
            IntValue val = stack.popOperand().asIntValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof IntArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[IASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 0 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_0(ICONST_0 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 0));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 1 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_1(ICONST_1 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 1));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 2 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_2(ICONST_2 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 3 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_3(ICONST_3 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 3));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 4 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_4(ICONST_4 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 4));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value 5 onto the symbolic stack
     *
     * @param inst Current instruction
     */
    public void visitICONST_5(ICONST_5 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, 5));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Load the int value -1 onto the symbolic stack
     *
     * @param inst Current ICONST_M1 instruction
     */
    public void visitICONST_M1(ICONST_M1 inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, -1));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Divides two integers and puts the result onto the symbolic stack.
     *
     * @param inst Current IDIV instruction
     */
    public void visitIDIV(IDIV inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i2.checkZero();
            // Check for exception
            boolean result = i2.concrete != 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));
            if (result) {
                stack.pushOperand(i1.IDIV(i2));
            } else {
                enforceException();
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Branches if the top value on the stack is equal to 0
     *
     * @param inst The IFEQ instruction
     */
    public void visitIFEQ(IFEQ inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            // IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFEQ();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Branches if the top value on the stack is greater or equal to 0
     *
     * @param inst The IFGE instruction
     */
    public void visitIFGE(IFGE inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFGE();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Branches if the top value on the stack is greater then 0
     *
     * @param inst The IFGT instruction
     */
    public void visitIFGT(IFGT inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFGT();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Branches if the top value on the stack is less or equal to 0
     *
     * @param inst The IFLE instruction
     */
    public void visitIFLE(IFLE inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFLE();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Branches if the top value on the stack is less then 0
     *
     * @param inst The IFLT instruction
     */
    public void visitIFLT(IFLT inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFLT();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the current Value is not equal to 0
     *
     * @param inst The IFNE instruction
     */
    public void visitIFNE(IFNE inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IFNE();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if an object is not null and saves the resulting symbolic formula as a path constraint
     *
     * @param inst The IFNONNULL instruction.
     */
    public void visitIFNONNULL(IFNONNULL inst) throws SymbolicInstructionException {
        try {
            ObjectValue<?, ?> o1 = stack.popOperand().asObjectValue();
            BooleanFormula constraint = o1.IFNONNULL();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if an object is null and saves the resulting symbolic formula as a path constraint
     *
     * @param inst The IFNULL instruction.
     */
    public void visitIFNULL(IFNULL inst) throws SymbolicInstructionException {
        try {
            ObjectValue<?, ?> o1 = stack.popOperand().asObjectValue();
            BooleanFormula constraint = o1.IFNULL();
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if two object references are equal and saves the resulting symbolic formula as a path
     * constraint
     *
     * @param inst The IF_ACMPEQ instruction.
     */
    public void visitIF_ACMPEQ(IF_ACMPEQ inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> v2 = stack.popOperand();
            Value<?, ?> v1 = stack.popOperand();
            BooleanFormula constraint;
            if (v1 instanceof StringValue s1 && v2 instanceof StringValue s2) {
                constraint = s1.IF_ACMPEQ(s2);
            } else {
                ObjectValue<?, ?> o1 = v1.asObjectValue();
                ObjectValue<?, ?> o2 = v2.asObjectValue();
                constraint = o1.IF_ACMPEQ(o2);
            }
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if two object references are not equal and saves the resulting symbolic formula as a
     * path constraint
     *
     * @param inst The IF_ACMPNE instruction.
     */
    public void visitIF_ACMPNE(IF_ACMPNE inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> v2 = stack.popOperand();
            Value<?, ?> v1 = stack.popOperand();
            BooleanFormula constraint;
            if (v1 instanceof StringValue s1 && v2 instanceof StringValue s2) {
                constraint = s1.IF_ACMPNE(s2);
            } else {
                ObjectValue<?, ?> o1 = v1.asObjectValue();
                ObjectValue<?, ?> o2 = v2.asObjectValue();
                constraint = o1.IF_ACMPNE(o2);
            }
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the two integers are equal
     *
     * @param inst The IF_ICMPEQ instruction
     */
    public void visitIF_ICMPEQ(IF_ICMPEQ inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPEQ(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public long determineIid(long iid) {
        long currentCnt = iidCounter.getOrDefault(iid, 0L);
        iidCounter.put(iid, currentCnt + 1);

        return GlobalStateForInstrumentation.createLoopIid(iid, (int) currentCnt);
    }

    /**
     * Checks if the integer is greater or equal to the second integer
     *
     * @param inst The IF_ICMPGE instruction
     */
    public void visitIF_ICMPGE(IF_ICMPGE inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPGE(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the integer is greater than the second integer
     *
     * @param inst The IF_ICMPGT instruction
     */
    public void visitIF_ICMPGT(IF_ICMPGT inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPGT(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the integer is less than or equal to the second integer
     *
     * @param inst The IF_ICMPLE instruction
     */
    public void visitIF_ICMPLE(IF_ICMPLE inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPLE(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the integer is greater than the second integer
     *
     * @param inst The IF_ICMPLT instruction
     */
    public void visitIF_ICMPLT(IF_ICMPLT inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPLT(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Checks if the wo integers are not equal
     *
     * @param inst The IF_ICMPNE instruction
     */
    public void visitIF_ICMPNE(IF_ICMPNE inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i1.IF_ICMPNE(i2);
            boolean isBranchTaken = isBranchTaken();
            long iid = determineIid(inst.iid);

            BranchCoverage.addVisitedBranch(inst.iid);

            merger.atBranch(inst.iid, isBranchTaken, constraint,
                    symbolicTraceHandler.checkAndSetBranch(isBranchTaken, constraint, iid),
                    ThreadHandler.getSolverContext(currentThread().getId()));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Increments an integer that is in the locals. No change to the symbolic stack
     *
     * @param inst The IINC instruction
     */
    public void visitIINC(IINC inst) throws SymbolicInstructionException {
        try {
            // ToDo (Nils): What happens if this is the first time the local is referenced? The next
            // line should return a Placeholder then
            IntValue i1 = stack.getLocal(inst.var).asIntValue();
            stack.setLocal(inst.var, i1.IINC(inst.increment));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads an integer from the locals onto the stack After this instruction a GETVALUE_int
     * instruction follows to fetch the concrete value if the sybolic locals did not contain the
     * value
     *
     * @param inst The ILOAD instruction (including ILOAD_0 - ILOAD_3)
     */
    public void visitILOAD(ILOAD inst) throws SymbolicInstructionException {
        try {
            // ToDO (Nils): Why are ILOAD_0 etc not present? Where did they catch them and used this
            // case?
            stack.pushOperand(stack.getLocal(inst.var));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Multiplies two integers and adds the result onto the symbolic stack
     *
     * @param inst The IMUL instruction
     */
    public void visitIMUL(IMUL inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IMUL(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Negates an integer and puts the resulting value onto the symbolic stack
     *
     * @param inst The INEG instruction
     */
    public void visitINEG(INEG inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.INEG());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Removes the object reference from the symbolic stack and pushes true onto the symbolic stack.
     * ToDo (Nils): Find a way to push the correct value onto the stack here See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/61">Issue
     * 61</a>
     *
     * @param inst The INSTANCEOF instruction.
     */
    public void visitINSTANCEOF(INSTANCEOF inst) throws SymbolicInstructionException {
        try {
            stack.popOperand();
            stack.pushOperand(PlaceHolder.instance);
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Records the branches a String or StringBuilder call takes inside the library, which their
     * models rely on (see {@link StringCallBranches}): its index checks, and pins of the concrete
     * values a model uses. On a normal return all of them held; a call that threw failed one of the
     * index checks, if the receiver's chars say so, and that exception is then fully explained by
     * the branches.
     *
     * @param returned Whether the call returned normally
     * @return Whether the call threw at one of its index checks
     */
    private boolean recordStringCallBranches(long iid, String name, String desc, ObjectValue<?, ?> instance, Value<?, ?>[] arguments, boolean returned) throws NoThreadContextException {
        return recordCallBranches(iid, name, StringCallBranches.of(instance, name, desc, arguments), returned);
    }

    /**
     * Records the branches of a library call (see {@link #recordStringCallBranches}): on a normal
     * return all of them held, a call that threw failed the first one that does not hold.
     *
     * @return Whether the call threw at one of its branches
     */
    private boolean recordCallBranches(long iid, String name, List<StringCallBranches.Branch> branches, boolean returned) throws NoThreadContextException {
        int failed = -1;
        for (int i = 0; i < branches.size() && failed < 0; i++) {
            if (branches.get(i).check() && !branches.get(i).holds()) failed = i;
        }
        // A normal return where an index check failed (or a throw where all held): the shadow
        // does not match the call; that is left to the model and to recordThrowingCall.
        if (branches.isEmpty() || returned == (failed >= 0)) return false;
        int last = returned ? branches.size() - 1 : failed;
        FormulaManager fmgr = ThreadHandler.getSolverContext(Thread.currentThread().getId()).getFormulaManager();
        for (int i = 0; i <= last; i++) {
            StringCallBranches.Branch branch = branches.get(i);
            if (!fmgr.extractVariables(branch.condition()).isEmpty()) {
                symbolicTraceHandler.checkAndSetLibraryBranch(branch.holds(), branch.condition(), determineIid(iid), "#" + name);
            }
        }
        return !returned;
    }

    /**
     * An instance call whose next instruction is neither its end nor its exception runs
     * instrumented code first: the callee itself, or application code a library method calls back
     * (StringBuilder.append(Object) calling toString(), HashMap.put calling hashCode()). No model
     * is applied then, so a library object with modelled state must not keep the state from before
     * as if it were still exact:
     *
     * <ul>
     *   <li>a StringBuilder receiver's chars become unknown if the method may change them (taken
     *       from the concrete value when next read); what the callback contributed to them is not
     *       tracked, so this is context loss;
     *   <li>a modelled container misses what the call stored or returned: context loss if its
     *       contents or the arguments are symbolic.
     * </ul>
     */
    private void callRunsApplicationCode(String owner, String name, String desc, long invokeId) throws NoThreadContextException {
        ObjectValue<?, ?> instance;
        Value<?, ?>[] arguments;
        try {
            instance = stack.getInstance();
            arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(desc), true);
        } catch (Exception e) {
            return; // the callee is instrumented code with its own frame
        }
        if (instance != null && CollectionInvocation.isContainer(instance)) {
            // No model is applied: the exact entries of a hash container are not known any more
            CollectionInvocation.escaped(instance, owner, name, desc, invokeId);
        }
        boolean containerArgument = false;
        for (Value<?, ?> argument : arguments) {
            containerArgument |= argument instanceof ObjectValue<?, ?> ov && ov.getContents() != null;
        }
        if (containerArgument && !Util.shouldInstrument(Util.formatClassName(owner))) {
            // Maybe a library method that calls back: it may change the containers it is given
            for (Value<?, ?> argument : arguments) {
                CollectionInvocation.escaped(argument, owner, name, desc, invokeId);
            }
        }
        if (instance instanceof de.uzl.its.swat.symbolic.value.reference.StringBuilderValue sbv) {
            if (sbv.unmodelledChange(name)) {
                logger.warn("StringBuilder.{} ran application code: its chars are not tracked, causes context loss", name);
                symbolicTraceHandler.recordSymbolicContextLoss();
            }
            return;
        }
        if (instance == null || !de.uzl.its.swat.symbolic.invoke.java.util.CollectionInvocation.isContainer(instance)) {
            return;
        }
        boolean symbolic;
        try {
            symbolic = instance.getContents() != null && instance.getContents().isSymbolic(new java.util.HashSet<>());
            for (Value<?, ?> argument : arguments) {
                symbolic |= argument != null && argument.isSymbolic();
            }
        } catch (Exception e) {
            symbolic = true;
        }
        if (symbolic) {
            logger.warn("Container call {} ran application code: no model applied, causes context loss", name);
            symbolicTraceHandler.recordSymbolicContextLoss();
        }
    }

    /**
     * As {@link #recordThrowingCall}, unless the call threw at an index check of a String or
     * StringBuilder method (see {@link #recordStringCallBranches}), which the trace then explains.
     */
    private void recordThrowingInstanceCall(long iid, String owner, String name, String desc, long invokeId) throws NoThreadContextException {
        boolean explained;
        try {
            ObjectValue<?, ?> instance = stack.getInstance();
            Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(desc), true);
            explained = recordStringCallBranches(iid, name, desc, instance, arguments, false);
            // A container call that threw is not modelled: its exact entries are given up
            CollectionInvocation.escaped(instance, owner, name, desc, invokeId);
        } catch (Exception e) {
            explained = false;
        }
        if (explained) {
            // Not an exception the static pre-analysis graph models (it walks over library calls).
            recordUnmodelledException(iid);
        } else {
            recordThrowingCall(iid, owner, name, desc, invokeId, true);
        }
    }

    /**
     * Handles a call to an uninstrumented method that threw instead of returning: its model, if it
     * has one, is not consulted (that happens on a normal return), and whether it throws may depend
     * on symbolic arguments, a branch nothing in the trace captures. With symbolic arguments the
     * search past this call is therefore incomplete, which is recorded as a context loss.
     */
    private void recordThrowingCall(long iid, String owner, String name, String desc, long invokeId, boolean isInstance) throws NoThreadContextException {
        // Thrown by uninstrumented code, or before the callee ran (a null receiver, an Error):
        // nothing the graph models.
        recordUnmodelledException(iid);
        boolean symbolic;
        try {
            Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(desc), isInstance);
            symbolic = isInstance && stack.getInstance().isSymbolic();
            for (Value<?, ?> argument : arguments) {
                symbolic = symbolic || argument.isSymbolic();
                // The call may have changed a container it was given before it threw
                CollectionInvocation.escaped(argument, owner, name, desc, invokeId);
            }
        } catch (Exception e) {
            symbolic = true; // cannot tell, so assume the worst
        }
        if (!symbolic && !InvocationHandler.isUninstrumentedObjectFactory(owner, name)) return;
        logger.warn("Invocation of method {} in class {} with arguments {} threw, causes context loss", name, owner, desc);
        symbolicTraceHandler.recordSymbolicContextLoss();
        long threadId = Thread.currentThread().getId();
        InvocationEntry entry = new InvocationEntry(owner, name, desc, isInstance, invokeId, true);
        ThreadHandler.recordMissingInvocation(threadId, entry);
        ThreadHandler.recordContextLossInvocation(threadId, entry);
    }

    /**
     * Invokes an interface method on an object reference from the symbolic stack
     *
     * @param inst The INVOKEINTERFACE instruction
     */
    public void visitINVOKEINTERFACE(INVOKEINTERFACE inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.call(inst.owner, inst.name, false);
            stack.newStackFrame(inst.desc, inst.owner, inst.name, true, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {

                ObjectValue<?, ?> instance = stack.getInstance();
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), true);
                recordStringCallBranches(inst.iid, inst.name, inst.desc, instance, arguments, true);
                Value<?, ?> retVal = InvocationHandler.invoke(
                        symbolicTraceHandler,
                        inst.desc,
                        inst.owner,
                        inst.name,
                        inst.invokeId,
                        new ArrayList<>(Arrays.asList(arguments)),
                        true,
                        instance);
                recordCallBranches(inst.iid, inst.name, CollectionInvocation.takeBranches(), true);
                stack.setReturnValue(retVal);

            } else if (stack.getNextInst() instanceof INVOKEMETHOD_EXCEPTION) {
                recordThrowingInstanceCall(inst.iid, inst.owner, inst.name, inst.desc, inst.invokeId);
            } else {
                callRunsApplicationCode(inst.owner, inst.name, inst.desc, inst.invokeId);
            }

            if (!inst.owner.equals("de/uzl/its/swat/Main")) {
                symbolicTraceHandler.recordInvocation(
                        determineIid(inst.iid), inst.getClass().getCanonicalName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Invokes an instance method on an object reference from the symbolic stack
     *
     * @param inst The INVOKESPECIAL instruction
     */
    public void visitINVOKESPECIAL(INVOKESPECIAL inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.call(inst.owner, inst.name, false);
            stack.newStackFrame(inst.desc, inst.owner, inst.name, true, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END && isUninitializedWindowThis()) {
                // The constructor of the window's superclass, uninstrumented, on this (see
                // ShadowContext.newStackFrame): there is no shadow for a model to initialize. this
                // gets its shadow from the concrete object at its first use; arguments with a
                // symbolic value the constructor may keep are lost.
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), true);
                for (Value<?, ?> argument : arguments) {
                    if (argument.isSymbolic() || InvocationHandler.hasSymbolicElement(argument)) {
                        symbolicTraceHandler.recordSymbolicContextLoss();
                        break;
                    }
                }
            } else if (stack.getNextInst() instanceof INVOKEMETHOD_END) {
                ObjectValue<?, ?> instance = stack.getInstance();
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), true);
                recordStringCallBranches(inst.iid, inst.name, inst.desc, instance, arguments, true);
                Value<?, ?> retVal = InvocationHandler.invoke(
                        symbolicTraceHandler,
                        inst.desc,
                        inst.owner,
                        inst.name,
                        inst.invokeId,
                        new ArrayList<>(Arrays.asList(arguments)),
                        true,
                        instance);
                recordCallBranches(inst.iid, inst.name, CollectionInvocation.takeBranches(), true);
                stack.setReturnValue(retVal);
            } else if (stack.getNextInst() instanceof INVOKEMETHOD_EXCEPTION) {
                recordThrowingInstanceCall(inst.iid, inst.owner, inst.name, inst.desc, inst.invokeId);
            } else {
                callRunsApplicationCode(inst.owner, inst.name, inst.desc, inst.invokeId);
            }

            if (!inst.owner.equals("de/uzl/its/swat/Main")) {
                symbolicTraceHandler.recordInvocation(
                        determineIid(inst.iid), inst.getClass().getCanonicalName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /** Whether the active frame's this is the placeholder of an uninitialized window's this. */
    private boolean isUninitializedWindowThis() throws Exception {
        Value<?, ?> self = stack.getLocal(0);
        return self != null && self.getClass() == PlaceHolder.class;
    }

    /**
     * Invokes a static method
     *
     * @param inst The INVOKESTATIC instruction
     */
    public void visitINVOKESTATIC(INVOKESTATIC inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.call(inst.owner, inst.name, true);
            stack.newStackFrame(inst.desc, inst.owner, inst.name, false, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), false);
                recordParseCallBranches(inst.iid, inst.owner, inst.name, inst.desc, arguments);
                Value<?, ?> retVal = InvocationHandler.invoke(
                        symbolicTraceHandler,
                        inst.desc,
                        inst.owner,
                        inst.name,
                        inst.invokeId,
                        new ArrayList<>(Arrays.asList(arguments)),
                        false,
                        null);
                recordCallBranches(inst.iid, inst.name, CollectionInvocation.takeBranches(), true);
                stack.setReturnValue(retVal);
            } else if (stack.getNextInst() instanceof INVOKEMETHOD_EXCEPTION) {
                recordThrowingStaticCall(inst.iid, inst.owner, inst.name, inst.desc, inst.invokeId);
            }

            if (!inst.owner.equals("de/uzl/its/swat/Main")) {
                symbolicTraceHandler.recordInvocation(
                        determineIid(inst.iid), inst.getClass().getCanonicalName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Records the branches of a parse call that returned normally (see {@link NumberParsing}): its
     * checks, which all held, then those that tell how its value is modelled.
     */
    private void recordParseCallBranches(long iid, String owner, String name, String desc, Value<?, ?>[] arguments) throws NoThreadContextException {
        List<StringCallBranches.Branch> checks = NumberParsing.branches(owner, name, desc, arguments);
        if (checks.isEmpty()) return;
        recordCallBranches(iid, name, checks, true);
        FormulaManager fmgr = ThreadHandler.getSolverContext(Thread.currentThread().getId()).getFormulaManager();
        for (StringCallBranches.Branch branch : NumberParsing.returnBranches(owner, name, desc, arguments)) {
            if (!fmgr.extractVariables(branch.condition()).isEmpty()) {
                symbolicTraceHandler.checkAndSetLibraryBranch(branch.holds(), branch.condition(), determineIid(iid), "#" + name);
            }
        }
    }

    /**
     * As {@link #recordThrowingCall}, unless the call is a parse call that threw a
     * NumberFormatException at one of its branches (see {@link NumberParsing#branches}), which the
     * trace then explains.
     */
    private void recordThrowingStaticCall(long iid, String owner, String name, String desc, long invokeId) throws NoThreadContextException {
        boolean explained;
        try {
            Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(desc), false);
            explained = recordCallBranches(iid, name, NumberParsing.branches(owner, name, desc, arguments), false);
        } catch (Exception e) {
            explained = false;
        }
        if (explained) {
            recordUnmodelledException(iid);
        } else {
            recordThrowingCall(iid, owner, name, desc, invokeId, false);
        }
    }

    /**
     * Invokes a virtual method on an object reference from the symbolic stack
     *
     * @param inst The INVOKEVIRTUAL instruction
     */
    public void visitINVOKEVIRTUAL(INVOKEVIRTUAL inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.call(inst.owner, inst.name, false);
            if (previousWasUnpack && isStaticMethod(inst.owner, inst.name, inst.desc)) {
                // A static method called through Method.invoke: the instrumentation invokes it like
                // an instance method, with Method.invoke's (null) receiver below the arguments.
                // The callee has no receiver, so the frame must not have one either.
                previousWasUnpack = false;
                stack.newStackFrame(inst.desc, inst.owner, inst.name, false, inst.iid);
                Frame callee = stack.popFrame();
                stack.popOperand(); // the null receiver
                callee.markReflective();
                stack.pushFrame(callee);
                symbolicTraceHandler.recordInvocation(determineIid(inst.iid), inst.getClass().getCanonicalName());
                return;
            }
            boolean reflective = previousWasUnpack;
            previousWasUnpack = false;
            stack.newStackFrame(inst.desc, inst.owner, inst.name, true, inst.iid);
            if (reflective) {
                stack.getActiveFrame().markReflective();
            }

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {
                ObjectValue<?, ?> instance = stack.getInstance();
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), true);
                recordStringCallBranches(inst.iid, inst.name, inst.desc, instance, arguments, true);
                Value<?, ?> retVal = InvocationHandler.invoke(
                        symbolicTraceHandler,
                        inst.desc,
                        inst.owner,
                        inst.name,
                        inst.invokeId,
                        new ArrayList<>(Arrays.asList(arguments)),
                        true,
                        instance);
                recordCallBranches(inst.iid, inst.name, CollectionInvocation.takeBranches(), true);
                stack.setReturnValue(retVal);
            } else if (stack.getNextInst() instanceof INVOKEMETHOD_EXCEPTION) {
                recordThrowingInstanceCall(inst.iid, inst.owner, inst.name, inst.desc, inst.invokeId);
            } else {
                callRunsApplicationCode(inst.owner, inst.name, inst.desc, inst.invokeId);
            }

            if (!inst.owner.equals("de/uzl/its/swat/Main")) {
                symbolicTraceHandler.recordInvocation(
                        determineIid(inst.iid), inst.getClass().getCanonicalName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Invokes a dynamic method
     *
     * @param inst The INVOKEDYNAMIC instruction
     */
    public void visitINVOKEDYNAMIC(INVOKEDYNAMIC inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.invokeDynamic();
            stack.newStackFrame(inst.desc, inst.owner, inst.name, false, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {
                Value<?, ?>[] arguments = stack.fetchArgumentsFromLocals(Type.getArgumentTypes(inst.desc), false);
                // A lambda capturing arguments for instrumented code: the capture itself only
                // stores them (see CapturingLambdaValue), the body runs when the lambda is called.
                CapturingLambdaValue lambda = inst.owner.equals("java/lang/invoke/LambdaMetafactory")
                        ? CapturingLambdaValue.create(
                                ThreadHandler.getSolverContext(currentThread().getId()),
                                ValueFactory.createNumericalValue(ValueType.intValue, arguments.length).asIntValue(),
                                inst.name, inst.desc, inst.lambda, arguments)
                        : null;
                if (lambda != null) {
                    logger.debug("[INVOKEDYNAMIC] Lambda capturing {} argument(s): {}", arguments.length, lambda);
                    stack.setReturnValue(lambda);
                } else {
                    Value<?, ?> retVal = InvocationHandler.invoke(
                            symbolicTraceHandler,
                            inst.desc,
                            inst.owner,
                            inst.name,
                            inst.invokeId,
                            new ArrayList<>(Arrays.asList(arguments)),
                            false,
                            null);
                    stack.setReturnValue(retVal);
                }
            } else if (stack.getNextInst() instanceof INVOKEMETHOD_EXCEPTION) {
                recordThrowingCall(inst.iid, inst.owner, inst.name, inst.desc, inst.invokeId, false);
            }

            if (!inst.owner.equals("de/uzl/its/swat/Main")) {
                symbolicTraceHandler.recordInvocation(
                        determineIid(inst.iid), inst.getClass().getCanonicalName());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise OR of two integers and puts the result onto the symbolic stack
     *
     * @param inst The IOR instruction
     */
    public void visitIOR(IOR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IOR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the modulo of two integers and puts the result onto the symbolic stack
     *
     * @param inst The IREM instruction
     */
    public void visitIREM(IREM inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            BooleanFormula constraint = i2.checkZero();
            // Check for exception
            boolean result = i2.concrete != 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));
            if (result) {
                stack.pushOperand(i1.IREM(i2));
            } else {
                enforceException();
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Sets the return value of the current symbolic frame to the int value on top of the symbolic
     * stack
     *
     * @param inst The IRETURN instruction
     */
    public void visitIRETURN(IRETURN inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "IRETURN");
            stack.setReturnValue(stack.popOperand());
            // checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Shifts an integer bitwise to the left and puts the result onto the symbolic stack
     *
     * @param inst The ISHL instruction
     */
    public void visitISHL(ISHL inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.ISHL(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Shifts an integer bitwise arithmetically to the right and puts the result onto the symbolic
     * stack
     *
     * @param inst The ISHR instruction
     */
    public void visitISHR(ISHR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.ISHR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts an integer from the symbolic stack into the symbolic locals
     *
     * @param inst The ISTORE instruction
     */
    public void visitISTORE(ISTORE inst) throws SymbolicInstructionException {
        try {
            stack.setLocal(inst.var, stack.popOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Subtracts two ints and puts the result onto the symbolic stack
     *
     * @param inst The ISUB instruction
     */
    public void visitISUB(ISUB inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.ISUB(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Shifts an integer bitwise logically to the right and puts the result onto the symbolic stack
     *
     * @param inst The IUSHR instruction
     */
    public void visitIUSHR(IUSHR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IUSHR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise exclusive OR of two integers and puts the result onto the symbolic
     * stack
     *
     * @param inst The IXOR instruction
     */
    public void visitIXOR(IXOR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            IntValue i1 = stack.popOperand().asIntValue();
            stack.pushOperand(i1.IXOR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Jump subroutine. No symbolic handling needed. ToDo (Nils): The instruction pushes the return
     * address onto the symbolic stack Should a placeholder be put here? See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/62">Issue
     * 62</a>
     *
     * @param inst Either the JSR or JSR_W instruction
     */
    public void visitJSR(JSR inst) throws SymbolicInstructionException {
    }

    public void visitL2D(L2D inst) throws SymbolicInstructionException {
        try {
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.L2D());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitL2F(L2F inst) throws SymbolicInstructionException {
        try {
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushOperand(i1.L2F());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitL2I(L2I inst) throws SymbolicInstructionException {
        try {
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushOperand(i1.L2I());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Adds two longs and adds the result onto the symbolic stack
     *
     * @param inst The LADD instruction
     */
    public void visitLADD(LADD inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LADD(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a long from an array and puts it onto the symbolic stack
     *
     * @param inst The LALOAD instruction
     */
    public void visitLALOAD(LALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof LongArrayValue larr) {
                boolean result = checkArrayBounds(larr, idx, inst.iid);
                if (result) {
                    stack.pushWideOperand(larr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[LALOAD]: Unknown array type");
                stack.pushWideOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise and of two longs in binary representation and puts the resulting long
     * onto the stack
     *
     * @param inst The LAND instruction
     */
    public void visitLAND(LAND inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LAND(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a long into an array
     *
     * @param inst The LASTORE instruction
     */
    public void visitLASTORE(LASTORE inst) throws SymbolicInstructionException {
        try {
            LongValue val = stack.popWideOperand().asLongValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof LongArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[LASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Compares two longs and adds the result encoded as an integer onto the symbolic stack
     *
     * @param inst The LCMP instruction
     */
    public void visitLCMP(LCMP inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushOperand(i1.LCMP(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts the constant 0L as a long onto the symbolic stack
     *
     * @param inst The LCONST_0 instruction
     */
    public void visitLCONST_0(LCONST_0 inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.longValue, 0L));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts the constant 1L as a long onto the symbolic stack
     *
     * @param inst The LCONST_1 instruction
     */
    public void visitLCONST_1(LCONST_1 inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.longValue, 1L));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts a constant string onto the symbolic stack
     *
     * @param inst The (artificial) LDC_String instruction
     */
    public void visitLDC_String(LDC_String inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createStringValue(inst.c, inst.address));
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts an object onto the symbolic stack
     *
     * @param inst The (artificial) LDC_Object instruction
     */
    public void visitLDC_Object(LDC_Object inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> tmp = stack.getFromHeap(inst.c, inst.obj);
            if (tmp != null) {
                stack.pushOperand(tmp);
            } else if (inst.c == 0) {
                stack.pushOperand(ValueFactory.createNULLValue());
            } else {
                stack.pushOperand(tmp = ValueFactory.createObjectValue(null, inst.c));
                stack.putToHeap(inst.c, tmp, inst.obj);
            }
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts a constant double onto the symbolic stack
     *
     * @param inst The (artificial) LDC_double instruction
     */
    public void visitLDC_double(LDC_double inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.doubleValue, inst.c));
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts a constant float onto the symbolic stack
     *
     * @param inst The (artificial) LDC_float instruction
     */
    public void visitLDC_float(LDC_float inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.floatValue, inst.c));
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a constant int onto the symbolic stack
     *
     * @param inst The (artificial) LDC_int instruction
     */
    public void visitLDC_int(LDC_int inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, inst.c));
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a constant long onto the symbolic stack
     *
     * @param inst The (artificial) LDC_long instruction
     */
    public void visitLDC_long(LDC_long inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(ValueFactory.createNumericalValue(ValueType.longValue, inst.c));
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Divides two longs and puts the result onto the symbolic stack
     *
     * @param inst The LDIV instruction
     */
    public void visitLDIV(LDIV inst) throws SymbolicInstructionException {
        try {
            LongValue l2 = stack.popWideOperand().asLongValue();
            LongValue l1 = stack.popWideOperand().asLongValue();
            BooleanFormula constraint = l2.checkZero();
            // Check for exception
            boolean result = l2.concrete != 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));
            if (result) {
                stack.pushWideOperand(l1.LDIV(l2));
            } else {
                enforceException();
            }

        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Loads a long from the symbolic locals and adds it to the symbolic stack
     *
     * @param inst One of the LLOAD isntructions (LLOAD, LLOAD_0 - LLOAD_3)
     */
    public void visitLLOAD(LLOAD inst) throws SymbolicInstructionException {
        try {
            stack.pushWideOperand(stack.getWideLocal(inst.var));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Multiplies two longs and puts the result onto the symbolic stack
     *
     * @param inst The LMUL instruction
     */
    public void visitLMUL(LMUL inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LMUL(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Negates a long and puts the result onto the symbolic stack
     *
     * @param inst The LNEG isntruction
     */
    public void visitLNEG(LNEG inst) throws SymbolicInstructionException {
        try {
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LNEG());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise or of two longs and puts the result onto the symbolic stack
     *
     * @param inst The LOR instruction
     */
    public void visitLOR(LOR inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LOR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the modulo of two longs and puts the result onto the symbolic stack
     *
     * @param inst The LREM instruction
     */
    public void visitLREM(LREM inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            BooleanFormula constraint = i2.checkZero();
            // Check for exception
            boolean result = i2.concrete != 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));
            if (result) {
                stack.pushWideOperand(i1.LREM(i2));
            } else {
                enforceException();
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Sets the return value of the current symbolic frame to the long value on top of the symbolic
     * stack
     *
     * @param inst The LRETURN instruction
     */
    public void visitLRETURN(LRETURN inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "lRETURN");
            stack.setReturnValue(stack.popWideOperand());
            // checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise left shift of a long and puts the result onto the symbolic stack
     *
     * @param inst The LSHL instruction
     */
    public void visitLSHL(LSHL inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LSHL(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise right shift of a long and puts the result onto the symbolic stack
     *
     * @param inst The LSHR instruction
     */
    public void visitLSHR(LSHR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LSHR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores the top value from the symbolic stack (long) into a slot in the symbolic locals
     *
     * @param inst One of the LSTORE instructions (LSTORE, LSTORE_0 - LSTORE_3)
     */
    public void visitLSTORE(LSTORE inst) throws SymbolicInstructionException {
        try {
            stack.setWideLocal(inst.var, stack.popWideOperand());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Subtracts two longs and puts the result onto the symbolic stack
     *
     * @param inst The LSUB instruction
     */
    public void visitLSUB(LSUB inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LSUB(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise logical right shift of a long and puts the result onto the symbolic
     * stack
     *
     * @param inst The LUSHR instruction
     */
    public void visitLUSHR(LUSHR inst) throws SymbolicInstructionException {
        try {
            IntValue i2 = stack.popOperand().asIntValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LUSHR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Calculates the bitwise exclusive or of two longs and puts the result onto the symbolic stack
     *
     * @param inst The LXOR instruction
     */
    public void visitLXOR(LXOR inst) throws SymbolicInstructionException {
        try {
            LongValue i2 = stack.popWideOperand().asLongValue();
            LongValue i1 = stack.popWideOperand().asLongValue();
            stack.pushWideOperand(i1.LXOR(i2));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * No symbolic behaviour defined.
     *
     * @param inst The MONITORENTER instruction.
     */
    public void visitMONITORENTER(MONITORENTER inst) throws SymbolicInstructionException {
        try {
            stack.popOperand();
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * No symbolic behaviour defined.
     *
     * @param inst The MONITOREXIT instruction.
     */
    public void visitMONITOREXIT(MONITOREXIT inst) throws SymbolicInstructionException {
        try {
            stack.popOperand();
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitCLINIT(CLINIT inst) throws SymbolicInstructionException {
        try {
            String owner = classDepot.getClassName(inst.cIdx);
            stack.newStackFrame(inst.desc, owner, inst.name, false, inst.iid);
            symbolicTraceHandler.recordInvocation(
                    determineIid(inst.iid), inst.getClass().getCanonicalName());
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
        // checkAndSetException(inst);
    }

    /** Whether the last instruction unpacked Method.invoke's arguments for the invoke that follows. */
    private boolean previousWasUnpack = false;

    private static boolean isStaticMethod(String owner, String name, String desc) {
        try {
            Class<?> cls = Class.forName(owner.replace('/', '.'), false, ClassLoader.getSystemClassLoader());
            for (java.lang.reflect.Method m : cls.getDeclaredMethods()) {
                if (m.getName().equals(name) && Type.getMethodDescriptor(m).equals(desc)) {
                    return java.lang.reflect.Modifier.isStatic(m.getModifiers());
                }
            }
        } catch (Throwable t) {
            // Not resolvable: treat as an instance method, as before.
        }
        return false;
    }

    public void visitUNPACK_INVOKE_PARAMETER(UNPACK_INVOKE_PARAMETER inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> top = stack.popOperand();
            if (stack.getNextInst() instanceof INVOKEVIRTUAL) {
                // Method.invoke(method, receiver, args): the call that follows takes the receiver
                // and the arguments, and its return value stands for Method.invoke's. The
                // Method's shadow below the receiver is dropped here; it was left on the operand
                // stack before, one value too many (e.g. the receiver of the StringBuilder.append
                // of "x" + m.invoke(...)). (The Constructor.newInstance path pops its
                // Constructor already.)
                Value<?, ?> receiver = stack.popOperand();
                stack.popOperand();
                stack.pushOperand(receiver);
            }
            if (top instanceof ObjectArrayValue param) {
                SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
                // Method.invoke passes primitives boxed; the invoke that follows takes them unboxed.
                Type[] paramTypes = stack.getNextInst() instanceof INVOKEVIRTUAL next
                        ? Type.getArgumentTypes(next.desc) : new Type[0];
                for (int i = 0; i < param.getSize().concrete; i++) {
                    Value<?, ?> v = param.getElement(new IntValue(context, i));
                    if (i < paramTypes.length && paramTypes[i].getSort() <= Type.DOUBLE
                            && v instanceof BoxedValue<?> boxed && boxed.getVal() != null) {
                        v = boxed.getVal();
                    }
                    if (v instanceof LongValue || v instanceof DoubleValue) {
                        stack.pushWideOperand(v);
                    } else {
                        stack.pushOperand(v);
                    }
                }
                previousWasUnpack = stack.getNextInst() instanceof INVOKEVIRTUAL;
            } else {
                unpackUntrackedArguments(inst, top);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * The argument array of Method.invoke or Constructor.newInstance is not tracked as an array:
     * made by the JDK or by code SWAT does not track (a plain ObjectValue or a placeholder), or
     * null. The arguments are taken from the concrete array: an object's shadow from the heap,
     * else a fresh one; a primitive from its box's shadow, else its concrete value. What the
     * array's shadow held is lost, so a call with parameters records context loss. Missing or
     * mistyped arguments get zero or null: the JVM throws IllegalArgumentException before the
     * callee runs, as for a tracked array.
     */
    private void unpackUntrackedArguments(UNPACK_INVOKE_PARAMETER inst, Value<?, ?> top) throws Exception {
        Instruction next = stack.getNextInst();
        String owner;
        String name;
        String desc;
        if (next instanceof INVOKEVIRTUAL call) {
            owner = call.owner;
            name = call.name;
            desc = call.desc;
        } else if (next instanceof INVOKESPECIAL call) {
            owner = call.owner;
            name = call.name;
            desc = call.desc;
        } else {
            throw new SymbolicInstructionException(inst,
                    "Unpacking an untracked argument array " + top + " before " + next);
        }
        Type[] paramTypes = Type.getArgumentTypes(desc);
        Object[] args = inst.args;
        for (int i = 0; i < paramTypes.length; i++) {
            Object arg = args != null && i < args.length ? args[i] : null;
            Value<?, ?> v = argumentValue(paramTypes[i], arg);
            if (paramTypes[i].getSize() == 2) {
                stack.pushWideOperand(v);
            } else {
                stack.pushOperand(v);
            }
        }
        previousWasUnpack = next instanceof INVOKEVIRTUAL;
        if (paramTypes.length > 0) {
            logger.warn("[UNPACK_INVOKE_PARAMETER] Arguments of {}.{}{} from an untracked array {}: taken from the JVM, causes context loss",
                    owner, name, desc, top);
            symbolicTraceHandler.recordSymbolicContextLoss();
            long threadId = currentThread().getId();
            InvocationEntry entry = new InvocationEntry(owner, name, desc, true, -1, true);
            ThreadHandler.recordMissingInvocation(threadId, entry);
            ThreadHandler.recordContextLossInvocation(threadId, entry);
        }
    }

    /** The shadow of a concrete reflective argument for a parameter of the given type. */
    private Value<?, ?> argumentValue(Type type, Object arg) throws Exception {
        if (type.getSort() > Type.DOUBLE) {
            if (arg == null) {
                return ValueFactory.createNULLValue();
            }
            int address = System.identityHashCode(arg);
            Value<?, ?> shadow = shadowOf(arg, address);
            if (shadow == null) {
                shadow = ValueFactory.createObjectValue(arg, address);
                stack.putToHeap(address, shadow, arg);
            }
            return shadow;
        }
        if (arg != null && shadowOf(arg, System.identityHashCode(arg)) instanceof BoxedValue<?> boxed
                && boxed.getVal() != null && matchesSort(boxed.getVal(), type)) {
            return boxed.getVal();
        }
        Number n = arg instanceof Number num ? num
                : arg instanceof Character c ? (int) c.charValue() : 0;
        return switch (type.getSort()) {
            case Type.BOOLEAN -> ValueFactory.createNumericalValue(ValueType.booleanValue, Boolean.TRUE.equals(arg));
            case Type.CHAR -> ValueFactory.createNumericalValue(ValueType.charValue, (char) n.intValue());
            case Type.BYTE -> ValueFactory.createNumericalValue(ValueType.byteValue, n.byteValue());
            case Type.SHORT -> ValueFactory.createNumericalValue(ValueType.shortValue, n.shortValue());
            case Type.INT -> ValueFactory.createNumericalValue(ValueType.intValue, n.intValue());
            case Type.LONG -> ValueFactory.createNumericalValue(ValueType.longValue, n.longValue());
            case Type.FLOAT -> ValueFactory.createNumericalValue(ValueType.floatValue, n.floatValue());
            default -> ValueFactory.createNumericalValue(ValueType.doubleValue, n.doubleValue());
        };
    }

    private static boolean matchesSort(Value<?, ?> v, Type type) {
        return switch (type.getSort()) {
            case Type.BOOLEAN -> v instanceof BooleanValue;
            case Type.CHAR -> v instanceof CharValue;
            case Type.BYTE -> v instanceof ByteValue;
            case Type.SHORT -> v instanceof ShortValue;
            case Type.INT -> v instanceof IntValue;
            case Type.LONG -> v instanceof LongValue;
            case Type.FLOAT -> v instanceof FloatValue;
            default -> v instanceof DoubleValue;
        };
    }

    /** The heap's shadow of a concrete object, or null. */
    private Value<?, ?> shadowOf(Object concrete, int address) {
        Value<?, ?> v = stack.getFromHeap(address, concrete);
        if ((v instanceof PatternValue pv && !pv.shadows(concrete))
                || (v instanceof MatcherValue mv && !mv.shadows(concrete))) {
            return null;
        }
        return v;
    }

    public void visitSET_FIELD_REFLECTION(SET_FIELD_REFLECTION inst) throws SymbolicInstructionException {
        try {

            stack.newStackFrame(inst.desc, inst.owner, inst.name, true, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {
                String reflectFieldName = inst.reflectFieldName;
                String reflectObjectOwner = inst.reflectObjectOwner;
                boolean isWideOperand = inst.isWideOperand;

                Value<?, ?> valueToSet;
                // Todo: Concerning the wideOperand, is the way in set or get field better? I guess both should work?
                if (isWideOperand) {
                    valueToSet = stack.getWideLocal(2);
                } else {
                    valueToSet = stack.getLocal(2);
                }

                // Value<?, ?> fieldObject = stack.getLocal(0);
                // ToDo: Any easier way? And does it always work?
                // ToDo: Is it possible, that the field is static?
                int cIdx = classDepot.getClassIndex(reflectObjectOwner);
                if (Modifier.isStatic(inst.modifiers)) {
                    setStaticField(valueToSet, cIdx, reflectFieldName);
                } else {
                    ObjectValue<?, ?> targetObject = (ObjectValue<?, ?>) stack.getLocal(1);
                    int fieldIndex = classDepot.getFieldIndex(cIdx, reflectFieldName, false);
                    targetObject.setField(fieldIndex, valueToSet);
                }

                stack.setReturnValue(PlaceHolder.instance);
            }

            // No INVOKEVIRTUAL after this instruction, thus no need to put everything back to the
            // shadow stack
            // ToDo: Is there a better solution with which we could preserver the general pattern with INVOKEVIRTUAL?
            // stack.pushOperand(fieldObject);
            // stack.pushOperand(targetObject);
            // if (isWideOperand) {
            //    stack.pushWideOperand(valueToSet);
            // } else {
            //     stack.pushOperand(valueToSet);
            // }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitGET_FIELD_REFLECTION(GET_FIELD_REFLECTION inst) throws SymbolicInstructionException {
        try {
            stack.newStackFrame(inst.desc, inst.owner, inst.name, true, inst.iid);

            if (stack.getNextInst() instanceof INVOKEMETHOD_END) {

                // ArrayList<Value<?, ?>> arguments = stack.getLocals();

                String reflectFieldName = inst.reflectFieldName;
                String reflectObjectOwner = inst.reflectObjectOwner;

                // Value<?, ?> fieldObject = stack.getLocal(0);

                int cIdx = classDepot.getClassIndex(reflectObjectOwner);

                Value<?, ?> getObject;
                if (Modifier.isStatic(inst.modifiers)) {
                    getObject = fetchStaticField(new GETSTATIC(inst.iid, cIdx, reflectFieldName, inst.desc));
                } else {
                    ObjectValue<?, ?> targetObject = (ObjectValue<?, ?>) stack.getLocal(1);

                    int fieldIndex = classDepot.getFieldIndex(cIdx, reflectFieldName, false);
                    getObject = targetObject.getField(fieldIndex);
                }
                if (inst.name.equals("get")
                        && !(getObject instanceof ObjectValue<?, ?>)
                        && !(getObject instanceof PlaceHolder)) {
                    // Field.get boxes the value of a primitive field
                    getObject = getObject.asObjectValue();
                }
                // if (getObject instanceof DoubleValue || getObject instanceof LongValue) {
                //     stack.pushWideOperand(getObject);
                // } else {
                //     stack.pushOperand(getObject);
                // }

                stack.setReturnValue(getObject);
            }

        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitNEW(NEW inst) throws SymbolicInstructionException {
        try {
            String className = classDepot.getClassName(inst.cIdx);
            int nFields = classDepot.getFieldCountWithReflection(className, null, false);
            stack.pushOperand(ValueFactory.createObjectValue(nFields, className));

            // For static initializer
            // setArgumentsAndNewFrame("()V", oi.getClassName().replace(".", "/"),
            // clinitFunctionName, false, inst);
            symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "NEW");
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitNEWARRAY(NEWARRAY inst) throws SymbolicInstructionException {
        try {
            IntValue size = stack.popOperand().asIntValue();
            BooleanFormula constraint = size.checkPositive();
            boolean result = size.concrete >= 0;
            symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid));

            if (result) {
                switch (inst.atype) {
                    case 4 -> // T_BOOLEAN
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.booleanValue, size, -1));
                    case 5 -> // T_CHAR
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.charValue, size, -1));
                    case 6 -> // T_FLOAT
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.floatValue, size, -1));
                    case 7 -> // T_DOUBLE
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.doubleValue, size, -1));
                    case 8 -> // T_BYTE
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.byteValue, size, -1));
                    case 9 -> // T_SHORT
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.shortValue, size, -1));
                    case 10 -> // T_INT
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.intValue, size, -1));
                    case 11 -> // T_LONG
                        stack.pushOperand(ValueFactory.createArrayValue(ValueType.longValue, size, -1));
                    default ->
                        throw new SymbolicInstructionException(inst, "Unknown primitive type: " + inst.atype + "!");
                }
            } else {
                enforceException();
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Nothing to do here ;D
     *
     * @param inst The NOP instruction.
     */
    public void visitNOP(NOP inst) throws SymbolicInstructionException {
    }

    /**
     * Pops the top value from the symbolic stack.
     *
     * @param inst The POP instruction
     */
    public void visitPOP(POP inst) throws SymbolicInstructionException {
        try {
            stack.popOperand();
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Pops the top two values from the symbolic stack.
     *
     * @param inst The POP2 instruction
     */
    public void visitPOP2(POP2 inst) throws SymbolicInstructionException {
        try {
            stack.popWideOperand();
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Puts a value into the field of an object reference The handling has changed in the JVM: - <a
     * href="https://docs.oracle.com/javase/specs/jvms/se11/html/jvms-6.html#jvms-6.5.putfield">SE11
     * (new)</a> - <a
     * href="https://docs.oracle.com/javase/specs/jvms/se7/html/jvms-6.html#jvms-6.5.putfield">SE7
     * (Old)</a>
     *
     * @param inst The PUTFIELD instruction
     */
    public void visitPUTFIELD(PUTFIELD inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> value;
            if (inst.desc.startsWith("D") || inst.desc.startsWith("J")) {
                value = stack.popWideOperand();
            } else {
                value = stack.popOperand();
            }
            ObjectValue<?, ?> ref = stack.popOperand().asObjectValue();
            if (ref.getAddress() == ObjectValue.ADDRESS_NULL) {
                // NullPointerException, see visitGETFIELD
                checkAndSetException(inst);
                return;
            }
            int fieldIndex = classDepot.getFieldIndex(inst.cIdx, inst.name, false);
            try {
                ref.setField(fieldIndex, value);
            } catch (Exception e) {
                throwError(inst, e);
            }
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    private void setStaticField(Value<?, ?> value, int cIdx, String name)
            throws ThreadAlreadyEnabledException, ThreadAlreadyDisabledException, NoThreadContextException,
            ClassNotFoundException {
        int fieldIndex = classDepot.getFieldIndex(cIdx, name, true);
        ThreadHandler.setStaticField(
                Thread.currentThread().getId(), cIdx, fieldIndex, value);
    }

    /**
     * Puts a value into a static field of a class
     *
     * @param inst The PUTSTATIC instruction
     */
    public void visitPUTSTATIC(PUTSTATIC inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.staticField(classDepot.getClassName(inst.cIdx));
            Value<?, ?> value;
            if (inst.desc.startsWith("D") || inst.desc.startsWith("J")) {
                value = stack.popWideOperand();
            } else {
                value = stack.popOperand();
            }

            setStaticField(value, inst.cIdx, inst.name);
            // For static initializer
            // symbolicTraceHandler.addSpecialElement(determineIid(inst.iid), "PUTSTATIC");

            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Unconditional jump no handling needed
     *
     * @param inst The RET instruction
     */
    public void visitRET(RET inst) throws SymbolicInstructionException {
    }

    /**
     * Returns void from method, no handling needed (here)
     *
     * @param inst The RETURN instruction
     */
    public void visitRETURN(RETURN inst) throws SymbolicInstructionException {
        // checkAndSetException(inst);
    }

    /**
     * Retrieves a short from an array and puts it onto the symbolic stack
     *
     * @param inst The SALOAD instruction.
     */
    public void visitSALOAD(SALOAD inst) throws SymbolicInstructionException {
        try {
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> arr = (ObjectValue<?, ?>) stack.popOperand();
            if (arr instanceof ShortArrayValue sarr) {
                boolean result = checkArrayBounds(sarr, idx, inst.iid);
                if (result) {
                    stack.pushOperand(sarr.getElement(idx));
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, arr);
                logger.warn("[SALOAD]: Unknown array type");
                stack.pushOperand(
                        arr.getName() != null
                                ? PlaceHolder.symbolicInstance
                                : PlaceHolder.instance);
                checkAndSetException(inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Stores a short into an array
     *
     * @param inst The SASTORE instruction.
     */
    public void visitSASTORE(SASTORE inst) throws SymbolicInstructionException {
        try {
            ShortValue val = stack.popOperand().asShortValue();
            IntValue idx = stack.popOperand().asIntValue();
            ObjectValue<?, ?> ref = (ObjectValue<?, ?>) stack.popOperand();
            if (ref instanceof ShortArrayValue arr) {
                boolean result = checkArrayBounds(arr, idx, inst.iid);
                if (result) {
                    arr.storeElement(idx, val);
                } else {
                    enforceException();
                }
            } else {
                recordUntrackedBoundsCheck(inst, idx, ref);
                logger.warn("[SASTORE]: Unknown array type");
                recordUntrackedStore(ref, val, inst);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Pushes a short onto the symbolic stack as an integer
     *
     * @param inst The SIPUSH instruction
     */
    public void visitSIPUSH(SIPUSH inst) throws SymbolicInstructionException {
        try {
            stack.pushOperand(ValueFactory.createNumericalValue(ValueType.intValue, inst.value));
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Swaps the top two words on the symbolic stack
     *
     * @param inst The SWAP instruction
     */
    public void visitSWAP(SWAP inst) throws SymbolicInstructionException {
        try {
            Value<?, ?> v1 = stack.popOperand();
            Value<?, ?> v2 = stack.popOperand();
            stack.pushOperand(v1);
            stack.pushOperand(v2);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitINVOKEMETHOD_EXCEPTION(INVOKEMETHOD_EXCEPTION inst) throws SymbolicInstructionException {
        try {
            if (stack.getFrameStack().size() == 1) {
                logger.warn(
                        "[INVOKEMETHOD_EXCEPTION]: Terminating symbolic execution due to stack size"
                                + " (1)");
                Intrinsics.terminate();
                return;
            }
            Frame callee = stack.popFrame();
            if (isLibraryFrame(callee) || callee.isUntracked()) {
                // The exception comes out of library code that ran application code first (a
                // callback): the graph has the call as a plain library call, so it cannot say
                // where this goes. (One thrown before any application code ran is recorded at the
                // call, see recordThrowingCall.) Likewise out of an untracked method, whose
                // branches the trace does not have.
                recordUnmodelledException(inst.iid);
            }
            stack.pushOperand(
                    PlaceHolder.instance); // placeholder for the exception object ToDo: More specific
            // placeholder
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Removes a frame from the stack frame and puts the removed frame's return value onto the old
     * (current) frame's stack
     *
     * @param inst INVOKEMETHOD_END
     */
    public void visitINVOKEMETHOD_END(INVOKEMETHOD_END inst) throws SymbolicInstructionException {
        try {
            Frame old = stack.popFrame();
            if (old.isReflective()) {
                stack.pushOperand(reflectiveResult(old));
            } else if (old.nReturnWords == 2) {
                stack.pushWideOperand(old.getRet());
            } else if (old.nReturnWords == 1) {
                stack.pushOperand(old.getRet());
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * What Method.invoke returns for a call whose frame ended: null for a void method, a box
     * (address unknown, bound by the GETVALUE_Object that follows) for a primitive.
     */
    private Value<?, ?> reflectiveResult(Frame callee) throws Exception {
        if (callee.nReturnWords == 0) {
            return ValueFactory.createNULLValue();
        }
        Value<?, ?> ret = callee.getRet();
        SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
        if (ret instanceof IntValue v) {
            return new IntegerObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof LongValue v) {
            return new LongObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof BooleanValue v) {
            return new BooleanObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof CharValue v) {
            return new CharacterObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof ByteValue v) {
            return new ByteObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof ShortValue v) {
            return new ShortObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof FloatValue v) {
            return new FloatObjectValue(context, v, ADDRESS_UNKNOWN);
        } else if (ret instanceof DoubleValue v) {
            return new DoubleObjectValue(context, v, ADDRESS_UNKNOWN);
        }
        return ret;
    }

    /**
     * Removes a frame from the stack frame if the precedent new created a clinit frame, otherwise
     * does nothing.
     *
     * @param inst INVOKEMETHOD_END
     */
    public void visitINVOKECLINIT_END(INVOKECLINIT_END inst) throws SymbolicInstructionException {
        try {
            symbolicTraceHandler.recordInvocation(
                    determineIid(inst.iid), inst.getClass().getCanonicalName());
            if (stack.getActiveFrame().getMethodName().equals(inst.name)) {
                stack.popFrame();
            } else {
                logger.warn("[INVOKECLINIT_END]: Unknown method");
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    public void visitMAKE_SYMBOLIC(MAKE_SYMBOLIC inst) throws SymbolicInstructionException {
    }

    public void visitLOOP_BEGIN(LOOP_BEGIN inst) throws SymbolicInstructionException {
        /*int loopCnt = loopCounter.getOrDefault(inst.iid, 0);
        loopCounter.put(inst.iid, loopCnt + 1);
        loops.push(inst.iid);
         */
    }

    public void visitLOOP_END(LOOP_END inst) throws SymbolicInstructionException {
    }

    public void visitSPECIAL(SPECIAL inst) throws SymbolicInstructionException {
    }

    /**
     * Where the sides of a merged diamond meet again: gives the locals their merged formulas (see
     * symbolic/summary/Merger).
     *
     * @param inst The SUMMARY_JOIN probe
     */
    public void visitSUMMARY_JOIN(SUMMARY_JOIN inst) throws SymbolicInstructionException {
        try {
            merger.atJoin(inst.join);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Reports the state at a loop head with the next branch, if it has one (see LoopStateMatcher).
     *
     * @param inst The LOOP_HEAD probe
     */
    public void visitLOOP_HEAD(LOOP_HEAD inst) throws SymbolicInstructionException {
        try {
            long id = currentThread().getId();
            String state = LoopStateMatcher.stateOf(inst, stack, ThreadHandler.getStaticFields(id),
                    ThreadHandler.getActiveThreadContextIds().size());
            if (state != null) {
                symbolicTraceHandler.addLoopState(state);
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Notes the caller's state at a call site with loop facts, for the states of loop heads the
     * callee reaches (see LoopStateMatcher).
     *
     * @param inst The LOOP_CALL probe
     */
    public void visitLOOP_CALL(LOOP_CALL inst) throws SymbolicInstructionException {
        try {
            LoopStateMatcher.enterCall(inst, stack);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Creates a multidimensional array of references. Currently, no symbolic handling here because
     * arrays are not of primitive type? See: <a
     * href="https://git.its.uni-luebeck.de/research-projects/pet-hmr/knife-fuzzer/-/issues/63">Issue
     * 63</a>
     *
     * @param inst The MULTIANEWARRAY instruction
     */
    public void visitMULTIANEWARRAY(MULTIANEWARRAY inst) throws SymbolicInstructionException {

        try {
            IntValue[] dims = new IntValue[inst.dims];
            for (int i = 0; i < dims.length; i++) {
                IntValue i1 = stack.popOperand().asIntValue();
                BooleanFormula constraint = i1.checkPositive();
                boolean result = i1.concrete >= 0;
                symbolicTraceHandler.checkAndSetBranch(result, constraint, determineIid(inst.iid), "#" + i);
                dims[dims.length - i - 1] = i1;
            }
            for (IntValue dim : dims) {
                if (dim.concrete < 0) {
                    // NegativeArraySizeException before anything is allocated (JVMS), as for NEWARRAY
                    enforceException();
                    return;
                }
            }

            int levels = 0;
            while (levels < inst.desc.length() && inst.desc.charAt(levels) == '[') {
                levels++;
            }
            String leaf = inst.desc.substring(levels);
            Value<?, ?> arr;
            if (dims.length == levels && (!leaf.startsWith("L") || leaf.equals("Ljava/lang/String;"))) {
                SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
                arr = ArrayArrayValue.arrayMagic(context, inst.desc, dims);
            } else {
                // Fewer dimensions than the type (new float[2][3][]) or object leaves other than
                // String (new Object[2][3]), which ArrayArrayValue cannot hold: nested arrays of
                // references, as ANEWARRAY makes them for each level, with null leaves.
                arr = nestedObjectArray(inst.desc, dims, 0);
            }
            stack.pushOperand(arr);
            checkAndSetException(inst);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * The array of type {@code desc} with the dimensions from {@code level} on, as nested
     * ObjectArrayValues: each level's elements are the next level's arrays, the last allocated
     * level's are null.
     */
    private ObjectArrayValue nestedObjectArray(String desc, IntValue[] dims, int level) throws Exception {
        String elementDesc = desc.substring(1);
        // Named as ANEWARRAY names its type: an internal name, or an array descriptor
        String elementType = elementDesc.startsWith("L")
                ? elementDesc.substring(1, elementDesc.length() - 1) : elementDesc;
        ObjectArrayValue arr = ValueFactory.createObjectArrayValue(elementType, dims[level]);
        SolverContext context = ThreadHandler.getSolverContext(currentThread().getId());
        for (int i = 0; i < dims[level].concrete; i++) {
            Value<?, ?> element = level + 1 < dims.length
                    ? nestedObjectArray(elementDesc, dims, level + 1) : ValueFactory.createNULLValue();
            arr.storeElement(new IntValue(context, i), element);
        }
        return arr;
    }

    /**
     * Builds a path-constraint based on where the execution continues. ToDo (Nils): Constraint
     * correctness not verified!
     *
     * @param inst The LOOKUPSWITCH instruction.
     */
    public void visitLOOKUPSWITCH(LOOKUPSWITCH inst) throws SymbolicInstructionException {
        try {
            int[] keys = inst.keys;

            IntValue i1 = stack.popOperand().asIntValue();
            for (int key : keys) {
                BooleanFormula result = i1.IF_ICMPEQ(
                        ValueFactory.createNumericalValue(ValueType.intValue, key)
                                .asIntValue());
                symbolicTraceHandler.checkAndSetBranch(
                        i1.concrete == key, result, determineIid(inst.iid), "#" + key);

                if (i1.concrete == key)
                    return;
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Builds a path-constraint based on where the execution continues. ToDo (Nils): Constraint
     * correctness not verified!
     *
     * @param inst The TABLESWITCH instruction.
     */
    public void visitTABLESWITCH(TABLESWITCH inst) throws SymbolicInstructionException {
        try {
            IntValue i1 = stack.popOperand().asIntValue();
            for (int i = inst.min; i <= inst.max; i++) {
                BooleanFormula result = i1.IF_ICMPEQ(
                        ValueFactory.createNumericalValue(ValueType.intValue, i).asIntValue());
                symbolicTraceHandler.checkAndSetBranch(
                        i1.concrete == i, result,
                        GlobalStateForInstrumentation.createSwitchCaseIid(inst.iid, i, inst.min), "#" + i);

                if (i1.concrete == i)
                    return;
            }

            BranchCoverage.addVisitedBranch(inst.iid);
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    private boolean isIntegral(Object o) {
        return o instanceof Integer
                || o instanceof Short
                || o instanceof Character
                || o instanceof Boolean
                || o instanceof Byte;
    }

    private int toInteger(Object o) throws ValueConversionException {
        if (o instanceof Integer i) {
            return i;
        } else if (o instanceof Short s) {
            return s;
        } else if (o instanceof Boolean b) {
            return b ? 1 : 0;
        } else if (o instanceof Byte b) {
            return b;
        } else if (o instanceof Character c) {
            return c;
        }
        throw new ValueConversionException("Unable to convert " + o.getClass().getSimpleName() + " to int");
    }

    private boolean checkEquality(Object o1, Object o2) throws ValueConversionException {
        if (isIntegral(o1) && isIntegral(o2)) {
            return toInteger(o1) == toInteger(o2);
        } else {
            return o1.equals(o2);
        }
    }

    private void visitGETVALUE_primitive(GETVALUE_primitive inst, ValueType type) throws SymbolicInstructionException {
        lastReadInst = null;
        lastReadRef = null;
        lastReadValue = null;
        try {
            boolean cat2 = type == ValueType.longValue || type == ValueType.doubleValue;
            Value<?, ?> peek = cat2 ? stack.peekWideOperand() : stack.peekOperand();
            boolean isSymbolic = false;

            if (peek == PlaceHolder.symbolicInstance) {
                peek = PlaceHolder.instance;
                isSymbolic = true;
            }
            if (inst.i == 1) {
                isSymbolic = true;
            }
            if (peek instanceof PlaceHolder placeHolder) {
                if (cat2) {
                    stack.popWideOperand();
                } else {
                    stack.popOperand();
                }
                if (placeHolder instanceof ContainerPlaceHolder containerPlaceHolder) {
                    // What a hash container's exact entries say the call returned, against the JVM
                    CollectionInvocation.checkPrimitive(containerPlaceHolder, inst.v);
                }
                Value<?, ?> v = ValueFactory.createNumericalValue(type, inst.v);
                if (isSymbolic) {
                    v.MAKE_SYMBOLIC();
                }

                if (cat2) {
                    stack.pushWideOperand(v);
                } else {
                    stack.pushOperand(v);
                }
                if (placeHolder.origin == PlaceHolder.ValueOrigin.GETFIELD) {
                    ObjectValue<?, ?> ref = placeHolder.referenceValue;
                    GETFIELD gfInst = (GETFIELD) placeHolder.inst;

                    int fieldIndex = classDepot.getFieldIndex(gfInst.cIdx, gfInst.name, false);
                    ref.setField(fieldIndex, v);
                    Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(currentThread().getId());
                    shadowStateLogger.debug("Storing retrieved value in field {} of object {}",
                            gfInst.name, ref);
                } else if (placeHolder.origin == PlaceHolder.ValueOrigin.GETSTATIC) {
                    GETSTATIC gsInst = (GETSTATIC) placeHolder.inst;
                    setStaticField(v, gsInst.cIdx, gsInst.name);
                    Logger shadowStateLogger = ThreadHandler.getShadowStateLogger(currentThread().getId());
                    shadowStateLogger.debug("Storing retrieved value in field {}", gsInst.name);
                }
            } else if ((!(peek instanceof BoxedValue<?>) && peek.concrete == null)
                    || (peek instanceof BoxedValue<?> && ((BoxedValue<?>) peek).getVal().concrete == null)) {
                if (cat2) {
                    stack.popWideOperand();
                    stack.pushWideOperand(ValueFactory.createNumericalValue(type, inst.v));
                } else {
                    stack.popOperand();
                    stack.pushOperand(ValueFactory.createNumericalValue(type, inst.v));
                }
            } else if ((peek instanceof BoxedValue<?>
                    && !checkEquality(((BoxedValue<?>) peek).getVal().concrete, inst.v))
                    || (!(peek instanceof BoxedValue<?>) && !checkEquality(peek.concrete, inst.v))) {
                // The shadow value diverged from the JVM (a model bug). Continue with the concrete
                // value: what the trace derived from the shadow value cannot be trusted, which is
                // recorded as a context loss.
                logger.warn("[GETVALUE_primitive]: Value on stack does not match expected value, causes context loss! Expected: {}, Actual: {}",
                        inst.v, peek.concrete);
                symbolicTraceHandler.recordSymbolicContextLoss();
                if (cat2) {
                    stack.popWideOperand();
                    stack.pushWideOperand(ValueFactory.createNumericalValue(type, inst.v));
                } else {
                    stack.popOperand();
                    stack.pushOperand(ValueFactory.createNumericalValue(type, inst.v));
                }
            }
        } catch (Throwable t) {
            throw new SymbolicInstructionException(inst, t);
        }
    }

    /**
     * Error handler for all errors that occur during the shadow execution
     *
     * @param inst The instruction that caused the error
     * @param e The exception that was thrown
     */
    private void throwError(Instruction inst, Throwable e) {
        new ErrorHandler().handleException(inst.toString(), e);
    }
}
