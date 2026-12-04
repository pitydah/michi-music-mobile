# Signal Truth runtime receipt harness (R50)

`scripts/verify_signal_truth_runtime_jvm.sh` compiles the production Kotlin sources
`SignalTruthTracker.kt`, `RtpPcmAudioTap.kt`, the v1 policy, and the runtime gate.
It exercises service-owned playback occurrences, post-flush PCM receipts, bounded TTL,
AudioTrack generation checks, route changes, gaps, stale metadata, pause and reset.

Files under `scripts/signal-truth-runtime-jvm` replace **only** external Android/
Media3/processor dependencies. They are not used by Gradle Android builds, and
these tests do not prove that Android, Media3 or real device drivers work.

The real service and UI call sites are audited statically; the Android compile gate
remains `NOT_RUN` without the complete project and SDK. A pass in this harness
MUST NEVER change `RELEASE_GO=FALSE`.
