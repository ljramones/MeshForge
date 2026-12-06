#!/usr/bin/env bash
# Compare with the LWJGL installation populated by this directory's run.sh.
set -euo pipefail
cd "$(dirname "$0")/../../.."
repo="${MAVEN_REPO:-${MAVEN_REPOSITORY:-$HOME/.m2/repository}}"
version="${LWJGL_VERSION:-3.4.1}"
lwjgl="$repo/org/lwjgl"
if [[ ! -f "$lwjgl/lwjgl-meshoptimizer/$version/lwjgl-meshoptimizer-$version.jar" ]]; then
    echo 'Run tools/benchmarks/meshopt-compare/run.sh cache once to resolve the pinned native comparison tools.' >&2
    exit 1
fi
scratch="$(mktemp -d)"
trap 'rm -rf "$scratch"' EXIT
mvn -q "-Dmaven.repo.local=$repo" -pl :meshforge-loader -am test-compile \
    org.codehaus.mojo:exec-maven-plugin:3.5.0:exec -Dexec.executable=echo \
    -Dexec.classpathScope=test '-Dexec.args=%classpath' "-Dexec.outputFile=$scratch/cp"
cp="$(cat "$scratch/cp"):$lwjgl/lwjgl/$version/*:$lwjgl/lwjgl-meshoptimizer/$version/*"
if [[ $# == 0 ]]; then
    set -- fixtures/khronos/SimpleSkin/SimpleSkin.gltf fixtures/khronos/RiggedSimple/RiggedSimple.glb \
        fixtures/khronos/AnimatedMorphCube/AnimatedMorphCube.glb
fi
java --enable-preview --add-modules jdk.incubator.vector --enable-native-access=ALL-UNNAMED \
    -Xmx12g -cp "$cp" tools/benchmarks/meshopt-compare/SphereCompare.java "$@"
