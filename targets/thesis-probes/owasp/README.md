# Probe: injection-sink reachability on the OWASP Benchmark

Can SWAT decide whether attacker input reaches an injection sink in the OWASP Benchmark when each
test case is turned into an SV-COMP valid-assert task, and does SA help there? The probe ran on
2026-11-24 on dev b59eae8 (the SV-COMP 2027 release) with niklas/dev of that day merged, and
cfg-extraction v0.3.1, against OWASP BenchmarkJava v1.2 (GitHub master, 2740 test cases). It is a
feasibility probe with one run per configuration, not an evaluation. Run logs are not included.

## Summary

- **Built:** a generator that turns Benchmark servlets into tasks: a mock request whose values
  are `Verifier.nondetString()`, and source rewrites that replace JDBC, Spring `JdbcTemplate`,
  `Runtime`/`ProcessBuilder` and the file constructors by stubs that execute nothing and
  `assert !arg.contains("PWN")`. All 1023 command, SQL and path injection cases (cmdi, sqli,
  pathtraver) are harnessed and compile.
- **34 hand-picked cases (17 real, 17 safe), 300 s:** score (TPR - FPR) 0.76 with and without SA,
  with the JDK's `URLDecoder` and with a model of it: 13 of 17 vulnerabilities found, 11 of 17
  safe cases proven SAFE, 0 false positives, 0 false SAFE. **102 random cases, 120 s:** 0.75 (38
  of 51 found, 24 of 51 SAFE, 0 false positives); 45 of the 46 cases without an environment
  blocker are right.
- **SA makes no difference:** the same verdicts with and without SA. The Benchmark's "safe" tricks
  are concrete for DSE: every safe case without a blocker is SAFE in round 0. SA only adds the
  extractor's 7-33 s per task.
- **Blockers:** (1) context loss in `URLDecoder.decode` (40 % of the cases), (2)
  `Map<String,String[]>` and `Set.contains` lookups, (3) Base64, (4) SA desyncs on commons-codec,
  which the extractor expands and the executor does not instrument, (5) Z3 on `indexOf`/`substring`
  of the query string (250-280 s per query), (6) path explosion when `URLDecoder` is modelled in
  application code, (7) an executor crash on Z3's Char sort (5 of 34 tasks; fixed).
- **Recommendation:** a cheap security and soundness benchmark with ground truth and published
  scorecards, but not a showcase for SA. Build first: JDK and codec models, agreement of extractor
  and executor on library code, then sink checks as a rewrite (section 5, 1-2 weeks), so that
  sinks become assertion points for SA. HTTP mode on the deployed Benchmark is not worth it.

## 1. What was built

### Harness

Each task's `Main` builds a mock request named after the test and calls the servlet's `doPost`:

```java
HttpServletRequest request = new HttpServletRequest("BenchmarkTest00176");
HttpServletResponse response = new HttpServletResponse();
try { new org.owasp.benchmark.testcode.BenchmarkTest00176().doPost(request, response); }
catch (Exception e) { /* a servlet that fails with an exception has not injected anything */ }
```

The mock request (`env/src/mockx/servlet/http/HttpServletRequest.java`, application code, so it
is instrumented) gives the attacker every value, each created on first read with
`Verifier.nondetString()` and the same on later reads:

- the parameter, header and cookie named after the test (`getParameter`, `getParameterValues`,
  `getParameterMap`, `getHeader`, `getHeaders`, `getCookies`);
- a second parameter and a second header whose **name** and value are nondet, for the tests that
  read names (`getParameterNames` looks for a parameter whose value is the test name;
  `getHeaderNames` takes the first non-standard header name);
- the query string `BenchmarkTestNNNNN=` + nondet (with a fully nondet query string the solver
  would have to find the key as well).

Enumerations are `Collections.enumeration` over an `ArrayList` (covered by SWAT's container
models). Values are never null, so a missing parameter is not explored.

A generated suite has the layout of `swat-sa-showcase`: `java/<cat>/<BenchmarkTestNNNNN>/` and
`<BenchmarkTestNNNNN>.yml`, `java/common` (Verifier), `java/properties`, and two shared
directories, `java/env/` (the compiled mocks) and `java/lib/` (commons-codec 1.17.1). Jars can be
listed directly in a `.yml`'s `input_files`: the harness puts every input file on the classpath
as is (`command_gen.py`), and class preparation copies jars unchanged. Tasks that use Base64 list
`../lib/commons-codec-1.17.1.jar`.

### Sink rewrite and oracle

`scripts/gen.py` rewrites a copy of the test source with regexes:

| original | replaced by | applies to |
|---|---|---|
| `javax.servlet.` | `mockx.servlet.` | all |
| `java.io.PrintWriter` | `mockx.io.PrintWriter` (discards output; avoids `java/io` calls with symbolic arguments) | all |
| `java.sql.{Connection,Statement,PreparedStatement,CallableStatement,ResultSet}` | `mocksql.*` | all |
| `org.springframework.` | `mockspring.` (`JdbcTemplate`, `RowMapper`, `SqlRowSet`, `DataAccessException`) | all |
| `Runtime`, `ProcessBuilder` (also `java.lang.`-qualified) | `mocksink.Runtime`, `mocksink.ProcessBuilder` | all |
| `new java.io.File(`, `new java.io.FileInputStream(`, `new java.io.FileOutputStream(`, `java.nio.file.Paths.get(`, `new java.net.URI(` | `mocksink.FileSinks.file(` etc. | pathtraver |
| `java.net.URLDecoder.decode(` | `mockjdk.URLDecoder.decode(` | variant `models` |

Each sink stub calls `mocksink.Sink.check` on every string the sink interprets and executes
nothing:

```java
public static final String CANARY = "PWN";
public static void check(String s) { if (s != null && s.contains(CANARY)) { assert false; } }
```

In BenchmarkTest00176 (cmdi, header and `URLDecoder`, real), for example, the only change besides
the imports is `Runtime r = Runtime.getRuntime()` → `mocksink.Runtime r =
mocksink.Runtime.getRuntime()`; SWAT reports VIOLATION in round 1 with the header value `PWN`.

- **Commands:** `Runtime.exec(...)` checks the command and the environment,
  `ProcessBuilder.start()` the command list.
- **SQL:** the SQL text where it is executed (`Statement.execute*`, `addBatch`) or prepared
  (`Connection.prepareStatement`, `prepareCall`, all `JdbcTemplate` methods). Bound parameters
  (`PreparedStatement.setString`) are data and are not checked; in v1.2 that changes no verdict,
  since every `setString` in the 504 sqli cases binds the constant `"foo"` and the tainted value is
  always concatenated into the text.
- **Paths:** the path strings of the file constructors, `Paths.get` and `URI`. The stubs return a
  `File` on a fixed non-existent path and streams on `/dev/null`.
- **Output** is not checked (no XSS oracle). The tests' `ESAPI.encoder().encodeForHTML(...)` calls
  all encode output written after the sink, so the ESAPI stub is the identity.

The canary is alphanumeric, so URL decoding, Base64 round trips and HTML encoding leave it intact:
"the canary reaches the sink" means "attacker data reaches the sink unmodified". That is what the
Benchmark's labels encode: HTML encoding counts as no protection against cmdi, sqli and
pathtraver, and the safe cases cut the data flow rather than sanitize for the sink. It is not an
exploitability check (`echo PWN` is not a shell injection); an attack-string oracle would give the
same verdicts on the 34 tasks (not verified for the other cases).

Other stubs: `ThingFactory.createThing()` returns `Thing2` (the original picks the class from
`thing.properties` by reflection); `Utils` keeps `commonHeaders`, `getCookie`,
`getOSCommandString` and `getOSCommandArray` of the original and stubs output and files;
`DatabaseHelper` returns the mocks. `mockjdk.URLDecoder` is simplified: `%XX` gives one char (no
UTF-8 multi-byte sequences), and a malformed escape is kept instead of throwing.

All 1023 cmdi, sqli and pathtraver cases compile (the only fix needed was the `ResultSet.TYPE_*`
constants). LDAP (59) and XPath (35) need mocks for `DirContext` and `javax.xml.xpath`; XSS (455)
needs an oracle on the response and faithful ESAPI, Spring and commons-lang encoder models. None
of these was built.

## 2. Results (34 hand-picked tasks, 300 s CPU each)

The selection (`selection.txt`) has 17 real and 17 safe cases over cmdi (11), sqli (15) and
pathtraver (8). It covers every source kind (parameter, values, map, names, header, headers,
header names, cookies, query string, the "safe" `SeparateClassRequest`) and the data-flow
templates, as `scripts/templates.py` classifies them: safe: constant `if` (5), `switch` on a
constant char (3), constant ternary (2), list read-back (2), map entry overwritten (2), the long
chain that ends in a constant (2), the safe source (1); vulnerable: plain (4), `StringBuilder`
through `Thing2` (4), list (2), map (2), Base64 round trip (2), `switch` (1), a constant `if` or
ternary that keeps the taint (2). 14 of the 34 decode with `URLDecoder` (9 real, 5 safe).

Configurations: `sa` is the harness default (pruning and slicing, loop summaries, loop-state
matching, the pre-check); `nosa` adds `--no-sa --no-loop-summaries --no-property-precheck
--config-file sv-comp-noSA.cfg`. All runs: `--search-order coverage --workers 17
--testcase-timeout-s 300`, on 24 cores shared with another probe. Variant `raw` uses the JDK's
`URLDecoder`, variant `models` the application-level `mockjdk.URLDecoder`.

Scoring as in the Benchmark: VIOLATION counts as "reported", SAFE and UNKNOWN as "not reported".
TPR = TP/(TP+FN), FPR = FP/(FP+TN), score = TPR - FPR. "SAFE proven" counts the safe cases SWAT
proved.

| config | n | TP | FN (of which UNKNOWN) | TN (of which UNKNOWN) | FP | TPR | FPR | score | SAFE proven |
|---|---|---|---|---|---|---|---|---|---|
| raw-sa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| raw-nosa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| models-sa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| models-nosa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| raw-sa-unpatched | 34 | 9 | 8 (8) | 17 (6) | 0 | 0.53 | 0.00 | 0.53 | 11 |

`raw-sa-unpatched` is `raw-sa` before the fix of section 7 (5 tasks crashed, blocker 7). Runs:
`run_20261124_095201` (raw-sa), `_095651` (raw-nosa), `_100133` (models-sa), `_100627`
(models-nosa), `_094610` (raw-sa-unpatched).

Verdicts per task, the same in all four configurations with the fix (rounds and times in
`tables/results-34.md`):

| verdict | raw | models |
|---|---|---|
| SAFE in round 0 (11) | 00051, 00412, 00743, 01290, 02156 (cmdi); 00699, 02107 (path); 00436, 00440, 00763, 00773 (sqli) | same |
| VIOLATION (13) | 00159, 00176, 00740, 00062, 00215, 02105, 02199, 00112, 00193, 00518, 00603, 00767, 01972 in 2-5 rounds | same, the `URLDecoder` ones in 9 rounds |
| UNKNOWN, safe (6) | 00090, 02029, 01092 (`URLDecoder`: context loss, 1 round); 02200 (parameter map: context loss); 00202, 01961 (Base64 chain and `URLDecoder`: context loss, SA desync) | `URLDecoder` ones: CPU limit after 260-317 rounds; Base64 ones: CPU limit after 217-277 rounds; 02200 as raw |
| UNKNOWN, vulnerable (4) | 00496, 02096 (Base64: context loss); 00823, 00839 (query string: one Z3 query of 250-280 s, CPU limit) | same |

- **The Benchmark's "safe" tricks are trivial for DSE.** Constant conditions and ternaries, the
  `switch` on `"ABC".charAt(1)`, the list and map read-backs and the safe source are concrete
  branches or values for a concolic executor: every safe case without a context loss is SAFE in
  round 0 (one execution, no solver call). Every vulnerability found took 2-5 rounds (9 with the
  `URLDecoder` model, which first unrolls the decoding loop to the canary's length).
- **SA changes nothing, in either direction.** In raw, verdicts and rounds are the same with and
  without SA, except that the two query-string tasks reach 2 rounds with SA and 1 without before a
  Z3 query hits the CPU limit. The pre-check proves nothing: it stops at the first library call
  (`URLDecoder.decode`, `Map.isEmpty`, `String.charAt`), and it proves an assertion unreachable,
  while in every safe case the sink is reached, with a constant. The walk paired the branches
  without loss (verified, or masked: up to 23 branches per walk in SWAT's reference-comparison
  helper and choice branches; desyncs only in the 4 Base64 tasks), pruned 2-17 sides per walk and
  sliced 0-6 branches. With one or two symbolic branches per program there is nothing to save, and
  the extractor costs 7-33 s per task (about 14 s under load), against 2-3 s for a whole `nosa`
  task.
- **Every UNKNOWN is a context loss, a solver timeout or (models) a path explosion** (section 3).

### Random sample: 102 cases, `sa`, 120 s

102 more cases, drawn at random (seed 1) from the 1023 (`sample.txt`), ran once in the default
configuration (raw, 120 s CPU, 203 s wall for all; run `run_20261124_101110`):

| config | n | TP | FN (UNKNOWN) | TN (UNKNOWN) | FP | TPR | FPR | score | SAFE proven |
|---|---|---|---|---|---|---|---|---|---|
| sample, sa, 120 s | 102 | 38 | 13 (13) | 51 (27) | 0 | 0.75 | 0.00 | 0.75 | 24 of 51 |

By blocker class (static classification of the source):

| class | real: found / n | safe: SAFE / n |
|---|---|---|
| none of the blockers 1-3 | 22 / 22 | 23 / 24 |
| `URLDecoder` (incl. 12 query-string cases, all UNKNOWN) | 12 / 20 | 0 / 13 |
| Base64 | 0 / 5 | 1 / 9 |
| `getParameterMap` | 3 / 3 | 0 / 3 |
| `getHeaderNames` | 1 / 1 | 0 / 2 |

Without an environment blocker SWAT is right 45 times out of 46; the rest is the environment and
Z3 on the query string. 13 sample tasks have an SA desync, all in commons-codec (blocker 4). No
false SAFE, no false VIOLATION, no executor crash. Per category (UNKNOWN as not reported, FPR 0
everywhere): cmdi 11/15 found, 6/11 SAFE; sqli 17/24, 13/24; pathtraver 10/12, 5/16.

## 3. Blockers, ranked by how many cases they affect

Counts over the 1023 cases are static, by pattern (`scripts/templates.py`, `scripts/survey.py`);
counts "here" come from the runs.

1. **`URLDecoder.decode`: context loss (412 of 1023 cases, 40 %).** Every header, headers, cookie
   and query-string source decodes. `java/net` is neither instrumented nor modelled, so a symbolic
   argument is a context loss and rules out SAFE (here: 3 of 3 safe `URLDecoder` cases without
   another blocker). Violations are still found: all 6 real `URLDecoder` cases on the 34 and all
   12 in the sample where nothing else blocked. When the input needs no decoding, the JDK returns
   the same String object, and SWAT finds its symbolic shadow again (inferred: the branch at the
   sink is over the input variable; mechanism not verified). The model removes the context loss but
   turns the safe cases into path explosions (6).
2. **Lookups through JDK containers the models do not cover:** `getParameterMap()` returns
   `Map<String,String[]>`, and `Map.get` "could not be matched to a stored shadow" (context loss,
   107 cases); `Utils.commonHeaders.contains(name)` with a symbolic header name (`Set.contains`, 27
   cases). Violations are found anyway; the one safe parameter-map case is UNKNOWN.
3. **Base64 round trip (69 cases with the Base64 template, 137 that use Base64 at all):**
   `String.getBytes()` (not modelled: `invokeGetBytes` returns a placeholder), commons-codec
   (`org/apache` is not instrumented) and `new String(byte[])`. The canary never gets a symbolic
   link to the input: 2 of 2 vulnerable and 2 of 2 safe Base64 cases here are UNKNOWN.
4. **SA desync on library jars (all 4 Base64 tasks):** cfg-extraction treats commons-codec on the
   classpath as application code and expands it (`BinaryCodec.isEmpty`), while the executor does
   not instrument `org/apache`, so the trace has no branches there. Sound (the walk is lost, SAFE is
   ruled out), but for real applications the extractor's application code must be the executor's
   instrumented code (pass `instrumentation.excludePackages` to the extractor, or instrument the
   jars).
5. **Z3 string solving (query string, 123 cases):** `indexOf("BenchmarkTestNNNNN=")`,
   `indexOf("&", loc)` and `substring` over a symbolic suffix. One query took 252-277 s, so both
   query-string tasks (00823 cmdi, 00839 sqli, both real) hit the CPU limit in every configuration.
   The first flipped branch gives `"&"`; the next query, which needs the canary between the key
   and `&`, does not return. `--solver-rlimit` would bound it (not tried).
6. **Path explosion in decoded input (models):** with `URLDecoder` in application code, the three
   safe `URLDecoder` cases explore one path per input length and character class until the CPU
   limit (260-317 rounds), although the decoded value is dead (constant condition). Slicing sliced
   0 of 23 branches in these graphs (17 have no post-dominator). Two documented SA limitations can
   cause this: all library state is one location `g:lib` (`StringBuilder.append` writes it,
   `String.contains` at the sink reads it), and every call that may throw can jump to the
   harness's `catch (Exception)` and skip the sink (which one dominates: not verified).
7. **Executor crash on the Char sort (5 of 34 tasks before the fix):** after `fmgr.simplify`, Z3
   writes the canary's first char as `(seq.unit (_ Char 80))`; java-smt's `Z3FormulaCreator`
   cannot map the Char sort ("Unexpected state") in `DTOBuilder.hasImpreciseSymbol`, the trace is
   not sent, and the run ends UNKNOWN. The fix found 5 more violations (score 0.53 to 0.76). It
   hits any string program whose constraints contain a char literal.

Not a blocker on these 34: callbacks, `<clinit>`, threads, reflection (the stubs remove
`ThingFactory`'s reflection and resource loading; the real one would be a context loss).

## 4. The HTTP route (deploy the Benchmark, use SWAT's HTTP mode): not recommended

Judged, not tried. SWAT's HTTP mode makes the parameters of Spring endpoint methods symbolic
(`instrument/springendpoint`); servlets are not supported (`TransformerType.WEB_SERVLET` throws
`NotImplementedException` in `Transformer.java`). The Benchmark reads every input inside `doPost`
through `HttpServletRequest` getters of Tomcat (`org/apache`, `javax`: not instrumented), so all
inputs would be concrete. It would need a servlet entry transformer; symbolic return values for
the request getters, keyed by name; an `HTTPDriver` that maps solved values back to parameters,
headers, cookies and a URL-encoded query string (today it sends query or JSON bodies); the sink
oracle as instrumentation of JDK call sites (the real sinks would run: `sh -c`, HSQLDB, file
writes); and the agent inside Tomcat (Cargo, per-webapp class loaders) with the Benchmark's HSQLDB,
LDAP server and ESAPI configuration. Then 2740 endpoints, each its own exploration with a JVM that
is not restarted per round. Several weeks (rough guess 3-5) for the data flows the in-process
harness already gives; it adds realism of request parsing and the container, which the Benchmark
does not test. Worth it only if the thesis needs servlet support for other applications.

## 5. A first-class sink-target feature

SA is ready for it: target points are a list of node ids per property
(`StaticPreAnalysis.SA_TARGETS`, `SAGraph.load_json_graph(targets=...)`), everything downstream
(interesting, pruning, relevance, pairing) is target-agnostic, cfg-extraction records every library
call site (`libraryCallSiteIds` in `InterProceduralCFGExtractor`), and any `new AssertionError` in
application code is an assertion point. Two ways, cheapest first:

1. **Sink checks as a rewrite (about 1-2 weeks).** A step in `Rewrites.steps()` (like the SV-COMP
   and user-facts rewrites) inserts before each call to a listed sink (`owner.name(desc)` and the
   argument positions, per sink class) a check that throws `AssertionError` when the argument
   matches the oracle. Class preparation runs the chain ahead of time, so the extractor sees the
   inserted `new AssertionError` as an assertion point, and pruning, slicing, the pre-check and the
   violation witness work unchanged under valid-assert. Bump `Rewrites.FORMAT_VERSION`, cover the
   sink list in `configHash`, keep the check deterministic. The probe's `mocksink` classes are this,
   by hand at source level.
2. **A property of its own (a few days more):** e.g. `no-injection`, with `sinkPointIds` from the
   extractor (library call sites whose callee is in the sink list, the same list on both sides) and
   the argument values as the target's reads for relevance; the oracle as in 1.

The oracle: the canary is the simplest and gives a concrete witness input. Better is an attack
constraint per sink class (SQL: the value breaks out of its quoted literal; shell: a metacharacter
`; | & $(`, a backtick or a newline; path: a `..` segment or an absolute path), so that a
VIOLATION comes with an exploit input. A pure taint oracle (the argument is symbolic) is free in
the executor but over-reports (any dependency), under-reports wherever a context loss concretizes
the value, and hides taint behind any context loss on the path to a sink.

The larger cost is the environment: models (or application-level replacements) of `URLDecoder`,
`getBytes`/`new String(byte[])`, Base64 and `Map<String,String[]>` lookups and, for XSS, the
encoders (ESAPI, Spring `HtmlUtils`, commons-lang), plus servlet API mocks. Each JDK model in the
executor is days of work with tests (`StringValue` shows the pattern); application-level
replacements are faster to write but explode paths unless slicing improves (blocker 6).

## 6. Recommendations for the thesis

**A good evaluation target, but not an SA showcase.** It is cheap and scales (automatic harness,
given ground truth, published scorecards). It shows DSE's strength against SAST: the safe cases
that fool static analyzers are decided in one execution. It shows SWAT's real weaknesses for web
code: JDK and library models, Z3 string performance, one executor crash. It does not show SA's
benefit: one or two symbolic branches per servlet leave pruning and slicing nothing to cut, and
the extractor dominates the run time. Use it as a security and soundness benchmark ("SA costs no
verdicts and gives no false SAFE"), and measure SA's benefit on the larger applications of the
other probes.

**Scale.** LDAP (59) and XPath (35) need one more mock each (about a day); XSS (455) the response
oracle and faithful encoder models (several days). Of the 1023, 411 have none of the blockers 1-3
(189 real, 222 safe); on the hand-picked tasks all such cases were decided correctly. On the random
sample today's SWAT scores 0.75: about 75 % of the vulnerabilities found and 47 % of the safe cases
proven. With models for `URLDecoder` (and slicing that handles it), `getBytes`/Base64 and the
parameter map, the ceiling is close to the blocker-free rate, minus the query-string cases until
the string solving is fixed.

**Build first, in this order:**
1. The Char-sort crash fix (blocker 7; on this branch).
2. Executor models for `URLDecoder.decode`, `String.getBytes`/`new String(byte[])` and
   commons-codec Base64 (or ship the Benchmark's helpers as instrumented code), and the
   `Map<String,String[]>` lookup; this turns most UNKNOWNs into verdicts.
3. Agreement of extractor and executor on what is application code (blocker 4).
4. The sink rewrite of section 5 (1), generic over a sink list, replacing `mocksink`.
5. `--solver-rlimit` or a string-solver fallback for `indexOf`/`substring` queries (blocker 5).
6. Then slicing through library state (`g:lib` per type family, the documented next step), which
   the decoding loops need.

**Comparison points:** the Benchmark's scorecards (score per category). Published numbers (OWASP
Benchmark project pages and tool vendors, not re-checked): free SAST tools mostly about 0-40 %
overall (FindSecBugs around 40 %, SonarQube lower), commercial SAST up to about 50-60 %, IAST tools
(Contrast, Seeker) near 100 %, because they observe the running data flow, as SWAT does. A
canary-based DSE oracle is closest to IAST: precise when it runs, silent (UNKNOWN) when the
environment is not modelled. Compare per category on the same cases, with UNKNOWN reported
separately.

## 7. Fixes this probe needed

- The java-smt sort crash in `DTOBuilder.hasImpreciseSymbol` (blocker 7): the committed version
  reads the symbols from the SMT-LIB dump and treats the constraint as imprecise only when that
  fails. The probe ran with a cruder variant that treated every such constraint as imprecise
  (rules out SAFE, keeps VIOLATION); the committed fix is at least as precise, so it can only turn
  UNKNOWN into SAFE (inferred, not re-run). See
  [`../README.md#fixes-on-this-branch`](../README.md#fixes-on-this-branch).
- Probe-only: the harness base port was moved to 14000 so that the probes could run side by side.

## 8. Not verified

- Run-to-run variance: one run per configuration and variant; the verdicts were the same in all
  configurations.
- Why a `URLDecoder` context loss still lets SWAT find violations (object identity of the returned
  String is an interpretation).
- Which of `g:lib` or exceptional control flow prevents slicing the `URLDecoder` model.
- That an attack-pattern oracle would keep the Benchmark's labels for all cases.
- The published scorecard numbers in section 6.
- The effect of the regenerated `Utils.commonHeaders` (see "Files"): the probe ran with a
  hand-copied list that lacked `x-requested-with` and had `sec-fetch-user` and
  `upgrade-insecure-requests`; the generator now takes the checkout's list. Expected effect: none,
  since the attacker's header name can avoid any list.

## Files

| path | what |
|---|---|
| `scripts/gen.py` | the generator: Benchmark test cases to SV-COMP tasks (`--tests T1,T2,...` or `--all cmdi,sqli,pathtraver`; `--variant raw` or `models`) |
| `scripts/import_helpers.py` | adds the Benchmark's own helper classes (`Thing1`, `Thing2`, `ThingInterface`, `SeparateClassRequest`, and the members of `Utils` the tests use) from the checkout to a suite's environment; `gen.py` calls it |
| `templates/Utils.java.in` | the `Utils` stub that `import_helpers.py` completes |
| `env/src/` | the environment: servlet API mocks (`mockx.servlet.*`), `mockx.io.PrintWriter`, JDBC (`mocksql.*`), Spring `JdbcTemplate` (`mockspring.*`), the sinks and the oracle (`mocksink.*`), stubs of `ThingFactory`, `DatabaseHelper` and ESAPI's encoder, and `mockjdk.URLDecoder` (variant `models`) |
| `selection.txt`, `sample.txt` | the 34 hand-picked cases and the 102-case random sample |
| `scripts/run_all.sh` | runs suites in the `sa` and `nosa` configurations |
| `scripts/analyze.py` | scores runs and writes the tables below |
| `scripts/survey.py`, `scripts/templates.py` | classify all test cases by source, data-flow template and sink (the blocker counts) |
| `tables/results-34.md`, `tables/results-sample.md` | scores and per-task verdicts, rounds, wall time and context-loss methods of every run |

Not included: the OWASP Benchmark (GPL-2.0; no Benchmark source file is in this directory), the
generated tasks, the commons-codec jar, run directories and logs. To recreate and run the suites
(JDK 17, Python 3; `WORK_DIR` outside the repository):

```bash
git clone https://github.com/OWASP-Benchmark/BenchmarkJava "$OWASP_DIR"   # the probe used master at 10dfcc5 (2026-11-19)
curl -fsSLo "$WORK_DIR/commons-codec-1.17.1.jar" \
  https://repo1.maven.org/maven2/commons-codec/commons-codec/1.17.1/commons-codec-1.17.1.jar
# sha256 f9f6cb103f2ddc3c99a9d80ada2ae7bf0685111fd6bffccb72033d1da4e6ff23 (the Benchmark pins 1.23.0; the Base64 API used is the same)
SHOWCASE=../../sv-comp/swat-sa-showcase/java                 # Verifier and property files
gen() { python3 -I scripts/gen.py "$OWASP_DIR" "$WORK_DIR/$1" --variant "$2" "${@:3}" --env env/src \
          --common $SHOWCASE/common --properties $SHOWCASE/properties --codec-jar "$WORK_DIR/commons-codec-1.17.1.jar"; }
gen owasp-raw    raw    --tests "$(cat selection.txt)"
gen owasp-models models --tests "$(cat selection.txt)"
gen owasp-sample raw    --tests "$(cat sample.txt)"
gen owasp-all    raw    --all cmdi,sqli,pathtraver           # all 1023 (45 MB)
WORK_DIR=$WORK_DIR ./scripts/run_all.sh "owasp-raw:sa owasp-raw:nosa owasp-models:sa owasp-models:nosa"
WORK_DIR=$WORK_DIR TIMEOUT=120 ./scripts/run_all.sh "owasp-sample:sa"
python3 -I scripts/analyze.py "$OWASP_DIR" raw-sa=<run dir> raw-nosa=<run dir> ...
```

`run_all.sh` runs `./svcomp test run --benchmark-dir "$WORK_DIR/<suite>" --mode parallel
--no-witness --categories valid-assert.prp` with the options of section 2. The regenerated tasks are the probe's, file for
file, except the helper classes: the four copied ones keep their GPL header, and `Utils` takes the
checkout's `commonHeaders` (section 8).
