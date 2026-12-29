package de.uzl.its.swat.instrument.symbolicwrapper;

import de.uzl.its.swat.instrument.AbstractMethodAdapter;
import de.uzl.its.swat.instrument.Intrinsics;
import de.uzl.its.swat.instrument.TryCatchBlock;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * A visitor to visit a Java method. This class surrounds the whole function with a try catch blog
 * to add a solve in case of an error.
 *
 * <p>In a constructor, the code up to and including the call of the superclass's (or another)
 * constructor on {@code this} runs with {@code this} uninitialized, and the verifier rejects a
 * handler that covers code on both sides of that call ("Stack map does not match the one at
 * exception handler", Vul4J 11: a PARAMETER window on MultipartStream.&lt;init&gt;). The
 * constructor gets two try blocks with the same handler code instead: one before that call, one
 * after it. The handler ends with athrow and does not use {@code this}, which the verifier allows
 * while {@code this} is uninitialized. The call itself is in neither block: an exception thrown by
 * that constructor bypasses the handler and leaves the execution open (the shutdown hook sends its
 * trace, Intrinsics.terminateOnShutdown). That call is the first INVOKESPECIAL
 * &lt;init&gt; not paired with a NEW before it (arguments such as {@code super(new A())} create
 * objects first); a constructor that calls it on several paths (not javac's code) is covered
 * from the first one on.
 */
public class SurroundingTryCatchMethodAdapter extends AbstractMethodAdapter {

    private final TryCatchBlock surroundingTryCatch;
    private boolean addEndOfTryCatch = false;

    private final boolean shouldInstrument;

    /** Whether the method is a constructor (see the class comment). */
    private final boolean isConstructor;
    /** NEWs whose INVOKESPECIAL &lt;init&gt; has not been visited yet. */
    private int pendingNews = 0;
    /** The try block after the constructor call on {@code this}, once it is visited. */
    private TryCatchBlock afterThisInit = null;
    /** While the handler code is emitted (its calls are not the method's). */
    private boolean emittingHandler = false;

    /**
     * Constructor that calls the super from the default MethodVisitor
     *
     * @param mv Parent MethodVisitor
     * @param name The method name
     */
    public SurroundingTryCatchMethodAdapter(
            MethodVisitor mv, String cname, String name, String desc) {
        super(mv, name, desc);

        // Label used for try catch
        this.surroundingTryCatch =
                new TryCatchBlock(new Label(), new Label(), new Label(), new Label(), null);
        this.shouldInstrument = shouldInstrument(cname, name);
        this.isConstructor = name.equals("<init>");
    }

    @Override
    public void visitTypeInsn(int opcode, String type) {
        if (opcode == Opcodes.NEW && !emittingHandler) {
            pendingNews++;
        }
        super.visitTypeInsn(opcode, type);
    }

    @Override
    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
        if (opcode != Opcodes.INVOKESPECIAL || !name.equals("<init>") || emittingHandler) {
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
            return;
        }
        if (pendingNews > 0) {
            pendingNews--;
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        } else if (isConstructor && addEndOfTryCatch && afterThisInit == null) {
            // The call initializes this: the first try block ends before it, the second starts
            // after it. A handler covering the call itself would merge this before and after it
            // (ASM's computed frame has top for it, the verifier wants uninitializedThis).
            mv.visitLabel(surroundingTryCatch.end());
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
            afterThisInit = new TryCatchBlock(new Label(), new Label(), new Label(), surroundingTryCatch.jumpTarget(), null);
            afterThisInit.visit(mv);
            mv.visitLabel(afterThisInit.start());
        } else {
            super.visitMethodInsn(opcode, owner, name, descriptor, isInterface);
        }
    }

    @Override
    public void visitCode() {
        if (shouldInstrument) {
            addBeginOfSurrounding();
        }
    }

    @Override
    public void visitMaxs(int maxStack, int maxLocals) {

        if (shouldInstrument && addEndOfTryCatch) {
            addEndOfSurrounding();
        }

        // visit the corresponding instructions
        super.visitMaxs(maxStack, maxLocals);
    }

    private void addBeginOfSurrounding() {
        surroundingTryCatch.visit(mv);
        mv.visitLabel(surroundingTryCatch.start());
        addEndOfTryCatch = true;
    }

    private void addEndOfSurrounding() {
        emittingHandler = true;
        if (afterThisInit != null) {
            mv.visitLabel(afterThisInit.end());
        } else {
            mv.visitLabel(surroundingTryCatch.end());
        }
        mv.visitJumpInsn(Opcodes.GOTO, surroundingTryCatch.jumpTarget());
        mv.visitLabel(surroundingTryCatch.handler());
        addHandlerCode();
        if (afterThisInit != null) {
            mv.visitLabel(afterThisInit.handler());
            addHandlerCode();
        }
        mv.visitLabel(surroundingTryCatch.jumpTarget());
        emittingHandler = false;
    }

    /** Records the exception on the stack for the witness, ends the execution and rethrows it. */
    private void addHandlerCode() {
        visitInsn(Opcodes.DUP);

        // Prints the stack trace and records the violating location for the witness
        visitMethodInsn(
                Opcodes.INVOKESTATIC,
                "de/uzl/its/swat/witness/Witness",
                "recordTarget",
                "(Ljava/lang/Throwable;)V",
                false);

        // Duplicate exception for instanceof check
        visitInsn(Opcodes.DUP);

        // Check if exception instanceof RuntimeException
        visitTypeInsn(Opcodes.INSTANCEOF, "java/lang/RuntimeException");

        // Create labels for conditional branching
        Label isRuntimeException = new Label();
        Label continueExecution = new Label();

        // If instanceof returns true (non-zero), jump to isRuntimeException label
        visitJumpInsn(Opcodes.IFNE, isRuntimeException);

        // Not a RuntimeException - print checked exception message
        visitFieldInsn(
                Opcodes.GETSTATIC,
                "java/lang/System",
                "out",
                "Ljava/io/PrintStream;");
        visitLdcInsn("[SWAT] Uncaught top-level checked exception in symbolic execution");
        visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "java/io/PrintStream",
                "println",
                "(Ljava/lang/String;)V",
                false);
        visitJumpInsn(Opcodes.GOTO, continueExecution);

        // Is a RuntimeException - print runtime exception message
        visitLabel(isRuntimeException);
        visitFieldInsn(
                Opcodes.GETSTATIC,
                "java/lang/System",
                "out",
                "Ljava/io/PrintStream;");
        visitLdcInsn("[SWAT] Uncaught top-level RuntimeException in symbolic execution");
        visitMethodInsn(
                Opcodes.INVOKEVIRTUAL,
                "java/io/PrintStream",
                "println",
                "(Ljava/lang/String;)V",
                false);

        visitLabel(continueExecution);
        visitMethodInsn(Opcodes.INVOKESTATIC, Type.getInternalName(Intrinsics.class), "terminate", "()V", false);
        visitInsn(Opcodes.ATHROW);
    }
}
