#!/usr/bin/env python3
"""Groups OWASP Benchmark injection tests by dataflow template, source and sink.

Input:  a BenchmarkJava checkout; reads only. Each test case gets the first data-flow template,
        sink and source whose pattern matches its doPost body.
Output: on stdout, the number of real and safe cases per template, sink and source counts per
        category, and how many cases call URLDecoder; with --list, the cases of one template,
        sink or source. The blocker counts in README.md come from this classification.
Usage:  python3 -I templates.py <BenchmarkJava dir> [cats=cmdi,sqli,pathtraver] [--list TEMPLATE]
"""
import re
import sys
from collections import Counter, defaultdict
from pathlib import Path

TEMPLATES = [
    ("chain_g", r"thing\.doSomething\(g\d+\)"),
    ("thing", r"thing\.doSomething\(param\)|thing\.doSomething\(bar\)"),
    ("base64", r"Base64\.decodeBase64"),
    ("esapi_html", r"bar = org\.owasp\.esapi\.ESAPI\.encoder\(\)\.encodeForHTML\(param\)"),
    ("esapi_other", r"bar = org\.owasp\.esapi\.ESAPI\.encoder\(\)\.encodeFor"),
    ("map_keyB", r"get\(\"keyB-"),
    ("map_keyA", r"get\(\"keyA-"),
    ("list_param", r"// get the param value"),
    ("list_safe", r"// get the last 'safe' value"),
    ("switch", r"switch \(switchTarget\)"),
    ("constIf_minus", r"if \(\(\d+ \* \d+\) - num > \d+\) bar"),
    ("constIf_div", r"if \(\(\d+ / \d+\) \+ num > \d+\) bar"),
    ("ternary_plus", r"bar = \(\d+ \* \d+\) \+ num > \d+ \?"),
    ("ternary_minus", r"bar = \(\d+ \* \d+\) - num > \d+ \?"),
    ("sb", r"StringBuilder sbxyz"),
    ("plain", r"bar = param;"),
]

SINKS = [
    ("exec", r"\.exec\("),
    ("processBuilder", r"new ProcessBuilder|new java\.lang\.ProcessBuilder"),
    ("jdbcTemplate", r"JDBCtemplate"),
    ("prepareCall", r"prepareCall\("),
    ("prepareStatement", r"prepareStatement\("),
    ("statement", r"getSqlStatement\(\)|createStatement\("),
    ("fileOutputStream", r"FileOutputStream\("),
    ("fileInputStream", r"FileInputStream\("),
    ("uri", r"java\.net\.URI\("),
    ("nio", r"java\.nio\.file\.Paths\.get"),
    ("file", r"new java\.io\.File\("),
    ("ldap", r"\.search\("),
    ("xpath", r"XPath"),
]

SOURCES = [
    ("separateClass", r"SeparateClassRequest"),
    ("cookies", r"getCookies\(\)"),
    ("headerNames", r"getHeaderNames\(\)"),
    ("headers", r"getHeaders\(\""),
    ("header", r"getHeader\(\""),
    ("queryString", r"getQueryString\(\)"),
    ("paramNames", r"getParameterNames\(\)"),
    ("paramMap", r"getParameterMap\(\)"),
    ("paramValues", r"getParameterValues\(\""),
    ("param", r"getParameter\(\""),
]


def first(table, text):
    for k, rx in table:
        if re.search(rx, text):
            return k
    return "?"


def classify(root: Path, cats):
    rows = []
    for line in open(root / "expectedresults-1.2.csv"):
        if line.startswith("#"):
            continue
        name, cat, real, cwe = line.strip().split(",")
        if cat not in cats:
            continue
        src = (root / "src/main/java/org/owasp/benchmark/testcode" / f"{name}.java").read_text()
        body = src[src.index("public void doPost"):]
        rows.append(dict(name=name, cat=cat, real=real == "true", tpl=first(TEMPLATES, body),
                         sink=first(SINKS, body), src=first(SOURCES, body),
                         urldec="URLDecoder" in body, inner="new Test()" in body,
                         helper="doSomething(request, param)" in body, lines=body.count("\n")))
    return rows


def main() -> None:
    root = Path(sys.argv[1])
    cats = set((sys.argv[2] if len(sys.argv) > 2 and not sys.argv[2].startswith("--") else
                "cmdi,sqli,pathtraver").split(","))
    rows = classify(root, cats)
    if "--list" in sys.argv:
        t = sys.argv[sys.argv.index("--list") + 1]
        for r in rows:
            if r["tpl"] == t or r["sink"] == t or r["src"] == t:
                print(r)
        return
    c = Counter((r["tpl"], r["real"]) for r in rows)
    for (t, real), n in sorted(c.items()):
        print(f"{t:15} {'VULN' if real else 'safe'} {n}")
    print()
    for k in ("sink", "src"):
        print(Counter((r["cat"], r[k]) for r in rows).most_common())
    print("urldecode", sum(r["urldec"] for r in rows), "of", len(rows))


if __name__ == "__main__":
    main()
