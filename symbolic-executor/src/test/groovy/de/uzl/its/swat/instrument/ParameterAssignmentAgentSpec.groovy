package de.uzl.its.swat.instrument

import com.fasterxml.jackson.databind.ObjectMapper
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): in PARAMETER mode the symbolic method's parameters take the explorer's values
 * (-Dswat.assignment.<type>_<uid>), as in ANNOTATION mode; without them they keep the values they
 * were called with. The target under {@code targets/parameter} is run with the agent in
 * {@code solver.mode=PRINT}; it prints the values its symbolic method got. Runs via the
 * {@code agentTest} Gradle task (needs the agent jar from {@code copyJar}).
 */
class ParameterAssignmentAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()

    @Shared Path classes
    /** The output of a run without assignments. */
    @Shared String seedRun
    /** The names of the symbolic parameters, by type prefix (I, C, java/lang/String). */
    @Shared Map<String, String> inputs

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-parameter-agent-spec")
        compile(classes)
        seedRun = run(classes, [])
        inputs = parseTrace(seedRun).inputs*.name.collectEntries { String name ->
            [(name.substring(0, name.lastIndexOf('_'))): name]
        }
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "without assignments the parameters keep the values they were called with"() {
        expect:
        inputs.keySet() == ["I", "C", "java/lang/String"] as Set
        seedRun.contains("CHECK 7 97 : 115 101 101 100")
    }

    def "the explorer's assignments replace the parameters"() {
        when:
        def out = run(classes, ["-Dswat.assignment.${inputs.I}=42".toString(),
                                "-Dswat.assignment.${inputs['java/lang/String']}=ab".toString()])

        then:
        out.contains("CHECK 42 97 : 97 98")
    }

    def "a String assignment is unescaped and a char assignment is its code"() {
        when: "the explorer escapes a String as escape_java_string does: a backslash as two, others as \\uXXXX"
        def out = run(classes, ["-Dswat.assignment.${inputs['java/lang/String']}=a\\u00e9\\\\b\\u0000".toString(),
                                "-Dswat.assignment.${inputs.C}=37".toString()])

        then:
        out.contains("CHECK 7 37 : 97 233 92 98 0")
    }

    private static void compile(Path outDir) {
        def sources = Files.walk(TARGETS.resolve("parameter")).filter { it.toString().endsWith(".java") }
                .collect { it.toString() }
        def args = ["-source", "1.8", "-target", "1.8", "-g", "-d", outDir.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private static String run(Path classes, List<String> assignments) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=PARAMETER",
                   "-Dinstrumentation.includePackages=paramtarget",
                   "-Dinstrumentation.parameter.symbolicPattern=paramtarget/Target:check",
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false"] + assignments +
                  ["-cp", classes.toString(), "-ea", "paramtarget.Target"]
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
