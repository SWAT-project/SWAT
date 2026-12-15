#!/usr/bin/env python3
"""Per-task summary of a SWAT run dir: verdict, rounds, CPU, context loss, SA, walk, solver.

Input:  a run directory (targets/sv-comp/runs/run_<timestamp>): stats.json and explorer.log of
        each task, the graph (*_interprocedural.json) and results/results_*.json.
Output: one JSON object per task on stdout (a JSON list with --json); tables/*.jsonl are this
        output for the probe's runs.
Usage:  python3 analyze.py <run dir> [--json]
"""
import json, re, sys, glob, os

def walk_stats(log):
    walks = re.findall(r'\[DFS\] Walk: (\d+) branches \((\d+) verified, (\d+) resynced, (\d+) unverified, (\d+) lost, (\d+) masked\), (\d+) sides pruned(?:; (\d+) sliced, (\d+) merged, (\d+) covered, (\d+) poisoned)?', log)
    if not walks:
        return None
    last = walks[-1]
    mx = lambda i: max(int(w[i] or 0) for w in walks)
    return dict(n=len(walks), last_branches=int(last[0]), max_branches=mx(0), max_pruned=mx(6), max_sliced=mx(7), max_merged=mx(8), max_masked=mx(5), max_lost=mx(4), max_unverified=mx(3))

def solver_stats(log):
    qs = []
    for m in re.finditer(r'\[SOLVER\] build=([\d.]+)s check=([\d.]+)s(?: model=([\d.]+)s)? rlimit=(\d+)( \(unsat\))?( \(unknown[^)]*\))?', log):
        qs.append((float(m.group(2)), int(m.group(4)), 'unsat' if m.group(5) else ('unknown' if m.group(6) else 'sat')))
    qs.sort(reverse=True)
    return dict(n=len(qs), total_s=round(sum(q[0] for q in qs), 1), top=[(round(t, 1), r, k) for t, r, k in qs[:3]])

def graph_size(d):
    for f in glob.glob(os.path.join(d, '*_interprocedural.json')):
        try:
            g = json.load(open(f))
        except Exception:
            return None
        nodes = g.get('nodes') if isinstance(g, dict) else None
        if nodes is None and isinstance(g, dict):
            for k, v in g.items():
                if isinstance(v, list) and len(v) > 10:
                    nodes = v; break
        return len(nodes) if nodes is not None else None
    return None

def inputs(log):
    ins = re.findall(r"-Dswat\.input\.[^=]+=([^']*)'", log)
    return ins

def jlen(arg):
    a = arg.replace('\\\\', '\\')  # the log holds the Python repr of the argument list
    return len(re.findall(r'\\u[0-9a-fA-F]{4}|\\.|.', a, re.S))

def results(run):
    out = {}
    for f in glob.glob(os.path.join(run, 'results', 'results_*.json')):
        prp = os.path.basename(f).split('_')[1].replace('.prp', '')
        d = json.load(open(f))
        for task, v in (d.get('results') or {}).items():
            out[task + '_' + prp] = dict(case=v[0], wall=round(v[5], 1), timing={k: round(x, 1) for k, x in (v[6] or {}).items() if x})
    return out

def main(run):
    rows = []
    resmap = results(run)
    for d in sorted(glob.glob(os.path.join(run, 'logs', '*', '*'))):
        st_f = os.path.join(d, 'stats.json')
        if not os.path.exists(st_f):
            continue
        s = json.load(open(st_f))
        log = open(os.path.join(d, 'explorer.log'), errors='replace').read()
        sa = s.get('static_analysis') or {}
        pc = s.get('property_precheck') or {}
        res = s.get('resources') or {}
        sound = s.get('soundness') or {}
        perf = s.get('performance') or {}
        ins = inputs(log)
        lens = sorted(set(jlen(i) for i in ins)) if ins else []
        row = dict(task=os.path.relpath(d, os.path.join(run, 'logs')), verdict=s.get('verdict'), rounds=perf.get('symbolic_exec_iterations'),
                   solver_calls=perf.get('nr_solver_calls'), cpu=res.get('cpu_used_s'), cpu_deadline=res.get('cpu_deadline_reached'),
                   ctx_loss=sound.get('symbolic_context_loss'), prec_loss=sound.get('symbolic_precision_loss'),
                   ctx_methods=[(m if isinstance(m, str) else m.get('owner', '') + '.' + m.get('name', '')) for m in (s.get('context_loss_methods') or [])][:6],
                   missing=[(m['owner'].split('/')[-1] + '.' + m['name'], m['count'], m.get('isSymbolic')) for m in (s.get('missing_invocations') or []) if m.get('isSymbolic') or m.get('context_loss')][:6],
                   exec_errors=(s.get('counts') or {}).get('execution_errors'),
                   sa_status=sa.get('status'), sa_s=round(sa.get('duration_s') or 0, 1), sa_reason=sa.get('rejected_reason') or sa.get('disabled_reason'),
                   relevance=sa.get('relevance'), graph_nodes=graph_size(d),
                   precheck=pc.get('status'), precheck_reason=(pc.get('reason') or '')[:160],
                   walk=walk_stats(log), desyncs=len(re.findall(r'SA desync', log)), solver=solver_stats(log),
                   input_lengths=lens[-5:], last_inputs=ins[-3:])
        r = resmap.get(row['task'])
        if r:
            row.update(case=r['case'], wall=r['wall'], timing=r['timing'])
        rows.append(row)
    return rows

if __name__ == '__main__':
    rows = main(sys.argv[1])
    if len(sys.argv) > 2 and sys.argv[2] == '--json':
        print(json.dumps(rows, indent=1))
    else:
        for r in rows:
            print(json.dumps(r))
