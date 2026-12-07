#!/usr/bin/env bash
# Build the pinned native reference in the launcher's private scratch directory.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
scratch="$1"
revision=73583c335e541c139821d0de2bf5f12960a04941
digest=a1fa86eb2faaac14ce6259d72a1a3a7dcf9c7f02b1778f19a366aeba10d82425
cache="${XDG_CACHE_HOME:-$HOME/.cache}/meshforge/cluster-reference"
archive="${MESHOPT_REFERENCE_ARCHIVE:-$cache/meshoptimizer-$revision.tar.gz}"
verify() {
  python3 -c 'import hashlib, pathlib, sys
if hashlib.sha256(pathlib.Path(sys.argv[1]).read_bytes()).hexdigest() != sys.argv[2]:
    sys.exit("meshoptimizer reference archive SHA-256 mismatch")' "$1" "$digest"
}
if [[ ! -f "$archive" && -z "${MESHOPT_REFERENCE_ARCHIVE:-}" ]]; then
  mkdir -p "$cache"
  download="$(mktemp "$cache/download.XXXXXXXX")"
  trap 'rm -f "$download"' EXIT
  curl -fsSL --retry 3 -o "$download" "https://codeload.github.com/zeux/meshoptimizer/tar.gz/$revision"
  verify "$download"
  mv "$download" "$archive"
fi
verify "$archive"
tar -xzf "$archive" -C "$scratch"
src="$scratch/meshoptimizer-$revision"
"${CXX:-c++}" -std=c++17 -O2 -fPIC -shared -DMESHOPTIMIZER_NO_SIMD -ffp-contract=off \
  -I"$src/src" -I"$src/demo" "$here/ClusterReference.cpp" "$src"/src/*.cpp -o "$scratch/cluster-reference.so"
