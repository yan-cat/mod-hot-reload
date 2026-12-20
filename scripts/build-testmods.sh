#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
CLASSES="$ROOT/cache/mindustry-classes"
OUT="$ROOT/build/testmods"

rm -rf "$OUT"
mkdir -p "$OUT/testmod/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testmod/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testmod/classes" "${SOURCES[@]}"
cp "$ROOT/test/testmod/mod.hjson" "$OUT/testmod/classes/"
(cd "$OUT/testmod/classes" && jar cf "$OUT/hotreload-testmod.jar" .)

echo "Built $OUT/hotreload-testmod.jar"

rm -rf "$OUT/testtoggle"
mkdir -p "$OUT/testtoggle/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testtoggle/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testtoggle/classes" "${SOURCES[@]}"
cp "$ROOT/test/testtoggle/mod.hjson" "$OUT/testtoggle/classes/"
(cd "$OUT/testtoggle/classes" && jar cf "$OUT/hotreload-testtoggle.jar" .)

echo "Built $OUT/hotreload-testtoggle.jar"

rm -rf "$OUT/testbutton"
mkdir -p "$OUT/testbutton/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testbutton/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testbutton/classes" "${SOURCES[@]}"
cp "$ROOT/test/testbutton/mod.hjson" "$OUT/testbutton/classes/"
(cd "$OUT/testbutton/classes" && jar cf "$OUT/hotreload-testbutton.jar" .)

echo "Built $OUT/hotreload-testbutton.jar"

rm -rf "$OUT/testdialog"
mkdir -p "$OUT/testdialog/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testdialog/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testdialog/classes" "${SOURCES[@]}"
cp "$ROOT/test/testdialog/mod.hjson" "$OUT/testdialog/classes/"
(cd "$OUT/testdialog/classes" && jar cf "$OUT/hotreload-testdialog.jar" .)

echo "Built $OUT/hotreload-testdialog.jar"

rm -rf "$OUT/testinput"
mkdir -p "$OUT/testinput/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testinput/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testinput/classes" "${SOURCES[@]}"
cp "$ROOT/test/testinput/mod.hjson" "$OUT/testinput/classes/"
(cd "$OUT/testinput/classes" && jar cf "$OUT/hotreload-testinput.jar" .)

echo "Built $OUT/hotreload-testinput.jar"

rm -rf "$OUT/teststale"
mkdir -p "$OUT/teststale/classes"

mapfile -t SOURCES < <(find "$ROOT/test/teststale/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/teststale/classes" "${SOURCES[@]}"
cp "$ROOT/test/teststale/mod.hjson" "$OUT/teststale/classes/"
(cd "$OUT/teststale/classes" && jar cf "$OUT/hotreload-teststale.jar" .)

echo "Built $OUT/hotreload-teststale.jar"

rm -rf "$OUT/testbatch"
mkdir -p "$OUT/testbatch/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testbatch/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testbatch/classes" "${SOURCES[@]}"
cp "$ROOT/test/testbatch/mod.hjson" "$OUT/testbatch/classes/"
(cd "$OUT/testbatch/classes" && jar cf "$OUT/hotreload-testbatch.jar" .)

echo "Built $OUT/hotreload-testbatch.jar"

rm -rf "$OUT/testjs"
mkdir -p "$OUT/testjs/classes/scripts"
cp "$ROOT/test/testjs/mod.hjson" "$OUT/testjs/classes/"
cp "$ROOT/test/testjs/scripts/main.js" "$OUT/testjs/classes/scripts/"
(cd "$OUT/testjs/classes" && jar cf "$OUT/hotreload-testjs.jar" .)

echo "Built $OUT/hotreload-testjs.jar"

rm -rf "$OUT/testgame"
mkdir -p "$OUT/testgame/classes"

mapfile -t SOURCES < <(find "$ROOT/test/testgame/src" -name '*.java' | sort)
javac --release 8 -encoding UTF-8 -cp "$CLASSES" -d "$OUT/testgame/classes" "${SOURCES[@]}"
cp "$ROOT/test/testgame/mod.hjson" "$OUT/testgame/classes/"
(cd "$OUT/testgame/classes" && jar cf "$OUT/hotreload-testgame.jar" .)

echo "Built $OUT/hotreload-testgame.jar"
