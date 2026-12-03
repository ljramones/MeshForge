#!/usr/bin/env bash
# Runs one repro program from the 2026-12-03 review against the current MeshForge build.
#
#   tools/review-repros/2026-12-03/run.sh core/Repro1.java [args...]
#
# With no args, programs that need a work directory get a fresh temp dir, and loader/Perf.java
# gets fixtures/. Set REPRO_JAVA_OPTS to override the default -Xmx1g. The OOM repros rely on a
# small heap.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT="$(cd "$HERE/../../.." && pwd)"

if [[ $# -lt 1 ]]; then
  echo "usage: $0 <group/Program.java> [args...]" >&2
  exit 2
fi
program="$HERE/$1"
shift
[[ -f "$program" ]] || { echo "not found: $program" >&2; exit 2; }

cd "$ROOT"
modules=(meshforge meshforge-loader meshforge-mgi meshforge-runtime)
for m in "${modules[@]}"; do
  if [[ ! -d "$m/target/classes" ]]; then
    mvn -q -DskipTests -pl "$(IFS=,; echo "${modules[*]}")" -am compile
    break
  fi
done
cp_file="$(mktemp)"
mvn -q -pl meshforge dependency:build-classpath -Dmdep.includeScope=compile "-Dmdep.outputFile=$cp_file" >/dev/null
CP="$(cat "$cp_file")"
rm -f "$cp_file"
for m in "${modules[@]}"; do
  CP="$ROOT/$m/target/classes:$CP"
done

if [[ $# -eq 0 ]]; then
  case "$(basename "$program")" in
    Perf.java) set -- "$ROOT/fixtures" ;;
    GltfRepro.java | MeshoptRepro.java | MergeRepro.java | ObjRepro.java | StlRepro.java | Cache.java | Pack.java)
      set -- "$(mktemp -d)" ;;
  esac
fi

# shellcheck disable=SC2086
exec java ${REPRO_JAVA_OPTS:--Xmx1g} --enable-preview --add-modules jdk.incubator.vector --source 25 \
  -cp "$CP" "$program" "$@"
