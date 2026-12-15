#!/bin/bash
# Downloads the library release jars from Maven Central, checks them against the hashes of the
# jars the probe used, and unpacks each into bench/java/libs/<dir>/ (without META-INF/ and
# module-info.class), which is what the tasks' .yml files list as input directories. The jars are
# unpacked rather than listed because class preparation rewrites only directory entries.
#
# Inputs:  network access, or the jars already in $JAR_DIR.
# Outputs: $JAR_DIR/*.jar (default out/jars), bench/java/libs/{lang3,codec,cli,jsan,jsoup}-*/ (ignored by git).
#
# Usage: ./fetch_libs.sh
set -euo pipefail
PROBE_DIR="${PROBE_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
JAR_DIR="${JAR_DIR:-$PROBE_DIR/out/jars}"
MAVEN="${MAVEN:-https://repo1.maven.org/maven2}"
LIBS="$PROBE_DIR/bench/java/libs"

# <dir under libs/> <group path> <artifact> <version> <sha256>
while read -r dir group artifact version sha; do
    jar="$JAR_DIR/$artifact-$version.jar"
    if [ ! -f "$jar" ]; then
        mkdir -p "$JAR_DIR"
        curl -fsSL -o "$jar" "$MAVEN/$group/$artifact/$version/$artifact-$version.jar"
    fi
    echo "$sha  $jar" | sha256sum -c --quiet -
    rm -rf "${LIBS:?}/$dir"
    mkdir -p "$LIBS/$dir"
    unzip -q "$jar" -d "$LIBS/$dir" -x 'META-INF/*' 'module-info.class'
    echo "$dir <- $artifact-$version.jar"
done <<'EOF'
lang3-3.14.0 org/apache/commons commons-lang3 3.14.0 7b96bf3ee68949abb5bc465559ac270e0551596fa34523fddf890ec418dde13c
codec-1.17.0 commons-codec commons-codec 1.17.0 f700de80ac270d0344fdea7468201d8b9c805e5c648331c3619f2ee067ccfc59
cli-1.8.0 commons-cli commons-cli 1.8.0 f94c98bbcfa1c1dac6956d6c3f494ec40265c67bf54ddefc95df4ffdd73ae6d5
cli-1.10.0 commons-cli commons-cli 1.10.0 1b273d92160b9fa69c3e65389a5c4decd2f38a697e458e6f75080ae09e886404
jsan-1.2.1 com/mikesamuel json-sanitizer 1.2.1 0f7d702ba2cdfebac1d4f1154d4b107f508d5920c268263087a5f4b80ddb7446
jsan-1.2.2 com/mikesamuel json-sanitizer 1.2.2 040a9fa75de03c63db1c4294e377a188fa78627a10eb00d400f7d9bfc946d80c
jsan-1.2.3 com/mikesamuel json-sanitizer 1.2.3 6e09020df102b47c30a3659bc8051eb9080783c1c4e0dec6fd4ba09da4b97c64
jsoup-1.17.2 org/jsoup jsoup 1.17.2 f60b33b38e9d7ac93eaaa68a6c70f706bb99036494b2e2add2bfee11d09ac6f5
EOF
