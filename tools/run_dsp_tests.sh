#!/usr/bin/env bash
# Builds libjamesdsp for the host and runs tools/dsp_host_test.c.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JDSP="$ROOT/app/src/main/cpp/libjamesdsp/Main/libjamesdsp/jni/jamesdsp/jdsp"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
mapfile -t SRCS < <(find "$JDSP" -name '*.c' | sort)
gcc -O2 -std=gnu11 -w -Wno-incompatible-pointer-types -Wno-implicit-int -Wno-implicit-function-declaration \
    -I"$JDSP" "$ROOT/tools/dsp_host_test.c" "${SRCS[@]}" -lm -lpthread -o "$OUT/dsp_host_test"
"$OUT/dsp_host_test" "$ROOT/app/src/main/assets/hrtf_short.flac" "$ROOT/app/src/main/assets/hrtf_long.flac"
