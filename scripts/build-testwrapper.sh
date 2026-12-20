#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/build/testwrapper"

rm -rf "$OUT"
mkdir -p "$OUT/classes"

mapfile -t SOURCES < <(find "$ROOT/test/wrapper/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -d "$OUT/classes" "${SOURCES[@]}"

echo "Built $OUT/classes"
