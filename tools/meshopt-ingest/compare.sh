#!/usr/bin/env bash
set -euo pipefail
if (( $# == 0 || $# % 2 != 0 )); then
    echo "usage: compare.sh compressed.glb scalar-expanded.glb [compressed.glb scalar-expanded.glb ...]" >&2
    exit 2
fi
tool=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$tool/../.." && pwd)
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
# The last reactor project is the loader, with its compiled local modules and pinned glTF dependencies.
mvn -q -f "$root/pom.xml" -pl :meshforge-loader -am compile org.codehaus.mojo:exec-maven-plugin:3.5.0:exec \
    -Dexec.executable=echo -Dexec.classpathScope=compile '-Dexec.args=%classpath' "-Dexec.outputFile=$scratch/loader.cp"
cp=$(cat "$scratch/loader.cp")
javac --enable-preview --release 25 --add-modules jdk.incubator.vector -cp "$cp" -d "$scratch" \
    "$tool/CompareMeshData.java" "$root/tools/benchmarks/meshopt-compare/CacheOutputCrc.java"
while (( $# )); do
    java --enable-preview --add-modules jdk.incubator.vector -cp "$scratch:$cp" CompareMeshData "$1" "$2"
    shift 2
done
