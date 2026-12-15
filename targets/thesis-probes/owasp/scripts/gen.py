#!/usr/bin/env python3
"""Turns OWASP Benchmark v1.2 test cases into SV-COMP valid-assert tasks for SWAT.

Usage:
  python3 -I gen.py <BenchmarkJava> <suite dir> --variant raw|models (--tests T1,T2,... | --all CATS)
        --env <env/src> --common <java/common> --properties <java/properties>
        [--codec-jar <commons-codec.jar>]

Inputs: a BenchmarkJava checkout (test sources, expectedresults-1.2.csv, the helper classes), the
mocks in env/src, the SV-COMP Verifier and property files (e.g. swat-sa-showcase/java/common and
java/properties), and the commons-codec jar for the Base64 tests. JDK 17 (javac --release 8).

Layout written (like swat-sa-showcase); <suite>/java is deleted first:
  <suite>/java/common/       Verifier (copied)          <suite>/java/properties/
  <suite>/java/env/          the mocks (servlet API, JDBC, Spring JdbcTemplate, sinks, helpers);
                             the Benchmark's own helper classes are added from the checkout
                             (import_helpers.py)
  <suite>/java/lib/          commons-codec (if --codec-jar is given)
  <suite>/java/<cat>/<test>/ Main.java + org/owasp/benchmark/testcode/<test>.java, compiled in place
  <suite>/java/<cat>/<test>.yml   expected_verdict: not real vulnerability
Prints how many tasks were generated and the compiler errors of those that failed (they are left out).

The test source is rewritten (see REWRITES): the servlet API, JDBC, Spring and the
command/file sinks are replaced by the mocks in env/, whose sink methods call
mocksink.Sink.check (assert the canary does not reach the sink) and execute nothing. Variant
"models" also replaces java.net.URLDecoder with an application-level
re-implementation (env mockjdk/), so SWAT executes them symbolically instead of losing context.
"""
import argparse
import re
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # -I leaves the script directory out
from import_helpers import add_helpers  # noqa: E402

INJECTION = {"cmdi", "sqli", "pathtraver"}

# (regex, replacement), applied in order to every test source
REWRITES = [
    (r"javax\.servlet\.", "mockx.servlet."),
    (r"java\.io\.PrintWriter\b", "mockx.io.PrintWriter"),
    (r"java\.sql\.Connection\b", "mocksql.Connection"),
    (r"java\.sql\.Statement\b", "mocksql.Statement"),
    (r"java\.sql\.PreparedStatement\b", "mocksql.PreparedStatement"),
    (r"java\.sql\.CallableStatement\b", "mocksql.CallableStatement"),
    (r"java\.sql\.ResultSet\b", "mocksql.ResultSet"),
    (r"org\.springframework\.", "mockspring."),
    (r"java\.lang\.Runtime\b", "mocksink.Runtime"),
    (r"(?<![\w.])Runtime\b(?=\s+\w+\s*=|\.getRuntime)", "mocksink.Runtime"),
    (r"java\.lang\.ProcessBuilder\b", "mocksink.ProcessBuilder"),
    (r"(?<![\w.])ProcessBuilder\b", "mocksink.ProcessBuilder"),
]
# Only for path traversal: the file constructors are the sink there (elsewhere, e.g. the working
# directory of Runtime.exec, they are not)
FILE_REWRITES = [
    (r"new java\.io\.File\(", "mocksink.FileSinks.file("),
    (r"new java\.io\.FileInputStream\(", "mocksink.FileSinks.fileInputStream("),
    (r"new java\.io\.FileOutputStream\(", "mocksink.FileSinks.fileOutputStream("),
    (r"java\.nio\.file\.Paths\.get\(", "mocksink.FileSinks.pathsGet("),
    (r"new java\.net\.URI\(", "mocksink.FileSinks.uri("),
]
MODEL_REWRITES = [
    (r"java\.net\.URLDecoder\.decode\(", "mockjdk.URLDecoder.decode("),
]

MAIN = """import mockx.servlet.http.HttpServletRequest;
import mockx.servlet.http.HttpServletResponse;

/**
 * OWASP Benchmark {name} ({cat}, CWE {cwe}, real vulnerability: {real}).
 * The request's values are nondeterministic (mockx HttpServletRequest); the sink asserts that the
 * canary {canary} does not reach it (mocksink.Sink). Expected: {verdict}.
 */
public class Main {{
    public static void main(String[] args) {{
        HttpServletRequest request = new HttpServletRequest("{name}");
        HttpServletResponse response = new HttpServletResponse();
        try {{
            new org.owasp.benchmark.testcode.{name}().doPost(request, response);
        }} catch (Exception e) {{
            // a servlet that fails with an exception has not injected anything
        }}
    }}
}}
"""

YML = """format_version: '2.0'
input_files:
{inputs}
properties:
  - property_file: ../properties/valid-assert.prp
    expected_verdict: {expected}
options:
  language: Java
"""

JAVAC = ["javac", "--release", "8", "-g:source,lines", "-nowarn", "-Xlint:-options", "-encoding", "UTF-8"]


def load_expected(bench: Path) -> dict:
    out = {}
    for line in open(bench / "expectedresults-1.2.csv"):
        if line.startswith("#"):
            continue
        name, cat, real, cwe = line.strip().split(",")
        out[name] = (cat, real == "true", cwe)
    return out


def rewrite(src: str, cat: str, variant: str) -> str:
    rules = REWRITES + (FILE_REWRITES if cat == "pathtraver" else []) + \
        (MODEL_REWRITES if variant == "models" else [])
    for rx, rep in rules:
        src = re.sub(rx, rep, src)
    return src


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("bench", type=Path)
    ap.add_argument("suite", type=Path)
    ap.add_argument("--variant", choices=["raw", "models"], default="raw")
    ap.add_argument("--tests")
    ap.add_argument("--all")
    ap.add_argument("--codec-jar", type=Path)
    ap.add_argument("--env", type=Path, required=True)
    ap.add_argument("--common", type=Path, required=True)
    ap.add_argument("--properties", type=Path, required=True)
    args = ap.parse_args()

    expected = load_expected(args.bench)
    if args.tests:
        names = args.tests.split(",")
    else:
        cats = set(args.all.split(","))
        names = sorted(n for n, (c, _, _) in expected.items() if c in cats)

    java = args.suite / "java"
    if java.exists():
        shutil.rmtree(java)
    java.mkdir(parents=True)
    shutil.copytree(args.common, java / "common")
    shutil.copytree(args.properties, java / "properties")
    for p in (java / "common").rglob("*.class"):
        p.unlink()
    subprocess.run(JAVAC + ["-d", str(java / "common")] +
                   [str(p) for p in (java / "common").rglob("*.java")], check=True)
    env = java / "env"
    shutil.copytree(args.env, env)
    add_helpers(args.bench, env)  # the Benchmark's helper classes (GPL-2.0), from the checkout
    if args.variant == "raw":
        shutil.rmtree(env / "mockjdk", ignore_errors=True)
    subprocess.run(JAVAC + ["-cp", str(java / "common"), "-d", str(env)] +
                   [str(p) for p in env.rglob("*.java")], check=True)
    codec_rel = None
    if args.codec_jar:
        (java / "lib").mkdir()
        shutil.copy(args.codec_jar, java / "lib" / args.codec_jar.name)
        codec_rel = f"../lib/{args.codec_jar.name}"

    def one(name):
        cat, real, cwe = expected[name]
        src = (args.bench / "src/main/java/org/owasp/benchmark/testcode" / f"{name}.java").read_text()
        src = rewrite(src, cat, args.variant)
        task = java / cat / name
        pkg = task / "org/owasp/benchmark/testcode"
        pkg.mkdir(parents=True)
        (pkg / f"{name}.java").write_text(src)
        (task / "Main.java").write_text(MAIN.format(
            name=name, cat=cat, cwe=cwe, real=str(real).lower(), canary="PWN",
            verdict="VIOLATION (valid-assert false)" if real else "SAFE (valid-assert true)"))
        cp = [str(java / "common"), str(env)] + ([str(java / "lib" / args.codec_jar.name)] if codec_rel else [])
        r = subprocess.run(JAVAC + ["-cp", ":".join(cp), "-d", str(task), str(task / "Main.java"),
                                    str(pkg / f"{name}.java")], capture_output=True, text=True)
        if r.returncode != 0:
            shutil.rmtree(task)
            return name, r.stderr.strip().splitlines()[:3]
        uses_codec = "org.apache.commons.codec" in src
        inputs = ["../common/", "../env/"] + ([codec_rel] if uses_codec and codec_rel else []) + [f"{name}/"]
        (java / cat / f"{name}.yml").write_text(YML.format(
            inputs="\n".join(f"  - {i}" for i in inputs), expected=str(not real).lower()))
        return name, None

    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=12) as ex:
        results = list(ex.map(one, names))
    ok = [n for n, e in results if e is None]
    failed = [(n, e) for n, e in results if e is not None]
    print(f"generated {len(ok)} tasks, {len(failed)} failed to compile")
    for name, err in failed:
        print(name, expected[name][0], "|", " / ".join(err))


if __name__ == "__main__":
    main()
