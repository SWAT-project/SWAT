#!/usr/bin/env python3
"""Scores OWASP probe runs: per-task verdicts, TP/FP/TN/FN, Benchmark score, UNKNOWN reasons.

Inputs: a BenchmarkJava checkout (for the labels) and SWAT run directories
        (results/results_valid-assert.prp_*.json, logs/<task>/stats.json and explorer.log).
Output: on stdout, the score table and a per-task table in Markdown (tables/*.md are this output);
        with --json <file>, the per-task rows as JSON.
Usage:  python3 -I analyze.py <BenchmarkJava dir> <label>=<run dir> [...] [--json <file>]
A task is "positive" if the Benchmark says it is a real vulnerability. SWAT's VIOLATION is a
reported vulnerability; SAFE is "not vulnerable"; UNKNOWN reports nothing, so for the Benchmark
score it counts as "not reported" (FN for a real vulnerability, TN for a safe one), as a SAST tool
that stays silent. The table also gives the strict view where UNKNOWN is never correct.
"""
import glob
import json
import re
import sys
from pathlib import Path


def load_expected(bench: Path) -> dict:
    out = {}
    for line in open(bench / "expectedresults-1.2.csv"):
        if not line.startswith("#"):
            name, cat, real, cwe = line.strip().split(",")
            out[name] = (cat, real == "true")
    return out


def load_run(run: Path) -> dict:
    tasks = {}
    for f in glob.glob(str(run / "results" / "results_valid-assert.prp_*.json")):
        for name, r in json.load(open(f))["results"].items():
            short = name.split("/")[-1]
            log_dir = run / "logs" / f"{name}_valid-assert"
            row = {"case": r[0], "time": r[5], "verdict": r[0].split(" -> ")[1]}
            sf = log_dir / "stats.json"
            if sf.exists():
                s = json.loads(sf.read_text())
                row["rounds"] = s["performance"]["symbolic_exec_iterations"]
                row["solver"] = s["performance"]["nr_solver_calls"]
                row["cl"] = s["soundness"]["symbolic_context_loss"]
                row["pl"] = s["soundness"]["symbolic_precision_loss"]
                row["cl_methods"] = s.get("context_loss_methods", [])
                sa = s.get("static_analysis") or {}
                row["sa_status"] = sa.get("status")
                row["walk"] = sa.get("last_walk")
                row["rel"] = sa.get("relevance")
                row["precheck"] = (s.get("property_precheck") or {}).get("status")
                row["res"] = s.get("resources")
            log = log_dir / "explorer.log"
            text = log.read_text(errors="replace") if log.exists() else ""
            row["desync"] = text.count("SA desync")
            row["log_rounds"] = text.count(" ROUND (")
            m = re.findall(r"\[SOLVER\].*?(\d+\.\d+) ?s", text)
            row["timeout"] = "CPU limit" in text or "ResourceBudget" in text and "UNKNOWN" in text
            tasks[short] = row
    return tasks


def score(tasks: dict, expected: dict) -> dict:
    c = {"TP": 0, "FN": 0, "TN": 0, "FP": 0, "UNK_vuln": 0, "UNK_safe": 0,
         "strict_ok": 0, "n": 0}
    for name, row in tasks.items():
        real = expected[name][1]
        v = row["verdict"]
        c["n"] += 1
        if real:
            if v == "violation":
                c["TP"] += 1; c["strict_ok"] += 1
            else:
                c["FN"] += 1
                if v != "safe":
                    c["UNK_vuln"] += 1
        else:
            if v == "violation":
                c["FP"] += 1
            else:
                c["TN"] += 1
                if v == "safe":
                    c["strict_ok"] += 1
                else:
                    c["UNK_safe"] += 1
    p = c["TP"] + c["FN"]
    n = c["TN"] + c["FP"]
    c["TPR"] = c["TP"] / p if p else 0
    c["FPR"] = c["FP"] / n if n else 0
    c["score"] = c["TPR"] - c["FPR"]
    # strict: UNKNOWN on a safe case is not a TN
    tn_strict = c["TN"] - c["UNK_safe"]
    c["TNR_strict"] = tn_strict / n if n else 0
    return c


def main() -> None:
    bench = Path(sys.argv[1])
    expected = load_expected(bench)
    runs = []
    for a in sys.argv[2:]:
        if "=" in a:
            label, d = a.split("=", 1)
            runs.append((label, load_run(Path(d))))
    print("| config | n | TP | FN (of which UNKNOWN) | TN (of which UNKNOWN) | FP | TPR | FPR | score | SAFE proven |")
    print("|---|---|---|---|---|---|---|---|---|---|")
    for label, tasks in runs:
        c = score(tasks, expected)
        print(f"| {label} | {c['n']} | {c['TP']} | {c['FN']} ({c['UNK_vuln']}) | {c['TN']} ({c['UNK_safe']}) | "
              f"{c['FP']} | {c['TPR']:.2f} | {c['FPR']:.2f} | {c['score']:.2f} | {c['TN'] - c['UNK_safe']} |")
    print()
    names = sorted(set().union(*[t.keys() for _, t in runs]), key=lambda n: (expected[n][0], not expected[n][1], n))
    hdr = "| test | cat | real | " + " | ".join(f"{l} verdict (rounds, s)" for l, _ in runs) + " | context loss (first run) |"
    print(hdr)
    print("|" + "---|" * (hdr.count("|") - 1))
    for n in names:
        cells = []
        for _, t in runs:
            r = t.get(n)
            if not r:
                cells.append("-")
                continue
            v = {"violation": "VIOL", "safe": "SAFE", "unknown": "UNK"}.get(r["verdict"], r["verdict"])
            rounds = r.get("rounds", r["log_rounds"])
            flag = ""
            if r["verdict"] == "violation" and not expected[n][1]:
                flag = " **FP**"
            if r["verdict"] == "safe" and expected[n][1]:
                flag = " **FALSE SAFE**"
            cells.append(f"{v}{flag} ({rounds}, {r['time']:.0f})")
        r0 = runs[0][1].get(n, {})
        cl = ", ".join(m.split("(")[0] for m in r0.get("cl_methods", [])) or "-"
        print(f"| {n} | {expected[n][0]} | {'yes' if expected[n][1] else 'no'} | " + " | ".join(cells) + f" | {cl} |")
    if "--json" in sys.argv:
        out = {label: tasks for label, tasks in runs}
        Path(sys.argv[sys.argv.index("--json") + 1]).write_text(json.dumps(out, indent=1, default=str))


if __name__ == "__main__":
    main()
