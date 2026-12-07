#!/usr/bin/env bash
set -euo pipefail
mode="${1:?specify prepare, check or time}"
scratch="${2:?specify scratch directory}"
mkdir -p "$scratch"
scratch="$(cd "$scratch" && pwd)"
root="$(cd "$(dirname "$0")/../../.." && pwd)"
cd "$root"
if [[ "$mode" == prepare ]]; then
  reactor="${3:-$root}"
  mvn -q -f "$reactor/pom.xml" -pl :meshforge-loader -am compile org.codehaus.mojo:exec-maven-plugin:3.5.0:exec \
    -Dexec.executable=echo -Dexec.classpathScope=compile '-Dexec.args=%classpath' "-Dexec.outputFile=$scratch/loader.cp"
  javac --release 25 -cp "$(cat "$scratch/loader.cp")" -d "$scratch" \
    tools/benchmarks/meshopt-compare/CacheOutputCrc.java tools/benchmarks/parallel-ops/ParallelOpsCompare.java
  exit
fi
asset="${3:-fixtures/baseline/xyzrgb_dragon.obj}"
for op in weld exact crease smooth mikk lengyel; do
  java --enable-preview --add-modules jdk.incubator.vector -Xmx8g -cp "$scratch:$(cat "$scratch/loader.cp")" ParallelOpsCompare "$mode" "$op" "$asset"
done
