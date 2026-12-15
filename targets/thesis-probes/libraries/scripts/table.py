#!/usr/bin/env python3
"""Compact per-task table of a run (uses analyze.py): one line per task with verdict, rounds, CPU,
context and precision loss, SA status and time, graph size, pre-check, walk counts, solver time.

Input:  a SWAT run directory (targets/sv-comp/runs/run_<timestamp>).
Output: the table on stdout.
Usage:  python3 table.py <run dir>
"""
import json, os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import analyze
for r in analyze.main(sys.argv[1]):
    w = r['walk'] or {}
    print(f"{r['task']:<52} {r.get('case','?'):<22} {str(r['verdict']):<9} rnd={r['rounds']:<4} cpu={r['cpu']} wall={r.get('wall')} "
          f"ctx={int(bool(r['ctx_loss']))} prec={int(bool(r['prec_loss']))} err={r['exec_errors']} sa={r['sa_status']}/{r['sa_s']}s nodes={r['graph_nodes']} pc={r['precheck']} "
          f"walk={w.get('last_branches')}/pr{w.get('max_pruned')}/sl{w.get('max_sliced')}/mg{w.get('max_merged')}/mk{w.get('max_masked')}/lost{w.get('max_lost')} ds={r['desyncs']} "
          f"solver={r['solver']['n']}q/{r['solver']['total_s']}s top={r['solver']['top'][:1]} len={r['input_lengths']} ctxm={r['ctx_methods'][:2]}")
