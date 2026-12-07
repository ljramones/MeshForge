#!/usr/bin/env bash
# Compile the Java port comparator and a native timing adapter linked to the pinned P10 build.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
mkdir -p "${1:?supply a new scratch directory}"
scratch="$(cd "$1" && pwd)"
cd "$root"
mkdir -p "$scratch/classes"
tools/corpus/fetch.sh --list-a > "$scratch/models"
mvn -q -pl :meshforge-loader -am compile org.codehaus.mojo:exec-maven-plugin:3.5.0:exec \
  -Dexec.executable=echo -Dexec.classpathScope=compile '-Dexec.args=%classpath' "-Dexec.outputFile=$scratch/loader.cp"
javac --release 25 -cp "$(cat "$scratch/loader.cp")" -d "$scratch/classes" \
  "$here/ClusterReference.java" "$here/HierarchyCompare.java"
bash "$here/build-cluster-reference.sh" "$scratch"
src="$scratch/meshoptimizer-73583c335e541c139821d0de2bf5f12960a04941"
"${CXX:-c++}" -std=c++17 -O2 -ffp-contract=off -DMESHOPTIMIZER_NO_SIMD -shared -fPIC \
  -I"$src/src" -I"$src/demo" "$here/HierarchyTiming.cpp" "$scratch/cluster-reference.so" -o "$scratch/hierarchy-timing.so"
