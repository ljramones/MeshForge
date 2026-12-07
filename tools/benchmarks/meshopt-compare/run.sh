#!/usr/bin/env bash
# Side-by-side MeshForge vs meshoptimizer (through LWJGL's bindings) on real meshes.
#
#   tools/benchmarks/meshopt-compare/run.sh [mode] [mesh files...]
#
# cache (default): vertex cache, vertex fetch, overdraw and meshlet comparison.
# weld:            weld then vertex cache, for triangle soups such as RevitHouse.obj.
# cone:            cull rates with identical seeded camera distributions and 64/124 limits.
# Milestone A modes use the pinned corpus. See README.md for the complete list.
#
# This is a quick comparison (median of 7 runs after 3 warmups), not JMH.
# Only the comparison tool resolves LWJGL into the selected Maven repository.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HERE="$ROOT/tools/benchmarks/meshopt-compare"
LWJGL_VERSION="${LWJGL_VERSION:-3.4.1}"
M2="${MAVEN_REPO:-${MAVEN_REPOSITORY:-$HOME/.m2/repository}}"

mode="cache"
case "${1:-}" in
  self-test) exec java "$HERE/MetricSelfTest.java" ;;
  simplify-scaling|meshlet-scaling|cache-crc|cache|weld|shadow|partition|clod|cone|stages|creases|simplify|sloppy|lod|analyzers|overdraw|meshlet-order|spatial)
    mode="$1"; shift ;;
esac
milestone=false
case "$mode" in
  partition|clod|shadow|simplify|sloppy|lod|analyzers|overdraw|meshlet-order|spatial) milestone=true ;;
esac

case "$(uname -s)-$(uname -m)" in
  Darwin-arm64) natives="natives-macos-arm64" ;;
  Darwin-x86_64) natives="natives-macos" ;;
  Linux-x86_64) natives="natives-linux" ;;
  Linux-aarch64) natives="natives-linux-arm64" ;;
  *) echo "Unsupported platform: $(uname -s)-$(uname -m)" >&2; exit 1 ;;
esac

lwjgl_cp=""
for artifact in lwjgl lwjgl-meshoptimizer; do
  dir="$M2/org/lwjgl/$artifact/$LWJGL_VERSION"
  for jar in "$artifact-$LWJGL_VERSION.jar" "$artifact-$LWJGL_VERSION-$natives.jar"; do
    if [[ ! -f "$dir/$jar" ]]; then
      classifier=""
      [[ "$jar" == *"$natives"* ]] && classifier=":jar:$natives"
      mvn -q "-Dmaven.repo.local=$M2" dependency:get "-Dartifact=org.lwjgl:$artifact:$LWJGL_VERSION$classifier" -Dtransitive=false
    fi
    lwjgl_cp="$lwjgl_cp:$dir/$jar"
  done
done

cd "$ROOT"
# Each reactor project writes its compile classpath. The requested loader runs last.
scratch="$(mktemp -d)"
classpath_file="$scratch/loader.cp"
trap 'rm -rf "$scratch"' EXIT
mvn -q "-Dmaven.repo.local=$M2" -pl :meshforge-loader -am compile \
  org.codehaus.mojo:exec-maven-plugin:3.5.0:exec -Dexec.executable=echo \
  -Dexec.classpathScope=compile '-Dexec.args=%classpath' "-Dexec.outputFile=$classpath_file"
CP="$(cat "$classpath_file")$lwjgl_cp"

if [[ "$mode" == "meshlet-scaling" || "$mode" == "simplify-scaling" ]]; then
  main="MeshletScaling.java"
  [[ "$mode" == "simplify-scaling" ]] && main="SimplifyScaling.java"
  java --enable-preview --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector \
    --source 25 -Xmx12g -cp "$CP" "$HERE/$main" "$@"
  exit
fi

if [[ "$milestone" == true ]]; then
  if [[ $# -eq 0 ]]; then
    "$ROOT/tools/corpus/fetch.sh" --list-a > "$scratch/models"
    while IFS= read -r path; do set -- "$@" "$path"; done < "$scratch/models"
  fi
  if [[ "$mode" == "partition" || "$mode" == "clod" ]]; then
    bash "$HERE/build-cluster-reference.sh" "$scratch"
    java --enable-preview --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector --source 25 -Xmx12g -cp "$CP" "$HERE/ClusterReference.java" "$scratch/cluster-reference.so" "$mode" "$@"
    exit
  fi
  if [[ "$mode" == "shadow" ]]; then
    for path in "$@"; do
      java --enable-preview --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector --source 25 -Xmx12g -cp "$CP" "$HERE/ShadowCompare.java" "$path"
    done
    exit
  fi
  # Keep the benchmark-only winding observer in the same runtime package as the simplifier.
  javac --enable-preview --release 25 --add-modules jdk.incubator.vector -cp "$CP" -sourcepath "$HERE" \
    -d "$scratch" "$HERE/MilestoneCompare.java"
  java --enable-preview --enable-native-access=ALL-UNNAMED --add-modules jdk.incubator.vector -Xmx12g \
    -cp "$scratch:$CP" MilestoneCompare "$mode" "$@"
  exit
fi

if [[ $# -eq 0 ]]; then
  base="$ROOT/fixtures/baseline"
  if [[ "$mode" == "weld" ]]; then
    set -- "$base/RevitHouse.obj"
  elif [[ "$mode" == "stages" || "$mode" == "creases" ]]; then
    set -- "$base/xyzrgb_dragon.obj" "$base/RevitHouse.obj"
  else
    set -- "$base/stanford-bunny.obj" "$base/lucy.obj" "$base/xyzrgb_dragon.obj" "$base/nefertiti.obj"
  fi
fi

main="Compare.java"
[[ "$mode" == "cache-crc" ]] && main="CacheOutputCrc.java"
[[ "$mode" == "stages" ]] && main="StageProfile.java"
if [[ "$mode" == "creases" ]]; then
  main="StageProfile.java"
  set -- --creases "$@"
fi
[[ "$mode" == "cone" ]] && main="ConeCompare.java"
[[ "$mode" == "weld" ]] && main="WeldCompare.java"

if [[ "$mode" == "weld" ]]; then
  for f in "$@"; do
    java --enable-preview --add-modules jdk.incubator.vector --source 25 -Xmx12g -cp "$CP" "$HERE/$main" "$f" 2>&1 | grep -v '^WARNING'
  done
else
  java --enable-preview --add-modules jdk.incubator.vector --source 25 -Xmx12g -cp "$CP" "$HERE/$main" "$@" 2>&1 | grep -v '^WARNING'
fi
