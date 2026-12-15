#!/bin/bash
# Spring probe, part A: re-runs a subset of the 2026-10-24/25 HTTP SA campaign
# (targets/applications/HTTP_SA.md) on the current tree, with a 180 s limit.
# Input: the applications under targets/applications (built by http_sa_campaign.py).
# Output: $WORK_DIR/regression/ with campaign.md and campaign.json, one directory per case and mode
# (results/regression/campaign.md has the probe's table).
# Environment: SWAT_DIR (default: the repository this script is in), WORK_DIR (default: the
# current directory), PROBE_CPUS (CPU list for taskset, default: no pinning; the probe used 40-63).
# Ports 18100/18101 instead of the campaign's defaults kept it apart from other runs on the machine.
set -u
PROBE_DIR=$(cd "$(dirname "$0")/.." && pwd)
SWAT_DIR=${SWAT_DIR:-$(cd "$PROBE_DIR/../../.." && pwd)}
WORK_DIR=${WORK_DIR:-$PWD}
APPS=$SWAT_DIR/targets/applications
OUT=$WORK_DIR/regression
PY=$SWAT_DIR/targets/sv-comp/scripts/.venv/bin/python3
PIN=${PROBE_CPUS:+taskset -c $PROBE_CPUS}
export GRADLE_OPTS="-Dorg.gradle.daemon=false"
cd $APPS
echo "start $(date)"
$PIN $PY http_sa_campaign.py --search-order coverage --time-limit 180 \
   --cases pfe-import-nobug opta-nobug opta-generator t1-d5 --out $OUT --app-port 18100 --explorer-port 18101
$PIN $PY http_sa_campaign.py --search-order dfs --time-limit 180 \
   --cases t1-d5 pfe-csv-quote --out $OUT --app-port 18100 --explorer-port 18101
echo "end $(date)"
