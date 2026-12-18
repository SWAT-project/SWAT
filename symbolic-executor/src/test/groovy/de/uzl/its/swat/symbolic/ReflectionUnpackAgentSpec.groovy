package de.uzl.its.swat.symbolic

import com.fasterxml.jackson.databind.ObjectMapper
import de.uzl.its.swat.testsupport.NondetInputs
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): Method.invoke and Constructor.newInstance with an argument array SWAT does
 * not track as an array (made by the JDK or by an untracked thread, or null). The executor takes
 * the arguments from the concrete array (UNPACK_INVOKE_PARAMETER gets it from the
 * instrumentation): an object's shadow from the heap, so a symbolic String stays symbolic in the
 * callee. A call with parameters records context loss. Before, this was the internal error
 * "Unpacking of ObjectArray requires an Array of Objects" (Vul4J 18, 78). Also: Method.invoke's
 * result replaces the Method's shadow on the operand stack (null for void, a box for a
 * primitive). The target under
 * {@code targets/reflection-unpack} names the cases. Runs via the {@code agentTest} Gradle task.
 */
class ReflectionUnpackAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGET_SOURCES = Path.of("src", "test", "resources", "targets", "reflection-unpack").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-reflection-unpack-agent-spec")
        compile(classes)
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "no reflective call: no context loss"() {
        when:
        def r = run(0)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("long")
        !trace.symbolicContextLoss
    }

    def "an empty static array made by an untracked thread (XStream's EMPTY_ARGS)"() {
        when:
        def r = run(1)
        def trace = parseTrace(r.out)

        then: "a call without parameters loses nothing"
        r.exit == 0
        r.out.contains("case1 no args")
        !trace.symbolicContextLoss
        lastBranchIsLength(trace)
    }

    def "a null argument array"() {
        when:
        def r = run(2)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("case2 no args")
        !trace.symbolicContextLoss
        lastBranchIsLength(trace)
    }

    def "an array the JDK made: the symbolic String stays symbolic in the callee"() {
        when:
        def r = run(3)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("case3 open 7")
        trace.symbolicContextLoss
        trace.missingInvocations.any { it.owner == "Main" && it.name == "check" }

        and: "the callee's branch on the String is symbolic"
        trace.trace.any { it.constraint?.contains('(= java/lang/String_') && it.constraint.contains('"open"') }
        lastBranchIsLength(trace)
    }

    def "Constructor.newInstance with an array the JDK made"() {
        when:
        def r = run(4)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("case4 open")
        trace.symbolicContextLoss
        trace.missingInvocations.any { it.owner == "Main" && it.name == "<init>" }
        lastBranchIsLength(trace)
    }

    def "a reflective call inside an expression leaves the operand stack as the JVM does"() {
        when: "\"case5 \" + m.invoke(..) + \" \" + check.invoke(..) with tracked arrays"
        def r = run(5)
        def trace = parseTrace(r.out)

        then: "the Method's shadow no longer stays below the result (it was taken as the receiver of append)"
        r.exit == 0
        r.out.contains("case5 no args open 3")
        !r.out.contains("Shadow diverged")
        !trace.symbolicContextLoss
        trace.trace.any { it.constraint?.contains('(= java/lang/String_') && it.constraint.contains('"open"') }
        lastBranchIsLength(trace)
    }

    def "Method.invoke returns null for a void method and a box of the symbolic result for an int method"() {
        when:
        def r = run(6)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("case6 null 8")
        !trace.symbolicContextLoss
        trace.trace.any { it.constraint?.contains("bvmul #x00000002") && it.constraint.contains("str.len") }
        lastBranchIsLength(trace)
    }

    /** The last branch, after the reflective call, is the String length check of main. */
    private static boolean lastBranchIsLength(Map trace) {
        return trace.trace.findAll { it.constraint?.contains("declare-fun") }.last().constraint.contains("str.len")
    }

    private static void compile(Path outDir) {
        def sources = Files.walk(TARGET_SOURCES).filter { it.toString().endsWith(".java") }.collect { it.toString() }
        def args = ["-source", "1.8", "-target", "1.8", "-g", "-d", outDir.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private Map run(int which) {
        def ids = NondetInputs.ids(classes, "Main")
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${ids[0]}=${which}".toString(),
                   "-Dswat.input.java/lang/String_${ids[1]}=open".toString(),
                   "-cp", classes.toString(), "-ea", "Main"]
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
        Map trace = new ObjectMapper().readValue(out.substring(start + 1, end + 2), Map)
        // An internal error stops tracking quietly: it must not hide here
        assert !trace.internalError: "SWAT stopped tracking: ${trace.abortReason}\n${out}"
        return trace
    }
}
