#!/usr/bin/env bash
# R12: native USBFS ring with deterministic fake ioctl driver; no DAC or Android assertion.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
TEMP="$(mktemp -d)"
trap 'rm -rf "$TEMP"' EXIT
command -v clang++ >/dev/null || { echo 'MEGA_WAVE_USBFS_NATIVE=BLOCKED_NO_CLANG'; exit 3; }
for MODE in linux compat; do
  FLAGS=()
  if [[ "$MODE" == compat ]]; then FLAGS+=(-DWAVE2_FORCE_USBFS_UAPI); fi
  clang++ -std=c++17 -Wall -Wextra -Werror "${FLAGS[@]}" \
    -I"$ROOT/player/src/main/cpp" \
    "$ROOT/player/src/main/cpp/wave2_usbfs_ring.cpp" \
    "$ROOT/scripts/mega-wave-usbfs-native/test_usbfs_ring.cpp" \
    -o "$TEMP/test_$MODE"
  "$TEMP/test_$MODE"
  "$TEMP/test_$MODE" alt0-failure
  "$TEMP/test_$MODE" clean-detach
  "$TEMP/test_$MODE" multi
  "$TEMP/test_$MODE" host-paced
  "$TEMP/test_$MODE" implicit
  "$TEMP/test_$MODE" lifecycle
  "$TEMP/test_$MODE" sealed-feedback
  "$TEMP/test_$MODE" terminal
  "$TEMP/test_$MODE" packet-ledger
done
clang++ -std=c++17 -Wall -Wextra -Werror -fsanitize=address,undefined -fno-omit-frame-pointer \
    -I"$ROOT/player/src/main/cpp" "$ROOT/player/src/main/cpp/wave2_usbfs_ring.cpp" \
    "$ROOT/scripts/mega-wave-usbfs-native/test_usbfs_ring.cpp" -o "$TEMP/test_sanitized"
"$TEMP/test_sanitized" multi
"$TEMP/test_sanitized" host-paced
"$TEMP/test_sanitized" implicit
"$TEMP/test_sanitized" lifecycle
"$TEMP/test_sanitized" sealed-feedback
# Poison case intentionally pins kernel-owned buffers until process exit.
ASAN_OPTIONS=detect_leaks=0 "$TEMP/test_sanitized" terminal
"$TEMP/test_sanitized" packet-ledger
clang++ -std=c++17 -Wall -Wextra -Werror -pthread -fsanitize=address,undefined -fno-omit-frame-pointer \
  -I"$ROOT/player/src/main/cpp" "$ROOT/scripts/mega-wave-usbfs-native/test_usbfs_handle_slot.cpp" -o "$TEMP/test_handles"
"$TEMP/test_handles"
if [[ -f /usr/lib/jvm/default-java/include/jni.h ]]; then
  clang++ -std=c++17 -Wall -Wextra -Werror \
    -I/usr/lib/jvm/default-java/include -I/usr/lib/jvm/default-java/include/linux \
    -I"$ROOT/player/src/main/cpp" -c \
    "$ROOT/player/src/main/cpp/wave2_usbfs_jni.cpp" -o "$TEMP/jni.o"
  echo 'MEGA_WAVE_USBFS_JNI_ABI_HOST_COMPILE=PASS'
else
  echo 'MEGA_WAVE_USBFS_JNI_ABI_HOST_COMPILE=NOT_RUN_NO_JDK_HEADERS'
fi
