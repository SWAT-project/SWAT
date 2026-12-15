#!/bin/bash
# Build the stage-1 entries (selection.txt, except 14) with build_one.py, 8 at a time.
# Inputs: $W/proj/VUL4J-<n> (checkout_all.sh). Outputs: $W/builds/VUL4J-<n>/, logs in $W/logs/build-VUL4J-<n>.out.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
for i in $(cat selection.txt); do [ "$i" = 14 ] || echo VUL4J-$i; done | \
  xargs -P 8 -I{} sh -c "timeout 5400 python3 scripts/build_one.py {} > logs/build-{}.out 2>&1"
echo ALLDONE
