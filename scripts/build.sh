#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="$ROOT/cache/mindustry-classes"
OUT="$ROOT/build/classes"
JAR="$ROOT/build/mod-hot-reload.jar"
DEPJAR="$ROOT/lib/dependencies-160.7.jar"

mkdir -p "$ROOT/lib" "$ROOT/cache" "$ROOT/build"

if [ ! -d "$CLASSES/mindustry" ]; then
    if [ ! -f "$DEPJAR" ]; then
        curl -sSL -o "$DEPJAR" \
            https://github.com/Anuken/Mindustry/releases/download/v160.7/dependencies.jar
    fi
    mkdir -p "$CLASSES"
    unzip -n -q "$DEPJAR" '*.class' -d "$CLASSES"
fi

rm -rf "$OUT"
mkdir -p "$OUT"
rm -f "$JAR"

mapfile -t SOURCES < <(find "$ROOT/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT" "${SOURCES[@]}"

cp "$ROOT/mod.hjson" "$OUT/"
cp -r "$ROOT/bundles" "$OUT/"
if [ -f "$ROOT/icon.png" ]; then
    cp "$ROOT/icon.png" "$OUT/"
fi

(cd "$OUT" && jar cf "$JAR" .)
echo "Built $JAR"
