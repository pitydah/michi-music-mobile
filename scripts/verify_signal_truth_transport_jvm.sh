#!/usr/bin/env bash
# Source-level RTP sender + receipt policy, with real local UDP send, no Android dependency.
set -Eeuo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
for exe in kotlinc kotlin mktemp; do command -v "$exe" >/dev/null || { echo "TRANSPORT_JVM=BLOCKED: $exe" >&2; exit 3; }; done
COROUTINES="${KOTLIN_HOME:-/root/.sdkman/candidates/kotlin/current}/lib/kotlinx-coroutines-core-jvm.jar"
[[ -f "$COROUTINES" ]] || { echo 'TRANSPORT_JVM=BLOCKED: coroutines missing' >&2; exit 3; }
OUT="$(mktemp -d)"; trap 'rm -rf -- "$OUT"' EXIT
kotlinc -cp "$COROUTINES" \
 "$ROOT"/scripts/signal-truth-evidence-jvm/{FakeAnnotations,JunitContract}.kt \
 "$ROOT"/scripts/signal-truth-transport-jvm/*.kt \
 "$ROOT"/core/src/main/java/org/michimusic/core/models/SignalTruthEvidence.kt \
 "$ROOT"/app/src/main/java/org/michimusic/mobile/playback/SignalTruthRtpSenderReceipt.kt \
 "$ROOT"/michi-link-client/src/main/java/org/michimusic/link/rtp/RtpAudioSender.kt \
 "$ROOT"/app/src/test/java/org/michimusic/mobile/playback/SignalTruthRtpSenderReceiptV1Test.kt \
 -d "$OUT/transport.jar"
kotlin -cp "$OUT/transport.jar:$COROUTINES" org.michimusic.mobile.playback.RunTransportKt
echo 'TRANSPORT_JVM_SHAPE=PASS (production sender and gate; UDP localhost, no remote receiver proof)'
