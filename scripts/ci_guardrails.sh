#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

sources=()
for dir in meshforge*/src/main; do
  [[ "$dir" == meshforge-demo/src/main ]] || sources+=("$dir")
done
# Java permits newlines after import and static. Report the actual offending file and line.
if rg -nU --glob '*.java' '\bimport\s+(?:static\s+)?(?:org\.lwjgl|org\.dynamisengine\.gpu|com\.cognitivedynamics)\b' "${sources[@]}"; then
  echo "Forbidden production import in MeshForge" >&2
  exit 1
else
  status=$?
  [[ "$status" == 1 ]] || exit "$status"
fi

# Include transitives and the demo in its default configuration. TGF nodes start with a numeric ID.
tree=$(mktemp)
trap 'rm -f "$tree"' EXIT
mvn -B -ntp '-P!dynamisgpu-demos' dependency:tree -DoutputType=tgf "-DoutputFile=$tree" -DappendOutput=true "$@"
if grep -En '^[0-9]+ (org\.dynamisengine:dynamis-gpu-|com\.cognitivedynamics:)' "$tree"; then
  echo "Forbidden dependency in the default MeshForge reactor" >&2
  exit 1
fi
echo "PASS: MeshForge production imports and default Maven dependencies"
