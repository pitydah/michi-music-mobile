#!/usr/bin/env bash
set -Eeuo pipefail
MODE="${1:-tier2_hal}"
DAC_LABEL="${2:-dac_unknown}"
OUT="lab_evidence_${MODE}_${DAC_LABEL}_$(date -u +%Y%m%dT%H%M%SZ)"
mkdir -p "$OUT"
adb shell getprop ro.build.version.sdk > "$OUT/sdk.txt"
adb shell getprop ro.product.manufacturer > "$OUT/oem.txt"
adb shell getprop ro.product.model > "$OUT/model.txt"
adb shell 'for p in /sys/bus/usb/devices/*:*/driver; do [ -L "$p" ] && echo "$p -> $(readlink "$p")"; done' > "$OUT/usb_drivers.txt" || true
adb shell "cat /proc/asound/cards" > "$OUT/asound_cards.txt" || true
adb shell 'for s in /proc/asound/card*/stream0; do [ -r "$s" ] && echo "=== $s ===" && cat "$s"; done' > "$OUT/asound_stream0.txt" || true
adb shell "dumpsys media.audio_flinger" > "$OUT/dumpsys_audio_flinger.txt"
grep -E "Output devices:|Sample rate:|HAL frame count:|BIT_PERFECT|DIRECT|Resampler|Effect chain|-32502" "$OUT/dumpsys_audio_flinger.txt" > "$OUT/highlights.txt" || true
echo "Evidencia guardada en: $OUT/"
