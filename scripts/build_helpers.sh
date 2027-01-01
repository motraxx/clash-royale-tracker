#!/usr/bin/env bash
# Cross-compiles the static helper binaries for every supported Android ABI.
# Requires Zig 0.13+ (set ZIG=/path/to/zig or put zig in PATH).
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
NATIVE="$ROOT_DIR/native"
OUT_ROOT="$ROOT_DIR/app/assets/helpers"

if [ -z "${ZIG:-}" ]; then
    if command -v zig >/dev/null 2>&1; then
        ZIG="$(command -v zig)"
    elif [ -x /home/motrax/agy/revers/Tools/zig-linux-x86_64-0.13.0/zig ]; then
        ZIG=/home/motrax/agy/revers/Tools/zig-linux-x86_64-0.13.0/zig
    fi
fi
if [ -z "${ZIG:-}" ] || [ ! -x "$ZIG" ]; then
    echo "error: Zig not found. Set ZIG=/path/to/zig or install zig 0.13+." >&2
    exit 1
fi

TARGETS=(
    "arm64-v8a:aarch64-linux-musl"
    "armeabi-v7a:arm-linux-musleabihf"
    "x86_64:x86_64-linux-musl"
    "x86:x86-linux-musl"
)
HELPERS=(crpeek crunits crcapture)

for spec in "${TARGETS[@]}"; do
    abi="${spec%%:*}"
    target="${spec#*:}"
    outdir="$OUT_ROOT/$abi"
    mkdir -p "$outdir"
    for name in "${HELPERS[@]}"; do
        "$ZIG" cc -target "$target" -static -O2 -s -Wno-deprecated-non-prototype \
            "$NATIVE/$name.c" -o "$outdir/$name"
        chmod 755 "$outdir/$name"
    done
    echo "[build_helpers] $abi ($target): $(ls -lh "$outdir" | awk 'NR>1 {printf "%s %s  ", $9, $5}')"
done
