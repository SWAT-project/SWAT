package de.uzl.its.swat.symbolic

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
 * L2 (forked agent): when the shadow of a reference holds another object than the JVM (a write
 * by another thread or by the JDK that SWAT does not track), the executor continues with a
 * shadow of the concrete object, writes it back where the reference was read from, and records
 * symbolic context loss (pseudo invocation {@code shadow-divergence}). Before, this was the
 * internal error "[VALUE FETCH] Addresses must match" (or "StringBuilder ... does not match",
 * "Object value is NULL") that stopped tracking (Vul4J 4, 11, 25, 54). The target under
 * {@code targets/shadow-divergence} names the cases. Runs via the {@code agentTest} Gradle task.
 */
class ShadowDivergenceAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGET_SOURCES = Path.of("src", "test", "resources", "targets", "shadow-divergence").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-shadow-divergence-agent-spec")
        compile(classes)
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "without a divergence there is no context loss"() {
        when:
        def r = run(0)
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("bigger")
        !trace.symbolicContextLoss
        divergences(r.out) == 0
    }

    @Unroll
    def "case #which (#shape): tracking goes on with context loss"() {
        when:
        def r = run(which)
        def trace = parseTrace(r.out)

        then: "the target runs as without SWAT"
        r.exit == 0
        r.out.contains(output)
        r.out.contains("bigger")
        r.out.contains("done")

        and: "the divergence is taken once from the JVM: the second read finds the new shadow"
        divergences(r.out) == 1
        trace.symbolicContextLoss
        trace.missingInvocations.any { it.owner == "shadow-divergence" }

        and: "branches after the divergence are still traced"
        trace.trace.findAll { it.constraint?.contains("declare-fun I_") }.last().constraint.contains("#x00000007")

        where:
        which | shape                                  | output
        1     | "another thread replaces a field"      | "case1 a bcd bcd true"
        2     | "another thread sets a null field"     | "case2 null set set"
        3     | "the JDK changes a StringBuffer"       | "case3 3 abc"
        4     | "an inner class reads an outer field"  | "case4 1 2 2"
    }

    private static int divergences(String out) {
        return out.readLines().count { it.contains("Shadow diverged from the JVM") }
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
                   "-Dswat.input.I_${ids[0]}=10".toString(),
                   "-Dswat.input.I_${ids[1]}=${which}".toString(),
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
