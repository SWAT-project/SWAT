#!/bin/bash
# Runs the library probe suite once per configuration, one run after the other.
#
# Inputs:  the suite ($BENCH, default bench/; build it first with build.sh), a SWAT checkout
#          ($SWAT_DIR) with the executor jar and the harness venv, cfg/lib-sv-comp*.cfg.
# Outputs: one run directory per configuration in $SWAT_DIR/targets/sv-comp/runs/, the harness
#          output in $LOG_DIR/runs-<config><tag>.log, and "<config><tag> <run dir>" lines in
#          $LOG_DIR/runs.txt.
#
# Usage: CONFIGS="sa nosa" TIMEOUT=300 WORKERS=17 [BENCH=<dir>] [TAG=-alpha] ./run_configs.sh [extra svcomp options]
# Configurations: sa, nosa, sarl, nosarl (both with --solver-rlimit), sanocb (--sa-no-callback-targets),
# sard (--sa-rank-distance). The probe pinned the runs to 24 cores with TASKSET="taskset -c 64-87".
set -euo pipefail
PROBE_DIR="${PROBE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
SWAT_DIR="${SWAT_DIR:-$(cd "$PROBE_DIR/../../.." && pwd)}"
LOG_DIR="${LOG_DIR:-$PROBE_DIR/out}"
TASKSET="${TASKSET:-}"

W="$PROBE_DIR"
SV_COMP="$SWAT_DIR/targets/sv-comp"
mkdir -p "$LOG_DIR"
cd "$SV_COMP"
for cfg in ${CONFIGS:-sa nosa}; do
    case $cfg in
        sa) flags="--sa-no-runtime-exception --config-file $W/cfg/lib-sv-comp.cfg" ;;
        nosa) flags="--no-sa --no-loop-summaries --no-property-precheck --config-file $W/cfg/lib-sv-comp-noSA.cfg" ;;
        sarl) flags="--sa-no-runtime-exception --config-file $W/cfg/lib-sv-comp.cfg --solver-rlimit 25000000" ;;
        nosarl) flags="--no-sa --no-loop-summaries --no-property-precheck --config-file $W/cfg/lib-sv-comp-noSA.cfg --solver-rlimit 25000000" ;;
        sanocb) flags="--sa-no-runtime-exception --config-file $W/cfg/lib-sv-comp.cfg --sa-no-callback-targets" ;;
        sard) flags="--sa-no-runtime-exception --config-file $W/cfg/lib-sv-comp.cfg --sa-rank-distance" ;;
        *) echo "unknown config $cfg" >&2; exit 1 ;;
    esac
    $TASKSET ./scripts/svcomp test run --mode parallel --no-witness --categories valid-assert.prp --categories no-runtime-exception.prp \
        --search-order coverage --benchmark-dir "${BENCH:-$W/bench}" --workers "${WORKERS:-17}" \
        --testcase-timeout-s "${TIMEOUT:-300}" $flags "$@" > "$LOG_DIR/runs-$cfg${TAG:-}.log" 2>&1
    echo "$cfg${TAG:-} $(ls -td runs/run_* | head -1)" | tee -a "$LOG_DIR/runs.txt"
done
