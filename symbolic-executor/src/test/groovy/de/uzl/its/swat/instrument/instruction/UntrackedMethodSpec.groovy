package de.uzl.its.swat.instrument.instruction

import de.uzl.its.swat.common.TrackingGuard
import de.uzl.its.swat.config.Config
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.LdcInsnNode
import org.objectweb.asm.tree.MethodInsnNode
import org.objectweb.asm.tree.MethodNode
import org.objectweb.asm.util.CheckClassAdapter
import spock.lang.Specification

/**
 * A method that the instrumentation would blow up beyond the JVM's 64 KB code limit is left
 * uninstrumented but for its entry probe (UntrackedMethodAdapter), and the rest of the class is
 * instrumented as usual: InstructionTransformer retries with the method untracked instead of
 * halting, and the retry reuses the class's ids without tripping the duplicate-id check.
 */
class UntrackedMethodSpec extends Specification {

    static final String DISPATCHER = Config.instance().getInstrumentationDispatcher()

    def setup() {
        TrackingGuard.reset()
    }

    def cleanup() {
        TrackingGuard.reset()
    }

    def "a too-large method is left untracked and the rest of the class is instrumented"() {
        given:
        byte[] original = bigClass("untracked/BigSample", ["big", "big2"], true)

        when:
        byte[] out = new InstructionTransformer().transform(getClass().classLoader, "untracked/BigSample", null, null, original)
        ClassNode cn = node(out)

        then: "no halt, a class that verifies"
        out != null
        verify(out) == ""
        !TrackingGuard.isStopped()

        and: "both large methods hold their code and only the entry probe"
        ["big", "big2"].every { m -> dispatcherCalls(method(cn, m)) == ["SPECIAL", "SPECIAL"] }
        probeValues(method(cn, "big")) == [UntrackedMethodAdapter.UNTRACKED_METHOD_PROBE]

        and: "the large static initializer keeps its CLINIT bracket around its code"
        dispatcherCalls(method(cn, "<clinit>")) == ["CLINIT", "SPECIAL", "INVOKECLINIT_END"]
        probeValues(method(cn, "<clinit>")) == [UntrackedMethodAdapter.UNTRACKED_METHOD_PROBE]

        and: "the small method is instrumented"
        dispatcherCalls(method(cn, "small")).size() > 5
        dispatcherCalls(method(cn, "<init>")).size() > 3
    }

    def "a class whose methods fit is instrumented in one pass"() {
        when:
        byte[] out = new InstructionTransformer().transform(getClass().classLoader, "untracked/SmallSample", null, null,
                bigClass("untracked/SmallSample", [], false))

        then:
        out != null
        dispatcherCalls(method(node(out), "small")).size() > 5
        !TrackingGuard.isStopped()
    }

    /**
     * A class with {@code static int small(int)} (x + 1), and, for each name, {@code static int
     * name(int x)} counting how many of 0..2499 equal x (2500 compare-and-increment blocks, about
     * 30 KB of code, ten times that once instrumented); with {@code clinit} a static initializer
     * of the same shape.
     */
    static byte[] bigClass(String name, List<String> bigMethods, boolean clinit) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null)
        cw.visitField(Opcodes.ACC_STATIC, "f", "I", null, null).visitEnd()
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
        mv.visitCode()
        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()

        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "small", "(I)I", null, null)
        mv.visitCode()
        mv.visitVarInsn(Opcodes.ILOAD, 0)
        mv.visitInsn(Opcodes.ICONST_1)
        mv.visitInsn(Opcodes.IADD)
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()

        for (String m : bigMethods) {
            mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, m, "(I)I", null, null)
            mv.visitCode()
            mv.visitInsn(Opcodes.ICONST_0)
            mv.visitVarInsn(Opcodes.ISTORE, 1)
            compareBlocks(mv, 0, 1)
            mv.visitVarInsn(Opcodes.ILOAD, 1)
            mv.visitInsn(Opcodes.IRETURN)
            mv.visitMaxs(0, 0)
            mv.visitEnd()
        }
        if (clinit) {
            mv = cw.visitMethod(Opcodes.ACC_STATIC, "<clinit>", "()V", null, null)
            mv.visitCode()
            mv.visitIntInsn(Opcodes.SIPUSH, 1234)
            mv.visitVarInsn(Opcodes.ISTORE, 0)
            mv.visitInsn(Opcodes.ICONST_0)
            mv.visitVarInsn(Opcodes.ISTORE, 1)
            compareBlocks(mv, 0, 1)
            mv.visitVarInsn(Opcodes.ILOAD, 1)
            mv.visitFieldInsn(Opcodes.PUTSTATIC, name, "f", "I")
            mv.visitInsn(Opcodes.RETURN)
            mv.visitMaxs(0, 0)
            mv.visitEnd()
        }
        cw.visitEnd()
        return cw.toByteArray()
    }

    private static void compareBlocks(MethodVisitor mv, int x, int count) {
        for (int i = 0; i < 2500; i++) {
            Label skip = new Label()
            mv.visitVarInsn(Opcodes.ILOAD, x)
            mv.visitIntInsn(Opcodes.SIPUSH, i)
            mv.visitJumpInsn(Opcodes.IF_ICMPNE, skip)
            mv.visitIincInsn(count, 1)
            mv.visitLabel(skip)
        }
    }

    private static ClassNode node(byte[] bytes) {
        ClassNode cn = new ClassNode()
        new ClassReader(bytes).accept(cn, 0)
        return cn
    }

    private static MethodNode method(ClassNode cn, String name) {
        return cn.methods.find { it.name == name }
    }

    /** The names of the calls to SWAT's dispatcher, in order. */
    private static List<String> dispatcherCalls(MethodNode mn) {
        return mn.instructions.findAll { it instanceof MethodInsnNode && it.owner == DISPATCHER }
                .collect { ((MethodInsnNode) it).name }
    }

    /** The values of the method's SPECIAL probes other than 0 (pushed with LDC right before the call). */
    private static List<Integer> probeValues(MethodNode mn) {
        return mn.instructions.findAll {
            it instanceof LdcInsnNode && it.cst instanceof Integer && it.next instanceof MethodInsnNode
                    && ((MethodInsnNode) it.next).owner == DISPATCHER && ((MethodInsnNode) it.next).name == "SPECIAL"
        }.collect { (Integer) ((LdcInsnNode) it).cst }
    }

    private static String verify(byte[] bytes) {
        StringWriter sw = new StringWriter()
        CheckClassAdapter.verify(new ClassReader(bytes), false, new PrintWriter(sw))
        return sw.toString()
    }
}
