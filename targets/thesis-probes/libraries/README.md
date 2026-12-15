# Probe: libraries driven through harnesses (SV-COMP mode)

Can SWAT with the SA work say something useful about real Java libraries that run through
fuzzing-style harnesses in SV-COMP mode, and does SA change the outcome? The probe ran on
2026-11-24 on dev b59eae8 (the SV-COMP 2027 release) with niklas/dev of that day merged, and
cfg-extraction v0.3.1. It is a feasibility probe with one run per configuration (two for one), not
an evaluation. It follows the earlier attempt with getopt and opencsv
(`../../sv-comp/swat-benchmarks/RESULTS.md`, "Real tools (step 4)"). Run logs are not included.

## Summary

- **Built:** 19 tasks over five libraries (json-sanitizer, commons-lang3, commons-codec,
  commons-cli, jsoup) from OSS-Fuzz harnesses, Defects4J differential pairs and one LLM-generated
  harness; 8 are VIOLATION tasks (7 library bugs and an NPE that random replay found through the
  LLM-generated harness). Also 6 restricted-alphabet variants with exhaustive ground truth and 9
  short-bound variants.
- **Verdicts:** in 300 s SWAT found 1 of the 8 violations (`lang19-unescape_false`, 5 rounds, with
  and without SA) and proved nothing SAFE, in all four configurations; at 900 s it found none of
  the other 7. `--sa-rank-distance` found Defects4J Lang-22 in 137 rounds (both runs), which neither
  `sa` nor `nosa` found in 900 s. Plain `sa` found one restricted-alphabet bug
  (`lang24-alpha_false`) that `nosa`, `sanocb` and `sard` missed. No false verdict.
- **SA works on library code but rarely pays:** the graph loaded for every task with 0 desyncs,
  pruned 0-35 % of the sides and sliced almost nothing; the pre-check proved nothing. On
  commons-lang3 the extractor takes 12-66 s alone and 30-116 s under parallel load (10-35 % of the
  budget), so `sa` runs 15-50 % fewer rounds than `nosa`.
- **Closest to SAFE:** `isCreatable` (length <= 2) and `NumericEntityUnescaper` (length <= 3) were
  explored to the end in 60-62 rounds and stayed UNKNOWN only because of one divergent branch and
  the `StringWriter` context loss.
- **Blockers** (tasks hit, of 19): path explosion over string inputs (17), SA extraction cost (13),
  context loss in JDK calls (10), the callback rule (8, small effect), Z3 string queries of
  30-810 s (6), executor crashes, executor cost in static initialisers.
- **Recommendation:** differential or property harnesses around known bugs, with an explicit, small
  input domain, under valid-assert, 20-30 tasks; evaluate `--sa-rank-distance` for such
  single-assert tasks; first fix the executor crashes, the `StringWriter` and exception context
  loss, and the SA cost on large libraries. User facts would matter only as library facts
  (`nocallback`).

## 1. Setup

- SWAT as above with the java-smt fix (section 5), Z3 5.3.1 (harness venv), JDK 17. The libraries
  are Java 8 bytecode; the harnesses are compiled with `javac --release 8 -g:source,lines`.
- Every run: `--mode parallel --no-witness --search-order coverage --testcase-timeout-s 300
  --workers 17` (6-7 workers for the subsets), on 24 cores shared with another probe.
- `cfg/lib-sv-comp.cfg` and `cfg/lib-sv-comp-noSA.cfg` are `sv-comp.cfg` and `sv-comp-noSA.cfg`
  without `org/apache` and `com/google` (json-sanitizer is `com.google.json`) in
  `instrumentation.excludePackages`, so that the libraries are instrumented, and with
  commons-lang3's `text/translate/EntityArrays` excluded (B6); `--config-file` takes them by
  absolute path. The extractor needed no change: it treats every
  class on the classpath but Z3's jar as application code (graphs of 295-14733 nodes).
- The libraries are unpacked jars (`../libs/<lib>/` in the `.yml`): class preparation rewrites only
  directory entries, so with a jar the extractor would see unprepared classes while the agent
  rewrites them at load time (an instrumented library jar in `input_files` is not tested; the OWASP
  probe lists one that is not instrumented).
- Do not edit a config file or the suite during a run: one `sa` run is invalid because a config
  edit changed the class-preparation config hash and stopped every running task ("prepared with
  config X, but this agent uses config Y").

**Jazzer adapter** (`bench/java/libs/jazzer-api/`): a `FuzzedDataProvider` with Jazzer's method
names (`consumeBoolean/Byte/Char/Int/Long`, `consumeInt(min,max)`, `consumeString(max)`,
`consumeRemainingAsString`, `consumeAsciiString`, `remainingBytes`, `pickValue`), backed by
`Verifier.nondet*`. Each consumed String is a fresh `Verifier.nondetString()` with
`Verifier.assume(s.length() <= min(max, bound))`, where the bound is the task's
(`new FuzzedDataProvider(bound)` in `Main`). Each consume is independent, unlike Jazzer's single
byte stream, so `remainingBytes()` returns the bound. OSS-Fuzz harnesses compile against it
unmodified; `FuzzerSecurityIssueHigh/Medium` are stubs. A random-backed twin with the same
semantics (`replay/provider/`) replays the harnesses concretely for ground truth.

### Tasks

| suite/task | library | harness | property | expected | ground truth |
|---|---|---|---|---|---|
| `jsan/denylist_false` | json-sanitizer 1.2.1 | OSS-Fuzz `DenylistFuzzer` | valid-assert | VIOLATION | CVE-2021-23899 (fixed in 1.2.2); shortest input `"]\]>` → `"]]>"` (5 chars), found by enumeration |
| `jsan/denylist_true` | json-sanitizer 1.2.2 | same | valid-assert | SAFE | believed (fix release); nothing found by exhaustive enumeration over 11-char alphabets to length 6 |
| `jsan/idempotence_false` | json-sanitizer 1.2.2 | OSS-Fuzz `IdempotenceFuzzer` | valid-assert | VIOLATION | `"-\->` → `"-->"`, which sanitizes again to `"--\u003e"` (found by enumeration; fixed in 1.2.3) |
| `jsan/idempotence_true` | json-sanitizer 1.2.3 | same | valid-assert | SAFE | believed, as above |
| `lang/lang1-createnumber_{false,true}` | commons-lang3 3.14.0 | differential: `createNumber` against a copy with Defects4J Lang-1 put back (`_true`: an identical copy) | valid-assert | VIOLATION / SAFE | witness `#80000000` checked concretely; `_true` by construction |
| `lang/lang24-iscreatable_{false,true}` | commons-lang3 | differential, Defects4J Lang-24 (`isCreatable`) | valid-assert | VIOLATION / SAFE | witness `1.L` checked; `_true` by construction |
| `lang/lang22-fraction_{false,true}` | commons-lang3 | differential, Defects4J Lang-22 (`Fraction.getReducedFraction`, gcd), two nondet ints | valid-assert | VIOLATION / SAFE | witness `(Integer.MIN_VALUE, 2)` checked; `_true` by construction |
| `lang/lang19-unescape_false` | commons-lang3 | `NumericEntityUnescaper.translate(s)` with Defects4J Lang-19 put back, length <= 8 | no-runtime-exception | VIOLATION | `"&#"` → StringIndexOutOfBoundsException, checked |
| `lang/lang19-unescape_true` | commons-lang3 3.14.0 | same on the fixed class, length <= 8 | no-runtime-exception | SAFE | by argument (below) |
| `lang/lang-entity-latent_false` | commons-lang3 3.14.0 | same, length <= 10 | no-runtime-exception | VIOLATION | `"&#1114112;"` → `Character.toChars` throws IllegalArgumentException: a latent bug of the current release, found while building the probe, checked concretely |
| `lang/escapehtml-fuzzer_true` | commons-lang3 | OSS-Fuzz `EscapeHtmlFuzzer` | valid-assert | SAFE | escapeHtml3/4 always escape `<` (believed) |
| `lang/fraction-fuzzer` | commons-lang3 | OSS-Fuzz `FractionFuzzer` | no-runtime-exception | SAFE | believed: no crash in 3M random replays at the same bound |
| `codec/language-fuzzer` | commons-codec 1.17.0 | OSS-Fuzz `LanguageStringEncoderFuzzer` | no-runtime-exception | SAFE | believed: no crash in 1M random replays |
| `cli/parser-fuzzer` | commons-cli 1.8.0 | OSS-Fuzz `ParserFuzzer` | no-runtime-exception | SAFE | believed: no crash in 3M random replays |
| `cli/drag-parser` | commons-cli 1.10.0 | LLM-generated harness for `DefaultParser.parse`, 514 lines, strings <= 3 (not included, see "Files") | no-runtime-exception | VIOLATION | NullPointerException in `DefaultParser.handleLongOptionWithEqual` (`options.getOption(key)` returns null for a long option whose name starts with `-`), found by random replay after 1824 runs; library bug or harness misuse not assessed |
| `jsoup/clean_true` | jsoup 1.17.2 | `Jsoup.clean(s, Safelist.basic())` must not contain `<script`, length <= 8 | valid-assert | SAFE | believed |
| `jsan/{denylist,idempotence}-alpha_{false,true}` | json-sanitizer | the OSS-Fuzz harnesses with every char from `"\<>/!-]sc` (10 chars), length <= 6 | valid-assert | VIOLATION / SAFE | **exhaustive**: all 1.1M strings checked per version |
| `lang/lang24-alpha_{false,true}` | commons-lang3 | Lang-24 differential, chars from `0-9.eELlxX-+fd`, length <= 5 | valid-assert | VIOLATION / SAFE | witness `1.L`; `_true` by construction |

`lang19-unescape_true` is SAFE for length <= 8: the only throwing operations are the `charAt`s,
which the fixed bounds checks guard, `Integer.parseInt` (NumberFormatException is caught) and
`Character.toChars`, which throws only above 0x10FFFF; that needs 7 decimal digits (`&#1114112`)
or 6 hex digits (`&#x110000`), i.e. 9 characters.

The Defects4J bugs are put back into the 3.14.0 classes (the Defects4J `src.patch` reversed by
hand, the class renamed), not taken from the original buggy commits. The differential `_true`
tasks compare 3.14.0 with an identical renamed copy: SAFE by construction, so they measure whether
SWAT can exhaust the function's paths at the bound.

The LLM-generated harness is one of 9 for 6 libraries (antlr4, commons-cli, gson, guava
`HostAndPort.fromString`, jackson `readTree`, jsoup `parse`), all large (200-500 lines, many
`consume*` calls, lambdas, `pickValue`). The commons-cli one compiles unmodified against the
adapter once `pickValue` is added.

### Configurations

| config | options | run |
|---|---|---|
| `sa` | `--sa-no-runtime-exception --config-file cfg/lib-sv-comp.cfg` | `run_20261124_095346`; alpha `_101850` |
| `nosa` | `--no-sa --no-loop-summaries --no-property-precheck --config-file cfg/lib-sv-comp-noSA.cfg` | `run_20261124_094834` (`cli` from `_101433`); alpha `_102259` |
| `sarl` / `nosarl` | the same with `--solver-rlimit 25000000` (about 10 s per first query) | `_100004` / `_100629` |
| `sa`/`nosa`, 900 s | `--testcase-timeout-s 900`, the 7 VIOLATION tasks not found at 300 s | `_102703` / `_104107` |
| `sanocb` | `sa` + `--sa-no-callback-targets` (unsound; upper bound on pruning) | `_105529`; alpha `_110330` |
| bound sweep | `sa`/`nosa` on SAFE tasks with smaller bounds (`bench-bound/`) | `_110747` / `_111137` |
| `sard` | `sa` + `--sa-rank-distance`, the 10 VIOLATION tasks other than `lang19`, twice | `_111548`, `_112026` |

## 2. Results

300 s CPU per task (the explorer stops at 280 s). Cells: verdict (VIOL, SAFE, UNK for UNKNOWN),
rounds, (wall s). From the `sa` run: "SA s" is the `static_pre_analysis` stage and "nodes" the
graph's `totalNodes`; "pruned/branches, masked, lost" comes from the last `[DFS] Walk` line;
"slowest query" is the longest single `[SOLVER]` check ("unknown": interrupted by the deadline).

| task | exp | sa | nosa | sarl | nosarl | ctx loss | SA s / nodes | pruned/branches, masked, lost (sa) | slowest query (sa) |
|---|---|---|---|---|---|---|---|---|---|
| cli/drag-parser (nre) | VIOL | UNK 54 (272.6) | UNK 54 (250.2) | UNK 54 (275.0) | UNK 54 (276.6) | yes | 25.6 / 3077 | 50/1660, 253, 0 | 0.3 s (sat) |
| cli/parser-fuzzer (nre) | SAFE | UNK 153 (236.2) | UNK 160 (165.7) | UNK 148 (241.3) | UNK 178 (229.1) | yes | 18.3 / 1725 | 60/5484, 917, 2 | 2.2 s (unsat) |
| codec/language-fuzzer (nre) | SAFE | UNK 65 (273.7) | UNK 48 (285.5) | UNK 61 (271.8) | UNK 67 (286.3) | yes | 36.7 / 7602 | 139/37959, 36654, 4 | 30.0 s (sat) |
| jsan/denylist_false | VIOL | UNK 26 (258.8) | UNK 26 (271.2) | UNK 56 (237.1) | UNK 46 (261.7) | no | 4.8 / 1427 | 95/1492, 366, 0 | 223.1 s (unknown) |
| jsan/denylist_true | SAFE | UNK 24 (277.9) | UNK 27 (272.5) | UNK 24 (280.7) | UNK 77 (252.0) | no | 17.8 / 1631 | 85/1402, 367, 0 | 207.4 s (unknown) |
| jsan/idempotence_false | VIOL | UNK 157 (247.3) | UNK 172 (239.5) | UNK 152 (250.9) | UNK 172 (203.4) | no | 18.4 / 1572 | 652/18576, 4282, 0 | 9.7 s (unsat) |
| jsan/idempotence_true | SAFE | UNK 139 (166.7) | UNK 172 (237.0) | UNK 141 (168.6) | UNK 172 (203.7) | no | 4.9 / 1590 | 580/16448, 3791, 0 | 7.0 s (unsat) |
| jsoup/clean_true | SAFE | UNK 1 (240.8) | UNK 1 (274.3) | UNK 1 (241.3) | UNK 1 (276.7) | no | 71.2 / 14733 | - | - |
| lang/escapehtml-fuzzer_true | SAFE | UNK 43 (238.9) | UNK 70 (249.5) | UNK 47 (241.7) | UNK 72 (248.6) | yes | 93.6 / 975 | 43/7766, 6965, 0 | 0.0 s (sat) |
| lang/fraction-fuzzer (nre) | SAFE | UNK 12 (254.1) | UNK 12 (277.7) | UNK 13 (260.0) | UNK 13 (275.0) | yes | 33.5 / 979 | 0/63, 13, 0 | 153.3 s (unknown) |
| lang/lang-entity-latent_false (nre) | VIOL | UNK 141 (225.8) | UNK 282 (218.8) | UNK 159 (224.5) | UNK 277 (219.9) | yes | 109.6 / 934 | 140/3861, 1150, 2 | 0.4 s (unsat) |
| lang/lang1-createnumber_false | VIOL | UNK 20 (263.3) | UNK 20 (279.8) | UNK 38 (245.6) | UNK 85 (254.8) | yes | 32.6 / 961 | 0/936, 138, 737 | 87.5 s (sat) |
| lang/lang1-createnumber_true | SAFE | UNK 18 (253.4) | UNK 18 (271.5) | UNK 60 (236.2) | UNK 81 (259.5) | yes | 32.4 / 974 | 0/820, 115, 650 | 180.6 s (unknown) |
| lang/lang19-unescape_false (nre) | VIOL | VIOL 5 (99.2) | VIOL 5 (8.3) | VIOL 5 (129.5) | VIOL 5 (10.9) | yes | 85.7 / 993 | 4/77, 36, 0 | 0.0 s (sat) |
| lang/lang19-unescape_true (nre) | SAFE | UNK 171 (221.6) | UNK 283 (218.4) | UNK 148 (227.2) | UNK 278 (219.3) | yes | 80.5 / 934 | 171/4844, 1445, 0 | 0.1 s (sat) |
| lang/lang22-fraction_false | VIOL | UNK 207 (217.7) | UNK 262 (222.2) | UNK 199 (223.4) | UNK 259 (221.8) | no | 31.9 / 295 | 2367/10664, 1, 0 | 0.0 s (unsat) |
| lang/lang22-fraction_true | SAFE | UNK 204 (218.4) | UNK 261 (221.1) | UNK 195 (224.5) | UNK 259 (222.1) | no | 35.3 / 310 | 2287/10798, 1, 0 | 0.0 s (unsat) |
| lang/lang24-iscreatable_false | VIOL | UNK 176 (211.3) | UNK 237 (218.8) | UNK 168 (216.3) | UNK 234 (219.4) | no | 34.6 / 466 | 2935/8461, 172, 0 | 0.9 s (sat) |
| lang/lang24-iscreatable_true | SAFE | UNK 175 (212.1) | UNK 237 (219.8) | UNK 167 (217.7) | UNK 234 (220.1) | no | 36.8 / 467 | 2918/8412, 171, 0 | 0.9 s (sat) |

**Restricted alphabet** (the same harnesses, every char from a 10-21 char alphabet; ground truth
by exhaustive enumeration):

| task | exp | sa | nosa | nosarl | ctx loss | SA s / nodes | pruned/branches, masked, lost (sa) | slowest query (sa) |
|---|---|---|---|---|---|---|---|---|
| jsan/denylist-alpha_false | VIOL | UNK 39 (243.4) | UNK 75 (234.9) | UNK 75 (248.2) | no | 5.9 / 1454 | 108/2708, 724, 0 | 11.0 s (unsat) |
| jsan/denylist-alpha_true | SAFE | UNK 28 (249.3) | UNK 76 (233.6) | UNK 76 (246.8) | no | 5.9 / 1658 | 71/2569, 695, 0 | 17.7 s (unsat) |
| jsan/idempotence-alpha_false | VIOL | UNK 43 (239.7) | UNK 61 (242.2) | UNK 60 (254.2) | no | 6.0 / 1599 | 160/5584, 1371, 0 | 12.2 s (unsat) |
| jsan/idempotence-alpha_true | SAFE | UNK 40 (241.9) | UNK 59 (243.2) | UNK 57 (264.1) | no | 6.0 / 1617 | 140/5036, 1251, 0 | 11.5 s (unsat) |
| lang/lang24-alpha_false | VIOL | VIOL 49 (147.9) | UNK 80 (227.8) | UNK 76 (258.6) | no | 13.2 / 481 | 491/1655, 52, 0 | 21.8 s (sat) |
| lang/lang24-alpha_true | SAFE | UNK 65 (194.2) | UNK 84 (227.0) | UNK 81 (257.7) | no | 13.0 / 482 | 750/2430, 69, 0 | 21.7 s (sat) |

`lang24-alpha_false` is found by plain `sa` only (SWAT's witness `0.L`); `sanocb` and `sard` miss
it, so it may be search-order luck.

**What the numbers say:**
- **SA works mechanically:** the graph loaded for all 25 tasks, 0 desyncs, 0 rejected graphs;
  verified pairings dominate except in `lang1` (B8). Pruned sides: `lang24` 35 %, `lang24-alpha`
  30-31 %, `lang22` 22 %, json-sanitizer 3-6 %, cli and codec 0.4-3 %.
- **Slicing finds nothing:** 0 (json-sanitizer 5-7) of 64-1949 branches are irrelevant, and
  50-85 % have no immediate post-dominator: in a parser or a differential harness every decision
  feeds the result the property reads. Loop summaries merged 1-20 branches (json-sanitizer only);
  whether loop-state matching applied is not logged.
- **The pre-check proves nothing** (0/25): every task calls a library method outside its
  whitelist (`String.contains`, `LinkedHashMap`, regex in `StringUtils.<clinit>`,
  `Objects.equals`, ...).
- **SA's fixed cost counts against the budget:** 5-116 s per task in the parallel runs. Alone on 4
  cores: json-sanitizer 4.9 s, commons-codec 10.6 s, `lang22` (Fraction) 12.1 s, jsoup 32.9 s,
  `lang19` (`text.translate`) 65.8 s at the extractor's 4 GiB heap cap (`maxrss` 4.1 GB); 17
  extractors at once take 2-4x longer. Rounds on commons-lang3, `sa` against `nosa`: `lang22` 207
  and 262, `lang24` 176 and 237, `lang19_true` 171 and 283, `entity-latent` 141 and 282.
- **Rounds are expensive:** 1-5 s of CPU each (executor JVM and solver), 12-283 in 300 s.
  `--solver-rlimit` gives more where Z3 string queries dominate (`denylist_false` 26 → 56/46,
  `lang1_false` 20 → 38/85, `lang1_true` 18 → 60/81) but changes no verdict.

### 900 s (the 7 VIOLATION tasks not found at 300 s, 7 workers)

| task | exp | sa 900 s | nosa 900 s | ctx loss | SA s / nodes | pruned/branches, masked, lost (sa) | slowest query (sa) |
|---|---|---|---|---|---|---|---|
| cli/drag-parser (nre) | VIOL | UNK 54 (831.4) | UNK 54 (851.5) | yes | 8.5 / 3077 | 50/1660, 253, 0 | 0.3 s (sat) |
| jsan/denylist_false | VIOL | UNK 26 (844.0) | UNK 26 (855.0) | no | 7.3 / 1427 | 95/1492, 366, 0 | 810.4 s (unknown) |
| jsan/idempotence_false | VIOL | UNK 380 (669.5) | UNK 172 (785.6) | no | 6.6 / 1572 | 1623/46091, 10598, 0 | 8.5 s (unsat) |
| lang/lang-entity-latent_false (nre) | VIOL | UNK 433 (626.6) | UNK 601 (612.8) | yes | 49.1 / 934 | 433/13929, 4144, 14 | 72.4 s (unsat) |
| lang/lang1-createnumber_false | VIOL | UNK 20 (658.6) | UNK 20 (639.7) | yes | 15.1 / 961 | 0/936, 138, 737 | 83.7 s (sat) |
| lang/lang22-fraction_false | VIOL | UNK 579 (572.6) | UNK 639 (581.5) | no | 13.5 / 295 | 5923/28608, 1, 0 | 0.0 s (sat) |
| lang/lang24-iscreatable_false | VIOL | UNK 498 (545.7) | UNK 580 (572.1) | no | 14.8 / 466 | 8666/25631, 494, 0 | 2.0 s (sat) |

- Three times the budget found nothing. It buys rounds only where rounds are cheap: `lang22` 207 →
  579 (`sa`), `lang24` 176 → 498, `idempotence` 157 → 380. With 7 parallel tasks instead of 17,
  SA took 7-49 s instead of 5-116 s.
- Single solver queries dominate the rest: `denylist_false` had one Z3 query of 810 s (`sa`) and
  queries of 389, 262 and 136 s (`nosa`), so both stayed at 26 rounds; `idempotence_false`
  (`nosa`) one of 605 s; in `lang1_false` a query grew to 13.8 GB and the memory guard ended both
  runs after 20 rounds.
- `drag-parser` stops after round 54 in all six runs (B11).

### Callback ablation (`sanocb`, 300 s)

Same verdicts as `sa` on all 25 tasks except `lang24-alpha_false` (UNKNOWN after 60 rounds instead
of VIOLATION after 49). Pruned sides: `lang22` 22 → 26 %, `lang24` 35 → 39 %, `lang24-alpha` 30 →
35 %, `escapehtml` 0.6 → 1.5 %; json-sanitizer and codec unchanged (no callbacks). With more
pruning, `lang24_false` hit a 100 s query and ran 99 rounds instead of 176.

### Bound sweep: how short must the input be for SWAT to finish? (SAFE tasks, 300 s)

| task | exp | sa | nosa | ctx loss | SA s / nodes | pruned/branches, masked, lost (sa) | slowest query (sa) |
|---|---|---|---|---|---|---|---|
| jsan/denylist-b2_true | SAFE | UNK 96 (230.1) | UNK 96 (242.2) | no | 8.9 / 1631 | 348/4365, 1391, 0 | 104.0 s (unknown) |
| jsan/denylist-b3_true | SAFE | UNK 215 (171.0) | UNK 244 (167.9) | no | 8.5 / 1631 | 708/9575, 3115, 0 | 0.2 s (unsat) |
| jsan/idempotence-b2_true | SAFE | UNK 94 (229.6) | UNK 94 (240.1) | no | 8.9 / 1590 | 473/10576, 2430, 0 | 111.1 s (unknown) |
| jsan/idempotence-b3_true | SAFE | UNK 159 (194.5) | UNK 157 (209.1) | no | 8.5 / 1590 | 675/17932, 4253, 0 | 7.5 s (unsat) |
| lang/lang19-b3_true (nre) | SAFE | UNK 60 (85.9) | UNK 60 (33.0) | yes | 48.0 / 934 | 60/545, 140, 0 | 0.0 s (sat) |
| lang/lang19-b4_true (nre) | SAFE | UNK 160 (172.5) | UNK 263 (173.7) | yes | 50.8 / 934 | 159/2718, 740, 2 | 21.4 s (unsat) |
| lang/lang22-small_true | SAFE | UNK 211 (161.7) | UNK 261 (169.5) | no | 17.5 / 318 | 2163/10916, 1, 0 | 0.0 s (sat) |
| lang/lang24-b2_true | SAFE | UNK 62 (70.9) | UNK 62 (53.9) | no | 16.8 / 467 | 737/2384, 59, 0 | 1.3 s (unsat) |
| lang/lang24-b3_true | SAFE | UNK 26 (229.4) | UNK 62 (45.7) | no | 17.6 / 467 | 242/811, 23, 0 | 189.2 s (unknown) |

- **json-sanitizer:** even 2-character inputs are not exhausted: after 94-96 rounds a single query
  of 104-111 s runs into the deadline (both configurations). Length 3 reaches 157-244 rounds.
- **`lang24` (`isCreatable` twice) at length <= 2 empties its queue in 62 rounds (54-71 s), but is
  UNKNOWN:** one branch at instruction 15 of `isCreatable` diverges (its solution does not reach
  the side it was solved for, `unexpected_divergence`, in every `lang24` run), so the paths behind
  it are never explored. Without SA the length-3 run stops at the same 62 rounds for the same
  reason; with SA it got stuck on a 189 s query. An executor or solver modelling gap (not analysed
  further) blocks this task, the closest to SAFE.
- **`lang19` at length <= 3 is exhausted in 60 rounds** (33 s without SA, 86 s with SA, 48 s of
  it SA) and is UNKNOWN only because of the `StringWriter` context loss (B2): a model of that one
  class would make it SAFE. At length 4: 160-263 rounds, not finished.
- `lang22` with both ints in [-64, 64] (the gcd loop is short) is not exhausted in 211-261 rounds.
- SA costs more than it saves on all of these (8-51 s of extraction). Where both configurations
  finish (`lang19-b3`, `lang24-b2`), SA prunes 11 % and 31 % of the sides, yet both need the same
  rounds (60 and 62); presumably the pruned sides were infeasible anyway (not verified).

### Distance-ranked search (`sa` + `--sa-rank-distance`, 300 s)

| task | exp | sa + rank-distance | sa | nosa |
|---|---|---|---|---|
| cli/drag-parser (nre) | VIOL | UNK 45 (237.4) | UNK 54 (272.6) | UNK 54 (250.2) |
| jsan/denylist-alpha_false | VIOL | UNK 116 (208.4) | UNK 39 (243.4) | UNK 75 (234.9) |
| jsan/denylist_false | VIOL | UNK 40 (252.9) | UNK 26 (258.8) | UNK 26 (271.2) |
| jsan/idempotence-alpha_false | VIOL | UNK 67 (231.2) | UNK 43 (239.7) | UNK 61 (242.2) |
| jsan/idempotence_false | VIOL | UNK 39 (252.5) | UNK 157 (247.3) | UNK 172 (239.5) |
| lang/lang-entity-latent_false (nre) | VIOL | UNK 135 (177.6) | UNK 141 (225.8) | UNK 282 (218.8) |
| lang/lang1-createnumber_false | VIOL | UNK 20 (240.1) | UNK 20 (263.3) | UNK 20 (279.8) |
| lang/lang19-unescape_false (nre) | VIOL | - | VIOL 5 (99.2) | VIOL 5 (8.3) |
| lang/lang22-fraction_false | VIOL | VIOL 137 (148.6) | UNK 207 (217.7) | UNK 262 (222.2) |
| lang/lang24-alpha_false | VIOL | UNK 43 (219.8) | VIOL 49 (147.9) | UNK 80 (227.8) |
| lang/lang24-iscreatable_false | VIOL | UNK 143 (162.8) | UNK 176 (211.3) | UNK 237 (218.8) |

- **`lang22-fraction_false` (Defects4J Lang-22) is found in 137 rounds (149 s)** in both runs
  (witness `n = Integer.MIN_VALUE`, `d = 2^20`); `sa` and `nosa` did not find it in 900 s (579 and
  639 rounds). It is the one verdict the graph gives that the search without it does not reach:
  the ranking flips the branches closest to the assert first, and in a differential harness those
  are the bug's own branches (the buggy `abs(u) <= 1`).
- It costs elsewhere: `lang24-alpha_false` is no longer found (43 rounds), and `idempotence_false`
  runs 39 rounds instead of 157, because the queries near the assert are the expensive string ones.
- The two runs agree within 1-3 rounds on every task.

## 3. Blockers and how many of the 19 main tasks each hits

Ordered by impact on verdicts: SA cost (B3) hits more tasks than context loss (B2) but blocks no
verdict by itself.

| # | blocker | tasks hit | evidence | SWAT change that would remove it | size |
|---|---|---|---|---|---|
| B1 | **Path explosion over string inputs with the full char domain.** SAFE needs every path at the bound, a VIOLATION one multi-char pattern; the coverage order spends rounds on equivalent inputs (json-sanitizer: permutations of tab/LF/CR, `/* */`, `// `; `isCreatable`: hex prefixes and signs) | 17 (all but `lang19-unescape_false` and jsoup, which hits B7 first) | every other task ends at the CPU limit with open branches; with a 10-21 char alphabet still 6/6 (`nosa`) and 5/6 (`sa`); json-sanitizer not even at length 2 | (a) input domains in the harness (an assumption, not a SWAT change); (b) a search that targets the property (`--sa-rank-distance` found `lang22_false`, lost `lang24-alpha_false`); (c) char-class abstraction or state merging for parser loops (research) | large |
| B2 | **Context loss in JDK calls** (rules out SAFE) | 10 | `StringWriter.<init>`/`Writer.write` (commons-lang3 translators, 4 tasks); `Throwable(String)` constructors with a symbolic message (cli ×2, LLM harness, lang1 ×2); `Character.codePointAt(CharSequence,int)` (3); `Integer.decode`, `BigDecimal(String)`, `Float/Double.toString` (lang1); `Objects.requireNonNull(Object,String)` (fraction-fuzzer); `String.format` (LLM harness); `HashSet.contains` (escapehtml); `String.replaceAll/split/toLowerCase(Locale)/toUpperCase(Locale)`, `Arrays.copyOfRange(char[])`, `Pattern.matcher` (codec) | models: `StringWriter` over the existing `StringBuilderValue` (medium, 100-200 lines); the exception message as a shadow field (small); `requireNonNull(Object,String)`, `codePointAt(CharSequence,int)` on a String, `toLowerCase/UpperCase(Locale.ROOT/ENGLISH)`, `Integer.decode` (`NumberParsing` exists) (small each); `BigDecimal`, `Double.toString`, regex (large) | small-large |
| B3 | **SA extraction cost** (counts against the CPU budget) | 13 (>= 30 s) | 30-116 s in parallel runs on commons-lang3, codec, jsoup; 66 s alone for `lang19` at the 4 GiB heap cap; json-sanitizer 5 s | cache whole-classpath work per library version (type hierarchy, loop facts, callback candidates, pre-check facts); analyse only classes reachable from the entry; more extractor heap | medium |
| B4 | **The callback rule makes every library call a target** (valid-assert) | 8 (commons-lang3 ×7, jsoup) | 91 "callbacks that may reach an assert" for commons-lang3 (`AbstractFutureProxy.get`, `ContextedException.getMessage`, ...), 11 for jsoup (`toString`s), 0 for json-sanitizer and codec. Neither library has an `assert`, so these callbacks must reach incomplete nodes, which are target points (inferred, not traced). Candidates come from the whole classpath, not from what `main` reaches. No verdict changed without the rule: every path of a differential harness reaches the assert anyway | built-in `nocallback` for JDK classes that cannot call back (`String`, `Character`, boxed types, `Math`); count only callbacks whose class `main` reaches | small-medium (cfg-extraction) |
| B5 | **Z3 string queries of 30-810 s** | 6 | `denylist` ×2 (207-241 s), `lang1` ×2 (87-238 s), `fraction-fuzzer` (153-216 s), codec (30-132 s); 900 s: see above | `--solver-rlimit` by default for such tasks; then the usual solver work (query slicing, caching, more Int lifting) | small / large |
| B6 | **Executor crashes** | 5+ | (a) every json-sanitizer round crashed at trace encoding (`Error terminating symbolic tracking`, UNKNOWN after round 0) in `DTOBuilder.hasImpreciseSymbol` (java-smt `UnsupportedOperationException: Unexpected state` in `Z3FormulaCreator.getFormulaTypeFromSort`, on a sort of a string constraint); fixed (section 5) before all later runs, so the other tasks it hits are unknown. (b) `MethodTooLargeException` instrumenting commons-lang3 `EntityArrays.<clinit>` (huge array initialisers) stopped `escapehtml` in round 0 (class excluded) | (b) leave a method uninstrumented when instrumentation makes it too large (its branches are masked in `<clinit>` anyway) | small-medium |
| B7 | **Executor cost of concrete library code, mostly static initialisers** | 3 | jsoup: round 0 did not finish in 270 s CPU (`Entities.load` parses the entity tables through `CharacterReader` at class initialisation; jstack: `AbstractArrayValue.isSymbolic` walks array formulas on each `new String(char[],int,int)`); codec 97 % and escapehtml 90 % of walked branches masked (likely static initialisation and rule-file parsing, not verified) | an O(1) `isSymbolic` for arrays (a count of symbolic elements instead of a formula traversal; also lifts the showcase's "any array on the heap stops loop-state matching"), or uninstrumented class initialisers | medium |
| B8 | **The walk is lost at `CharSequence` interface calls** | 2 | `lang1`: `StringUtils.isBlank(CharSequence)` and similar are incomplete nodes (application classes implement `CharSequence`), so the walk is lost from the first statement of `createNumber`: 650-2046 lost branches, 0 pruned, 1-2 resyncs | dispatch on the receiver's runtime type (the executor knows it is a `String`), or let the extractor resolve library-typed receivers whose value is a `String` | medium |
| B9 | **Value-specific bugs on covered branch sides** | 1 | `lang22_false`: the buggy side `Math.abs(u) <= 1` is covered with `u = ±1`; the bug needs `u = Integer.MIN_VALUE`, and small-model preference steers away from it. Only `--sa-rank-distance` got there | the distance ranking (or a mix) for single-assert bug-finding tasks; boundary-value seeding for int inputs | small |
| B10 | **Reader-based input** | 1 (not reached) | jsoup reads through `StringReader` (`CharacterReader`); B7 stopped it first. gson and jackson were not tried (RESULTS.md, "Real tools") | model `StringReader.read(char[],int,int)` | small-medium |
| B11 | **The explorer does not stop at the CPU deadline** | 1 | `drag-parser` stops after round 54 in all six runs: the explorer hangs in work the deadline cannot interrupt ("did not stop within 10 s of the CPU deadline"), with no solver line logged; cause not identified (no Python stack dump was taken) | find the step, then make it check the deadline | unknown |

B1 is the root: removing B2-B11 still leaves B1 on every SAFE task and most VIOLATION tasks, and
SA cannot remove it here, because nothing is irrelevant and the targets are reachable from almost
every branch.

## 4. Recommendations for the thesis

**Benchmark source.**
- Core: **differential or property harnesses around known bugs**, with real ground truth and the
  fixed version as the SAFE twin. Templates: json-sanitizer's bug/fix release pairs (1.2.1/1.2.2,
  1.2.2/1.2.3; OSS-Fuzz property harnesses, fix commits known) and Defects4J Lang bugs put back
  into a current release (about 5 minutes per bug). Prefer int-valued or short-string APIs.
- Secondary: **OSS-Fuzz harnesses.** The adapter runs them unmodified (5 of 5, plus the
  LLM-generated one), but most have no oracle beyond "no crash", catch the interesting exceptions
  themselves and are string-heavy: hopeless as SAFE tasks at today's speed (B1).
- **LLM-generated harnesses** work once `pickValue` is in the adapter, but they are large (30+
  consume calls, 5 s per round in `drag-parser`). Random replay found a real NPE in commons-cli
  1.10.0 through one; SWAT did not in 300 s.
- **Size:** 20-30 tasks from 4-6 libraries (bug pairs or SAFE/VIOLATION pairs) is realistic if the
  harness, adapter and ground-truth replay are scripted as here. Expect almost no verdicts with
  today's SWAT unless the domain is restricted.
- **Bound the domain explicitly** and report it: length bounds of 3-6 and, for SAFE, a small
  alphabet or an int range. Without it the task measures B1, not SA. Restricted alphabets are also
  the only cheap way to exhaustive ground truth for SAFE.

**Property.** valid-assert with differential or property asserts (equality with a fixed version,
idempotence, a denylist). no-runtime-exception is the natural Jazzer analogue, but harnesses catch
the expected exceptions, the pre-check proves nothing on library code, and B2 hits these tasks
hardest: use it only for crash-reproduction pairs (`lang19`-style).

**SA configuration.** For single-assert bug-finding tasks, evaluate `--sa-rank-distance` next to
the coverage order: the only SA feature that gave a verdict the search without SA did not reach
(Lang-22), at the price of losing another, as in swat-benchmarks RESULTS.md (found deep
violations; a poor default for programs with many asserts). Slicing, loop summaries and the
pre-check did nothing here.

**What SWAT must fix first** (by tasks unblocked per effort):
1. The java-smt crash (B6a, fixed on this branch) and `MethodTooLarge` (B6b).
2. Context-loss models for `StringWriter`, exception constructors, `requireNonNull` and
   `codePointAt` (B2): 5 of the 10 context-loss tasks (`parser-fuzzer`, `fraction-fuzzer`, both
   `lang19`, `entity-latent`) lose context only through these; the other 5 also need
   `String.format`, `HashSet.contains`, `Integer.decode`/`BigDecimal`/`Double.toString`, or regex.
3. SA cost: cache per-library work and give the extractor more heap (B3).
4. The callback rule (B4): cheap (a JDK `nocallback` list), but worth only 1-4 points of pruning
   here; more where many paths end before the assert.
5. `--solver-rlimit` for library tasks (B5), and the array `isSymbolic` cost (B7).

Only then does B1 (search and state merging) become the thing to work on.

**User facts (`--user-facts`).** There are no irrelevant regions to mark (`@Irrelevant` would be
wrong almost everywhere, since every branch feeds the parsed result) and no loops with a closed
form. Library facts would help: `nocallback` for the JDK methods these libraries call undoes B4
(`sanocb` is the upper bound: 1-4 points of pruning), and `reads=`/`writes=` families could let
slicing find something. Input-domain assumptions matter far more, but they change the property:
harness design, not facts.

**Ground truth.**
- VIOLATION: a concrete witness replayed outside SWAT (Defects4J witnesses, CVE inputs, random
  replay through the twin `FuzzedDataProvider`), plus SWAT's own witness when it finds one.
- SAFE: by construction (against an identical copy, or against the fixed version where the bug's
  region is the only change); by exhaustive enumeration over a restricted alphabet at the bound
  (1.1M strings per task here, seconds); or by an argument in the task header (like
  `lang19-unescape_true`). Fix releases alone are only "believed" SAFE: json-sanitizer 1.2.2, the
  fix release for the denylist CVE, still has the idempotence bug.
- Keep random replay as a label check: it found the commons-lang3 3.14.0 `Character.toChars`
  IllegalArgumentException and the commons-cli 1.10.0 NPE within seconds.

## 5. Fixes this probe needed

- The java-smt sort crash in `DTOBuilder.hasImpreciseSymbol` (B6a): the committed version reads
  the symbols from the SMT-LIB dump and treats the constraint as imprecise only when that fails;
  the probe ran with the dump fallback alone. See
  [`../README.md#fixes-on-this-branch`](../README.md#fixes-on-this-branch).
- Probe-only: the harness base port was moved to 12000 so that the probes could run side by side.

## 6. Not verified

- Which Z3 sort java-smt cannot map (B6a); the warning went to the disabled symbolic-execution
  log.
- That the masked branches in codec and escapehtml are static-initialiser branches (B7).
- Whether loop-state matching or loop summaries applied beyond the merged counts shown.
- The SAFE labels of `denylist_true`, `idempotence_true`, `escapehtml`, `fraction-fuzzer`,
  `language-fuzzer`, `parser-fuzzer` and `jsoup/clean_true` at the full char domain (random replay
  and partial enumeration only). The `-alpha` and differential `_true` labels are exhaustive or by
  construction.
- Whether the `drag-parser` NPE is a commons-cli bug or a misuse by the generated harness.
- Run-to-run variation: one run per configuration except `sard` (two, same result).
- Why `drag-parser`'s explorer hangs after round 54 (B11), and why the `isCreatable` branch at
  instruction 15 diverges.
- An instrumented library as a jar in `input_files`.
- The extraction times "alone" were measured on cores shared with the running batch, so they are
  upper bounds.

## Files

| path | what |
|---|---|
| `bench/java/` | the suite in SV-COMP format: `<suite>/<task>/` and `<task>.yml` for the 25 tasks above (19 + 6 restricted-alphabet, without `cli/drag-parser`), `common/` (the SV-COMP `Verifier`), `properties/`, `libs/jazzer-api/` (the adapter) |
| `bench-bound/java/` | the 9 tasks of the bound sweep |
| `cfg/` | the two configs (section 1) |
| `replay/` | ground truth: `provider/` (the random twin of the adapter); `Fuzz.java`, random replay of a harness (`java Fuzz <HarnessClass> <bound> <iterations> [alphabet]`); `Check.java`, `Check24.java`, the Defects4J witnesses on the fixed and the buggy classes; `jsanfuzz/Enum.java`, exhaustive enumeration over an alphabet plus 2M random strings for json-sanitizer (`java Enum <alphabet> <max length> [random alphabet]`); `jsanfuzz/Show.java`, one input sanitized twice |
| `scripts/fetch_libs.sh` | downloads the library jars from Maven Central (versions and SHA-256 inside) and unpacks them into `bench/java/libs/` |
| `scripts/build.sh` | compiles a suite in place (`build.sh [bench-bound]`) |
| `scripts/make_subsets.sh` | the subsets run on their own (`out/bench-alpha`, `out/bench-long`, `out/bench-false`) and the shared directories of `bench-bound/` |
| `scripts/run_configs.sh` | runs configurations (`CONFIGS="sa nosa sarl nosarl sanocb sard"`) through the harness |
| `scripts/analyze.py`, `table.py`, `mdtable.py` | per-task summary of a run directory, a compact table, the Markdown tables above |
| `tables/<config>.jsonl` | `analyze.py` output for each run under "Configurations": verdict, rounds, CPU, context-loss methods, SA time, relevance counts, pre-check reason, walk counts, slowest queries, input lengths. `nosa-cli` is the second `nosa` run of the `cli` tasks; the `nosa` column takes `parser-fuzzer` from it (160 rounds; the first run had 178) |

To run, from this directory, with SWAT built and the harness venv set up:

```bash
./scripts/fetch_libs.sh && ./scripts/build.sh                 # the libraries, then the 25 tasks
./scripts/make_subsets.sh && ./scripts/build.sh bench-bound   # subsets and the bound variants
CONFIGS="sa nosa" ./scripts/run_configs.sh                    # BENCH=out/bench-alpha TAG=-alpha for a subset
```

`run_configs.sh` runs `./scripts/svcomp test run --benchmark-dir <suite>` from `targets/sv-comp`
with the common options of section 1, both categories, and the options in "Configurations". The
900 s runs used `TIMEOUT=900 WORKERS=7 BENCH=out/bench-long`.

Not included:
- The library jars (Maven Central: commons-lang3 3.14.0, commons-codec 1.17.0, commons-cli 1.8.0
  and 1.10.0, json-sanitizer 1.2.1/1.2.2/1.2.3, jsoup 1.17.2; `fetch_libs.sh`), build outputs, run
  directories and logs.
- The LLM-generated harness of `cli/drag-parser` (`com.its.harness.Harness`): its source project
  is not public and has no licence. With it, the task is a `Main` that calls
  `com.its.harness.Harness.fuzzerTestOneInput(new FuzzedDataProvider(3))`, and a `.yml` like
  `cli/parser-fuzzer.yml` with `../libs/cli-1.10.0/`.
- The Defects4J patches (`framework/projects/Lang/patches/<id>.src.patch` in Defects4J); the
  buggy classes contain them, reversed.

Third-party files (each keeps its licence header):
- `*Fuzzer.java` under `bench/` and `bench-bound/`: OSS-Fuzz harnesses (google/oss-fuzz,
  Apache-2.0), unmodified.
- `*Buggy.java`, `*Copy.java`: commons-lang3 3.14.0 classes (Apache-2.0), renamed and partly
  modified, as noted on line 16 of each. Apache Commons Lang, Copyright 2001-2023 The Apache
  Software Foundation. This product includes software developed at The Apache Software Foundation
  (https://www.apache.org/).
- `bench/java/common/`, `bench/java/properties/`: SV-Benchmarks (Apache-2.0), the same files as in
  `../../sv-comp/swat-sa-showcase/java/`.
