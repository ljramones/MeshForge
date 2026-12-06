#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cd "$here/../../.."
if [[ $# == 0 || ( "$1" == --crc && $# == 1 ) || ( "$1" == --time-grid && $# != 1 ) ]]; then
    echo "Usage: $0 --time-grid | [--crc] MESH..." >&2
    exit 2
fi
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
mvn -q -pl :meshforge-loader -am compile org.codehaus.mojo:exec-maven-plugin:3.5.0:exec \
    -Dexec.executable=echo -Dexec.classpathScope=compile '-Dexec.args=%classpath' \
    "-Dexec.outputFile=$scratch/classpath"
if [[ "$1" != --crc ]]; then
    "${CC:-cc}" -O2 -ffp-contract=off -I"$here/upstream" "$here/reference.c" \
        "$here/upstream/mikktspace.c" -lm -o "$scratch/reference"
    set -- "$scratch/reference" "$@"
fi
classpath="$(cat "$scratch/classpath")"
javac --enable-preview --release 25 --add-modules jdk.incubator.vector -cp "$classpath" -d "$scratch" \
    meshforge/src/test/java/org/dynamisengine/meshforge/bench/BenchmarkFixtures.java "$here/MikkCompare.java"
java --enable-preview --add-modules jdk.incubator.vector -Xmx16g -cp "$scratch:$classpath" \
    org.dynamisengine.meshforge.bench.MikkCompare "$@"
