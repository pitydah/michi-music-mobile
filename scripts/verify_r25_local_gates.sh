#!/usr/bin/env bash
# R27.12 adaptation of Gemini B5: does not change tracked files or scope.
set -Eeuo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
cd "$ROOT"
BASE=ac3e5b6e4a17979bb03380e9e7511bf56dc4c315
[[ $(git rev-parse HEAD) == "$BASE" ]] || { echo 'NOT_RUN: wrong checkout base'; exit 2; }
PATCH=${1:?Provide the full cumulative Mega Patch path}
OUT=${2:?Provide a new output directory outside the checkout}
PATCH=$(realpath "$PATCH")
OUT=$(realpath -m "$OUT")
[[ "$OUT" != "$ROOT" && "$OUT" != "$ROOT/"* && ! -e "$OUT" ]] || { echo 'NOT_RUN: output must be new and outside checkout'; exit 2; }
[[ -x ./gradlew ]] || { echo 'NOT_RUN: Gradle wrapper missing'; exit 2; }
mkdir -p "$OUT"
# Reverse check is a necessary precondition, not proof that all baseline files are clean.
git apply --reverse --check "$PATCH"
python3 scripts/verify_mega_wave_audio_scope.py "$PATCH"
python3 scripts/verify_wave2_pcm_corpus.py --selftest
(cd scripts && python3 -m unittest test_wave2_fdroid_inventory test_wave2_apk test_wave2_cyclonedx_schema test_wave2_apk_extended)
python3 scripts/generate_wave2_codec_corpus.py --out "$OUT/codecs"
python3 scripts/audit_fdroid_sbom_licenses.py
./gradlew --no-daemon :core:testDebugUnitTest :data:testDebugUnitTest :michi-link-client:testDebugUnitTest \
 :player:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest :app:assembleNormalDebug :app:assembleFdroidDebug :app:lintNormalDebug :app:lintFdroidDebug 2>&1 | tee "$OUT/gradle.log"
./gradlew --no-daemon -I scripts/wave2_fdroid_resolved_inventory.init.gradle \
 -Dwave2.inventory.output="$OUT/fdroid_inventory.json" :app:wave2FdroidResolvedInventory 2>&1 | tee "$OUT/fdroid_inventory.log"
REVIEW=${SIGNAL_TRUTH_FDROID_LICENSE_REVIEW:-}
if [[ -z "$REVIEW" || ! -f "$REVIEW" ]]; then
  python3 scripts/verify_wave2_fdroid_inventory.py "$OUT/fdroid_inventory.json" "$OUT/fdroid_review_draft.json" --draft-review
  printf '%s\n' 'NOT_RUN: resolved inventory produced; human license review missing; distribution gate remains closed' | tee "$OUT/result.txt"
  exit 2
fi
python3 scripts/verify_wave2_fdroid_inventory.py "$OUT/fdroid_inventory.json" "$REVIEW" --cyclonedx "$OUT/fdroid_sbom.cdx.json" --schema-dir "${WAVE2_CDX_SCHEMA_DIR:?local schema bundle required}" --schema-lock "${WAVE2_CDX_SCHEMA_LOCK:?independent schema lock required}" | tee "$OUT/fdroid_license_review.log"
printf '%s\n' 'PASS: requested host/Gradle gates and resolved external license ledger; APK packaging and hardware E2E NOT_RUN' | tee "$OUT/result.txt"
