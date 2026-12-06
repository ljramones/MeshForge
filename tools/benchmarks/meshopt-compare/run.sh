#!/usr/bin/env bash
# Side-by-side MeshForge vs meshoptimizer (through LWJGL's bindings) on real meshes.
#
#   tools/benchmarks/meshopt-compare/run.sh [cache|weld|cone|stages|creases] [mesh files...]
#
# cache (default): vertex cache, vertex fetch, overdraw and meshlet comparison.
# weld:            weld then vertex cache, for triangle soups such as RevitHouse.obj.
# cone:            cull rates with identical seeded camera distributions and 64/124 limits.
# With no files, runs on the fixtures/baseline meshes.
#
# This is a quick comparison (median of 7 runs after 3 warmups), not JMH.
# LWJGL stays out of the MeshForge modules: it is fetched into ~/.m2 only for this tool.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../../.." && pwd)"
HERE="$ROOT/tools/benchmarks/meshopt-compare"
LWJGL_VERSION="${LWJGL_VERSION:-3.4.1}"
M2="${MAVEN_REPO:-$HOME/.m2/repository}"

mode="cache"
if [[ $# -gt 0 && ( "$1" == "cache" || "$1" == "weld" || "$1" == "cone" || "$1" == "stages" || "$1" == "creases" ) ]]; then
  mode="$1"
  shift
fi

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
      mvn -q dependency:get "-Dartifact=org.lwjgl:$artifact:$LWJGL_VERSION$classifier" -Dtransitive=false
    fi
    lwjgl_cp="$lwjgl_cp:$dir/$jar"
  done
done

cd "$ROOT"
# Each reactor project writes its compile classpath. The requested loader runs last.
classpath_file="$(mktemp)"
trap 'rm -f "$classpath_file"' EXIT
mvn -q "-Dmaven.repo.local=$M2" -pl :meshforge-loader -am compile \
  org.codehaus.mojo:exec-maven-plugin:3.5.0:exec -Dexec.executable=echo \
  -Dexec.classpathScope=compile '-Dexec.args=%classpath' "-Dexec.outputFile=$classpath_file"
CP="$(cat "$classpath_file")$lwjgl_cp"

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
