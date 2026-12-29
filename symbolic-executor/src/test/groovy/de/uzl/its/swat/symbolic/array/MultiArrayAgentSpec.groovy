package de.uzl.its.swat.symbolic.array

import com.fasterxml.jackson.databind.ObjectMapper
import de.uzl.its.swat.testsupport.NondetInputs
import spock.lang.Shared
import spock.lang.Specification
import spock.lang.Unroll

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): MULTIANEWARRAY and ANEWARRAY with a negative dimension throw
 * NegativeArraySizeException in the trace as NEWARRAY does (before, the shadow was built anyway
 * and new float[-1] or new Object[-1] failed inside SWAT); MULTIANEWARRAY with fewer dimensions
 * than its type, or with object leaves other than String, builds nested arrays of references
 * (before: ArrayIndexOutOfBounds, TypeException). All of them are modelled, without context loss.
 * Vul4J 13 failed at a MULTIANEWARRAY. A fresh primitive array is one constant array. The target under {@code targets/multi-array} names the
 * cases. Runs via the {@code agentTest} Gradle task.
 */
class MultiArrayAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGET_SOURCES = Path.of("src", "test", "resources", "targets", "multi-array").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-multi-array-agent-spec")
        compile(classes)
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    @Unroll
    def "case #which with n = #n (#shape) is modelled"() {
        when:
        def r = run(which, n)
        def trace = parseTrace(r.out)

        then: "the target runs as without SWAT"
        r.exit == 0
        r.out.contains(output)
        r.out.contains("done")

        and: "no context loss, and the branches after the allocation are traced"
        !trace.symbolicContextLoss
        constraints(trace).last().contains("bvsle I_")
        constraints(trace).last().contains("#x00000007")

        and: "the dimension's sign is a branch the explorer can flip"
        constraints(trace).any { it.contains(n < 0 ? "(not (bvsle #x00000000 I_" : "(bvsle #x00000000 I_") }

        where:
        which | n  | shape                          | output
        0     | 3  | "new float[2][n]"              | "float 2 3"
        1     | -1 | "new float[2][n], n < 0"       | "negative -1"
        2     | -1 | "new float[n][3], n < 0"       | "negative -1"
        3     | 3  | "new float[2][n][]"            | "partial 2 3 true"
        4     | 3  | "new Object[2][n]"             | "objects 2 3 x3 null"
        5     | -1 | "new Object[n], n < 0"         | "negative -1"
    }

    def "a large fresh array is one constant array, not a store per element (Vul4J 13)"() {
        when:
        def r = run(6, 5)
        def trace = parseTrace(r.out)
        def millis = (r.out =~ /big 160000 allocated in ms (\d+)/)[0][1] as long

        then:
        r.exit == 0
        r.out.contains("big large")
        !trace.symbolicContextLoss
        constraints(trace).last().contains("#x00000007")

        and: "the allocation took minutes before"
        millis < 10000
    }

    def "the elements of a partially allocated array stay tracked"() {
        when:
        def trace = parseTrace(run(3, 3).out)

        then: "a[1][0][0] > 2 for a[1][0] = new float[] {n} is a branch on n"
        branchOnElement(trace)
    }

    private static boolean branchOnElement(Map trace) {
        return constraints(trace).any { it.contains("fp.") && it.contains("I_") }
    }

    private static List<String> constraints(Map trace) {
        return trace.trace.findAll { it.constraint?.contains("declare-fun I_") }*.constraint
    }

    private static void compile(Path outDir) {
        def sources = Files.walk(TARGET_SOURCES).filter { it.toString().endsWith(".java") }.collect { it.toString() }
        def args = ["-source", "1.8", "-target", "1.8", "-g", "-d", outDir.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private Map run(int which, int n) {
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
                   "-Dswat.input.I_${ids[1]}=${n}".toString(),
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
