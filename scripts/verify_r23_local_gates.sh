#!/usr/bin/env bash
set -Eeuo pipefail
BASE="ac3e5b6e4a17979bb03380e9e7511bf56dc4c315"
test "$(git rev-parse HEAD)" = "$BASE" || { echo "ERROR: HEAD debe ser $BASE"; exit 2; }
echo "=== [1/4] Verificando corpus determinista PCM, scope editorial y SBOM F-Droid ==="
python3 scripts/verify_wave2_pcm_corpus.py --selftest
PATCH="${1:-MEGA_WAVE_SIGNAL_TRUTH_WAVE2_SUPER_PATCH_R23_MASTER_AC3E5B6.patch}"
python3 scripts/verify_mega_wave_audio_scope.py "$PATCH"
python3 scripts/verify_mega_wave_r23_wiring.py
python3 scripts/audit_fdroid_sbom_licenses.py
echo "=== [2/4] Compilando y ejecutando suites Gradle reales (Media3 1.9.0 / Normal + F-Droid) ==="
./gradlew --no-daemon \
  :core:testDebugUnitTest \
  :player:testDebugUnitTest \
  :michi-link-client:testDebugUnitTest \
  :app:testNormalDebugUnitTest \
  :app:assembleNormalDebug \
  :app:assembleFdroidDebug \
  :app:lintNormalDebug
echo "=== [3/4] Generando SBOM F-Droid ==="
./gradlew --no-daemon :app:dependencies --configuration fdroidReleaseRuntimeClasspath > sbom_fdroid_runtime.txt
echo "=== [4/4] Gates locales PASS — proceder a laboratorio ADB físico (Sprints 1 y 4) ==="
