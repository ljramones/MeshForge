#!/usr/bin/env bash
# Use an empty scratch directory for prepare. Run time under the shared benchmark lock.
set -euo pipefail
mode="${1:?expected prepare, check, determinism or time}"
mkdir -p "${2:?expected scratch directory}"
scratch="$(cd "$2" && pwd)"
here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../../.." && pwd)"
ref="$here/results/p10-partition.tsv"
cd "$root"

if [[ "$mode" == prepare ]]; then
  mkdir -p "$scratch/inputs" "$scratch/bench/classes"
  MESHFORGE_PARTITION_DUMP_DIR="$scratch/inputs" "$here/run.sh" partition > "$scratch/p10.tsv"
  cmp "$ref" "$scratch/p10.tsv"
  bash "$here/build-cluster-reference.sh" "$scratch/bench"
  javac --release 25 -cp meshforge/target/classes -d "$scratch/bench/classes" "$here/PartitionCompare.java"
  exit
fi

fixtures=()
while IFS=$'\t' read -r asset rest; do
  [[ "$asset" == asset ]] || fixtures+=("$scratch/inputs/$asset.partition")
done < "$ref"
java_cmd=(java --enable-native-access=ALL-UNNAMED -Xmx3g -cp "meshforge/target/classes:$scratch/bench/classes" PartitionCompare)
library="$scratch/bench/cluster-reference.so"
case "$mode" in
  determinism) exec python3 "$here/determinism.py" -- "${java_cmd[@]}" check "$library" "$ref" "${fixtures[@]}" ;;
  check) exec "${java_cmd[@]}" check "$library" "$ref" "${fixtures[@]}" ;;
  time)
    printf 'asset\tjava_groups\tp10_groups\tjava_median\tp10_median\texact_ids\tclusters\tassignment_crc32c\tjava_ms\tnative_ms\tratio\n'
    status=0
    for fixture in "${fixtures[@]}"; do
      "${java_cmd[@]}" time "$library" "$ref" "$fixture" || status=1
    done
    exit "$status" ;;
  *) echo "Expected prepare, check, determinism or time" >&2; exit 2 ;;
esac
