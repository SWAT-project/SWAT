# Survey brief: Vul4J entries for driver + oracle generation (read-only research)

Context: SWAT is a dynamic symbolic execution (DSE) engine for Java. For a Vul4J vulnerability we write a
small driver class `swatprobe.DriveN` whose `drive(<input>)` method calls the library the way the PoV test
does, with ONE symbolic input (a `String`, `char`, primitive, or `String[]`; no objects), seeded with a benign
value. SWAT explores `drive` and reports VIOLATION when an oracle fires. Existing examples (read them):
/home/niklas/thesis-probes-work/vul4j/drivers/swatprobe/Drive14.java, Drive17.java, Drive42.java, Drive44.java,
Drive42Sinks.java, drivers/org/jasig/.../Drive38*.java, drivers/retrofit2/Drive76.java
(also README sections 3.1, 3.2, 3.5 in /home/niklas/SWAT-vul4j/SWAT/targets/thesis-probes/vul4j/README.md).

## Oracles
Preferred: a GENERALIZED SINK CHECK. SWAT's executor inserts a check before every call to a listed library
method ("sink"), on its String argument(s). A check fires only if the attacker's canary `PWN` escapes the
argument's intended syntax (so constants never fire). Existing kinds:
- `path`: `../PWN` after a segment start, or an absolute `/PWN` (File, FileInputStream, Paths.get, Path.resolve ...).
- `command`: a POSIX shell would run `PWN` as a command (Runtime.exec, ProcessBuilder).
- `sql`: `PWN` outside quoted literals (JDBC execute*/prepareStatement).
Proposed new kinds (to be implemented; your findings decide whether they are worth it):
- `url`: the canary escapes its URL component: it becomes (part of) the authority/host (`http://hostPWN`,
  `http://PWN/`, `@PWN`), a path segment right after a `..`/`.` segment (`/../PWN`), a new query parameter
  name (`?PWN=`, `&PWN=`), or the scheme (`PWN:`). Sinks e.g. `java/net/URL.<init>`, `java/net/URI.<init>`/`create`/
  `resolve`, okhttp `HttpUrl.parse/get/resolve`, `Request$Builder.url`, httpclient `HttpGet.<init>(String)`,
  `HttpServletResponse.sendRedirect`.
- `html`: the canary would run as JavaScript in HTML: inside `<script>` content, in an `on*=` event-handler
  attribute value, or after a `javascript:` scheme in an href/src-like attribute. Sinks: servlet/JSP response
  writers (`javax/servlet/jsp/JspWriter.print/write`, `ServletOutputStream.print`, `java/io/PrintWriter.write/print`
  — the find-sec-bugs list `xss-servlet.txt`), `HttpServletResponse.sendError(int,String)`.
- `header` (CRLF): the canary starts a new header/log line (`\r\nPWN` or `\nPWN`): `HttpServletResponse.setHeader/
  addHeader`, `Cookie.<init>/setValue`, loggers.
If the vulnerable value never reaches such a sink inside the library (e.g. a sanitizer/encoder/validator whose
RESULT an application would pass on), the driver may pass the library's result to the real sink an
application would use (e.g. write a sanitizer's output to a response writer, open `new URL(result)`).
Fallback: a DRIVER-SIDE oracle, but written per CWE class (a small reusable helper, e.g. "encoder contract:
encode(x) keeps immune chars / decodes back", "validator accepts a value it must reject", "authentication
accepts a forged credential", "resource bound: more than N items allocated"), not a per-entry ad-hoc check.

The oracle must be validated concretely later: the canary version of the PoV attack must violate it on the
vulnerable version, and NOTHING may violate it on the fixed version. So check, by reading the fix, that the
fix blocks the canary variant of the attack (not only the PoV's literal string).

## Data
- Dataset CSV: /home/niklas/thesis-probes-work/vul4j/vul4j/dataset/vul4j_dataset.csv (columns: vul_id,
  cve_id, cwe_id, repo_slug, human_patch, failing_tests, failing_module, compliance_level, build_system).
- Each entry's code: git repo /home/niklas/thesis-probes-work/vul4j/vul4j, branch `origin/VUL4J-<n>`. Its tip
  commit "reproduce" REVERTS the fix: tip = vulnerable version, tip^ = fixed version. Use
  `git -C <repo> show origin/VUL4J-<n>` (the reverse patch), `git -C <repo> show origin/VUL4J-<n>:<path>`,
  `git -C <repo> grep <pat> origin/VUL4J-<n> -- <dir>`, `git ls-tree -r --name-only origin/VUL4J-<n>`.
  Some entries are also checked out under /home/niklas/thesis-probes-work/vul4j/proj/VUL4J-<n> and built under
  .../builds/VUL4J-<n>/{vuln,fixed}/ (classes, cp.txt). Probe metadata: .../meta.json; the per-entry
  deployability matrix: /home/niklas/SWAT-vul4j/SWAT/targets/thesis-probes/vul4j/results/matrix.md.
- READ ONLY: do not build, check out, edit, commit, or run git commands that write (no fetch/checkout/worktree
  in that repo: other processes use it). Do not start Java programs.

## For each entry, answer (keep each field short)
1. `vuln`: what the vulnerability is (1-2 sentences, from the patch and the PoV test).
2. `entry`: the public API call(s) the PoV makes to reach it, and which parameter carries the attacker input
   (type). Can a `drive(String|char|int|String[])` reach it with a short adapter (< 40 lines, no network, no
   server, no mocking framework)? Which other objects must the driver build?
3. `pov_input`: the PoV's attack input, exactly; `seed`: a benign seed by this fixed rule:
   S1 = a benign input for the same call from the PoV's test class or its neighbours (quote it, name the test);
   S2 = if none, the PoV's input with the attack part replaced by letters. Say which rule.
4. `oracle`: the property the attack violates, its class (path/command/sql/url/html/header or a driver-side
   class with a name), whether the value reaches a listed-style sink INSIDE the library (which call, in which
   method) or the driver must pass the library's result to a sink; and the canary form of the attack
   (e.g. `x&PWN=1`). Then `fixed_blocks_canary`: yes/no/unsure with the reason from the fix's code.
5. `risks`: what will likely block DSE (JDK regex, XML parsing, String.format, URLEncoder, collections,
   reflection, uninstrumented libraries, huge static init, framework/server needed, JDK 17 issues from the
   matrix), and whether the entry built/ran in the matrix.
6. `verdict`: include / maybe / exclude, with a one-line reason. Exclude entries whose input cannot become a
   string/primitive with a short adapter, or that need a server/framework runtime.

Return ONLY a JSON array, one object per entry: {"id": <n>, "cwe": "...", "vuln": "...", "entry": "...",
"pov_input": "...", "seed": "...", "seed_rule": "S1|S2", "oracle": "...", "oracle_class": "...",
"sink_inside_library": "...", "canary_attack": "...", "fixed_blocks_canary": "...", "risks": "...",
"verdict": "...", "reason": "..."}.
