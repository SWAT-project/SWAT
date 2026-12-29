package de.uzl.its.swat.symbolic.shadow;

import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.exceptions.NoThreadContextException;
import de.uzl.its.swat.common.exceptions.NotImplementedException;
import de.uzl.its.swat.common.exceptions.SWATAssert;
import de.uzl.its.swat.symbolic.value.PlaceHolder;
import de.uzl.its.swat.symbolic.value.Value;
import de.uzl.its.swat.symbolic.value.ValueFactory;
import de.uzl.its.swat.thread.ThreadHandler;
import java.util.ArrayList;
import lombok.Getter;

/**
 * A symbolic stack frame that stores values in the symbolic stack and symbolic locals. Each method
 * that is invoked is executed on a new stack frame specific to that method. The (shadow) stack of
 * stack frames is handled by the JVMStack
 */
public class Frame {

    /** Number of words that are returned on invoke method end */
    public final int nReturnWords;
    /** The symbolic version of Javas locals */
    @Getter
    private final ArrayList<Value<?, ?>> locals = new ArrayList<>(8);
    /** The symbolic version of Javas operand stack */
    @Getter
    private final ArrayList<Value<?, ?>> operandStack = new ArrayList<>(8);
    /** The return value of the symbolic stack frame */
    @Getter
    private Value<?, ?> ret;
    /** The class name of the method that is invoked */
    @Getter
    private final String className;
    /** The method name of the method that is invoked */
    @Getter
    private final String methodName;
    /**
     * Whether application code runs in this library frame: library code called back into it (a
     * delegation, see SymbolicInstructionProcessor). Its branches, and those of whatever it calls,
     * are not in the static pre-analysis graph (see ShadowContext.inCallback).
     */
    @Getter
    private boolean callback = false;

    void markCallback() {
        callback = true;
    }

    /**
     * The method library code last called back into in this library frame (as the class depot
     * names it), so that each callback is reported once per frame and method
     * (SymbolicTraceHandler.recordCallback), not once per instruction.
     */
    @Getter @lombok.Setter
    private String callbackMethod;

    /**
     * Whether code runs in this frame that SWAT does not track: a method left uninstrumented
     * because it is too large once instrumented (see UntrackedMethodAdapter). The instruction
     * processor skips everything until the frame's own end (see SymbolicInstructionProcessor).
     */
    @Getter
    private boolean untracked = false;

    public void markUntracked() {
        untracked = true;
    }

    /**
     * Whether this frame was entered through Method.invoke: its return value stands for
     * Method.invoke's, an Object (null for a void method, a box for a primitive).
     */
    @Getter
    private boolean reflective = false;

    public void markReflective() {
        reflective = true;
    }

    /**
     * The last call this frame made through a call site with loop facts (see LoopStateMatcher):
     * the site, the iid of its INVOKE and the values of the locals live after it, or null. Only
     * meaningful while the frame above this one was pushed by that INVOKE.
     */
    @Getter @lombok.Setter
    private de.uzl.its.swat.symbolic.loopstate.LoopStateMatcher.PendingCall loopCall;

    /** The iid of the call instruction that pushed this frame, or -1 (see BranchKeys). */
    @Getter @lombok.Setter
    private long callSite = -1;

    /**
     * The hand-written irrelevance fact covering the call that pushed this frame (user facts, see
     * de.uzl.its.swat.facts.UserFacts), or null: everything this frame and its callees run is
     * irrelevant. Set by ShadowContext.pushFrame.
     */
    @Getter @lombok.Setter(lombok.AccessLevel.PACKAGE)
    private String userFact;

    /**
     * Constructor for Frame
     *
     * @param nReturnWords Number of words that are returned on invoke method end
     */
    /** Loop summaries in progress in this frame (see symbolic/summary/Merger), created on demand. */
    private java.util.Map<Integer, Object> summaryJoins;
    private java.util.Map<Long, Object> summaryLoops;

    public java.util.Map<Integer, Object> summaryJoins() {
        if (summaryJoins == null) {
            summaryJoins = new java.util.HashMap<>();
        }
        return summaryJoins;
    }

    public java.util.Map<Integer, Object> summaryJoinsIfAny() {
        return summaryJoins;
    }

    /** The counting loop whose back edge this frame took last, until its head is reached. */
    public Object summaryBackEdge;

    public java.util.Map<Long, Object> summaryLoops() {
        if (summaryLoops == null) {
            summaryLoops = new java.util.HashMap<>();
        }
        return summaryLoops;
    }

    public Frame(String className, String methodName, int nReturnWords) {
        this.nReturnWords = nReturnWords;
        ret = PlaceHolder.instance;
        this.className = className;
        this.methodName = methodName;
    }

    /**
     * Setter for the return value of the symbolic stack frame
     *
     * @param v The return value for the invoked method
     */
    public void setRet(Value<?, ?> v) throws NoThreadContextException, NotImplementedException {
        if (v == null) {
            ret = ValueFactory.createNULLValue();
        } else {
            if (ret != null
                    && ret.getClass().equals(PlaceHolder.class)
                    && ((PlaceHolder) ret).isSymbolic) {
                if (((PlaceHolder) ret).origin.equals(PlaceHolder.ValueOrigin.UNSPECIFIED)) {
                    v.MAKE_SYMBOLIC();
                } else {
                    v.MAKE_SYMBOLIC(
                            PlaceHolder.valueOriginPrefixMap.get(((PlaceHolder) ret).origin));
                }
            }
            ret = v;
        }
    }

    /**
     * Sets a Value into the symbolic locals at a specific index If the index is larger than the
     * current max, a Placeholder Values are added until the index is reached
     *
     * @param o The Value that should be placed into the symbolic locals
     */
    public void addLocal(Value<?, ?> o) {
        locals.add(o);
    }

    /**
     * Adds a two byte Value into the symbolic locals, at the next available index (not Placeholder)
     * The two bytes are reflected by first adding a placeholder and then the actual value
     *
     * @param o The Value that should be placed into the symbolic locals
     */
    public void addLocal2(Value<?, ?> o) {
        locals.add(o);
        locals.add(PlaceHolder.instance);
    }

    /**
     * Sets a Value into the symbolic locals at a specific index If the index is larger than the
     * current max, a Placeholder Values are added until the index is reached
     *
     * @param index The index of the value
     * @param o The Value that should be placed into the symbolic locals
     */
    public void setLocal(int index, Value<?, ?> o) {
        int diff = index - locals.size();
        while (diff >= 0) {
            locals.add(PlaceHolder.instance);
            diff--;
        }
        locals.set(index, o);
    }

    /** Removes all symbolic locals */
    public void clearLocals() {
        locals.clear();
    }

    /**
     * Gets a Value from the symbolic locals
     *
     * @param index The index to get from the symbolic locals, if the index does not exist, returns
     *     a Placeholder
     * @return The Value at position index in the symbolic locals
     */
    public Value<?, ?> getLocal(int index) throws NoThreadContextException {
        if (index < locals.size()) {
            return locals.get(index);
        }
        ThreadHandler.getShadowStateLogger(Thread.currentThread().getId())
                .warn("Cannot retrieve local, unknown index: {}", index);
        return PlaceHolder.instance;
    }

    /**
     * Sets a two byte Value into the symbolic locals at a specific index If the index is larger
     * than the current max, Placeholder Values are added until the index is reached The two bytes
     * are reflected by first adding a placeholder and then the actual value
     *
     * @param index The index of the value
     * @param o The Value that should be placed into the symbolic locals
     */
    public void setLocal2(int index, Value<?, ?> o) {
        int diff = index - locals.size();
        while (diff >= -1) {
            locals.add(PlaceHolder.instance);
            diff--;
        }
        locals.set(index, o);
    }

    /**
     * Gets a two byte Value from the symbolic locals
     *
     * @param index The index of the Value
     * @return The Value if the index exists, else a Placeholder
     */
    public Value<?, ?> getLocal2(int index) {
        if (index < locals.size()) {
            return locals.get(index);
        }
        return PlaceHolder.instance;
    }

    /**
     * Pushes one element onto the symbolic stack
     *
     * @param o Value to be pushed onto the symbolic stack
     */
    public void push(Value<?, ?> o) throws NoThreadContextException {
        SWATAssert.enforce(o != null, "Cannot push null onto the operand stack!");
        operandStack.add(o);
        printEntry(false, o);
    }

    /**
     * Pushes 2 elements onto the symbolic stack (used for e.g. for two byte datatype. THe second
     * pushed value is a placeholder)
     *
     * @param o Value to be pushed onto the symbolic stack
     */
    public void push2(Value<?, ?> o) throws NoThreadContextException {
        operandStack.add(o);
        operandStack.add(PlaceHolder.instance);
        printEntry(false, o);
        printEntry(false, PlaceHolder.instance);
    }

    /**
     * Pops the top element from the symbolic stack
     *
     * @return the top element from the symbolic stack
     */
    public Value<?, ?> pop() throws NoThreadContextException {
        // The operand stack should never be empty but we could relax this check and ignore the pop
        SWATAssert.enforce(!operandStack.isEmpty(), "Cannot pop an operand from the operand stack as it is empty!");

        Value<?, ?> v = operandStack.remove(operandStack.size() - 1);
        printEntry(true, v);
        return v;
    }

    /**
     * Pops the top 2 elements from the symbolic stack
     *
     * @return the top two elements from the symbolic stack
     */
    public Value<?, ?> pop2() throws NoThreadContextException {
        // The operand stack should never be empty but we could relax this check and ignore the pop
        SWATAssert.enforce(!(operandStack.size() < 2),
                "Cannot pop a wide operand from the operand stack does not have two entries!");
        Value<?, ?> unused = operandStack.remove(operandStack.size() - 1);
        printEntry(true, unused);
        SWATAssert.enforce(unused instanceof PlaceHolder,
                "The placeholder for a wide operand has to be a placeholder!");
        Value<?, ?> v = operandStack.remove(operandStack.size() - 1);
        printEntry(true, v);
        return v;
    }

    /**
     * Peeks at the top element on the symbolic stack without popping it
     *
     * @return the top element from the symbolic stack
     */
    public Value<?, ?> peek() {
        SWATAssert.enforce(!operandStack.isEmpty(),
                "Cannot peek at the top operand from the operand stack as it is empty!");
        return operandStack.get(operandStack.size() - 1);
    }

    /**
     * Peeks at the top 2 elements on the symbolic stack without popping them
     *
     * @return the top two elements from the symbolic stack
     */
    public Value<?, ?> peek2() {
        SWATAssert.enforce(!(operandStack.size() < 2),
                "Cannot peek at the top wide operand from the operand stack as it does not contain two values!");
        return operandStack.get(operandStack.size() - 2);
    }

    /** Clears the symbolic stack */
    public void clearOperandStack() {
        operandStack.clear();
    }

    private void printEntry(boolean isRemoved, Value<?, ?> val) throws NoThreadContextException {
        long id = Thread.currentThread().getId();
        // Special logger used to visualize the shadow state. Useful for debugging and learning
        // purposes.
        Logger stateLogger = ThreadHandler.getShadowStateLogger(id);

        String prefix = isRemoved ? "[<-- Popped]" : "[--> Pushed]";
        stateLogger.info("{} {}", prefix, val);
    }

    /** Prints the symbolic stack to the special logger used for visualizing the shadow state */
    public void printStack() throws NoThreadContextException {
        long id = Thread.currentThread().getId();
        // Special logger used to visualize the shadow state. Useful for debugging and learning
        // purposes.
        Logger stateLogger = ThreadHandler.getShadowStateLogger(id);

        int cnt = 4;
        for (int i = operandStack.size() - 1; i >= 0; i--) {
            stateLogger.info("[{}]: {}", operandStack.size() - i, operandStack.get(i));
            if (--cnt == 0)
                break;
        }
        int remaining = operandStack.size() - 4;
        if (remaining > 0)
            stateLogger.info("... ({} more)", remaining);

        // stateLogger.info("LOCALS: {}", locals);
    }

    /**
     * Override of the default toString method for printing the Current symbolic stack frame and
     * locals
     *
     * @return A string representation of the current symbolic stack frame and locals
     */
    @Override
    public String toString() {
        return "Stack: " + operandStack + "/nLocals: " + locals;
    }
}
