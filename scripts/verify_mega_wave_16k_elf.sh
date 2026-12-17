#!/usr/bin/env bash
# Offline check: every 64-bit native library in an APK must have 16 KB ELF LOAD alignment.
# Manual tool only (not wired to build gates). No root, device or APK modification.
set -Eeuo pipefail

usage() {
  echo "Usage: $0 /path/to/app.apk" >&2
  exit 64
}

[[ $# -eq 1 ]] || usage
apk=$(realpath -- "$1")
[[ -f "$apk" ]] || { echo "MEGA_WAVE_16K_ELF=FAIL (APK not found: $apk)" >&2; exit 1; }
command -v unzip >/dev/null 2>&1 || { echo "MEGA_WAVE_16K_ELF=FAIL (unzip missing)" >&2; exit 1; }

resolve_readelf() {
  if command -v llvm-readelf >/dev/null 2>&1; then
    command -v llvm-readelf
    return
  fi
  local root candidate
  for root in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}"; do
    [[ -n "$root" ]] || continue
    for candidate in "$root"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf; do
      if [[ -x "$candidate" ]]; then
        printf '%s\n' "$candidate"
        return 0
      fi
    done
  done
  if [[ -f "$(dirname "$0")/../local.properties" ]]; then
    local sdk
    sdk=$(sed -n 's/^sdk\.dir=//p' "$(dirname "$0")/../local.properties" | tail -n 1)
    if [[ -n "$sdk" ]]; then
      for candidate in "$sdk"/ndk/*/toolchains/llvm/prebuilt/*/bin/llvm-readelf; do
        if [[ -x "$candidate" ]]; then
          printf '%s\n' "$candidate"
          return 0
        fi
      done
    fi
  fi
  return 1
}

readelf=$(resolve_readelf) || {
  echo "MEGA_WAVE_16K_ELF=FAIL (llvm-readelf not found in PATH or Android NDK)" >&2
  exit 1
}

tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
entries=$(unzip -Z1 "$apk" | LC_ALL=C grep -E '^lib/(arm64-v8a|x86_64)/[^/]+\.so$' || true)
if [[ -z "$entries" ]]; then
  echo "MEGA_WAVE_16K_ELF=FAIL (no 64-bit native libraries found in $apk)"
  exit 1
fi

failed=0
count=0
while IFS= read -r entry; do
  [[ -n "$entry" ]] || continue
  count=$((count + 1))
  out="$tmp/$(basename "$entry")"
  unzip -p "$apk" "$entry" > "$out"
  loads=$(LC_ALL=C "$readelf" -lW "$out" | awk '$1 == "LOAD" { print $NF }')
  if [[ -z "$loads" ]]; then
    echo "FAIL $entry (no PT_LOAD segments)"
    failed=1
    continue
  fi
  bad=0
  while IFS= read -r align; do
    if [[ ! "$align" =~ ^0x[0-9a-fA-F]+$ ]] || (( align < 0x4000 )); then
      echo "FAIL $entry (PT_LOAD Align=$align < 0x4000)"
      bad=1
      failed=1
    fi
  done <<< "$loads"
  if (( bad == 0 )); then
    echo "PASS $entry (LOAD Align >= 0x4000)"
  fi
done <<< "$entries"

if (( failed == 0 )); then
  echo "MEGA_WAVE_16K_ELF=PASS ($count 64-bit native libraries verified in $(basename "$apk"))"
  exit 0
fi
echo "MEGA_WAVE_16K_ELF=FAIL ($count 64-bit native libraries checked in $(basename "$apk"))"
exit 1
