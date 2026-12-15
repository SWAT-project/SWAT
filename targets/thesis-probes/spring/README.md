# Spring probe: SWAT's HTTP mode with SA on Spring Boot REST applications (EMB)

This probe asked whether SWAT's HTTP mode, with the static pre-analysis (SA), runs on the REST SUTs
of the EvoMaster Benchmark (EMB), and what a thesis evaluation would have to build first. It ran on
2026-11-24 on dev `b59eae8` with niklas/dev of that day merged, and cfg-extraction `v0.3.1`. It is
a feasibility probe with one run per configuration (a few repeated after a driver fix), not an
evaluation. Claims that were not checked are marked **(not verified)**. Run logs are not included;
`results/` has the per-run summaries the tables come from.

## Summary

- **A. Regression:** HTTP mode still works on current dev. All six re-run configurations (five
  cases) match the 2026-10-24/25 table in `targets/applications/HTTP_SA.md`, with and without SA.
  opta-generator (coverage) was found in 33.8 s with SA (33 solver calls) and not at all in 180 s
  without, as in October.
- **B. EMB:** 8 SUTs ran under the agent: rest-ncs, rest-scs, restcountries, features-service,
  proxyprint, market, session-service (MongoDB in Docker) and petclinic-rest (Spring Boot 4.1.1,
  JDK 17). It took JAX-RS endpoint detection in the executor (now on this branch) and workarounds
  for the JDK 8 SUTs, Spring's CGLIB proxies and one class too large to instrument. The graph
  builds for every endpoint method of the 6 SUTs swept (3.5 to 6.2 s, 7 to 1888 nodes). How far
  SWAT gets depends on the kind of SUT:
  - **Arithmetic and string SUTs:** SWAT explores them. Replaying its requests under JaCoCo gives
    95.5 % line and 89.9 % branch coverage on rest-ncs (all 6 endpoints) and 74.7 % / 71.4 % on
    rest-scs (9 of 11 endpoints).
  - **restcountries** (no DB, string search): 40.0 % / 35.0 % with 4 of 22 endpoints explored.
  - **DB-backed CRUD SUTs** (features-service, proxyprint, market, session-service,
    petclinic-rest): every endpoint ends after 1 request. The symbolic input goes into a repository
    call or the DB, and every branch after that is concrete. Line coverage over startup: proxyprint
    25.2 to 25.8 %, market 9.8 to 20.8 %.
- **500s:** 3 distinct ones. proxyprint has an NPE at `PrintShopController:252`; features-service
  has `ObjectNotFoundException` at `ProductsDAO:41` and an NPE at
  `ProductsConfigurationsService:79`.
  The default inputs triggered all three on the first request; the symbolic search found no 500 of
  its own.
- **C. Property:** a violation is only an `AssertionError` today. EMB has no asserts, so under
  valid-assert SA's only targets are incomplete nodes: every such run ended after 1 request (SAFE,
  or UNKNOWN where context loss or a desync downgraded it). A prototype oracle, "a non-Error
  throwable escapes the endpoint **and** the response is 5xx", with SA under `-prp
  no-runtime-exception.prp` (which already works in HTTP mode), reported the 3 faults above as
  VIOLATION. Spring's exception mapping matters: market's and session-service's own exceptions
  escape the endpoint but become 400 or 404.
- **D. Gaps:** slicing is on in HTTP mode, and loop summaries work through the executor config
  (`loopSummaries=true`: 5340 merged branches on ncs-remainder, 487 requests instead of 13).
  Loop-state matching was never seen firing. Class preparation, the property pre-check, the
  resource budget, small models and the user-fact reporting are sv-comp only. HTTP-specific
  soundness and efficacy bugs block a thesis evaluation more than these.
- **Bugs found:**
  - **False SAFE:** a request that never reaches the endpoint (an empty path segment: 404; a NUL
    char: 400; missing auth: 401; Bean Validation: 406 in market) produced no trace and still led
    to SAFE (scs-pat, scs-costfuns, proxyprint pricetable). Fixed on this branch.
  - **Spring CGLIB proxies** crash the executor (with `-ea`) or desync the walk.

## Setup

- **Versions:** SWAT and cfg-extraction as above; EMB (`https://github.com/WebFuzzing/EMB`) at
  `88d8550` (2026-11-18); JDK 17.0.16 (Temurin) for all SUTs; Maven 3.8.7; Gradle wrapper 8.14.6;
  Z3 5.3.1 (sv-comp venv); JaCoCo 0.8.13; Docker `mongo:6.0`.
- **Runs:** 150 s per run (120 s for session-service, petclinic-rest and market addItem), search
  order coverage, `--stop-on-violation` off. All processes were pinned to 24 cores and used ports
  18100 to 18299.
- **Modes:** `nosa`; `sa` (valid-assert, the HTTPDriver default); `sa-nre` (`-prp
  no-runtime-exception.prp` plus the 5xx oracle, see C).
- **Drivers:** the first runs used HTTPDriver as it was ("first driver"); rest-scs and
  restcountries were re-run after the driver fixes of blocker 1 ("fixed driver"), as were the
  later runs (market addItem, petclinic-rest, part of session-service).
- **SWAT configs** (`cfg/`): copies of `targets/applications/optaplanner-spring/swat-app-only.cfg`
  with `includePackages` set to the SUT's package. The SA classpath is `BOOT-INF/classes` plus the
  `BOOT-INF/lib` jars with classes in `includePackages`.
- **Inputs:** URL templates with the executor's parameter uids (`<int_12>`), found with
  `scripts/uids.sh`; Basic auth through `--host user:pw@localhost`; proxyprint was seeded with
  `POST /admin/seed` before exploring.

What `scripts/emb_run.py` runs per job (from `symbolic-explorer/`):

```bash
java -Xmx4g -Dconfig.path=cfg/ncs.cfg -Dexplorer.port=18121 -Dsolver.mode=HTTP \
  -Djava.library.path=$SWAT_DIR/libs/java-library-path -javaagent:<agent.jar> -ea [SUT opts] \
  -jar rest-ncs-sut.jar --server.port=18120
python3 SymbolicExplorer.py -m http --http-port 18120 -p 18121 -l <run dir> \
  -u 'GET|/api/remainder/<int_12>/<int_13>' --time-limit 150 --search-order coverage \
  [--sa-path ../cfg-extraction --sa-entry org.restncs.NcsRest#remainder -cp <classes> [-prp no-runtime-exception.prp]]
```

## A. Regression (current dev against HTTP_SA.md)

180 s limit (`scripts/regression.sh`, table in `results/regression/campaign.md`).

| case | order | Oct, no SA | now, no SA | Oct, SA | now, SA |
|---|---|---|---|---|---|
| pfe-import-nobug | coverage | 642 req, timeout | 398 req (1291 solver calls), timeout, UNKNOWN | 1 req, 5 s | 1 req, 4.3 s, UNKNOWN (context loss) |
| opta-nobug | coverage | 9 req, timeout (467 calls) | 9 req, timeout (467 calls) | SAFE, 1 req, 4.4 s | SAFE, 1 req, 4.1 s |
| opta-generator | coverage | not found in 180 s (473-610 calls) | not found (459 calls) | found in 32 s (33 calls) | found in 33.8 s (33 calls, 11 req) |
| t1-d5 | dfs / coverage | found, 1-2 s, 8 req | found, 0.8 / 0.9 s, 8 req | found, 5-8 s, 7 req | found, 5.3 / 4.6 s, 7 req |
| pfe-csv-quote | dfs | found, 3 s | found, 1.5 s, 7 req | found, 9 s | found, 6.0 s, 6 req |

There were no desyncs, and SA lost no violation. pfe-import-nobug without SA made fewer requests
than in October (398 against 642); the cause was not investigated (load from other jobs on the same
cores, or the merged niklas/dev changes). The probe's driver patch was applied while the campaign
ran; it only adds statistics and is inactive under valid-assert.

## B. EMB

### SUTs

LOC and endpoint counts are from EMB's `statistics/data.csv`.

| SUT | framework, Spring Boot | EMB JDK | DB | LOC / endpoints | outcome |
|---|---|---|---|---|---|
| rest-ncs | Spring MVC; SWAT's Boot 3.5.4 port in `targets/applications/emb-artificial` (logic identical to EMB's, which uses Boot 2.x) | 8 | none | 605 / 6 | runs |
| rest-scs | as rest-ncs | 8 | none | 862 / 11 | runs |
| restcountries | JAX-RS (RESTEasy), 1.x | 8 | none (JSON in memory) | 1977 / 22 | runs with JAX-RS detection and `--add-opens` |
| features-service | JAX-RS (Jersey), 1.4.4 | 8 | H2 in-process | 2275 / 18 | runs with JAX-RS detection, JAXB, `--add-opens`, `-Djava.version=1.8` (the parent pom says 1.6), `-da:de.uzl.its.swat...` |
| proxyprint | Spring MVC, 1.5 (Spring 4.3.6) | 8 | H2 | 8338 / 115 | runs with JAXB, four `--add-opens`, `AdminController` excluded, seeding, Basic auth |
| market | Spring MVC + HATEOAS, 2.4.3 | 11 | H2 | 9861 / 13 | runs out of the box (Basic auth) |
| session-service | Spring MVC, 2.7.6 | 8 | MongoDB (Docker) | 1471 / 8 | runs out of the box |
| petclinic-rest (`jdk_17_maven`) | Spring MVC (mappings in OpenAPI-generated interfaces), 4.1.1 | 17 | H2 (profile `h2`) | 8675 / 43 | runs out of the box (`-da:de.uzl.its.swat...` as a precaution); the build needs `-Denforcer.skip=true` with Maven < 3.9.9 |
| catwatch | Spring MVC, 1.5.4 | 8 | H2 | 9636 / 23 | not run: the build hangs on `repo.spring.io/libs-release`, which now needs auth |
| scout-api | JAX-RS, 1.x | 8 | H2 | 9736 / 49 | not tried (time); needs JAX-RS detection and auth |
| languagetool | own HTTP server | 8 | none | 174781 / 2 | not suitable: no Spring MVC or JAX-RS entry points |
| gestaohospital, reservations-api | Spring MVC, 2.1.3 / 2.7.0 | 8 / 11 | MongoDB | 3506 / 20, 1853 / 7 | not tried; session-service covers MongoDB |

Startup under the agent (Spring's "Started ... in N seconds", single runs): rest-ncs 2.0 s (1.4 s
without the agent), rest-scs 1.8 s (1.3 s), restcountries 2.9-5.7 s (1.9 s), features-service
3.8 s (2.7 s), proxyprint 11.2 s (not measured: `documents.path` was not writable in that test),
market 6.8 s (4.6 s), session-service 2.5 s (not measured), petclinic-rest 6.0 s (5.0 s).

### Results per endpoint

Cells are `verdict requests/solver calls, wall time`. The wall time includes the extractor (3.3
to 6.9 s per run). "graph" is graph nodes / no-runtime-exception target points. Context-loss
sources are the missing invocations flagged as context loss, in any mode ("flag": the flag is set
but no missing invocation is flagged). `results/endpoint-runs.md` has every run with all columns
(tree nodes, covered sides, server errors, desyncs).

**rest-ncs** (numeric):

| endpoint | nosa | sa | sa-nre | sa-nre pruned / sliced | graph | context loss |
|---|---|---|---|---|---|---|
| triangle | SAFE 17/40, 1.4 s | SAFE 1/0, 4.2 s | SAFE 1/0, 4.1 s | 0 / 1 | 51 / 4 | |
| bessj | UNKNOWN 8/19, 214.5 s | SAFE 1/0, 4.1 s | SAFE 3/3, 4.1 s | 0 / 1 | 236 / 11 | ResponseEntity.ok |
| expint | UNKNOWN 15/25, 155.4 s | SAFE 1/0, 4.0 s | UNKNOWN 12/14, 203.4 s | 0 / 0 | 131 / 9 | ResponseEntity.ok |
| fisher | UNKNOWN 6/8, 193.5 s | UNKNOWN 1/0, 4.6 s | UNKNOWN 6/8, 199.3 s | 4 / 4 | 137 / 11 | ResponseEntity.ok |
| gammq | UNKNOWN 7/10, 145.1 s | SAFE 1/0, 4.1 s | UNKNOWN 7/10, 139.0 s | 2 / 2 | 196 / 15 | ResponseEntity.ok |
| remainder | UNKNOWN 13/2329, 150.0 s | SAFE 1/0, 4.3 s | SAFE 5/4, 4.6 s | 0 / 1 | 83 / 9 | ResponseEntity.ok |

The 400 responses of rest-ncs (41 of the 106 requests) come from the endpoints' own input checks
(`n <= 2` gives 400), so the endpoint is reached. bessj, expint and fisher are slow because each
floating-point query takes seconds. The limit is checked only between requests and the HTTP driver
has no solver rlimit, so runs overshot it by up to 64 s (bessj).

**rest-scs** (strings), with the fixed driver. The third column is rest-scs compiled with
`-XDstringConcat=inline` (no invokedynamic string concatenation), nosa only.

| endpoint | nosa | sa-nre | nosa, inline concat | graph | context loss (nosa) |
|---|---|---|---|---|---|
| calc | UNKNOWN 12/11, 1.0 s | UNKNOWN 12/11, 5.0 s | UNKNOWN 12/11 | 68 / 3 | String.toLowerCase, makeConcatWithConstants |
| cookie | UNKNOWN 7/12, 1.1 s | UNKNOWN 7/12, 5.8 s | UNKNOWN 7/12 | 39 / 7 | String.toLowerCase |
| costfuns | SAFE 28/75, 2.9 s | SAFE 28/75, 11.6 s | UNKNOWN 27/73 | 41 / 10 | |
| dateparse | UNKNOWN 104/650, 11.6 s | UNKNOWN 104/650, 15.7 s | UNKNOWN 104/650 | 83 / 4 | String.toLowerCase |
| filesuffix | UNKNOWN 1/0, 0.6 s | UNKNOWN 1/0, 4.4 s | UNKNOWN 1/0 | 56 / 6 | String.split |
| notypevar | UNKNOWN 8/13, 1.0 s | UNKNOWN 8/13, 5.9 s | UNKNOWN 10/19 | 28 / 5 | makeConcatWithConstants |
| pat | UNKNOWN 155/588, 150.4 s | UNKNOWN 152/572, 151.3 s | UNKNOWN 115/628 | 87 / 27 | makeConcatWithConstants |
| text2txt | UNKNOWN 12/46, 1.0 s | UNKNOWN 12/46, 7.0 s | UNKNOWN 12/46 | 46 / 15 | String.toLowerCase |
| title | UNKNOWN 22/24, 1.4 s | UNKNOWN 22/24, 5.2 s | UNKNOWN 22/24 | 81 / 4 | String.toLowerCase |

- **The first driver's results are invalid.** 7 of the 9 endpoints sent requests with an empty
  path segment: Spring answers 404, the endpoint never runs, and there is no trace. Each such
  request used up the branch it was solved for, so the search ran dry early. costfuns (7 of 9
  requests missed the endpoint) and pat (1 of 2) ended SAFE, in all three modes, although most of
  their branches were never tried. The `sa` runs exist only with the first driver: 1 request each,
  SAFE for costfuns and pat, UNKNOWN by context loss for the others.
- **With the fixed driver** (path-segment domain, "no trace rules out SAFE"), scs-pat still sent 48
  (nosa) and 46 (sa-nre) requests without a trace: they contain a NUL char (`%00`), which Tomcat
  rejects with 400. The path-segment domain should also exclude control characters.
- **sa-nre pruned and sliced nothing** on rest-scs; it sent the same requests as nosa.
- **Inline concatenation** removes the indy call, with mixed effect. pat no longer has context
  loss, and its covered sides grow from 24 to 43 (766 instead of 603 tree nodes) in the same 150 s.
  calc now loses context at `StringBuilder.append` (an overload that is not modelled), notypevar at
  `ResponseEntity.ok`. No endpoint became SAFE: costfuns turned UNKNOWN through one request without
  a trace (`GET /api/costfuns/579/%00`, 400).

**restcountries**, with the fixed driver; the `sa` column is from the first driver.

| endpoint | nosa | sa-nre | sa-nre pruned | sa | graph | context loss |
|---|---|---|---|---|---|---|
| alpha | UNKNOWN 640/1211, 150.2 s | UNKNOWN 601/1153, 150.1 s | 598 | UNKNOWN 1/0, 4.1 s | 152 / 46 | Logger.info, String.split, String.toLowerCase |
| callingcode | UNKNOWN 112/7015, 151.1 s | UNKNOWN 105/6273, 151.9 s | 206 | UNKNOWN 1/0, 4.9 s | 146 / 49 | Logger.info, String.split |
| name | UNKNOWN 21/38, 150.4 s | UNKNOWN 20/37, 164.7 s | 38 | UNKNOWN 1/0, 6.8 s | 233 / 87 | Logger.info, Normalizer.normalize, String.replaceAll, String.split, String.toLowerCase |
| region | UNKNOWN 13/1728, 17.4 s | UNKNOWN 13/1728, 21.5 s | 12 | UNKNOWN 1/0, 6.5 s | 142 / 47 | Logger.info, String.split, String.toLowerCase |

With the first driver, alpha made 2 requests and name 7 (nosa); callingcode and region made about
as many as with the fixed driver. Traces are long: 10k to 82k tree nodes per endpoint (name: 60k
with 21 requests). SA pruned up to 598 sides (alpha) but barely reduced the requests.

**DB-backed SUTs.** Every run below made 1 request and no solver call. Most ran with the first
driver; that matters only where the request did not reach the endpoint (pricetable).

| SUT | endpoint | nosa | sa | sa-nre | graph | context loss | throwable escaping the endpoint (status) |
|---|---|---|---|---|---|---|---|
| features-service | product | UNKNOWN (500) | UNKNOWN, desync | **VIOLATION**, desync | 43 / 16 | flag | `ObjectNotFoundException` at `ProductsDAO:41` (500) |
| features-service | addconffeature | UNKNOWN (500) | UNKNOWN, desync | **VIOLATION**, desync | 257 / 98 | flag | NPE at `ProductsConfigurationsService:79` (500) |
| features-service | getconf | UNKNOWN | UNKNOWN | UNKNOWN | 38 / 16 | flag | |
| features-service | delconstraint | UNKNOWN | UNKNOWN, graph rejected | UNKNOWN, graph rejected | 34 / 12 | flag | |
| proxyprint | pricetable | SAFE | SAFE | SAFE | 814 / 232 | | none: 401, no trace (false SAFE) |
| proxyprint | printshop | UNKNOWN | UNKNOWN | UNKNOWN | 19 / 5 | PrintShopDAO.findOne | |
| proxyprint | request | SAFE (500) | SAFE (500) | **VIOLATION** | 258 / 65 | | NPE at `PrintShopController:252` (500) |
| proxyprint | reviews | UNKNOWN | UNKNOWN | UNKNOWN | 76 / 23 | PrintShopDAO.findOne | |
| market | addItem | UNKNOWN | | UNKNOWN | 317 / 81 | | none: 406 from Bean Validation, no trace |
| market | delivery | UNKNOWN | UNKNOWN | UNKNOWN | 198 / 55 | flag | |
| market | order | UNKNOWN | UNKNOWN | UNKNOWN | 23 / 9 | flag | `UnknownEntityException` (404) |
| market | product | UNKNOWN | UNKNOWN | UNKNOWN | 22 / 10 | flag | `UnknownEntityException` (404) |
| session-service | add | UNKNOWN | UNKNOWN | UNKNOWN | 106 / 22 | Document.parse | `SessionInvalidException` (400) |
| session-service | get | UNKNOWN | UNKNOWN | UNKNOWN | 32 / 9 | RuntimeException.\<init\> | `SessionNotFoundException` (404) |
| session-service | query | UNKNOWN | UNKNOWN | UNKNOWN | 43 / 14 | flag | |
| petclinic-rest | getOwner | UNKNOWN | | UNKNOWN | 425 / 60 | flag | |
| petclinic-rest | getOwnersPet | UNKNOWN | | UNKNOWN | 307 / 46 | flag | |
| petclinic-rest | listOwners | UNKNOWN | | UNKNOWN | 605 / 117 | flag | |

- **features-service:** its Spring CGLIB proxies were instrumented, with `-da:de.uzl.its.swat...`,
  and their branches desync the walk (blocker 2). The delconstraint graph was rejected (see the SA
  sweep).
- **proxyprint pricetable:** the request had no credentials for that endpoint, got 401 and no trace,
  and the first driver reported SAFE with 0 tree nodes. The fixed driver rules out SAFE for such a
  run (not re-run).
- **market addItem** (`PUT /customer/cart`, body `{"productId":"<long_4>","quantity":"<int_6>"}`;
  the DTO fields get uids 4 and 6 when the class is lifted, found by one manual request): the
  initial values 0/0 fail Bean Validation, which runs before the endpoint; market's exception
  handler maps that to 406.
- **petclinic-rest:** the executor's interface scan finds the endpoints declared in the generated
  interfaces (`OwnersApi`). All requests got a 404 from the endpoint itself (no owner `0`, no owner
  with last name `x`); the trace arrives and nothing symbolic is left to flip.

### Loop summaries and loop-state matching in HTTP mode

The same runs with `loopSummaries=true` and `loopStateMatching=true` in the SUT's cfg
(`cfg/*-loops.cfg`). Cells are requests / solver calls / tree nodes / covered sides.

| endpoint, mode | without | with | merged (last walk) |
|---|---|---|---|
| ncs-gammq, nosa | 7 / 10 / 52 / 26 | 7 / 10 / 52 / 26 | 0 |
| ncs-remainder, nosa | 13 / 2329 / 28193 / 31 | 487 / 565 / 11812 / 31 | 5340 |
| ncs-fisher, nosa | 6 / 8 / 623 / 21 | 6 / 8 / 623 / 21 | 0 |
| rc-region, nosa | 13 / 1728 / 9922 / 13 | 13 / 1728 / 9922 / 13 | 0 |
| rc-region, sa-nre | 13 / 1728 / 9922 / 13 | 13 / 1728 / 9922 / 13 | 0 |
| rc-callingcode, sa-nre | 105 / 6273 / 78676 / 15 | 103 / 6090 / 77646 / 15 | 0 |
| rc-callingcode, nosa | 112 / 7015 / 82155 / 15 | 111 / 6906 / 81670 / 15 | 0 |
| scs-pat, nosa | 155 / 588 / 603 / 24 | 159 / 602 / 617 / 24 | 0 |
| scs-pat, sa-nre | 152 / 572 / 603 / 24 | 154 / 586 / 603 / 24 | 0 |

- **Loop summaries** work in HTTP mode with only the cfg keys; the executor computes the loop facts
  itself. On ncs-remainder the walk reported 5340 merged branches, and the run made 487 requests
  instead of 13 with a quarter of the solver calls.
- They had no effect on restcountries or scs-pat, whose loops call String methods and iterate
  collections.
- **Loop-state matching:** no walk reported a repeated loop-head state **(not verified whether it
  ever fires in HTTP mode)**.

### SA sweep: the graph for every endpoint

`scripts/sa_sweep.py` ran the extractor on every method with a Spring MVC or JAX-RS mapping
annotation, with the application's classes as the SA classpath. The times include about 4 s of JVM
start and JDK scanning. Data in `results/sa-sweep/`.

| SUT | methods | extracted | extract s (median / max) | nodes (median / max) | methods in graph (median / max) | with valid-assert targets (all from incomplete nodes) | RTE targets (median / max) | rejected (async) | no-runtime-exception: all branches irrelevant |
|---|---|---|---|---|---|---|---|---|---|
| rest-ncs | 6 | 6 | 4.36 / 4.56 | 134 / 236 | 3 / 7 | 0 | 10 / 15 | 0 | 1 of 6 with branches |
| rest-scs | 11 | 11 | 4.11 / 4.23 | 46 / 87 | 2 / 3 | 0 | 7 / 27 | 0 | 0 of 11 |
| restcountries | 27 | 27 | 4.62 / 4.77 | 105 / 233 | 10 / 15 | 0 | 31 / 87 | 0 | 0 of 23 |
| features-service | 18 | 18 | 4.56 / 4.96 | 64.5 / 257 | 6.5 / 23 | 0 | 25 / 98 | 2 | 0 of 15 |
| market | 17 | 17 | 5.13 / 5.4 | 64 / 466 | 10 / 62 | 10 | 17 / 86 | 0 | 0 of 7 |
| proxyprint | 67 | 67 | 5.26 / 6.16 | 88 / 1888 | 5 / 59 | 6 | 20 / 309 | 0 | 0 of 56 |

- **Counts:** the sweep counts methods, so its numbers differ from EMB's endpoint counts. It also
  picked 4 methods in market that are not endpoints (three lambdas and `toDto`: the last method of
  a class whose class-level mapping annotation follows it in `javap`'s output). The market row
  includes them; 142 of the 146 methods are endpoints.
- **valid-assert targets** come only from incomplete nodes. In market and proxyprint these are
  calls to methods that DTOs inherit from Spring HATEOAS' `RepresentationModel`, which is not on
  the SA classpath.
- **Relevance under no-runtime-exception:** most branches are relevant, because RTE target points
  (charAt, substring, unboxing, casts, array accesses, library calls) are everywhere. Over all
  sweeps 124 of 1165 branches were irrelevant (rest-ncs 44 of 96, features-service 30 of 83,
  proxyprint 50 of 644; none in rest-scs, restcountries and market).
- **Rejected graphs:** 2 features-service graphs were rejected (application code may run outside
  the endpoint's call tree: QueryDSL's `JPADeleteClause.execute`).

### Coverage of SWAT's requests (JaCoCo replay)

`scripts/replay_cov.py` replayed every request SWAT sent against the SUT running under the JaCoCo
agent only. The union of all runs per SUT (nosa, sa, sa-nre; fixed driver where it was run),
application classes only. The baseline is startup without requests. Data in `results/cov/`.

| SUT | endpoints explored | requests replayed | lines (baseline to SWAT; total) | branches (baseline to SWAT; total) |
|---|---|---|---|---|
| rest-ncs | 6 / 6 | 106 | 1.5 to **95.5 %** (265) | 0 to **89.9 %** (168) |
| rest-scs | 9 / 11 | 695 | 1.4 to **74.7 %** (285) | 0 to **71.4 %** (252) |
| restcountries | 4 / 22 | 1525 | 3.5 to 40.0 % (543) | 0 to 35.0 % (220) |
| features-service | 4 / 18 | 12 | 19.0 to 27.1 % (457) | 3.6 to 6.0 % (84) |
| proxyprint | 4 / 115 | 12 | 25.2 to 25.8 % (2958) | 1.8 to 2.4 % (823) |
| market | 3 / 13 | 9 | 9.8 to 20.8 % (1583) | 0 to 1.7 % (418) |
| session-service | 3 / 8 | 9 | 21.4 to 40.9 % (159) | 6.2 to 18.8 % (16) |

These numbers cover only the endpoints probed (proxyprint's 4 include pricetable, which never ran:
401). EvoMaster's published numbers are for the whole API, so they compare directly only for
rest-ncs **(EvoMaster numbers not looked up here)**.

## C. Property: an uncaught RuntimeException escaping the endpoint (a 500)

**Today:** `HTTPDriver.is_target_violation` counts only `java.lang.AssertionError` (reported by
the executor's `AssertionThrowTransformer` where it is thrown, or found in the response text). A
5xx with a trace is counted in `server_errors` and exploration continues; a 5xx without a trace
ends the run UNKNOWN. The executor already reports any throwable that escapes the endpoint (its
surrounding try/catch calls `Witness.recordTarget`; the witness data holds the class name and stack
frames). HTTPDriver uses `valid-assert.prp` unless `-prp` is given, and `-prp
no-runtime-exception.prp` works in HTTP mode: `StaticPreAnalysis.SA_TARGETS` maps it to
`runtimeExceptionPointIds`, and SA prunes and slices against those.

**The prototype** (a driver patch, not on this branch; see "Local patches"):

- **Oracle:** under no-runtime-exception, a violation is a throwable that escaped the endpoint, is
  not an `Error` (judged by class name), and got a 5xx response.
- **Statistics:** `http_stats.json` counts escaped throwables (`escaped`: throwable and top frame,
  5xx or not).
- **Found:** the proxyprint NPE (`PrintShopController:252`, `/printshops/requests/{id}` with an id
  that has no request) and both features-service faults, as VIOLATION after 1 request.
- **Left out, as intended:** market's `UnknownEntityException` (404), session-service's
  `SessionInvalidException` (400) and `SessionNotFoundException` (404).

**What it takes to make it a real target** (rough effort for one person who knows the code):

1. **Executor (1 day):** send `isRuntimeException` / `isError` (an `instanceof` check) and the
   response status with the violation, instead of name heuristics. Record the escape at the
   endpoint frame only.
2. **Driver (0.5 day, prototyped):** the oracle above, a stop-at-first-violation option per fault,
   and fault dedup by (endpoint, exception type, top application frame), as EMB/EvoMaster count
   faults.
3. **Spring's exception mapping in the extractor (3-5 days in cfg-extraction):** not every escaping
   RuntimeException is a 500; exceptions mapped to another status should not be targets (or count
   as caught):
   - `@ExceptionHandler` methods in the controller or in `@ControllerAdvice` classes, by handled
     type and subtypes, with their `@ResponseStatus` (or a `ResponseEntity` status, which takes a
     value analysis);
   - `@ResponseStatus` on the exception class;
   - `ResponseStatusException` with a constant status, or a subclass;
   - JAX-RS `WebApplicationException(status)` and `ExceptionMapper<T>` providers (restcountries has
     a `NotFoundExceptionMapper`);
   - a handler that itself throws gives a 500, and a catch-all `@ExceptionHandler(Exception.class)`
     with status 500 (market has one) makes everything else a target.

   Without this the target set over-approximates: sound for proving absence, but it prunes less.
   The 5xx check keeps violations precise.
4. **500s outside the endpoint method** never appear in the trace: Jackson serialization of the
   result (lazy JPA collections, cycles), a `@Transactional` commit failing after the method
   returned, filters and security handlers, argument conversion and validation (Spring maps these
   to 4xx). EvoMaster counts any 500. SWAT would need the response check plus "no trace / trace
   ended normally" bookkeeping, and cannot prove these absent per endpoint without modelling the
   framework.
5. **Per-endpoint SAFE (no 500 possible)** needs everything SAFE needs today: no context loss, no
   SA desync, every request reached the endpoint (the no-trace fix), and no dependence on state
   from earlier requests (D). On EMB every real SUT has context loss on the first trace, so expect
   UNKNOWN except on arithmetic code. Under sa-nre, ncs triangle, bessj and remainder were proven
   SAFE in 1, 3 and 5 requests (without SA: triangle SAFE after 17 requests; bessj and remainder
   UNKNOWN at the time limit). The SAFE verdicts of bessj and remainder rest on pruning alone: the
   runs without SA lost context at `ResponseEntity.ok`, and nothing cross-checked them. Check them
   before claiming them. rest-scs costfuns was SAFE with and without SA.

## D. Gaps: sv-comp features in HTTP mode

| feature | state in HTTP mode | what porting takes | rough effort |
|---|---|---|---|
| SA pruning, desync handling | works: HTTPDriver uses `StaticPreAnalysis` and `StrategyService` | | |
| Slicing (relevance) | on by default: same walk and query collection (`relevance` stats, "sliced" in walks; `--no-sa-slicing` turns it off). Rarely slices on EMB because RTE targets are everywhere. | nothing to port; needs an evaluation on EMB | |
| Loop summaries | work through the executor cfg (`loopSummaries=true`); the executor computes the facts (no facts file, no class preparation in HTTP mode). Effect only on ncs-remainder. `mergedConditional` needs the graph's `summary_ok`. | expose as a flag; run the extractor with `--annotate-loop-facts` or pass `-DloopFacts` | 0.5 day |
| Loop-state matching | the executor key exists, the explorer side is generic (`Tree.LOOP_STATE_MATCHING`); never seen firing on web code (calls into untracked code stop states). **Unsound across requests** unless the static and heap state that steers control flow is in the hash. | clear the matcher per request; hash or forbid server state; whitelist pure framework calls | 2-4 days + soundness argument |
| Class preparation | none: the agent rewrites at load time, the extractor sees the classes of the boot jar | run `Prepare` over the extracted `BOOT-INF/classes` (and app jars) and point the extractor at them; the boot jar stays original, so the agent needs the prepared classes through `loader.path` or a repacked jar | 2-3 days |
| User facts | partly wired: `--user-facts` reaches the extractor through `StaticPreAnalysis` in HTTP mode too, and the executor takes `-DuserFacts=true`. HTTPDriver does not report the relied-on facts in `http_stats.json`, and the SAFE downgrade logic is sv-comp only. Not tested end to end **(not verified)**. | report relied-on facts; test `@Irrelevant` on framework glue | 1 day |
| Property pre-check | sv-comp only (whole program from `main`) | entry = endpoint method; it models a JDK whitelist and the SV-COMP `Verifier`, and needs Spring/JPA library models to prove anything on real SUTs | 3-5 days, limited payoff |
| Resource budget, small models, endgame, solver rlimit | none; only `--time-limit`, checked between requests. One floating-point query ran 64 s past the limit. | reuse `ResourceBudget`, `--solver-rlimit`, `prefer_small` | 1-2 days |

**Long-running server state** (which sv-comp does not have):

- **Static initializers** run in the first request only; HTTP mode strips `<clinit>` segments.
  Lazy initialization in the first request (Hibernate's query translator, Spring's
  `DispatcherServlet`, Jackson serializers) is not stripped. It changes the first trace's library
  calls, but caused no tree mismatch here.
- **DB state accumulates:** session-service's `addSession` inserts, proxyprint's seed is applied
  once. EvoMaster resets the DB before each test (`resetStateOfSUT`: `DbCleaner` and re-seed).
  SWAT assumes that the same input takes the same path; with DB state this fails silently:
  divergence at best, wrong UNSAT and SAFE at worst. Needed: a reset hook between requests (EMB's
  drivers have one per SUT; calling it over HTTP or JDBC from the explorer is about 1 day), or DB
  reads as fresh symbolic inputs, which is a research topic.
- **Caches** (`@Cacheable`, Hibernate's second-level cache, Spring's own) make paths depend on
  history. session-service's EMB driver turns caching off with `--spring.cache.type=NONE`; so did
  the probe.
- **Per-request thread context** works: each request is one trace.

## Blockers with root causes

1. **False SAFE when a request misses the endpoint** (driver bug, fixed on this branch).
   HTTPDriver treated any non-5xx response as a valid outcome, whether a trace arrived or not.
   Requests miss the endpoint with an empty path segment (404), a `/` in a string (the URL quoting
   kept it), a NUL char (400), missing auth (401) or Bean Validation (406 or 400). The branch
   counted as tried and the search ran dry into SAFE. Still open: control characters in path
   segments, and marking the branch of a request without a trace as diverged, not covered.
2. **Spring CGLIB proxies** (`@Transactional` and `@Service` beans) are generated at run time in
   the application's package, so they get instrumented.
   - With `-ea`, an exception leaving the target through the proxy reaches the inserted
     `Witness.recordThrow` as a `PlaceHolder`, `ShadowContext.fetchArguments` asserts, and the JVM
     halts.
   - Excluding the proxies from instrumentation (tried, reverted) does not help: the interceptor
     calls the real method from untracked code, and `GETFIELD` on `this` hits SWAT's assertion
     "Addresses must match" (the shadow `this` is the proxy).
   - Workaround used: instrument the proxies and disable SWAT's own Java asserts
     (`-da:de.uzl.its.swat...`); the application's asserts stay on.
   - The proxies' own branches are then in the trace and desync the walk
     (`ProductsService$$EnhancerBySpringCGLIB$$...findByName|-1|if|0` against the graph's
     `ProductsDAO.findByName|40|if|0`). That is safe (the walk is lost) but stops pruning.
   - Fix: treat generated proxy frames like SWAT helpers (masked, flagged by the executor), or
     detect "entered from untracked code" by receiver type. About 2-3 days.
3. **JAX-RS endpoints were not detected** (`SpringEndpointTransformer` knew only Spring's mapping
   annotations; `@PatchMapping` was missing too). Fixed on this branch. Gotcha: the shadow jar
   relocates the constant-folded string `"Ljakarta/ws/rs/"` to `shadow/swat/...`, so the jakarta
   prefix has to be built at run time.
4. **JDK 8 SUTs on JDK 17** (the agent needs 17): four `--add-opens` (java.lang,
   java.lang.invoke, java.util, java.lang.reflect; else cglib's `InaccessibleObjectException`), JAXB
   on the classpath (`NoClassDefFoundError: javax/xml/bind/...`; pom change and rebuild), and a
   source level override for features-service (its build failed on source 1.6).
5. **`MethodTooLargeException` halts the agent** instead of leaving the method uninstrumented
   (proxyprint's `AdminController.seed`); workaround: exclude the class.
6. **DB-backed endpoints have nothing to flip.** The symbolic id or name goes into a Spring Data
   repository, QueryDSL or MongoTemplate call (`PrintShopDAO.findOne`, `Document.parse`): a
   missing invocation with context loss. The branches after it depend on the DB result and are
   concrete. EvoMaster gets past this with SQL heuristics and DB inserts; SWAT would need symbolic
   models of repository lookups, or the DB contents as symbolic input.
7. **String model gaps and spurious context-loss sources:**
   - unmodelled String methods: `String.toLowerCase`, `String.split`, `String.replaceAll`,
     `Normalizer.normalize`;
   - indy string concatenation, `StringConcatFactory.makeConcatWithConstants` (every Java 9+
     concatenation; SWAT's ncs/scs port is compiled with 17). `-XDstringConcat=inline` only partly
     helps: it trades the indy call for unmodelled `StringBuilder.append` overloads;
   - symbolic values passed to sinks: log4j `Logger.info`, `ResponseEntity.ok(dto)`,
     `RuntimeException.<init>(msg)`. They come at the end of the endpoint or are pure sinks, and
     they are what makes every rest-ncs endpoint UNKNOWN.
8. **Manual templates and uids.** The `<type_N>` uids come from a debug log ("symbolic uid N") and
   depend on class load order; DTO field uids appear only after a first request that lifts the
   class. Form parameters (`@FormParam`, features-service's POSTs), multipart and headers are not
   supported as inputs. Fix: a machine-readable endpoint-to-uid map from the executor plus
   templates generated from OpenAPI, about 2-3 days.
9. **Bean Validation before the endpoint** (`@Valid` with `@Min`/`@NotNull` on DTOs) rejects the
   default inputs (406 in market). The constraints are annotations and could become input-domain
   constraints (about 1 day for the common ones).

## Per SUT: suitable or not

| SUT | verdict | why |
|---|---|---|
| rest-ncs | **suitable** (runs as is with the Boot 3 port) | 95.5 % line coverage; sa-nre proves triangle, bessj and remainder free of RTEs; floating-point solver time is the limit. Good for showing SA proofs and loop summaries. |
| rest-scs | **suitable with the driver fix** | 74.7 % lines; the string model gaps (toLowerCase, split, indy concatenation) are visible and fixable; sa-nre does not prune. |
| restcountries | **suitable** (JAX-RS detection) | no DB, real string search over 250 countries; long traces (60-80k nodes) and many solver calls; context loss from logging and String methods. A good larger real SUT without DB state. |
| features-service | **conditionally suitable** | runs and has real 500s, but it is DB-backed (1 request per endpoint), CGLIB proxies desync the walk, 2 graphs are rejected, form parameters are unsupported. |
| proxyprint | **not suitable now** | needs 4 workarounds; DB-backed; 115 endpoints with auth and roles; negligible coverage gain (25.2 to 25.8 %). |
| market | **not suitable now** | runs out of the box, but its endpoints are DB-backed or behind Bean Validation (406); an example of exception mapping for C. |
| session-service | **only as the Docker DB demonstration** | starts and runs with MongoDB in Docker, but the input is JSON parsed by BSON (context loss). |
| petclinic-rest | **runs, not useful for DSE as is** | the current stack (Boot 4, Jakarta) works under the agent without workarounds; the endpoints are DB lookups (1 request each); graphs of 307-605 nodes. A good check that SWAT keeps up with current Spring. |
| catwatch | build blocked (dead Maven repository) | could be fixed by editing the repositories **(not verified)** |
| languagetool | not suitable | no Spring or JAX-RS entry points |

## Recommendations for the thesis

1. **SUTs:**
   - core set: rest-ncs, rest-scs, restcountries. They are deterministic, need no DB, and SWAT's
     DSE explores them;
   - add features-service (H2) as the real-SUT data point for DB-backed code (a negative result
     plus the 500s);
   - optional: EMB's other SUTs without a DB or with an in-memory one, e.g. `spring-actuator-demo`,
     `swagger-petstore` and `youtube-mock` (JAX-RS), `adoptme` (JDK 21, needs a JDK 21 agent run)
     **(not verified)**;
   - keep SWAT's own personal-finance-engine and optaplanner tasks from October: they are the only
     ones with known bugs (inserted asserts).
2. **Property:** use no-runtime-exception with the 5xx check (the prototype). It is EMB's oracle, it
   gives SA real targets, and valid-assert has none on EMB. Report per endpoint the faults
   found (deduplicated), SAFE (no 500 possible) where provable, and the coverage from the JaCoCo
   replay.
3. **Build first,** in this order:
   1. finish the driver soundness fixes: the branch has the path-segment domain and "no trace
      rules out SAFE"; still open are control characters and marking a request without a trace as
      diverged (1 day for the whole item);
   2. proxy frames: mask CGLIB and javassist frames and fix the `PlaceHolder` assertion (2-3 days);
   3. executor support for the new property (RuntimeException flag, status) and fault dedup
      (1-1.5 days);
   4. String models (toLowerCase, split, indy concatenation) and sinks that need no symbolic
      tracking (logging, `ResponseEntity`, exception constructors), to cut spurious context loss
      (3-5 days). This is what turns UNKNOWN into SAFE on rest-ncs and rest-scs, so it is where SA
      can show proofs;
   5. an endpoint-to-uid map and templates from OpenAPI, to run all endpoints of a SUT unattended
      (2-3 days);
   6. Spring's exception mapping in cfg-extraction (`@ExceptionHandler`, `@ResponseStatus`,
      `ResponseStatusException`, JAX-RS mappers) (3-5 days);
   7. a solver rlimit and the resource budget in HTTP mode (1 day);
   8. a fallback for `MethodTooLargeException` (JAX-RS detection is done) (0.5 day);
   9. a DB reset between requests through EMB's drivers, only if DB-backed SUTs stay in scope (1-2
      days). Symbolic DB modelling is out of scope for a thesis.
4. **Comparing with EvoMaster** looks practical for the core set:
   - EMB ships EvoMaster drivers for every SUT (`em/embedded`, `em/external`, with DB setup, auth
     and OpenAPI URLs), so running EvoMaster (black-box or white-box) on the same SUTs is routine
     **(EvoMaster not run here)**;
   - coverage: replay SWAT's requests under JaCoCo (about 1 min per SUT) and use EvoMaster's
     generated tests or its own coverage report on the same classes;
   - faults: distinct 500s by endpoint and top frame;
   - time: the same budget per SUT for both, since SWAT works per endpoint;
   - expected outcome: SWAT at least as good as EvoMaster on ncs- and scs-style arithmetic and
     string logic, far behind on DB-backed SUTs, and, unlike EvoMaster, with per-endpoint absence
     proofs;
   - caveats: run both on the same JDK, which means 17 for SWAT (EMB's JDK 8 SUTs need the
     workarounds above); pin EvoMaster's version to EMB's (4.4.1 in the poms); do not combine
     EvoMaster's agent with SWAT's.

## Local patches

The SWAT fixes the probe needed are commits on this branch, see
[`../README.md#fixes-on-this-branch`](../README.md#fixes-on-this-branch):

- JAX-RS endpoints are detected in HTTP mode (`SpringEndpointTransformer`; the probe's patch also
  added `@PatchMapping`).
- HTTPDriver no longer reports SAFE when a request never reached the endpoint (no trace).
- Path-segment inputs are non-empty and contain no `/`. The probe's patch also excluded `\`, `;`,
  `.` and `..`, re-solved a model outside the domain with the domain as constraints, and quoted
  strings with `urllib.parse.quote(value, safe='')`.

**Not on the branch: the 5xx oracle and the statistics** (`patches/probe-swat.diff` has the
probe's whole patch; it does not apply as is). To rebuild:

- `HTTPDriver.is_target_violation(violation, status)`: an `AssertionError` is a violation as
  before; under `no-runtime-exception.prp` so is an escaped throwable whose class name does not end
  in `Error` when the status is `ExecutionStatus.ERROR` (5xx). `determine_next_step` passes the
  status.
- `record_escaped`: counts escaped throwables in `http_stats.json` under `escaped`, keyed
  `<throwable>@<top class>:<line>|5xx` or `|non-5xx`.
- More fields in `http_stats.json`, which `scripts/tables.py` reads: `tree` (tree nodes, symbolic
  nodes, branch sites (iid without the loop count) and covered (site, side) pairs),
  `context_loss_sources` (missing invocations with context loss), `missing_invocations`,
  `execution_errors`, `no_trace`, `domain_resolves`.

**Workarounds, not fixes:**

- `-da:de.uzl.its.swat...` for SUTs with Spring CGLIB proxies (features-service, session-service;
  petclinic-rest as a precaution): blocker 2. Excluding the proxy classes (`$$EnhancerBy`,
  `$$FastClassBy`, `$$SpringCGLIB$$`, `$HibernateProxy$`, javassist) in `Util.shouldInstrument`
  was tried and reverted.
- proxyprint: `io/github/proxyprint/kitchen/controllers/admin/AdminController` excluded in
  `cfg/proxyprint.cfg` (`MethodTooLargeException`).
- JDK 8 SUTs: JAXB in the poms of features-service and proxyprint (`patches/emb-sut-poms.diff`),
  four `--add-opens` (in the job files), features-service built with `-Djava.version=1.8`.
- Ports: SUTs and explorers used 18100 to 18299 (`emb_run.py --base-port`; the regression campaign
  `--app-port 18100 --explorer-port 18101`), to stay clear of other runs on the same machine.

## Files

| path | what |
|---|---|
| `scripts/regression.sh` | part A: re-runs the October HTTP SA campaign cases |
| `scripts/emb_run.py` | runs jobs: starts the SUT under the agent, runs the explorer in HTTP mode, collects `result.json` per run and `results.json` per batch |
| `scripts/uids.sh` | prints the symbolic uids of a SUT's endpoint parameters, for new templates |
| `scripts/sa_sweep.py` | runs the extractor on every endpoint method of a SUT |
| `scripts/replay_cov.py`, `scripts/cov_batch.sh` | JaCoCo coverage of SWAT's requests, per SUT and in batch |
| `scripts/tables.py`, `scripts/report_tables.py` | the tables of this report from the result files |
| `scripts/startup_noagent.sh` | startup time without the agent |
| `cfg/` | SWAT configs per SUT (`*-loops.cfg`: with loop summaries and loop-state matching) |
| `jobs/` | job files: SUT jar, cfg, URL template, entry method, mode, JVM options, setup requests, auth |
| `patches/` | `emb-sut-poms.diff` (JAXB), `scs-inline-pom.diff` (inline string concatenation), `probe-swat.diff` (the probe's SWAT patch, for the oracle) |
| `results/` | per-run summaries (`runs/<batch>/results.json`), SA sweep, coverage, the regression table, and `endpoint-runs.md` (every run, all columns) |

Each script starts with a comment on what it does, its inputs and outputs.

**Prerequisites:**

- SWAT on this branch, built (`./gradlew :symbolic-executor:copyJar`), with the harness venv
  (`targets/sv-comp/scripts/svcomp setup install-deps`).
- cfg-extraction `v0.3.1` next to it (`../cfg-extraction`), with its fat jar
  `build/libs/cfg-extractor-1.0-SNAPSHOT-all.jar` built.
- JDK 17 (with `javap`), Maven (petclinic-rest needs 3.9.9 or `-Denforcer.skip=true`), `bc`.
- EMB checked out at `88d8550`, `patches/emb-sut-poms.diff` applied, and the SUTs built with
  Maven in their directories (features-service with `-Djava.version=1.8`), giving
  `target/<name>-sut.jar`. The exact build commands were not recorded.
- rest-ncs and rest-scs from `targets/applications/emb-artificial/{ncs-target/ncs,scs-target/scs}`
  copied to `$WORK_DIR/suts/{ncs,scs}`, a second copy of scs as `suts/scs-inline` with
  `patches/scs-inline-pom.diff`, each built with `mvn -DskipTests package`.
- Docker, for session-service: `docker run -d -p 18290:27017 mongo:6.0`.
- JaCoCo 0.8.13 (`org.jacoco.agent-0.8.13-runtime.jar`, `org.jacoco.cli-0.8.13-nodeps.jar`) in
  `$WORK_DIR/tools`.
- Environment: `SWAT_DIR` (default: this repository), `CFG_DIR` (default
  `$SWAT_DIR/../cfg-extraction`), `EMB_DIR`, `PROBE_DIR` (this directory), `WORK_DIR` (outputs;
  the scripts expect it as the current directory), `PROBE_CPUS` (optional CPU list for
  `taskset`), and for Basic auth `MARKET_AUTH`, `PP_CONSUMER_AUTH`, `PP_MANAGER_AUTH` as
  URL-encoded `user:password` of users from the SUTs' seed data (market's `data.sql`; proxyprint's
  `AdminController.seed`, a consumer and a print shop manager). The job files refer to these as
  `${VAR}`.

**Order to reproduce:**

1. `scripts/regression.sh` (part A).
2. For each job file, `scripts/emb_run.py jobs/<batch>.json --slots 3 --base-port 18120 --out
   $WORK_DIR/runs/<batch>` with the sv-comp venv's Python (`--slots` and `--base-port` as free
   ports allow; each slot takes two ports). `cov_batch.sh` and `report_tables.py` expect the batch
   names of the job files. `scs.json` and `real.json` were run with the first driver and
   `rc-v2.json` and `scs-v2.json` with the fixed one, so on this branch the first two no longer
   reproduce the "first driver" results. The sa-nre runs need the oracle (see "Local patches").
   The job files carry the uids found in the probe; after a change to the SUT or to SWAT's
   instrumentation, check them with `scripts/uids.sh`.
3. `scripts/sa_sweep.py <name> <jar> <cfg> $WORK_DIR/sa-sweep` for the six swept SUTs.
4. `scripts/cov_batch.sh` (market also needs `runs/real/classes/market-sut/lib-extract`, see its
   header).
5. `scripts/report_tables.py` for the tables; `WORK_DIR=results scripts/report_tables.py` prints
   the probe's own.
6. `scripts/startup_noagent.sh` for the startup times without the agent.
