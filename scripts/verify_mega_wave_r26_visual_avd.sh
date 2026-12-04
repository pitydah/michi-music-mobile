#!/usr/bin/env bash
# KILLCRITIC capture matrix for the ACTUAL Michi Signal Truth Dialog.
# To be executed only with an Android checkout, SDK, AVD and test APK available.
# No claim of physical hardware certification. Does not touch GitHub.
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v adb >/dev/null || { echo 'ANDROID_VISUAL_MATRIX=NOT_RUN: adb unavailable'; exit 2; }
[[ -x "$ROOT/gradlew" ]] || { echo 'ANDROID_VISUAL_MATRIX=NOT_RUN: real Android checkout required'; exit 2; }
mapfile -t DEVICES < <(adb devices | awk '/\tdevice$/{print $1}')
if [[ -z "${ANDROID_SERIAL:-}" && "${#DEVICES[@]}" != 1 ]]; then
  echo 'ANDROID_VISUAL_MATRIX=NOT_RUN: select exactly one device with ANDROID_SERIAL'; exit 2
fi
SERIAL="${ANDROID_SERIAL:-${DEVICES[0]:-}}"
[[ -n "$SERIAL" ]] || { echo 'ANDROID_VISUAL_MATRIX=NOT_RUN: no AVD/device'; exit 2; }
[[ "$SERIAL" == emulator-* || "${ALLOW_PHYSICAL_DEVICE:-0}" == 1 ]] || { echo 'Explicit ALLOW_PHYSICAL_DEVICE=1 required'; exit 2; }
ADB=(adb -s "$SERIAL")
"${ADB[@]}" get-state | grep -qx device || { echo 'Device not ready'; exit 2; }
DENSITY="$("${ADB[@]}" shell wm density | tr -d '\r' | awk '/Physical density:|Override density:/{d=$3} END{print d}')"
[[ "$DENSITY" =~ ^[0-9]+$ ]] || { echo "No numeric AVD density: $DENSITY"; exit 2; }
SIZE="$("${ADB[@]}" shell wm size | tr -d '\r' | awk '/Physical size:/{print $3;exit}')"
[[ "$SIZE" =~ ^[0-9]+x[0-9]+$ ]] || { echo "No physical size: $SIZE"; exit 2; }
OVERRIDE_SIZE="$("${ADB[@]}" shell wm size | tr -d '\r' | awk '/Override size:/{print $3;exit}')"
[[ -z "$OVERRIDE_SIZE" || "$OVERRIDE_SIZE" =~ ^[0-9]+x[0-9]+$ ]] || exit 2
HEIGHT="${OVERRIDE_SIZE:-$SIZE}"; HEIGHT="${HEIGHT#*x}"
SCALE="$("${ADB[@]}" shell settings get system font_scale | tr -d '\r')"
restore() {
  local failed=0
  if [[ -n "$OVERRIDE_SIZE" ]]; then "${ADB[@]}" shell wm size "$OVERRIDE_SIZE" || failed=1
  else "${ADB[@]}" shell wm size reset || failed=1; fi
  if [[ "$SCALE" == null || -z "$SCALE" ]]; then "${ADB[@]}" shell settings delete system font_scale || failed=1
  else "${ADB[@]}" shell settings put system font_scale "$SCALE" || failed=1; fi
  if (( failed )); then echo 'WARNING: restore display settings manually' >&2; return 1; fi
}
trap 'rc=$?; restore || rc=1; exit "$rc"' EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
cd "$ROOT"
./gradlew :app:assembleNormalDebug :app:assembleNormalDebugAndroidTest
"${ADB[@]}" install -r -t app/build/outputs/apk/normal/debug/app-normal-debug.apk
"${ADB[@]}" install -r -t app/build/outputs/apk/androidTest/normal/debug/app-normal-debug-androidTest.apk
RUN_ID="$(date +%s)_$$"
OUT="${OUTPUT_DIR:-$ROOT/build/r26-signal-truth-matrix}/$RUN_ID"
mkdir -p "$OUT"
for dp in 320 330 360 393 480; do
  px=$(( (dp * DENSITY + 80) / 160 ))
  "${ADB[@]}" shell wm size "${px}x${HEIGHT}"
  for scale in 1.0 1.5 2.0; do
    "${ADB[@]}" shell settings put system font_scale "$scale"
    out="$OUT/matrix_${dp}dp_${scale}x.txt"
    "${ADB[@]}" shell am instrument -w \
      -e matrix_width_dp "$dp" -e matrix_font_scale "$scale" -e matrix_run_id "$RUN_ID" \
      -e class org.michimusic.mobile.ui.components.SignalTruthR26VisualMatrixTest \
      org.michimusic.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$out"
    grep -q 'OK (2 tests)' "$out" || { echo "ANDROID_VISUAL_MATRIX=FAIL: ${dp}dp ${scale}x"; exit 1; }
  done
done
PACKAGE="${APP_PACKAGE:-org.michimusic.mobile.debug}"
"${ADB[@]}" pull "/sdcard/Android/data/$PACKAGE/files/signal_truth_r26_matrix/$RUN_ID" "$OUT/screenshots"
for dp in 320 330 360 393 480; do
  for scale in 1.0 1.5 2.0; do
    for name in empty system_font; do
      [[ -s "$OUT/screenshots/signal_truth_${name}_${dp}dp_${scale}x.png" ]] || { echo "ANDROID_VISUAL_MATRIX=FAIL: missing capture $name/$dp/$scale"; exit 1; }
    done
  done
done
printf '%s\n' 'ANDROID_VISUAL_MATRIX=15/15 configurations; 30 nonempty captures retrieved (manual review still required)'
echo 'Manual review pending: screenshot contrast, TalkBack focus traversal, AVD and real device jank.'
