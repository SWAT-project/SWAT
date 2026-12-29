# SWAT on larger projects: recommendations for the thesis

Written on 2026-11-24 from the five probes in this directory. Status notes "on this branch" refer to
the fixes listed in the [README](README.md#fixes-on-this-branch).

SWAT deploys on real Java projects. Under its agent, 15 of 17 Defects4J projects and 59 of 69 Vul4J
entries keep their test outcome. Starting from a harmless input, it triggered 4 of 4 Defects4J crash
bugs and 5 of 6 Vul4J vulnerabilities in 2-26 runs. Make this directed, test-seeded exploration on
Defects4J and Vul4J the main track of the thesis, with SA steering the search toward the fixed lines
or the vulnerable sink. Keep Spring REST apps from EMB as the second track and the OWASP Benchmark
as a soundness check. On these targets SA already cuts runs but costs more time than it saves;
making it pay off is the SA work, after about three weeks of executor and driver fixes, of which
this branch has the first.

## Probes at a glance

Five probes ran on 2026-11-24 on dev b59eae8 (the SV-COMP 2027 release) with niklas/dev of that day
merged, and cfg-extraction v0.3.1: first three tracks, then two bug benchmarks. They are feasibility
checks, with one or two runs per configuration, not an evaluation.

| Track | What ran | Best result | Effect of SA | Main blocker |
| --- | --- | --- | --- | --- |
| Defects4J v3.0.1, test-seeded | One bug from each of the 17 projects: trigger tests under the agent; the fixed method's parameters made symbolic, driven by a small seed driver or a passing JUnit test | 4 of 4 crash bugs triggered in 2-26 runs (4-54 s); every witness re-run on the fixed version, 0 false hits | Runs drop where the graph is right (6 to 2), but the extraction takes 16-36 s, longer than the whole search without SA (4-40 s); wrong entry overload in 4 of 16 graphs | 7 of 17 fixed methods have no parameter SWAT can make symbolic (objects, `CharSequence`); context loss in 9 of 17 |
| Vul4J, driver with a sink check | All 79 entries: 78 build, 66 PoV tests reproduce on JDK 17; 6 drivers of 20-40 lines with a harmless seed and an assert at the sink | 5 of 6 vulnerable versions found in 2-19 runs (2-22 s, CAS 84-142 s); no fixed version proven SAFE | `--sa-rank-distance` cut runs on 2 of 5 (19 to 2, 7 to 4) and was slower on CAS; pruning never changed a verdict | Context loss in the validation code the fixes add (regex, `split`, `Set.contains`); Z3 string queries at the 60 s timeout |
| Spring REST apps, HTTP mode | The October regression (6 configurations); 8 EMB apps; an SA graph for all 146 endpoints of 6 apps | Coverage of SWAT's requests (JaCoCo replay): rest-ncs 95.5 % lines / 89.9 % branches, rest-scs 74.7 / 71.4 %, restcountries 40.0 / 35.0 % | Helps on arithmetic endpoints: SAFE in 1-5 requests where the run without SA needs 17 or times out (two of these SAFE verdicts are not cross-checked). The optaplanner bug is found in 34 s with SA and not at all without | Database-backed apps stop after 1 request per endpoint; context loss in String methods, logging and exception constructors |
| Libraries through harnesses, sv-comp mode | 19 tasks over json-sanitizer, commons-lang3, commons-codec, commons-cli and jsoup: OSS-Fuzz harnesses, Defects4J differential pairs, one LLM-generated harness; 8 VIOLATION tasks (7 library bugs and an NPE found by random replay) | 1 of 8 violations found in every configuration, none of the others at 900 s, and nothing proved SAFE | `--sa-rank-distance` found Defects4J Lang-22 in 137 rounds; without it, it was not found in 900 s. On commons-lang3 the extractor costs 12-116 s and eats 15-50 % of the rounds | Path explosion over string inputs: even 2-character inputs are not exhausted |
| OWASP Benchmark (security) | A generator turns all 1023 command, SQL and path injection servlets into SV-COMP tasks, with sinks rewritten to asserts; 34 hand-picked tasks plus a random sample of 102 | Score (TPR - FPR) 0.76 on the 34 and 0.75 on the 102; 0 false positives, 0 false SAFE; 45 of 46 right where no environment blocker applies | None: verdicts and rounds are the same with and without SA, and the extractor adds 7-33 s per task | `URLDecoder` context loss (40 % of cases), Base64 and parameter-map lookups, Z3 on `indexOf`/`substring` (250-280 s per query) |

The probes confirm the earlier notes on real tools (swat-benchmarks RESULTS.md and HTTP_SA.md): Z3
string queries, unbounded inputs, unmodelled JDK methods and the callback rule block more than SA
can recover.

## What deploys, and which exploration works

Most real projects run under SWAT's agent once they run on JDK 17. What limits exploration is
whether the code under test takes an input SWAT can make symbolic, and whether its JDK calls keep
symbolic tracking.

**Deployability by target kind** (the agent needs JDK 17):

| Target kind | Runs on JDK 17 without SWAT | Runs under the agent, same outcome | Symbolic input possible | Cost of the agent |
| --- | --- | --- | --- | --- |
| Defects4J (17 projects, one bug each) | 17 of 17 trigger tests reproduce (Mockito needs `--add-opens`, JxPath a classpath fix) | 15 of 17; Closure and Jsoup halt on `MethodTooLargeException` | Fixed method's parameters: 16 of 17 run, 10 give symbolic branches | +1.6 s JVM start; tracking a whole test is 14x slower (median), up to 218x |
| Vul4J (79 entries, 51 projects) | 78 build; 66 of 71 runnable PoV tests reproduce, 11 of them only with `--add-opens` or JAXB | 59 of 69; 5 DoS tests time out from the slowdown, 3 hit a SWAT shadow-heap assertion, 2 crash | Attacker input as a parameter in 31 of 48 classified; 30 ran, 13 give symbolic branches | 2.7x median (quartiles 1.4x and 4.7x), at least 100x for 4 entries |
| Spring Boot apps (EMB) | 8 apps (JDK 8 apps need `--add-opens` and JAXB) | 8 of 8 with JAX-RS detection (on this branch), `-da` for the proxies and one class excluded | Endpoint parameters: rich on arithmetic and string apps, 1 request on database-backed ones | not measured |
| SV-COMP-format harnesses (libraries, OWASP) | yes | yes; the java-smt sort crash hit json-sanitizer and 5 OWASP tasks (fixed on this branch) | by construction (`Verifier.nondet*`) | not measured |

**Exploration styles:**

| Style | Inputs come from | Tried on | Result | SA now | SA later |
| --- | --- | --- | --- | --- | --- |
| Test-seeded: one method's parameters symbolic (`PARAMETER` + TargetDriver) | a seed driver or an existing test, whose values seed the first run | 4 Defects4J bugs, 6 Vul4J drivers | 4 of 4 bugs and 5 of 6 vulnerabilities triggered in 2-26 runs; no fixed version SAFE | Fewer runs (6 to 2; 19 to 2), but the extraction costs more than the search it saves | Changed-line and sink targets, entry by full signature, cheap cached extraction |
| An existing test as driver, its own asserts as oracle | the test | Defects4J Cli-32, Vul4J PoV tests | Good driver, bad oracle: mutated inputs break the test's asserts (false alarms on both fixed Vul4J versions tried) | none | none; check exceptions or sinks instead |
| Web endpoints (HTTP mode) | Spring endpoint parameters | 8 EMB apps | Deep on arithmetic and string apps; 1 request on database-backed ones | Per-endpoint SAFE in 1-5 requests (not all cross-checked) | Spring exception mapping as targets |
| SV-COMP-style harness | `Verifier.nondet*` in a written harness | libraries, OWASP | Verdicts on small code; 1 of 8 library violations, 2 with rank-distance | Little outside SV-COMP; rank-distance found Lang-22 | Cheaper extraction, slicing through library state |
| Observe whole test suites (`solver.mode=PRINT`) | nothing chosen; each test's path conditions are recorded | the deployment sweeps | Runs on 14 of 17 Defects4J and 67 of 69 Vul4J entries | none | Pick which tests and branches to explore toward a change (not tried) |

The test-seeded style needs no JUnit entry point in the graph: the trace starts at the symbolic
method, so the graph can start there too.

## Where SA made a difference

SA paid off where the executor can follow the code and the search has one target: arithmetic or
string endpoints, and a search for one specific bug or sink. Everywhere else it changed nothing or
cost rounds.

**Where it helped:**

- **Proofs on REST endpoints.** Under no-runtime-exception, rest-ncs triangle, bessj and remainder
  ended SAFE in 1, 3 and 5 requests. Without SA, triangle needed 17 requests, and bessj and
  remainder were still UNKNOWN at the time limit. The SAFE verdicts of bessj and remainder rest on
  pruning alone (the runs without SA lost context at `ResponseEntity.ok`) and were not
  cross-checked.
- **Finding an inserted bug.** opta-generator (optaplanner) is found in 33.8 s with SA and not in
  180 s without it, the same as in October.
- **Directed search for a library bug.** `--sa-rank-distance` flips the branches closest to the
  assert first and found Defects4J Lang-22 (`n = Integer.MIN_VALUE`) in 137 rounds, the same in both
  runs. The coverage order missed it at 900 s with and without SA. It lost another bug instead
  (`lang24-alpha`).
- **Fewer runs on the bug benchmarks.** Where the graph was right, runs to the bug dropped from 6 to
  2 (Defects4J Cli-32, JacksonCore-5). With rank-distance they dropped from 19 to 2 (Vul4J
  commons-io) and 7 to 4 (plexus-utils). In wall time SA still lost: every SA exploration took
  longer in total, with 16-36 s of extraction against 4-40 s for the whole search without SA.

**Where it did not:**

- **OWASP:** the cases are tiny servlets with one or two symbolic branches. Every unblocked safe
  case is SAFE in round 0, so pruning and slicing have nothing to cut.
- **Database-backed CRUD endpoints:** the input goes straight into a repository call, and every
  branch after it is concrete.
- **Libraries:**
  - Slicing marked 0-7 branches irrelevant: in a parser or a differential harness every decision
    feeds the asserted result.
  - The pre-check proved 0 of 25 tasks, because every task calls a JDK method outside its whitelist.
  - Pruning reached 0-39 % of branch sides, but where both configurations finished they needed the
    same number of rounds.
- **Cost:** the extractor ran 4.9 s (json-sanitizer) to 66 s (commons-lang3 `text.translate`, at its
  4 GiB heap cap) on its own, and up to 116 s with 17 tasks in parallel.

**What this means for the thesis.** Claim SA's benefit where the executor reaches the code: steering
the search to a fix or a sink, and proofs of "no 500" per endpoint. Report the rest as failure
analysis. The bug benchmarks give the cleanest measurement (runs and time to trigger, with and
without SA), but only once the extraction costs less than the runs it saves. Pick bugs that are hard
for the plain search: the 4 Defects4J bugs tried needed at most 26 runs without SA. Expect fuzzers
to win on breadth: random replay found two library bugs within seconds (an
`IllegalArgumentException` in commons-lang3 3.14.0, a `NullPointerException` in commons-cli 1.10.0)
that SWAT missed in 900 s. EvoMaster is likely to win on database-backed apps.

## Evaluation design

Run the bug-benchmark track first. Defects4J and Vul4J provide what the other tracks need written by
hand: the driver (their tests), the target (the fix or the vulnerable sink) and the ground truth
(trigger and PoV tests). Add the Spring track next. Keep OWASP as a soundness check that costs
almost nothing, because its generator already exists.

| Track | Benchmarks | Property | Measures | Compare with |
| --- | --- | --- | --- | --- |
| 1. Bug benchmarks (main) | Defects4J v3.0.1 bugs whose fixed method takes String, primitive or array parameters (the probe's extrapolation is 50-150 of 835, not measured); Vul4J entries whose attacker input is such a parameter (31 of 48 classified); the library harness pairs from the first probe | Reach the bug: an exception escaping the fixed method (crash bugs), an assert at the sink (Vul4J), or a differential check against the fixed version (wrong-value bugs) | Triggered or not, runs and time to trigger, extraction time separately; on fixed versions, SAFE or the cause of UNKNOWN; every witness re-run on the fixed version | Without SA, with SA, with SA and `--sa-rank-distance`; the benchmark's own trigger or PoV test; Jazzer or random inputs on the same drivers (not run yet) |
| 2. Spring REST apps (second) | EMB rest-ncs, rest-scs and restcountries (no database, deterministic); features-service as the one database-backed data point; SWAT's own personal-finance-engine and optaplanner apps with inserted bugs | no-runtime-exception with a 5xx check: a non-Error exception escapes the endpoint **and** the response is a 5xx (prototyped in the probe) | Distinct faults, deduplicated by endpoint, exception type and top frame; endpoints proven free of 500s; JaCoCo line and branch coverage of SWAT's requests; requests and time to each | EvoMaster on the same apps (EMB ships its drivers; not run yet); SWAT without SA; one SA feature off at a time |
| 3. OWASP Benchmark (check) | The 411 command, SQL and path injection cases without environment blockers; all 1023 once the JDK models exist | valid-assert through the sink rewrite: an attacker-controlled canary reaches the SQL, shell or file sink | TPR - FPR per category, UNKNOWN reported separately; no false SAFE | The Benchmark's published SAST and IAST scorecards (numbers not re-checked) |

**How to run it:**

- Use the same CPU limit for all runs you compare, and do at least 3 runs per configuration. The
  probes ran each configuration once, except the rank-distance run.
- For the ablations, use the harness flags: `--no-sa`, `--no-sa-slicing`, `--no-loop-summaries`,
  `--no-prepare-classes`, `--no-property-precheck`, `--sa-rank-distance`. Loop-state matching can
  only be turned off in the explorer (`--no-loop-state-matching`). Report SA's extraction time
  separately, because it counts against the budget.
- The library and OWASP tasks are in SV-COMP format, so JBMC, JLiSA, GDart and Java-Ranger can run
  them unchanged. They are cheap extra baselines, and tasks to offer to sv-benchmarks later.
- Never edit a config file or the suite while a run is live. A config change alters the
  class-preparation hash and stops every running task; one library run was lost this way.

## What to build first

**Update 2026-12-20:** branch `niklas/vul4j-action-items` (SWAT and cfg-extraction) does prerequisites
1-4 and 10 (without HTTP mode) and, from the SA list, sink call sites as targets, extractor and
executor agreeing on the code, the callback rule and the entry by descriptor. What changed, the
harness comparison and the Vul4J re-runs: [vul4j README, section 9](vul4j/README.md#9-follow-up-the-action-items-on-branch-niklasvul4j-action-items-2026-12-17-to-12-20).

First fix what blocks the tracks; none of it is SA. The bug-benchmark track needs items 1-4, 8 and
10, about three weeks. The Spring track needs items 5-7 and 9, about two more. Then build the SA
work that the thesis can claim. The efforts are the probes' estimates for one person who knows the
code, made before the fixes on this branch; the last column says what those fixes cover.

**Prerequisites** (executor and driver, in this order):

| # | Change | Tracks unblocked | Effort | Done on this branch |
| --- | --- | --- | --- | --- |
| 1 | A clean test driver: PARAMETER mode feeds the solved inputs into the next run; escaped String and char assignments; the explorer port passed through; UNKNOWN instead of SAFE by default; crashed runs not silently dropped; an exception-escape or sink oracle with replay on the fixed version | bug benchmarks | about 1 week, with items 2 and 3 | All but the oracle: PARAMETER injection, escaping, the explorer port, UNKNOWN by default, runs without a trace; `--violation-marker` is a first step to the oracle |
| 2 | Leave a method uninstrumented on `MethodTooLargeException` (it hit Closure, Jsoup, 4 Vul4J entries, proxyprint and commons-lang3); JAX-RS endpoint detection | all | 0.5-1 day | JAX-RS detection |
| 3 | Fix the java-smt crash on Z3 string and char sorts in `DTOBuilder.hasImpreciseSymbol`, and keep SWAT's internal errors out of the target program (`exitOnError=false` rethrows them into the test) | all | 1 day | The java-smt crash |
| 4 | PARAMETER mode for more parameter types: object arrays (`NoSuchMethodError` on `liftValue(T[])`), interface types (`ClassFormatError`), null objects (`liftClass` assertion), `String[]` in the trace; and the executor errors on object-heavy code (`UNPACK_INVOKE_PARAMETER` on `Object[]`, `[VALUE FETCH] Addresses must match`) | bug benchmarks | not estimated; the executor errors are not analysed | |
| 5 | HTTP driver: a request without a trace marks its branch as diverged instead of explored; path segments without control characters | Spring | 1 day | The no-trace rule; path segments without `/` (a NUL still costs a request: Tomcat answers 400) |
| 6 | Spring proxies: mask CGLIB and javassist frames like SWAT helpers; fix the `PlaceHolder` assertion | Spring | 2-3 days | |
| 7 | Executor support for the 5xx property: report an exception's RuntimeException/Error kind and the response status; deduplicate faults | Spring | 1-1.5 days | |
| 8 | Models that stop false context loss: exception constructors with a symbolic message (the only cause in 4 of 9 Defects4J cases), `StringWriter`, `String.toLowerCase`/`split`/`replaceAll`, indy string concatenation, `Objects.requireNonNull`, `codePointAt`, `Set.contains`; logging and `ResponseEntity.ok` as sinks. Regex and the URL codecs (Vul4J) come later: regex is large | all | 3-5 days for the first set | |
| 9 | Generate request templates from OpenAPI, with an executor map from endpoint to input uid, so that all endpoints of an app run unattended | Spring | 2-3 days | |
| 10 | Solver rlimit and resource budget in HTTP mode and in the test driver; standard `--add-opens` and JAXB flags for old projects | all | 1 day | Run timeout and time limit in TargetDriver; since then `--solver-rlimit`/`--solver-timeout` in TargetDriver and the standard set (`symbolic-explorer/driver/jdk17-compat.args`, TargetDriver's `--jdk17-compat`); HTTP mode not yet |
| 11 | OWASP models: `URLDecoder.decode`, `String.getBytes` and Base64, `Map<String,String[]>` parameter lookups | OWASP | a few days | |

**SA work that is thesis content** (Niklas's side, cfg-extraction and the walk):

1. **Target kinds for directed search** (the core of the bug-benchmark track): "changed lines"
   (graph nodes whose line falls in a patch hunk) and sink call sites (SQL, shell, file, URL
   building), combined with `--sa-rank-distance`. Changed lines are small to medium work in the
   extractor, which already knows lines. Sinks as a rewrite step take 1-2 weeks, plus days for a
   separate property; CLAUDE.md's target design already plans for them. Today's stand-ins are the
   `@Target` user fact or an inserted assert, not yet tried on Defects4J.
1. **Extraction that costs less than the runs it saves** (medium). Today it takes 16-36 s per bug,
   against a whole search of 4-40 s without it:
   - choose the entry by full method descriptor (4 of 16 graphs got the wrong overload by name);
   - treat test frameworks (JUnit, TestNG) as library code: their 27-2153 callbacks swamp the
     targets;
   - analyse only code reachable from the entry, and cache the graph per bug or library version;
   - survive library classes that cannot be converted (JacksonDatabind aborted), and give the
     extractor more heap.
1. **Precise targets for the 5xx property** (3-5 days): Spring's exception mapping in
   cfg-extraction, covering `@ExceptionHandler`, `@ControllerAdvice`, `@ResponseStatus`,
   `ResponseStatusException` and JAX-RS `ExceptionMapper`. Exceptions mapped to a 4xx are then not
   targets.
1. **Extractor and executor must agree on the code** (medium): on OWASP the extractor expanded
   commons-codec, which the executor does not instrument; on Vul4J ESAPI it did not expand an
   inherited call (`Codec.containsCharacter`). Both desynced the walk.
1. **Callback rule** (small to medium): it multiplies the targets 9-137x on the Vul4J drivers. Count
   only callbacks reachable from the entry, and add a built-in `nocallback` list or library facts
   for JDK classes.
1. **Smaller:** interface calls on library types (`CharSequence` receivers that are Strings) lose
   the walk in `createNumber`.
1. **Research-sized:** slicing through library state (`g:lib` split by type family, the next step
   named in RESULTS.md), taint-aware relevance, and loop summaries over strings. None of these makes
   a fixed version SAFE by itself: that also needs the JDK models and solver work above.

Loop-state matching is unsound across HTTP requests, because state outside the request survives
between them. It must be scoped per request before an HTTP evaluation turns it on.

## SWAT bugs the probes found

Two bugs gave false SAFE verdicts, in HTTP mode and in the test driver; both are fixed on this
branch. The others crash runs, change test outcomes or lose information. The
[README](README.md#fixes-on-this-branch) lists the commits.

| Bug | Seen in | Effect | State |
| --- | --- | --- | --- |
| A request that never reaches the endpoint (empty or NUL path segment, missing auth, Bean Validation) leaves no trace, but its branch counts as explored | rest-scs pat and costfuns, proxyprint pricetable | **False SAFE** | Fixed (`899abc2`) |
| TargetDriver's verdict defaults to SAFE, and a run that crashes silently drops its solution (here: an unescaped lone surrogate in a String assignment) | Defects4J Lang-51 | **False SAFE** | Fixed (`c352667`, `da8ba3f`) |
| PARAMETER mode never feeds solved inputs into the next run (`addAssignment=false`; assignments read only under ANNOTATION) | every test-seeded exploration | The search repeats its seed | Fixed (`5989039`) |
| A char assignment is parsed from the explorer's char code as text (`37` becomes `'3'`) | Vul4J ESAPI | Wrong input in every char run (also in annotation mode) | Fixed (`c352667`) |
| PARAMETER mode on other parameter types: object arrays (`NoSuchMethodError liftValue(T[])`), interface types (`ClassFormatError`), null objects (`liftClass` assertion) | JxPath, several Vul4J entries | Crash | Open |
| Executor internal errors on object-heavy code: `UNPACK_INVOKE_PARAMETER` on `Object[]`; `[VALUE FETCH] Addresses must match`, which `exitOnError=false` rethrows into the test. On Struts 27 it looped and wrote 70 GB of error log in 20 minutes | Mockito; 2 Vul4J crashes, 3 changed outcomes | Crash, wrong test outcome, disk flood | Open |
| java-smt `UnsupportedOperationException: Unexpected state` in `Z3FormulaCreator.getFormulaTypeFromSort` on a string or char sort, raised from `DTOBuilder.hasImpreciseSymbol` | 5 of 34 OWASP tasks; every json-sanitizer round | Executor crash, run ends UNKNOWN | Fixed (`2210c88`): symbols read from the SMT-LIB dump |
| `MethodTooLargeException` while instrumenting | Closure, Jsoup, 4 Vul4J entries, proxyprint `AdminController.seed`, commons-lang3 `EntityArrays.<clinit>` | The agent halts | Open; the probes excluded the class |
| Spring CGLIB proxies are generated in the app's package and get instrumented | features-service | Crash with `-ea` (`PlaceHolder` assertion in `ShadowContext.fetchArguments`); otherwise the SA walk desyncs | Open; workaround: `-da` for SWAT's own packages |
| Extractor: entry matched by method name only; aborts on a library class it cannot convert; does not expand an inherited call | 4 Defects4J graphs; JacksonDatabind; Vul4J ESAPI | Wrong graph (the walk is lost, which is safe), no graph, or a desync | Open |
| JAX-RS endpoints are not detected (the shadow jar also relocates the jakarta annotation prefix) | features-service, restcountries | Endpoints are skipped | Fixed (`2d1ca40`) |
| The explorer does not stop at the CPU deadline after round 54 ("did not stop within 10 s") | commons-cli LLM-generated harness, all 6 runs | The run is killed instead of ending UNKNOWN | Open; cause not found |
| One `isCreatable` branch diverges: its solution does not reach the side it was solved for | every Lang-24 run | Blocks the only library task that was explored to the end | Open; not analysed |

## Open questions

- [ ] Who builds the prerequisites: Niklas, or someone else in parallel? The answer decides how many
      tracks fit the thesis.
- [ ] How many Defects4J bugs suit test-seeded exploration? 50-150 of 835 is the probe's
      extrapolation from 17 projects.
- [ ] Does SA pay off on bugs the plain search finds hard? The 4 Defects4J bugs tried needed at most
      26 runs without SA, and changed-line targets were not tried yet.
- [ ] How far ahead are EvoMaster (on the EMB core set) and Jazzer (on the library harnesses and the
      Vul4J drivers)? Neither was run.
- [ ] Seven library SAFE labels rest on random replay and partial enumeration, not proof:
      json-sanitizer denylist and idempotence (`_true`), escapeHtml, Fraction, the codec language
      encoders, the commons-cli parser and jsoup `clean`.
- [ ] Is the commons-cli 1.10.0 NPE in `DefaultParser.handleLongOptionWithEqual` a library bug or a
      misuse by the generated harness?
- [ ] How much do results vary between runs? Each configuration ran once or twice, on a machine at
      load 50-60.
- [ ] The OWASP scorecard figures for other tools were not checked against the Benchmark's project
      pages.

## Probe material

Each probe has its own directory here, with its report, scripts, drivers and result tables; the
work directories (checkouts, builds, run logs) are not in the repository.

- [`defects4j/`](defects4j/README.md): the bug list, the JUnit runner, the seed drivers, the
  sweep and exploration scripts, and the results of the sweep, the graphs and the explorations.
- [`vul4j/`](vul4j/README.md): the build and run scripts for all 79 entries, the deployability
  matrix, the six drivers with sink checks, and the explorations. In a fresh setup
  `vul4j checkout` silently skips the benchmark's own patches (entries 12, 35, 67, 71 and 72);
  the report says how to apply them.
- [`spring/`](spring/README.md): the EMB run scripts and job files, the SWAT configs, the JaCoCo
  replay, the SA sweep over all endpoints, the October regression script, and the probe's whole
  SWAT patch, including the 5xx oracle that is not on this branch.
- [`libraries/`](libraries/README.md): the tasks in SV-COMP format, the Jazzer
  `FuzzedDataProvider` adapter over `Verifier.nondet*`, a random-backed twin for ground-truth
  replay, and the summary scripts. The libraries themselves are downloaded by a script.
- [`owasp/`](owasp/README.md): the generator (`gen.py`), the servlet, SQL and Spring mocks and the
  sink stubs. The Benchmark (GPL-2.0) is not copied; the generator reads it from a checkout.
