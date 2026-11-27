package de.uzl.its.swat.symbolic.summary;

import de.uzl.its.swat.symbolic.shadow.Frame;
import de.uzl.its.swat.symbolic.shadow.ShadowContext;
import de.uzl.its.cfg.loops.LoopSummaries;
import de.uzl.its.cfg.loops.LoopSummaries.CountingLoop;
import de.uzl.its.cfg.loops.LoopSummaries.Diamond;
import de.uzl.its.cfg.loops.LoopSummaries.Op;
import de.uzl.its.swat.symbolic.trace.BranchElement;
import de.uzl.its.swat.symbolic.value.Value;
import de.uzl.its.swat.symbolic.value.primitive.numeric.integral.IntValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.Opcodes;
import org.sosy_lab.java_smt.api.BitvectorFormula;
import org.sosy_lab.java_smt.api.BitvectorFormulaManager;
import org.sosy_lab.java_smt.api.BooleanFormula;
import org.sosy_lab.java_smt.api.BooleanFormulaManager;
import org.sosy_lab.java_smt.api.SolverContext;

/**
 * Applies loop summaries (see cfg-extraction's {@link LoopSummaries}) while the executor runs: at a summarized
 * branch it records what to merge, at the join (a diamond) or the loop's exit (a counting loop) it
 * gives the locals their merged formulas. Their concrete values are never changed: the merged
 * value's concrete part is the one the execution computed, which is checked; if it differs, the
 * summary is dropped and its branches are reported as ordinary ones.
 *
 * <p><b>Merged values that escape.</b> A merged branch's constraint is dropped: its outcome lives
 * on only in the merged values' formulas. That is exact wherever the executor keeps those values
 * symbolic -- in arithmetic, locals, the shadow heap, primitive arrays, arguments and return
 * values of application methods -- or pins them with branches the explorer can flip (object array
 * indices, the String models), and where it loses them it records context or precision loss, which
 * rules out SAFE. Only a few calls drop their arguments silently: those InvocationHandler ignores
 * (SWAT's {@code Verifier.assume} above all, which only looks at the concrete boolean). There the
 * dropped constraint would be the only record of the outcome, and the solver could pick inputs
 * that violate it unnoticed. So the executor reports such a call's arguments ({@link
 * #concretized}) and undoes, for this execution, the summaries they depend on: their branches are
 * unflagged (flags are read only when the trace is sent), and a counting loop still running is not
 * summarized; the explorer keeps a branch merged only if every execution through it merged it.
 * Where an argument holds a diamond's merged value (an ite term built here), that diamond is
 * undone and only the side the execution took counts further: with the diamond's condition a
 * constraint again, the value is that side (so {@code assume(big(n))}, where {@code big} returns
 * {@code x > 8} of a summarized loop's {@code x}, undoes the comparison but keeps the loop). Any
 * other dependency counts by its variables: every summary whose conditions share one is undone.
 * That over-approximates "computed from the merged value" and survives any re-encoding of the
 * formulas (BitvectorEncoding rebuilds ite terms, which then count by their variables).
 */
public final class Merger {

    private static final int BITS = 32;

    /**
     * A diamond waiting for its join: the merged locals and stack value, its branch, and the
     * variables of its condition.
     */
    private record PendingJoin(Map<Integer, IntValue> locals, IntValue top, BranchElement branch,
                               java.util.Set<String> variables,
                               Map<org.sosy_lab.java_smt.api.Formula, org.sosy_lab.java_smt.api.Formula> terms) {}

    /** A merged value a diamond made: its branch, and the side the execution took. */
    private record DiamondTerm(BranchElement branch, org.sosy_lab.java_smt.api.Formula taken) {}

    /** A counting loop being executed: its values at entry, and the branches its head reported. */
    private static final class ActiveLoop {
        final IntValue i0;
        final IntValue bound;
        final Map<Integer, IntValue> entry = new HashMap<>();
        final List<BranchElement> branches = new ArrayList<>();
        final boolean summarize;
        /** The variables its head's conditions are over, once it is summarized. */
        java.util.Set<String> variables = java.util.Set.of();
        /** Whether a value computed from them was concretized while the loop ran (see concretized). */
        boolean poisoned;

        ActiveLoop(IntValue i0, IntValue bound, boolean summarize) {
            this.i0 = i0;
            this.bound = bound;
            this.summarize = summarize;
        }
    }

    /** The merged branches of this execution by the variables of their conditions (see concretized). */
    private final Map<String, List<BranchElement>> mergedByVariable = new HashMap<>();
    /** The merged values of this execution's diamonds, the ite terms the Merger built (see concretized). */
    private final Map<org.sosy_lab.java_smt.api.Formula, List<DiamondTerm>> diamondTerms = new HashMap<>();
    /** The counting loops being summarized right now (left in place if a frame was left abnormally). */
    private final List<ActiveLoop> running = new ArrayList<>();

    private final ShadowContext stack;

    public Merger(ShadowContext stack) {
        this.stack = stack;
    }

    /**
     * Called for every int branch after it was recorded: {@code jumpCondition} holds iff the branch
     * jumps, {@code jumped} says whether it did.
     */
    public void atBranch(long instIid, boolean jumped, BooleanFormula jumpCondition, BranchElement branch,
                         SolverContext context) {
        if (branch == null) {
            return;
        }
        LoopSummaries.Plan plan = SummaryProbes.planAt(instIid);
        Frame current = stack.getActiveFrame();
        Object backEdge = current == null ? null : current.summaryBackEdge;
        if (current != null) {
            current.summaryBackEdge = null;
        }
        if (plan instanceof Diamond d) {
            diamond(d, jumped, jumpCondition, branch, context);
        } else if (plan instanceof CountingLoop l) {
            loopHead(instIid, l, jumped, branch, context, backEdge == l);
        }
    }

    /** At a GOTO: remembers the back edge of a counting loop, so that its head knows it is looping. */
    public void atGoto(long instIid) {
        if (SummaryProbes.planAt(instIid) instanceof LoopSummaries.BackEdge b) {
            Frame frame = stack.getActiveFrame();
            if (frame != null) {
                frame.summaryBackEdge = b.loop();
            }
        }
    }

    // --- diamonds -------------------------------------------------------------------------------

    private void diamond(Diamond d, boolean jumped, BooleanFormula jumpCondition, BranchElement branch,
                         SolverContext context) {
        java.util.Set<String> variables = context.getFormulaManager().extractVariables(jumpCondition).keySet();
        if (variables.isEmpty()) {
            return; // a concrete branch: there is nothing to merge
        }
        Frame frame = stack.getActiveFrame();
        Side fall = simulate(d.fallThrough(), frame, context);
        Side jump = simulate(d.jump(), frame, context);
        if (fall == null || jump == null) {
            return;
        }
        BitvectorFormulaManager bv = context.getFormulaManager().getBitvectorFormulaManager();
        BooleanFormulaManager bm = context.getFormulaManager().getBooleanFormulaManager();
        Map<Integer, IntValue> merged = new LinkedHashMap<>();
        Map<org.sosy_lab.java_smt.api.Formula, org.sosy_lab.java_smt.api.Formula> terms = new HashMap<>();
        java.util.Set<Integer> slots = new java.util.TreeSet<>(fall.written);
        slots.addAll(jump.written);
        for (int slot : slots) {
            if (d.scratch().contains(slot)) {
                // No int at the join (e.g. declared inside a side): nothing after it reads the
                // local before writing it again, so it keeps what the executed side left
                continue;
            }
            IntValue j = jump.locals.get(slot);
            IntValue f = fall.locals.get(slot);
            if (j == null || f == null) {
                return;
            }
            IntValue taken = jumped ? j : f;
            IntValue m = new IntValue(context, taken.concrete, bm.ifThenElse(jumpCondition, j.formula, f.formula));
            merged.put(slot, m);
            terms.put(m.formula, taken.formula);
        }
        IntValue top = null;
        if (d.stackDelta() == 1) {
            IntValue j = jump.top;
            IntValue f = fall.top;
            top = new IntValue(context, (jumped ? j : f).concrete, bm.ifThenElse(jumpCondition, j.formula, f.formula));
            terms.put(top.formula, (jumped ? j : f).formula);
        }
        // Diamonds may share a join (an if inside the side of another that meets at the same label):
        // their merges are applied there innermost first.
        @SuppressWarnings("unchecked")
        java.util.Deque<PendingJoin> pending = (java.util.Deque<PendingJoin>) frame.summaryJoins()
                .computeIfAbsent(d.join(), k -> new java.util.ArrayDeque<PendingJoin>());
        pending.push(new PendingJoin(merged, top, branch, variables, terms));
        // The branch is flagged at the join, once the merge is in place (apply): a diamond whose
        // join is never reached (its frame left by an exception, the run stopped in between)
        // keeps its constraint.
    }

    /** What a side does: the locals it leaves (read or written), those it wrote, its stack top. */
    private record Side(Map<Integer, IntValue> locals, java.util.Set<Integer> written, IntValue top) {}

    /** Runs a side's ops on the frame's current values, without changing the frame. */
    private Side simulate(List<Op> ops, Frame frame, SolverContext context) {
        Map<Integer, IntValue> locals = new HashMap<>();
        java.util.Set<Integer> written = new java.util.HashSet<>();
        List<IntValue> st = new ArrayList<>();
        try {
            if (!run(ops, frame, context, locals, written, st)) {
                return null;
            }
        } catch (RuntimeException e) {
            return null;
        }
        // The other side's written locals need this side's value too: its current one.
        for (int slot : new java.util.ArrayList<>(locals.keySet())) {
            if (!written.contains(slot)) {
                locals.remove(slot);
            }
        }
        return new Side(new LocalsView(locals, frame), written, st.isEmpty() ? null : st.get(st.size() - 1));
    }

    /** Runs ops on the given locals (falling back to the frame's) and stack; false if it cannot. */
    private boolean run(List<Op> ops, Frame frame, SolverContext context, Map<Integer, IntValue> locals,
                        java.util.Set<Integer> written, List<IntValue> st) {
        for (Op op : ops) {
            if (op.nested() != null) {
                if (!nested(op, frame, context, locals, written, st)) {
                    return false;
                }
                continue;
            }
            switch (op.opcode()) {
                case Opcodes.ILOAD -> {
                    IntValue v = local(locals, frame, op.operand());
                    if (v == null) {
                        return false;
                    }
                    st.add(v);
                }
                case Opcodes.ISTORE -> {
                    locals.put(op.operand(), st.remove(st.size() - 1));
                    written.add(op.operand());
                }
                case Opcodes.IINC -> {
                    IntValue v = local(locals, frame, op.operand());
                    if (v == null) {
                        return false;
                    }
                    locals.put(op.operand(), v.IINC(op.increment()));
                    written.add(op.operand());
                }
                case Opcodes.LDC -> st.add(new IntValue(context, op.operand()));
                case Opcodes.INEG -> st.add(st.remove(st.size() - 1).INEG());
                default -> {
                    IntValue y = st.remove(st.size() - 1);
                    IntValue x = st.remove(st.size() - 1);
                    st.add(switch (op.opcode()) {
                        case Opcodes.IADD -> x.IADD(y);
                        case Opcodes.ISUB -> x.ISUB(y);
                        case Opcodes.IMUL -> x.IMUL(y);
                        case Opcodes.IDIV -> x.IDIV(y); // by a nonzero constant (LoopSummaries.block)
                        case Opcodes.IREM -> x.IREM(y);
                        case Opcodes.ISHL -> x.ISHL(y);
                        case Opcodes.ISHR -> x.ISHR(y);
                        case Opcodes.IUSHR -> x.IUSHR(y);
                        case Opcodes.IAND -> x.IAND(y);
                        case Opcodes.IOR -> x.IOR(y);
                        case Opcodes.IXOR -> x.IXOR(y);
                        default -> throw new IllegalStateException("op " + op.opcode());
                    });
                }
            }
        }
        return true;
    }

    /** A diamond inside a side: both of its sides run, and their results are merged by its condition. */
    private boolean nested(Op op, Frame frame, SolverContext context, Map<Integer, IntValue> locals,
                           java.util.Set<Integer> written, List<IntValue> st) {
        int opcode = op.opcode();
        IntValue y = opcode <= Opcodes.IFLE ? null : st.remove(st.size() - 1);
        IntValue x = st.remove(st.size() - 1);
        BooleanFormula condition = switch (opcode) {
            case Opcodes.IFEQ -> x.IFEQ();
            case Opcodes.IFNE -> x.IFNE();
            case Opcodes.IFLT -> x.IFLT();
            case Opcodes.IFGE -> x.IFGE();
            case Opcodes.IFGT -> x.IFGT();
            case Opcodes.IFLE -> x.IFLE();
            case Opcodes.IF_ICMPEQ -> x.IF_ICMPEQ(y);
            case Opcodes.IF_ICMPNE -> x.IF_ICMPNE(y);
            case Opcodes.IF_ICMPLT -> x.IF_ICMPLT(y);
            case Opcodes.IF_ICMPGE -> x.IF_ICMPGE(y);
            case Opcodes.IF_ICMPGT -> x.IF_ICMPGT(y);
            case Opcodes.IF_ICMPLE -> x.IF_ICMPLE(y);
            default -> throw new IllegalStateException("if " + opcode);
        };
        int a = x.concrete;
        int b = y == null ? 0 : y.concrete;
        boolean jumps = switch (opcode) {
            case Opcodes.IFEQ, Opcodes.IF_ICMPEQ -> a == b;
            case Opcodes.IFNE, Opcodes.IF_ICMPNE -> a != b;
            case Opcodes.IFLT, Opcodes.IF_ICMPLT -> a < b;
            case Opcodes.IFGE, Opcodes.IF_ICMPGE -> a >= b;
            case Opcodes.IFGT, Opcodes.IF_ICMPGT -> a > b;
            default -> a <= b;
        };
        Map<Integer, IntValue> jl = new HashMap<>(locals);
        Map<Integer, IntValue> fl = new HashMap<>(locals);
        java.util.Set<Integer> jw = new java.util.HashSet<>();
        java.util.Set<Integer> fw = new java.util.HashSet<>();
        List<IntValue> js = new ArrayList<>(st);
        List<IntValue> fs = new ArrayList<>(st);
        if (!run(op.nested().jump(), frame, context, jl, jw, js) || !run(op.nested().fallThrough(), frame, context, fl, fw, fs)) {
            return false;
        }
        BooleanFormulaManager bm = context.getFormulaManager().getBooleanFormulaManager();
        java.util.Set<Integer> slots = new java.util.TreeSet<>(jw);
        slots.addAll(fw);
        for (int slot : slots) {
            IntValue j = local(jl, frame, slot);
            IntValue f = local(fl, frame, slot);
            if (j == null || f == null) {
                return false;
            }
            locals.put(slot, new IntValue(context, (jumps ? j : f).concrete, bm.ifThenElse(condition, j.formula, f.formula)));
            written.add(slot);
        }
        if (op.nested().stackDelta() == 1) {
            IntValue j = js.get(js.size() - 1);
            IntValue f = fs.get(fs.size() - 1);
            st.add(new IntValue(context, (jumps ? j : f).concrete, bm.ifThenElse(condition, j.formula, f.formula)));
        }
        return true;
    }

    /** A side's locals: those it wrote, else the frame's current ones. */
    private static final class LocalsView extends HashMap<Integer, IntValue> {
        private final Frame frame;

        LocalsView(Map<Integer, IntValue> written, Frame frame) {
            super(written);
            this.frame = frame;
        }

        @Override
        public IntValue get(Object key) {
            IntValue v = super.get(key);
            return v != null ? v : asInt(frame, (Integer) key);
        }
    }

    private static IntValue local(Map<Integer, IntValue> locals, Frame frame, int slot) {
        IntValue v = locals.get(slot);
        return v != null ? v : asInt(frame, slot);
    }

    /** The frame's local as an int value, or null if it is not one (a placeholder, a boolean). */
    private static IntValue asInt(Frame frame, int slot) {
        try {
            Value<?, ?> v = frame.getLocal(slot);
            return v != null && v.getClass() == IntValue.class ? (IntValue) v : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** At a join probe: gives the locals (and the stack top) of the pending diamond their merge. */
    public void atJoin(int join) {
        Frame frame = stack.getActiveFrame();
        if (frame == null || frame.summaryJoinsIfAny() == null) {
            return;
        }
        Object p = frame.summaryJoinsIfAny().remove(join);
        if (!(p instanceof java.util.Deque<?> queue)) {
            return;
        }
        while (!queue.isEmpty()) {
            apply(frame, (PendingJoin) queue.pop());
        }
    }

    /**
     * Gives the locals (and the stack top) of a diamond whose join was reached their merge, and
     * flags its branch merged. If the execution did not compute what the summary says, nothing is
     * merged and the branch keeps its flags (unflagged, unless a hand-written fact flagged it).
     */
    private void apply(Frame frame, PendingJoin pending) {
        for (Map.Entry<Integer, IntValue> e : pending.locals().entrySet()) {
            IntValue current = asInt(frame, e.getKey());
            if (current == null || current.concrete.intValue() != e.getValue().concrete.intValue()) {
                return;
            }
        }
        if (pending.top() != null) {
            Value<?, ?> t = frame.peek();
            if (t == null || t.getClass() != IntValue.class || ((IntValue) t).concrete.intValue() != pending.top().concrete.intValue()) {
                return;
            }
            java.util.List<Value<?, ?>> operands = frame.getOperandStack();
            operands.set(operands.size() - 1, pending.top());
        }
        for (Map.Entry<Integer, IntValue> e : pending.locals().entrySet()) {
            frame.setLocal(e.getKey(), e.getValue());
        }
        pending.branch().setMerged(true);
        register(pending.variables(), pending.branch());
        pending.terms().forEach((ite, taken) ->
                diamondTerms.computeIfAbsent(ite, k -> new ArrayList<>()).add(new DiamondTerm(pending.branch(), taken)));
    }

    // --- counting loops --------------------------------------------------------------------------

    private void loopHead(long instIid, CountingLoop l, boolean jumped, BranchElement branch, SolverContext context,
                          boolean looping) {
        Frame frame = stack.getActiveFrame();
        Map<Long, Object> loops = frame.summaryLoops();
        ActiveLoop a = (ActiveLoop) loops.get(instIid);
        if (a != null && !looping) {
            // Not reached through the back edge: an earlier activation was left another way (an
            // exception, a return), and its branches were never flagged.
            a = null;
        }
        if (a == null) {
            // Entering the loop: its head is reached for the first time since the loop was left.
            IntValue i0 = asInt(frame, l.i());
            IntValue b = l.bound() >= 0 ? asInt(frame, l.bound()) : new IntValue(context, l.boundConstant());
            boolean summarize = i0 != null && b != null && (i0.isSymbolic() || b.isSymbolic());
            a = new ActiveLoop(i0, b, summarize);
            if (summarize) {
                for (int slot : l.steps().keySet()) {
                    IntValue v = asInt(frame, slot);
                    if (v == null) {
                        a = new ActiveLoop(i0, b, false);
                        break;
                    }
                    a.entry.put(slot, v);
                }
            }
            if (a.summarize) {
                for (int slot : l.constants().keySet()) {
                    IntValue v = asInt(frame, slot);
                    if (v == null) {
                        a = new ActiveLoop(i0, b, false);
                        break;
                    }
                    a.entry.put(slot, v);
                }
            }
            if (a.summarize) {
                java.util.Set<String> variables = new java.util.HashSet<>(
                        context.getFormulaManager().extractVariables(i0.formula).keySet());
                variables.addAll(context.getFormulaManager().extractVariables(b.formula).keySet());
                a.variables = variables;
                running.add(a);
            }
            ActiveLoop stale = (ActiveLoop) loops.put(instIid, a);
            if (stale != null) {
                running.remove(stale);
            }
        }
        if (a.summarize) {
            a.branches.add(branch); // flagged only once the loop leaves through its head
        }
        if (jumped != l.exitOnJump()) {
            return; // another iteration
        }
        loops.remove(instIid);
        running.remove(a);
        if (!a.summarize || a.poisoned) {
            return; // a.poisoned: a value computed from the loop's variables was concretized in it
        }
        // The loop ran N = max(b - i0, 0) times (or i0 - b for a step of -1).
        BitvectorFormulaManager bv = context.getFormulaManager().getBitvectorFormulaManager();
        BooleanFormulaManager bm = context.getFormulaManager().getBooleanFormulaManager();
        BitvectorFormula i0 = a.i0.formula;
        BitvectorFormula b = a.bound.formula;
        // With an inclusive bound the loop stops one past b: count from b + step (it never ends
        // when b + step overflows, and then nothing after it runs).
        BitvectorFormula one = bv.makeBitvector(BITS, l.step());
        BitvectorFormula stop = l.inclusive() ? bv.add(b, one) : b;
        BooleanFormula runs = l.step() > 0
                ? (l.inclusive() ? bv.lessOrEquals(i0, b, true) : bv.lessThan(i0, b, true))
                : (l.inclusive() ? bv.greaterOrEquals(i0, b, true) : bv.greaterThan(i0, b, true));
        BitvectorFormula zero = bv.makeBitvector(BITS, 0);
        BitvectorFormula n = bm.ifThenElse(runs, l.step() > 0 ? bv.subtract(stop, i0) : bv.subtract(i0, stop), zero);
        int ci0 = a.i0.concrete;
        int cb = a.bound.concrete;
        int cstop = l.inclusive() ? cb + l.step() : cb;
        boolean cruns = l.step() > 0 ? (l.inclusive() ? ci0 <= cb : ci0 < cb) : (l.inclusive() ? ci0 >= cb : ci0 > cb);
        int cn = cruns ? (l.step() > 0 ? cstop - ci0 : ci0 - cstop) : 0;
        Map<Integer, IntValue> merged = new HashMap<>();
        for (Map.Entry<Integer, Integer> s : l.steps().entrySet()) {
            int slot = s.getKey();
            IntValue x0 = a.entry.get(slot);
            if (slot == l.i()) {
                merged.put(slot, new IntValue(context, cruns ? cstop : ci0, bm.ifThenElse(runs, stop, i0)));
            } else {
                int d = s.getValue();
                merged.put(slot, new IntValue(context, x0.concrete + d * cn,
                        bv.add(x0.formula, bv.multiply(bv.makeBitvector(BITS, d), n))));
            }
        }
        for (Map.Entry<Integer, Integer> c : l.constants().entrySet()) {
            IntValue y0 = a.entry.get(c.getKey());
            merged.put(c.getKey(), new IntValue(context, cruns ? c.getValue() : y0.concrete,
                    bm.ifThenElse(runs, bv.makeBitvector(BITS, c.getValue()), y0.formula)));
        }
        for (Map.Entry<Integer, IntValue> e : merged.entrySet()) {
            IntValue current = asInt(frame, e.getKey());
            if (current == null || current.concrete.intValue() != e.getValue().concrete.intValue()) {
                return; // the summary does not match the execution: its branches stay unflagged
            }
        }
        merged.forEach(frame::setLocal);
        for (BranchElement element : a.branches) {
            element.setMerged(true);
            element.setMergedConditional(!l.pure());
            register(a.variables, element);
        }
    }

    // --- merged values that escape ----------------------------------------------------------------

    private void register(java.util.Set<String> variables, BranchElement branch) {
        for (String v : variables) {
            mergedByVariable.computeIfAbsent(v, k -> new ArrayList<>()).add(branch);
        }
    }

    /**
     * A call that drops its arguments without a trace (see the class comment) was given these
     * values: undoes, for this execution, every summary whose conditions share a variable with
     * them. Values whose variables cannot be told undo every summary.
     */
    public void concretized(java.util.Collection<? extends Value<?, ?>> values) {
        concretized(values, true);
    }

    /**
     * As {@link #concretized(java.util.Collection)}; with {@code deep} false only the values' own
     * variables count, not those of the fields and elements they reach (a reference comparison
     * looks at identities, which only boxes and strings can make depend on a value).
     */
    public void concretized(java.util.Collection<? extends Value<?, ?>> values, boolean deep) {
        java.util.Set<String> variables = new java.util.HashSet<>();
        if (!dropped(values, deep, variables)) {
            undoAll();
            return;
        }
        for (String v : variables) {
            List<BranchElement> branches = mergedByVariable.remove(v);
            if (branches != null) {
                for (BranchElement b : branches) {
                    b.setMerged(false);
                }
            }
        }
        for (ActiveLoop a : running) {
            if (!java.util.Collections.disjoint(a.variables, variables)) {
                a.poisoned = true;
            }
        }
    }

    /** At most this many terms are walked per call; beyond, every summary is undone. */
    private static final int MAX_TERMS = 1_000_000;

    /**
     * What the dropped values depend on. Their int formulas are walked: at a diamond's merged value
     * (an ite term this Merger built) the diamond is undone -- its condition becomes a constraint
     * again -- and only the side the execution took is followed, since under that constraint the
     * value is that side. Everything else adds its variables, for the summaries whose conditions
     * share one (see concretized). False if some value's dependencies cannot be told.
     */
    private boolean dropped(java.util.Collection<? extends Value<?, ?>> values, boolean deep,
                            java.util.Set<String> variables) {
        java.util.List<de.uzl.its.swat.symbolic.value.primitive.numeric.NumericalValue<?, ?>> numbers = new ArrayList<>();
        java.util.Set<String> others = variables(values, deep, numbers);
        if (others == null) {
            return false;
        }
        variables.addAll(others);
        java.util.ArrayDeque<org.sosy_lab.java_smt.api.Formula> work = new java.util.ArrayDeque<>();
        org.sosy_lab.java_smt.api.FormulaManager fmgr = null;
        for (de.uzl.its.swat.symbolic.value.primitive.numeric.NumericalValue<?, ?> n : numbers) {
            if (n.formula != null) {
                work.add(n.formula);
                fmgr = n.context.getFormulaManager();
            }
        }
        java.util.Set<org.sosy_lab.java_smt.api.Formula> seen = new java.util.HashSet<>();
        int steps = 0;
        try {
            while (!work.isEmpty()) {
                org.sosy_lab.java_smt.api.Formula f = work.poll();
                if (!seen.add(f)) {
                    continue;
                }
                if (++steps > MAX_TERMS) {
                    return false;
                }
                List<DiamondTerm> terms = diamondTerms.get(f);
                if (terms != null) {
                    for (DiamondTerm t : terms) {
                        t.branch().setMerged(false);
                        work.add(t.taken());
                    }
                    continue;
                }
                org.sosy_lab.java_smt.api.FormulaManager m = fmgr;
                fmgr.visit(f, new org.sosy_lab.java_smt.api.visitors.FormulaVisitor<Void>() {
                    @Override
                    public Void visitFreeVariable(org.sosy_lab.java_smt.api.Formula x, String name) {
                        variables.add(name);
                        return null;
                    }

                    @Override
                    public Void visitConstant(org.sosy_lab.java_smt.api.Formula x, Object value) {
                        return null;
                    }

                    @Override
                    public Void visitFunction(org.sosy_lab.java_smt.api.Formula x, List<org.sosy_lab.java_smt.api.Formula> args,
                                              org.sosy_lab.java_smt.api.FunctionDeclaration<?> decl) {
                        work.addAll(args);
                        return null;
                    }

                    @Override
                    public Void visitQuantifier(BooleanFormula x,
                                                org.sosy_lab.java_smt.api.QuantifiedFormulaManager.Quantifier q,
                                                List<org.sosy_lab.java_smt.api.Formula> bound, BooleanFormula body) {
                        variables.addAll(m.extractVariables(x).keySet());
                        return null;
                    }
                });
            }
        } catch (RuntimeException | StackOverflowError e) {
            return false;
        }
        return true;
    }

    /** Undoes every summary of this execution (see concretized). */
    public void undoAll() {
        for (List<BranchElement> branches : mergedByVariable.values()) {
            for (BranchElement b : branches) {
                b.setMerged(false);
            }
        }
        mergedByVariable.clear();
        for (List<DiamondTerm> terms : diamondTerms.values()) {
            for (DiamondTerm t : terms) {
                t.branch().setMerged(false);
            }
        }
        diamondTerms.clear();
        for (ActiveLoop a : running) {
            a.poisoned = true;
        }
    }

    /** Whether this execution merged anything so far, or is summarizing a loop. */
    public boolean hasSummaries() {
        return !mergedByVariable.isEmpty() || !diamondTerms.isEmpty() || !running.isEmpty();
    }

    /**
     * The symbolic variables of the values, including those of the objects and arrays they reach
     * (the fields of objects, the elements of object arrays), or null if some cannot be told. Numbers
     * are only collected into {@code numbers}, for dropped() to walk their formulas.
     */
    static java.util.Set<String> variables(java.util.Collection<? extends Value<?, ?>> values, boolean deep,
            java.util.List<de.uzl.its.swat.symbolic.value.primitive.numeric.NumericalValue<?, ?>> numbers) {
        java.util.Set<String> out = new java.util.HashSet<>();
        java.util.Set<Value<?, ?>> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        java.util.ArrayDeque<Value<?, ?>> work = new java.util.ArrayDeque<>();
        for (Value<?, ?> v : values) {
            if (v != null) {
                work.add(v);
            }
        }
        try {
            while (!work.isEmpty()) {
                Value<?, ?> v = work.poll();
                if (!seen.add(v)) {
                    continue;
                }
                if (v instanceof de.uzl.its.swat.symbolic.value.reference.ObjectValue<?, ?> o) {
                    // A plain object's (or object array's) own getSymbolicVariables recurses into
                    // its fields without a visited set: follow them here instead
                    if (o.getClass() != de.uzl.its.swat.symbolic.value.reference.ObjectValue.class
                            && !(o instanceof de.uzl.its.swat.symbolic.value.reference.array.ObjectArrayValue)) {
                        out.addAll(o.getSymbolicVariables());
                    }
                    if (deep && o.getFields() != null) {
                        for (Value<?, ?> f : o.getFields()) {
                            if (f != null) {
                                work.add(f);
                            }
                        }
                    }
                } else if (v instanceof de.uzl.its.swat.symbolic.value.primitive.numeric.NumericalValue<?, ?> n) {
                    numbers.add(n); // walked by dropped()
                } else {
                    out.addAll(v.getSymbolicVariables());
                }
            }
        } catch (Exception | StackOverflowError e) {
            return null;
        }
        return out;
    }

    /**
     * At the entry of SWAT's {@code Verifier.assume}: its argument, the top of the symbolic operand
     * stack (the executor runs one instruction behind, so the call itself is not visited yet), is
     * concretized. Called from the target's thread before {@code assume(false)} ends the execution,
     * which sends the trace before the call would be visited.
     */
    public static void atAssume() {
        Merger merger;
        try {
            merger = de.uzl.its.swat.thread.ThreadHandler
                    .getSymbolicVisitor(Thread.currentThread().getId()).getMerger();
        } catch (Throwable t) {
            return; // no symbolic execution in this thread
        }
        if (merger == null || !merger.hasSummaries()) {
            return;
        }
        try {
            Value<?, ?> top = merger.stack.peekOperand();
            if (top == null) {
                merger.undoAll();
            } else {
                merger.concretized(List.of(top));
            }
        } catch (Throwable t) {
            merger.undoAll();
        }
    }
}
