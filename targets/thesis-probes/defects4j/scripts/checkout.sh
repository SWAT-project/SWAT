#!/usr/bin/env bash
# checkout.sh P ID: check out the buggy (b) and fixed (f) version of Defects4J bug P-ID, compile both
# and export their metadata.
# Inputs:  Defects4J on PATH (env.sh), e.g. `checkout.sh Cli 32`; the probe ran it for every line of bugs.txt.
# Outputs: $PROBE_DIR/bugs/P-ID/{b,f}/ (compiled working copies, marked .compiled) and
#          $PROBE_DIR/bugs/P-ID/{b,f}.<property>.txt (cp.test, tests.trigger, classes.modified, ...).
source "$(dirname "$0")/env.sh"
P=$1; ID=$2; B=$PROBE_DIR/bugs/$P-$ID
mkdir -p $B
for v in b f; do
  W=$B/$v
  if [ ! -f $W/.compiled ]; then
    rm -rf $W
    ( time defects4j checkout -p $P -v ${ID}$v -w $W ) > $B/checkout_$v.log 2>&1 || { echo "$P-$ID $v checkout FAIL"; continue; }
    ( time defects4j compile -w $W ) > $B/compile_$v.log 2>&1 && touch $W/.compiled || { echo "$P-$ID $v compile FAIL"; continue; }
  fi
  for prop in cp.test cp.compile tests.trigger classes.modified dir.bin.classes dir.bin.tests dir.src.classes dir.src.tests tests.relevant; do
    (cd $W && defects4j export -p $prop -o $B/$v.$prop.txt > /dev/null 2>&1) || echo "$P-$ID $v export $prop FAIL"
  done
done
echo "$P-$ID done"
