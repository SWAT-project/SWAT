#!/bin/bash
# Stage 2: fetch, check out and build the remaining entries (selection2.txt), 6 builds at a time.
# Inputs: the Vul4J clone in $W/vul4j (each entry is a branch), the vul4j tool. Outputs: $W/proj/, $W/builds/, $W/logs/.
W=${PROBE_DIR:-$(cd "$(dirname "$0")/.." && pwd)}   # work directory: a copy of this probe directory
cd $W/vul4j
refs=""; for i in $(cat $W/selection2.txt); do refs="$refs VUL4J-$i:VUL4J-$i"; done
git fetch --depth 10 origin $refs > $W/logs/fetch2.log 2>&1
export VUL4J_DATA=$W/vul4j_data
cd $W
for i in $(cat selection2.txt); do
  id=VUL4J-$i
  [ -d proj/$id ] && continue
  $W/vul4j-venv/bin/vul4j checkout --id $id -d $W/proj/$id > $W/logs/checkout-$id.log 2>&1 || echo "CHECKOUT FAILED $id"
done
for i in $(cat selection2.txt); do echo VUL4J-$i; done | xargs -P 6 -I{} sh -c "timeout 3000 python3 scripts/build_one.py {} > logs/build-{}.out 2>&1"
echo STAGE2DONE
