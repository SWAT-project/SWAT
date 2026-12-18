package de.uzl.its.swat.instrument.instruction;

import de.uzl.its.swat.config.Config;
import de.uzl.its.swat.instrument.GlobalStateForInstrumentation;
import de.uzl.its.swat.instrument.Utils;
import de.uzl.its.swat.metadata.ClassDepot;
import de.uzl.its.swat.symbolic.loopstate.LoopHeadProbes;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Leaves a method uninstrumented, but for an entry probe: a method that is too large once
 * instrumented (its code would exceed the JVM's 64 KB limit, see InstructionTransformer). The
 * method keeps its own code; at its start the probe {@code SPECIAL 0, SPECIAL }{@link
 * #UNTRACKED_METHOD_PROBE} tells the instruction processor that untracked code runs in this frame:
 * it records symbolic context loss and the UNTRACKED_CODE trace marker, and skips everything until
 * the frame ends (see SymbolicInstructionProcessor). The {@code SPECIAL 0} lets the caller's peeks
 * see a normal method start.
 *
 * <p>A static initializer keeps its CLINIT / INVOKECLINIT_END bracket, which opens and closes its
 * shadow frame and lets the explorer's walk mask it, with the probe right after CLINIT.
 */
public class UntrackedMethodAdapter extends MethodVisitor {

    /**
     * The value of the entry probe. 420 (the processor's UNWRAPPED_INIT_PROBE) and 421 (after a
     * constructor's super/this call, InstructionMethodAdapter.visitMethodInsn) are taken.
     */
    public static final int UNTRACKED_METHOD_PROBE = 422;

    private final String owner;
    private final String name;
    private final String desc;
    private long clinitInvokeId = -1;

    public UntrackedMethodAdapter(MethodVisitor mv, String owner, String name, String desc) {
        super(Opcodes.ASM9, mv);
        this.owner = owner;
        this.name = name;
        this.desc = desc;
    }

    @Override
    public void visitCode() {
        super.visitCode();
        Config config = Config.instance();
        GlobalStateForInstrumentation state = GlobalStateForInstrumentation.instance;
        state.setMid(ClassDepot.getInstrumentationInstance().getMethodIdxForInstrumentation(owner, name, desc));
        if (name.equals("<clinit>")) {
            // As InstructionMethodAdapter.visitCode
            if (config.isLoopStateMatching() && !owner.startsWith("de/uzl/its/swat/")) {
                LoopHeadProbes.emitClassInit(mv, owner);
            }
            Utils.addJpushInsn(mv, state.incAndGetId());
            Utils.addBipushInsn(mv, ClassDepot.getInstrumentationInstance().getClassIndex(owner));
            clinitInvokeId = state.incAndGetInvokeId();
            Utils.addJpushInsn(mv, clinitInvokeId);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, config.getInstrumentationDispatcher(), "CLINIT", "(JIJ)V", false);
        } else {
            Utils.addSpecialInsn(mv, 0);
        }
        Utils.addSpecialInsn(mv, UNTRACKED_METHOD_PROBE);
    }

    @Override
    public void visitInsn(int opcode) {
        if (opcode == Opcodes.RETURN && clinitInvokeId != -1) {
            // As InstructionMethodAdapter.visitInsn(RETURN) in a static initializer
            Utils.addJpushInsn(mv, GlobalStateForInstrumentation.instance.incAndGetId());
            Utils.addJpushInsn(mv, clinitInvokeId);
            mv.visitMethodInsn(Opcodes.INVOKESTATIC, Config.instance().getInstrumentationDispatcher(),
                    "INVOKECLINIT_END", "(JJ)V", false);
        }
        super.visitInsn(opcode);
    }
}
