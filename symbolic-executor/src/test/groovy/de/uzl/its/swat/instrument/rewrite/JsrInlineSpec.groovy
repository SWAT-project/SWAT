package de.uzl.its.swat.instrument.rewrite

import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassVisitor
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import org.objectweb.asm.util.CheckClassAdapter
import spock.lang.Specification

/**
 * The JSR inlining rewrite step (JsrInlineTransformer): old class files with subroutines go
 * through the whole rewrite chain (which writes with COMPUTE_FRAMES and failed on JSR/RET), come
 * out without JSR/RET, verify, and compute the same results; every other class is left alone.
 * javac cannot emit JSR any more, so the classes are generated with ASM.
 */
class JsrInlineSpec extends Specification {

    def "a class with subroutines passes the rewrite chain and computes the same results"() {
        given:
        byte[] original = jsrClass("JsrSample")

        when:
        byte[] rewritten = Rewrites.apply(Rewrites.steps(), getClass().classLoader, "JsrSample", original)

        then: "no subroutine is left, and the class verifies"
        JsrInlineTransformer.hasSubroutines(new ClassReader(original))
        !JsrInlineTransformer.hasSubroutines(new ClassReader(rewritten))
        verify(rewritten) == ""

        and: "both sites of the subroutine, and both outcomes of its branch, are kept"
        [-5, 0, 3, 10, 11, 50].every { x -> f(original, x) == f(rewritten, x) }
        f(rewritten, 3) == 1
        f(rewritten, 50) == 101
        f(rewritten, -5) == 2
        f(rewritten, -50) == 2
    }

    def "without the inlining the chain fails on the subroutines"() {
        when:
        Rewrites.apply(Rewrites.steps().subList(1, Rewrites.steps().size()), getClass().classLoader, "JsrSample", jsrClass("JsrSample"))

        then:
        thrown(RuntimeException)
    }

    def "the first step alone inlines the subroutines"() {
        expect:
        Rewrites.steps()[0] instanceof JsrInlineTransformer

        when:
        byte[] out = new JsrInlineTransformer().transform(getClass().classLoader, "JsrSample", null, null, jsrClass("JsrSample"))

        then:
        out != null
        !JsrInlineTransformer.hasSubroutines(new ClassReader(out))
    }

    def "a class without subroutines is left alone"() {
        expect:
        new JsrInlineTransformer().transform(getClass().classLoader, "Plain", null, null, plainClass("Plain", version)) == null

        where:
        version << [Opcodes.V1_5, Opcodes.V17]
    }

    /**
     * A version 49 class with {@code static int f(int x)}: r = x > 0 ? 1 : 2, each side then calls
     * the subroutine, which adds 100 to r if x > 10 (a branch inside the subroutine).
     */
    static byte[] jsrClass(String name) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V1_5, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null)
        constructor(cw)
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "f", "(I)I", null, null)
        mv.visitCode()
        Label neg = new Label(), sub = new Label(), skip = new Label()
        mv.visitInsn(Opcodes.ICONST_0)
        mv.visitVarInsn(Opcodes.ISTORE, 1)
        mv.visitVarInsn(Opcodes.ILOAD, 0)
        mv.visitJumpInsn(Opcodes.IFLE, neg)
        mv.visitInsn(Opcodes.ICONST_1)
        mv.visitVarInsn(Opcodes.ISTORE, 1)
        mv.visitJumpInsn(Opcodes.JSR, sub)
        mv.visitVarInsn(Opcodes.ILOAD, 1)
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitLabel(neg)
        mv.visitInsn(Opcodes.ICONST_2)
        mv.visitVarInsn(Opcodes.ISTORE, 1)
        mv.visitJumpInsn(Opcodes.JSR, sub)
        mv.visitVarInsn(Opcodes.ILOAD, 1)
        mv.visitInsn(Opcodes.IRETURN)
        mv.visitLabel(sub)
        mv.visitVarInsn(Opcodes.ASTORE, 2)
        mv.visitVarInsn(Opcodes.ILOAD, 0)
        mv.visitIntInsn(Opcodes.BIPUSH, 10)
        mv.visitJumpInsn(Opcodes.IF_ICMPLE, skip)
        mv.visitIincInsn(1, 100)
        mv.visitLabel(skip)
        mv.visitVarInsn(Opcodes.RET, 2)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    static byte[] plainClass(String name, int version) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES)
        cw.visit(version, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null)
        constructor(cw)
        cw.visitEnd()
        return cw.toByteArray()
    }

    private static void constructor(ClassVisitor cw) {
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
        mv.visitCode()
        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
    }

    private static String verify(byte[] bytes) {
        StringWriter sw = new StringWriter()
        CheckClassAdapter.verify(new ClassReader(bytes), false, new PrintWriter(sw))
        return sw.toString()
    }

    private int f(byte[] bytes, int x) {
        ClassLoader loader = new OneClassLoader(getClass().classLoader, "JsrSample", bytes)
        return (int) loader.loadClass("JsrSample").getMethod("f", int).invoke(null, x)
    }

    /** Defines one class from bytes (statically compiled: Groovy cannot call defineClass dynamically). */
    @groovy.transform.CompileStatic
    static class OneClassLoader extends ClassLoader {
        private final String name
        private final byte[] bytes

        OneClassLoader(ClassLoader parent, String name, byte[] bytes) {
            super(parent)
            this.name = name
            this.bytes = bytes
        }

        @Override
        protected Class<?> findClass(String n) throws ClassNotFoundException {
            if (n == name) {
                return defineClass(n, bytes, 0, bytes.length)
            }
            throw new ClassNotFoundException(n)
        }
    }
}
