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
 * L2 (forked agent): classes SWAT's own reflection (ClassDepot field layouts) cannot handle by
 * itself. Both shapes stopped tracking with the thread context left disabled, so terminate failed
 * and no trace was sent at all (Vul4J 1 and 4). Now the context is enabled again whatever the
 * reflection does (Util.untracked), and both classes are resolved:
 * <ul>
 *   <li>missing-field-type: getDeclaredFields throws NoClassDefFoundError because the type of a
 *       field is missing at run time; the fields are read from the class file.
 *   <li>own-loader: the class comes from a class loader the context class loader does not see;
 *       it is found among the loaded classes.
 * </ul>
 * Runs via the {@code agentTest} Gradle task (needs the agent jar from {@code copyJar}).
 */
class ReflectionLoadAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGET_SOURCES = Path.of("src", "test", "resources", "targets", "reflection-load").toAbsolutePath()

    @Shared Path dir
    @Shared Path app
    @Shared Path plugin

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        dir = Files.createTempDirectory("swat-reflection-load-agent-spec")
        app = dir.resolve("app")
        plugin = dir.resolve("plugin")
        compile(TARGET_SOURCES.resolve("app"), app)
        compile(TARGET_SOURCES.resolve("plugin"), plugin)
        // Holder declares a field of type Missing: the JVM runs Holder without it, reflection does not
        Files.delete(app.resolve("Missing.class"))
    }

    def cleanupSpec() {
        dir?.toFile()?.deleteDir()
    }

    @Unroll
    def "#mode: the class is resolved, tracking goes on and the trace is sent"() {
        when:
        def r = run(mode, a)
        def trace = parseTrace(r.out)

        then: "the target runs as without SWAT"
        r.exit == 0
        r.out.contains(expected)
        r.out.contains("done")
        !r.out.readLines().any { it.contains(" ERROR ") }

        and: "both branches on the input are in the trace, which is not context loss"
        !trace.internalError
        !trace.symbolicContextLoss
        symbolicBranches(trace) == 2

        where:
        mode                 | a    | expected
        "missing-field-type" | "10" | "big"
        "missing-field-type" | "3"  | "small"
        "own-loader"         | "10" | "big"
        "own-loader"         | "3"  | "small"
    }

    /** Branches on the input (r > 5, a > 7). */
    private static int symbolicBranches(Map trace) {
        return trace.trace.count { it.constraint?.contains("declare-fun I_") }
    }

    private static void compile(Path sourceDir, Path outDir) {
        def sources = Files.walk(sourceDir).filter { it.toString().endsWith(".java") }.collect { it.toString() }
        def args = ["-source", "1.8", "-target", "1.8", "-g", "-d", outDir.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private Map run(String mode, String a) {
        def ids = NondetInputs.ids(app, "Main")
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=SV_COMP",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${ids[0]}=${a}".toString(),
                   "-cp", app.toString(), "-ea", "Main", mode, plugin.toString()]
        def proc = new ProcessBuilder(cmd).directory(app.toFile()).redirectErrorStream(true).start()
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
