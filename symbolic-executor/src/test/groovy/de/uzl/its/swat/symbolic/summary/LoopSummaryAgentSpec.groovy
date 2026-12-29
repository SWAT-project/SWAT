package de.uzl.its.swat.symbolic.summary

import com.fasterxml.jackson.databind.ObjectMapper
import de.uzl.its.swat.testsupport.NondetInputs
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): a counting loop whose merged values leave their method stays merged where
 * they are only compared or printed, and is undone for the execution where they reach a call the
 * executor ignores; a merged comparison that reaches Verifier.assume is undone (its condition a
 * constraint again), also when assume(false) ends the run, while the loop it compares stays merged
 * (Merger, "Merged values that escape").
 */
class LoopSummaryAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()

    @Shared Path classes
    @Shared List<Long> inputs

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-loop-summary-spec")
        def sources = [TARGETS.resolve("loopsummary/Main.java"),
                       TARGETS.resolve("svcomp/org/sosy_lab/sv_benchmarks/Verifier.java")]*.toString()
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err,
                (["-source", "1.8", "-target", "1.8", "-g", "-d", classes.toString()] + sources) as String[])
        assert rc == 0: "javac failed: ${err}"
        inputs = NondetInputs.ids(classes, "Main")
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "a closed form that is returned and #use stays merged"() {
        when:
        def branches = loopBranches(run(mode, 3), "Main.count(I)I")

        then: "the head's three iterations and its exit"
        branches.size() == 4
        branches.every { it.merged }

        where:
        use             | mode
        "only compared" | 1
        "printed"       | 2
    }

    def "a merged comparison that is returned and branched on stays merged"() {
        when:
        def branches = loopBranches(run(3, 3), "Main.big(I)Z")

        then: "the head's iterations and exit, and the diamond of x > 8"
        branches.size() == 5
        branches.every { it.merged }
    }

    def "a merged comparison that reaches Verifier.assume(#holds) is undone, the loop it compares is not"() {
        when:
        def branches = loopBranches(run(0, val), "Main.big(I)Z")

        then: "the head's iterations and exit stay merged; x > 8 is a constraint again"
        branches.size() == val + 2
        branches.init().every { it.merged }
        !branches.last().merged

        where:
        holds   | val
        "false" | 1
        "true"  | 3
    }

    def "a closed form that reaches a call the executor ignores is undone for the execution"() {
        when:
        def branches = loopBranches(run(4, 3), "Main.count(I)I")

        then:
        branches.size() == 4
        branches.every { !it.merged }
    }

    private List<Map> loopBranches(String out, String method) {
        def trace = parseTrace(out)
        return trace.trace.findAll { it.type == "Branch" && it.key?.startsWith(method) && it.constraint?.contains("I_") }
    }

    private String run(int mode, int val) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-DloopSummaries=true",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${inputs[0]}=${mode}".toString(),
                   "-Dswat.input.I_${inputs[1]}=${val}".toString(),
                   "-cp", classes.toString(), "-ea", "Main"]
        def proc = new ProcessBuilder(cmd).directory(classes.toFile()).redirectErrorStream(true).start()
        def out = proc.inputStream.text
        assert proc.waitFor(5, TimeUnit.MINUTES): "target did not finish:\n${out}"
        return out
    }

    /** The TraceDTO is the single pretty-printed JSON object whose braces start at column 0. */
    private static Map parseTrace(String out) {
        int start = out.indexOf("\n{\n")
        int end = out.indexOf("\n}\n", start)
        assert start >= 0 && end > start: "no trace JSON in output:\n${out}"
        Map trace = new ObjectMapper().readValue(out.substring(start + 1, end + 2), Map)
        // With exitOnError=false an internal error stops tracking quietly: it must not hide here
        assert !trace.internalError: "SWAT stopped tracking: ${trace.abortReason}\n${out}"
        return trace
    }
}
