#!/bin/bash
# Run sweep_one.sh for each stage-2 entry as soon as its build.json exists (6 at a time), while stage2.sh runs.
# Outputs: $W/runs/ (via sweep_one.sh), $W/logs/stage2_sweep.log.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W
todo="$(cat selection2.txt)"
while [ -n "$todo" ]; do
  next=""
  for i in $todo; do
    if [ -f builds/VUL4J-$i/build.json ]; then
      scripts/sweep_one.sh VUL4J-$i >> logs/stage2_sweep.log 2>&1 &
      while [ $(jobs -r | wc -l) -ge 6 ]; do sleep 5; done
    else
      next="$next $i"
    fi
  done
  todo="$next"
  [ -n "$todo" ] && sleep 20
  grep -q STAGE2DONE logs/stage2.log && [ -n "$todo" ] && { for i in $todo; do echo "VUL4J-$i no build.json" >> logs/stage2_sweep.log; done; break; }
done
wait
echo SWEEP2DONE >> logs/stage2_sweep.log
