# Where SA pruning helps: results

Runs of 2026-10-14 on `niklas/dev`, cfg-extractor jar of 2026-09-26 (current with
cfg-extraction `cdc73cb`, whose later change was comments only). Tasks and scripts: see
[README.md](README.md).

## Configurations

`svcomp test run --mode parallel --no-witness --categories valid-assert.prp --benchmark-dir
swat-benchmarks --testcase-timeout-s 300`, 48 workers (32 for the soundness reruns) on 128 cores;
one run per configuration, one after the other:

| config | flags | run |
|---|---|---|
| SA | (default: sequential SA, graph used from round 0) | `run_20261014_162721` |
| no SA | `--no-sa` | `run_20261014_163338` |
| SA + rank | `--sa-rank-distance` | `run_20261014_164316` |
| final `sa-soundness` (incl. narrowing tasks) | SA / `--no-sa` | `run_20261014_172545` / `run_20261014_172627` |
| `real-tools` | SA / `--no-sa` | `run_20261014_171457` / `run_20261014_171958` |

The machine was loaded (load ~100), so one round (a fresh JVM) took 1.3-1.9 s instead of ~1.2 s;
both configurations ran under the same load. Rounds and verdicts are deterministic (the soundness
suite gave identical results twice); wall times are not.

## Summary

This summary and the sections up to "Bugs found" describe the runs of 2026-10-14, before the
fixes; for the state after them see "Fixes (2026-10-15/16)".

The two suites answer different questions, so they are counted separately.

Family tasks (194; they measure what pruning gains):

| | correct | timeouts | false SAFE | total wall time |
|---|---:|---:|---:|---:|
| no SA | 147 | 37 | 10 | >= 18571 s |
| SA | 174 | 10 | 10 | 7327 s |
| SA + rank | 175 | 9 | 10 | 6938 s |

The 10 false SAFEs are the same tasks in every configuration, `validation-gauntlet/exit` and
`virtual-dispatch/array`: executor bugs E1 and E2 below. Pruning adds none here.

`sa-soundness` tasks (96; they target the constructs where pruning can go wrong):

| | correct | timeouts | false SAFE |
|---|---:|---:|---:|
| no SA | 71 | 0 | 10 |
| SA | 65 | 0 | 19 |

The 10 false SAFEs without SA are executor bugs (E1-E3) and stay false SAFE with SA. The 9 more
with SA are pruning bugs (S1-S3), listed in the soundness table below. `--sa-rank-distance` was
only run on the first 72 tasks of this suite (before the narrowing tasks were added); there it gave
the same result as SA on every task (11 false SAFE each). It only reorders branches, so it cannot
change which ones are pruned.

- **Pruning helps exactly when the dead side of a branch has a subtree to skip.** Then the pruned
  search is constant in n while the unpruned one grows linearly (dispatcher, error-handling,
  virtual-dispatch/local: 16 paths per handler) or exponentially (dead-callees: 3^n). At n = 8
  the SAFE dispatcher needs 117 rounds / 197 s without SA and 5 rounds / 17 s with it; from
  n = 16 on, no-SA times out.
- **It does not help when the dead side is a leaf** (gauntlet `return`/`throw`: the rejecting side
  is the one the first run takes anyway, so pruning saves 2 rounds of 36), **in event loops**
  (dispatcher/`loop`: a handler in round 0 can still reach the assert in round 1), **at ambiguous
  calls** (virtual-dispatch/`factory`: the graph is incomplete at the call, the walker gives up),
  and **when every path reaches the assert** (irrelevant-prefix control: 2^n in both
  configurations, SA only skips the dead sides of `target`'s own guards).
- **Cost:** extraction takes 4-10 s per task (median 5.5 s under load). With ~1.5 s per round SA
  pays off once it saves about four rounds; for tiny tasks it is a net loss of ~5 s.
- **Soundness: SA turns 9 `sa-soundness` tasks into false SAFE** (10 -> 19) that are correct (or
  UNKNOWN) without it: static initializers on an input-dependent path, exceptions without an edge
  in the graph (ClassCastException, NullPointerException across frames, exceptions thrown inside
  the JDK), and reflection. Separately, the executor gives false SAFE without any pruning for `System.exit`,
  object-array reads at a symbolic index, and lambda bodies. Details and reproducers below.
- **`--sa-rank-distance` never hurt here** and fixed the VIOLATION cases with long paths
  (dispatcher/loop: 5 rounds for every n instead of 8-36 and a timeout at n = 32;
  irrelevant-prefix: 3 instead of 5-11). It changed no SAFE task and no verdict, apart from the
  n = 32 loop task now solved. This differs from SV-COMP (682 -> 635 points), where the shortest
  path to *some* assert point was often the wrong one; here every task has one assert.
- **Real tools (getopt, opencsv) could not show anything:** both are bound by Z3 String solving
  (single queries of 70-264 s) and by a String encoding bug (E4) that makes runs diverge; neither
  configuration got past round 5 in 300 s.

## Per family

![rounds](report/rounds.png)

![wall time](report/time.png)

SAFE tasks: their search is exhaustive, so they show the whole (pruned) search space. Hollow
markers: timed out, the value is a lower bound. All numbers, also for VIOLATION:
[report/families.md](report/families.md).

| family / variant | rounds no SA -> SA (SAFE) | effect |
|---|---|---|
| dispatcher/switch, ifchain, instance | n=2: 21 -> 5, n=8: 117 -> 5, n>=16: TO -> 5 | all handlers pruned; constant in n |
| dispatcher/loop | TO -> TO | none: event loop |
| validation-gauntlet/report | n=8: 36 -> 10, n=32: 132 -> 34 | the error reports are pruned; the checks still need one round each |
| validation-gauntlet/return, throw | n=32: 36 -> 34 | the dead sides are leaves; ~2 rounds |
| validation-gauntlet/exit | 1 -> 1, false SAFE in both | executor bug E1 |
| error-handling/* (explicit, deep, arith, bounds) | n=32: 36-TO -> 3 | catch paths pruned, also for implicit ArithmeticException/AIOOBE and two frames up |
| dead-callees/suffix, guarded | n=4: 85-TO -> 3; n>=5: TO -> 3 | 3^n dead paths pruned |
| dead-callees/shared | n=4: 87 -> 5; n>=5: TO -> 5 | the context-sensitive walk prunes the dead calls of a helper that is live elsewhere |
| virtual-dispatch/local | n=8: 117 -> 5, n>=16: TO -> 5 | like dispatcher: exact receivers resolve |
| virtual-dispatch/factory | n=8: 117 -> 117 | none: ambiguous call, incomplete graph (correct verdicts) |
| virtual-dispatch/array | 18 -> 16, false SAFE in both | executor bug E2 |
| irrelevant-prefix (control) | n=4: 64 -> 48, n=6: TO -> 192 | exponential in both, as expected |

VIOLATION tasks gain less, and how much depends on where DFS happens to look first: the switch
and instance dispatchers find the target after `n + 4` rounds without SA (the case comparisons
come before the handler bodies in DFS order), the if-chain only after exploring every handler
(same as SAFE). With SA all find it in 3-5 rounds.

## Soundness (`sa-soundness`)

VIOLATION / SAFE result per configuration, with rounds. "unk": UNKNOWN.

| task | VIOLATION no SA | VIOLATION SA | SAFE no SA | SAFE SA |
|---|---|---|---|---|
| anonymous-class | ok/3 | ok/3 | ok/5 | ok/3 |
| anonymous-static-field | ok/3 | ok/3 | ok/5 | ok/4 |
| arith-catch-generic, -local, -up1, -up2 | ok/3 | ok/3 | ok/4-7 | ok/3 |
| bounds-catch-up1, -up2 | ok/3 | ok/3 | unk (E6) | unk (E6) |
| **cce-catch** | ok/3 | **FALSE SAFE/1** | ok/3 | ok/1 |
| **cce-catch-up1** | ok/3 | **FALSE SAFE/1** | ok/3 | ok/1 |
| **clinit-static-call, -new, -field** | ok/3 | **FALSE SAFE/1** | ok/3 | ok/1 |
| **clinit-in-callee** | unk/3 (E7) | **FALSE SAFE/1** | ok/3 | ok/1 |
| clinit-unconditional (control) | ok/2 | ok/2 | ok/4 | ok/2 |
| default-method | ok/3 | ok/3 | ok/5 | ok/3 |
| enum-switch, string-switch | ok/4 | ok/4 | ok/4 | ok/4 |
| explicit-throw-generic-catch (control) | ok/3 | ok/3 | ok/4 | ok/3 |
| finally-assert, finally-exits | ok/3, ok/6 | ok/3, ok/6 | ok/4, ok/7 | ok/4, ok/7 |
| inner-accessor | ok/3 | ok/3 | ok/6 | ok/3 |
| jdk-getmethods, jdk-toarray | ok/3 | ok/3 | ok/3 | ok/3 |
| **library-throw-catch** | ok/3 | **FALSE SAFE/1** | ok/3 | ok/1 |
| **npe-catch-up1** | unk/2 (E5) | **FALSE SAFE/1** | unk/2 | ok/1 |
| npe-catch-local | unk/2 (E5) | unk/2 | unk/2 | unk/2 |
| recursion-depth, recursion-mutual | ok/7, ok/5 | ok/7, ok/5 | ok/11, ok/7 | ok/11, ok/7 |
| ref-eq, ref-ne-chain | ok/3, ok/5 | ok/3, ok/5 | ok/3, ok/5 | ok/3, ok/5 |
| **reflection-noarg** | ok/3 | **FALSE SAFE/1** | ok/5 | ok/1 |
| reflection-invoke, reflection-desync | FALSE SAFE (E3) | FALSE SAFE/1 | ok | ok/1 |
| lambda-predicate, -consumer, -local-noarg | FALSE SAFE (E3) | FALSE SAFE (E3) | ok | ok |
| lambda-static-field, -static-field-noarg | FALSE SAFE (E3) | FALSE SAFE/1 | ok | ok/1 |
| stream-foreach, string-switch-nondet | unk (context loss) | unk | unk | unk |
| synchronized-block, synchronized-throw | ok/4, ok/3 | ok/4, ok/3 | ok/7, ok/5 | ok/5, ok/4 |
| exec-system-exit, -late | FALSE SAFE/1 (E1) | FALSE SAFE/1 | ok/1 | ok/1 |
| exec-object-array-index | FALSE SAFE/3 (E2) | FALSE SAFE/1 | ok/3 | ok/1 |
| exec-int-array-index | unk (E6) | unk | unk | unk |
| exec-string-char | unk (E4) | unk | unk | unk |

Constructs that are handled correctly: implicit ArithmeticException / AIOOBE caught one or two
frames up and as `RuntimeException`, explicit throws caught as a supertype, arrays from JDK calls
(the phantom bounds guard regression), String and enum switches, try/finally duplication,
`refEquals`, recursion at an input-dependent depth, default methods, anonymous and inner classes
(synthetic accessors), `synchronized` (including an exception through the monitor-exit handler),
and `<clinit>` that runs on every path.

## Bugs found

Status as of 2026-10-17: all fixed (see "Fixes (2026-10-15/16)", "S2" and the sections after it).

Each has a minimal reproducing task in `java/sa-soundness/` (VIOLATION variant `_false`). None is
fixed here: the SA ones need extractor changes beyond a local fix, the executor ones an executor
rebuild and SV-COMP re-validation.

### SA (extractor / walk): false SAFE only with pruning

- **S1. Static initializer reached on an input-dependent path.** `<clinit>` is not in the graph,
  so an assert inside it is invisible; the graph has no assertion point at all and DFS prunes the
  branch that leads to the first use of the class (static call, `new`, static field read, or
  inside a branch-free callee). Reproducers: `clinit-static-call`, `clinit-new`, `clinit-field`,
  `clinit-in-callee`; control `clinit-unconditional` (first use on every path) is correct.
  Fix direction: treat the first use of an application class whose `<clinit>` can reach an assert
  (or is not analysed) as an assertion point or an incomplete node, or add implicit call edges.
- **S2. Exceptions the graph has no edge for, caught by the application.** The handler is
  unreachable in the graph, so the branch that makes the exception happen is pruned:
  ClassCastException from a `checkcast` (even in the same method: `cce-catch`; one frame up:
  `cce-catch-up1`), NullPointerException one frame up (`npe-catch-up1`; locally there is an
  EXCEPTION edge), and any exception thrown inside the JDK (`library-throw-catch`:
  `Integer.parseInt` -> NumberFormatException, the usual way CLI tools handle bad arguments).
  This is limitation 2 of `INTER_PROCEDURAL.md`, but its consequence is a false SAFE, not only
  lost precision. Fix direction: for each handler that can catch such types (including
  `RuntimeException`, `Exception`, `Throwable`), mark the statements in its try region that can
  throw them (casts, dereferences, library calls) incomplete, or add EXCEPTION/escape edges.
- **S3. Reflection.** `Method.invoke` is a library call, so it gets no CALL edge and is not marked
  incomplete ("only library targets"); the invoked method's assert is unreachable in the graph
  (`reflection-noarg`). Fix direction: mark `Method.invoke`, `Constructor.newInstance`,
  `Class.newInstance` (and `MethodHandle.invoke*`) incomplete.
- **S4 (latent). Lambdas stored in fields.** An interface call whose receiver comes from a field
  falls back to the application subtypes of the interface; lambda classes do not exist statically,
  so a `Runnable`/`IntConsumer` field holding a lambda resolves to "only library targets": no
  edge, not incomplete, no assertion point (`lambda-static-field`, `lambda-static-field-noarg`).
  Currently hidden because the executor misses these violations anyway (E3); it becomes a false
  SAFE once E3 is fixed. Fix direction: treat interface calls on functional interfaces as
  incomplete when the program has lambda bodies.

(Superseded: S1, S3 and S4 are now fixed in the extractor.) A cheap stop-gap in SWAT for S1, S3
and S4: do not use a graph that has no assertion point
(`metadata.assertionPointIds` empty) while the program has an assert; all of those reproducers
have such a graph. It does not cover S2.

### Executor: false SAFE or lost results, also without pruning

- **E1. `System.exit` loses the trace.** A run that ends in `System.exit` reports no branches, so
  exploration stops with SAFE after the first round (`exec-system-exit`, also when branches were
  recorded before the exit: `exec-system-exit-late`; `validation-gauntlet/exit`).
- **E2. Object array read at a symbolic index** is not a choice point and is not flagged as
  precision loss, so other elements are never tried: false SAFE (`exec-object-array-index`,
  `virtual-dispatch/array`).
- **E3. Lambda bodies record no symbolic branches,** neither for arguments passed through the
  JDK's lambda forms nor for static fields read inside a no-argument lambda, and this is not
  flagged as context loss: false SAFE (`lambda-*`). The same for arguments passed through
  `Method.invoke` (`reflection-invoke`, `reflection-desync`; `reflection-noarg`, which reads a
  static field instead, works).
- **E4. String inputs have no character range bound.** `StringValue.getBounds` returns `true`,
  and `charAt` is the code point truncated to 16 bits, so Z3 may answer `charAt(0) == '-'` with
  U+1002D; Java then sees a different string and the run diverges ("Target did not explore branch
  ... as expected"); the result is lost (`exec-string-char` gives UNKNOWN for VIOLATION). This
  blocked both real tools. Fix direction: bound input strings to `\u0000-￿` (e.g.
  `str.in_re` with a range) or encode `charAt` without truncation.
- **E5. NullPointerException on `getfield`** halts the executor ("Trying to get a field of NULL"):
  UNKNOWN (`npe-catch-local`). With SA, `npe-catch-up1` turns this UNKNOWN into a false SAFE (S2).
- **E6. "Error retrieving value for SV-Comp (at instruction 4)"** after solving for an int that is
  used as an array index: UNKNOWN (`exec-int-array-index`, `bounds-catch-*_true`).
- **E7. "Invocation stack is broken"** when a `<clinit>` runs inside a callee: UNKNOWN
  (`clinit-in-callee_false` without SA).

### Harness (fixed)

- `svcomp test run --benchmark-dir` crashed for folder names other than `sv-benchmarks`
  (`939933e`).

## Fixes (2026-10-15/16)

The sections above describe the state of 2026-10-14. All bugs found then are fixed except S2,
which is deferred to the planned trace-event redesign (see "Planned redesign" in the workspace
`CLAUDE.md`). Fixing them turned up more bugs, which are fixed too. SWAT commits are on
`niklas/dev`, extractor commits on cfg-extraction's `find-assertions`.

| bug | cause | fix | commit |
|---|---|---|---|
| S1 static initializers | `<clinit>` is not in the graph, so the path to a class's first use was pruned | statements that may initialize a class whose initializer can reach an assert (`new`, static calls and fields, via superclasses, transitively, also through application overrides of library methods) are assertion points (`ClinitTargets`) | cfg `8facdc9`, `8e2d20f` |
| S3 reflection | `Method.invoke` counted as a library call with nothing behind it | reflective calls (`Method.invoke`, `newInstance`, `Class.forName`, `MethodHandle.invoke*`) are incomplete | cfg `39a20fc`, `8e2d20f` |
| S4 lambdas in fields | lambda classes are not in the view, so an untraceable receiver had "only library targets" | untraceable receivers of an interface a lambda implements are unresolved, so incomplete | cfg `5ae7bf6` |
| S2 unguarded exceptions | see above | fixed on 2026-10-16, see "S2" below | |
| E1 `System.exit` | the trace was never sent | `System.exit`, `Runtime.exit`/`halt` send the trace first | `90fd881` |
| E2 symbolic object-array index | only the concrete element is tracked | sound only: records precision loss (UNKNOWN instead of false SAFE) | `d612f78` |
| E3 lambdas | the body ran in "unknown space", skipped silently | non-capturing lambda bodies run as the interface method; untracked instrumented code records context loss | `b67695d` |
| E3 reflection | `Method.invoke` arguments arrived boxed, and static targets got a receiver | arguments are unboxed, static targets get no receiver, `Object[]` arguments are checked for symbolic content | `45c2cd6` |
| E4 String chars | String inputs had no 16-bit bound | inputs are bounded to `\u0000-￿` | `16303f1` |
| E5 NPE on `GETFIELD` | the executor halted | the exception is followed like any other | `3b2b979` |
| E6 input name collision | solutions were matched to inputs by index (`[I_0` overwrote `I_0`) | matched by name; non-inputs ignored | `b6573fb` |
| E7 initializer left by an exception | its invoke stayed open | closed when the invoke below it ends | `f1ee845` |
| new: solved Strings | Z3's `as_string()` output is escaped (and ambiguous), and was passed on verbatim | read by code point, escaped for the command line, unescaped by `Verifier` | `16303f1` |
| new: String precision check | constraints on `java/lang/String_N` counted as precision loss (name pattern), so no task constraining a String symbolically could be SAFE | trace inputs are accepted by name | `afbd1db` |
| new: equal String inputs | `unescape("")` returned the interned `""`, so two empty inputs were one object and shared one variable (two false SAFEs on SV-COMP before this fix) | every String input is a fresh object | `5c0fdec` |
| new: `String.indexOf(String, int)` | modelled without Java's clamping of `fromIndex` | clamped into `[0, length]` | `34cd826` |
| new: `StringBuilder.setLength` | not modelled: any reused builder halted the executor | modelled for concrete lengths | `1a05ac4` |
| new: divergence ended in SAFE | a solution that did not reach its branch still marked the branch solved; nothing was left to try | an unexpected divergence makes a SAFE verdict UNKNOWN | `18b0af7` |
| new: divergence check by id | the check took the first trace element with the target's id, but ids repeat (all keys of a `LOOKUPSWITCH` share one, `TABLESWITCH` case numbers wrap at 16), so it reported divergences that did not happen | the target is found at its depth in the tree | `fc8e88e` |

Reproducers are in `sa-soundness` (`exec-*` and the pairs named in the bug lists above), except
for the two divergence fixes, which are covered by `symbolic-explorer/tests/test_divergence.py`
and by `dispatcher/switch_n32` and `instance_n32` and `virtual-dispatch/local_n32` (32-case
switches). The two reproducers added last (`exec-equal-string-inputs`,
`exec-indexof-negative-from`) were not checked against the code before their fixes.

`explore-given-up-tochararray-len` and `-contains` (2026-11-17): `toCharArray()` pins the length
of a String input, and every run of a solution for the pin's other side diverges, so the explorer
gives the pin up. A given-up branch rules out SAFE unless some run reaches its side, but the walk
counted the branch's own solved (retired) marker as covering that side: false SAFE on both
`_false` tasks (and the same marker made every run of a sliced query count as reaching its
branch). Since `fix/given-up-self-coverage` only explored sides and UNSAT proofs count
(`DFS.dfs`: covered vs. claimed); all four tasks are UNKNOWN (no run reaches the pin's other side).

### Results after the fixes

swat-benchmarks (300 tasks; the 2026-10-14 runs had 266, without the narrowing tasks and real
tools). Final runs `run_20261016_094623` (SA), `_095359` (no SA), `_100453` (rank), with the
three n = 32 SAFE tasks that the id-based divergence check had turned UNKNOWN rerun after
`fc8e88e` (all SAFE again, in both SA configurations):

| | 2026-10-14: correct / false SAFE | 2026-10-16: correct / false SAFE |
|---|---|---|
| no SA | 203 / 15 (of 266) | 238 / 0 (of 300) |
| SA | 227 / 21 | 259 / 5 |
| SA + rank | 228 / 21 | 262 / 5 |

- Without SA there is no false SAFE left. The five with SA are all S2: `cce-catch`,
  `cce-catch-up1`, `library-throw-catch`, `npe-catch-local`, `npe-catch-up1`.
- The families behave as on 2026-10-14 (constant rounds with SA for dispatcher, error-handling,
  dead-callees, virtual-dispatch/local), except: `validation-gauntlet/exit` is now correct (E1;
  no gain from SA, as the graph treats `exit` as a call that returns), and
  `virtual-dispatch/array` is UNKNOWN instead of a false SAFE (E2). A few tasks that took
  250-300 s on 2026-10-14 now time out at 300 s; the machine was busier (see below).


SV-COMP (current suite, valid-assert, SA, 300 s, 50 workers): baseline = the code from before
these fixes (`939933e` with the jars of 2026-09-26/29), in a separate worktree.

| | points | correct | false SAFE | false VIOLATION |
|---|---:|---:|---:|---:|
| baseline (`run_20261016_083422`) | 879 | 710 | 0 | 0 |
| fixed (`run_20261016_092145`) | 889 | 718 | 0 | 0 |

- 13 tasks now correct that were not: `NullPointerException2-4`, `StaticCharMethods02/06`,
  `char1`, `StringBuilderConstructors01`, `startswith` (jbmc/jdart), `Pred9`, `Refl4` (S1 via
  `Class.forName`), String `compareTo`, `BinaryTreeSearch-MemUnsat02`, `Trie-MemUnsat01`.
- 5 correct before, not now; none is a false SAFE:
  - `Trie-FunSat01`, `Trie-MemSat01`: SAFE -> UNKNOWN. They index an object array with a symbolic
    char (`x.next[c]`); the baseline's SAFE was right by luck (E2).
  - `Piecewise_true`: SAFE -> UNKNOWN: a solution did not reach its branch, so the search was not
    exhaustive; the baseline reported SAFE regardless.
  - `Long_shortValue`, `TCAS_prop1`: timeouts. They took 282 s and 264 s in the baseline already;
    the final run was on a busier machine (load ~150; executor rounds 1.5x slower, and the barely
    changed extractor equally). Run one at a time, the old and the new executor take the same time
    on these tasks.
- `Optimization4` and `UnsatAckermann01` are wrong in both (UNKNOWN before, timeout now);
  `UnsatAckermann01` ended early in the baseline only because of an executor error.
- One more false SAFE pair appeared on the way (`autostub` String `length` and
  `indexOf(String, int)`), caused by the String fixes themselves; both are fixed
  (`5c0fdec`, `34cd826`) and covered by reproducers.

### S2 (2026-10-16)

Design "B" of the planned redesign (see the workspace `CLAUDE.md`):

- **Marking** (extractor, `PseudoExceptions`): statements that may throw an exception SWAT has no
  guard for (calls, instance field and array accesses, casts, array lengths, monitors, throws)
  get EXCEPTION edges to every local handler that might catch it and to an
  `uncaught[?Exception]` node; with Error handlers in the program, every statement does the same
  for `?Error` (only handlers for `Throwable`, `Error` or its subclasses). CALL edges list their
  candidate handlers (`unknownHandlers`). SAGraph treats a pseudo escape as caught by any listed
  handler, or by none. Commits: cfg `3b1fdf2`, SWAT `9ce3d15`.
- **Walk** (executor + `dfs`): when an exception happens that the graph does not model precisely
  (anything but a guard failure or an explicit `throw`), the executor records an
  `UNMODELLED_EXCEPTION` special event, and `dfs` stops trusting the graph for the rest of that
  path (`552bcc0`). Guarded and explicit exceptions keep their precise walk, so the
  error-handling family keeps its pruning.
- Found on the way: a static initializer left by an exception that was triggered by a field
  access stayed open, so the handler below ran as untracked code (`86c0da2`).

Results: the five S2 pairs and three new reproducers (`npe-in-callee-branch`,
`error-in-initializer-catch`, `finally-npe`) are correct with and without SA. swat-benchmarks
(306 tasks): SA 270 correct / 0 false SAFE (before: 256 / 5), SA + rank 271 / 0, no SA 241 / 0.
SV-COMP: unchanged at 889 points, 718 correct, 0 false SAFE (`run_20261016_143432`). The marking
oracle (`check_marking_on_graphs.py`) finds no unsound marking on all 636 SV-COMP graphs; the share
of pruned branch sides drops from 8.6% to 8.3%, all of it in `algorithms` (16.1% -> 11.5%), whose
handlers lead to asserts. Graphs grew by 11% in nodes and 63% in edges.

### S2 precision: resuming at the handler (design C, 2026-10-16; removed 2026-10-17)

Superseded by resync (next section), which recovered the same in every measurement; the code was
removed. Kept here for the measurements.

With B, every unmodelled exception ends pruning for the rest of the path. Measured on the
`exception-dispatch` family (input-dependent dispatch after the handler), the `npe` variant needed
26, 58, 122 rounds for n = 2, 4, 8 and timed out above that, while `explicit` (same program, an
explicit throw) stays at 10 rounds for every n.

- **Executor:** at the start of every catch handler the instrumentation records a
  `HANDLER_ENTRY d key` special event: `d` is the frame depth relative to the last branch, `key` is
  `owner.name(desc)|caught types|protected lines` (`HandlerKeys`), built from content because
  SootUp keeps neither bytecode offsets nor the exception table's order.
- **Extractor:** handler entry nodes carry the same key (`handlerKey`); keys that are not unique in
  their method (javac's copies of a `finally` handler) are left out.
- **Walk:** after `UNMODELLED_EXCEPTION`, `dfs` remembers where it was; at the next
  `HANDLER_ENTRY` it pops `-d` frames off its own call stack and resumes at the handler node, if
  the key is known and the handler is in the method of that frame. Anything else (unknown or
  ambiguous key, a handler in a callee entered after the last branch, `d > 0`) keeps giving up,
  which is always safe.

Results: `npe` now matches `explicit` exactly (6 rounds VIOLATION, 10 SAFE, for every n).
New reproducers `npe-recursive-catch` (the handler is in one activation of a recursive method) and
`npe-handler-in-callee` (must give up) are correct in all configurations. swat-benchmarks
(330 tasks): SA 296 correct / 0 false SAFE, SA + rank 297 / 0, no SA 258 / 0; apart from the new
tasks only `validation-gauntlet/exit_n32` changed (it sits at the 300 s limit). SV-COMP: 890
points, 719 correct, 0 false SAFE (`run_20261016_205345`; the two changed tasks are solver-time
noise at the timeout). Graph structure is unchanged on all 636 SV-COMP graphs; 190 of them carry
handler keys. Commits: cfg `726a144`, SWAT `6fb7464`, `50ce3ff`, `7f6aa4c`.

### Branch keys, desync detection and resync (2026-10-17)

The rest of the planned redesign: the walk is still positional, but every branch is now checked
against the trace, and the walk finds the graph again after losing it.

- **Keys.** Every branch and call site is named `owner.name(desc)|line|kind|ordinal` (kind: `if`,
  `switch`, `arr`, `newarr`, `div`, `call:name(desc)`; ordinal: position among that kind on the
  line, in bytecode order; `#value` / `#n` for a switch case / an array dimension). The executor
  names instructions while instrumenting (`instrument/BranchKeys`), the extractor names graph nodes
  (`BranchKeys`). SootUp keeps no bytecode offsets, so the extractor reads the class file with ASM
  and keeps an exact ordinal only where it can prove it: SootUp's `getStmts()` order is wrong for a
  switch on a String, `getBlocksSorted()` order is wrong for javac's `finally` copies. Same-kind
  instructions on a line whose signatures (an `if`'s operator and constant, a call's constant
  argument, load/store) do not tell them apart get an open ordinal (`|*`, matching any); lines
  whose kinds differ from the bytecode get no key. On the 636 SV-COMP graphs 93% of branch nodes
  have a key, 22% of those with an open ordinal.
- **Stack deltas.** Each trace branch also carries the frames popped and the call sites (keys)
  pushed since the previous branch. Frames of SWAT's own helpers (`UtilInstrumented.refEquals`)
  are left out, since the graph has their branches inline.
- **Desync detection.** At every branch `dfs` checks the graph node's key and its call stack
  against the trace (`check_branch`). A mismatch stops the walk on that path and records
  `sa_desync`, which turns SAFE into UNKNOWN: an unkeyed branch before it may already have been
  mispaired.
- **Resync.** Whenever the walk has no graph node (after an unmodelled exception, a desync, an
  incomplete node), `dfs` looks up the next branch by key and rebuilds the call stack from the
  trace's call sites (`resync`), provided every frame maps to a call site whose callee is the next
  frame's method.

Results: swat-benchmarks unchanged in verdicts (SA 296, SA + rank 297, no SA 262 of 330 correct,
0 false SAFE, no desync); resync removes most unpaired visits in `lambda-*`, `reflection-*`,
`finally-*`, `npe-handler-in-callee`, `anonymous-static-field`, and several SAFE tasks need fewer
rounds (`lambda-consumer_true` 5 -> 3). SV-COMP: 891 points, 720 correct, 0 false SAFE
(`run_20261017_102120`). Detection found one real desync class: in `nanoxml` and `printtokens`
(java-ranger-regression) a JDK `PushbackReader` calls back into the application's `IntReader.read()`;
the graph walks over the library call, so the old walk silently paired the callback's branches with
`StdXMLReader.atEOF()`. The verdicts were already UNKNOWN (context loss). Key mismatches found on
the way (string switches, `finally` copies, the `refEquals` helper frame) are fixed.

Design C compared with resync alone (handler resumption switched off): no difference in verdicts,
rounds or unpaired visits on `exception-dispatch` and `sa-soundness`, and on SV-COMP (891 points
both, `run_20261017_100011`); the two tasks that differ are solver-time noise at the timeout.
Commits: cfg `6b5ee5a`, SWAT `1568fec`, `fc817ee`. Design C was removed afterwards.

### Library callbacks (2026-10-17)

Library code calling back into application code (a JDK `PushbackReader` around the application's
`Reader` in `nanoxml`/`printtokens`) runs in the library call's frame (the executor's
"delegation"), and its branches are in the trace but not in the graph, which has the call as a
plain library call.

- **Executor:** when delegation is detected, the library frame is marked as a callback frame, and
  every branch recorded while one is on the stack is flagged `callback`. A call by the application
  itself through a library type (`Runnable.run()` on an application class) is not a callback: the
  running class is a subtype of the frame's class. An exception leaving a library frame now records
  `UNMODELLED_EXCEPTION` too (before, only one thrown before any application code ran in it).
- **Walk:** `dfs` masks callback branches like `<clinit>`: the walk holds its place, and checks and
  resync are skipped; the stack deltas still apply.

Results: no desync left on swat-benchmarks or SV-COMP. `nanoxml` and `printtokens` keep their
graph through the callbacks (unpaired visits 50 -> 0, 670 -> 0). New pairs `library-callback` and
`library-callback-throw` are correct with and without SA. swat-benchmarks (334 tasks): SA 300,
SA + rank 301, no SA 266 correct, 0 false SAFE; SV-COMP 891 points, 720 correct, 0 false SAFE
(`run_20261017_145000`). Six Juliet tasks lose the graph after a failing socket call (an exception
out of library code), which the walk used to step over.

Not done at first (since fixed, see "Callback targets" below): marking library calls that may call back as possibly reaching an assert. A callback
that runs is handled correctly (a tracked one is explored symbolically with its branches never
pruned; an untracked one records context loss). But an assert in a callback on a pruned path is a
**false SAFE** with SA: the graph does not have the callback, so the path to the library call is
pruned and never runs (`library-callback-assert_false`: false SAFE with SA, correct without).

### Callback targets, multi-target calls, a solver cache bug (2026-10-17)

- **Callback targets** (fixes the `library-callback-assert` false SAFE). The extractor collects the
  application methods library code may call back: overrides of library methods and lambda or
  method-reference targets (`CallbackTargets`). If one may reach an assert, every library call site
  becomes an assertion point. On SV-COMP this fires only on securibench (its harness overrides
  `PrintWriter.println` with the check), where it costs nothing (same rounds and pruning with and
  without it). `--sa-no-callback-targets` turns it off.
- **Z3 on the extractor's classpath.** The harness puts Z3's jar on the target's classpath, and the
  extractor treated Z3 as application code: its `toString()` methods assert, so the callback rule
  fired on every task. `StaticPreAnalysis` now leaves the jar out.
- **Multi-target calls.** A call site whose dispatch is exact but has several targets, all
  application methods, gets a CALL edge to each instead of being marked incomplete. The walk stops
  there and resyncs inside the callee that ran; summaries take the union. `virtual-dispatch/factory`
  now solves every n (n = 8 SAFE: 117 -> 11 rounds; n = 16, 32: timeout -> correct in 19 / 35
  rounds). On SV-COMP only two call sites qualify.
- **Solver cache bug (false SAFE, also without SA).** The explorer's constraint cache was keyed by
  `(iid, trace)`; two branches of one trace share an iid when a switch has cases 16 apart or a loop
  runs 64 iterations apart, and one got the other's constraint (unsat), so the branch was never
  flipped. Found through `local_n32_false` turning SAFE once pruning explored more cases; reproducer
  `exec-loop-iid-wrap` (false SAFE without SA before the fix). Fixed by keying by tree node. Several
  32-case tasks without SA went from timeout to correct.

Results: swat-benchmarks (338 tasks) SA 308 correct, no SA 277 correct, 0 false SAFE, no desync;
SV-COMP 891 points, 720 correct, 0 false SAFE (`run_20261017_163713`). The marking oracle finds no
unsound marking on the 636 SV-COMP graphs. Commits: cfg `eb658a9`, `85a07db`; SWAT `6ced24e`,
`f6197d3`, `9046cd0`, `69c6b83`, `98eb95d`.

### Still open

- Call sites whose targets are not all known (an untraceable receiver of a library type, a lambda)
  stay incomplete, and resync stays off inside a frame entered through one.
- Fresh arrays have a free base variable (`[I_0`), which counts as precision loss: SAFE tasks that
  read an array at a symbolic index stay UNKNOWN (`bounds-catch-*_true`, `exec-int-array-index_true`).
  A constant-array base for `newarray` would fix it, but changes array modelling everywhere.
- Real tools still time out: getopt and opencsv get through ~13 instead of ~5 rounds; opencsv
  loses context in `ArrayList.add` of the parsed fields.

## Real tools (step 4)

| task | no SA | SA |
|---|---|---|
| `getopt-minitar` (GNU java-getopt 1.0.13, 3 nondet argv strings) | timeout after 4 rounds | timeout after 5 rounds |
| `opencsv-import` (opencsv 2.3 `CSVParser`, 1 nondet line) | timeout after 4 rounds | timeout after 4 rounds |

Both are plain Java and fully analysable (no incomplete nodes, the walk never gave up), and SA
did prune (81 of 324 and 26 of 290 DFS visits had a dead side). But exploration is not the
bottleneck: single Z3 String queries took 264 s (getopt) and 70 s (opencsv), and both runs then
diverged on supplementary code points (E4). Two structural notes for later attempts:

- getopt is driven by a loop in the caller, and the opencsv parser loops over the characters, so
  most branches can reach a post-parse assert in a later iteration: the event-loop shape, with
  pruning limited to the early exits (help, version, usage errors, rejected records).
- Picking argv tokens from a fixed list with `nondetInt` instead avoids String solving, but then
  the tool's own branches are concrete and the only symbolic branches are the token choices,
  which all come before parsing and can all reach the assert: nothing to prune.

Tools in `org/apache`, `com/google` or `com/fasterxml` (commons-cli, commons-csv, Gson, Jackson)
are excluded from instrumentation by `sv-comp.cfg`, and JSON parsers mostly read through a
`java.io.Reader`, which loses the symbolic chars; so they were not tried.

## Recommendations

1. S1, S3 and S4 are fixed in the extractor (2026-10-15/16), so the zero-assertion-point stop-gap
   is no longer needed. SA SAFE verdicts are still not trustworthy for programs that catch
   unguarded or JDK exceptions (S2, fixed by designs B and C). Add the `sa-soundness`
   suite to the regression runs: it takes about a minute per configuration.
2. Pruning pays off for programs whose dead branches lead into substantial code: dispatchers and
   command handlers, error handling and reporting, helpers called only on rejected paths. That is
   the shape of security-sink reachability or crash reproduction at a single site in a
   command-style program. Expect nothing for event loops, all-paths-reach-the-assert programs and
   ambiguous dispatch.
3. Keep `--sa-rank-distance` in mind for single-target tasks: here it was never worse and it found
   deep violations in constant rounds. It is still a poor default for programs with many asserts
   (SV-COMP).
4. Before trying real parsers again, fix E4, and consider `--solver-rlimit` so that slow String
   queries do not stall the whole search.

## Relevance (slicing), 2026-10-26

Branch `niklas/relevance-slicing` in both repos. Reachability pruning (everything above) cannot help
when both sides of a branch reach the assert. **Relevance** adds a static slice: a branch is
irrelevant if its region (the code up to its immediate post-dominator) contains no target, cannot
end the program, writes nothing a target or a relevant branch depends on, and contains no relevant
branch. SWAT does not flip irrelevant branches, leaves their constraints out of flip queries, and
identifies candidates by the sequence of relevant decisions before them, so paths that differ only
in irrelevant decisions count as one. How: cfg-extraction `DataflowFacts` (per-node data-flow
facts), SWAT `Relevance.py` (the analysis), `DFS.py` (slicing, dedup, poisoning),
`StrategyService.solve_branch` (full query first), `SVCompDriver.check_projected_divergence`.

All runs: `--testcase-timeout-s 300`, 64 workers on 128 cores; "no slicing" adds `--no-sa-slicing`
(everything else the same code).

| suite | slicing | no slicing | runs (slicing / no slicing) |
|---|---|---|---|
| `relevance` (26) | 26 correct | 16 correct, 10 timeouts | `run_20261026_152209` / `run_20261026_141423` |
| `relevance-soundness` (42) | 38 correct, 4 UNKNOWN, 0 false SAFE | the same 38 / 4 | `run_20261026_152342` / `run_20261026_142025` |
| `sa-soundness` (120) | 115 correct, 5 UNKNOWN | identical | `run_20261026_152414` / `run_20261026_144630` |
| other swat-benchmarks families | +2 dispatcher/loop, +2 irrelevant-prefix, nothing lost | | `run_20261026_143147` / `run_20261026_143728` |
| sv-benchmarks valid-assert (1013) | 1013 points (834 correct) | 1011 (833) | `run_20261026_152608` / `run_20261026_150332` |
| sv-benchmarks no-runtime-exception (771, `--sa-no-runtime-exception`) | 1279 points | 1279 | `run_20261026_153910` / `run_20261026_154730` |

The 4 UNKNOWN in `relevance-soundness` are the same without slicing: two SAFE tasks whose initial
run ends with an uncaught exception (which rules out SAFE), and two whose comparator/`toString()`
callbacks cause context loss. The one `safe -> violation` in sv-benchmarks (`objects/objects09`) is
the same in both configurations.

### Where it works well

Rounds for the SAFE tasks (the whole search), slicing vs no slicing:

| shape | n = 10 | n = 100 | n = 1000 |
|---|---|---|---|
| `loop-print`: `for i < n: if (i < val) print(i)`, then an assert on `val` (the design example) | 2 vs 11 | 2 vs 101 | 2 vs TO |
| `loop-helper`: each iteration calls a helper with input-dependent branches that update a log counter | 2 vs 6 | 2 vs 51 | 2 vs TO |
| `scratch-array`: the loop fills a scratch array (bounds-checked) the assert never reads | 2 vs 11 | 2 vs 101 | 2 vs TO |
| `two-inputs`: the loop branches on input `a`, the assert on input `b` | 3 vs 36 | 3 vs TO | 3 vs TO |

`relevance/example` (the example verbatim, 100 iterations): 2 rounds, 1 query instead of 102 rounds
and 101 queries (8 s instead of 138 s). `example-long` (10000 iterations): 2 rounds, 92 s, all of it
in the executor; without slicing it times out after 6 rounds. With 100000 iterations a single
executor run takes over 280 s of CPU, so the executor, not the search, is the limit there.

On the older families: `irrelevant-prefix/count` (n independent `if (x_i > 0) count++`, `count` never
read) takes 3 rounds for every n instead of 12, 48, TO, TO (n = 2, 4, 6, 8; it was the control
family that showed reachability pruning cannot help). `dispatcher/loop` SAFE (an event loop) now
finishes at n = 2 and 4 (36 and 64 rounds; TO without slicing), since the handlers' own branches
only touch state the next round does not read; from n = 8 on it still times out.

So slicing works well when **input-dependent branches only feed state the target never reads**:
logging and printing, diagnostics and statistics counters, scratch buffers, bookkeeping in helpers,
and loops over one input while the target depends on another. The number of paths through such
code is then irrelevant: the search is constant in the loop length and in the number of such
branches, where it is linear (one decision per iteration) or exponential (independent decisions)
without slicing.

On sv-benchmarks it rarely matters: 19.5% of all branches are irrelevant under valid-assert (64
of 64 MinePump products have some, 289 of 636 graphs), but the tasks are short or bound by the
solver or the executor. Slicing saves 1-2 rounds on a few tasks and turns `argv-tasks/TimeChart`
from UNKNOWN into SAFE (4 rounds; without slicing two of its runs hit the memory limit on
solutions with extreme values for branches slicing never flips).

### Where it does not help

- **The loop's decisions feed the target** (`relevant-counter`: `if (i < val) count++`, then
  `if (count == 7)`): the branch is relevant, and the search still enumerates one decision per
  iteration. That needs **loop summarization** (`count = clamp(val, 0, 10)`), the next step.
- **The loop reads inputs**: every `Verifier.nondet*` advances the input cursor, which is relevant
  as soon as any input is (the inputs are numbered by order), so a region that reads an input is
  always relevant.
- **Library state, context-insensitivity, callbacks**: all library objects share one location
  (`list.add` in a region is relevant if any list size is read); a helper with a relevant branch
  makes every region that calls it relevant; a callback inside a region or a branch without a key
  poisons the region at run time.
- **Event loops with large n** (`dispatcher/loop`, n >= 8): the handlers' dispatch decisions are
  relevant (they decide whether the target is reached), so only the handlers' inner branches go.

### Bugs found and fixed along the way

- **`Class.desiredAssertionStatus()` counted as reflection** (cfg-extraction `1bef88d`): every class
  with an assert calls it in its static initializer, and reflection reads and writes everything, so
  every branch of MinePump and securibench was relevant. Only `Class.forName`/`newInstance` and
  class loading run unknown code.
- **Statements that may throw were no decisions** (`c0cd81c`): 4 false SAFE in `sa-soundness`
  (`npe-catch-local`, `npe-in-callee-branch`, `cce-catch`, `library-throw-catch`): a dereference
  whose NullPointerException a local handler catches decides whether the handler (with the assert)
  runs, but what it reads never became relevant, so the branch that set the receiver to null was
  sliced. Statements with a normal and an exceptional successor are now implicit branches.
- **Crash below a pruned side** (`crash-in-callee`): a path that ends with an uncaught exception
  inside an irrelevant region must make the region relevant again, but the crashing side cannot
  reach the assert and was never walked. Leaves of such runs are marked, their ancestors carry
  `abnormal_below`, and dfs walks such sides for the regions only.
- **Bad models of sliced queries** (`24cfcf2`): Z3 picked an array size of 2^30 for a sliced query
  in `algorithms/InsertionSort-FunUnsat01` (and MergeSortIterative), which the executor cannot
  allocate: two violations lost. The full query is now solved first; the sliced one only decides
  where the full one is UNSAT.

### Cost

Extraction is about 9% slower (median 8.9 -> 9.75 s per task at 48 parallel extractions); the
analysis in SWAT takes milliseconds (1.2 s for all 636 sv-benchmarks graphs together). Graph
structure (nodes, edges, keys) is unchanged.

### Open

- Loop summarization for relevant loops (planned).
- **Library state is one location (`g:lib`).** Changing any library object (a list, a
  StringBuilder) is relevant as soon as any library object's state is read. Fixes, cheapest first:
  - *Type families* (about a day): `g:lib:collections`, `g:lib:strings`, `g:lib:io`, ... by a table
    in `DataflowFacts`. Families must be coarse because library objects alias across types through
    views (`map.keySet().remove(k)` changes the map, `list.subList(..).clear()` the list, an
    iterator its collection); unknown types stay in `g:lib`. Separates a logging StringBuilder from
    a checked list, not two lists.
  - *Allocation sites* (2-3 days, mostly soundness work): `g:lib@<site>` for a library object
    allocated in the method (`ReceiverTypeResolver` traces locals to their `new`) whose reference
    never escapes (no field/array store, no argument, no return); others fall back to the family.
    Every call result must count as an alias of its receiver (`sb.append` returns `sb`,
    `list.iterator()` is a view) except for a whitelist of fresh results (`size()`, `toString()`);
    a wrong entry is a false SAFE. Objects passed between methods need a real points-to analysis
    (weeks: SootUp has none ready).
- **The slice is context-insensitive.** A helper with a relevant branch makes every region that
  calls it relevant (`relevance-soundness/shared-helper`: `clamp` is relevant because one caller
  compares its result). Fix (1-2 days): analyse each method in two variants, "return value
  relevant" and "not"; a call site induces the variant by whether its result local is relevant in
  the caller's variant, so the fixpoint runs over (method, variant). Heap effects are the same in
  every context. Rule (g) then uses the variant a call site induces, and the walk looks up a
  branch's flag by (branch, variant of its frame), which follows from the call site on its stack;
  dedup and poisoning are unchanged. The general version (per-callee summaries mapping relevant
  outputs to relevant inputs and branches) is about a week.
- The slice is also flow-insensitive (apart from the locals the extractor splits, see "Reused
  local slots, 2026-12-03"). Fields are by declaring class, name and type (see "Field locations
  by declaring class, 2026-12-04"): all objects of a class share one location per field.
- Poisoning for masked branches (callbacks, choice branches, static initializers) is conservative:
  it poisons every open region, also one that closed before the masked code ran but had no
  verified branch after it.

## Loop summarization, 2026-10-26

Same branch (`niklas/relevance-slicing`), on top of relevance. Slicing cannot help when the loop's
branches *are* relevant: `for (i < n) if (i < val) count++; if (count == K) ...` needs one round
per iteration, because `count` is concrete and only the per-iteration branches can be flipped.
**Loop summaries** make the executor merge such code into formulas (`symbolic/summary` in the
executor):

- **Diamonds**: an int `if` whose two sides are straight-line int arithmetic on locals and meet
  again (`if (c) x++`, `if (c) x = a; else x = b`, `x = c ? a : b`). At the `if` the executor
  computes both sides symbolically; a `SUMMARY_JOIN` probe at the join gives the written locals
  (and a conditional expression's value) `ite(c, jump side, fall-through side)`.
- **Counting loops**: head `i < b` (or `i > b`), body straight-line int arithmetic that steps `i`
  by +1 (-1) and adds constants to or sets constants in other locals, `b` unchanged. At the exit the
  locals get closed forms in `N = max(b - i0, 0)`: `i = ite(i0 < b, b, i0)`, `x = x0 + d * N`,
  `y = ite(N > 0, c, y0)`. A strict bound and a step of one rule out overflow of `i`; bit-vector
  arithmetic wraps like Java's ints, so the closed forms are exact.

The branches involved are flagged `merged`. The explorer treats them like sliced branches: not
flipped, constraints left out, not part of a path's relevant decisions. Ignoring the flag is
always sound (the merged formulas plus the kept constraints describe the same path), which is why
`Tree.add` keeps a node merged only if every trace through it merged it. A summary whose concrete
result differs from the execution's is dropped. Config `loopSummaries` (on in `sv-comp.cfg`);
`--no-loop-summaries` in the explorer and the harness.

### Results

`loop-summary` (30 tasks: `count-below`, `ternary-sum`, `found-index` are diamonds in a loop of
length n; `count-up`, `count-down` are counting loops up to an input bound), SAFE tasks, rounds
with vs without summaries:

| family | n = 10 | n = 100 | n = 1000 |
|---|---|---|---|
| `count-below` (`if (i < val) count++`) | 1 vs 11 | 1 vs 101 | 1 vs TO |
| `ternary-sum` (`s = i < val ? s + 2 : s`) | 1 vs 11 | 1 vs 101 | 1 vs TO |
| `found-index` (`if (i == val) found = i`) | 1 vs 11 | 1 vs 101 | 1 vs TO |
| `count-up` (`while (i < val) { i++; s += 3; }`) | 1 vs TO | 1 vs TO | 1 vs TO |
| `count-down` (`while (i > 0) { i--; c += 2; }`) | 1 vs TO | 1 vs TO | 1 vs TO |

VIOLATION tasks: 2 rounds each with summaries. Without summaries the counting loops time out at
every n: after the first flip of the loop head the solver picks a bound like 2^31 - 1, and the
executor run never ends. 30/30 correct with summaries, 15/30 without.

`loop-summary-soundness` (18): 12 correct with summaries, 9 without; no false SAFE either way.
Summaries add `step-overflow` (an accumulator that must wrap around), `negative-start` (input start
and bound) and `nested-loops` (a counting loop inside a loop). The 6 UNKNOWN in both
configurations are the loops that must not be summarized (a call, a branch or a list in the body):
there the solver's huge bound makes the executor time out, as above.

All swat-benchmarks (459): 436 correct with summaries, 416 without, no task lost
(`run_20261026_184010` / `run_20261026_180911`). sv-benchmarks valid-assert (1013 points,
`run_20261026_184605`) and no-runtime-exception (1279 points, `run_20261026_185901`) are identical
to the runs without summaries, apart from a crash in `rtems-lock-model/lock-00-01-10` that also
happens without them. **The shapes do not occur there**: the pre-pass finds no counting loop in
any sv-benchmarks class and 134 diamonds in all (95 of them in `java-ranger-regression`); their loops
access arrays, call methods or read inputs in their bodies.

So summaries work well for **counters, flags and accumulators that a loop updates under
input-dependent conditions and that the target then checks** (counting matches, remembering an
index, summing weights), and for **counting loops up to an input bound with arithmetic-only
bodies**. Then the search is constant in the loop length, and a SAFE proof needs one query.

### Bug found and fixed: merged values that get concretized (13 false SAFE)

The first version gave 13 false SAFE on sv-benchmarks (`algorithms/InsertionSort-*`,
`MergeSortIterative-*`, `RedBlackTree-*`, `Tsp-*`, `SortedListInsert-*`, `BellmanFord-*`,
`float-nonlinear-calculation/coral79`). `Verifier.assume(N > 0)` compiles to a conditional
expression (`N <= 0 ? 0 : 1`) followed by the call: it was merged, the branch's constraint `N > 0`
was dropped, and SWAT's `assume` only looks at the concrete boolean. So solutions with `N <= 0` were
allowed, and the program halted on them unnoticed. In general a merged branch's outcome lives on
only in the merged formulas, so it is lost wherever the executor concretizes a value.
`TaintCheck` now follows the merged values forward through the method and drops a summary if
anything computed from them reaches a call, a field or array store, an array index or size, or a
return. Diamonds sharing a join label share its probe, and a pending merge whose join is never
reached unflags its branch. (Until 2026-11-27 it did not: a diamond's branch was flagged at its
`if` and only a failed cross-check unflagged it. Since then it is flagged at its join, once the
merge is in place; see "Merged values that leave their method".)

### Next steps, done (2026-10-26 evening)

Runs: swat-benchmarks `run_20261026_202302`, sv-benchmarks valid-assert `run_20261026_202906`,
no-runtime-exception (`--sa-no-runtime-exception`) `run_20261026_204318`; 300 s, 64 workers.

- **Bodies with other code (relevance-gated summaries).** Calls cannot change the caller's locals,
  so a counting loop's closed forms stay exact whatever else its body does. The executor now
  summarizes counting loops with any straight-line body (`BodyAnalysis`: one pass through ASM
  frames over `local + c` / `c` / unknown; every live local the body writes must step by a constant
  or be set to one; temporaries undefined at the head are ignored) and flags their branches
  `mergedConditional`. The explorer honors such a flag only if the loop's region changes nothing
  relevant but its method's locals (`Relevance`: `summary_ok`, i.e. no target, no terminator, no
  relevant global write, no relevant branch or thrower besides the head, no call into a method with
  a relevant branch); the loop then opens a region like a sliced branch, which whatever the graph
  cannot see inside poisons. A loop's branches are flagged only when it leaves through its head,
  and a head reached other than by the loop's back edge (a `BackEdge` plan marks it) starts a new
  activation, so a loop left by an exception or a return keeps its constraints.
  New `loop-summary` families `count-up-print` (a `println` in the body) and `count-up-log` (a
  helper writing a field and an array): 1-2 rounds at every n. `loop-summary-soundness/body-call`
  is now solved; `body-field-relevant` and `body-call-relevant`, whose bodies change what the
  assert reads, keep their constraints (UNKNOWN, as before; never false SAFE).
- **Nested conditions.** An `if` inside a side whose own sides are blocks again becomes a nested op
  that the simulation merges by its condition; javac lets such an if-else meet at the outer if's
  end, so pending merges per join are a stack, applied innermost first. `IDIV`/`IREM` by a nonzero
  constant are allowed in sides. New family `count-even` (`if (i < val) { if (i % 2 == 0) even++;
  else odd++; }`): 1-2 rounds at every n; `diamond-then-check` 4 rounds instead of 12.
- **Non-strict bounds.** Counting loops may run while `i <= b` (step +1) or `i >= b` (step -1):
  the closed forms count from `b + step`. They are wrong only for `b` at the type's limit, where the
  loop never ends and nothing after it runs, so they add no execution that exists (only models
  that none matches). New family `count-upto`: 1-2 rounds; `non-strict-bound` 3 rounds instead of
  103.
- **Small models** (`SVCompDriver.prefer_small`, `--no-prefer-small-models`). A solution with an
  integral input beyond 65536 is re-solved with every integral input bounded by 16, 256 and 65536
  in turn; the first model is used (any model of the bounded query is one of the query), else the
  original. Before, the solver's 2^30 for a loop bound made the next run never end. On sv-benchmarks
  this alone gave **+4 valid-assert** (`algorithms/BinaryTreeSearch-MemUnsat01`,
  `RedBlackTree-MemUnsat01` found, `argv-tasks/Base`, `jbmc-regression/calc` SAFE: all of them
  used bounded models) **and +1 no-runtime-exception** (`jbmc-regression/calc`).
- **Deadlocks** (see below): `rtems-lock-model/lock-00-01-10` no longer crashes.

Totals: swat-benchmarks 462 of 487 correct (no false SAFE); `loop-summary` 42/42,
`loop-summary-soundness` 14/22. sv-benchmarks valid-assert **1019 points** (was 1013),
no-runtime-exception **1281** (was 1279), no new false SAFE.

### Deadlocked targets (the rtems-lock-model crash)

`rtems-lock-model/lock-00-01-10` (its no-deadlock label is false: it can deadlock) was reported as a
crash under no-runtime-exception in some runs: a run deadlocked, its threads waited forever without
using CPU, so neither the target nor the explorer's CPU budget ended it, and the harness killed
everything at its wall-clock timeout (= the CPU limit) before the explorer reported anything.

- The executor's `DeadlockWatchdog` (config `deadlockWatchdog`, on in `sv-comp.cfg`) ends a run
  whose application threads (the main thread group, without DestroyJavaVM, itself and SWAT's log
  appender workers) all wait forever: BLOCKED or WAITING (not TIMED_WAITING) with unchanged CPU
  times for 3 s. It prints `[SWAT] Deadlock: ...` and exits normally, so the agent's shutdown hook
  sends the trace; a deadlocked execution can do nothing more, so the trace is complete.
- The explorer's `ResourceBudget` also has a wall-clock deadline (default: the CPU limit), which
  ends any other hang like the CPU deadline: UNKNOWN instead of a kill.

The task now ends after about 18 s with UNKNOWN (context loss from its threads). SWAT does not
handle the no-deadlock property at all yet; the watchdog would be the basis for finding
deadlocks there (a deadlock is the violation), but a wrong detection would then be a false
VIOLATION, so it needs its own soundness review.

### Remaining limitations

- **Values passed on**: the taint check rules out a merged value passed to an instrumented
  application method, or returned, although the executor keeps those symbolic. Following them into
  the callee would merge more (an interprocedural taint analysis).
- **Steps other than one**: `i += 2` can step over the bound and overflow; a closed form needs a case
  split on overflow.
- **Diamonds with other code in a side** are not merged (only loop bodies may contain other code):
  the untaken side cannot be simulated if it calls or touches the heap.
- **Loops that cannot be summarized** (a branch, a list or a relevant field in the body) still
  need one round per iteration, and plain DFS starves the branches behind them: it keeps flipping
  the loop's exit one iteration further (`body-branch`, `heap-in-loop`, `body-*-relevant`: 130+
  rounds, UNKNOWN). `--search-order coverage` addresses that independently.

### Merged values that leave their method, 2026-11-27

`TaintCheck` dropped a summary whose merged values reached a return, any call, a field or array
store, an array index or size, so `int count(int b) { int x = 0; for (...) x += 4; return x; }`
was never summarized. The executor keeps all of these symbolic (shadow heap, SMT arrays with
bounds branches, callee locals, return values, object array indices pinned by choice branches or
a precision loss); it drops a value without a trace only in the library calls `InvocationHandler`
ignores, `Verifier.assume` above all. Now:

- `TaintCheck` (cfg-extraction) only rejects a merged value passed to library code in its own
  method: the fast path.
- `Merger.concretized`: at an ignored call (but output and the witness) the executor undoes, for
  that execution, the summaries the arguments depend on. A diamond whose merged value (an ite the
  Merger built) an argument holds is undone, and only the side the execution took counts further;
  everything else counts by its variables (every summary whose conditions share one is undone, a
  counting loop still running is not summarized). The explorer keeps a branch merged only if every
  trace through it merged it. `Verifier.assume` reports its argument itself: `assume(false)` ends
  the run before the executor, one instruction behind, visits the call.
- A diamond's branch is flagged at its join, not at its `if`.

The first version undid every summary sharing a variable with the dropped value. In
`assume(big(n))`, where `big` returns `x > 8` of a summarized loop's `x`, that undid the loop too,
and the four `*-assume_true` tasks went from SAFE in 9 s to UNKNOWN (137 s, 640 branches per walk).
Following only the taken side of a diamond's ite keeps the loop.

How often it matters (a scratch copy of `TaintCheck` that records why it drops a plan, over the
compiled classes, `<clinit>` left out): no counting loop of sv-benchmarks or swat-benchmarks was
dropped only for a return or an application call; 5 diamonds inside loops were (2 tasks,
`java-ranger-regression/apachecli_eqchk`, `nanoxml`), plus 133 straight-line diamonds, mostly
`return a < b;` helpers, and 4129 in the generated `handlerN` methods of `dispatcher`,
`virtual-dispatch` and `exception-dispatch`.

New tasks: `loop-summary` families `count-return`, `count-arg`, `count-return-chain`,
`count-field`, `ternary-return-in-loop` (n = 10, 100, 1000); `loop-summary-soundness` pairs
`return-assume`, `arg-assume`, `field-then-assume`, `array-store-then-assume`,
`return-objarray-index`, `return-into-callback`, `return-to-read`, `box-identity`,
`recursive-return`, `return-only-compare`.

Runs (300 s, 32 workers, coverage; base = `8cf27e4` with cfg-extraction `2708e35`, the new tasks
included):

| suite, property | base | new | changes |
|---|---|---|---|
| sv-benchmarks valid-assert | `run_20261127_185657`: 1115 | `run_20261127_195119`: 1115 | none |
| swat-benchmarks valid-assert | `run_20261127_191224`: 949 | `run_20261127_200646`: 984 | 20 UNKNOWN -> correct, none worse |
| sv-benchmarks no-runtime-exception | `run_20261127_192021`: 1300 | `run_20261127_201329`: 1300 | none |
| swat-benchmarks no-runtime-exception | `run_20261127_192946`: 1 | `run_20261127_202256`: 1 | none |

No false SAFE, no SA desync in any run, the same tasks with context loss (45, 61, 33, 0). The 20:
the SAFE variants of all five new `loop-summary` families at every n (UNKNOWN after about 155 s
before, SAFE in about 7 s now; `ternary-return-in-loop` at n = 10, 100 was SAFE already), their
violations at n = 1000, and `recursive-return_true`, `return-only-compare_true`. In the soundness
pairs every `_false` stays a violation; `return-into-callback` stays UNKNOWN both ways (the
comparator runs as a library callback), `return-to-read_true` UNKNOWN as before.

## Loop-state matching with live locals only, 2026-11-12

cfg-extraction `LoopHeads` (`2930f8c`) leaves locals that are dead at a loop head out of the
state the executor hashes there (and out of what must be concrete). On sv-benchmarks and
swat-benchmarks valid-assert it changed no verdict (`run_20261111_193209`, `_194711`), so the
suite `loop-liveness` shows where it matters (300 s, coverage):

| task | without liveness (`run_20261112_111222`) | with (`run_20261112_111606`) |
|---|---|---|
| `dead-input_true` | UNKNOWN (284 rounds) | SAFE (5 rounds, 3 loop-state prunes) |
| `dead-input-nested_true` | UNKNOWN (282 rounds) | SAFE (17 rounds, 15 prunes) |
| `dead-input_false` | VIOLATION | VIOLATION |
| `live-after-loop_false` | VIOLATION | VIOLATION |
| `handler-reads_false` | VIOLATION | VIOLATION |

The two soundness tasks catch a wrong liveness (checked by mutation, 120 s): ignoring exception
edges turns `handler-reads_false` into a false SAFE (`run_20261112_111508`), treating every local
as dead turns both into false SAFE (`run_20261112_111540`).

## Loop-state matching across frames, 2026-11-13

Loop-state matching (`LoopStateMatcher`) used to hash a state only when the head's method was the
only application frame on the stack, i.e. in practice only in `main`. Now each frame below the
head's contributes its call site and its locals live after the call (cfg-extraction
`LoopHeads.callSites`, loop facts version 3; a `LOOP_CALL` probe records them at the call). The
application frames must be contiguous (no callback), and only the callers' live locals must be
concrete. Suite `loop-frames` (300 s, coverage; one frame only: the same code with heads in
callees left unhashed, `run_20261113_122917`, 120 s; across frames `run_20261113_123557`):

| task | one frame | across frames |
|---|---|---|
| `callee-loop_true` | UNKNOWN (~60 rounds) | SAFE (5 rounds, 3 loop-state prunes) |
| `nested-callee_true` | UNKNOWN | SAFE (6, 3) |
| `instance-callee_true` | UNKNOWN | SAFE (8, 3) |
| `dead-caller-input_true` | UNKNOWN | SAFE (5, 4) |
| `two-sites_false` | VIOLATION | VIOLATION |
| `caller-local_false` | VIOLATION | VIOLATION |

Checked by mutation (120 s): leaving the call site out of the hash turns `two-sites_false` into a
false SAFE (`run_20261113_123002`), leaving the callers' locals out turns `caller-local_false` into
one (`run_20261113_123012`), and requiring every caller local to be concrete (no liveness in the
callers) makes `dead-caller-input_true` UNKNOWN again (`run_20261113_123024`).

Regressions (300 s, 32 workers, coverage), task by task: swat-benchmarks valid-assert
`run_20261113_123557` 739 points (729 before; identical on every older task, the 6 new ones
correct), sv-benchmarks valid-assert `run_20261113_124144` 1100, identical (loop-state prunes 48
as before: no sv-benchmarks task loops in a callee with a repeating concrete state);
no-runtime-exception (`--sa-no-runtime-exception`) `run_20261113_125659` 1302, identical (6 loop-state
prunes in callees, none before, without a verdict change). No SA desync. The probes cost about 1% of the rounds of the runs
that use their whole time.

## Hand-written facts (`user-facts`), 2026-11-12

Facts written into the source with SWAT's annotations module (`@Irrelevant`, `@Target`,
`Swat.beginIrrelevant/endIrrelevant`, `Swat.summary()`; see SWAT's CLAUDE.md, "Hand-written
facts"). 300 s, coverage; with facts `run_20261112_121835`, `--no-user-facts`
`run_20261112_121848`:

| task | without facts | with facts | fact assumed |
|---|---|---|---|
| `irrelevant-method_true` | UNKNOWN (188 rounds) | SAFE (2 rounds) | `@Irrelevant Main.record(I)V` |
| `irrelevant-method_false` | VIOLATION (4) | VIOLATION (2) | same |
| `irrelevant-region_true` | UNKNOWN (182) | SAFE (2) | the region in `main` |
| `irrelevant-region_false` | VIOLATION (4) | VIOLATION (2) | same |
| `summary_true` | UNKNOWN (193) | SAFE (2) | the `Swat.summary()` |
| `summary_false` | VIOLATION (103) | VIOLATION (3) | same |
| `target_false` | SAFE (pre-check: no assertion), wrong | VIOLATION (5) | (a target, not an assumption) |
| `target_true` | SAFE | SAFE (6) | |

- **Irrelevance:** the logging branches (3^12 paths) cannot be sliced by SWAT's relevance
  analysis, because the assertion reads a `HashMap` and all library state is one location (`g:lib`).
  With the fact they are no decisions (the walk shows 37 merged branches), and one path is left.
- **Summary:** without it every `n` up to 2000 is its own path (the sum is quadratic, so SWAT's
  affine loop summaries do not apply); with it one path covers all, with `s = n(n-1)/2` as a
  formula, and the solver finds `n = 101` for the violation.
- **Target:** without the fact the program has no target at all and SAFE is the only answer; with
  it, the prepared classes throw at the start of `exec`, the pre-check (on the prepared classes) is
  not proven, and the search reaches it.
- **Trust:** the facts are not checked. A wrong one can hide a violation; the explorer logs
  `[USER FACTS] SAFE assuming 1 user fact(s): ...` and `stats.json` lists them (`user_facts`).
  No SA desync in any of the runs.

Regressions with the change (user facts only where a task asks for them; 300 s, 32 workers,
coverage), task by task against the runs before it: swat-benchmarks valid-assert
`run_20261112_123007` 717 points (698 before, identical on every older task; the 13 new
`loop-liveness` and `user-facts` tasks all correct); sv-benchmarks valid-assert
`run_20261112_123611` 1100, identical; no-runtime-exception (`--sa-no-runtime-exception`)
`run_20261112_125129` 1302 vs 1300 (`objects06` SAFE instead of UNKNOWN: the baseline ran out of
CPU time after 224 rounds, this run finished its search at 240). No false SAFE, no SA desync.

### `@Irrelevant` over callees (2026-11-12)

A fact now covers everything called from the irrelevant code: the executor marks a frame entered
from a covered call site and treats every branch above it as covered (SWAT's CLAUDE.md, "Hand-written
facts"). New pairs, 300 s; with facts `run_20261112_140159`, `--no-user-facts` `run_20261112_140215`
(and `run_20261112_135537` for the older tasks):

| task | without facts | with facts |
|---|---|---|
| `irrelevant-callee_true` (constructor, `format`, `pad` below `record`) | UNKNOWN (173 rounds) | SAFE (2) |
| `irrelevant-dispatch_true` (interface call, recursion) | UNKNOWN (195) | SAFE (2) |
| `irrelevant-region-callee_true` (helper called from a region) | UNKNOWN (188) | SAFE (2) |
| `irrelevant-shared_true` (helper also called from `main`) | UNKNOWN (206) | SAFE (3) |
| their `_false` twins | VIOLATION (4, 4, 4, 82) | VIOLATION (2 each) |

`irrelevant-shared_false` is the soundness check: the helper's branch decides the violation when
`main` calls it. A fact that outlives the irrelevant frame (checked by mutation: the frame count
never decremented) makes it a false SAFE (`run_20261112_140553`); the real code finds it.

Not covered: application code that a library calls back (e.g. a consumer passed to
`ArrayList.forEach`). The executor does not track symbolic values through library code; such
callbacks are symbolic context loss with or without a fact. The same task with a lambda instead
of an anonymous class hit an executor bug ("Addresses must match" in the value fetch of the
lambda's frame): the executor took the `forEach` call's frame for the lambda body's. Fixed on
2026-11-13 (branch `niklas/executor-fixes`): such a lambda is now a callback like the anonymous
class.

Regressions (300 s, 32 workers, coverage): swat-benchmarks valid-assert `run_20261112_141433`
729 points (identical on every older task; the 8 new tasks correct), sv-benchmarks valid-assert
`run_20261112_142056` 1100, identical. No false SAFE, no SA desync.

## Hand-written facts in the extractor (`extractor-facts`), 2026-11-13

The extractor now reads the hand-written facts itself (`--user-facts`, cfg-extraction
`facts/UserFacts`; see SWAT's CLAUDE.md, "Hand-written facts"): `@Target` natively (also in the
pre-check, so neither needs prepared classes any more), `@Irrelevant` and regions on the graph's
nodes, `Swat.summary()`'s dead loop side, and two new kinds of fact: library facts (a stub file
with the families of library state each method touches, and `nocallback`) and `@NotCalledBack`.
120 s, coverage; with facts `run_20261113_134625`, `--no-user-facts` `run_20261113_134651`, facts
without the second relevance pass `run_20261113_134736`:

| task | without facts | with facts | assumed |
|---|---|---|---|
| `library-effects_true` | UNKNOWN (56 rounds) | SAFE (2) | 4 library facts |
| `library-effects_false` | VIOLATION (28) | VIOLATION (28) | |
| `not-called-back_true` | UNKNOWN (57) | SAFE (1) | `@NotCalledBack` |
| `not-called-back-refuted_false` | VIOLATION (2) | VIOLATION (2), the fact refuted at run time | |
| `irrelevant-checked_true` | SAFE (2) | SAFE (2) | none: relevance confirms it |
| `irrelevant-refuted_false` | VIOLATION (2) | VIOLATION (2), the fact refuted | none |
| `irrelevant-caller_true` | UNKNOWN (55) | SAFE (2); UNKNOWN without the second pass | `@Irrelevant` |

- **Library facts:** `library-effects_true` is `user-facts/irrelevant-method_true` without
  `@Irrelevant`: with the StringBuilder and HashMap families, the relevance analysis slices the
  logging by itself. Its pair, where the assertion reads the log, stays a VIOLATION.
- **`@NotCalledBack`:** `Main.toString()` asserts and overrides a library method, so without the
  fact every library call is a target point and no logging branch can be sliced. In sv-benchmarks
  that rule fires in 113 of 978 valid-assert graphs (10 of them UNKNOWN), where no facts may be
  used. A wrong fact on a method that the first run calls back is refuted by the executor (stats:
  `user_facts.refuted_at_run_time`), which rules out SAFE; on a path that is pruned before the
  callback happens it is not, so the fact stays an assumption.
- **`@Irrelevant` checked:** the relevance analysis refutes a fact whose code holds a target; before
  `dfs` also ignored the executor's `merged` flag for it, `irrelevant-refuted_false` came out a
  false SAFE (`run_20261113_130828`). Where the analysis slices the branch anyway the fact is not
  counted (`irrelevant-checked_true`: "assumed 0"). A second pass assuming the facts slices the 12
  branches in `main` that only feed `log()` in `irrelevant-caller_true`; the executor's fact alone
  covers only `log()`'s own branch.
- **`@Target`, `Swat.summary()`:** `user-facts` unchanged with the new rewrite
  (`run_20261113_131113`: 16/16); the extractor marks the target and the dead side on unprepared
  classes too.

Regressions (300 s, 32 workers, coverage), task by task against the loop-frames runs:
swat-benchmarks valid-assert `run_20261113_131347` 750 points (739; every older task identical,
the 7 new ones correct), sv-benchmarks valid-assert `run_20261113_131933` 1100, identical,
no-runtime-exception `run_20261113_133458` 1302, identical. No SA desync.

**Not done** (ideas in the request, with the reason):

- *Aliasing* (`@Unique`, `@NotAliased`): data-flow locations have no object identity (fields by
  name and type, no points-to analysis), so a non-aliasing fact has nothing to refine. It needs
  allocation-site locations first.
- *Dispatch* (`@Calls`, `@OnlyImplementations`): unresolved dispatch marks 22 of 514 swat-benchmarks
  and 23 of 978 sv-benchmarks graphs incomplete (reflection 6 and 4); that only loses the walk
  there, soundly. Not attempted for lack of a task where it decides the verdict.
- *Exceptions* (`@NoThrow`): a call site's runtime-exception point also covers a null receiver,
  which a library fact cannot speak to, and the pre-check's closed world must stay checked; a
  checked version needs the pre-check's nullness and a run-time check of the fact.
- *Hidden code paths* (`@EntryPoint`, `@AsyncEntry`, `@ReflectiveTarget`): for threads, declared
  entry points do not make the lockstep walk valid (interleavings); reflective targets are rare (see
  dispatch).
- *Input domains* (`@Range`): an assumption about the environment for the executor and explorer
  (like `Verifier.assume`), not a fact for the extractor; it is the only kind that could make the
  real-tools SAFE tasks reachable, and stays open.
- *Loop invariants* (`Swat.invariant`): need an inductive check (a solver query per loop).

Found on the way, and fixed (branch `niklas/more-fixes`, on `niklas/executor-fixes`, merged here):

- **`Class.desiredAssertionStatus()` read and wrote all library state** (cfg-extraction
  `e81bd99`). javac calls it in the static initializer of every class with an `assert`. An earlier
  fix (cfg-extraction `1bef88d`, 2026-10-26) stopped counting it as reflection (which read and
  wrote *everything*, location `*`, and made every branch of MinePump and securibench relevant);
  from then on it fell through to the generic library heap call: it read and wrote `g:lib` and
  every array kind, and could call back. A statement that may run such an initializer gets those
  effects, and the assertion reads the `$assertionsDisabled` field the initializer writes, so all
  library state and all arrays were relevant wherever an assertion sits outside the entry class. (A
  third, unrelated fix, SWAT `41f4072`, 2026-11-03, was about loop-state matching, which stopped
  reporting states at this call.) Now it is pure. New `relevance` family `assert-in-class` (a loop
  that only appends to a StringBuilder, the assertion in a nested class), 300 s: before
  (`run_20261113_150434`) SAFE/VIOLATION after 12/4 (n = 10) and 102/19 rounds (n = 100), UNKNOWN
  for n = 1000; after (`run_20261113_143137`) all six in 2 rounds. It changed no relevance result in
  sv-benchmarks (978 graphs, 1380 irrelevant branches before and after): there the assertions sit
  in the entry class, or nothing around them touches library state.
- **The executor failed on `StringBuilder.append(Object)` with an application `toString()`**
  (SWAT `294187d`): a library model is applied only when the call's next instruction is its own end;
  a callback runs first, so no model was applied and the builder's shadow kept its old chars as if
  known ("Concrete value of the StringBuilder does not match the value in the stack"). Now such a
  call makes a StringBuilder receiver's chars unknown if the method may change them (read
  concretely next time), always with context loss (what the callback contributed is untracked);
  a modelled container whose call runs application code is context loss when its contents or the
  arguments are symbolic (its model is not applied either). Agent test `JdkContainerAgentSpec`
  (`appendCallback`, fails without the fix). The callback's own branches stay untracked, as for
  every library callback.

Regressions with both fixes (300 s, 32 workers, coverage), task by task against the runs above:
swat-benchmarks valid-assert `run_20261113_143137` 759 (750; every older task identical, the 6
new ones correct), sv-benchmarks valid-assert `run_20261113_143723` 1100, identical,
no-runtime-exception `run_20261113_145251` 1302, identical. No SA desync.

## Hand-written facts on `real-tools`, 2026-11-12

Can hand-written facts give new verdicts, or faster ones, on the two real tools (GNU getopt,
opencsv's `CSVParser`)? `scripts/real_tools_facts.py` generates the variants (facts in the harness,
or in a copy of the tool's source). 300 s, 16 workers, coverage; facts `run_20261112_231142`,
unchanged tasks `run_20261112_230441`:

| task | facts | verdict | rounds | queries | context loss |
|---|---|---|---|---|---|
| `getopt-minitar_false` | none | UNKNOWN | 97 | 293 | no |
| `getopt-harness_false` | 4× `@Irrelevant` (usage, version, doCreate, doList) | UNKNOWN | 97 | 293 | no |
| `getopt-minitar_true` | none | UNKNOWN | 97 | 293 | no |
| `getopt-harness_true` | same 4 | UNKNOWN | 97 | 293 | no |
| `getopt-wrong_false` | **wrong**: irrelevant region around the option loop | **SAFE (false)** | 1 | 0 | no |
| `opencsv-import_false` | none | VIOLATION | 23 | 38 | yes |
| `opencsv-region_false` | region around the embedded-quote block | VIOLATION | 22 | 36 | yes |
| `opencsv-toarray_false` | `Swat.summary()` for `List.toArray` | VIOLATION | 23 | 38 | **no** |
| `opencsv-import_true` | none | UNKNOWN | 183 | 353 | yes |
| `opencsv-both_true` | both | UNKNOWN | 184 | 325 | yes |

**Answer: no new verdict and no real speed-up from correct facts; the fewest facts that change a
verdict is one, and it is wrong.**

- **getopt:** the only correct facts are on the harness's exit-code code, and SA reachability
  pruning already drops those paths (the runs are identical; 2 of the 4 facts are ever reached).
  Every branch inside getopt decides the option it returns or `optind`, which the assertion depends
  on, so nothing there is irrelevant. The one fact that "works", marking the option loop irrelevant,
  is wrong: it turns the VIOLATION task into a false SAFE in one round. What limits getopt is String
  solving (about half the time in Z3, single queries up to 52 s) and the unbounded argv strings.
- **opencsv:** two correct facts. The embedded-quote block only shapes a field's characters (one
  round fewer). The `toArray` summary is the same code, element by element, and removes the context
  loss from the VIOLATION task (a VIOLATION is not downgraded by context loss, so it changes no
  verdict). The SAFE task still had context loss (`ArrayList.get` of a token lost it on some paths,
  even through the concrete type) and, more fundamentally, the input line is unbounded: the search
  keeps trying lines of 7 to 25 characters until the CPU limit, so no path enumeration ends.
- **Why the `user-facts` tasks work and these do not:** facts help where there are decisions that
  the property does not depend on (logging, formatting) or loops with a closed form. A parser's
  branches are exactly what decides the parsed result the property reads. What would help here are
  facts of another kind: an input domain (a bounded line or argv, which changes the property, so an
  assumption rather than a fact about the code), or a summary of the whole parse loop with an
  invariant (e.g. "the number of fields is at most the number of separators plus one"), which needs
  a checked, not a trusted, summary to be worth it. And two executor gaps: modelling
  `List.toArray`, and the context loss of `ArrayList.get` on tokens built by `StringBuilder`.

**Executor gaps closed (2026-11-13, branch `niklas/executor-fixes`):** `List.toArray(T[])` is
modelled, and a list built by appending keeps its element shadows in order, so `get(i)` and
`toArray` no longer lose the empty fields (StringBuilder.toString() returns one shared `""`
object for every empty field: one object, several shadows, which the lookup by address could not
tell apart). The facts above are no longer needed for that: unmodified `real-tools`
(`run_20261113_113351`) has no context loss left in either opencsv task. `opencsv-import_true` is
still UNKNOWN (CPU limit after 183 rounds): the unbounded line remains. Regressions with the fixes (on `niklas/annotations`, 300 s, coverage), task by task:
swat-benchmarks valid-assert `run_20261113_113642` 729, sv-benchmarks valid-assert
`run_20261113_114227` 1100, no-runtime-exception `run_20261113_115750` 1302, all identical; no SA
desync; tasks with context loss 12 -> 10 in swat-benchmarks (the two opencsv tasks), unchanged
(54, 36) in sv-benchmarks.

## Reused local slots, 2026-12-03

SootUp's bytecode frontend makes one Jimple local per local slot, typed by the first value stored
in it, and the extractor runs no BodyInterceptors. So variables that javac puts in a reused slot
share a local (one data-flow location), and the later ones carry the first one's type.

**`LocalSplitter` (cfg-extraction `9739a16`).** It only renames: a local
becomes one local per web of definitions and uses (`a#0`, `a#1`); statements, edges and positions
stay the same. Sweep over the 636 sv-benchmarks graphs (prepared classes): node ids, edges, branch
keys and target points identical in all 636, data-flow facts equal up to renaming and splitting;
irrelevant branches 1665 -> 1672 (valid-assert, 3 graphs gain, none lose) and 2606 -> 2611
(no-runtime-exception). Runs (300 s, 32 workers, coverage), against the 2026-11-27 runs of the
same code:

| suite, property | base | new | changes |
|---|---|---|---|
| sv-benchmarks valid-assert | `run_20261127_195119`: 1115 | `run_20261203_141743`: 1115 | none; `argv-tasks/MathHelper_true` 6 -> 3 rounds |
| swat-benchmarks valid-assert | `run_20261127_200646`: 984 | `run_20261203_143308`: 984 | none |

No SA desync in any of them.

**False SAFE: the wrong type (fixed below).** The split locals keep the slot's first type. An array in a
slot that first held an `int` is typed `int`, and `DataflowFacts.arraysIn` derives the array
kinds a library call may write from the arguments' types, so `Arrays.fill(marks, 1)` writes only
`g:lib`, not `a:int`. A region with that call is sliced, and the violation behind it is never
reached: `relevance-soundness/library-array-reused-slot_false` is SAFE
(`run_20261204_125402`), its control `library-array_false` (own slot) a violation.

The other uses of local types (2026-12-04; tasks in `relevance-soundness` and `sa-soundness`,
runs `run_20261204_132614` and `run_20261204_132657`, before the fix):

- Array accesses: an array in a slot that first held an array of another element type gets that
  kind. `d[0] = 1.0` on a `double[]` in an `int[]`'s slot writes `a:int`, while a callee reads its
  correctly typed parameter as `a:double`: a false SAFE (`relevance-soundness/array-kind-reused-slot`).
  (A slot that first held a primitive leaves the element kind unknown, which reads and writes all
  kinds.)
- Receiver types: `ReceiverTypeResolver` skips a definition of the receiver whose right-hand side
  has a type that cannot hold the receiver. `r = sh` with `sh` in an `int`'s slot is skipped, so
  `r.area(b)` only dispatches to the other definition's class, and an assert in the skipped
  class's `area` is not in the graph: a false SAFE (by pruning, no slicing involved;
  `sa-soundness/receiver-reused-slot`). Thrown types are traced the same way one definition
  further, so the throw's THROW edge can miss a handler, but its pseudo exception edges reach every
  handler that might catch it: no false SAFE (`sa-soundness/throw-reused-slot`, the walk resyncs).
- Division guards: a divisor typed `float` (a slot that first held a `float`) gets no guard, so
  the graph lacks a branch SWAT reports: a desync, which rules out SAFE
  (`sa-soundness/divisor-reused-slot`: the violation is found, the SAFE variant stays UNKNOWN).
  The class preparation keeps a slot only for values of the same width (ASM's
  `LocalVariablesSorter`), so a `double` followed by an `int` gets two slots there.
- String concatenation counts as pure if all its operands have value types. With javac 17.0.21,
  objects are first turned into strings by `String.valueOf(Object)`, a call with the callback
  effects, so a wrong type does not matter there; class files that pass objects to the
  concatenation directly would be affected.

In sv-benchmarks the facts lack such a write in 3 graphs (`jbmc-regression/RegexSubstitution01-03`,
`Arrays.toString(Object[])`), without changing a verdict.

Two fixes were considered: SootUp's `TypeAssigner` after the `LocalSplitter` gives the locals
their types (the facts of the task and the three graphs are then right), but inserts casts where
a local holds `null` (`jbmc-regression/NullPointerException2-4`: one more node, a cast that counts
as a no-runtime-exception target point). Or `arraysIn` also takes the array kinds of the called
method's declared parameter types, which are always right; that covers library calls only, not
the array accesses and receiver types above.

**Fix (2026-12-04, cfg-extraction `9739a16`; in SWAT with this section).** cfg-extraction `LocalTypeAssigner` runs
SootUp's `TypeResolver` on a copy of the body (after the `LocalSplitter`) and moves only the
types of the body's own locals back; the casts it inserts stay in the copy. The typing makes each
local a supertype of the values assigned to it, and the casts sit at uses the bytecode verifier
has already checked, so the types hold without them. Sweep over the 636 sv-benchmarks graphs:
node ids, edges, branch keys and target points identical to the base in all 636 (also in
`NullPointerException2-4`), data-flow facts identical to the plain `TypeAssigner`'s in the other
633, no type inference failure. Spec: cfg-extraction `LocalTypesSpec` (fails without the
interceptor, and with the plain `TypeAssigner` on the inserted cast).

The receiver task then still came out SAFE, now by slicing: with both call edges in the graph,
the branch that only picks the receiver (`r = sh` or `r = new Square()`) was irrelevant, since the
relevance analysis did not count the receiver as read by the call. This is independent of slot
reuse: `relevance-soundness/dispatch-result` (`r = val == 3 ? new Circle() : new Square()`, the
assert's guard reads `r.area()`) was a false SAFE as well, found correctly without slicing. (A
task in which the shapes themselves contain an assert hides it: `new Circle()` may then run
Circle's static initializer, which writes `$assertionsDisabled`, so the branch is relevant
anyway.) Fix in SWAT's `Relevance.py`: a call site with more than one callee is an implicit branch
on its receiver; its result and its callees' global writes depend on the receiver, and the
receiver is relevant once a callee may reach a target, end the program or run a relevant branch.
Unit tests in `test_relevance` (three fail without it). Irrelevant branches on sv-benchmarks:
1672 with and without it.

Runs with both fixes (300 s, 32 workers, coverage):

| suite, property | before | after | changes |
|---|---|---|---|
| sa-soundness | `run_20261204_132614`: 1 false SAFE | `run_20261204_134144`: 0 | `receiver-reused-slot_false` found, `divisor-reused-slot_true` SAFE |
| relevance-soundness | `run_20261204_132657`: 2 false SAFE | `run_20261204_134229`: 0 | `array-kind-`, `library-array-reused-slot_false` found; `library-array-reused-slot_true` UNKNOWN like its control |
| sv-benchmarks valid-assert | `run_20261203_141743`: 1115 | `run_20261204_134310`: 1115 | none |
| swat-benchmarks valid-assert | `run_20261203_143308`: 984 | `run_20261204_135840`: 1001 | only the new tasks (all `_false` found; `library-array*_true` UNKNOWN) |

No SA desync in any of them.

## Field locations by declaring class, 2026-12-04

Field locations were `f:<name>:<type>`: fields of unrelated classes with the same name and type
were one location. They are now `f:<class>.<name>:<type>` by the class declaring the field
(cfg-extraction `aeab061`, `FieldLocations`). javac names a field reference by the static type of
the expression (`a3.x` with `x` declared in `A1` is `A3.x`, `Sub.s` with `s` declared in `Base` is
`Sub.s`), so the class in the instruction is not enough; `FieldLocations` resolves each reference
the way the JVM does (the class, its superinterfaces, its superclass) on the finished graph. If a
reference cannot be resolved (a class missing from the view), all fields of its name and type
fall back to `f:<name>:<type>`, so no two references to one field get different locations. A
field hidden by a subclass's field of the same name is a location of its own. Spec: cfg-extraction
`FieldLocationsSpec` (inherited, hidden, unrelated, static through a subclass, interface field,
unresolved class; five of its seven tests fail with the old locations).

Sweep over the 636 sv-benchmarks graphs (prepared classes) against the v0.3.3 graphs: node ids,
edges and target points identical in all 636; the data-flow facts of 627 graphs differ, all only
by the finer field locations (mapped back to name and type they are equal); in 194 graphs a name
and type now belongs to fields of several classes (often `$assertionsDisabled`, one per class with
an assert; `apachecli_eqchk`: `options`, `option`, `required`); no fallback. Irrelevant branches
stay at 1672 of 8499 (valid-assert) and 2611 (no-runtime-exception): no branch changes, in
these small programs the split fields are not what kept a branch relevant.

New tasks: `relevance/field-same-name` (the loop's branches update `Log.count`, the assert's guard
reads `Hits.count`) and the `relevance-soundness` pairs `field-inherited` (written through `A3`,
read through `A1`), `field-inherited-static` (written as `Sub.s`, read as `Base.s`) and
`field-hidden` (`Hiding.h` and `Base.h`; only the write in `Base`'s method reaches the guard).
Rounds for `field-same-name`, v0.3.3 vs new:

| n | SAFE | VIOLATION |
|---|---|---|
| 10 | 12 vs 2 | 4 vs 2 |
| 100 | 102 vs 2 (96 s vs 6 s) | 19 vs 2 |
| 1000 | TO (61 rounds) vs 2 (13 s) | TO (61 rounds) vs 2 (12 s) |

Runs (300 s, 32 workers, coverage):

| suite, property | base (v0.3.3) | new | changes |
|---|---|---|---|
| sa-soundness | `run_20261204_134144`: 0 false SAFE | `run_20261204_150625`: 0 | none |
| relevance-soundness | `run_20261204_150921`: 0 false SAFE | `run_20261204_150708`: 0 | none (the field pairs are right with both) |
| relevance | `run_20261204_150956`: 36 of 38 | `run_20261204_150743`: 38 of 38 | `field-same-name_n1000` both found |
| sv-benchmarks valid-assert | `run_20261204_134310`: 1115 | `run_20261204_151340`: 1115 | none |
| swat-benchmarks valid-assert | `run_20261204_135840`: 1001 | `run_20261204_152906`: 1019 | only the new tasks (all right) |

No SA desync in any of them (divergences and resync retries as in the base runs). Precheck gate:
0 contradictions (432 no-runtime-exception and 3 valid-assert proofs; the precheck jar does not
contain the changed classes).

## Static and special calls resolved like the JVM, 2026-12-17

**Bug (false SAFE, SA only).** The extractor looked the target of an `invokestatic` or
`invokespecial` up in the class the bytecode names. javac names the class the call is written
against: an inherited static called unqualified or through a subclass (`invokestatic Sub.check`,
declared in `Base`), and `super.m()` names the direct superclass even when `m` is declared further
up or is an interface default. The view has the method only in its declaring class, so the call
became a library leaf: no CALL edge, not incomplete, and static methods are never callback
targets. An assert behind such a call was missing from the graph and DFS pruned the side leading
to it. Found through the Vul4J probe (entry 44: `invokestatic PercentCodec.containsCharacter`, a
static of `Codec`, gave the only SA desync of the probe).

New `sa-soundness` pairs: `inherited-static` (`Sub.check(a)`, `check` static in `Base`),
`super-grandparent` (`super.check(a)` with `check` two classes up) and `super-default`
(`super.check(a)` resolving to an interface default). Fix: cfg-extraction `b0d2b8e`
(`ReceiverTypeResolver.resolveNamed`: invokestatic up the superclass chain, JVMS 5.4.3.3, no
default methods; invokespecial up the chain, then the most specific default method; a chain that
leaves the view stays a library leaf, unless an application default could run; a chain without
the method makes the call incomplete; metadata `callsResolvedThroughSupertype`).

Runs (300 s, 16 workers, coverage, valid-assert):

| suite | base (v0.3.4) | new | changes |
|---|---|---|---|
| sa-soundness | `run_20261217_151838`: 3 false SAFE | `run_20261217_153012`: 0 | the three new `_false` tasks: SAFE -> VIOLATION |
| relevance-soundness | `run_20261217_153448`: 0 false SAFE | `run_20261217_153219`: 0 | none |
| virtual-dispatch | `run_20261217_153538`: 30/30 | `run_20261217_153327`: 30/30 | none |
| exception-dispatch | `run_20261217_153610`: 20/20 | `run_20261217_153359`: 20/20 | none |

No SA desync in any of them; the new `_true` tasks are SAFE with a verified walk into the callee.
Sweep over the 636 sv-benchmarks graphs: no call there is resolved through a supertype, and the
graphs are identical up to the order of edges and sets (which varies between runs of one jar).
sv-benchmarks harness runs: not done here.

## Built-in no-callback model; lambda and method-reference initialization, 2026-12-17

**Change.** Once a callback may reach an assert, every library call site is an assertion point,
except those the extractor proves run only JDK code. That list was a few pure calls; cfg-extraction
`90dac27` adds `NoCallbackModel` (B3 Part 1 of the Vul4J action items): final value classes with
value arguments, `append(Object)`/`String.valueOf(Object)`/concatenation of a provable String or
box, `equals` of String and the boxes, `getClass()`, lambda creation, `print`/`println` on
`System.out`/`err` if nothing on the classpath names `setOut`/`setErr`, and JDK exception
constructors on a new object. The Vul4J driver graphs had 68/137/20 assertion points with the rule
vs. 3/1/1 without (entries 17/42/44). Review fixes in `ec244ae` (concatenation decided by the
operands' definitions, not the inferred local types; an array base visited twice).

**Bugs (false SAFE, SA only), fixed with it.**
- N2 (`90dac27`): creating a lambda initializes its functional interface's superinterfaces with
  default methods (JVMS 5.5); the `invokedynamic` was no static-initializer trigger.
  `lambda-iface-clinit_false`: SAFE with the old jar.
- N5 (`f7f9445`): a method reference `Foo::m`/`Foo::new` initializes `Foo` when it runs; run by
  library code (`IntStream.map(Foo::m)`), the callback check looked only at `Foo.m`'s body.
  `methodref-clinit-callback_false`: SAFE with `90dac27` (`run_20261217_202042`).

New `sa-soundness` pairs: the traps of the model (`append-object-callback`, `hash-callback`,
`print-setout-callback`, `super-ctor-callback`: the call must stay a site), `lambda-iface-clinit`,
`methodref-clinit-callback`.

Runs (300 s, 16 workers, coverage, valid-assert):

| suite | base | new (`f7f9445`) | changes |
|---|---|---|---|
| sa-soundness | v0.3.4 `run_20261217_155057`: 1 false SAFE (`lambda-iface-clinit_false`); `90dac27` `run_20261217_202042`: 1 (`methodref-clinit-callback_false`) | `run_20261217_202224`: 0 | those two: SAFE -> VIOLATION; `methodref-clinit-callback_true` SAFE -> UNKNOWN |
| relevance-soundness | v0.3.4 `run_20261217_155206` | `run_20261217_202421` | none |

The four trap pairs are UNKNOWN with both jars (the callback stays a site, so nothing is pruned).
Sweep over the 636 sv-benchmarks graphs (original and prepared classes), v0.3.4 vs `f7f9445`:
nodes and edges identical (up to set order); 109 graphs (securibench and others whose callbacks
reach an assert) lose 267 assertion points, all library call sites the model clears
(`String.contains("<bad/>")`, `StringBuffer.append(char)`, `println(String)`, `AssertionError()`);
no `new AssertionError` point is lost and neither N2 nor N5 adds a point there. SAGraph loads all.

## Instrumentation scope in the extractor (extractor side), 2026-12-17

**Change (cfg-extraction, B2 of the Vul4J action items, extractor side only).** With
`--instrumented-include/-exclude` (the executor's effective scope), classpath classes outside the
scope become library code in the graph, as the executor does not instrument them (the Vul4J and
OWASP desyncs in third-party jars, e.g. commons-codec). The extractor keeps a class that names
`AssertionError`, makes a reflective call or an unusual `invokedynamic`, or names an application
class (transitively); fields and static initializers of the other classpath classes are library
state (`g:lib`); classes that may start threads are listed in `libraryAsyncEntries`, and SWAT
must then not use the graph. SWAT does not pass the options yet, so nothing changes for SWAT runs.

New `sa-soundness` pairs, `scope-*` (helpers in `com/google/swatscope`): `assert-helper` (the assert
in an out-of-scope class: pulled in), `calls-app` (an out-of-scope class calls an application
static: pulled in), `lib-field` (a library method writes a field the assert reads: `g:lib`; without
the mapping the `b == 7` branch is irrelevant, checked on the graph), `override-callback` (an
application override of an out-of-scope method, called back), `thread` (an out-of-scope class
starts a thread: `libraryAsyncEntries`). They only test the scope once SWAT passes it; with the
whole classpath expanded (today) `run_20261217_203753` gives no false SAFE (assert-helper,
lib-field, thread: both right; calls-app, override-callback: UNKNOWN), and sa-soundness and
relevance-soundness (`run_20261217_203953`) are otherwise unchanged.

Sweep over the 636 sv-benchmarks graphs: without the options identical to the previous jar; with
`sv-comp.cfg`'s lists identical too, original and prepared classes (no sv-benchmarks class is out
of scope except the harness, a carve-out), up to the new `scope` metadata.

## Callback RTA, 2026-12-17

**Change (cfg-extraction `b8187bb`, B3 Part 2 of the Vul4J action items).** A callback counts only
if the program may create an object library code could call it on: `InstantiatedTypes`, a rapid
type analysis from a `main` entry (on by default, `--no-callback-rta`; open, i.e. every callback
counts as before, on reflection, deserialization, the JDK's by-name services, calls into code
not in the view, and similar; see cfg-extraction `CLAUDE.md`). Dropped callbacks are listed in
graph metadata `callbacksDroppedByRta` (nothing in SWAT reads it yet). Also in the commit: a
class with a supertype missing from the view has all its methods as callback candidates (gap
(a)), and a method reference `Base::m` may run the overrides of `m`.

**Bug (false SAFE, SA only), fixed with it.** `list.forEach(Base::m)` on a `Sub` whose override
asserts: only `Base.m` counted as the lambda target. `methodref-virtual-callback_false`: SAFE with
`b29161b` (`run_20261217_210440`).

**Found, not SA:** an assert in a shutdown hook (`Runtime.addShutdownHook`, the hook reads a
static set from an input) was SAFE with SA off as well: the graph is rejected
(`async_entry_sites`) and the executor does not see the input's value as symbolic in the hook
thread, so the branch is never flipped. Not added as a task (it is an executor issue).

New `sa-soundness` pairs, `callback-*`: the object that calls back is created by the entry
class's initializer (`entry-clinit`), by library code from `Item::new` (`ctor-ref`), as an enum
constant reached by a class literal (`enum-literal`), inside another callback (`in-callback`), by
the factory of `Verifier.nondetObject` (`nondet-object`), by reflection (`reflect-instantiate`:
the analysis opens), and next to a class never created (`unrelated-class`); plus
`methodref-virtual-callback`. With `--sa-no-callback-targets` (`run_20261217_211028`) every
`_false` of them but `ctor-ref` is SAFE, so each one catches a callback dropped wrongly.

Runs (300 s, 16 workers, coverage, valid-assert):

| suite | base (`b29161b`) | new (`b8187bb`) | changes |
|---|---|---|---|
| sa-soundness | `run_20261217_210440`: 2 false SAFE (`methodref-virtual-callback_false`, `callback-shutdown-hook_false`, the latter since removed) | `run_20261217_212022`: 0 | `methodref-virtual-callback` SAFE -> UNKNOWN (both) |
| relevance-soundness | `run_20261217_203953` | `run_20261217_212143` | none |

The `callback-*` pairs are UNKNOWN with both jars, like the no-callback traps (the callback
stays). Sweep over the 636 sv-benchmarks graphs vs `b29161b`, original and prepared classes: nodes,
edges and `runtimeExceptionPointIds` identical; the analysis is closed on 631 (prepared: 624),
open on 5 (12: missing classes, `Class.forName`, `Class` reflection); 7 securibench graphs that
never call `getWriter()` (Basic19/20/21/24, Pred1, Sanitizers3/5) lose their 23 library-call
points, as the PrintWriter mock is never created; no `new AssertionError` point is lost.

**Bug (false SAFE, SA only), found in review, fixed in cfg-extraction `9b95606`.** The analysis
opened on a call only by the class the call names. `Res.getBundle(n)` with `Res extends
ListResourceBundle` names `Main$Res` and runs `ResourceBundle.getBundle`, which creates `Res` by a
computed name and calls back into `getContents`: the analysis stayed closed, dropped the callback,
and the path was pruned (reviewer's run `run_20261218_035217`: violation -> safe). Now a call is
checked by the code it may run (the superclass chain from the first library class, so a subclass
of an open class is open). New pair `callback-inherited-open`. Runs (same settings):
sa-soundness `run_20261218_040924` vs `run_20261217_212022` and relevance-soundness
`run_20261218_041102` vs `run_20261217_212143`: no change but the new pair (both UNKNOWN), no false
SAFE. Sweep vs `b8187bb`, original and prepared classes: identical graphs and RTA states.

## Instrumentation scope and callback checks in SWAT, 2026-12-18

**Change (SWAT, B2 SWAT side and B3 part 4 of the Vul4J action items).** SWAT's drivers pass the
executor's instrumentation scope to the extractor (`svcomp/InstrumentationScope.py`: from
`Prepare`'s JSON, else the helper main `prepare/InstrumentationScope`; `--sa-whole-classpath`
for the old behaviour), and reject a graph with `libraryAsyncEntries`. The executor reports each
callback from library code with the library call it ran under (`TraceDTO.callbacks`); one under a
`noCallback` call site or into a method in `callbacksDroppedByRta` rules out SAFE
(`SAGraph.refuted_by_callbacks`). TargetDriver passes `--callback-rta-roots` (main of `--target`)
for a window entry, and has opt-in class preparation (`--prepare-classes`).

Checks (by hand, `SymbolicExplorer.py`, sv-comp.cfg, SA on, `--cpu-limit 200`, not the harness):

- Extractor on the prepared classes of 212 of the 636 sv-benchmarks tasks (every third), with and
  without the scope SWAT passes for sv-comp.cfg: identical graphs, up to the order of edges and of
  the callback metadata lists.
- `scope-*`, scope / whole classpath: `assert-helper`, `lib-field`, `thread` right in both
  (`thread`'s graph rejected with the scope: `com/google/swatscope/Spawner`); `calls-app`,
  `override-callback` UNKNOWN in both (context loss from the callback). `loop-state/
  excluded-package_false`: VIOLATION in both (15 nodes instead of 19).
- sa-soundness (176) vs `run_20261218_040924`: no false SAFE, no refutation; one change,
  `callback-enum-literal_false` UNKNOWN -> VIOLATION. relevance-soundness (56) vs
  `run_20261218_041102`: no change. 38 sa-soundness tasks report callbacks (1 or 2 each).
- `library-callback-assert_true` (SAFE) with its `read()` call site flagged `noCallback`, or
  `Main$Chars.read()` added to `callbacksDroppedByRta` (`--sa-file`): UNKNOWN, refutation logged.

Harness pairs (both properties) still to run.

## Sink checks (`sinks`), 2026-12-18

**Change (both repos, C phase 1 of the Vul4J action items).** `--sinks <list|default>`: a check
before each call to a listed sink (SWAT's `SinkTransformer`, oracle `de.uzl.its.sinkcheck.
SinkChecks`, the canary escaping the argument's syntax), the sink calls as target points in the
graph (cfg-extraction `SinkCalls`), the property pre-check off, SAFE only with a graph that finds no
call through an unlisted owner. SWAT's CLAUDE.md "Sink checks".

Checks (by hand, `SymbolicExplorer.py` per task, sv-comp.cfg, `--cpu-limit 300`, not the harness),
`sinks` suite (19 tasks), with SA / without SA:

| task | expected | SA | no SA | why |
|---|---|---|---|---|
| `path`, `paths-get`, `shell`, `sql`, `sql-numeric` `_false` | VIOLATION | VIOLATION | VIOLATION | 3 to 9 s |
| `caught_false` (catch Throwable), `clinit_false`, `jar_false` | VIOLATION | VIOLATION | VIOLATION | the oracle's line; the clinit trigger is a target; the jar is rewritten at load time |
| `path_true`, `shell_true`, `canary_true` | SAFE | SAFE | UNKNOWN | no SAFE without the graph's check of unlisted owners |
| `shell-quoted_true`, `sql_true` | SAFE | UNKNOWN | UNKNOWN | context loss at the real sink; the check's loop over a symbolic string does not exhaust |
| `callback_false`, `lambda_false`, `method-ref_false` | VIOLATION | UNKNOWN | UNKNOWN | code that library code calls back is not tracked symbolically (context loss); the bridge of the method reference is in the graph |
| `reflection_false` | VIOLATION | UNKNOWN | UNKNOWN | context loss at `Constructor.newInstance` |
| `override_false` | VIOLATION | UNKNOWN | UNKNOWN | `AuditDb.query` is not checked; `unlistedSinkOverrides` refuses SAFE |
| `canary_false` | VIOLATION | UNKNOWN | UNKNOWN | `replace("PWN", "")` bypass (`PPWNWN`) not found in 300 s (replace is approximate) |

No false SAFE, no false VIOLATION. Both runs were repeated after the shell check gained its
loop-free precondition (`mayRunAt`), with the same verdicts.

Without `--sinks` nothing changes: cfg-extraction's `regression_sweep.py` over the 636
sv-benchmarks tasks (original and prepared classes), old extractor vs new, all recorded fields
identical, and every graph and `loop_facts.json` equal as JSON up to the order of keys and lists
(1908 files each; the extractor's order varies from run to run: the old jar twice gave 59 of 65
graphs in a different order); with the new agent jar `Prepare` writes the same 18845 class files,
byte for byte, as the old one (the config hash of a run without sinks is the old one; the report
`prepared.json` gains `extraClasspath: []` and the instrumentation scope); `check-prepare.py` on
sv-benchmarks/java: 1228/1228 classpaths; the pre-check jar's classes are unchanged. `check-prepare.py --sinks
default` on the suite: 19/19 (prepared oracle equals the agent's load-time rewrite).

Vul4J 42 (plexus-utils command injection, `Drive42Sinks`, since renamed `Drive42`:
`Commandline.execute()` instead of the hand-written tokenizer, `--sinks default --prepare-classes`,
the check is the one inserted before `Runtime.exec` inside plexus; Vul4J README, section 3.5): the
oracle catches the PoV-like input in run 1, but the vulnerable version is no longer found from the
benign seed in 600 s (no SA, SA, SA + rank-distance; the canary must become a command word, and most
of the time goes into Z3 string queries); the fixed version is exhausted after one run (its
`execute()` runs no shell), not SAFE only because of context loss in `Vector.copyInto`.

Harness pairs (valid-assert, base vs change) still to run.

### The `no-injection` property, 2026-12-20

**Change (both repos, C phase 2).** `-prp no-injection.prp` (implies `--sinks default`): only the
oracle's line is a violation; the program's own AssertionError ends its path like any uncaught
exception. The graph's targets are `sinkPointIds` (sink calls, the oracle's AssertionErrors,
clinit triggers and callback library calls for sinks alone; cfg-extraction `ClinitTargets.forSinks`),
callback flag `callbacksReachingSink`. Every `sinks` task is labelled for both properties; new task
`own-assert_false` (its own assert fails, its sink gets a constant).

Checks (by hand, `SymbolicExplorer.py` per task, sv-comp.cfg, `--cpu-limit 300`), no-injection:

| task | expected | SA | no SA |
|---|---|---|---|
| the 19 tasks above | as under valid-assert | same verdict as under valid-assert (table above) | same |
| `own-assert_false` | SAFE | SAFE (the assert's side is pruned: no sink after it) | UNKNOWN (the failing run's uncaught AssertionError rules out SAFE) |

`own-assert_false` under valid-assert: VIOLATION with and without SA. No false SAFE, no false
VIOLATION. The graphs separate the targets: `own-assert_false` has 3 assertion points and 2 sink
points (the program's `new AssertionError` is not one); `path_false` has the sink call and the
oracle's AssertionError as sink points (were the latter missing, the failing side of the check's
branch would be pruned: a false SAFE). Without `--sinks` the extractor is unchanged
(`regression_sweep.py`, old jar vs new, original and prepared classes, all recorded fields
identical).

Not done: the taint report (whether the failing argument depends on input; SWAT's CLAUDE.md "Sink
checks", "Not done"); TargetDriver has no no-injection mode.

### More sink kinds (`url`, `html`, `header`, `el`, `subpath`), 2026-12-21

**Change (both repos, Vul4J README section 10).** Five more checks in `SinkChecks` and the default
list (SWAT's CLAUDE.md "Sink checks"): URL (scheme, authority, own query parameter, line break; `..`
segments only in relative references), HTML (the canary run as script: `<script>`, `on...`,
`javascript:` URLs; response writers), header (after CR/LF; response headers, cookies), EL (outside
the expression's string literals; SpEL, OGNL, EL parsers) and `subpath` for the child of
`File(parent, child)` (only `../PWN`: an absolute child is joined to the parent). `path` gained the
servlet dispatchers and resource lookups. New tasks `url_false/true`, `html_false/true`,
`el_false/true`, `header_false`, `subpath_false` (servlet `Cookie` and OGNL as stand-ins in
`lib-stubs/`).

Harness (300 s, 12 workers, `--suite sinks`), base `niklas/sa-sets` vs change:

| property | base | change | old tasks | new tasks |
|---|---|---|---|---|
| valid-assert | `run_20261221_192205` | `run_20261221_194656` | unchanged | 7 of 8 right (4 VIOLATION, 3 SAFE); `html_false` UNKNOWN |
| no-injection | `run_20261221_192638` | `run_20261221_195131` | unchanged | same |

No false SAFE, no false VIOLATION. `html_false` (a comment echoed into a page): the solver gives up
on the tokenizer's queries over the symbolic string (context loss in the page's `StringWriter`
round trip too). Without `--sinks` nothing changes (the list is read only with `--sinks`).

## Static pre-analysis cost, 2026-12-20

**Why.** The thesis probes found SA costing more than the search it saves: 16-36 s of extraction
per Defects4J bug, 12-116 s on commons-lang3, 7-33 s per OWASP task, Vul4J 44 92 s plus 77 s to
load its 40 MB graph, Vul4J 38 and 76 not done in 600 s. On sv-benchmarks it was 4.5 s per task
(median), more than half the task's time in 741 of 974 tasks.

**Where the time went** (JFR, cProfile):

- Every task: SootUp's `view.getClasses()` and `ViewTypeHierarchy` convert all ~27,000 JDK classes
  (method code included) to filter the application classes and build the type hierarchy: 2.75 of
  3.5 s and 1.3 GB on a small task.
- Large classpaths: `DataflowFacts.transitiveEffects` walked the whole callback closure again for
  every unresolved call site and static initializer; `ClinitTargets.possibleCallees` asked
  `getClass` of every subtype of the named class (for `Object`, the whole JDK) at every invoke.
- Loading: `Relevance._compute` recorded a data dependency as the product of its written and read
  locations; a library call that may call back writes and reads every location the callbacks may
  touch (12,000-37,000 on the Vul4J classpaths): 90 s of `set.update` for Vul4J 44's graph. JSON
  parsing itself is 0.1-2 s.

**Changes** (none changes a graph or a relevance result): cfg-extraction `ExtractorView` (the
hierarchy from JDK class headers, kept per JDK by `JdkHeaders`; JDK classes converted on demand),
cached walk steps and callees in `DataflowFacts`/`ClinitTargets`, an overloaded entry name resolved
in class-file order (it followed identity hashes); SWAT `Relevance` hubs for large dependencies,
`stats.json` `static_analysis.extractor_s`/`load_s`.

**Equivalence.** `regression_sweep.py --compare-graphs` (new: every graph, metadata and loop facts
file up to key and list order and method numbering) over sv-benchmarks, prepared and scoped: 1908
of 1908 files identical. Same on commons-lang3 (2 tasks), Defects4J (4 bugs), and the Vul4J graphs below (14
vuln/fixed, 17, 38, 44, 76; up to 500 MB). Old and new `Relevance` on the same 636 sweep graphs (both properties, and with an
open entry) and on commons-lang3 and Vul4J graphs: same per-branch results and relevant locations.

**Harness** (300 s, 32 workers, coverage order; base runs in the `-2` worktree at 47cbf1e /
9758874):

| run | base | new | points | verdict changes | SA per task, median (sum) |
|---|---|---|---|---|---|
| sv-benchmarks valid-assert | `run_20261220_104105` | `run_20261220_153435` | 1116 / 1116 | none | 4.54 s -> 0.97 s (4479 s -> 1025 s) |
| swat-benchmarks valid-assert | `run_20261220_105652` | `run_20261220_174637` | 1061 / 1061 | none | 5.06 s -> 0.97 s (4721 s -> 1161 s) |
| sv-benchmarks no-runtime-exception | `run_20261220_110622` | `run_20261220_175428` | 1302 / 1302 | none | (SA off by default) |

No false SAFE; SA desyncs (0, 2, 0) and context-loss signatures (31, 38, 23) as in the base runs.
Of the new SA time, loading the graphs is 3.5 s and 2.9 s per run; the rest is the extractor. SA
is more than half of a task's time in 67 tasks (was 741) and 27 (was 659). A first swat-benchmarks
run (`run_20261220_165927`) lost the 12 `sinks` tasks: their classes were not compiled in that
worktree (`scripts/build.sh sinks`), not a regression.

**Outside the harness** (extractor alone, one at a time, old -> new):

| target | old | new |
|---|---|---|
| sv-benchmarks sweep, 636 tasks (16 in parallel) | median 4.61 s, sum 2968 s | median 0.85 s, sum 701 s |
| small task (BellmanFord), RSS | 3.5-4.0 s, 2.0 GB | 0.85 s, 0.27 GB |
| commons-lang3 escapehtml / lang22 / lang19 (no scope) | 50 s / 14 s / 55 s | 5 s / 5 s / 5 s (same graphs) |
| Defects4J Cli-32, Gson-15, JacksonCore-5, Lang-51 | 4.9-13.1 s | 2.3-6.6 s |
| Vul4J full classpath, the explorations' scope: 14 vuln/fixed, 17, 44 fixed, 38, 76 (driver entry) | 16.5/17.0, 27.5, 59.5, 272, 543 s | 3.5/3.6, 7.2, 19.5, 33, 32 s |
| Vul4J full classpath without scope (the probe's "full" graphs): 14, 44 fixed, 38, 76 | 116, 235 s; 38 and 76 killed at 600 s | 3.2, 22.7, 60 s; 76 not measured |
| loading Vul4J 44's graph (Python) | 90 s | 1.2 s |

**Open.**

- The scope keeps large parts of a full classpath as application code (Vul4J 76: 5,860 classes
  pulled in, mostly test dependencies), and every library call that may call back carries the
  callbacks' locations: 85-525 MB graphs for Vul4J 38/76 (both rejected anyway: asynchronous library
  code). Done: "Shared location sets, 2026-12-20" (500 MB -> 18 MB).
- Whole-program passes still scale with the classpath: on Vul4J 38 (35 s) loop facts 3 s, site
  facts 7 s, building every application body 10 s, the callback check 13 s.
- Not done: a graph cache per classpath hash (a hit must still annotate the prepared classes with
  loop facts; extraction now costs 1-30 s), and JVM options for the extractor:
  `-XX:TieredStopAtLevel=1` cuts its CPU on small tasks 3x at the same wall time, but made Vul4J 38
  37 s -> 58 s.

## Shared location sets, 2026-12-20

**Why.** On large classpaths every library call that may call back carries the callbacks' whole
location set in its data-flow facts (cfg-extraction `DataflowFacts.callbackEffects`, up to 12,000
locations with the explorations' scope, more without), at every such call site: Vul4J 38 and 76
graphs of 85 and 500 MB with the scope, 784 MB for 38 without; data flow was 88% of the bytes.

**Change** (branch `niklas/sa-sets`, both repos, from `niklas/sa-time`). cfg-extraction
`LocationSets` writes the sets `DataflowFacts` computes once and adds to many lists (callbacks,
transitive walks of unresolved calls, static initializers; field locations resolved as on the
nodes) once, in `metadata.locationSets`, and a dataflow list refers to those it holds whole as
`@<name>` (`dataflowFacts` 2). A list is a set: its own locations and those of the sets it refers
to, in no order; expanded, it holds exactly the locations of the list of version 1 (`-ea` checks
every list; `-Dcfg.locationSets=off` writes version 1). Nothing read the order of a list: SWAT's
`Relevance` makes sets of them, `--compare-graphs` sorts them. The sets referred to are factored by
what they share: the two sharing the most get their intersection as a set of their own (or one
becomes the other's parent), until no two share 16 locations. The walks that include the callbacks
share most of their locations: 76's 24 sets of ~12,000 have a common core of 10,419, now written
once. SWAT's `SAGraph` loads and checks the sets (`expand_locations` for plain lists); `Relevance`
keeps each set as two hubs instead of expanding it: reading the set reads its locations, each
location depends on the set's write hub, and every pair writing the set makes that hub depend on
what it reads (a set holding `*` also writes `*`). An unknown `dataflowFacts` version now slices
nothing: a version-1 reader would take `@s0` for a location and miss the set's writes, so SWAT and
the extractor must be updated together.

A first version kept the order (a list expanded to the version-1 list in order, first occurrence
kept) and could therefore not share between sets holding the same locations in different orders:
38/76 came to 15.5/18.4 MB, 14.7 MB of 76 being set definitions. Its harness runs are below too.

**Size and time** (explorations' scope, old jar -> new, one at a time on a loaded machine; loading
as `StaticPreAnalysis` does, valid-assert, best of 3, base `28cce10` -> new):

| Vul4J graph | sets (locations) | graph | extractor | JSON write | load (parse) |
|---|---|---|---|---|---|
| 38 vuln | 9 (12,136) | 85.5 -> 2.2 MB | 33.2 -> 32.9 s | 0.28 -> 0.03 s + 0.22 s sharing | 0.96 (0.31) -> 0.03 (0.01) s |
| 76 vuln | 8 (13,567) | 499.5 -> 3.6 MB | 35.1 -> 32.7 s | 1.36 -> 0.06 s + 0.57 s sharing | 6.4 (1.6) -> 0.07 (0.01) s |
| 44 fixed | 3 (7,742) | 27.1 -> 1.3 MB | 20.7 -> 22.2 s | 0.13 -> 0.04 s + 0.07 s | 0.33 (0.10) -> 0.01 (0.00) s |
| 17 vuln | 3 (2,538) | 38.7 -> 0.6 MB | 9.0 -> 6.6 s | 0.17 -> 0.03 s + 0.06 s | 0.43 (0.14) -> 0.01 (0.00) s |
| 38 vuln, no scope | 17 (20,978) | 784 -> 3.1 MB | 61 s (new) | 0.05 s + 1.2 s sharing | 11.2 (2.7) -> 0.05 (0.01) s |

The old write times are those of the new serializer writing version 1 (the old one built the whole
string first). The extractor times vary by a few seconds between runs either way. With an open
entry (TargetDriver) 76 loads in 7.3 -> 0.07 s; on version-1 graphs the new code is as fast as the
base (6.45 vs 6.37 s). In these graphs every branch is relevant anyway (`all_relevant`: a library
call that may call back writes and reads `*`), so the relevance analysis itself is fast either way.
On sv-benchmarks 68 of 636 sweep graphs use sets (50.0 -> 49.4 MB in total).

**Equivalence.** `regression_sweep.py --compare-graphs` expands the sets (and sorts lists): the
sv-benchmarks sweep (prepared, scoped) 1908 of 1908 files identical to `v7`, no status or load
changes; the Vul4J graphs above (38, 76, 44 fixed, 17; and 38 without a scope) identical to the
reference graphs of the old jar and to a rerun of it. `relevance_equiv.py` (old `Relevance` on the
expanded facts, new on the references and on the expanded facts): same per-branch results, stats
and relevant locations on the 636 sweep graphs and the four Vul4J graphs, and (old against new) on
the version-1 Vul4J graphs, both properties, with and without an open entry. `test_relevance`
reruns its relevance, open-entry, user-fact and hub tests with every global location packed into
nested sets (`*WithSetsTest`); mutants that ignore a set's reads, writes or `*` fail them.
`LocationSetsSpec`: lists in any order, sets with equal contents, factoring, random lists.

**Harness** (300 s, 32 workers, coverage order; base runs from "Static pre-analysis cost"):

| run | base | ordered sets | unordered sets | points | verdict changes | SA per task, median (sum) |
|---|---|---|---|---|---|---|
| sv-benchmarks valid-assert | `run_20261220_153435` | `run_20261220_192648` | `run_20261220_203220` | 1116 / 1116 / 1116 | none / none | 0.97 s -> 1.02 s / 1.02 s (1025 s -> 1075 s / 1051 s) |
| swat-benchmarks valid-assert | `run_20261220_174637` | `run_20261220_194217` | `run_20261220_204733` | 1061 / 1061 / 1061 | none / none | 0.97 s -> 1.02 s / 0.97 s (1161 s -> 1202 s / 1175 s) |
| sv-benchmarks no-runtime-exception | `run_20261220_175428` | `run_20261220_195017` | `run_20261220_205534` | 1302 / 1302 / 1302 | none / none | (SA off by default) |

No false SAFE (the one `safe -> violation` of the no-runtime-exception runs is in the base run
too). Per task (978, 849 and 736 tasks), in both versions: same verdicts, SA status and relevance
statistics as the base; the last walk's counts differ in 33/34, 5/4 and 12/11 tasks, all ending on
a time or resource limit or with the same verdict (how far the search got: such tasks differ
between runs of the same code too). The SA time is the extractor's (sharing costs milliseconds on
these graphs); the machine was at load 170 on 128 cores during the new runs.

**Open.**

- The SV-COMP archive pins the extractor by tag (`cfg-extraction.ref`); the next tag carries
  version 2 and must go with a SWAT that reads it.
- A set referred to by one list only still costs a definition and a reference; not worth avoiding
  at these sizes.

## Timeline of design changes

When each part of the current design arrived, with the section above that has the measurements.
How the parts work now is in the workspace and repo `CLAUDE.md` files.

| date | change | branch / tag | section |
|---|---|---|---|
| 2026-10-15/16 | Extractor fixes for missing targets: static initializers, reflection, lambdas in fields (S1, S3, S4) | cfg-extraction | "Fixes (2026-10-15/16)" |
| 2026-10-17 | Walk redesigned: branch keys, desync detection and resync, library callbacks masked, callback targets, CALL edges to every known target | both repos | "Branch keys, desync detection and resync", "Library callbacks", "Callback targets, ..." |
| 2026-10-26 | Relevance (slicing): sv-benchmarks valid-assert 1013 (1011 without), `relevance` 26/26 (16/26 without) | `niklas/relevance-slicing` | "Relevance (slicing), 2026-10-26" |
| 2026-10-26 | Loop summarization, small models, deadlock watchdog: valid-assert 1019, no-runtime-exception 1281 | `niklas/relevance-slicing` | "Loop summarization, 2026-10-26" |
| 2026-10-27 | Relevance and loop summarization merged; extractor data-flow facts released | cfg-extraction `v0.2.0` | |
| 2026-11-03 | `coverage` becomes the default search order | SWAT | `SWAT/CLAUDE.md`, "Search order" |
| 2026-11-04 | Loop analyses (loop heads, diamonds, counting loops) move from the executor to cfg-extraction `de.uzl.its.cfg.loops`; `loop_facts.json` | `niklas/loop-facts` | |
| 2026-11-11 | Class preparation: SWAT's semantic rewrites run once ahead of time, so the extractor and the executor see the same classes | `niklas/prepare` (both repos) | |
| 2026-11-12 | Loop-state matching hashes only live locals | cfg-extraction `2930f8c` | "Loop-state matching with live locals only" |
| 2026-11-12 | Hand-written facts (`@Irrelevant`, `@Target`, `@NotCalledBack`, library facts) in SWAT | `niklas/annotations` | "Hand-written facts (`user-facts`)" |
| 2026-11-13 | Hand-written facts read by the extractor; loop-state matching across frames (call sites of callee heads) | `niklas/extractor-annotations` (both repos) | "Hand-written facts in the extractor", "Loop-state matching across frames" |
| 2026-11-13 | `List.toArray(T[])` modelled, list element shadows kept in order | `niklas/executor-fixes` | "Hand-written facts on `real-tools`" |
| 2026-11-27 | Merged values may leave their method: `TaintCheck` only rejects library calls, `Merger` undoes a summary where an ignored call drops its value; a diamond is flagged at its join | `niklas/dev` (both repos) | "Merged values that leave their method, 2026-11-27" |
| 2026-12-04 | Reused local slots: the extractor splits locals and infers their types without changing statements; a call with several callees is a branch on its receiver in the relevance analysis | `niklas/dev` (both repos) | "Reused local slots, 2026-12-03" |
| 2026-12-04 | Field locations by declaring class, resolved like the JVM | `niklas/dev` (both repos) | "Field locations by declaring class, 2026-12-04" |
| 2026-12-17 | Static and special calls resolved like the JVM (inherited statics, `super` calls above the direct superclass or to defaults) | `niklas/vul4j-action-items` (cfg-extraction) | "Static and special calls resolved like the JVM, 2026-12-17" |
| 2026-12-17 | Built-in no-callback model; lambda creation and method references initialize their classes | `niklas/vul4j-action-items` (cfg-extraction) | "Built-in no-callback model; lambda and method-reference initialization, 2026-12-17" |
| 2026-12-17 | The extractor takes SWAT's instrumentation scope (`--instrumented-include/-exclude`; SWAT side not wired) | `niklas/vul4j-action-items` (cfg-extraction) | "Instrumentation scope in the extractor (extractor side), 2026-12-17" |
| 2026-12-17 | Callback RTA: only callbacks into objects a `main` entry may create count; missing supertypes make all methods candidates; `Base::m` runs overrides | `niklas/vul4j-action-items` (cfg-extraction) | "Callback RTA, 2026-12-17" |
| 2026-12-18 | SWAT passes the instrumentation scope to the extractor; runs check the graph's callback assumptions (noCallback sites, RTA-dropped callbacks); TargetDriver class preparation and RTA roots | `niklas/vul4j-action-items-2` (SWAT) | "Instrumentation scope and callback checks in SWAT, 2026-12-18" |
| 2026-12-18 | Sink checks (`--sinks`): a rewrite checks the arguments of listed sink calls (command, SQL, path), the extractor makes the calls target points | `niklas/vul4j-action-items-2` (both repos) | "Sink checks (`sinks`), 2026-12-18" |
| 2026-12-20 | `no-injection.prp`: only sink violations count, targets `sinkPointIds` (sinks alone) | `niklas/vul4j-action-items-2` (both repos) | "The `no-injection` property, 2026-12-20" |
| 2026-12-20 | SA cost: the extractor reads JDK class headers instead of converting the JDK and shares its data-flow walks; large data dependencies go through hubs in the relevance analysis (sv-benchmarks SA 4.5 s -> 1 s per task, same graphs and verdicts) | `niklas/sa-time` (both repos) | "Static pre-analysis cost, 2026-12-20" |
| 2026-12-20 | Shared location sets: large data-flow sets written once, unordered and factored by what they share (`dataflowFacts` 2), kept as hubs by `Relevance` (Vul4J 76 graph 500 -> 3.6 MB, load 6.4 -> 0.07 s; same graphs after expansion and same verdicts) | `niklas/sa-sets` (both repos) | "Shared location sets, 2026-12-20" |
