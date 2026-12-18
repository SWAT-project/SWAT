package de.uzl.its.swat.common

import de.uzl.its.swat.common.exceptions.ThreadAlreadyDisabledException
import de.uzl.its.swat.thread.ThreadHandler
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import spock.lang.Specification

import static java.lang.Thread.currentThread

/**
 * SWAT's reflection on target classes (Util): the thread context is disabled during the call and
 * enabled again however it ends, and the fields of a class whose field types are missing at run
 * time are read from its class file (Vul4J 1 and 4, see ReflectionLoadAgentSpec).
 */
class UtilReflectionSpec extends Specification {

    long id = currentThread().id

    def setup() {
        if (ThreadHandler.hasThreadContext(id)) {
            ThreadHandler.removeThreadContext(id)
        }
        ThreadHandler.addThreadContext(id, "Test-Thread", -2)
    }

    def cleanup() {
        ThreadHandler.getSolverContext(id).close()
        ThreadHandler.removeThreadContext(id)
    }

    /** Whether the context is enabled: only an enabled one can be disabled. */
    private boolean enabled() {
        try {
            ThreadHandler.disableThreadContext(id)
        } catch (ThreadAlreadyDisabledException ignored) {
            return false
        }
        ThreadHandler.enableThreadContext(id)
        return true
    }

    def "the context is disabled during the call and enabled after it"() {
        when:
        boolean during = true
        def result = Util.untracked { during = enabled(); return "x" }

        then:
        result == "x"
        !during
        enabled()
    }

    def "a call that throws leaves the context enabled"() {
        when:
        Util.untracked { throw thrown }

        then:
        def e = this.thrown(Throwable)
        e.is(thrown)
        enabled()

        where:
        thrown << [new ClassNotFoundException("Gone"), new NoClassDefFoundError("javax/xml/bind/JAXBContext")]
    }

    def "a class the context class loader cannot see is not found by name"() {
        when:
        Util.loadClassForName("does/not/Exist")

        then:
        thrown(ClassNotFoundException)
        enabled()
    }

    def "the fields of a class with a missing field type are read from its class file"() {
        given: "a class with a field of a type nobody can load"
        byte[] bytes = classWithMissingFieldType()
        Class<?> holder = new OneClassLoader("gen.Holder", bytes).define()

        when:
        holder.getDeclaredFields()

        then: "reflection cannot list them"
        thrown(NoClassDefFoundError)

        when:
        def fields = Util.getDeclaredFields(holder)

        then:
        fields == [new Util.DeclaredField("gen.Holder#x", false),
                   new Util.DeclaredField("gen.Holder#missing", false),
                   new Util.DeclaredField("gen.Holder#COUNT", true)]
        enabled()
    }

    private static byte[] classWithMissingFieldType() {
        def cw = new ClassWriter(0)
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, "gen/Holder", null, "java/lang/Object", null)
        cw.visitField(0, "x", "I", null, null).visitEnd()
        cw.visitField(0, "missing", "Ldoes/not/Exist;", null, null).visitEnd()
        cw.visitField(Opcodes.ACC_STATIC, "COUNT", "I", null, null).visitEnd()
        cw.visitEnd()
        return cw.toByteArray()
    }

    /** Defines one class and serves its class file as a resource. */
    @groovy.transform.CompileStatic
    static class OneClassLoader extends ClassLoader {
        final String name
        final byte[] bytes

        OneClassLoader(String name, byte[] bytes) {
            super(UtilReflectionSpec.classLoader)
            this.name = name
            this.bytes = bytes
        }

        Class<?> define() {
            return defineClass(name, bytes, 0, bytes.length)
        }

        @Override
        InputStream getResourceAsStream(String resource) {
            return resource == name.replace('.', '/') + ".class" ? new ByteArrayInputStream(bytes) : super.getResourceAsStream(resource)
        }
    }
}
