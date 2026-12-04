#!/usr/bin/env bash
# Source only. No ADB or device mutation unless explicitly enabled after full Android gates.
wave2_validate_visual_mode() {
  case "$1:$2" in
    0:0|0:1|1:0) return 0 ;;
    1:1) echo 'ANDROID_VISUAL_MATRIX=BLOCKED: visual gate requires full Android mode' >&2; return 3 ;;
    *) echo 'ANDROID_VISUAL_MATRIX=BLOCKED: mode flags must be 0 or 1' >&2; return 3 ;;
  esac
}
wave2_run_visual_gate() {
  local drive_only="$1" visual="$2" android_pass="$3" scratch="$4" report="$5"
  wave2_validate_visual_mode "$drive_only" "$visual" || return $?
  if [[ "$visual" == 0 ]]; then
    echo 'ANDROID_VISUAL_MATRIX=NOT_RUN (set SIGNAL_TRUTH_VERIFY_VISUAL=1)'
    return 0
  fi
  if [[ "$android_pass" != 1 ]]; then
    echo 'ANDROID_VISUAL_MATRIX=BLOCKED: Android code gates have not passed' >&2
    return 3
  fi
  OUTPUT_DIR="$report/visual" bash "$scratch/scripts/verify_mega_wave_r26_visual_avd.sh"
}
