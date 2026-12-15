#!/bin/bash
# All deployability runs of one entry: (a) plain and (b) agent on both versions, bea on the vulnerable one,
# (c) PARAMETER on both if meta.json names a symbolic method.
# usage: sweep_one.sh VUL4J-<n>. Outputs: $W/runs/VUL4J-<n>/<ver>-<mode>/ (run_pov.py).
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
V=$1
cd $W
[ -d builds/$V/vuln/classes ] || { echo "$V not built"; exit 0; }
sym=$(python3 -c "import json; print(json.load(open('meta.json')).get('$V',{}).get('sym') or '')")
for ver in vuln fixed; do python3 scripts/run_pov.py $V $ver plain --timeout 600 > /dev/null 2>&1; done
for ver in vuln fixed; do python3 scripts/run_pov.py $V $ver b --timeout 1200 > /dev/null 2>&1; done
python3 scripts/run_pov.py $V vuln bea --timeout 1200 > /dev/null 2>&1
if [ -n "$sym" ]; then for ver in vuln fixed; do python3 scripts/run_pov.py $V $ver c --timeout 1200 > /dev/null 2>&1; done; fi
echo "$V done"
