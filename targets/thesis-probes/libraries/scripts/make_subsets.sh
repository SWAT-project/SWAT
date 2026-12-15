#!/bin/bash
# Creates the task subsets the probe ran on their own, as symlink trees over bench/, and links the
# shared directories (common, libs, properties) of bench/ into bench-bound/.
#
# Inputs:  bench/ (with the libraries unpacked by fetch_libs.sh), bench-bound/.
# Outputs: $OUT_DIR/bench-alpha (restricted-alphabet tasks), $OUT_DIR/bench-long (the VIOLATION
#          tasks of the 900 s runs), $OUT_DIR/bench-false (the VIOLATION tasks of the
#          --sa-rank-distance runs); links in bench-bound/java/. All ignored by git.
#          Tasks that are not in bench/ (cli/drag-parser, see README) are skipped.
#
# Usage: ./make_subsets.sh, then e.g. BENCH=out/bench-alpha TAG=-alpha ./run_configs.sh
set -euo pipefail
PROBE_DIR="${PROBE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
OUT_DIR="${OUT_DIR:-$PROBE_DIR/out}"
BENCH="$PROBE_DIR/bench/java"

for shared in common libs properties; do
    ln -sfn "$BENCH/$shared" "$PROBE_DIR/bench-bound/java/$shared"
done

make_subset() {
    local name=$1; shift
    local dst="$OUT_DIR/$name/java"
    rm -rf "${OUT_DIR:?}/$name"
    mkdir -p "$dst"
    for shared in common libs properties; do ln -s "$BENCH/$shared" "$dst/$shared"; done
    for task in "$@"; do
        if [ ! -f "$BENCH/$task.yml" ]; then echo "skipped $task (not in bench/)"; continue; fi
        mkdir -p "$dst/$(dirname "$task")"
        cp "$BENCH/$task.yml" "$dst/$task.yml"
        ln -s "$BENCH/$task" "$dst/$task"
    done
    echo "$name: $(find "$dst" -name '*.yml' | wc -l) tasks"
}

make_subset bench-alpha \
    jsan/denylist-alpha_false jsan/denylist-alpha_true jsan/idempotence-alpha_false jsan/idempotence-alpha_true \
    lang/lang24-alpha_false lang/lang24-alpha_true
make_subset bench-long \
    cli/drag-parser jsan/denylist_false jsan/idempotence_false lang/lang1-createnumber_false \
    lang/lang22-fraction_false lang/lang24-iscreatable_false lang/lang-entity-latent_false
make_subset bench-false \
    cli/drag-parser jsan/denylist-alpha_false jsan/denylist_false jsan/idempotence-alpha_false jsan/idempotence_false \
    lang/lang1-createnumber_false lang/lang22-fraction_false lang/lang24-alpha_false lang/lang24-iscreatable_false \
    lang/lang-entity-latent_false
