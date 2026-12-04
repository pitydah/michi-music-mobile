#!/usr/bin/env bash
# Mega Wave cumulative AUDIO preflight. Safe read-only guard; NEVER modifies the repository.
# Can be extracted from the patch to perform the check before applying it.
set -Eeuo pipefail
if [[ $# -ne 1 ]]; then
  echo 'Usage: bash mega_wave_preflight.sh /path/MEGA_WAVE_AUDIO_CUMULATIVE.patch' >&2
  exit 64
fi
BASE='ac3e5b6e4a17979bb03380e9e7511bf56dc4c315'
PATCH="$(realpath -- "$1")"
[[ -f "$PATCH" ]] || { echo 'BLOCKED: patch missing' >&2; exit 3; }
EXPECTED_SHA="${MEGA_WAVE_EXPECTED_PATCH_SHA256:-}"
[[ "$EXPECTED_SHA" =~ ^[a-f0-9]{64}$ ]] || {
  echo 'BLOCKED: set MEGA_WAVE_EXPECTED_PATCH_SHA256 using the current plan' >&2
  exit 3
}
ACTUAL_SHA="$(sha256sum "$PATCH" | cut -d' ' -f1)"
[[ "$EXPECTED_SHA" == "$ACTUAL_SHA" ]] || {
  echo 'BLOCKED: SHA-256 mismatch' >&2
  exit 3
}
ROOT="$(git rev-parse --show-toplevel)" || exit 3
[[ "$(git -C "$ROOT" rev-parse HEAD)" == "$BASE" ]] || {
  echo 'BLOCKED: wrong base HEAD' >&2
  exit 3
}
[[ -z "$(git -C "$ROOT" status --porcelain)" ]] || {
  echo 'BLOCKED: working tree or index not clean' >&2
  exit 3
}
git -C "$ROOT" apply --index --check "$PATCH"
echo "MEGA_WAVE_AUDIO_PREFLIGHT=PASS BASE=$BASE SHA256=$ACTUAL_SHA"
