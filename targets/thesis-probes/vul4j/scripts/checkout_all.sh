#!/bin/bash
# Check out the stage-1 entries (selection.txt) with the vul4j tool.
# Inputs: the vul4j tool in $W/vul4j-venv, its config $W/vul4j_data/vul4j.ini (VUL4J_GIT = the Vul4J clone).
# Outputs: $W/proj/VUL4J-<n>, logs in $W/logs/checkout-VUL4J-<n>.log.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
export VUL4J_DATA=$W/vul4j_data
cd $W
for i in $(cat $W/selection.txt); do
  id=VUL4J-$i
  [ -d $W/proj/$id ] && continue
  echo "== $id"
  $W/vul4j-venv/bin/vul4j checkout --id $id -d $W/proj/$id > $W/logs/checkout-$id.log 2>&1 || echo "CHECKOUT FAILED $id"
done
