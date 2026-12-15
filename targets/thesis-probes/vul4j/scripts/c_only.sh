#!/bin/bash
# Mode (c) only, both versions.
# usage: c_only.sh VUL4J-<n>. Outputs: $W/runs/VUL4J-<n>/{vuln,fixed}-c/.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
for ver in vuln fixed; do python3 scripts/run_pov.py $1 $ver c --timeout 1200 > /dev/null 2>&1; done
echo "$1 c done"
