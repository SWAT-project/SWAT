package de.uzl.its.swat.instrument.rewrite;

import ch.qos.logback.classic.Logger;
import de.uzl.its.swat.common.ErrorHandler;
import de.uzl.its.swat.common.Util;
import de.uzl.its.swat.common.logging.GlobalLogger;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.JSRInlinerAdapter;

/**
 * The first rewrite step: inlines the subroutines (JSR/RET) of old class files, which javac
 * emitted for {@code finally} blocks up to Java 1.4 (class version 49 and below; from version 51
 * on they are illegal). Every later step writes with {@code COMPUTE_FRAMES}, and ASM cannot
 * compute frames for JSR/RET ("JSR/RET are not supported with computeFrames option"): the
 * rewrites failed on such a class, and with {@code exitOnError=false} it then ran without them.
 *
 * <p>Inlining keeps the semantics (it copies each subroutine into every call site, as ASM's
 * {@link JSRInlinerAdapter} does). The extractor reads the same inlined code: SootUp's bytecode
 * frontend inlines with the same adapter. Classes of version 51 or later, and classes without a
 * subroutine, are left alone (the step returns null), so their bytes stay identical.
 */
public class JsrInlineTransformer implements ClassFileTransformer {
    private static final Logger logger = GlobalLogger.getSymbolicExecutionLogger();

    /** Major version of Java 7, the first class version in which JSR and RET are illegal. */
    private static final int FIRST_VERSION_WITHOUT_JSR = 51;

    @Override
    public byte[] transform(ClassLoader loader, String cname, Class<?> classBeingRedefined,
                            ProtectionDomain d, byte[] cbuf) {
        if (classBeingRedefined != null || cname == null || !Util.shouldInstrument(cname)) {
            return null;
        }
        try {
            ClassReader cr = new ClassReader(cbuf);
            if (cr.readUnsignedShort(6) >= FIRST_VERSION_WITHOUT_JSR || !hasSubroutines(cr)) {
                return null;
            }
            // Old class files carry no stack map frames, so maxs are all that changes
            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS);
            cr.accept(new ClassVisitor(Opcodes.ASM9, cw) {
                @Override
                public MethodVisitor visitMethod(int access, String name, String desc, String signature,
                                                 String[] exceptions) {
                    MethodVisitor mv = super.visitMethod(access, name, desc, signature, exceptions);
                    return mv == null ? null : new JSRInlinerAdapter(mv, access, name, desc, signature, exceptions);
                }
            }, ClassReader.SKIP_FRAMES);
            logger.info("[JSR] Inlined the subroutines of {}", cname);
            return cw.toByteArray();
        } catch (Exception e) {
            new ErrorHandler().handleException("[JSR INLINE] Error while inlining the subroutines of " + cname, e);
            return null;
        }
    }

    /** Whether a method of the class has a JSR or RET (ASM reads JSR_W as JSR). */
    static boolean hasSubroutines(ClassReader cr) {
        boolean[] found = {false};
        MethodVisitor scan = new MethodVisitor(Opcodes.ASM9) {
            @Override
            public void visitJumpInsn(int opcode, Label label) {
                if (opcode == Opcodes.JSR) {
                    found[0] = true;
                }
            }

            @Override
            public void visitVarInsn(int opcode, int var) {
                if (opcode == Opcodes.RET) {
                    found[0] = true;
                }
            }
        };
        cr.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String desc, String signature,
                                             String[] exceptions) {
                return found[0] ? null : scan;
            }
        }, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return found[0];
    }
}
