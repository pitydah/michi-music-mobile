#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
source "$ROOT/scripts/wave2_visual_gate_dispatch.sh"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir -p "$TMP/scratch/scripts" "$TMP/report"
# Mock only the gate entry, never claim the instrumented UI matrix passed.
cat > "$TMP/scratch/scripts/verify_mega_wave_r26_visual_avd.sh" <<'MOCK'
#!/usr/bin/env bash
printf '%s' "$OUTPUT_DIR" > "$TEST_TRACE"
exit "${TEST_VISUAL_EXIT:-0}"
MOCK
export TEST_TRACE="$TMP/trace"
passed=0
expect_ok() { "$@" >/dev/null; passed=$((passed+1)); }
expect_fail() { local rc="$1"; shift; local got=0; "$@" >/dev/null 2>&1 || got=$?; [[ "$got" == "$rc" ]]; passed=$((passed+1)); }
expect_ok wave2_validate_visual_mode 1 0
expect_ok wave2_validate_visual_mode 0 0
expect_ok wave2_validate_visual_mode 0 1
expect_fail 3 wave2_validate_visual_mode 1 1
expect_fail 3 wave2_validate_visual_mode 2 1
expect_fail 3 wave2_validate_visual_mode 0 true
expect_ok wave2_run_visual_gate 1 0 0 "$TMP/scratch" "$TMP/report"
[[ ! -e "$TEST_TRACE" ]]
expect_ok wave2_run_visual_gate 0 0 1 "$TMP/scratch" "$TMP/report"
[[ ! -e "$TEST_TRACE" ]]
expect_fail 3 wave2_run_visual_gate 0 1 0 "$TMP/scratch" "$TMP/report"
[[ ! -e "$TEST_TRACE" ]]
expect_fail 3 wave2_run_visual_gate 1 1 1 "$TMP/scratch" "$TMP/report"
[[ ! -e "$TEST_TRACE" ]]
expect_ok wave2_run_visual_gate 0 1 1 "$TMP/scratch" "$TMP/report"
[[ $(cat "$TEST_TRACE") == "$TMP/report/visual" ]]
export TEST_VISUAL_EXIT=2
expect_fail 2 wave2_run_visual_gate 0 1 1 "$TMP/scratch" "$TMP/report"
export TEST_VISUAL_EXIT=1
expect_fail 1 wave2_run_visual_gate 0 1 1 "$TMP/scratch" "$TMP/report"
echo "VISUAL_DISPATCH=$passed/$passed PASS (AVD NOT_RUN)"
