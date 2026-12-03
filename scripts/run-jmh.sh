#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

FILTER="${JMH_FILTER:-.*}"
FORKS="${JMH_FORKS:-1}"
WARMUPS="${JMH_WARMUP_ITER:-3}"
MEASURE="${JMH_MEASURE_ITER:-5}"
JAVA_OPTS=()
if [[ -n "${JMH_JAVA_OPTS:-}" ]]; then
  # shellcheck disable=SC2206
  JAVA_OPTS=( ${JMH_JAVA_OPTS} )
fi

cd "$ROOT_DIR"

mvn -q -pl meshforge,meshforge-loader -am -DskipTests test-compile dependency:build-classpath \
  -Dmdep.outputFile=target/jmh.classpath \
  -Dmdep.includeScope=test

CORE="$ROOT_DIR/meshforge/target"
LOADER="$ROOT_DIR/meshforge-loader/target"
CP="$CORE/test-classes:$CORE/classes:$LOADER/test-classes:$LOADER/classes:$(cat "$CORE/jmh.classpath"):$(cat "$LOADER/jmh.classpath")"

exec java --enable-preview --add-modules jdk.incubator.vector "${JAVA_OPTS[@]}" -cp "$CP" org.openjdk.jmh.Main \
  "$FILTER" \
  -f "$FORKS" \
  -wi "$WARMUPS" \
  -i "$MEASURE" \
  "$@"
