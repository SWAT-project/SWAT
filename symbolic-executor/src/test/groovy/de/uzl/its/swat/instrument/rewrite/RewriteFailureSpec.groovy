package de.uzl.its.swat.instrument.rewrite

import de.uzl.its.cfg.sinks.SinkList
import de.uzl.its.swat.common.TrackingGuard
import de.uzl.its.swat.config.Config
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.MethodTooLargeException
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import spock.lang.Specification

import java.lang.instrument.ClassFileTransformer
import java.security.ProtectionDomain

/**
 * With exitOnError=false (set by the test task) a class the load-time rewrites fail on is defined
 * unrewritten by the JVM, e.g. without its sink checks: RewriteTransformer then stops tracking
 * (TrackingGuard), so the trace is context loss and no run that loaded the class can lead to SAFE.
 */
class RewriteFailureSpec extends Specification {

    def setup() {
        assert !Config.instance().isExitOnError(): "the test task sets exitOnError=false"
        TrackingGuard.reset()
    }

    def cleanup() {
        TrackingGuard.reset()
    }

    def "a sink rewrite that makes a method too large stops tracking"() {
        given: "a method that fits only without the check before its File(String) call"
        byte[] big = bigSinkClass("rewritefail/BigSink")
        def sinks = new SinkTransformer(SinkList.parse(SinkList.DEFAULT_TEXT, 'spec'))

        when: "the sink rewrite alone: it logs and rethrows"
        sinks.transform(getClass().classLoader, "rewritefail/BigSink", null, null, big)

        then:
        thrown(MethodTooLargeException)
        !TrackingGuard.isStopped()

        when: "at load time"
        new RewriteTransformer([sinks]).transform(getClass().classLoader, "rewritefail/BigSink", null, null, big)

        then: "the JVM gets the exception (and defines the class as it is), and tracking has stopped"
        thrown(MethodTooLargeException)
        TrackingGuard.internalError
        TrackingGuard.reason().contains("rewritefail/BigSink could not be rewritten")
    }

    def "an Error from a step stops tracking too"() {
        given:
        ClassFileTransformer failing = new ClassFileTransformer() {
            @Override
            byte[] transform(ClassLoader l, String n, Class<?> c, ProtectionDomain d, byte[] b) {
                throw new LinkageError("broken")
            }
        }

        when:
        new RewriteTransformer([failing]).transform(getClass().classLoader, "rewritefail/Any", null, null, bigSinkClass("rewritefail/Any"))

        then:
        thrown(LinkageError)
        TrackingGuard.internalError
        TrackingGuard.reason().contains("LinkageError")
    }

    def "a class the rewrites succeed on does not stop tracking"() {
        given:
        def sinks = new SinkTransformer(SinkList.parse(SinkList.DEFAULT_TEXT, 'spec'))

        when:
        byte[] out = new RewriteTransformer([sinks]).transform(getClass().classLoader, "rewritefail/Small", null, null, smallSinkClass("rewritefail/Small"))

        then:
        out != null
        !TrackingGuard.isStopped()
    }

    /** static void m(String s) { <nops>; new File(s); } with 65530 bytes of code: fits, but not with a check. */
    static byte[] bigSinkClass(String name) {
        sinkClass(name, 65_520)
    }

    static byte[] smallSinkClass(String name) {
        sinkClass(name, 0)
    }

    static byte[] sinkClass(String name, int nops) {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V11, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, "java/lang/Object", null)
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "m", "(Ljava/lang/String;)V", null, null)
        mv.visitCode()
        nops.times { mv.visitInsn(Opcodes.NOP) }
        mv.visitTypeInsn(Opcodes.NEW, "java/io/File")
        mv.visitInsn(Opcodes.DUP)
        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/lang/String;)V", false)
        mv.visitInsn(Opcodes.POP)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()
        cw.visitEnd()
        cw.toByteArray()
    }
}
