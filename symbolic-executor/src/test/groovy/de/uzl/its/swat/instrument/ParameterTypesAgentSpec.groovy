package de.uzl.its.swat.instrument

import com.fasterxml.jackson.databind.ObjectMapper
import spock.lang.Shared
import spock.lang.Specification

import javax.tools.ToolProvider
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * L2 (forked agent): the parameter types of a PARAMETER window that SWAT cannot lift, or lifts
 * only in part, must neither crash the window nor lose its trace (Vul4J probe, blocker 7). The
 * targets under {@code targets/parameter-types} (class version 52) and
 * {@code targets/parameter-legacy} (version 51) are run with the agent in {@code solver.mode=PRINT};
 * each window prints a CHECK line and its TraceDTO. Runs via the {@code agentTest} Gradle task.
 */
class ParameterTypesAgentSpec extends Specification {

    static final Path AGENT_JAR = Path.of("lib", "symbolic-executor.jar").toAbsolutePath()
    static final Path NATIVE_LIBS = Path.of("..", "libs", "java-library-path").toAbsolutePath()
    static final Path TARGETS = Path.of("src", "test", "resources", "targets").toAbsolutePath()

    @Shared Path classes

    def setupSpec() {
        assert Files.isRegularFile(AGENT_JAR): "agent jar missing, run copyJar first: ${AGENT_JAR}"
        classes = Files.createTempDirectory("swat-parameter-types-agent-spec")
        compile("parameter-types", "1.8")
        // Below class version 52 an interface method with code is a ClassFormatError
        compile("parameter-legacy", "7")
    }

    def cleanupSpec() {
        classes?.toFile()?.deleteDir()
    }

    def "an interface parameter or field is left concrete instead of breaking its class (version 51)"() {
        when:
        def out = run("paramlegacy.Iface", "paramlegacy/Iface:check.*", "paramlegacy")
        def traces = parseTraces(out)

        then:
        !out.contains("ClassFormatError")
        out.contains("CHECK iface")
        out.contains("CHECK holder")
        traces.size() == 2
        traces.every { names(it).contains("java/lang/String") && !it.symbolicContextLoss }
        traces.every { symbolicConstraints(it).any { c -> c.contains("str.prefixof") } }
    }

    def "a null object parameter and a null object field are not lifted, an array field stays concrete"() {
        when:
        def out = run("paramtypes.NullObj", "paramtypes/NullObj:check.*", "paramtypes")
        def traces = parseTraces(out)

        then:
        !out.contains("null receiver")
        !out.contains("Arrays not supported")
        out.contains("CHECK null true")
        out.contains("CHECK fields 3 true 4 2")
        traces.size() == 2
        traces.every { !it.symbolicContextLoss }
        names(traces[0]) == ["java/lang/String"]
        // s, then the int and String fields of Plain and the int field of WithArray
        names(traces[1]) == ["java/lang/String", "I", "java/lang/String", "I"]
    }

    def "a window entered from within a window is a plain call: the inner branches are over the outer inputs"() {
        when:
        def out = run("paramtypes.Nested", "paramtypes/Nested:(check|getValid)", "paramtypes")
        def traces = parseTraces(out)

        then: "one input per outer window, no FreshCopy of a symbolic String (context loss)"
        out.contains("CHECK int 3")
        out.contains("CHECK valid seed")
        traces.size() == 3
        traces.every { !it.symbolicContextLoss }
        traces.collect { names(it) } == [["I"], ["java/lang/String"], ["java/lang/String"]]

        and: "the inner windows' branches are over the outer window's input"
        def (intIn, strIn, validIn) = traces.collect { inputNames(it)[0] }
        symbolicConstraints(traces[0]).size() == 2
        symbolicConstraints(traces[0]).every { it.contains(intIn) }
        symbolicConstraints(traces[1]).size() == 1
        symbolicConstraints(traces[1])[0].contains(strIn)
        symbolicConstraints(traces[2]).size() == 1
        symbolicConstraints(traces[2])[0].contains(validIn)

        when: "the outer inputs take the explorer's values, which reach the inner windows"
        def solved = run("paramtypes.Nested", "paramtypes/Nested:(check|getValid)", "paramtypes",
                ["-Dswat.assignment.${intIn}=7".toString(), "-Dswat.assignment.${strIn}=".toString(),
                 "-Dswat.assignment.${validIn}=xa".toString()])

        then:
        solved.contains("HIT")
        solved.contains("CHECK int 7")
        solved.contains("SAME")
        solved.contains("CHECK string \n")
        solved.contains("CHECK valid X")
    }

    def "an array parameter other than String[] and the 1-D primitive arrays stays concrete, the others are lifted"() {
        when:
        def out = run("paramtypes.ObjArray", "paramtypes/ObjArray:check.*", "paramtypes")
        def traces = parseTraces(out)

        then:
        !out.contains("NoSuchMethodError")
        out.contains("CHECK opts 1 2")
        out.contains("CHECK matrix 1 0")
        out.contains("CHECK ints 2")
        traces.size() == 3
        traces.every { !it.symbolicContextLoss }
        names(traces[0]) == ["java/lang/String"]
        traces[0].unliftedParameters == ['#2 [Lparamtypes/ObjArray$Opt;']
        symbolicConstraints(traces[0]).any { it.contains("str.prefixof") }
        names(traces[1]) == ["java/lang/String"]
        traces[1].unliftedParameters == ["#2 [[I"]
        symbolicConstraints(traces[1]).any { it.contains("str.prefixof") }
        inputNames(traces[2]).any { it.startsWith("[I_") }
        !traces[2].unliftedParameters
        symbolicConstraints(traces[2]).any { it.contains("select") }
    }

    def "a String[] parameter is lifted element by element, each element its own String input"() {
        when:
        def out = run("paramtypes.StrArray", "paramtypes/StrArray:check.*", "paramtypes")
        def traces = parseTraces(out)

        then: "no trace is lost to an input the trace cannot encode"
        !out.contains("Not implemented")
        out.count("CHECK 2") == 3
        out.contains("CHECK 101")
        traces.size() == 4
        traces.every { !it.symbolicContextLoss }
        traces.every { t -> names(t).every { it == "java/lang/String" } }
        traces.collect { it.inputs.size() } == [2, 1, 2, 99]

        and: "element i is the input <base + i>, null elements included in the count"
        def (first, second) = inputNames(traces[0])
        def base = first.substring(first.lastIndexOf('_') + 1) as long
        second == "java/lang/String_${base + 1}".toString()
        inputNames(traces[1]) == [second]
        inputNames(traces[2]) == [first, second]

        and: "one String object at two indices: each element has its own input"
        symbolicConstraints(traces[2]).find { it.contains("str.prefixof") }.contains(first + " ")
        !symbolicConstraints(traces[2]).find { it.contains("str.prefixof") }.contains(second)
        symbolicConstraints(traces[2]).find { it.contains("evil") }.contains(second)

        and: "elements beyond the cap stay concrete"
        traces[3].unliftedParameters == ['#1 [Ljava/lang/String; from element 99']
        !traces[0].unliftedParameters

        when: "the elements take the explorer's values"
        def solved = run("paramtypes.StrArray", "paramtypes/StrArray:check.*", "paramtypes",
                ["-Dswat.assignment.${first}=xy".toString(), "-Dswat.assignment.${second}=evil".toString()])

        then:
        solved.contains("X0")
        solved.contains("HIT")
    }

    def "a constructor as the window loads, is tracked through its superclass's constructor, and ends on an exception before it"() {
        when:
        def out = run("paramtypes.Ctor", "paramtypes/Ctor:<init>.*", "paramtypes")
        def traces = parseTraces(out)

        then: "the class passes the verifier: the window's handler does not span the super call"
        !out.contains("VerifyError")
        !out.contains("Cannot convert PlaceHolder")
        out.contains("CHECK ctor 5 ba 5")
        out.contains("CHECK npe")
        traces.size() == 2
        traces.every { !it.symbolicContextLoss && !it.internalError }

        and: "the branches in the superclass's constructor and after the super call are over the inputs"
        names(traces[0]) == ["java/lang/String", "I"]
        def (s, n) = inputNames(traces[0])
        symbolicConstraints(traces[0]).count { it.contains(n) } == 2
        symbolicConstraints(traces[0]).any { it.contains(s) && it.contains("str.prefixof") }

        and: "the window that throws before the super call still sends its trace"
        traces[1].violation?.throwable == "java.lang.NullPointerException"
    }

    private void compile(String dir, String release) {
        def sources = Files.walk(TARGETS.resolve(dir)).filter { it.toString().endsWith(".java") }
                .collect { it.toString() }
        def args = ["-source", release, "-target", release, "-g", "-nowarn", "-d", classes.toString()] + sources
        def err = new ByteArrayOutputStream()
        int rc = ToolProvider.getSystemJavaCompiler().run(null, null, err, args as String[])
        assert rc == 0: "javac failed: ${err}"
    }

    private String run(String mainClass, String pattern, String pkg, List<String> props = []) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def cmd = [java,
                   "-javaagent:${AGENT_JAR}".toString(),
                   "-Djava.library.path=${NATIVE_LIBS}".toString(),
                   "-Dconfig.path=/nonexistent/swat.cfg",
                   "-Dinstrumentation.transformer=PARAMETER",
                   "-Dinstrumentation.includePackages=${pkg}".toString(),
                   "-Dinstrumentation.parameter.symbolicPattern=${pattern}".toString(),
                   "-Dsolver.mode=PRINT",
                   "-DexitOnError=false",
                   "-DlogShadowStateToConsole=false"] + props +
                  ["-cp", classes.toString(), "-ea", mainClass]
        def proc = new ProcessBuilder(cmd).directory(classes.toFile()).redirectErrorStream(true).start()
        def out = proc.inputStream.text
        assert proc.waitFor(5, TimeUnit.MINUTES): "target did not finish:\n${out}"
        assert proc.exitValue() == 0: "target failed:\n${out}"
        return out
    }

    /** Every TraceDTO: a pretty-printed JSON object whose braces are at column 0, one per window. */
    private static List<Map> parseTraces(String out) {
        def traces = []
        int from = 0
        while (true) {
            int start = out.indexOf("\n{\n", from)
            if (start < 0) break
            int end = out.indexOf("\n}\n", start)
            assert end > start: "unterminated trace JSON in output:\n${out}"
            Map trace = new ObjectMapper().readValue(out.substring(start + 1, end + 2), Map)
            // With exitOnError=false an internal error stops tracking quietly: it must not hide here
            assert !trace.internalError: "SWAT stopped tracking: ${trace.abortReason}\n${out}"
            traces << trace
            from = end + 2
        }
        assert !traces.isEmpty(): "no trace JSON in output:\n${out}"
        return traces
    }

    /** The type prefixes of the trace's inputs, in order (I, java/lang/String, ...). */
    private static List<String> names(Map trace) {
        return trace.inputs*.name.collect { String n -> n.substring(0, n.lastIndexOf('_')) }
    }

    /** The full input names of the trace, in order. */
    private static List<String> inputNames(Map trace) {
        return trace.inputs*.name as List<String>
    }

    /** The constraints of the trace's symbolic branches. */
    private static List<String> symbolicConstraints(Map trace) {
        return trace.trace.findAll { it.type == "Branch" && it.constraint && it.constraint != "(assert true)" }
                *.constraint as List<String>
    }
}
