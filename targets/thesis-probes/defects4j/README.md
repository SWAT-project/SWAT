# SWAT on Defects4J: deployability, exploration styles, SA

The question: does SWAT deploy on Defects4J bugs, what kind of exploration can run there, and where
can the static pre-analysis (SA) help now or later? The probe ran on 2026-11-24 on dev b59eae8 with
niklas/dev of that day merged, and cfg-extraction v0.3.1, over one bug from each of the 17 projects
of Defects4J v3.0.1. It is a feasibility probe with one or two runs per configuration, not an
evaluation. **(inferred)** marks conclusions that were not measured; section 8 lists what was not
verified.

## Short answer

- **SWAT deploys on Defects4J.** Without the agent, all 17 trigger tests reproduce on JDK 17 as on
  JDK 11 (two with a JVM or classpath workaround). With the agent instrumenting the project's
  packages, 15 of 17 keep their outcome (Closure and Jsoup halt on `MethodTooLargeException`); with
  symbolic tracking over the whole test, 14 of 17 (Mockito also hits a SWAT internal error). The
  agent adds about 1.6 s of start-up per JVM; the test methods run 3.7x slower when instrumented
  and 14x slower with tracking (medians; up to 218x).
- **The exploration style that works is unit-level, test-seeded exploration of the patched
  method.** The `PARAMETER` transformer makes its parameters symbolic, a seed driver (a small main
  or a passing JUnit test) calls it, the oracle is "the exception escapes the patched method", and
  every witness is replayed on the fixed version.
  - 10 of 17 patched methods yield symbolic branches. The other 7 have no liftable parameters
    (objects, `CharSequence`, none) or lose context at once (JDK `Map.get`, `java.awt.Color`, an
    uninstrumented dependency).
  - On the 4 bugs explored (Lang-51, Cli-32, JacksonCore-5, Gson-15) SWAT triggered every bug in
    2-26 runs (4-54 s). The fixed version failed on none of the witnesses. With a real JUnit test
    as the driver, Cli-32 was found in 5 runs (40 s).
  - SWAT needed fixes first (section 7): PARAMETER mode did not inject solved inputs, and
    TargetDriver had bitrotted. Before the string escaping fix, one exploration ended with a false
    SAFE.
- **SA builds graphs and prunes, but costs more than it saves on these bugs.** The extractor builds
  a graph with the patched method as entry for 16 of 17 bugs (10-527 s, 7 to 24 765 nodes), but
  picks the entry by name: the wrong overload for 3 (4 with the JacksonDatabind rerun). SA cut the
  runs (JacksonCore-5 6 → 2, Cli-32 6 → 2 with `--sa-rank-distance`), but extraction (16-36 s) took
  longer than the whole search without SA (4-40 s). Runtime-exception targets are meaningful;
  valid-assert targets are noise, because with JUnit on the classpath callbacks "reach an assert".
  What would make SA pay (judgment): a "changed lines" target kind with `--sa-rank-distance`, the
  entry chosen by descriptor, test frameworks treated as library code, the graph cached per bug.

## 1. Setup

- **Defects4J v3.0.1**, the maintained release, which covers all 17 projects (v2.0.1 with Java 8
  was not tried), with Temurin JDK 11.0.33, Perl modules from cpanminus (`Perl::Critic` skipped)
  and Subversion from conda-forge (Chart is an svn repository).
- **SWAT:** the probe tree with the fixes of section 7, runtime JDK 17.0.16, Z3 5.3.1 (the sv-comp
  venv), cfg-extraction v0.3.1. The deployability sweep ran the agent before the fixes, which change
  only how PARAMETER injects solved values.
- **Bugs** (`bugs.txt`), one per project, preferring a trigger test that throws and a patched method
  with primitive or String parameters: Chart-24 `GrayPaintScale.getPaint(double)`, Cli-32
  `HelpFormatter.findWrapPos(String,int,int)`, Closure-73 `CodeGenerator.strEscape(String,char,...)`,
  Codec-9 `Base64.encodeBase64(byte[],boolean,boolean,int)`, Collections-22
  `ListOrderedMap.putAll(int,Map)`, Compress-27 `TarUtils.parseOctal(byte[],int,int)`, Csv-2
  `CSVRecord.get(String)`, Gson-15 `JsonWriter.value(double)`, JacksonCore-5
  `JsonPointer._parseIndex(String)`, JacksonDatabind-57 `ObjectReader.readValues(byte[],int,int)`,
  JacksonXml-3 `FromXmlParser.nextTextValue()`, Jsoup-34 `CharacterReader.nextIndexOf(CharSequence)`,
  JxPath-5 `NodePointer.compareNodePointers(NodePointer,int,NodePointer,int)`, Lang-51
  `BooleanUtils.toBoolean(String)`, Math-3 `MathArrays.linearCombination(double[],double[])`,
  Mockito-38 `ArgumentMatchingTool.toStringEquals(Matcher,Object)`, Time-7
  `DateTimeFormatter.parseInto(ReadWritableInstant,String,int)`.
- Single test methods ran through a small JUnit 4 runner (`runner/D4JRunner.java`).
- The machine was at a load average of 50-60 throughout, so all times are single runs under load.

## 2. Deployability matrix

Modes:

- **(a)** No agent, JDK 17: buggy / fixed outcome of the trigger tests. JDK 11 gave the same
  outcomes for all 17.
- **(b0)** Agent with `instrumentation.transformer=PARAMETER` and a pattern that matches nothing:
  every class of the project's packages (tests included) is instrumented, but no symbolic execution
  starts. `solver.mode=NONE`, `exitOnError=true`, `-ea`; "no -ea" is the same without `-ea`.
  `transformer=NONE` does not do this: it disables the agent entirely ("No instrumentation
  selected!").
- **(b1)** PARAMETER on the trigger test methods: tracking over the whole test, no symbolic inputs,
  `solver.mode=PRINT`.
- **(c)** PARAMETER on the patched method, `PRINT`, `exitOnError=false`.

"x" columns: slowdown against (a), as JVM wall time / the test method's own JUnit time. "ok": the
outcome is the same as in (a). "sym br": branches whose constraint has a symbol (in brackets, the
maximum per trace). "cb": branches the executor flags as callback.

| bug | (a) buggy / fixed | (b0) buggy / fixed | (b0) no -ea | b0 x (wall / test) | (b1) whole test | b1 test x | b1 branches (cb) | (c) outcome | (c) traces | (c) sym br (max) | (c) inputs | (c) ctx / prec loss | (c) context lost in |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Chart-24 | FAIL(IAE) / PASS | ok / ok | ok | 6.8 / 1.4 | ok | 6.6 | 1 (0) | ok | 3 | 0 | 3 Double | 3 / 0 | `java.awt.Color.<init>` |
| Cli-32 | FAIL(SIOOBE), FAIL(AFE) / PASS, PASS | ok / ok | ok | 7.4 / 2.2 | ok | 9.7 | 99 (0) | ok | 4 | 121 (72) | 12 Integer, String | 0 / 0 | - |
| Closure-73 | FAIL(ComparisonFailure) / PASS | **MTL halt** / **MTL halt** | **MTL halt** | - | **MTL halt** | - | - | ok (class left uninstrumented) | 3 | 46 (18) | 15 Character, String | 0 / 0 | - |
| Codec-9 | FAIL(IAE) / PASS | ok / ok | ok | 9.8 / 3.5 | ok | 218 | 340 (2) | ok | 2 | 18 (14) | 19 Boolean, Integer, byte[] | 1 / 0 | `IllegalArgumentException.<init>` |
| Collections-22 | FAIL(IOOBE) / PASS | ok / ok | ok | 9.9 / 5.2 | ok | 11.5 | 10 (0) | ok | 1 | 2 (2) | 1 Integer | 1 / 0 | `List.add(int,Object)` |
| Compress-27 | FAIL(IAE) / PASS | ok / ok | ok | 9.5 / 3.7 | ok | 25.6 | 489 (0) | ok | 6 | 200 (60) | 24 Integer, byte[] | 1 / 0 | `String.<init>(byte[],int,int)`, `IAE.<init>` |
| Csv-2 | FAIL(Exception: expected IAE) / PASS | ok / ok | ok | 5.8 / 1.2 | ok | 6.4 | 3 (0) | ok | 1 | 0 | 1 String | 1 / 0 | `Map.get` (symbolic key) |
| Gson-15 | FAIL(IAE) / PASS | ok / ok | ok | 8.4 / 2.5 | ok | 15.7 | 160 (0) | ok | 1 | 1 (1) | 1 Double | 1 / 0 | `StringBuilder.append(double)` (exception message) |
| JacksonCore-5 | FAIL(NFE) / PASS | ok / ok | ok | 9.4 / 2.8 | ok | 12.7 | 30 (0) | ok | 1 | 21 (21) | 1 String | 0 / 0 | - |
| JacksonDatabind-57 | FAIL(CharConversionException) / PASS | ok / ok | ok | 14.8 / 14.7 | ok | 19.1 | 3126 (543) | ok | 17 | 0 | 23 Integer, String, byte[] | 15 / 0 | `JsonFactory.createParser` (jackson-core not instrumented) |
| JacksonXml-3 | FAIL(ComparisonFailure) / PASS | ok / ok | ok | 8.4 / 4.0 | ok | 6.5 | 43 (10) | ok | 1 | 0 | 0 (no parameters) | 0 / 0 | - |
| Jsoup-34 | FAIL(AIOOBE) ×2 / PASS ×2 | **MTL halt** after test 1 / same | **MTL halt** | 8.4 / 0.8 | **MTL halt** | 5.2 | 28 (0) | ok | 2 | 0 | 0 (`CharSequence`) | 0 / 0 | - |
| JxPath-5 | FAIL(JXPathException) / PASS | ok / ok | ok | 13.6 / 9.7 | ok | 40.4 | 3466 (344) | **no result: SWAT assertion** | 1 | 0 | 2 Boolean, Integer | 0 / 0 | - |
| Lang-51 | FAIL(SIOOBE) / PASS | ok / ok | ok | 14.5 / 5.1 | ok | 16.3 | 564 (228) | ok | 39 | 417 (18) | 38 String | 0 / 0 | - |
| Math-3 | FAIL(AIOOBE) / PASS | ok / ok | ok | 10.9 / 2.7 | ok | 6.8 | 16 (0) | ok | 1 | 9 (9) | 4 Integer, double[] | 0 / 0 | - |
| Mockito-38 | FAIL(NPE) ×2 / PASS ×2 | ok / ok | ok | 11.4 / 9.3 | **SWAT error, halt** after test 1 | 3.9 | 11 (0) | ok | 2 | 0 | 0 (`Matcher`, `Object`) | 2 / 0 | - |
| Time-7 | FAIL(IllegalFieldValueException) ×2 / PASS ×2 | ok / ok | ok | 13.1 / 8.8 | ok | 18.7 | 2359 (73) | ok | 2 | 98 (49) | 4 Integer, String | 2 / 2 | `IAE.<init>`, `IAE.getMessage` |

(MTL = `MethodTooLargeException`; IAE, IOOBE, SIOOBE, AIOOBE, NFE, NPE: the usual JDK exceptions;
AFE = `junit.framework.AssertionFailedError`.)

- **(a): 17 of 17 reproduce on JDK 17**, two with a workaround:
  - JxPath fails on JDK 11 and 17 alike with the exported classpath:
    `NoClassDefFoundError: org/w3c/dom/ls/DocumentLS`. xerces-2.4.0 ships classes in
    `org.w3c.dom.ls`, a package that the JDK module `java.xml` owns, so the application class
    loader cannot define them; `defects4j test` passes only because ant loads the tests through its
    own class loader **(inferred)**. Workaround: drop the xerces jars (`CP_DROP` in `sweep.py`).
  - Mockito: on JDK 17 the second trigger test fails on the *fixed* version with cglib's
    `InaccessibleObjectException`. Workaround: `--add-opens java.base/java.lang=ALL-UNNAMED`.
    (`defects4j compile` did not leave compiled tests for Mockito; `defects4j test` did.)
- **(b0): 15 of 17 keep their outcomes**, with and without `-ea`. The 2 failures are
  `MethodTooLargeException` (Closure: `com/google/javascript/jscomp/mozilla/rhino/Interpreter.interpretLoop`;
  Jsoup: `org/jsoup/parser/HtmlTreeBuilderState$7.process`). With `exitOnError=true` the agent
  halts the JVM (rc 255); with `exitOnError=false` (the (c) runs) the JVM loads the class
  uninstrumented, so the test runs correctly but that code is untracked. Instrumentation alone costs
  5.8-14.8x JVM wall time (median 9.8x) but only 0.9-3.7 s (median 1.6 s): agent start-up and
  instrumentation dominate these short tests. The test method runs 1.2-14.7x slower (median 3.7x).
- **(b1): 14 of 17.** Closure and Jsoup fail on MTL. Mockito fails with
  `SymbolicInstructionException ... UNPACK_INVOKE_PARAMETER --> Unpacking of ObjectArray requires an
  Array of Objects`, and SWAT halts after the first test. Test time 6.4-218x (median 14x; Codec-9
  took 14.8 s instead of 0.07 s). Traces have 1-3466 branches per test, all concrete.
- **(c): 16 of 17 keep the outcome.**
  - JxPath: object parameters of instrumented classes are lifted through
    `UtilInstrumented.liftClass`, which fails with `[SWAT Assertion]: Object cannot be null` on a
    null parameter; the test result is lost.
  - 10 of 17 have symbolic branches in the patched method (2-417). The other 7 have none: no
    liftable parameter (JacksonXml: none, Jsoup: `CharSequence`, Mockito: `Matcher`, `Object`);
    JxPath's 2 symbolic int parameters reach no branch; Chart-24's bug is inside
    `java.awt.Color(int,int,int)`; Csv-2's symbolic key goes into `Map.get` (context loss);
    JacksonDatabind-57's arguments go into jackson-core, which was not instrumented.
  - Context loss (9 of 17) comes from symbolic values reaching JDK code. Exception messages built
    from symbolic values (`IllegalArgumentException.<init>`, `StringBuilder.append(double)`) are
    the only source in 4 (Codec, Compress, Gson, Time), as in the
    [libraries probe](../libraries/README.md) (B2).

## 3. Exploration (test-seeded, PARAMETER and a TargetDriver subclass)

The driver (`scripts/d4j_explore.py`):

- A subclass of TargetDriver runs inside the explorer process. In each run the executor JVM runs
  the seed driver with the solved parameter values (`-Dswat.assignment.<type>_<uid>`). The patched
  method is the PARAMETER window, so a trace starts at its entry.
- Oracle: the target exception with the patched method among its top 6 frames, read from the
  driver's output. On a hit the same assignments are replayed on the fixed classpath (agent,
  `solver.mode=NONE`).
- SA: `--sa` runs `StaticPreAnalysis` with the patched method as `--sa-entry` (as HTTP mode does),
  under no-runtime-exception.
- Limits: 300 s, 150 runs, coverage search order.

Seed drivers (`seeds/<bug>/`) make one call with a benign value, like a passing unit test: Lang-51
`toBoolean("true")`, Cli-32 `findWrapPos("hello world", 8, 0)`, JacksonCore-5
`JsonPointer.compile("/1")`, Gson-15 `value(1.5)` on a lenient writer. None fails on the buggy
version.

| bug | driver | config | result | runs | time to hit | of which SA | walk (last) | witness | fixed version on the witness |
|---|---|---|---|---|---|---|---|---|---|
| Lang-51 | seed | no SA | **found** | 26 | 32.9 s | - | 81 br: 46 lost, 35 masked | `"TRU"` → SIOOBE | `false`, no exception |
| Lang-51 | seed | SA | found | 26 | 49.0 s | 30.5 s | 2 desyncs, walk lost (graph is `toBoolean(int)`, wrong overload) | `"TRU"` | no exception |
| Lang-51 | seed | SA + rank-distance | found | 26 | 54.1 s | 35.5 s | same | `"TRU"` | no exception |
| Cli-32 | seed | no SA | found | 6 | 16.2 s | - | 27 br: 23 lost, 4 masked | text `""`, width 1877302086, startPos 270181570 (int overflow → `charAt(-2147483640)`) | returns -2147483640, no exception |
| Cli-32 | seed | SA | found | 6 | 24.6 s | 19.6 s | 23 verified, 6 sides pruned, 4 masked | same | same |
| Cli-32 | seed | SA + rank-distance | found | **2** | 22.4 s | 20.1 s | 18 verified, 2 pruned | `" \uf6ff\uffff\uf77b"`, width 3, startPos 0 (no blank → `charAt(length)`: the Defects4J bug) | returns 3 |
| Cli-32 | **JUnit test** `testRenderWrappedTextMultiLine` (passes on buggy) | no SA | found | 5 | 39.6 s (one Z3 query 35 s) | - | 8 br lost | width -1, startPos 1 | no SIOOBE |
| Cli-32 | same | SA + rank-distance | found | 5 | 45.5 s | 6.2 s | 8 verified, 5 pruned | same | no SIOOBE |
| JacksonCore-5 | seed | no SA | found | 6 | 13.4 s | - | 16 br: 14 lost, 2 masked | `"4\ufffe"` → NFE (the skipped char is not a digit) | -1 |
| JacksonCore-5 | seed | SA | found | **2** | 23.3 s | 21.5 s | 13 verified, 5 pruned | `"6\ufffe"` | -1 |
| JacksonCore-5 | seed | SA + rank-distance | found | 2 | 24.5 s | 22.7 s | same | `"4\ufffe"` | -1 |
| Gson-15 | seed | no SA | found | 2 | 5.7 s | - | 8 br lost | NaN → IAE in lenient mode | writes `[NaN]` |
| Gson-15 | seed | SA | found | 2 | 32.8 s | 31.4 s | 1 desync, walk lost | NaN | `[NaN]` |
| Gson-15 | seed | SA + rank-distance | found | 2 | 30.3 s | 28.7 s | 8 verified | NaN | `[NaN]` |

- **Every bug was triggered**, with the exception escaping the patched method, and every witness was
  replayed on the fixed version: 0 false hits. Two witnesses are real behaviour differences but not
  the canonical bug input: Cli-32's int-overflow input (the buggy loop calls `charAt` on a negative
  index) and width -1 with the JUnit driver.
- **Runs are cheap:** 0.7-2.6 s per JVM run (agent start dominates). The solver took under 2 s in
  total, except one 35 s string query.
- **A JUnit test works as the driver.** The runner is not instrumented, so the trace starts at
  `findWrapPos`, and each of the test's calls is a path of the same method. 1 of the 5 runs failed
  on the test's own `ComparisonFailure`: mutated inputs break the test's assertions, so only the
  exception-escape oracle is usable. The trigger test itself fails in run 1 by construction.
- **SA:** fewer runs where the graph is right, but every SA exploration was slower in total:
  extraction took 16-36 s (6 s in the JUnit-driver run), the whole search without SA 4-40 s. Where
  the graph is for the wrong overload (Lang-51), the walk desyncs and is lost: sound, but useless.
  Gson-15's walk desynced once in 3 of its 4 SA runs (plain SA in both rounds, SA + rank-distance
  in the first); not analysed.
- **False SAFE in the first round, a driver bug** (Lang-51, no SA): the solver produced a string
  with a lone surrogate (`"\udffa\ufffe\ufffe"`, the length-3 path the bug needs);
  `subprocess` could not encode it on the command line ("surrogates not allowed"); the run counted
  as CRASH and the solution was dropped; the search ran out of branches after 40 runs, and
  TargetDriver's verdict defaulted to SAFE. With strings escaped as in SV-COMP mode (section 7),
  the same exploration finds `"TRU"` in 26 runs. The other three bugs needed the same number of
  runs in both rounds (run-to-run variance looks small, from 2 samples each).

## 4. SA assessment

The extractor (v0.3.1 fat jar) ran with the patched method as entry, `inter`, the full Defects4J
test classpath, `-Xmx8g`, 4 in parallel on 8 cores (`scripts/sa_sweep.py`, `results/sa.json`):

| bug | rc | s | nodes | methods | right overload | assert pts | RTE pts | raise sites (proved safe) | callbacks → assert | incomplete nodes |
|---|---|---|---|---|---|---|---|---|---|---|
| Chart-24 | 0 | 82.5 | 19 | 1 | yes | 1 | 1 | 8 (7) | 510 | 0 |
| Cli-32 | 0 | 15.7 | 43 | 1 | yes | 0 | 7 | 7 (0) | 27 | 0 |
| Closure-73 | 0 | 396.1 | 147 | 3 | yes | 25 | 28 | 50 (24) | 2153 | 5 |
| Codec-9 | 0 | 24.3 | 532 | 15 | yes (by luck) | 24 | 83 | 229 (158) | 106 | 0 |
| Collections-22 | 0 | 68.5 | 58 | 4 | yes (by luck) | 16 | 17 | 26 (9) | 947 | 16 |
| Compress-27 | 0 | 10.1 | 86 | 2 | yes | 18 | 28 | 30 (4) | 188 | 0 |
| Csv-2 | 0 | 22.7 | 9 | 1 | **no** (`get(int)`) | 0 | 2 | 2 (1) | 1559 | 0 |
| Gson-15 | 0 | 16.0 | 172 | 8 | yes (by luck) | 20 | 35 | 71 (43) | 112 | 1 |
| JacksonCore-5 | 0 | 9.8 | 100 | 3 | yes | 0 | 16 | 19 (3) | 46 | 0 |
| JacksonDatabind-57 | **1** | 30.5 | - | - | - | - | - | - | - | - |
| JacksonXml-3 | 0 | 526.7 | 24765 | 1085 | yes | 1868 | 3921 | 10246 (6628) | 208 | 122 |
| Jsoup-34 | 0 | 45.3 | 44 | 1 | yes (by luck) | 3 | 7 | 14 (8) | 495 | 3 |
| JxPath-5 | 0 | 371.7 | 12114 | 719 | yes | 1392 | 2382 | 4337 (2107) | 897 | 199 |
| Lang-51 | 0 | 18.2 | 7 | 1 | **no** (`toBoolean(int)`) | 0 | 0 | 0 | 287 | 0 |
| Math-3 | 0 | 38.1 | 113 | 1 | **no** (8-double overload) | 0 | 0 | 1 (1) | 151 | 0 |
| Mockito-38 | 0 | 107.5 | 1274 | 123 | yes | 174 | 326 | 528 (210) | 230 | 21 |
| Time-7 | 0 | 32.3 | 17614 | 1444 | yes | 1158 | 2764 | 5700 (3159) | 115 | 26 |

- **A graph for 16 of 17.** JacksonDatabind-57 fails with "Failed to convert
  `<org.codehaus.groovy.tools.shell.RelaxedParser: ... parse(java.util.List)>`" in
  `PseudoExceptions.forProgram`, a whole-program pass. Its exported test classpath has 161 entries:
  every jar of the project's lib directory, including several versions of jackson-core and a groovy
  jar. On a reduced classpath (`target/classes` plus the jackson-core and jackson-annotations jars,
  still in all their versions) the extraction succeeded after 302 s at 5.5 GB peak RSS, with
  41 761 nodes and 2308 methods, but for the wrong overload (`readValues(InputStream)`), so that
  graph was never used.
- **Cost does not follow the graph size.** Most self-contained utility methods took 10-25 s, but
  Chart-24 took 83 s for 19 nodes and Closure-73 396 s for 3 methods, presumably whole-classpath
  passes over large jars **(inferred)**. Of the large graphs, JacksonXml (1085 methods) took 527 s
  and JxPath (719) 372 s, Time (1444) 32 s. Inside the explorations, 12 at once, the graphs took
  16-36 s.
- **Wrong overload for 3 of 17** (4 with the JacksonDatabind rerun): `Main.extractCFGs` takes the
  first method with the entry's name (`findFirst`), and `StaticPreAnalysis.entry` documents "must
  not be overloaded". 8 of the 17 patched methods are overloaded (counted with `javap`); 4 came out
  right by chance.
- **Targets:** runtime-exception targets are meaningful for small entries (the 7 `charAt` sites of
  `findWrapPos`, the 16 sites under `_parseIndex`). Assertion points come only from the callback
  rule: with JUnit, hamcrest and the test classes on the classpath as application code,
  `callbacksReachingAssert` lists 27-2153 methods (`junit.framework.TestSuite.toString`,
  `ComparisonFailure.getMessage`, ...), because `AssertionFailedError` extends `AssertionError`, so
  under valid-assert library calls become targets (0-1868 per graph). Patched lines are no target
  kind today; the user-fact `@Target` and an inserted `assert false` were not tried.
- **Effect in exploration** (section 3): where the graph was right, 100 % verified pairings, 2-6
  pruned sides, fewer runs and 0-1 desyncs. Relevance sliced 1 of 15 branches (Cli-32). The net
  effect is nil: the methods are small enough that the search needs at most 26 runs without SA.
- **What a future SA version would need** (judgment):
  1. **Entry by name and descriptor** (`--sa-entry pkg.Class#name(desc)`): small, in cfg-extraction
     `Main` and the explorer.
  2. **A "changed lines" target kind:** the graph nodes whose `lineNumber` falls in the hunks of
     Defects4J's `src.patch`, ranked with `--sa-rank-distance`. Medium (nodes already carry line
     numbers), and the most direct use of SA for patch-directed search: reach the changed code
     first, then check the oracle. Under the exception oracle, `runtimeExceptionPointIds` filtered
     to the patched method's lines already approximates it.
  3. **Test frameworks as library code:** JUnit, hamcrest, Mockito (when not under test) and the
     test classes, or kept off the SA classpath, with a JDK `nocallback` list. Small.
  4. **Analyse only what the entry reaches, cache the graph per bug version, and survive
     unconvertible library methods** (an incomplete node instead of an abort). Medium. The graph
     does not depend on the inputs, so caching removes its 10-500 s from every configuration.
  5. **Not needed: JUnit or reflection entry points.** The trace starts at the PARAMETER method, so
     its graph is the right one, as with HTTP mode's `--sa-entry`.
  6. **Later: interface dispatch on library types** (`CharSequence`, `Map`) and object-typed
     entries, once the executor can make such parameters symbolic (D1).

## 5. Blockers, ranked by projects hit (of 17)

| # | blocker | projects hit | evidence | SWAT change that removes it | size |
|---|---|---|---|---|---|
| D1 | **Patched method has no liftable symbolic input:** PARAMETER lifts primitives, boxed types, String, primitive arrays and List only; objects of instrumented classes go through `liftClass` (fields), `CharSequence` is not lifted, a method without parameters gets none | 7 without any symbolic branch (Chart, Csv, JacksonDatabind, JacksonXml, Jsoup, JxPath, Mockito) | (c) column | (a) lift `CharSequence` / `Object` arguments that are Strings at run time (small); (b) symbolic receiver fields, `this` of the patched method (medium: `liftClass` exists for parameters); (c) object-graph inputs with lazy initialisation (large, research) | small-large |
| D2 | **Context loss at JDK boundaries on the bug path** | 9 | exception messages built from symbolic values (Codec, Compress, Gson, Time: the only cause in 4); `Map.get` with a symbolic key (Csv), `List.add(int,…)` with a symbolic index (Collections), `java.awt.Color.<init>` (Chart), uninstrumented jackson-core (JacksonDatabind), Mockito | a shadow message field for exception constructors (small, also libraries probe B2); models for `Map.get`/`List.add`; dependent project libraries in `includePackages` (configuration) | small-medium |
| D3 | **SA entry chosen by name only** | 4 wrong (Lang, Math, Csv, JacksonDatabind on its rerun), 8 overloaded in all | section 4 | entry by descriptor | small |
| D4 | **SA extraction cost** | 5 over 80 s (Chart 83, Mockito 108, JxPath 372, Closure 396, JacksonXml 527) | section 4 | analyse reachable classes only, keep test libraries off the classpath, cache per bug | medium |
| D5 | **`MethodTooLargeException` halts the agent** (`exitOnError=true`) | 2 (Closure, Jsoup) | b0/b1 rc 255 | leave the method (or class) uninstrumented and mask its branches; the JVM already does that with `exitOnError=false`, silently. Also seen in the Spring and libraries probes | small-medium |
| D6 | **SWAT internal errors on object-heavy code** | 2 (Mockito b1: `UNPACK_INVOKE_PARAMETER` on an `Object[]`, varargs presumably; JxPath c: `liftClass` on a null object parameter) | section 2 | handle null in `liftClass` (small); fix the object-array unpacking (small-medium, not analysed) | small |
| D7 | **JDK 17 runtime vs old projects** (the agent requires 17) | 2 (Mockito: cglib needs `--add-opens`; JxPath: xerces classes in a JDK module package, a JDK 9+ issue outside ant) | section 2 | none in SWAT: per-project JVM flags and classpath filters in the harness | small (harness) |
| D8 | **Callback rule with JUnit on the classpath** | all 16 graphs (27-2153 callbacks reaching an assert) | section 4 | treat test frameworks as library code, a JDK `nocallback` list (as in libraries probe B4) | small |
| D9 | **Extractor aborts on one unconvertible library method** | 1 (JacksonDatabind) | section 4 | an incomplete node instead of an abort | small-medium |
| D10 | **TargetDriver/PARAMETER bitrot** | every exploration (4 of 4) | PARAMETER never injected solved values; port 8078 and `java` from PATH hard-coded; String assignments unescaped (→ the **false SAFE** of section 3); verdict defaulted to SAFE; CRASH/ERROR runs not retried; an `assert` on the endpoint count killed the driver thread; extractor timeout 5 s | fixed on this branch (section 7) except the retry of CRASH/ERROR runs; a proper test driver (oracle, fixed-version replay, stats) is about 1 day | small |

D1 and D2 decide which bugs are explorable at all. D3-D9 are cheap except D4. D10 had to be fixed
before any thesis evaluation of this mode.

## 6. Recommendations for the thesis

- **Exploration style: unit-level, patch-directed DSE** (the BugRedux/KATCH idea on Java): the
  PARAMETER transformer on the patched method; a passing test or a generated seed main as driver;
  as oracle an exception escaping the patched method, or a differential check against the fixed
  version (replay under the agent with `solver.mode=NONE`, as done here), not the test's own
  assertions; measured as "patched lines reached", "bug triggered", runs and time, with and without
  SA. This is the one style that worked end to end here (4 of 4 bugs); SV-COMP-style harnesses and
  whole-test tracking add cost without adding inputs.
- **Bug selection:** filter Defects4J by the patched method's signature (primitive, String or array
  parameters) and by context loss on the bug path. Here 10 of 17 projects' bugs had symbolic
  branches; 5 of 17 had no context loss at all (Cli, Closure, JacksonCore, Lang, Math), and 9 of 17
  qualify if an exception message is the only loss (adding Codec, Compress, Gson, Time).
  `scan_bugs.py` plus a PRINT sweep like `sweep.py c` does this filtering automatically, in about
  3 s per bug. Expect 50-150 usable bugs of the 835 **(inferred** from 10 of 17 projects having one
  in a hand-picked sample; not counted).
- **Make the search non-trivial:** the 4 bugs here fall in 2-26 runs, and SA cannot pay on them.
  Pick bugs whose trigger needs deep or specific paths in larger methods (e.g. Time-7: 98 symbolic
  branches; Compress-27: 200; Closure-73: 46), or seed from a test that reaches the method only
  through several calls. Then compare coverage order against `--sa-rank-distance` toward the
  patched lines.
- **Fix first, in this order:** D10, the driver (done on this branch); D3, the SA entry by
  descriptor; D5, the MTL fallback; D2, exception-message context loss; D1 (a) and (b),
  `CharSequence` and receiver fields; the "changed lines" target kind.

## 7. Fixes the probe needed

The SWAT fixes the probe needed are commits on this branch (see
[`../README.md`](../README.md#fixes-on-this-branch)):

- PARAMETER mode injects solved inputs; before, a solved value never reached a PARAMETER target.
- String and char assignments are escaped and parsed correctly (the lone surrogate of the false
  SAFE above).
- TargetDriver ends UNKNOWN unless the search was exhausted without context loss, precision loss or
  desync; it defaulted to SAFE.
- TargetDriver options: java path, explorer port, SA timeout, run timeout, limits, extra JVM
  options, target arguments, violation marker.
- The java-smt sort crash in `DTOBuilder.hasImpreciseSymbol` (found by the libraries and OWASP
  probes).

## 8. Not verified

- Patched-line targets (`@Target` or `assert false` with `--user-facts`) and `--sa-rank-distance`
  toward them: not tried.
- The differential oracle for wrong-value bugs (Closure-73, JacksonXml-3): not built. Only
  exception oracles were explored; the fixed-version replay served as validation only.
- Why the executor flags 228-268 of Lang-51's branches as `callback` (b1 and c), and why Gson-15's
  walk desynced in some SA runs and not in others.
- Whether the Cli-32 overflow witness counts as "the" Defects4J bug: it is a behaviour difference
  that only the buggy loop has.
- Run-to-run variation: each exploration ran at most twice (before and after the escaping fix).
  Sweep and timing numbers are single runs on a loaded machine.
- The cause of JxPath's xerces failure outside ant, and whether Defects4J's ant runner masks other
  JDK 9+ module issues.
- Defects4J v2.0.1 with Java 8 (the agent needs JDK 17 anyway), and bugs beyond one per project
  (the "50-150 usable bugs" figure is an extrapolation).

## Files

Checkouts, builds, run directories and logs (4.7 GB) are not included; the scripts recreate them.
The scripts are kept as they ran, with absolute paths replaced by variables at the top: `PROBE_DIR`
(the work directory; default: the directory above `scripts/`), `SWAT_DIR` (default: this
repository), `CFG_DIR` (default: `$SWAT_DIR/../cfg-extraction`), `D4J_HOME` (default:
`$PROBE_DIR/defects4j`), `JDK11_HOME`, `JAVA17`. The default of `SWAT_DIR` holds only when the
scripts run inside the repository: set it when running from the work directory. `d4j_explore.py`
subclasses TargetDriver as patched in the probe; it runs unchanged on this branch (checked on
JacksonCore-5, with and without `--sa`, on 2026-12-16).

| path | content |
|---|---|
| `bugs.txt` | the 17 bugs |
| `scripts/env.sh` | environment for Defects4J (its JDK 11, Perl modules, svn) |
| `scripts/scan_bugs.py` | trigger exception types and patch sizes of all 835 bugs (for the selection) |
| `scripts/checkout.sh` | checkout, compile and metadata export of both versions of a bug |
| `scripts/sweep.py`, `scripts/matrix.py` | the deployability modes of section 2 and the matrix |
| `scripts/sa_sweep.py` | the extractor per bug (section 4) |
| `scripts/mkspec.py`, `specs/Cli-32T-{b,f}.json.in` | exploration specs: the four seed drivers, and Cli-32 with its JUnit test as driver |
| `scripts/d4j_explore.py` | the exploration driver of section 3 |
| `runner/D4JRunner.java`, `seeds/<bug>/src/` | the JUnit runner and the four seed drivers |
| `results/sweep.json` | one record per sweep run (`<mode>/<bug>-<b or f>`); `a17raw` is Mockito on JDK 17 without `--add-opens` |
| `results/sa.json` | one record per graph (section 4), with the entry chosen |
| `results/explore.json` | the stats of each exploration; `runs1/` is the first round, before the escaping fix |

To reproduce (prerequisites: JDK 17, Python 3, Perl with cpanminus, Subversion; SWAT built with
`./gradlew :symbolic-executor:copyJar` and the harness venv; cfg-extraction v0.3.1 with its jars
built; about 5 GB of disk):

1. Copy this directory to a work directory, set `PROBE_DIR` to it and `SWAT_DIR` to the SWAT
   checkout. Install Defects4J v3.0.1 into `$PROBE_DIR/defects4j` (its `init.sh`), Temurin JDK 11
   into `$PROBE_DIR/jdk11`, the Perl modules into `$PROBE_DIR/perl5` and `svn` into
   `$PROBE_DIR/bin`, then `source scripts/env.sh`.
2. `while IFS=: read p id; do scripts/checkout.sh $p $id; done < bugs.txt`
3. Compile with `javac --release 8` the runner (against
   `$D4J_HOME/framework/projects/lib/junit-4.12-hamcrest-1.3.jar`, into `runner/`) and each seed
   (against `bugs/<bug>/b.cp.test.txt`, into `seeds/<bug>/classes`).
4. `python3 scripts/sweep.py <mode> <bug>...` for each mode, then `python3 scripts/matrix.py`;
   `python3 scripts/sa_sweep.py <bug>` per bug.
5. `python3 scripts/mkspec.py`, and `envsubst` for the two `specs/*.in` into `explore/specs/`. Then
   per bug and configuration, with the harness venv's python:
   `scripts/d4j_explore.py $PROBE_DIR/explore/specs/<bug>-b.json --port <port> --out $PROBE_DIR/explore/runs/<name> --time-limit 300`
   (plus `--sa`, or `--sa --sa-rank-distance`).
