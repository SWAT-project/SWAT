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
   (`drivers/`) whose `main` calls `drive(<input>)` once with a benign seed taken from the PoV or
   its neighbours. `drive` calls the library the way the PoV does and ends with an oracle that
   encodes the vulnerability as a property, not as the PoV's expected value: it prints
   `SWAT-PROBE-VIOLATION` and throws an `AssertionError` (so that the extractor sees an assertion
   point). The symbolic window is `drive`, so each run has one window and one trace. Verdict:
   VIOLATION if the marker is printed; SAFE only if every symbolic branch was tried and the tree has
   no context loss, precision loss or SA desync; else UNKNOWN.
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

`drivers/swatprobe/Drive42Sinks.java` is Drive42 without the hand-written tokenizer: it calls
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
- **Vulnerable: no longer found from the benign seed** (Drive42: run 7, 4 with rank-distance). Also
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
  no script and the run has no symbolic branch. Drive42 checked `getShellCommandline()[2]`, which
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
   Since then on this branch: `--solver-rlimit` and `--solver-timeout` in TargetDriver, and the
   standard set (`--jdk17-compat`; `explore.py` passes all three).
3. **Sink checks as a rewrite** (1-2 weeks), so that drivers only need the call sequence and the
   sink list gives the oracle; the same sink sites become SA targets.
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
  is not lifted. `ParameterTypesAgentSpec` reproduces each case; the entries (1, 11, 24, 33, 42,
  48, 49, 67) were not re-run. Still open: a constructor as the window (11's
  `MultipartStream.<init>`) fails to load with a `VerifyError` ("Stack map does not match the one
  at exception handler"), before and after these fixes: the try/catch SWAT puts around the
  window also covers the code before the `super(...)` call.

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
- Why `JWTDecoder.decode` (48, 49) yields a trace with a symbolic input but no branch and no context
  loss. Inferred from the code, not re-run: the `String` parameter is lifted first, then the
  `Verifier...` parameter's `injectAssignment` throws `NoSuchMethodError` (blocker 7), so the body
  never runs; not a concretisation in `String.split` or Base64.
- That retrofit (76) would be found with a solver timeout below 60 s or with `--solver-rlimit`
  (TargetDriver had neither option; it has both now, `explore.py --solver-timeout`/`--rlimit`, not
  re-run), and that the fixed versions of 14, 17 and 42 would end with more time (42 with SWAT's
  sink check ends in one run, section 3.5).
- The XXE, deserialisation and DoS entries were not explored (no driver or oracle written); that
  they need an XML or stream harness and a sink or termination oracle is judgment.
- The vulnerability behind each oracle was taken from the patches and PoVs, not from the advisories.
- neo4j (62) was built but not run; the fixed (b) run of 19 (pdfbox) and the `bea` run of 6 were
  killed at the end, so their columns are partial. The driver graphs of 38 and the test-entry
  graphs of 3, 20 and 21 were taken from the probe's files after its report was written; the
  times of 38 and 20 come from file times.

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
| `drivers/` | the six style-1 drivers (`Drive<ID>.java`); `Drive42Sinks.java`, 42 with SWAT's sink check (section 3.5) |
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
5. Explorations: compile each driver with `javac --release 8` against
   `builds/VUL4J-<n>/vuln/classes` and its `cp.txt` into `explore/cls/<n>a`; build its graphs with
   `java -jar $CFG_DIR/build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar explore/cls/<n>a:builds/VUL4J-<n>/<version>/classes sa/<n>-<version> <driver class> drive inter`
   (for 17 add `builds/VUL4J-17/<version>/jars/httpcore-4.4.6.jar`, which the executor instruments
   too; add `--no-callback-targets` for the counts in section 4.1); then run `scripts/explore_sa.sh`
   (14, 17) and `scripts/explore<n>.sh` (38, 42, 44, 76). Style 2 is `explore.py` with `--junit
   <PoV test>`. Section 3.5: `Drive42Sinks` into `explore/cls/42s`, then
   `scripts/explore42sinks.sh` (it runs the extractor itself).
6. `python3 scripts/sa_tests.py VUL4J-<n>...` for the graphs with the test method as entry.
