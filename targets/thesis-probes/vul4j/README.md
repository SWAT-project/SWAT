# SWAT on Vul4J: deployability, exploration styles, SA

The question: does SWAT deploy on the Vul4J vulnerabilities, what kind of exploration can run there,
and where can the static pre-analysis (SA) help now or later? The probe ran on 2026-11-24 on dev
b59eae8 with niklas/dev of that day merged, and cfg-extraction v0.3.1, over all 79 Vul4J entries
with a proof-of-vulnerability (PoV) test (51 projects; Vul4J at commit bca934d1 of
github.com/tuhh-softsec/vul4j). It is a feasibility probe with one run per configuration, not an
evaluation. **(inferred)** marks conclusions that were not measured; section 8 lists what was not
verified.

## Short answer

- **SWAT runs the PoV tests under the agent, but proves nothing yet.** 78 of 79 entries build
  (JDK 7/8/11, Vul4J's commands) and 71 run with the probe's runners. Without the agent, on JDK 17,
  66 of 71 PoVs reproduce (fail on the vulnerable version, pass on the fixed one), 11 of them only
  with `--add-opens` and/or JAXB jars. Under the agent (project packages instrumented, the test
  method as symbolic window) the JVM finishes both versions for 67 of 69 and the outcome is
  unchanged for 59; it changes for 5 DoS PoVs whose `@Test(timeout=...)` fires because of the
  slowdown, and for 3 where a SWAT shadow-heap assertion is rethrown into the test. Median slowdown
  2.7x over 66 entries (quartiles 1.4x and 4.7x, range 0.5-1865x). PARAMETER on the method that
  takes the attacker input needs a `String`, primitive or array parameter: 31 of the 48 entries
  classified. It ran on 30: symbolic branches in 13, context loss in 22.
- **The exploration style that works is a small driver per vulnerability:** the PoV's call
  sequence, a benign seed from the PoV and a sink check as `assert`, explored by TargetDriver over a
  PARAMETER window on `drive(...)`. Of 6 vulnerabilities, 5 vulnerable versions were found from the
  benign seed in 2-19 runs (2-22 s; CAS 84-142 s); retrofit is blocked by Z3 timeouts. No fixed
  version was proven SAFE. ESAPI's was explored to the end in 15 runs and is UNKNOWN only because of
  context loss; the others are blocked by context loss in exactly the validation code the fixes add
  (regex, `split`, `Set.contains`), by Z3 string queries at the 60 s timeout and by unbounded string
  loops. The PoV test itself as driver, with its own assertion as oracle, gives false alarms (2 of 2
  fixed versions "violated").
- **SA directs the search, it does not prove.** Graphs build for the drivers in 5-17 s and for PoV
  test methods in 13-119 s (pdfbox about 440 s; 2 timeouts at 600 s), and the walk pairs with
  0 desyncs in 22 of 24 SA explorations. `--sa-rank-distance` toward the sink assert cut the runs
  to the violation from 19 to 2 (commons-io) and from 7 to 4 (plexus-utils), but was slower on CAS,
  whose nearest branches had the hardest queries. Pruning is small (0-173 sides) and changed no
  verdict. Later: sink call sites as a target kind, relief from the callback rule (it multiplies
  the targets 9-137x on these drivers), taint-aware relevance, loop summaries over strings,
  framework entry points. SA cannot fix what keeps fixed versions from SAFE (JDK models, Z3); those
  come first.

## 1. Setup

- **Building.** Not with Docker: Vul4J's README now builds the image locally, and that build runs
  `vul4j reproduce` over all 129 entries (hours). Instead, the `vul4j` tool checked out each entry
  (a branch of the Vul4J repository, fetched with `--depth 10`), and `scripts/build_one.py` ran the
  dataset's `compile_cmd` and `cmd_options` per version with Vul4J's Maven settings and Gradle init
  script. It keeps the failing module's `classes` and `test-classes` and resolves the test
  classpath (`maven-dependency-plugin build-classpath`, or an init script for Gradle; jars the
  build installed itself are copied, so the two versions do not overwrite each other).
- **JDKs for building:** Temurin 8u514 for compliance levels 7 and 8, Temurin 11 for level 11,
  Zulu 7 with Maven 3.3.9 only for the three Struts entries that need `apt`.
- **Build workarounds:** Vul4J's benchmark patches, which `vul4j checkout` skips silently in a fresh
  setup, applied by hand (12, 35, 67, 71, 72), and the Kotlin plugin version pinned for 76.
- **Running a PoV:** own runners instead of Maven surefire, on JDK 17.0.16.
  `runner/src/ProbeRunner.java` runs single JUnit 3/4 methods (parameterized ones by name prefix)
  with JUnit 4.13.2 first on the classpath; TestNG entries use `org.testng.TestNG -methods`, JUnit 5
  entries the console launcher of the project's platform version. The working directory is the
  failing module (tests read relative paths).
- **Modes** (`scripts/run_pov.py`):
  - **(a)** plain: no agent.
  - **(b)** agent with `cfg/probe.cfg` (`sv-comp.cfg` with `instrumentation.transformer=PARAMETER`,
    `solver.mode=PRINT`, `exitOnError=false`, loop summaries and loop-state matching off) and
    `instrumentation.includePackages` set to the project's packages (the longest prefix wins, so
    this beats the default excludes `org/apache`, `com/fasterxml`, `com/google`, which cover 27 of
    the 79 entries). The symbolic window is the PoV test method itself: it has no parameters, so
    nothing is symbolic, but everything the test runs in the project packages is instrumented and
    traced. No `-ea`; `bea` repeats the vulnerable run with `-ea:de.uzl.its...` (SWAT's own asserts
    only).
  - **(c)** PARAMETER on the method that receives the attacker-controlled input (picked from the
    patch and the PoV, `meta.json`), `PRINT`. Every call of that method is one window and one trace.
- Slowdown = test time with the agent / without. For JUnit 4 that is the time inside the runner
  (class loading and instrumentation count, JVM start does not), for TestNG and JUnit 5 the JVM's
  wall time. Up to 10 jobs ran at once, so timings are noisy (slowdowns below about 1.5x are within
  noise).

## 2. Deployability matrix

| step | count |
|---|---|
| built, both versions (JDK 7/8/11, Vul4J's commands) | 78 of 79 |
| PoV runnable with the probe's runners (test result in both versions) | 71 |
| (a) reproduces on JDK 17 (vulnerable F, fixed P) | 66 (55 as is, 11 with `--add-opens`/JAXB) |
| (a) does not reproduce on JDK 17 | 5 |
| (b) agent run on both versions | 69 |
| (b) JVM finishes with a test result, both versions | 67 |
| (b) outcome unchanged / changed / aborted | 59 / 8 / 2 |
| (c) PARAMETER run / symbolic branches / context loss | 30 / 13 / 22 |

- **Build and run:** batik (2) does not build (a SNAPSHOT dependency is gone). neo4j (62) and onos
  (63) built last (764 s and 676 s for the vulnerable version); neo4j was not run.
  6 built entries do not run: the test classpath was not reproduced for 2 Gradle entries (61, 72),
  2 OpenRefine entries (64, 65) and resteasy (66), and the dataset names the wrong module for 29.
- **(a):** the 11 workarounds are for PowerMock, XStream, Jenkins and CXF/Santuario/Camel; the 5
  that do not reproduce on JDK 17 use old Groovy, Mockito 1.x, the Jenkins test harness and a
  nested-class JUnit runner (blocker 3).
- **(b):** the 3 outcomes SWAT changed are `[VALUE FETCH] ... Addresses must match` on a field read,
  rethrown into the test (`exitOnError=false` does not isolate the target). 2 runs abort with
  "Unrecoverable exception" (`UNPACK_INVOKE_PARAMETER` on object arrays: 18, 78); Struts (27) looped
  on the same shadow-heap assertion (blocker 4). The slowdown is at least 10x for 12 entries and at
  least 100x for 4 (commons-compress twice, pdfbox, jsoup).
- **(c):** the 17 entries without a suitable method take XML/ZIP/PDF/image/YAML streams,
  servlet-request mocks or objects evaluated by OGNL/SpEL. Context loss comes from JDK regex (7),
  XML parsing behind `StringReader` (5), uninstrumented libraries (7), `URLEncoder`/`URLDecoder`
  (2) and others (blocker 2). 3 entries gave no trace because of PARAMETER bugs (11, 33, 42).

The full matrix, one row per entry, is in [`results/matrix.md`](results/matrix.md).

## 3. Exploration styles

### 3.1 What was tried

Test-seeded exploration with TargetDriver (`SymbolicExplorer.py -m annotation`, through
`scripts/explore.py`), one executor JVM per run, in HTTP mode with PARAMETER windows. Two driver
styles:

1. **A driver with a sink check (the style that works).** Per vulnerability a 20-40 line class
   (`drivers/legacy/` for 14, 17, 38, 42, 44, 76; see section 10.3) whose `main` calls `drive(<input>)`
   once with a benign seed taken from the PoV or its neighbours. `drive` calls the library the way
   the PoV does and ends with an oracle that encodes the vulnerability as a property, not as the
   PoV's expected value: it prints `SWAT-PROBE-VIOLATION` and throws an `AssertionError` (so that
   the extractor sees an assertion point). The symbolic window is `drive`, so each run has one
   window and one trace. Verdict: VIOLATION if the marker is printed; SAFE only if every symbolic
   branch was tried and the tree has no context loss, precision loss or SA desync; else UNKNOWN.
2. **The PoV test itself as the driver:** `ProbeRunner <PoV test>` as the main class, PARAMETER on
   the library method that receives the input, the PoV's own assertion as the oracle.

"An exception escapes" as the oracle is in effect what style 2 measures (a test that errors counts
as failed). The style-1 drivers catch only their own `AssertionError`, so there an escaping
exception ends the run as ERROR and the exploration as UNKNOWN.

Budget per exploration: 300 s (checked between runs; killed at 600 s wall), at most 300 runs, 120 s
per executor run, Z3's default 60 s per query. Configurations: no SA; SA (`--sa-file` with a graph
whose entry is `drive`); SA + `--sa-rank-distance`. Up to 12 explorations ran at the same time.

### 3.2 Results (style 1)

| ID | what / CWE | input, seed | oracle (sink check) | version | no SA | SA | SA + rank-distance |
|---|---|---|---|---|---|---|---|
| 17 | httpclient `URIBuilder` path glued to the host (HTTPCLIENT-1803) | `String path`, `"/path"` | `toString()` is `http://somehost` or starts with `http://somehost/` | vuln | **VIOLATION**, run 3, 2.3 s (input `"\uffff"`) | VIOLATION, run 3 | VIOLATION, run 3 |
| | | | | fixed | UNKNOWN, 102-106 runs in 300 s, not exhausted | UNKNOWN, 103 runs, 0 sides pruned | UNKNOWN, 100 runs |
| 14 | commons-io `FilenameUtils.getPrefixLength`, `//../foo` (CVE-2021-29425, CWE-20) | `String name`, `"//server/a/b.txt"` | UNC prefix whose host part is `.` or `..` | vuln | **VIOLATION**, run 19, 21.6 s | VIOLATION, run 19 | **VIOLATION, run 2, 2.1 s** |
| | | | | fixed | UNKNOWN, 27 runs in 350 s (5 queries hit the 60 s timeout) | UNKNOWN, 26 runs, 17 sides pruned | UNKNOWN, 108 runs, 173 sides pruned |
| 42 | plexus-utils `BourneShell` quoting (CVE-2017-1000487, CWE-78) | `String arg`, `"hello world"` | POSIX-sh tokenizer over the `-c` string finds `; & \| $ ...` outside quotes | vuln | **VIOLATION**, run 7, 14.5 s | VIOLATION, run 7, 127 sides pruned | **VIOLATION, run 4, 7.4 s** |
| | | | | fixed | UNKNOWN, 4 runs in 442 s (7 queries at 60 s) | UNKNOWN, 4 runs | UNKNOWN, 3 runs |
| 76 | retrofit `@Path` `..` (CVE-2018-1000850, CWE-22) | `String value`, `"ping"` | relative URL has a `.` or `..` segment | vuln | no verdict: killed at 600 s in run 3 (9 queries at 60 s) | same | same |
| | | | | fixed | same | same | same |
| 44 | ESAPI `PercentCodec` ignores immune chars (CVE-2013-5960 entry, CWE-310) | `char c`, `'a'` | an immune char comes back changed | vuln | **VIOLATION**, run 2, 9.8 s (`'%'`) | VIOLATION, run 2 | VIOLATION, run 2 |
| | | | | fixed | **exhausted** after 15 runs, 53 s; UNKNOWN only because of context loss | exhausted; context loss + SA desync | same |
| 38 | java-cas-client ticket not URL-encoded (CVE-2014-4172, CWE-74) | `String ticket`, `"ST-1-abc-cas01.example.org"` | query string has more than the 2 parameters | vuln | **VIOLATION**, run 3, 142 s (`"&"`; 2 queries at 60 s) | **VIOLATION, run 2, 84 s** | UNKNOWN: 1 run in 483 s (rank-distance picked slow queries first) |
| | | | | fixed | UNKNOWN, 4 runs in 325 s (Z3 timeouts; `URLEncoder` context loss) | UNKNOWN, 4 runs | UNKNOWN, 1 run in 490 s |

Every oracle was checked concretely first: the vulnerable version violates it with the PoV-like
input, the fixed one does not.

- **Vulnerable versions: 5 of 6 found from a benign seed**, in 2-19 runs (2-22 s; CAS 84-142 s
  because of 60 s Z3 queries). The driver's sink check gives the explorer a symbolic branch at the
  sink (the oracle is instrumented code), and the inputs are short strings or a char.
- **Fixed versions: no SAFE, 1 of 6 exhausted.** The reasons, each seen in the logs:
  - unbounded input loops (17: `normalizePath` counts leading `/`, one path per count; the explorer
    walks `/`, `//`, `///`, ... until the budget ends);
  - Z3 string queries at the 60 s timeout (14, 42, 76, 38: `indexOf`/`substring` on the symbolic
    path, `codePointAt` with `String.indexOf(int)` in retrofit's `canonicalizeForPath`, the quoting
    in plexus' `StringUtils.quoteAndEscape`); in retrofit this blocks even the vulnerable version;
  - context loss in the fix itself: the fixes of 14 (`Pattern.matcher`, `String.split` in
    `isValidHostName`) and 76 (`Pattern.matcher`) use JDK regex, which SWAT does not model, so these
    fixed versions cannot be SAFE even if the search ends. 44's fixed version is exhausted, but
    `HashSet.contains` (the `UNENCODED_SET` lookup) and `String.getBytes` lose context.
- **The fix is often where the context loss is.** In mode (c) the vulnerable `getPrefixLength`
  produced 183 traces with 2010 symbolic branches and no context loss, the fixed one 36 context
  losses (regex); 76 is the same (fixed: regex and okio `Buffer`). A SAFE proof of a fixed version
  needs models of exactly the validation primitives that security fixes use (regex, `split`,
  `Set.contains`, `getBytes`).

### 3.3 The PoV test as driver (style 2): false alarms

| ID | version | window | result |
|---|---|---|---|
| 17 | vuln | `URIBuilder.normalizePath` | VIOLATION in run 1: the PoV input itself fails the PoV (no exploration involved) |
| 17 | fixed | same | **false VIOLATION** in run 18, 41.7 s: the solver put an illegal char into the path, `java.net.URI` threw `URISyntaxException` in `URIBuilder.build()`, the test errored |
| 14 | fixed | `FilenameUtils.getPrefixLength` | **false VIOLATION** in run 6, 73 s: the input of one call changed to `"/"`, and `assertEquals(-1, ...)` still expects the value for the PoV's original input |

The PoV's assertion is no oracle for exploration: it is specific to the PoV's input (most PoVs are
`assertEquals` on one value, or "expect exception X" for one input), and any exception the changed
input provokes counts as a failure. What carries over from the PoV is the call sequence (how to
reach the vulnerable code) and a seed; the oracle has to be a property (a sink check). Also, with a
PoV test as driver one run has many windows (`testGetPrefixLength` calls the method 183 times, each
call a separate input `String_0`, `String_001`, ...), which the TargetDriver tree mixes.

### 3.4 Other styles, judged from the deployability data

- **PARAMETER on the vulnerable method inside the unmodified PoV run** (mode (c)) is cheap and gives
  symbolic branches in 13 of the 30 entries where it ran, but only where the attacker input arrives
  as a `String`, primitive or array parameter of a method whose execution covers the vulnerable
  code. 17 of the 48 entries classified have no such method, so they first need a harness that
  builds the stream or request from a symbolic string. And the PoV's input is malicious already, so
  exploring around it says little about reachability from benign inputs.
- **Whole-test windows** (mode (b)) trace up to 75 530 branches per test (entry 6) but have no
  symbolic input: a crash and regression check of the instrumentation, not exploration.
- **HTTP mode or a servlet entry:** not applicable; none of the 79 PoVs runs a server.

### 3.5 Entry 42 with SWAT's sink checks (after the probe)

`Drive42Sinks` (now `drivers/swatprobe/Drive42.java`, section 10.3) is the legacy Drive42 without
the hand-written tokenizer: it calls
`Commandline.execute()` (`PATH` pointing nowhere), and the oracle is SWAT's sink check
(`explore.py --sinks default`: TargetDriver's `--sinks default --prepare-classes`), which the
executor inserts before the `Runtime.exec` call inside plexus: a violation if `/bin/sh -c` would
run the canary `PWN` as a command. Run on 2026-12-20 on branch niklas/vul4j-action-items-2
(cfg-extraction fbb4d90) with `scripts/explore42sinks.sh`, 600 s each; SA is TargetDriver running
the extractor with `--sinks`:

| version | no SA | SA | SA + rank-distance |
|---|---|---|---|
| vuln | UNKNOWN, 36 runs, not exhausted (4 queries at 60 s) | UNKNOWN, 31 runs (6 at 60 s), 57 sides pruned | UNKNOWN, 62 runs (7 at 60 s), 151 sides pruned |
| fixed | UNKNOWN, exhausted after 1 run, 2 s: context loss, no graph | UNKNOWN, exhausted after 1 run, 14 s: context loss only | same |

- **The oracle is right:** with the PoV-like input `'a';PWN;'b'` as seed (`explore.py --seed`) the
  vulnerable version violates in run 1 (`SWAT sink violation: command at java/lang/Runtime.exec(...)
  in org.codehaus.plexus.util.cli.Commandline.execute line 636: /bin/echo 'a';PWN;'b'`), the fixed
  one does not.
- **Vulnerable: no longer found from the benign seed** (legacy Drive42: run 7, 4 with rank-distance). Also
  not in 900 s, nor with `--search-order dfs`, `generational` or `shallow` (SA + rank-distance,
  600 s, 23-246 runs). The hand-written check flagged any shell metacharacter outside quotes; the
  sink check needs the canary as a command word, so the argument must begin and end with `'` (then
  `quoteAndEscape` leaves it unquoted), close the quote and put `;PWN` after it. The solver gets
  close (`';PWN'`, `';; PWN'`, `'\0PWN'`: the canary still inside the quotes), but 497-556 s of the
  600 s go into Z3 string queries (89-97 checks, 4-7 at the 60 s timeout). With `--rlimit 25000000`
  no query reaches the timeout: 39 runs without SA (36 before), 115 with SA + rank-distance (62),
  still no violation.
- **Fixed: exhausted after one run.** The fix also changed `Commandline.execute()`: it passes
  `getCommandline()` (`/bin/echo` and the argument, no shell) to `Runtime.exec`, so the check sees
  no script and the run has no symbolic branch. The legacy Drive42 checked `getShellCommandline()[2]`, which
  the fixed version no longer executes (its 442 s went mostly into 7 Z3 queries at the timeout). Not
  SAFE only because `Vector.copyInto` (in `Commandline.getArguments`, not modelled) loses context;
  without SA also because no graph checked the calls through owners the sink list does not name.
  With a model of `copyInto` the SA runs would end SAFE **(inferred)**.

## 4. SA assessment

### 4.1 Building the graphs

**Driver as entry** (`<driver> drive inter`, classpath = the driver and the project classes the
executor instruments, without third-party jars): 12 of 12 built.

| ID | version | nodes | methods | assertion points (with `--no-callback-targets`, vuln) | callbacks reaching an assert | RTE points | incomplete | time, RSS |
|---|---|---|---|---|---|---|---|---|
| 14 | vuln / fixed | 115 / 283 | 3 / 7 | 9 / 24 (1) | 3 | 17 / 63 | no | 5.6 s, 3.1 GB |
| 17 | vuln / fixed | 387 / 394 | 25 | 68 / 72 (3) | 152 | 55 / 59 | yes | 17 s, 4.6-5.1 GB |
| 42 | vuln / fixed | 1030 / 920 | 62 / 59 | 137 / 99 (1) | 7 | 177 / 153 | no | 8-9 s, 3.5 GB |
| 76 | vuln / fixed | 191 / 204 | 6 | 38 / 45 (2) | 9 | 47 / 55 | no | 6 s, 3.0 GB |
| 44 | vuln / fixed | 112 / 117 | 6 | 20 / 21 (1) | 42 | 29 / 30 | no | 10-12 s, 3.3 GB |
| 38 | vuln / fixed | 191 / 190 | 15 | 42 / 42 (not run) | 1 | 42 / 42 | no | about 6 s (file times) |

With `--no-callback-targets` (unsound) the assertion points drop to 1-3 per driver: **the callback
rule multiplies the targets 9-137x**, because every library call counts as a target once any
application method that library code may call back (`toString`, `equals`, overrides) can reach an
assert. That makes nearly everything interesting and pruning weak.

**PoV test method as entry** (`<TestClass> <method> inter`, classpath = project classes and test
classes, `scripts/sa_tests.py`): 8 of 11 built.

| ID | entry | time | nodes | methods | assertion points | incomplete |
|---|---|---|---|---|---|---|
| 14 | `FilenameUtilsTestCase#testGetPrefixLength` | 12.6 s | 224 | 3 | 44 | no |
| 17 | `TestURIBuilder#testMalformedPath` | 55.6 s | 521 | 26 | 115 | no |
| 42 | `CommandlineTest#testGetShellCommandLineBash` | 36.0 s | 989 | 61 | 134 | no |
| 76 | `RequestFactoryTest#pathParametersAndPathTraversal` | 39.6 s | 3633 | 175 | 570 | yes |
| 36 | `IptcParserTest#testCVE_2018_8017` | 26.0 s | 15 | 1 | 6 | yes (the parser is reached through Tika's facade; the graph stops there) |
| 44 | `CodecImmunityTest#testImmuneEncode` | 27.9 s | 513 | 20 | 157 | yes |
| 59 | `XmlTreeBuilderTest#testDoesHandleEOFInTag` | 118.9 s | 11370 | 600 | 41 | yes |
| 20 | `TestPDDocument#testCVE_2018_11797` (pdfbox) | about 440 s (file times) | 12582 | 528 | 1970 | yes |
| 1 | `Issue1005#test_for_issue` (fastjson) | timeout at 600 s | - | - | - | - |
| 3 | camel | timeout at 600 s | - | - | - | - |
| 21 | santuario | not finished when the probe ended | - | - | - | - |

The PoV's assertions are calls into JUnit (library code), so with a test as entry they are not
targets; the assertion points of these graphs come from the callback rule and from
`AssertionError`s inside the project **(inferred**: they were not listed). Parameterized tests and
`@Before` methods are not part of a graph that starts at the test method.

### 4.2 The walk in TargetDriver

TargetDriver loads the graph (`--sa-file`) and walks it as the sv-comp driver does. On the drivers:

- **Pairing works:** verified 61 of 70 branches (14 vuln), 1435 of 1751 (42 vuln), 235 of 277 (76),
  67 of 199 (17; 132 masked), 45 of 2091 (44; 2046 masked). The masked branches are mostly static
  initialisers, which run inside the window because the classes load there: in one run of 17, 65
  of the 124 branches are in `URLEncodedUtils.<clinit>` (for 44 presumably ESAPI's initialisation,
  not checked). **0 desyncs in 22 of 24 SA explorations.**
- **One desync, in both SA runs of 44 fixed:** `[DFS] SA desync: trace
  org/owasp/esapi/codecs/Codec.containsCharacter(C[C)Z|153|if|0, graph ...PercentCodec.encodeCharacter(...)|108|if|1`.
  The fix calls `containsCharacter` unqualified in `PercentCodec`; it is a static of the superclass
  `Codec`, so javac emits `invokestatic PercentCodec.containsCharacter`. The extractor looked the
  method up in the named class only and left the call a library leaf; the executor traces its
  branch, while the graph goes on in `encodeCharacter` **(cause verified by reading ESAPI and
  javap, 2026-12-17)**. Sound here (the verdict stays UNKNOWN), but the same gap hides an assert
  behind such a call: a false SAFE (swat-benchmarks `sa-soundness/inherited-static`,
  `super-grandparent`, `super-default`, all SAFE with the extractor of `v0.3.4`). Fixed in
  cfg-extraction: static and special calls are resolved like the JVM (`ReceiverTypeResolver`).
- **Pruning is small:** 0-173 sides per walk, and it never changed a verdict. The walk lines in
  TargetDriver report no sliced branches. Relevance and slicing were active (checked in the code
  afterwards): TargetDriver loaded the graph with `SAGraph.load_json_graph(path)`, whose `slicing`
  defaults to true, so the relevance analysis ran on every graph with data-flow facts
  (cfg-extraction 0.2.0 or later), and `DFS.SLICING` defaults to true. The walk line prints its
  `sliced, merged, covered, poisoned` part only when one of them is non-zero
  (`DFS.describe_walk`), so no traced branch was irrelevant. How many branches of the graphs were
  irrelevant was not logged; TargetDriver now logs it (`Relevance:`) and takes `--no-sa-slicing`.
- **`--sa-rank-distance` helped on 2 of the 5 violations found and hurt on 1:** 14 vuln 19 → 2 runs
  (21.6 s → 2.1 s), 42 vuln 7 → 4 runs (14.5 s → 7.4 s); 17 and 44 unchanged (3 and 2 runs). On 38
  (CAS) it tried the branches nearest the assert first, whose queries were the slow ones (37-60 s
  each), and found nothing in 483 s, where plain SA found the violation in 2 runs (84 s). On 14
  fixed it ran 108 runs instead of 26-27 in the same budget, because it picked branches whose
  queries did not time out (1 query at 60 s instead of 5), but it still ended UNKNOWN.
- **Cost:** 5-17 s per driver graph, 13-119 s per test-entry graph (pdfbox about 440 s), against
  0.7-5 s per executor run.

### 4.3 Where SA helps now, and what a future version needs

Measured: SA (the graph and rank-distance) reaches an inserted sink assert from a benign seed in
fewer runs (2 of 5 cases, 2-10x fewer; slower in 1, where the nearest branches had the hardest
queries), costs a few seconds, and stays sound (0 desyncs except one extractor gap). It does not
bring the fixed versions closer to SAFE: what blocks them is context loss in the fix's validation
code, Z3 string timeouts and unbounded string loops, and the graph addresses none of these.

Judgment, in the order to build:

1. **Sink targets as a first-class kind**
   ([OWASP probe, section 5](../owasp/README.md#5-a-first-class-sink-target-feature)): a sink list
   (`Runtime.exec`/`ProcessBuilder`, `File`/`Paths.get`/`ZipEntry` names, XML parser factories,
   `ObjectInputStream.readObject` and XStream/SnakeYAML loads, OGNL/SpEL evaluation, JDBC, response
   writers) whose call sites become target points, with the executor-side oracle as a rewrite. The
   probe's hand-written sink checks are exactly this; with rank-distance it is directed DSE to the
   sink. Sinks are library calls, so this needs the call-site ids the extractor already records.
   Since then on this branch: `--sinks` (command, SQL and path sinks; section 3.5 for entry 42).
2. **Relief from the callback rule** through library facts (`nocallback` for JDK string, collection
   and I/O methods): the rule inflates the targets 9-137x on these drivers, and pruning and
   rank-distance depend on the target count.
3. **Taint-aware relevance:** for a sink target, only branches that decide whether the sink is
   reached or what flows into its argument matter; the percent-encoding loops (retrofit, okio
   `Buffer`), logging and statistics do not. Today `g:lib` (all library state is one location) and
   exceptional edges prevent exactly this ([OWASP probe](../owasp/README.md), blocker 6).
4. **String loop summaries** (a counting loop over a symbolic string's chars, like 17's leading-`/`
   loop), so that exploring a fixed version can end.
5. **Entry points beyond `main`:** test methods with `@Before` or parameterized runners, and the
   framework entries where the graph stops today (Tika's parser facade, Spring bean wiring in the
   cxf and uaa tests, JAX-RS `RuntimeDelegate`, OGNL/SpEL evaluation, Jenkins' `JenkinsRule`). Not
   needed for the driver style.
6. **Extractor = executor on application code:** passing only the instrumented packages to the
   extractor gave 0 desyncs here; that should be the default (OWASP probe, blocker 4). The
   inherited-static case above is fixed in cfg-extraction.

## 5. Blockers, ranked by how many vulnerabilities they hit

Counts are entries of the 79 (IDs in brackets); "size" is an estimate.

| # | blocker | hits | what removes it | size |
|---|---|---|---|---|
| 1 | **No symbolic entry point:** the attacker input is not a `String`/primitive/array parameter of a method that encloses the vulnerable code (streams, request mocks, OGNL/SpEL objects, files) | 17 of 48 classified (3, 5, 9, 10, 13, 18, 20, 21, 22, 26, 43, 45, 64, 68, 71, 75, 79); by CWE most XXE, deserialisation, zip-slip and DoS entries **(inferred for the 31 unclassified)** | per-vulnerability drivers that build the stream, archive or request from a symbolic string (generated from the PoV's call sequence); in SWAT, symbolic `byte[]`/`InputStream` sources | driver generator 1-2 weeks; stream sources 1-2 weeks |
| 2 | **Context loss in JDK and library code** on the input's path | 22 of 30 (c) runs (1, 8, 14, 23, 24, 25, 31, 32, 38, 41, 44, 46, 47, 59, 60, 63, 67, 70, 73, 76, 77, 78); in 3 of 5 explorations it alone rules out SAFE | models, in this order: regex (`Pattern.matcher`/`split`, 7 entries; no Z3-friendly model, at best a regex-to-SMT translation for simple patterns), `StringReader` into XML parsers (5: treat the parser as a sink instead of modelling it), `URLEncoder`/`URLDecoder` (2), `Set.contains` on `Character`, `getBytes`, `toLowerCase`/`toUpperCase`, `CharBuffer.wrap`; or instrument the libraries (commons-lang3, okio, owasp encoder, snakeyaml) | days each; regex weeks |
| 3 | **Old test stacks on JDK 17** | 16 of 71 runnable (11 fixed by `--add-opens`/JAXB: 3, 15, 21, 23, 24, 25, 52, 54, 56, 58, 78; 5 not: 22, 39, 40, 51, 57) | a standard `--add-opens` set and JAXB in the harness (now on this branch: `symbolic-explorer/driver/jdk17-compat.args` and TargetDriver's `--jdk17-compat`); for the rest, run the target on an older JDK, which needs the agent to run on JDK 8/11 (it needs 17 today) | hours (flags); agent on JDK 11: unknown |
| 4 | **SWAT instrumentation/interpreter errors** | 12 of 69 (b) entries: MethodTooLarge 4 (1, 14, 20, 44), JSR/RET 1 (50), shadow interpreter 7 (4, 11, 13, 18, 25, 54, 78), plus 27, where the same `VALUE FETCH` assertion looped and wrote 70 GB of error log in 20 min; they changed the outcome in 3 and aborted 3 | MethodTooLarge: leave the method uninstrumented and mask it ([libraries probe](../libraries/README.md), B6b); JSR/RET: inline subroutines (ASM `JSRInlinerAdapter`) before instrumenting; fix the shadow-heap mismatch on field reads (`[VALUE FETCH] Addresses must match`, 4 entries: a camel context, a fileupload inner class, `StringBuffer`, Jenkins' `XStream2`), `UNPACK_INVOKE_PARAMETER` with object arrays, `MULTIANEWARRAY [[F`; with `exitOnError=false`, stop tracking (context loss) instead of rethrowing into the target | 1 week for all |
| 5 | **Slowdown vs timeout oracles** | 6 DoS PoVs time out under the agent (6, 8, 13, 36, 53, 55; 5 change the outcome); slowdown at least 100x in 4 (5, 7, 20, 59) and at least 10x in 12 | for DoS/CWE-835, a loop-iteration or step budget inside the executor as the oracle instead of wall time; cut executor cost in static initialisers (libraries probe, B7) | days (oracle); medium (performance) |
| 6 | **Z3 string queries at the timeout** | 4 of 6 explorations (14 fixed, 42 fixed, 76 both, 38 both): `indexOf`/`substring`, `codePointAt` with `String.indexOf(int)`, quoting | `--solver-rlimit` in TargetDriver (exists in sv-comp mode), the Int2Bv lifting for these patterns, or a second solver (cvc5) for string queries | days (rlimit); weeks (solver) |
| 7 | **PARAMETER-mode bugs** | 7 entries: object-array parameters → `NoSuchMethodError liftValue(T[])` (1, 48, 49); `String[]` input not encodable in the trace (42); a parameter whose type is a project interface → SWAT adds a method to the interface, `ClassFormatError` (11, 33); nested windows (overloads matching the pattern) → spurious context loss in `FreshCopy.ofString` (1, 24, 67); plus the two fixed on this branch (no injection, char parsing) | lift only supported element types, skip interfaces in `liftClass`, treat a nested window as a call. **Fixed on this branch** (section 7); entries not re-run | 2-3 days |
| 8 | **Unbounded string loops** | 1 of 6 explorations (17 fixed: one path per number of leading `/`) | loop summaries over a string's chars (today: int counting loops only), or an input-length bound with a "bounded SAFE" verdict | 1-2 weeks |
| 9 | **The PoV's assertion as oracle** | 2 of 2 fixed versions gave false alarms | sink checks (a rewrite from a sink list, the OWASP probe's proposal) | 1-2 weeks |
| 10 | **Build and runner environment** | 7: not built 1 (2), test classpath not reproduced 6 (29, 61, 64, 65, 66, 72); 62 built late, not run | build with Vul4J's Docker image (it caches the SNAPSHOTs), run the PoV through the build tool with the agent in `argLine` | days |

Not a blocker here: `--add-opens` for the agent itself, class loading, `VerifyError` (none seen),
SWAT's own asserts (`-ea:de.uzl.its...` changed no outcome).

## 6. Recommendations for the thesis

**Vul4J as a thesis target:** good as a deployability and directed-search benchmark; not as a
"prove the fix" benchmark with today's SWAT.

- **It runs:** 66 of 71 runnable PoVs reproduce on JDK 17, and 59 of 67 keep their outcome under
  the agent with the project packages instrumented, at a median slowdown of 2.7x. That is a
  defensible "SWAT deploys on real projects" result, and the deployability matrix with its
  per-entry failure causes is thesis material itself.
- **The style that works is a driver with a sink check:** per vulnerability one `drive(...)` method
  with the PoV's call sequence, a benign seed and an oracle for the vulnerability class. It found 5
  of 6 from benign seeds (4 within 22 s, CAS in 84-142 s). A driver took 10-20 minutes to write
  (estimate); an LLM could draft them from the PoV and the patch (judgment), which fits the
  "LLM-generated harness" thread of the libraries probe.
- **SA's role is direction, not proof:** its measurable contribution on Vul4J is
  `--sa-rank-distance` toward the sink (2 of 5 found faster, 2-10x fewer runs, 1 slower).
  "SA-directed DSE reaches the vulnerable sink in fewer runs than undirected DSE" is testable here;
  "SA makes SWAT prove fixes" is not, until the JDK models exist.

Plan, in this order:

1. **Subset:** the about 25 entries with a string, char or primitive entry and an injection, path,
   encoding or validation CWE (from section 2: 14, 17, 25, 31, 32, 38, 42, 44, 48, 49, 50, 60, 66,
   67, 70, 73, 76, plus the Struts, Jenkins and Spring ones whose input is a string after a small
   adapter). Leave XXE, deserialisation, DoS and crypto entries for later (they need stream
   sources, parser-as-sink or step-budget oracles).
2. **Infrastructure (about 1 week):** the probe's fixes are on this branch (section 7); still open
   are `--solver-rlimit` in TargetDriver, MethodTooLarge and
   `exitOnError` isolation (blocker 4), and a standard `--add-opens`/JAXB set in the harness.
   All four are done since (section 9).
3. **Sink checks as a rewrite** (1-2 weeks), so that drivers only need the call sequence and the
   sink list gives the oracle; the same sink sites become SA targets. Done for command, SQL and path
   sinks (`--sinks`, `no-injection.prp`; section 9).
4. **Measure** per vulnerability: runs and time to the violation from a benign seed, without SA,
   with SA and with SA + rank-distance, on the vulnerable version; on the fixed version, UNKNOWN
   with its cause (context loss in X, solver, loop). Jazzer with the same drivers and sink checks
   is the obvious baseline.
5. **Only then** models for the validation primitives the fixes use (a regex subset, `split`,
   `Set.contains`, URL codecs), which turn fixed versions into SAFE candidates. ESAPI (44) shows
   that an exhausted fixed version is within reach once the context loss goes.

Not worth it now: running the PoVs through Maven or Gradle with the agent (the probe's runners were
faster to get right), the 5 PoVs that do not run on JDK 17, and SA graphs with test methods as
entry (slower, often incomplete, and the PoV assertions are no targets).

## 7. Fixes the probe needed

The SWAT fixes the probe needed are commits on this branch (see
[`../README.md`](../README.md#fixes-on-this-branch)):

- PARAMETER mode injects solved inputs. Before, a solved value never reached a PARAMETER target, so
  TargetDriver re-ran the same input until it reported "exhausted".
- String and char assignments are escaped and parsed correctly. Before, a solution with `\0`
  crashed the driver, non-ASCII chars depended on the JVM's argument decoding, and a char value
  became its first digit (`C_0=37` became `'3'`, so the ESAPI exploration could not find `'%'`).
- TargetDriver ends UNKNOWN unless the search was exhausted without context loss, precision loss or
  desync.
- TargetDriver options: java path, explorer port, SA timeout, run timeout (the old one was dead
  code), limits, extra JVM options, target arguments, violation marker (instead of "any
  `AssertionError` in stdout"). The probe passed them as `SWAT_*` environment variables.
- The java-smt sort crash in `DTOBuilder.hasImpreciseSymbol` (found by the libraries and OWASP
  probes): a constraint with a Z3 Char sort is marked imprecise instead of crashing the run.
- PARAMETER-mode bugs (blocker 7), after the probe runs: a window entered from a running window
  (overload, recursion) is a plain call and lifts nothing; `String[]` parameters are lifted element
  by element (concrete length); other arrays (`T[]`, boxed, multi-dimensional) stay concrete and
  are listed in the trace's `unliftedParameters`; interfaces get no lifting method; a null object
  is not lifted. `ParameterTypesAgentSpec` reproduces each case. A constructor can be the window
  (11's `MultipartStream.<init>`; the try/catch around the window no longer spans the code before
  `super(...)`). The entries were re-run on 2026-12-18 (section 9).

The deployability runs (section 2) used an agent with only the last fix; the explorations used all
of them.

## 8. Not verified

- Vul4J's own reproduction (`vul4j reproduce`, the Docker image) was not run; the builds
  re-implement its compile step with the dataset's commands. Entries that fail here may build in
  the image (batik's SNAPSHOT dependency is probably cached there).
- Sibling modules on Gradle classpaths (uaa, spring-framework, spring-security): the classpath
  was resolved once, on the fixed tree; the failing module's classes come from the per-version
  snapshot, other modules of the same project from the fixed tree.
- Repetition: one run per configuration (timings: section 1).
- Traced branches in mode (b) are a lower bound: branches in `@Before` methods, in library code
  and in callbacks from uninstrumented code are not traced.
- Which branches the walk masked in 44 (checked for one run of 17 only). (Whether relevance and
  slicing are active in TargetDriver: they are, see section 4.2. The cause of the 44 desync is
  verified, see section 4.)
- Why `JWTDecoder.decode` (48, 49) yielded a trace with a symbolic input but no branch and no
  context loss. Inferred from the code: the `String` parameter is lifted first, then the
  `Verifier...` parameter's `injectAssignment` throws `NoSuchMethodError` (blocker 7), so the body
  never runs. Consistent with the re-run after the fix (section 9: 2-3 symbolic branches each).
- Retrofit (76) with a solver timeout below 60 s or with `--solver-rlimit`: re-run, not found
  (section 9). The fixed versions of 14, 17 and 42 did not end in 900 s either (42 with SWAT's sink
  check ends in one run, section 3.5).
- The XXE, deserialisation and DoS entries were not explored (no driver or oracle written); that
  they need an XML or stream harness and a sink or termination oracle is judgment.
- The vulnerability behind each oracle was taken from the patches and PoVs, not from the advisories.
- neo4j (62) was built but not run; the fixed (b) run of 19 (pdfbox) and the `bea` run of 6 were
  killed at the end, so their columns are partial. The driver graphs of 38 and the test-entry
  graphs of 3, 20 and 21 were taken from the probe's files after its report was written; the
  times of 38 and 20 come from file times.

## 9. Follow-up: the action items on branch niklas/vul4j-action-items (2026-12-17 to 12-20)

The items of sections 4.3, 5 and 6 (steps 2 and 3) for the executor and driver, the extractor and
sinks, implemented on SWAT and cfg-extraction branches `niklas/vul4j-action-items` (from niklas/dev
09a1e02 and e37711d). Each commit message says what was wrong and how it was tested; the CLAUDE.md
files of both repos describe the behaviour.

| Item | What changed | Commits (SWAT / cfg-extraction) |
|---|---|---|
| Solver timeouts (blocker 6) | TargetDriver: `--solver-rlimit` with the sv-comp escalation, `--solver-timeout`, a query deadline at `--time-limit`; `--no-sa-slicing`, `--no-loop-state-matching` honoured; `Relevance:` logged | a43479c, 05eb375 |
| TargetDriver soundness | a run that misses the side its solution was solved for rules out SAFE (re-solved up to `--divergence-retries`); a graph whose entry has callers it does not show is open (`--sa-assert-oracle` for driver-style entries) | d450e53, 51041af, 758fd76 |
| JDK 17 set (blocker 3) | `--jdk17-compat`: `driver/jdk17-compat.args` and the JAXB jars | b33e00c |
| Internal errors (blocker 4) | with `exitOnError=false` an internal error stops tracking (context loss, `internalError`, `abortReason`) instead of reaching the target; rate-limited logging; a symbolic store into an untracked array is context loss | 65f0f56, b68d1c6 |
| Shadow interpreter (blocker 4) | references the shadow missed taken from the JVM with context loss; reflective arguments; `Method.invoke` result; negative and partial array dimensions; shadow heap per object; SWAT's own reflection re-enables tracking and `terminate` never drops a trace | 45591f0, 71dc683, 04d4e30, ae2aca0, 03436c8, 821e559, aa54904 |
| MethodTooLarge, JSR (blocker 4) | a too-large method runs untracked (context loss, also for an entry method); JSR/RET inlined before the rewrites; extractor keys through the JSR inliner | 6a278db, e022927, aa1ed63, 10474d5 / b282fac |
| PARAMETER mode (blocker 7) | nested windows, `String[]`, other arrays concrete, interfaces, null objects, constructors | 647592a, 1f034a8, 3aefc76, 5495e4c |
| Extractor = executor (4.3 item 6) | static and special calls resolved like the JVM (the 44 desync; also a false SAFE, `sa-soundness/inherited-static`); entry by `name(desc)`; the executor's instrumentation scope reaches the extractor (not under no-runtime-exception); TargetDriver `--prepare-classes` | 9f82eee, 2d5533b, f044058 / b0d2b8e, 6669ff5, b29161b |
| Callback rule (4.3 item 2) | built-in no-callback model for JDK methods; callback RTA (only objects the program may create); lambda and method-reference class initialisation; run-time refutation of both | 1476b45, 2e779cf / 90dac27, ec244ae, f7f9445, b8187bb, 9b95606 |
| Sinks (4.3 item 1, step 3) | sink list (command, SQL, path); the executor checks the argument before the call (canary oracle); sink calls are target points (`sinkPointIds`); `--sinks`, `no-injection.prp`; swat-benchmarks `sinks` | 4c49ac4, 89a38a3, 7a609c4, 965884b, 94d6674, b35b458 / fbb4d90, 3f99013, 9758874 |

**Soundness checks.** Every track was reviewed independently, and every finding was fixed before
the harness runs below. False SAFEs in the new code: the window graph of TargetDriver, a too-large
entry method, the callback RTA on inherited statics, and the scope under no-runtime-exception (each
now covered by a unit test or a swat-benchmarks pair). Gaps in the sink code: `--sinks` under
no-runtime-exception, a failed sink rewrite, method references to unlisted overrides. New tasks:
`untracked-soundness` (16), `sinks` (20), and 48 in `sa-soundness` (inherited and super calls,
callbacks, scope).

**Harness, 300 s, 32 workers, coverage order, against niklas/dev** (base runs
`run_20261217_123834`, `_125413`, `_130153`; final `run_20261220_104105`, `_105652`, `_110622`):

| Run | niklas/dev | branch | Changed verdicts |
|---|---|---|---|
| sv-benchmarks valid-assert | 1116 | 1116 | none |
| swat-benchmarks valid-assert | 1019 | 1061 | `return-to-read_true` UNKNOWN → SAFE; 82 new tasks, none false SAFE |
| sv-benchmarks no-runtime-exception | 1300 | 1302 | `rtems lock-00-01-10` UNKNOWN → SAFE |

An earlier run of the branch lost 17 MinePump tasks under no-runtime-exception: explorers started
by hand held ports in the harness' range (it uses 9000 + task index), and the tasks' traces went
there. Re-run alone, all 64 MinePump tasks are SAFE.

**Deployability, re-run on 2026-12-18** on the 22 entries the fixes concern, both versions
(`$PROBE_DIR/recheck-2026-12-18/deploy`, one run each, machine heavily loaded):

| | probe | branch |
|---|---|---|
| (b) outcome unchanged / changed / crashed or aborted | 15 / 4 / 3 | 21 / 1 (13: its 2 s JUnit timeout) / 0 |
| (c) entries with a trace / with symbolic branches (of 16) | 13 / 7 | 16 / 10 (+42, 48, 49) |
| median slowdown (19 entries) | 4.2x | 2.8x |

- No MethodTooLarge halt (1, 14, 20, 44 run their large methods untracked); 50's JSR runs.
- Outcomes restored: 4, 25 and 54 F/F → F/P; 18 and 78 crash → F/P; 27 (Struts) F/P in 5 s with
  14 KB of logs instead of 70 GB.
- The standard `--add-opens`/JAXB set gives the same outcomes and branches as the per-entry flags
  (4, 24, 25, 54, 78); on 4 it removes SWAT's error altogether.
- 1 and 4 lost their trace through SWAT's own reflection (the context stayed disabled); fixed in
  aa54904 and reproduced by agent specs, but not re-run on the entries. 11 (c) on the constructor
  was fixed afterwards (5495e4c) and not re-run either.

**Explorations, re-run on 2026-12-18** (the six drivers, the configurations of section 3.2 plus
rlimit 25M; 95 runs; `$PROBE_DIR/recheck-2026-12-18/explore/compare-table.txt`):

- No false SAFE, 0 desyncs in all runs. 44 fixed: 0 desyncs (probe: 15), 748 branches verified;
  still exhausted and UNKNOWN only through `Set.contains`.
- Vulnerable versions: 5 of 6 found as before. `--rlimit 25000000` cut 38 from 144 s to 41 s.
  Retrofit (76) is still not found (rlimit 5M or 25M, `--solver-timeout 10`, 900 s).
- Fixed versions: no SAFE. Context loss in `Pattern.matcher`/`String.split` (14), `Charset.encode`
  (17), `URLEncoder.encode` (38), `Vector.copyInto` (42), `Set.contains` (44), okio `Buffer` and
  `Pattern.matcher` (76); 14, 17 and 42 not exhausted in 900 s.
- The callback rule marks 2-9x fewer targets than in section 4.1 (14: 9 → 1, 42: 137 → 67, 44: 20
  → 4); with RTA roots 14 and 44 have 1 target and 44 fixed prunes 253 sides instead of 14. No
  verdict changed. Relevance: 0 irrelevant branches in every driver graph.
- Regression of the heuristic: 42 vuln with SA + rank-distance is UNKNOWN (probe: found in 4
  runs); its first pick leads to Z3 queries at the timeout. Not analysed (likely the new target
  set changing the distance order).

**Still open:**
- JDK models for the validation code of the fixes (blocker 2), which keep every fixed version
  UNKNOWN; `Vector.copyInto` alone stands between 42 fixed (with sinks) and SAFE **(inferred)**.
- Entry 42 vulnerable is not found from the benign seed with the sink oracle (section 3.5):
  Z3 string queries.
- Extractor: a call into a classpath library class outside the scope should keep an exceptional
  edge unless the callee's summary rules it out; then the scope can apply under
  no-runtime-exception too.
- A constructor window's `super(...)` call is in no try block: an exception from it leaves the
  window open (context loss or no trace, not SAFE).
- The same class name in several class loaders: the second copy is not instrumented (tracking
  stops).
- Blocker 5 (step-budget oracle), sinks beyond command/SQL/path (XML, deserialisation,
  OGNL/SpEL), `HTTPDriver` rlimit and divergence check, `SVCompDriver` on the shared escalation.
- cfg-extraction is not tagged: `SWAT/cfg-extraction.ref` still names v0.3.4.

## 10. Drivers and oracles for an evaluation (branch niklas/vul4j-drivers, 2026-12-21)

Item 3 of the evaluation plan: one driver per entry of the section 6 subset, each with a benign seed
chosen by a fixed rule, generated by an LLM and reviewed, with an oracle written per vulnerability
class (not per entry), preferably as one of SWAT's sink checks, and every oracle checked concretely
before any exploration. Branch `niklas/vul4j-drivers` in both repositories, on top of
`niklas/sa-sets`. No exploration was run yet (that is item 6 of the plan).

### 10.1 The subset: 25 entries

38 candidates (section 6 plus the Struts, Jenkins and Spring entries and the zip-slip ones) were
surveyed from their patches and PoV tests (three read-only agents, brief `drivers/briefs/survey.md`).
25 have a driver now; 42's (then `Drive42Sinks`, section 3.5) existed and was only added to the manifest.

| class | oracle | entries |
|---|---|---|
| command injection | sink `command` | 42 |
| path traversal | sink `path` (servlet dispatcher), `subpath` (child of `File(parent, child)`) | 18, 69; 14 |
| URL injection (SSRF, parameter injection, URL path traversal) | sink `url` | 17, 38, 56, 76 |
| cross-site scripting | sink `html` | 34, 50, 60 |
| header injection | sink `header` | 66 |
| expression-language injection | sink `el` | 75 |
| archive extraction (zip slip) | `Oracle.contained` | 41, 43, 79 |
| validation | `Oracle.rejects` | 31 |
| authentication | `Oracle.authenticates` | 49, 73 |
| resource consumption (DoS) | `Oracle.bounded` | 11, 67, 70 |
| robustness (crash on untrusted input, CWE-248) | `Oracle.robust` | 63 |
| encoding contract (CWE-116) | `Oracle.keepsImmune` | 44 |
| expression evaluation of a property path | `Oracle.gadget` | 68 |

Excluded, with the survey's reason: no string-level entry or a server/framework runtime needed (18's
full servlet path, 22, 27, 28, 29, 58: Struts/XWork container or Jenkins/Stapler), the decision is a
JDK regex on a constant pattern only (26, 27, 28, 29, 32), input behind base64 and JSON (48), XML
parsed by the JDK or a dependency parser (24, 47, 51), no attacker input (35, 74: PRNG), the PoV
reproduces a functional change, not the CVE (1, 30), the fix does not block the canary form of the
attack (25: entity bypasses pass both versions; 59: the fix covers one EOF state of the tokenizer;
33: OGNL, the input is the whole expression), JS-string context the `html` check does not model (23),
JDK URL equality with DNS (72), not built (65). 66 was built only partly (its `cp.txt` is empty; the
driver's manifest lists the jars).

### 10.2 Oracles: sink kinds, and the driver-side classes

New sink kinds (cfg-extraction `SinkList.Kind`, the predicates in SWAT's `SinkChecks`, the default list
in `SinkList.DEFAULT_TEXT`; SWAT's CLAUDE.md "Sink checks"). Each fires only when the canary `PWN`
escapes its syntax, so constants never fire:

- `url`: the canary in the scheme or the authority, as a query parameter of its own (`?PWN`,
  `&PWN`), after a line break, or, in a relative reference only, right after a `..` segment (also
  `%2e`). Absolute URLs have no base to climb out of: with the dot rule there, `URIBuilder` (17) gave
  `http://somehost/../PWN` as a false alarm on the fixed version. Sinks: `URL`, `URI`
  (`<init>`, `create`, `resolve`), okhttp `HttpUrl`/`Request.Builder`, httpclient request
  constructors, `sendRedirect`.
- `html`: the canary would run as JavaScript: `<script>` content, an `on...` attribute, or a
  `javascript:` URL attribute (after character references, leading blanks, tabs and line breaks).
  A small HTML5-style tokenizer from the data state. Sinks: `PrintWriter.print/println/write(String)`,
  `ServletOutputStream`, `JspWriter`, `sendError` (find-sec-bugs' xss-servlet and xss-jsp). Not
  `java.io.Writer`: libraries write pages in pieces (javamelody), and a piece checked alone has no
  context; such drivers write the whole page to a response writer.
- `header`: the canary right after CR or LF. Sinks: `setHeader`/`addHeader`, `Cookie`.
- `el`: the canary outside the expression's string literals. Sinks: SpEL `ExpressionParser`,
  `SpelExpressionParser`, `TemplateAwareExpressionParser`, OGNL `Ognl.parseExpression/getValue/setValue`,
  `javax.el`/`jakarta.el` `ExpressionFactory`.
- `subpath`: `../PWN` only, for the child of `File(parent, child)`: Java joins even an absolute child
  to the parent, so the `path` check's `/PWN` rule was a false alarm there (14's fixed version:
  `normalize("/PWN")`). `File(String)` and the parent keep `path`.
- `path` gained the servlet dispatchers and resource lookups (`getRequestDispatcher` on
  `ServletRequest`, `HttpServletRequest` and the wrappers, `ServletContext.getResource*`,
  `getRealPath`). Matching is by the owner the call instruction names: 18's and 69's libraries call
  it on `HttpServletRequest`, which the first version of the list lacked (69's first validation
  failed on that).

Not in the list: loggers (log injection would fire on every symbolic log message of a library and
steer every exploration there).

Driver-side oracles, one method per class in `drivers/swatprobe/Oracle.java`, with the property
computed in the driver from the API's contract: `rejects` (a validator returned normally for input it
must reject), `authenticates` (accepted although the credential is not the stored one), `bounded`
(an amount the input determines exceeds its bound), `robust` (an unchecked exception escaped a parser
of untrusted input), `keepsImmune` (an encoder changed an immune character), `contained` (an archive
entry name resolves outside the target directory, into a segment starting with the canary), `gadget`
(an evaluated expression called a method the attacker named). They print `SWAT-PROBE-VIOLATION
<class>: ...` and throw an `AssertionError`. Why these are not sink checks: zip slip's
`new File(dir, name)` runs before the fixes' guards (the `path` check would fire on every fixed
version); 68's input is meant to be a property path, which the `el` check counts as an injection
(the fixed version still parses it); validation, authentication, resource and encoding properties
have no sink.

### 10.3 Driver rules, generation and the time it took

Rules (`drivers/briefs/generate.md`): style 1 (section 3.1), one symbolic input (`String`, a `char`
for 44, an `int` for 11), the PoV's calls minus test scaffolding, no mocking framework, network or
server; `main` catches only the API's documented rejections; the seed by rule S1 (a benign input of
the same call from the PoV's test class or its neighbours, the test named) or S2 (the PoV's input with
the attack replaced by letters: 44, 56, 66, 69). Where the library returns its result instead of
calling the sink (a sanitizer, an encoder, a resolver), the driver passes it to the sink an
application would call. `drivers/drivers.json` is the manifest: input, seed and rule, oracle,
sinks, include packages, the inputs that must violate and those that must not.

Names: the class name of a manifest driver says its oracle. `Drive<ID>` (13 entries) has SWAT's sink
check (`sinks: default`), `Drive<ID>Oracle` (12 entries: 11, 31, 41, 43, 44, 49, 63, 67, 68, 70, 73,
79) calls `drivers/swatprobe/Oracle.java`; no manifest driver has a check of its own. The earlier
drivers of section 3 for 14, 17, 38, 42, 44 and 76, with hand-written checks, are in
`drivers/legacy/` under their original class names (44's restored from the commit of section 3; the
others share their class name with the manifest driver of the same entry): `Drive<ID>` in sections 3
and 4, `results/sa.json` and `results/explore.json` means the legacy one. Until 2026-12-29 the
manifest drivers were named `Drive<ID>Sinks` (14, 17, 38, 42, 76: section 3.5,
`results/validation.json`) and `Drive<ID>` (the `Oracle` ones).

Generation: one background agent per entry (Claude, the session's model), given the brief, the
entry's survey record and a port range; it wrote the driver and its manifest entry and iterated until
the concrete validation (10.4) passed. 20 agents ran at the same time, the other 4 as their builds
finished. `results/drivers-generation.json` per entry:

| | median | range |
|---|---|---|
| wall time, launch to the last validation | 165 s | 33-380 s |
| tokens | 89k | 74k-119k |
| tool calls | 16 | 10-29 |
| validation rounds | 1 | 1-3 (2: 11, 43, 67; 3: 66, 68) |

Plus the survey (3 agents, 13-16 entries each: 177k-219k tokens, 7-11 min). Wall times are on a shared
machine with up to 20 agents and their validation JVMs at once. The review by hand is still to do
(10.5 lists what to check); a first review in this session changed 18 (call through
`HttpServletRequest`, as the library does, instead of an upcast to the listed `ServletRequest`) and
50 (constant session times instead of `System.currentTimeMillis`, which rendered a different page on
every run).

### 10.4 Concrete validation

`scripts/validate.py` compiles each driver (`javac --release 8 -proc:none`: lombok on two classpaths
crashed javac 17) and runs it once per input under the agent (`explore.py --iters 1 --seed`; with
`--sinks default` for a sink oracle): on the vulnerable version the canary attacks must violate and the
seed must not; on the fixed version none of them, nor the PoV's own payload and near variants, may.
A run that crashed counts as failed. Final round with the branch's jars: 25 of 25 entries, 188 of 188
runs as expected (`results/validation.json`).

Findings on the way:

- 66's fix is incomplete: it rejects `\n` in the type and subtype but not `\r`, so `foo/bar\rPWN`
  violates the `header` check on the fixed version (one extra run). Line breaks in parameter values
  are not rejected either; the driver keeps to the PoV's form (no `;`).
- 73's fixed version is SAFE after one run (its null check comes before any use of the input).
- 76: the canary form needs an encoded `@Path` (`encoded = true`, the PoV's second test); with the
  default encoding the attack is `..` alone, which no canary rule can see.

### 10.5 For the review by hand

Each manifest entry's `notes` and each agent's report list assumptions. The ones to decide:

- 31: the method's javadoc allows rewriting ("@return safe action name"); "reject, do not rewrite"
  comes from the fix, its test and the advisory.
- 38: the URL connection is a stub (an `HttpURLConnection` subclass behind the library's
  `setURLConnectionFactory`), not a mocking framework.
- 17: `setPath` on a new builder (the seed test's route), not the PoV's `new URIBuilder(String)`,
  whose parsing is JDK code.
- 34, 56: the driver models what an application or parser does with the library's result (render the
  `Locale`; open the resolver's system id).
- 68: SpEL wraps the gadget's `AssertionError`; the marker line is printed first.
- 11: the read bound is 1000 (10000 took about 100 s under the agent, past the run timeout).
- 41, 43, 79: the vulnerable versions write files: an exploration may write wherever the generated
  name points (the drivers clean up what they can). Run their explorations sandboxed.
- Inputs that end runs as ERROR in an exploration (not rejections by the rules): 50 (`#`, I18N), 79
  (`a/../../PWN`, empty name), 11 (negative sizes).

### 10.6 Regression

swat-benchmarks `sinks`: 8 new tasks (`url`, `html`, `el` true/false, `header_false`,
`subpath_false`; the servlet and OGNL calls on stand-in classes in `lib-stubs/`). Base (`niklas/sa-sets`)
vs change, 300 s, both properties: valid-assert `run_20261221_192205` vs `run_20261221_194656`,
no-injection `run_20261221_192638` vs `run_20261221_195131`: the 24 old tasks unchanged, no false
SAFE, no false VIOLATION. New tasks, the same under both properties: `url_false`, `subpath_false`,
`header_false`, `el_false` VIOLATION; `url_true`, `html_true`, `el_true` SAFE; `html_false` UNKNOWN
(the solver gives up on the tokenizer's queries over the symbolic comment). Unit tests:
cfg-extraction 383/383, SWAT executor 11263/11263 (`SinkTransformerSpec` expects `subpath` for
`File(File, String)` now), explorer 516/516. Without `--sinks` nothing changes: the list is
read only with `--sinks`.

### 10.7 Next

Item 6 of the plan: explore the 25 drivers (no SA, SA, SA + rank-distance; vulnerable and fixed;
`--rlimit`), then Jazzer with the same drivers. Before that: the review by hand (10.5), a sandbox for
41, 43, 79, and a decision whether the ERROR inputs above count as rejections. Expected from the
validation runs: context loss in the fixed versions of 14, 18, 43, 49, 67, 68, 69 (regex, `split`,
`URLEncoder`, canonical paths) and solver timeouts in 49.

## Files

Checkouts, builds, the Maven repository, run directories and logs (21 GB) are not included; the
scripts recreate them. Vul4J's own files are not copied either; take them from the Vul4J
repository: `dataset/vul4j_dataset.csv` and `benchmark.init.gradle` go into `cfg/`,
`maven_conf/settings.xml` becomes `maven-settings.xml` in the work directory, and the benchmark
patches for 12, 35, 67, 71 and 72 are in its `benchmark_patches/`.

The scripts are kept as they ran, with absolute paths replaced by variables at the top: `PROBE_DIR`
(the work directory; default: the directory above `scripts/`), `SWAT_DIR` (default: this
repository), `CFG_DIR` (default: `$SWAT_DIR/../cfg-extraction`), `JDK7_HOME`, `JDK8_HOME`,
`JDK11_HOME` (defaults: the sdkman paths of the versions above), `MAVEN339_HOME`, `JAVA17`,
`SWAT_AGENT`. The default of `SWAT_DIR` holds only when the scripts run inside the repository: set it
when running from the work directory. `explore.py` passes TargetDriver's settings as the command-line
options of this branch; the probe passed them as `SWAT_*` environment variables, which its patched
TargetDriver read and this branch ignores. Added since: `explore.py --rlimit`, `--solver-timeout`,
`--jdk17-compat`, `--sa-path`/`--sa-entry` (with a graph, style 1 passes TargetDriver's
`--sa-assert-oracle`: its drivers throw the `AssertionError` with the marker inside `drive`),
`--sinks`, `--seed`, and result fields for this branch's log lines;
`retry_wa.sh` takes the opens from SWAT's `jdk17-compat.args` (the same 22 flags as `cfg/opens2.txt`).

| path | content |
|---|---|
| `selection.txt`, `selection2.txt` | the 37 entries of build stage 1 (`build_all.sh` skips 14, built first) and the 42 of stage 2 |
| `meta.json` | per entry: the symbolic method for (c), include packages, tests, JVM flags, workarounds, why (c) is not applicable |
| `cfg/probe.cfg` | the executor config of (b) and (c) |
| `cfg/opens.txt`, `cfg/opens2.txt` | the 11 and 22 `--add-opens` flags of the JDK 17 workarounds (the 22 are SWAT's standard set, `symbolic-explorer/driver/jdk17-compat.args`) |
| `cfg/cp.gradle` | Gradle init script that writes the test classpath |
| `vul4j_data/vul4j.ini.in` | config of the `vul4j` tool (`envsubst`) |
| `scripts/checkout_all.sh`, `build_all.sh`, `stage2.sh`, `build_one.py`, `gradle_cp.py` | checkout and build |
| `scripts/run_pov.py`, `sweep_one.sh`, `stage2_sweep.sh`, `retry_wa.sh`, `c_only.sh` | the deployability runs (a), (b), `bea`, (c) |
| `scripts/final_counts.py`, `matrix_md.py` | the counts and the matrix of section 2 |
| `runner/src/ProbeRunner.java` | runs single JUnit 3/4 test methods |
| `drivers/legacy/` | the style-1 drivers of section 3 for 14, 17, 38, 42, 44, 76, with hand-written checks |
| `drivers/drivers.json`, `drivers/swatprobe/Oracle.java`, `drivers/briefs/` | section 10: the manifest of the 25 drivers (`Drive<ID>.java` with SWAT's sink check, `Drive<ID>Oracle.java` with `Oracle`; 42's is the one of section 3.5), the driver-side oracles, the briefs the agents got |
| `scripts/validate.py` | section 10.4: compiles the drivers and checks their oracles concretely |
| `results/validation.json`, `results/drivers-generation.json` | section 10: the concrete validation runs; per driver, time, tokens and rounds of its generation |
| `scripts/explore.py`, `explore_sa.sh`, `explore38.sh`, `explore42.sh`, `explore44.sh`, `explore76.sh` | the explorations of section 3 (`explore42sinks.sh`: section 3.5) |
| `scripts/sa_tests.py` | graphs with the PoV test method as entry |
| `results/matrix.md` | the full deployability matrix, one row per entry |
| `results/final_counts.txt`, `results/matrix-full.json` | the counts and the matrix, machine-readable |
| `results/explore.json` | one record per exploration (`VUL4J-<ID>-<version>-<config>`): verdict, runs, time, last walk, desyncs, solutions. `nosa-assert` is "no SA"; `nosa` (14, 17) is a first round with the drivers before they threw the `AssertionError` (same verdicts); `junitpov` is style 2; the 76 records have no verdict (killed at 600 s) |
| `results/sa.json` | one record per graph of section 4.1 |

To reproduce (prerequisites: JDK 17 for the runs, JDK 7, 8 and 11 and Maven for the builds (full JDKs: Maven's compiler plugin needs JDK 8's `tools.jar`, which a JRE lacks), Python 3
with `uv`; SWAT built with `./gradlew :symbolic-executor:copyJar` and the harness venv;
cfg-extraction v0.3.1 with its jars built; about 25 GB of disk; Docker is not needed):

1. Copy this directory to a work directory, create `logs/` in it, set `PROBE_DIR` to it and
   `SWAT_DIR` to the SWAT checkout. Clone Vul4J into `$PROBE_DIR/vul4j`, install its tool into
   `$PROBE_DIR/vul4j-venv`, write `vul4j_data/vul4j.ini` from the template, and copy Vul4J's files
   listed above. Maven 3.3.9 goes into `tools/apache-maven-3.3.9` (Struts only).
2. `scripts/checkout_all.sh` and `scripts/build_all.sh` (stage 1), `scripts/stage2.sh` (stage 2);
   `FORCE_JDK7=1 python3 scripts/build_one.py VUL4J-<n>` for the three Struts entries that need
   `apt`; `python3 scripts/gradle_cp.py VUL4J-<n>` where a Gradle classpath step failed.
3. Compile `runner/src/ProbeRunner.java` with `javac --release 8` against JUnit 4.13.2 into
   `runner/classes`. `run_pov.py` takes JUnit 4.13.2, hamcrest 1.3, JAXB 2.3 and the JUnit 5
   console launcher from `m2repo` (the builds' Maven repository; fetch missing ones with
   `mvn dependency:get`).
4. `scripts/sweep_one.sh VUL4J-<n>` per entry (`stage2_sweep.sh` runs it as builds finish),
   `scripts/retry_wa.sh VUL4J-<n>` for the JDK 17 workarounds, then `python3 scripts/final_counts.py`
   and `python3 scripts/matrix_md.py`.
5. Explorations: compile each driver of section 3 (`drivers/legacy/`) with
   `javac --release 8` against `builds/VUL4J-<n>/vuln/classes` and its `cp.txt` into
   `explore/cls/<n>a`; build its graphs with
   `java -jar $CFG_DIR/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar explore/cls/<n>a:builds/VUL4J-<n>/<version>/classes sa/<n>-<version> <driver class> drive inter`
   (for 17 add `builds/VUL4J-17/<version>/jars/httpcore-4.4.6.jar`, which the executor instruments
   too; add `--no-callback-targets` for the counts in section 4.1); then run `scripts/explore_sa.sh`
   (14, 17) and `scripts/explore<n>.sh` (38, 42, 44, 76). Style 2 is `explore.py` with `--junit
   <PoV test>`. Section 3.5: `drivers/swatprobe/Drive42.java` into `explore/cls/42s`, then
   `scripts/explore42sinks.sh` (it runs the extractor itself).
6. `python3 scripts/sa_tests.py VUL4J-<n>...` for the graphs with the test method as entry.
7. Section 10: build the entries of the manifest with `build_one.py` (JDK 8 for all of them), then
   `python3 scripts/validate.py [ID...] --port <P>` (ports from 20000 up, away from the SV-COMP harness).
