package de.uzl.its.swat.instrument.instruction

import com.fasterxml.jackson.databind.ObjectMapper
import de.uzl.its.swat.testsupport.NondetInputs
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): methods that are too large once instrumented (Vul4J 1, 14, 20, 44 halted on
 * MethodTooLargeException) run uninstrumented with exitOnError=true instead of halting. Entering
 * one is a symbolic context loss, with an UNTRACKED_CODE marker in the trace (none for a static
 * initializer); instrumented code it calls is skipped, including an overload of the same name;
 * the caller is tracked again after the call. Runs via the {@code agentTest} Gradle task.
 */
class UntrackedMethodAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()
    /** Compare-and-add statements in each large method: about 20 KB of code, ten times that once instrumented. */
    static final int N = 1500

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-untracked-agent-spec")
        Path src = classes.resolve("Main.java")
        Files.writeString(src, source())
        Path bigMain = classes.resolve("BigMain.java")
        Files.writeString(bigMain, bigMainSource())
        Path window = Files.createDirectories(classes.resolve("src-bigwin")).resolve("Win.java")
        Files.writeString(window, windowSource())
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err,
                "-source", "1.8", "-target", "1.8", "-g", "-nowarn", "-d", classes.toString(), src.toString(),
                bigMain.toString(), window.toString(),
                TARGETS.resolve("svcomp/org/sosy_lab/sv_benchmarks/Verifier.java").toString())
        assert rc == 0: "javac failed: ${err}"
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "entering a too-large method is a context loss, and the caller is tracked again after it"() {
        when:
        def r = run(x: "10", call: "1")
        def trace = parseTrace(r.out)

        then: "no halt with exitOnError, the target runs as without SWAT"
        r.exit == 0
        r.out.contains("gt5")
        r.out.contains("y 13")
        r.out.contains("table 1")
        r.out.contains("gt7")
        r.out.contains("done")
        !r.out.contains("[SWAT Exception]")
        !r.out.contains("HALT")
        r.out.contains("[UNTRACKED] Main.big(I)I is too large once instrumented")
        r.out.contains("[UNTRACKED] Table.<clinit>()V is too large once instrumented")

        and: "the trace is context loss and names the method"
        trace.symbolicContextLoss
        !trace.internalError
        trace.missingInvocations.any { it.name == "big" && it.contextLoss }

        and: "one marker, for big (not for the static initializer), before main's next branch"
        def markers = trace.trace.findIndexValues { it.inst == "UNTRACKED_CODE" }
        markers.size() == 1
        def symbolic = trace.trace.findIndexValues { it.constraint?.contains("declare-fun I_") }
        // x > 5 and call == 1 before the call, x > 7 after it; big's helpers (a branch on a
        // symbolic static, and the overload big(String)) are skipped
        symbolic.size() == 3
        symbolic[1] < markers[0] && markers[0] < symbolic[2]
    }

    def "a run that does not enter the method has no context loss"() {
        when:
        def r = run(x: "10", call: "0")
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("done")
        !trace.symbolicContextLoss
        !trace.trace.any { it.inst == "UNTRACKED_CODE" }
    }

    def "a too-large entry method is a context loss although no instrumented instruction follows its probe"() {
        // The processor handles an instruction once the next one arrives; in an untracked main
        // none does before terminate sends the trace, so the loss is recorded when the probe runs
        when:
        def r = runTarget("BigMain", ["-Dinstrumentation.transformer=SV_COMP", "-DexitOnError=true"])
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("bigmain done")
        !r.out.contains("[SWAT Exception]")
        r.out.contains("[UNTRACKED] BigMain.main([Ljava/lang/String;)V is too large once instrumented")
        trace.symbolicContextLoss
        !trace.internalError
        trace.missingInvocations.any { it.name == "main" && it.owner == "BigMain" && it.contextLoss }
    }

    def "a too-large PARAMETER window is a context loss"() {
        when:
        def r = runTarget("bigwin.Win", ["-Dinstrumentation.transformer=PARAMETER",
                                         "-Dinstrumentation.includePackages=bigwin",
                                         "-Dinstrumentation.parameter.symbolicPattern=bigwin/Win:check.*",
                                         "-DexitOnError=true"])
        def trace = parseTrace(r.out)

        then:
        r.exit == 0
        r.out.contains("window done")
        !r.out.contains("[SWAT Exception]")
        r.out.contains("[UNTRACKED] bigwin/Win.check(I)I is too large once instrumented")
        trace.symbolicContextLoss
        !trace.internalError
        trace.missingInvocations.any { it.name == "check" && it.contextLoss }
    }

    /** A main that is itself too large once instrumented, reading a nondet value. */
    static String bigMainSource() {
        StringBuilder body = new StringBuilder()
        for (int i = 0; i < N; i++) {
            body.append("        if (x == ").append(i).append(") y += ").append(i + 1).append(";\n")
        }
        return """import org.sosy_lab.sv_benchmarks.Verifier;

public class BigMain {
    public static void main(String[] args) {
        int x = Verifier.nondetInt();
        int y = 0;
${body}        System.out.println("bigmain done " + y);
    }
}
"""
    }

    /** A PARAMETER window, check(int), that is too large once instrumented. */
    static String windowSource() {
        StringBuilder body = new StringBuilder()
        for (int i = 0; i < N; i++) {
            body.append("        if (x == ").append(i).append(") y += ").append(i + 1).append(";\n")
        }
        return """package bigwin;

public class Win {
    public static int check(int x) {
        int y = 0;
${body}        return y;
    }

    public static void main(String[] args) {
        System.out.println("window " + check(3));
        System.out.println("window done");
    }
}
"""
    }

    /**
     * Main.big(int) and Table's static initializer are too large once instrumented. big calls
     * helper, which branches on a static holding the input, and the instrumented overload
     * big(String), which a frame matched by name alone would take for big itself.
     */
    static String source() {
        StringBuilder big = new StringBuilder()
        StringBuilder table = new StringBuilder()
        for (int i = 0; i < N; i++) {
            big.append("        if (x == ").append(i).append(") y += ").append(i + 1).append(";\n")
            table.append("        if (k == ").append(i).append(") c += ").append(i + 1).append(";\n")
        }
        return """import org.sosy_lab.sv_benchmarks.Verifier;

public class Main {
    static int sym;

    static int helper(int v) {
        if (sym > 3) {
            return v + 1;
        }
        return v;
    }

    static int big(String s) {
        if (s.length() > 2) {
            return 1;
        }
        return 0;
    }

    static int big(int x) {
        int y = 0;
${big}        y = helper(y);
        y += big("abc");
        return y;
    }

    public static void main(String[] args) {
        // An instrumented constructor (its SPECIAL probe after the super call is not the entry probe)
        Main m = new Main();
        int x = Verifier.nondetInt();
        int call = Verifier.nondetInt();
        sym = x;
        if (x > 5) {
            System.out.println("gt5");
        }
        if (call == 1) {
            int y = big(x);
            System.out.println("y " + y);
            System.out.println("table " + Table.VALUE);
        }
        if (x > 7) {
            System.out.println("gt7");
        }
        System.out.println("done");
    }
}

class Table {
    static final int VALUE;

    static {
        int c = 0;
        int k = 0;
${table}        VALUE = c;
    }
}
"""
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
                   "-DexitOnError=true",
                   "-DlogShadowStateToConsole=false",
                   "-Dswat.input.I_${ids[0]}=${opts.x}".toString(),
                   "-Dswat.input.I_${ids[1]}=${opts.call}".toString(),
                   "-cp", classes.toString(), "-ea", "Main"]
        def proc = new ProcessBuilder(cmd).directory(classes.toFile()).redirectErrorStream(true).start()
        def out = proc.inputStream.text
        assert proc.waitFor(5, TimeUnit.MINUTES): "target did not finish:\n${out}"
        return [out: out, exit: proc.exitValue()]
    }

    private Map runTarget(String mainClass, List<String> props) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dsolver.mode=PRINT",
                   "-DlogShadowStateToConsole=false"] + props +
                  ["-cp", classes.toString(), "-ea", mainClass]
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
