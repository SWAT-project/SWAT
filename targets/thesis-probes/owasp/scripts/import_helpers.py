#!/usr/bin/env python3
"""Adds the OWASP Benchmark helper classes that the test cases use to an environment directory,
taken from a Benchmark checkout.

The Benchmark is GPL-2.0, so none of its files are in this repository; gen.py calls this on the
environment it copies into each suite, and it can also be run on its own:

- Thing1, Thing2, ThingInterface, SeparateClassRequest: copied, with javax.servlet. replaced by
  mockx.servlet. (the servlet API mocks in env/src).
- Utils: templates/Utils.java.in (stubs for output and files) with the members the injection tests
  use filled in from the Benchmark's Utils (USERDIR, TESTFILES_DIR, commonHeaders, getCookie,
  getOSCommandString, getOSCommandArray), with the same replacement.

Inputs:  a BenchmarkJava checkout; an environment directory (a copy of env/src).
Outputs: the five files under <env dir>/org/owasp/benchmark/helpers/.
Usage:   python3 -I import_helpers.py <BenchmarkJava> <env dir>
"""
import re
import sys
from pathlib import Path

HELPERS = Path("src/main/java/org/owasp/benchmark/helpers")
COPIED = ["Thing1", "Thing2", "ThingInterface", "SeparateClassRequest"]
TEMPLATE = Path(__file__).resolve().parent.parent / "templates" / "Utils.java.in"


def to_mocks(src: str) -> str:
    return re.sub(r"javax\.servlet\.", "mockx.servlet.", src)


def member(src: str, name: str) -> str:
    """The text of a public static field or method of a class, from its first line to its end."""
    m = re.search(r"^[ \t]*public static [^=;{(]*\b" + name + r"\b\s*([=(])", src, re.M)
    if not m:
        raise SystemExit(f"Utils.{name} not found in the Benchmark's Utils.java")
    if m.group(1) == "=":
        return src[m.start():src.index(";", m.end()) + 1]
    depth = 0
    for j in range(src.index("{", m.end()), len(src)):
        if src[j] == "{":
            depth += 1
        elif src[j] == "}":
            depth -= 1
            if depth == 0:
                return src[m.start():j + 1]
    raise SystemExit(f"Utils.{name}: no closing brace")


def add_helpers(bench: Path, env: Path) -> None:
    out = env / "org/owasp/benchmark/helpers"
    out.mkdir(parents=True, exist_ok=True)
    for name in COPIED:
        (out / f"{name}.java").write_text(to_mocks((bench / HELPERS / f"{name}.java").read_text()))
    utils = (bench / HELPERS / "Utils.java").read_text()
    text = re.sub(r"^[ \t]*//@owasp (\w+)$", lambda m: to_mocks(member(utils, m.group(1))),
                  TEMPLATE.read_text(), flags=re.M)
    (out / "Utils.java").write_text(text)


if __name__ == "__main__":
    add_helpers(Path(sys.argv[1]), Path(sys.argv[2]))
