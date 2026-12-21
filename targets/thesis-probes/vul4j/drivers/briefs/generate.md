# Brief: write and validate one Vul4J driver (per entry)

You generate the SWAT exploration driver for ONE Vul4J entry, check its oracle concretely, and report.
This is the "LLM-generated, reviewed by hand" step of a thesis evaluation: follow the fixed rules below and do
not tune the driver to make the explorer find the bug (no hints, no shortcuts around the library code).

## Paths
- Repo probe dir (write here): /home/niklas/SWAT-vul4j/SWAT/targets/thesis-probes/vul4j
  - drivers/<package path>/Drive<N>.java (your driver), drivers/swatprobe/Oracle.java (shared driver-side
    oracles; read it, do not change it), drivers/drivers.json (manifest; you add ONE entry, key "<N>"),
    scripts/validate.py (compile + concrete oracle check), scripts/explore.py (one exploration).
  - README.md sections 3.1-3.5 (driver style, earlier results); existing drivers: swatprobe/Drive14, 17, 42,
    42Sinks, 44, org/jasig/cas/client/validation/Drive38, retrofit2/Drive76.
- Work dir: PROBE_DIR=/home/niklas/thesis-probes-work/vul4j. Builds: builds/VUL4J-<N>/{vuln,fixed}/{classes,
  test-classes,cp.txt}. Source of both versions: git repo /home/niklas/thesis-probes-work/vul4j/vul4j, branch
  origin/VUL4J-<N> (tip "reproduce" = vulnerable, tip^ = fixed; READ ONLY: git show/grep/ls-tree only) and the
  checkout proj/VUL4J-<N> (vulnerable; read only).
- Survey notes for your entry are in the prompt.

## Driver rules (style 1)
```java
package <pkg>;            // swatprobe, unless the API you need is package-private (then the library's package)
/** VUL4J-<N> (<CVE>, <CWE>): <what is vulnerable, one sentence>. Input: <what the string is>.
 *  Seed (rule S1|S2): <seed>. Oracle: <SWAT sink check <kind> at <sink call> | Oracle.<method>: property>. */
public class Drive<N> {
    public static void main(String[] args) {
        try { drive(args.length > 0 ? args[0] : "<seed>"); }
        catch (AssertionError e) { /* reported by its line */ }
        catch (<the exceptions the API documents for rejected input> e) { /* rejected: no violation */ }
    }
    public static void drive(String input) { ... }
}
```
- ONE symbolic input: `drive(String)` (or `char`/`int` when the API takes that; `char` from args[0].charAt(0)).
  The symbolic window is `drive`; everything the input influences must happen inside it.
- Call sequence: the PoV's (failing test's) calls, minus test scaffolding; build other objects with constants.
  No mocking frameworks, no network, no server, no files outside /tmp, no threads, no reflection unless the
  API is unreachable otherwise (then say why). Prefer a short adapter (< 40 lines).
- Seed: S1 = a benign input for the same call from the PoV's test class or its neighbours (name the test);
  S2 = if none, the PoV's attack input with the attack part replaced by letters. Record which rule.
- Catch only rejections (the documented exception for invalid input, e.g. IllegalArgumentException) in main,
  never in drive, and never catch AssertionError in drive. Other exceptions are errors (the run ends ERROR).
- Oracle, in this order of preference:
  1. SWAT's sink check (`--sinks default`): the input reaches a sink call in the default list (in
     cfg-extraction's SinkList.DEFAULT_TEXT: /home/niklas/SWAT-vul4j/cfg-extraction/src/main/java/de/uzl/its/cfg/sinks/SinkList.java;
     predicates in /home/niklas/SWAT-vul4j/SWAT/symbolic-executor/src/main/java/de/uzl/its/sinkcheck/SinkChecks.java):
     path, subpath, command, sql, url, html, header, el. The check fires when the canary `PWN` escapes the
     argument's syntax; it runs inside instrumented code only (the include packages), before the sink call.
     If the library returns its result instead of calling the sink (sanitizer, encoder, URL builder),
     `drive` passes the result to the sink an application would call (e.g. `new java.net.URL(result)`,
     `new java.io.PrintWriter(new java.io.StringWriter()).print(html)`, `new java.io.File(base, name)`), and the
     driver's package must then be in the include packages (swatprobe is).
  2. Otherwise a driver-side oracle from swatprobe.Oracle (rejects, authenticates, bounded, keepsImmune,
     gadget), with the property computed in the driver from the API's contract, not from the fix.
- The attack input for validation: the canary form of the PoV's attack (`PWN` where the PoV puts its payload).

## Manifest entry (drivers/drivers.json, key "<N>"; keep the file valid JSON, others edit it too: read, add your key, write)
```json
"<N>": {"vid": "VUL4J-<N>", "cve": "...", "cwe": "...", "driver": "<pkg>.Drive<N>", "source": "<pkg path>/Drive<N>.java",
  "sym": "<pkg/path>/Drive<N>:drive", "include": "<library packages, colon-separated>:<driver package>",
  "input": "String", "seed": "...", "seed_rule": "S1: <test>" | "S2", "pov_input": "...",
  "oracle": "sink:<kind> at <owner.name>" | "Oracle.<method>: <property>", "sinks": "default" | null,
  "violate": ["<canary attack>", ...], "fixed_clean": ["<PoV's literal payload>", "<variants>"],
  "extra_cp": [], "jdk17_compat": false, "extra": "", "notes": "..."}
```
`violate`: inputs that must violate on the vulnerable version (and must not on the fixed one); `fixed_clean`:
more inputs that must not violate on the fixed version (the PoV's own payload, near variants). `include`:
JVM-style packages, the longest prefix wins (`org/apache/http:swatprobe`).

## Validate (required)
```
cd /home/niklas/SWAT-vul4j/SWAT/targets/thesis-probes/vul4j
PROBE_DIR=/home/niklas/thesis-probes-work/vul4j SWAT_DIR=/home/niklas/SWAT-vul4j/SWAT python3 scripts/validate.py <N> --port <YOUR PORT BASE>
```
It compiles (javac --release 8 against the vulnerable classes; also checks the fixed ones), then runs the driver
once per input under SWAT's agent (explore.py --iters 1 --seed <input>). Results: $PROBE_DIR/results/validation/<N>.json
and run dirs $PROBE_DIR/explore/runs/VUL4J-<N>-<ver>-val<k>/ (console.txt, explorer.log, swatlogs/). Iterate on the
DRIVER until: the vulnerable version violates for every `violate` input and not for the seed, and the fixed version
violates for none. If a run ends in ERROR, read console.txt and fix the driver (missing classpath -> extra_cp with an
m2repo jar, `--jdk17-compat`, a rejection to catch). Use ONLY your port base (and +10*k above it); never ports below 20000.
Do not rebuild SWAT or cfg-extraction, do not edit files outside your driver and your manifest key, do not run a
full exploration (that comes later), do not commit.
If after honest effort the oracle cannot be validated (the vulnerable version does not violate, or the fixed one
does), stop and report why; do not weaken the oracle to fit.

## Report (final message: only this JSON)
{"id": <N>, "status": "validated" | "failed" | "excluded", "driver": "...", "oracle": "...", "seed": "...",
 "seed_rule": "...", "violate": [...], "fixed_clean": [...], "validation": "<one line per run: ver input -> violated/clean>",
 "iterations": <number of validate.py runs you needed>, "review_notes": "<what a human reviewer should check:
 assumptions, deviations from the PoV, anything you were unsure about>", "problems": "..."}
