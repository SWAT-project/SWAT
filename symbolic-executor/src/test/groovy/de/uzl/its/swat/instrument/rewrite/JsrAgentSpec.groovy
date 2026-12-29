package de.uzl.its.swat.instrument.rewrite

import com.fasterxml.jackson.databind.ObjectMapper
import de.uzl.its.swat.testsupport.NondetInputs
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Label
import org.objectweb.asm.MethodVisitor
import org.objectweb.asm.Opcodes
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): an old class file with subroutines (JSR/RET, Vul4J 50's javamelody) runs
 * under the agent with exitOnError=true: the rewrite chain inlines them first
 * (JsrInlineTransformer), so no COMPUTE_FRAMES step fails, and the branch inside the subroutine is
 * tracked at both of its call sites. Runs via the {@code agentTest} Gradle task.
 */
class JsrAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-jsr-agent-spec")
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err,
                "-source", "1.8", "-target", "1.8", "-d", classes.toString(),
                TARGETS.resolve("svcomp/org/sosy_lab/sv_benchmarks/Verifier.java").toString())
        assert rc == 0: "javac failed: ${err}"
        Files.write(classes.resolve("Main.class"), mainClass())
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "a class with subroutines runs with exitOnError and its subroutine's branch is tracked"() {
        when:
        def r = run(x)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("result " + result)
        !r.out.contains("JSR/RET")
        !trace.symbolicContextLoss
        !trace.internalError
        // x > 0, then x > 10 inside the subroutine
        trace.trace.count { it.constraint?.contains("declare-fun I_") } == 2

        where:
        x    | result
        "50" | 101
        "3"  | 1
        "-5" | 2
    }

    def "Prepare rewrites the class"() {
        given:
        Path out = classes.resolveSibling(classes.fileName.toString() + "-prepared")

        when:
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def proc = new ProcessBuilder([java, "-Dconfig.path=/nonexistent/swat.cfg", "-Dinstrumentation.transformer=SV_COMP",
                                       "-cp", AGENT_JAR.toString(), "de.uzl.its.swat.prepare.Prepare",
                                       out.toString(), classes.toString()]).start()
        def stdout = proc.inputStream.text
        assert proc.waitFor(2, TimeUnit.MINUTES) && proc.exitValue() == 0: "Prepare failed:\n${proc.errorStream.text}"
        Map result = new ObjectMapper().readValue(stdout.readLines().last(), Map)

        then:
        result.failed == []
        PreparedMarker.read(Files.readAllBytes(out.resolve("0/Main.class"))) != null
        !JsrInlineTransformer.hasSubroutines(new org.objectweb.asm.ClassReader(Files.readAllBytes(out.resolve("0/Main.class"))))

        cleanup:
        out?.toFile()?.deleteDir()
    }

    /**
     * A version 49 Main: x = nondetInt(); prints f(x), where f sets r = x > 0 ? 1 : 2 and then, on
     * either side, calls a subroutine that adds 100 if x > 10.
     */
    static byte[] mainClass() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V1_5, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, "Main", null, "java/lang/Object", null)
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null)
        mv.visitCode()
        mv.visitVarInsn(Opcodes.ALOAD, 0)
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()

        mv = cw.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC, "main", "([Ljava/lang/String;)V", null, null)
        mv.visitCode()
        Label l1 = new Label()
        mv.visitLabel(l1)
        mv.visitLineNumber(1, l1)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "org/sosy_lab/sv_benchmarks/Verifier", "nondetInt", "()I", false)
        mv.visitVarInsn(Opcodes.ISTORE, 1)
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;")
        mv.visitLdcInsn("result ")
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "print", "(Ljava/lang/String;)V", false)
        mv.visitFieldInsn(Opcodes.GETSTATIC, "java/lang/System", "out", "Ljava/io/PrintStream;")
        mv.visitVarInsn(Opcodes.ILOAD, 1)
        mv.visitMethodInsn(Opcodes.INVOKESTATIC, "Main", "f", "(I)I", false)
        mv.visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/PrintStream", "println", "(I)V", false)
        mv.visitInsn(Opcodes.RETURN)
        mv.visitMaxs(0, 0)
        mv.visitEnd()

        mv = cw.visitMethod(Opcodes.ACC_STATIC, "f", "(I)I", null, null)
        mv.visitCode()
        Label start = new Label(), neg = new Label(), sub = new Label(), skip = new Label()
        mv.visitLabel(start)
        mv.visitLineNumber(10, start)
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
        mv.visitLineNumber(20, sub)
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

    private Map run(String x) {
        def ids = NondetInputs.ids(classes, "Main")
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=true",
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${ids[0]}=${x}".toString(),
                   "-cp", classes.toString(), "Main"]
        def proc = new ProcessBuilder(cmd).directory(classes.toFile()).redirectErrorStream(true).start()
        def out = proc.inputStream.text
        assert proc.waitFor(5, TimeUnit.MINUTES): "target did not finish:\n${out}"
        return [out: out, exit: proc.exitValue()]
    }

    /** The TraceDTO is the single pretty-printed JSON object whose braces start at column 0. */
    private static Map parseTrace(String out) {
        int start = out.indexOf("\n{\n")
        int end = out.indexOf("\n}\n", start)
        assert start >= 0 && end > start: "no trace JSON in output:\n${out}"
        return new ObjectMapper().readValue(out.substring(start + 1, end + 2), Map)
    }
}
