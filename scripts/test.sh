#!/usr/bin/env bash
# Host-side unit tests (no Android device required).
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
SRC="$ROOT_DIR/app/src/com/crtracker/standalone"
OUT="$ROOT_DIR/app/build/test"
JDK="${JAVA_HOME:-/home/motrax/agy/revers/Tools/jdk-21}"
export PATH="$JDK/bin:$PATH"

rm -rf "$OUT"
mkdir -p "$OUT"

javac -encoding UTF-8 -d "$OUT" \
    "$SRC/Crypto.java" \
    "$SRC/PcapStream.java" \
    "$SRC/TcpFrameReassembler.java" \
    "$SRC/HpLabelSnapshot.java" \
    "$SRC/HpLabelLayout.java" \
    "$SRC/ElixirModel.java" \
    "$SRC/ResolutionScale.java" \
    "$ROOT_DIR"/tests/com/crtracker/standalone/*.java

java -Dcr.repo="$ROOT_DIR" -cp "$OUT" com.crtracker.standalone.TestMain
