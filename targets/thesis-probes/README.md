# SWAT on larger projects: probes for the thesis

After SV-COMP 2027, Niklas's master thesis moves from SV-COMP tasks to real Java projects. The
question is how SWAT, with the static pre-analysis work (pruning, slicing, loop summaries,
loop-state matching, the pre-check, class preparation, user facts), does on them. Five feasibility
probes looked at that on 2026-11-24. This directory holds what came out of them:

- [`recommendations.md`](recommendations.md): the conclusions, an evaluation design, what to
  build first and the SWAT bugs the probes found. Read it first.
- One directory per probe, each with its report (`README.md`), its scripts and drivers, and a
  "Files" section at the end that says how to run them.
- The SWAT fixes the probes needed are commits on this branch (below).

The probes are feasibility checks with one or two runs per configuration, not an evaluation.

## The probes

| Directory | Targets | How SWAT ran | Main result |
| --- | --- | --- | --- |
| [`defects4j/`](defects4j/README.md) | Defects4J v3.0.1, one bug from each of the 17 projects | Test-seeded: the fixed method's parameters made symbolic (`PARAMETER` transformer, TargetDriver), started from a seed driver or a JUnit test | 15 of 17 projects run under the agent unchanged; 4 of 4 crash bugs triggered in 2-26 runs |
| [`vul4j/`](vul4j/README.md) | Vul4J (all 79 entries) | As Defects4J, with a small driver per vulnerability that asserts at the vulnerable call | 59 of 69 PoV tests keep their outcome under the agent; 5 of 6 vulnerabilities found; no fixed version proven SAFE |
| [`spring/`](spring/README.md) | 8 Spring Boot apps from the EvoMaster Benchmark (EMB) | HTTP mode, with a prototype of a "no 5xx" property | Deep exploration on arithmetic and string apps, one request per endpoint on database-backed ones |
| [`libraries/`](libraries/README.md) | json-sanitizer, commons-lang3, commons-codec, commons-cli, jsoup | SV-COMP mode through harnesses (OSS-Fuzz, Defects4J differential pairs) | 1 of 8 bugs found in every configuration, a second (Lang-22) only with `--sa-rank-distance`; nothing proved SAFE |
| [`owasp/`](owasp/README.md) | OWASP Benchmark, command, SQL and path injection | SV-COMP mode, sinks rewritten to asserts by a generator | Score 0.75-0.76, no false SAFE; SA changes nothing there |

## Where things stand

- **Main track: the bug benchmarks.** Defects4J and Vul4J supply the driver (their tests), the
  target (the fixed lines or the vulnerable call) and the ground truth. The style that works is
  test-seeded exploration of one method, not a whole-program harness.
- **Second track: Spring REST apps** from EMB under HTTP mode, with "an exception escapes the
  endpoint and the response is a 5xx" as the property and EvoMaster as the baseline.
- **OWASP Benchmark:** a cheap soundness check, not a track.
- **Library harnesses:** not a track of their own; their differential pairs join the first track.
- **SA today** cuts the number of runs (6 to 2 on two Defects4J bugs, 19 to 2 on a Vul4J entry),
  but building the graph takes longer than the whole search without it. The SA work the thesis
  can claim follows from that: "changed lines" and sink call sites as target kinds, the entry
  method chosen by descriptor, test frameworks treated as library code, and an extraction that
  is cheap enough to pay off. Details in [`recommendations.md`](recommendations.md#what-to-build-first).
- **Not done yet:** the baselines (EvoMaster, Jazzer), repeated runs, and changed-line targets.

## Fixes on this branch

The probes needed these changes to SWAT. Each is one commit on this branch
(`git log origin/dev..thesis/larger-projects`); its message says what the bug was and how a probe
hit it.

| Commit | Fix | Found by |
| --- | --- | --- |
| `899abc2` | HTTPDriver rules out SAFE when a request never reaches the endpoint (no trace: 404, 400, 401); string inputs in a path segment are non-empty, not `.` or `..`, and free of `/`. Was a **false SAFE**. | Spring (rest-scs `pat`, `costfuns`) |
| `5989039` | PARAMETER mode injects the explorer's solved inputs. Before, every run repeated the seed. | Defects4J, Vul4J |
| `c352667` | String assignments are escaped like SV-COMP inputs (a lone surrogate or NUL could not go on the command line), and a char assignment is passed by its code (`37` was read as `'3'`). | Defects4J (Lang-51), Vul4J (ESAPI) |
| `da8ba3f` | TargetDriver ends UNKNOWN unless every symbolic branch was tried and UNSAT, without context loss, precision loss or SA desync; a run without a trace rules out SAFE instead of hanging the explorer. Was a **false SAFE**. | Defects4J (Lang-51) |
| `77b7935` | TargetDriver options for real targets (table below). | Defects4J, Vul4J |
| `2210c88` | `DTOBuilder.hasImpreciseSymbol` no longer crashes on Z3's Char sort: the symbols are read from the constraint's SMT-LIB dump. | libraries (json-sanitizer), OWASP |
| `2d1ca40` | JAX-RS resource methods (javax and jakarta) and `@PatchMapping` are endpoints in HTTP mode. | Spring (features-service, restcountries) |

The probe scripts in `defects4j/` and `vul4j/` are kept as they ran: they pass TargetDriver's
settings as environment variables, which the probes' patched driver read. On this branch they are
options:

| Probe variable | Option | Default |
| --- | --- | --- |
| `SWAT_XMX` | `--jvm-heap` | `32g` |
| `SWAT_EXTRA_JVM` | `--jvm-args` | none |
| `SWAT_TARGET_ARGS` | `--target-args` | none |
| `SWAT_RUN_TIMEOUT` | `--run-timeout` (kills the run; the exploration ends UNKNOWN) | no limit |
| `SWAT_VIOLATION_MARKER` | `--violation-marker` | a failed exit with an `AssertionError` |
| `SWAT_MAX_ITER` | `--max-iterations` | 150 |
| `SWAT_TIME_LIMIT` | `--time-limit` | no limit |
| (5 s, fixed) | `--sa-timeout` | 120 s |

A value that starts with `-` needs the `=` form: `--jvm-args='-Dfoo=1 -ea'`. `-jp` (java path),
`-p` (explorer port) and `--search-order` now reach the executor and the branch selection; the
probes' `-Dinstrumentation.parameter.assignments=true` is no longer needed.

**Checked on this branch** (executor unit and agent tests, explorer unit tests: no new failures).
The probes' results came out again:

| Check | Result | In the probe |
| --- | --- | --- |
| Defects4J Lang-51 | VIOLATION in run 25 (`"TRU"`); the fixed version returns `false` | 26 runs; a false SAFE before the escaping fix |
| Defects4J JacksonCore-5 | VIOLATION in run 6; the fixed version returns -1 | 6 runs |
| Defects4J Cli-32 | VIOLATION in run 6 (an int-overflow input) | 6 runs |
| Vul4J 42 (plexus-utils), vulnerable | VIOLATION in run 7 | run 7 |
| Vul4J 44 (ESAPI), vulnerable / fixed | VIOLATION in run 2 (char `%`) / exhausted after 15 runs, UNKNOWN through context loss | run 2 / 15 runs |
| rest-scs `pat` (HTTP) | UNKNOWN at the 150 s limit, 486 requests (33 without a trace: a NUL in the path) | false SAFE after 2 requests |

JAX-RS detection is checked by a unit test only; no JAX-RS app was run on this branch.

**Not fixed** (details in [`recommendations.md`](recommendations.md#swat-bugs-the-probes-found)):
`MethodTooLargeException` halts the agent; Spring's CGLIB proxies crash the executor or desync the
walk; PARAMETER mode on object arrays, interface types and null objects; executor internal errors
on object-heavy code (on Struts one looped and filled the disk with its log); the extractor picks
the entry by name; the explorer does not stop at the CPU deadline in one library task; one
`isCreatable` branch diverges. The 5xx oracle of the Spring probe is a prototype and not on this
branch (`spring/patches/probe-swat.diff`).

## Versions

- The probes ran on dev b59eae8 (the SV-COMP 2027 release) with niklas/dev of 2026-11-24 merged,
  and cfg-extraction v0.3.1.
- This branch starts from dev 8cf27e4 (2026-11-27), which is that tree plus seven commits
  (loop-state matching with arrays, a diamond's scratch locals left out of the merge,
  cfg-extraction v0.3.2, a test and docs). It does not have niklas/dev's later commits; it merges
  into niklas/dev of 2026-12-07 (93c3c38) without conflicts. The fixes touch the drivers and the
  executor's input injection, not the SA code.

The Vul4J action items (executor, TargetDriver, extractor, sinks) followed on branch
`niklas/vul4j-action-items`; see [`vul4j/README.md`, section 9](vul4j/README.md#9-follow-up-the-action-items-on-branch-niklasvul4j-action-items-2026-12-17-to-12-20).

## Working from here

- Read [`recommendations.md`](recommendations.md), then the report of the track you start with.
  The reports have the numbers and the reasons behind each recommendation; the open questions
  are at the end of the recommendations.
- Reuse the probe scripts rather than starting over. They are kept as they ran, with absolute
  paths replaced by variables at the top. The work directories (benchmark checkouts, builds,
  run logs; about 31 GB) are not in the repository: the scripts recreate them. Run from a copy,
  set `SWAT_DIR` to the SWAT checkout and `PROBE_DIR` to the copy; the defaults assume the scripts
  sit inside the repository.
- Rule out false SAFE before reporting any result of a mode. The two causes the probes found are
  fixed on this branch; the other bugs are listed in
  [`recommendations.md`](recommendations.md#swat-bugs-the-probes-found).
- For measurements: the same CPU limit for every run you compare, at least three runs per
  configuration, and the extraction time reported on its own.
