#!/usr/bin/env bash
# Builds libjamesdsp for the host and runs tools/dsp_host_test.c and tools/fx_host_test.c.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JDSP="$ROOT/app/src/main/cpp/libjamesdsp/Main/libjamesdsp/jni/jamesdsp/jdsp"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
mapfile -t SRCS < <(find "$JDSP" -name '*.c' | sort)
gcc -O2 -std=gnu11 -w -Wno-incompatible-pointer-types -Wno-implicit-int -Wno-implicit-function-declaration \
    -I"$JDSP" "$ROOT/tools/dsp_host_test.c" "${SRCS[@]}" -lm -lpthread -o "$OUT/dsp_host_test"
"$OUT/dsp_host_test" "$ROOT/app/src/main/assets/hrtf_short.flac" "$ROOT/app/src/main/assets/hrtf_long.flac"
gcc -O2 -std=gnu11 -w -Wno-incompatible-pointer-types -Wno-implicit-int -Wno-implicit-function-declaration \
    -I"$JDSP" "$ROOT/tools/fx_host_test.c" "${SRCS[@]}" -lm -lpthread -o "$OUT/fx_host_test"
# every bundled script the app shows (the hidden developer examples are not run)
mapfile -t EEL < <(sed -n 's/^ *show("\([^"]*\)".*/\1.eel/p' "$ROOT/app/src/main/java/app/spaceeq/core/Eel.kt")
"$OUT/fx_host_test" "$ROOT/app/src/main/assets/DDC" "$ROOT/app/src/main/assets/Liveprog" "${EEL[@]}"
