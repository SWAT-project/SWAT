package de.uzl.its.swat.symbolic

import com.fasterxml.jackson.databind.ObjectMapper
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): the trace lists each callback from library code into application code once,
 * as "<owner.name(desc)> <key of the library call it ran under>", for the explorer to check against
 * the static pre-analysis graph (SAGraph.refuted_by_callbacks): a delegation (PushbackReader.read
 * calling the application's Reader.read, tracked) and a callback into code run untracked
 * (StringBuilder.append calling toString: unknown space). Calls the application makes itself
 * through a library type (Object.toString, Runnable.run) are none.
 */
class CallbackAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()
    static final String MAIN = "Main.main([Ljava/lang/String;)V"

    @Shared Path classes
    @Shared List<String> source

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-callback-spec")
        def main = TARGETS.resolve("callbacks/Main.java")
        source = Files.readAllLines(main)
        def sources = [main, TARGETS.resolve("svcomp/org/sosy_lab/sv_benchmarks/Verifier.java")]*.toString()
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err,
                (["-source", "1.8", "-target", "1.8", "-g", "-d", classes.toString()] + sources) as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "each callback is reported once, with the library call it ran under"() {
        when:
        def trace = parseTrace(run())

        then:
        trace.callbacks as Set == [
                "Main\$Chars.read()I ${MAIN}|${line('DELEGATION')}|call:read()I|0".toString(),
                "Main\$Item.toString()Ljava/lang/String; ${MAIN}|${line('UNKNOWN_SPACE')}|call:append(Ljava/lang/Object;)Ljava/lang/StringBuilder;|0".toString()
        ] as Set
        trace.callbacks.size() == 2
    }

    private int line(String marker) {
        return source.findIndexOf { it.contains("// " + marker) } + 1
    }

    private String run() {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false",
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
        assert !trace.internalError: "SWAT stopped tracking: ${trace.abortReason}\n${out}"
        return trace
    }
}
