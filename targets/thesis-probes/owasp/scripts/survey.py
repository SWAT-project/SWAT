#!/usr/bin/env python3
"""Classifies the OWASP Benchmark v1.2 injection test cases by source, propagation and sink.

Input:  a BenchmarkJava checkout (expectedresults-1.2.csv and the test sources); reads only.
Output: counts per feature (source, propagation, sink) and category on stdout; with --csv, one row
        per test case (name, cat, real, cwe, src, prop, sink, lines).
Usage:  python3 -I survey.py <BenchmarkJava dir> [--csv out.csv]
"""
import csv
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

CATS = {"cmdi", "sqli", "pathtraver", "ldapi", "xpathi", "xss"}

SOURCES = {
    "param": r"\.getParameter\(\"",
    "header": r"\.getHeader\(\"",
    "headers": r"\.getHeaders\(\"",
    "headerNames": r"\.getHeaderNames\(\)",
    "cookies": r"\.getCookies\(\)",
    "queryString": r"\.getQueryString\(\)",
    "paramValues": r"\.getParameterValues\(\"",
    "paramNames": r"\.getParameterNames\(\)",
    "paramMap": r"\.getParameterMap\(\)",
    "separateClass": r"SeparateClassRequest",
    "reader": r"\.getReader\(\)|\.getInputStream\(\)",
}

PROPS = {
    "urldecode": r"URLDecoder\.decode",
    "base64": r"codec\.binary\.Base64",
    "esapi": r"org\.owasp\.esapi",
    "htmlUtils": r"HtmlUtils",
    "stringEscape": r"StringEscapeUtils",
    "thing": r"ThingFactory",
    "hashmap": r"java\.util\.HashMap",
    "list": r"java\.util\.ArrayList|java\.util\.List<",
    "switch": r"switch\s*\(",
    "ternary": r"\?\s*\"This_should_always_happen\"|\?\s*param\s*:",
    "constIf": r"if\s*\(\s*\(\d+\s*\*\s*\d+\)",
    "stringBuilder": r"StringBuilder|StringBuffer",
    "substring": r"\.substring\(",
    "split": r"\.split\(",
    "innerClass": r"private class Test|new Test\(\)",
    "doSomething": r"doSomething\(",
    "charArray": r"toCharArray|new String\(.*char",
    "replace": r"\.replace(All)?\(",
    "format": r"String\.format|\.format\(",
    "getBytes": r"\.getBytes\(",
    "decodeForHTML": r"decodeForHTML|decodeFromURL",
    "systemGetProperty": r"System\.getProperty",
}

SINKS = {
    "runtimeExec": r"\.exec\(",
    "processBuilder": r"ProcessBuilder",
    "stmtExecute": r"statement\.(execute|executeQuery|executeUpdate|addBatch)\(\s*sql",
    "createStatement": r"createStatement\(",
    "prepareStatement": r"prepareStatement\(",
    "prepareCall": r"prepareCall\(",
    "jdbcTemplate": r"JDBCtemplate",
    "hibernate": r"hibernate|Hibernate",
    "newFile": r"new java\.io\.File\(",
    "fileInputStream": r"FileInputStream\(",
    "fileOutputStream": r"FileOutputStream\(",
    "nioPaths": r"java\.nio\.file\.Paths\.get|Files\.",
    "uri": r"java\.net\.URI\(",
    "ldapSearch": r"\.search\(",
    "xpath": r"xpath|XPath",
    "writer": r"getWriter\(\)\.(print|write|format|printf)",
}


def main() -> None:
    root = Path(sys.argv[1])
    out_csv = sys.argv[sys.argv.index("--csv") + 1] if "--csv" in sys.argv else None
    expected = {}
    with open(root / "expectedresults-1.2.csv") as f:
        for row in f:
            if row.startswith("#"):
                continue
            name, cat, real, cwe = row.strip().split(",")
            expected[name] = (cat, real == "true", int(cwe))
    tc = root / "src/main/java/org/owasp/benchmark/testcode"
    per_cat = defaultdict(Counter)
    rows = []
    for name, (cat, real, cwe) in sorted(expected.items()):
        if cat not in CATS:
            continue
        src = (tc / f"{name}.java").read_text()
        body = src[src.index("public void doPost"):]
        feats = {"cat": cat, "real": real, "cwe": cwe, "name": name}
        for group, table in (("src", SOURCES), ("prop", PROPS), ("sink", SINKS)):
            hits = [k for k, rx in table.items() if re.search(rx, body)]
            feats[group] = hits
            for h in hits:
                per_cat[cat][f"{group}:{h}"] += 1
        feats["lines"] = body.count("\n")
        rows.append(feats)
        per_cat[cat]["total"] += 1
        per_cat[cat]["real" if real else "safe"] += 1
    keys = sorted({k for c in per_cat.values() for k in c})
    cats = sorted(per_cat)
    print("feature".ljust(26) + "".join(c.rjust(11) for c in cats))
    for k in keys:
        print(k.ljust(26) + "".join(str(per_cat[c][k]).rjust(11) for c in cats))
    if out_csv:
        with open(out_csv, "w", newline="") as f:
            w = csv.writer(f)
            w.writerow(["name", "cat", "real", "cwe", "src", "prop", "sink", "lines"])
            for r in rows:
                w.writerow([r["name"], r["cat"], r["real"], r["cwe"], "|".join(r["src"]),
                            "|".join(r["prop"]), "|".join(r["sink"]), r["lines"]])


if __name__ == "__main__":
    main()
