#!/bin/sh
# Build the GitHub Maven bundle with Java 25, Maven and Python 3.
set -eu
cd "$(dirname "$0")/.."
out=${1:-target/release}
export TZ=UTC LC_ALL=C
mvn -B -ntp -pl :meshforge-parent,:meshforge,:meshforge-loader,:meshforge-mgi,:meshforge-runtime \
    -DskipTests -Dnotimestamp=true clean package
python3 scripts/package-release.py "$out"
