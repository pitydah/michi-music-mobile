#!/usr/bin/env bash
# Mega Wave R17: Drive-only offline verification for one master-relative cumulative patch. (Legacy filename retained.)
# Never commits, merges, pushes, checks out the user's branch, or modifies GitHub.
set -Eeuo pipefail
usage() {
  echo "Uso: $0 /ruta/MEGA_WAVE_R17.patch [sha-target] [directorio-informes]" >&2
  exit 64
}
[[ $# -ge 1 && $# -le 3 ]] || usage
for tool in git java sha256sum realpath mktemp tee python3; do
  command -v "$tool" >/dev/null || { echo "BLOCKED: falta $tool" >&2; exit 3; }
done
PATCH=$(realpath -- "$1")
[[ -f "$PATCH" ]] || { echo "BLOCKED: parche no encontrado: $PATCH" >&2; exit 3; }
# The patch cannot contain its own SHA (self-referential). The canonical SHA
# belongs to the external Drive plan. Require an explicit out-of-band pin.
EXPECTED_SHA="${MEGA_WAVE_EXPECTED_PATCH_SHA256:-}"
if [[ ! "$EXPECTED_SHA" =~ ^[0-9a-f]{64}$ ]]; then
  echo 'BLOCKED: export MEGA_WAVE_EXPECTED_PATCH_SHA256=<sha256 del Super Plan R17>' >&2
  exit 3
fi
ACTUAL_SHA=$(sha256sum "$PATCH" | cut -d' ' -f1)
if [[ "$ACTUAL_SHA" != "$EXPECTED_SHA" ]]; then
  echo "BLOCKED: patch hash incorrecto: esperado=$EXPECTED_SHA real=$ACTUAL_SHA" >&2
  exit 3
fi
BASE='ac3e5b6e4a17979bb03380e9e7511bf56dc4c315'
TARGET="${2:-$BASE}"
[[ "$TARGET" == "$BASE" ]] || { echo 'BLOCKED: target differs from canonical base; prepare an explicit rebase separately' >&2; exit 3; }
REPO=$(git rev-parse --show-toplevel) || { echo 'BLOCKED: no es un repositorio Git' >&2; exit 3; }
git -C "$REPO" cat-file -e "${TARGET}^{commit}" || {
  echo "BLOCKED: commit objetivo $TARGET ausente del checkout local" >&2; exit 3;
}
REPORT_DIR="${3:-$REPO/build/verification/mega-wave-r17}"
mkdir -p "$REPORT_DIR"
REPORT_DIR=$(realpath -- "$REPORT_DIR")
STAMP=$(date -u +%Y%m%dT%H%M%SZ)
LOG="$REPORT_DIR/mega-r17-${STAMP}.log"
SCRATCH=$(mktemp -d)
rmdir "$SCRATCH"
ADDED=0
cleanup() {
  if [[ "$ADDED" -eq 1 ]]; then git -C "$REPO" worktree remove --force "$SCRATCH" >/dev/null 2>&1 || true; fi
  [[ ! -e "$SCRATCH" ]] || rm -rf -- "$SCRATCH"
}
trap cleanup EXIT
# Process substitution keeps ADDED in the main shell; a pipeline would fork the
# worktree owner and leave .git/worktrees entries after an early SDK failure.
exec > >(tee "$LOG") 2>&1
echo "Reporte: $LOG"
  echo "TARGET_BASE=$TARGET"
  echo "PATCH_SHA256=$ACTUAL_SHA"
  echo "HASH_PIN=PASS"
  echo "UTC=$STAMP"
  echo 'GITHUB_MUTATION=FORBIDDEN'
  git -C "$REPO" worktree add --detach "$SCRATCH" "$TARGET"
  ADDED=1
  # A master-relative patch must not require --unidiff-zero, --reject, --3way or fuzzy edits.
  git -C "$SCRATCH" apply --index --check "$PATCH"
  git -C "$SCRATCH" apply --index "$PATCH"
  git -C "$SCRATCH" diff --cached --check
  echo 'PATCH_APPLY=PASS'
  cd "$SCRATCH"
  source scripts/wave2_visual_gate_dispatch.sh
  wave2_validate_visual_mode "${SIGNAL_TRUTH_VERIFY_DRIVE_ONLY:-1}" "${SIGNAL_TRUTH_VERIFY_VISUAL:-0}"
  (cd scripts && python3 -m unittest test_wave2_fdroid_inventory test_wave2_apk test_wave2_cyclonedx_schema test_wave2_apk_extended test_wave2_drive_only test_wave2_lossless_provision test_wave2_usb_playout_bridge)
  echo "QA_HOST_FIXTURES=PASS (synthetic only)"
  OFFLINE_EXECUTED=0
  if command -v kotlinc >/dev/null && command -v kotlin >/dev/null; then
    bash scripts/verify_signal_truth_route_jvm_shape.sh
    bash scripts/verify_signal_truth_evidence_jvm.sh
    bash scripts/verify_signal_truth_runtime_jvm.sh
    bash scripts/verify_signal_truth_queue_jvm.sh
    bash scripts/verify_signal_truth_transport_jvm.sh
    bash scripts/verify_signal_truth_kotlin_psi.sh
    python3 scripts/verify_signal_truth_wiring_static.py
    bash scripts/verify_mega_wave_contracts.sh
    bash scripts/verify_mega_wave_decoder_corpus_jvm.sh
    bash scripts/verify_mega_wave_public_wireless_jvm.sh
    bash scripts/verify_mega_wave_opra_catalog_jvm.sh
    bash scripts/verify_mega_wave_visual_dispatch.sh
    bash scripts/verify_mega_wave_r2718_crossfeed_jvm.sh
    bash scripts/verify_mega_wave_intent_epoch_jvm.sh
    bash scripts/verify_mega_wave_usb_recovery_jvm.sh
    bash scripts/verify_mega_wave_usb_exclusive_jvm.sh
    bash scripts/mega_wave_r2716_hal/run.sh
    bash scripts/mega_wave_r2724_renderer/run.sh
    bash scripts/mega_wave_r2722_mixer/run.sh
    python3 scripts/verify_mega_wave_r11_contracts.py
    bash scripts/verify_mega_wave_usbfs_native.sh
    bash scripts/verify_mega_wave_usbfs_port_jvm.sh
    python3 scripts/verify_mega_wave_r12_contracts.py
    bash scripts/verify_mega_wave_usb_feedback_jvm.sh
    python3 scripts/verify_mega_wave_r13_contracts.py
    bash scripts/verify_mega_wave_usb_audio_output_jvm.sh
    bash scripts/verify_mega_wave_usb_backpressure_jvm.sh
    bash scripts/verify_mega_wave_usb_media3_output_jvm.sh
    python3 scripts/verify_mega_wave_r14_contracts.py
    bash scripts/verify_mega_wave_usb_output_provider_jvm.sh
    bash scripts/verify_mega_wave_usb_recovery_identity_jvm.sh
    bash scripts/verify_mega_wave_pcm_src_jvm.sh
    bash scripts/verify_mega_wave_pcm_src_media3_jvm.sh
    python3 scripts/verify_mega_wave_r15_contracts.py
    bash scripts/mega-wave-lossless-jvm/run.sh
    bash scripts/verify_mega_wave_gapless_pcm_jvm.sh
    bash scripts/mega_wave_r2747_precision/run.sh
    bash scripts/mega_wave_r2748_tier2_ui/run.sh
    bash scripts/verify_mega_wave_usb_resume_commit_jvm.sh
    python3 scripts/verify_mega_wave_r16_contracts.py
    bash scripts/verify_mega_wave_r17_safety_jvm.sh
    bash scripts/verify_mega_wave_r17_clock_jvm.sh
    python3 scripts/verify_mega_wave_r17_contracts.py
    bash scripts/verify_mega_wave_cue_jvm.sh
    bash scripts/verify_mega_wave_cue_session_jvm.sh
    bash scripts/verify_mega_wave_cue_import_jvm.sh
    bash scripts/verify_mega_wave_dsp_stage_graph_jvm.sh
    bash scripts/verify_mega_wave_cue_persistence_jvm.sh
    bash scripts/verify_mega_wave_cue_atomic_jvm.sh
    bash scripts/verify_mega_wave_cue_commit_jvm.sh
    bash scripts/verify_mega_wave_cue_owned_queue_jvm.sh
    python3 scripts/verify_mega_wave_r10_contracts.py
    python3 scripts/verify_mega_wave_r9_contracts.py
    python3 scripts/verify_mega_wave_integration.py
    OFFLINE_EXECUTED=1
  else
    echo 'ROUTE_JVM_SHAPE=SKIPPED: kotlinc/kotlin unavailable (not a PASS)'
    echo 'EVIDENCE_JVM_SHAPE=SKIPPED: kotlinc/kotlin unavailable (not a PASS)'
  fi
  # Drive-only is a complete offline engineering gate, not a fake Android pass.
  # Android test/build prerequisites are deliberately outside this work scope.
  if [[ "${SIGNAL_TRUTH_VERIFY_DRIVE_ONLY:-1}" == "1" ]]; then
    [[ "$OFFLINE_EXECUTED" == 1 ]] || {
      echo 'DRIVE_ONLY_GATES=BLOCKED: offline JVM tests not executed' >&2
      exit 3
    }
    echo 'DRIVE_ONLY_GATES=PASS'
    echo 'ANDROID_CODE_GATES=NOT_RUN_EXCLUDED'
    wave2_run_visual_gate 1 "${SIGNAL_TRUTH_VERIFY_VISUAL:-0}" 0 "$SCRATCH" "$REPORT_DIR"
    exit 0
  fi
  if [[ ! -f ./settings.gradle.kts || ! -f ./app/build.gradle.kts || ! -f ./player/build.gradle.kts ]]; then
    echo "ANDROID_CODE_GATES=BLOCKED: checkout Android integral ausente"
    exit 3
  fi
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -z "$SDK" || ! -f "$SDK/platforms/android-36/android.jar" ]]; then
    echo 'ANDROID_CODE_GATES=BLOCKED: Android SDK 36 ausente'
    exit 3
  fi
  [[ -x ./gradlew ]] || { echo 'ANDROID_CODE_GATES=BLOCKED: gradlew ausente o no ejecutable'; exit 3; }
  # Real kotlinx.serialization JSON and v1 evidence policy; these are NOT covered
  # by offline annotation stubs. Keep Android state NOT_RUN until this exits 0.
  ./gradlew --no-daemon --stacktrace :core:testDebugUnitTest \
    --tests org.michimusic.core.models.SignalTruthEvidenceTest \
    --tests org.michimusic.core.models.SignalTruthEvidenceSerializationTest \
    --tests org.michimusic.core.models.SignalTruthRuntimeEvidenceGateTest
  echo 'EVIDENCE_V1_ANDROID_GRADLE=PASS'
  # Fail fast on the real Robolectric/MockK route test; a fake JVM pass is not enough.
  ./gradlew --no-daemon --stacktrace :player:testDebugUnitTest \
    --tests org.michimusic.player.SignalTruthRouteObserverLifecycleTest \
    --tests org.michimusic.player.SignalTruthRuntimeWiringTest \
    --tests org.michimusic.player.SignalTruthPcmTapHeartbeatTest
  echo 'ROUTE_ROBOLECTRIC_GRADLE=PASS'
  # The offline stub runner also executes these exact test methods. The native
  # Gradle run below is required to validate the Android/Media3 integration gate.
  ./gradlew --no-daemon --stacktrace :player:testDebugUnitTest \
    --tests org.michimusic.player.UsbHotplugRendererRecoveryTest \
    --tests org.michimusic.player.wave2.Wave2CueProgramTest \
    --tests org.michimusic.player.wave2.Wave2CueSessionReceiptTest \
    --tests org.michimusic.player.Wave2CueSessionFactoryTest
  echo 'USB_RECOVERY_ANDROID_GRADLE=PASS (policy tests; physical route still NOT_RUN)'
  ./gradlew --no-daemon --stacktrace \
    :core:testDebugUnitTest :player:testDebugUnitTest \
    :michi-link-client:testDebugUnitTest \
    :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest \
    :core:lintDebug :player:lintDebug :michi-link-client:lintDebug \
    :app:lintNormalDebug :app:lintFdroidDebug \
    :app:assembleNormalDebug :app:assembleFdroidDebug
  echo 'ANDROID_CODE_GATES=PASS'
  case "${SIGNAL_TRUTH_VERIFY_FDROID_LICENSE:-0}" in
    0) echo 'FDROID_RESOLVED_LICENSE_GATE=NOT_RUN' ;;
    1)
      inventory=$(mktemp -d "$REPORT_DIR/fdroid-resolved.XXXXXXXX")
      ./gradlew --no-daemon -I scripts/wave2_fdroid_resolved_inventory.init.gradle \
        -Dwave2.inventory.output="$inventory/inventory.json" :app:wave2FdroidResolvedInventory
      review=${SIGNAL_TRUTH_FDROID_LICENSE_REVIEW:-}
      if [[ -z "$review" || ! -f "$review" ]]; then
        python3 scripts/verify_wave2_fdroid_inventory.py "$inventory/inventory.json" "$inventory/review_draft.json" --draft-review
        echo 'FDROID_RESOLVED_LICENSE_GATE=BLOCKED: human review missing'; exit 3
      fi
      python3 scripts/verify_wave2_fdroid_inventory.py "$inventory/inventory.json" "$review" --cyclonedx "$inventory/sbom.cdx.json" --schema-dir "${WAVE2_CDX_SCHEMA_DIR:?local schema bundle required}" --schema-lock "${WAVE2_CDX_SCHEMA_LOCK:?independent schema lock required}" | tee "$inventory/review.log"
      echo 'FDROID_RESOLVED_LICENSE_GATE=PASS (resolved external artifacts only; APK audit NOT_RUN)'
      ;;
    *) echo 'FDROID_RESOLVED_LICENSE_GATE=BLOCKED: invalid opt-in'; exit 3 ;;
  esac
  case "${SIGNAL_TRUTH_VERIFY_APK:-0}" in
    0) echo 'APK_PACKAGING_GATE=NOT_RUN' ;;
    1)
      # Only APKs produced by this fresh worktree build, not stale external files.
      shopt -s nullglob
      normal=(app/build/outputs/apk/normal/debug/*.apk)
      fdroid=(app/build/outputs/apk/fdroid/debug/*.apk)
      [[ ${#normal[@]} == 1 && ${#fdroid[@]} == 1 ]] || { echo 'APK_PACKAGING_GATE=BLOCKED: expected exactly one APK per variant'; exit 3; }
      apk_report=$(mktemp -d "$REPORT_DIR/apk-receipt.XXXXXXXX")
      python3 scripts/verify_wave2_apk.py --require-v2 --normal-apk "${normal[0]}" --fdroid-apk "${fdroid[0]}" \
        --policy "${WAVE2_APK_POLICY:?independently reviewed APK policy required}" \
        --build-tools "${WAVE2_ANDROID_BUILD_TOOLS:?trusted Android build-tools directory required}" \
        --out "$apk_report/receipt.json"
      echo 'APK_PACKAGING_GATE=PASS (debug build evidence; release signing/reproducibility NOT_RUN)'
      ;;
    *) echo 'APK_PACKAGING_GATE=BLOCKED: invalid opt-in'; exit 3 ;;
  esac
  wave2_run_visual_gate 0 "${SIGNAL_TRUTH_VERIFY_VISUAL:-0}" 1 "$SCRATCH" "$REPORT_DIR"
