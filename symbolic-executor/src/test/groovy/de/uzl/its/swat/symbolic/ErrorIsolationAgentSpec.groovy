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
 * L2 (forked agent): an internal SWAT error must not change what the target does. With
 * exitOnError=false, SWAT stops symbolic tracking at the first error, does not rethrow it into the
 * target, logs it once, and marks the trace as context loss (internalError, abortReason). With
 * exitOnError=true it still halts. The error is injected with the test hook debug.failInMethod
 * (every instruction of the named method fails inside SWAT); the reflection case is a real one
 * (Method.invoke of an instance method with a null receiver). Runs via the {@code agentTest}
 * Gradle task (needs the agent jar from {@code copyJar}).
 */
class ErrorIsolationAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGET_SOURCES = Path.of("src", "test", "resources", "targets", "error-isolation").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-error-isolation-agent-spec")
        compile(classes)
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "without an error the target is tracked as usual"() {
        when:
        def r = run(a: "10", reflect: "0")
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("sum 1275 caught 0")
        r.out.contains("done")
        !trace.internalError
        trace.abortReason == null
        !trace.symbolicContextLoss
        symbolicBranches(trace) == 3
    }

    def "an internal error in a loop stops tracking once and never reaches the target"() {
        when:
        def r = run(a: "10", reflect: "0", failIn: "step")
        def trace = parseTrace(r.out)

        then: "the target runs as without SWAT: no exception from SWAT reaches its catch"
        r.exit == 0
        r.out.contains("big")
        r.out.contains("sum 1275 caught 0")
        r.out.contains("bigger")
        r.out.contains("done")

        and: "the error is logged once, not once per iteration"
        errorLines(r.out, "[SWAT Exception]") == 1
        errorLines(r.out, "Symbolic tracking stopped") == 1

        and: "the trace up to the error is sent and cannot lead to SAFE"
        trace.internalError
        trace.symbolicContextLoss
        trace.abortReason.contains("Injected failure")
        symbolicBranches(trace) == 1
    }

    def "with exitOnError an internal error still halts the JVM"() {
        when:
        def r = run(a: "10", reflect: "0", failIn: "step", exitOnError: "true")

        then:
        r.exit == 255
        !r.out.contains("sum ")
        r.out.contains("[SWAT Exception]")
    }

    def "a reflective call with a null receiver gives the target its NullPointerException"() {
        when:
        def r = run(a: "10", reflect: "1")
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("npe")
        !r.out.contains("no npe")
        !r.out.contains("Unrecoverable exception")
        r.out.contains("done")
        trace.internalError
        trace.symbolicContextLoss
        trace.abortReason.contains("null receiver")
    }

    /** Branches on an input (a > 5, reflect == 1, a > 7). */
    private static int symbolicBranches(Map trace) {
        return trace.trace.count { it.constraint?.contains("declare-fun I_") }
    }

    private static int errorLines(String out, String text) {
        return out.readLines().count { it.contains(" ERROR ") && it.contains(text) }
    }

    private static void compile(Path outDir) {
        def sources = Files.walk(TARGET_SOURCES).filter { it.toString().endsWith(".java") }.collect { it.toString() }
        def args = ["-source", "1.8", "-target", "1.8", "-g", "-d", outDir.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private Map run(Map opts) {
        def ids = NondetInputs.ids(classes, "Main")
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=${opts.exitOnError ?: 'false'}".toString(),
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${ids[0]}=${opts.a}".toString(),
                   "-Dswat.input.I_${ids[1]}=${opts.reflect}".toString()]
        if (opts.failIn) {
            cmd << "-Ddebug.failInMethod=${opts.failIn}".toString()
        }
        cmd += ["-cp", classes.toString(), "-ea", "Main"]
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
