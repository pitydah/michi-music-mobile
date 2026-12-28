# Signal Truth R4.5 — Terminal Closure Ledger

**Branch:** `master` (Modo Búnker; zero branches, worktrees, PRs, tags, or releases created)  
**Base audited:** `f5fea8adcd0be5dbeeb5ac8b6cbff00014b714f3` (R4.4, CI `52181063801` 9/9)  
**R4.5 code commit:** `9952dffa8dee8493f047bf107b27c077ac98e2f7`  
**Room schema (`data/schemas/`):** `0` diff (Room v20 preserved)  
**Clean-room compliance:** Zero Roon/RAAT/MUSE code or resources  

---

## 1. Consolidated Scope Resolution (`R45-01` – `R45-07`)

| Consolidated ID | Source Audit Ref | Priority | Status | Summary of Fix & Proof |
|---|---|---|---|---|
| **R45-01** | OpenAI `R44-AUD04` + local `AUD-05` | P0 | **CLOSED (Software + Local HTTP)** | Added `RECEIVED_FORMAT_CONFIRMED_UNVERIFIED` to `RemotePlayDeliveryKind`. Moved bidirectional sample-rate (`!=`), bit-depth drop, and lossless-family checks **ahead** of `REMUX_LOSSLESS_CONTAINER_CHANGE` (DeepSeek `HIGH-1`). Excluded `VideoCodec*` from audio transcode reasons (`MED-8`) and added `audio/x-aiff` (`LOW-10`). `DIRECT_PLAY_VERIFIED` now requires explicit server confirmation. Proven via unit tests and real ExoPlayer loopback HTTP `ServerSocket` test (`r45_localHttpServerStreamingTruthVerifiesFormatAndRejectsSilentTranscode`). |
| **R45-02** | OpenAI `R44-AUD01` + local `AUD-01/02/03/04/06` | P0 | **CLOSED (Software + API 31)** | Added strictly injective length-prefix `SignalTruthTrackKey.encode(sourceId, trackId)` (zero `:` or `\u0000` collisions; updated all `previousFlacTrackKey` sites). Enforced conjunction identity (`windowSequenceNumber` **and** compatible `periodUid` `WeakReference`/hash) across `SignalTruthFlacMd5Verifier`, `SignalTruthObservedStreamMimeTracker`, and `Wave2PrecisionCodecAudioRenderer`. Scoped `lastBoundEpoch` to `lastBoundSessionId` so new sessions restarting at `epoch=1` are never blocked; added `clearAll()` on `onReset()`/`onDisabled()`; guarded same-`offsetUs` MIME fast-path by full occurrence identity; preserved `activeFlacStreamOffsetUs`, `getOutputStreamOffsetUs()`, and `positionUs` when pruning in `onPositionReset()`. Proven via JVM tests and real ExoPlayer duplicate-queue `[A, A]` test (`r45_duplicateQueueItemsIsolatedByWindowSequenceNumber`). |
| **R45-03** | OpenAI `R44-AUD02` | P1 | **CLOSED** | Unified indirect `rendererEvidenceFence` failure invalidation in `Wave2PostDspPcmObserver.currentStageReceipt()` via `markDiscontinuousIfActiveLocked()`, matching explicit invalidation paths. Proven via `r45_indirectFenceFailureMidSegmentPreventsCompleteCoverageAtEos` (`DISCONTINUOUS`, never `COMPLETE`). |
| **R45-04** | OpenAI `R44-AUD03` | P1 | **CLOSED** | Moved expensive `lu?.snapshot()` EOS finalization off the audio thread. `onQueueEndOfStream()` now performs only O(1) True Peak flush/snapshot and sets `eosFinalizationPending`; `currentStageReceipt()` computes integrated LUFS lock-free on the reader thread with epoch/resetSeq/fence re-validation and forbids non-EOS refreshes from overwriting finalized EOS results. Proven via `r45_eosDoesNotComputeLufsOnAudioThreadAndFinalizesOnReader` (`< 5_000 µs` on audio thread) and `r45_eosStaleEpochRejectedUnderConcurrentGaplessReset`. |
| **R45-05** | Local `AUD-07/08` + DeepSeek `HIGH-4` | P1/P2 | **CLOSED (Honest Wiring)** | Extended `SignalTruthDiagnosticsExporter` with typed `pcmEncoding` (`PCM16_INT`/`PCM24_INT`/`PCM32_INT`/`PCM_FLOAT32`) and allowlisted `observed_stream_input_mime`, `remote_source_delivery`, and `hal_output_assessment` (26 sanitized lines). Wired `SignalTruthDapAndAAudioPolicy.assess(..., probe = null)` honestly in `SignalTruthMobileSheet.kt` and `SignalTruthFourAxisProjector.kt` (no fabricated API 34+ probe data) and added unit tests covering `null`, API 33, API 34 match, and API 34 mismatch. |
| **R45-06** | OpenAI `R44-AUD06` + §2.5 + CI flakes | P2 | **CLOSED** | Added dedicated `signal_truth_rail` ROI bitmap diff in `SignalTruthR41LiveStatesCaptureTest.kt` (`R45_NEON_RAIL`). Persisted independent FFmpeg oracle `scripts/verify_signal_truth_lufs_oracle.py` (**3/3 PASS**). Hardened `SafRaceHardeningTest.kt` (`runTest` → `runBlocking`, **3/3 consecutive PASS**), `GenreDetailHeaderCropComposeTest.kt` (`runOnIdle` around post-composition state mutations), and `GenreDetailHeaderComposeTest.kt` (semantics click + `waitForIdle()`). |
| **R45-07** | OpenAI `R44-AUD05` | P1 | **CLOSED** | Fresh QA05 and QA06 dual `git archive` reproducibility verified directly on `9952dffa8dee8493f047bf107b27c077ac98e2f7`, plus post-doc `git archive HEAD` byte-identity check recorded below. |

---

## 2. Independent DeepSeek Readonly Audit

- **Run ID:** `20261227-212948-d0360b` (`deepseek/deepseek-flash`, cost `$0.043837`, read-only sandbox, `changed_files: none`)
- **Actionable findings remediated before verification:**
  - `HIGH-1` (Jellyfin DirectStream check ordering) — Fixed & tested.
  - `HIGH-2` (`windowSequenceNumber` + `periodUid` conjunction) — Fixed & tested.
  - `HIGH-3` / `MED-7` (commit-time fence re-check & finalized EOS overwrite protection) — Fixed & tested.
  - `HIGH-4` (`SignalTruthDapAndAAudioPolicy` unit test coverage) — Added (`probe = null` remains honest until native API 34+ probe exists).
  - `MED-5` (`onPositionReset` pruning keys) — Fixed.
  - `MED-6` (same-`offsetUs` MIME fast-path occurrence check) — Fixed.
  - `MED-8` (`VideoCodec*` excluded from audio transcode reason) — Fixed & tested.
  - `LOW-9` (length-prefixed `SignalTruthTrackKey` + `previousFlacTrackKey` sites) — Fixed & tested.
  - `LOW-10` (`audio/x-aiff` added to triangulator) — Fixed & tested.
  - `LOW-11` (stronger concurrent EOS assertions & NUL collision test) — Added.

---

## 3. Verification Results

- **FFmpeg EBU R128 / True Peak oracle (`scripts/verify_signal_truth_lufs_oracle.py`):** **3/3 PASS**
  - `sine_1khz_minus12dbfs_48k_5s`: `I=-12.00 LUFS` (exp `-12.04`), `TP=-12.00 dBTP` (exp `-12.04`)
  - `sine_1khz_minus23dbfs_48k_5s`: `I=-23.00 LUFS` (exp `-23.00`), `TP=-23.00 dBTP` (exp `-23.00`)
  - `isp_fs4_45deg_0p707_48k_2s`: `TP=-3.00 dBTP` (exp `-3.01`)
- **Static Mega Wave integration (`scripts/verify_mega_wave_integration.py`):** all gates PASS (`14/14`, `7/7`, `6/6`, `8/8`, `12/12`, `13/13`, `14/14`, `13/13`, `12/12`).
- **Python host suite (`test_wave2_*.py`, temp venv w/ `jsonschema` + system site packages):** **174/174 OK** (`6.302s`, incl. CycloneDX 1.5.1 `8/8`).
- **JVM & Lint:**
  - `:core:testDebugUnitTest`, `:data:testDebugUnitTest`, `:player:testDebugUnitTest` — **PASS**.
  - `SafRaceHardeningTest` — **3/3 consecutive runs PASS**.
  - `:app:testNormalDebugUnitTest` & `:app:testFdroidDebugUnitTest` (`SignalTruthR41PipelineAndCoherenceTest`) — **PASS**.
  - `:app:lintNormalDebug` — **PASS**.
  - Prior full `:app:testNormalDebugUnitTest` run (`5,319` tests, `10` skipped) failed only on `5` hardcoded `"local:"` assertions in `SignalTruthR41PipelineAndCoherenceTest`, subsequently updated to `SignalTruthTrackKey.encode(...)` and passed on both Normal and F-Droid flavors.
- **API 31 Emulator (`SciR3Api31`) — 27/27 PASS, 0 skipped:**
  - `:player:connectedDebugAndroidTest`: **11/11 PASS (0 skipped)** (`SignalTruthFlacRealPlaybackAndroidTest` incl. local HTTP `ServerSocket` & duplicate-queue `[A, A]`, `Wave2Fmt10OperationalPipelineAndroidTest`, `UsbDacRealPlaybackRecoveryAndroidTest`).
  - `:app:connectedNormalDebugAndroidTest`: **16/16 PASS (0 skipped)** (`SignalTruthR41LiveStatesCaptureTest`, `GenreDetailHeaderComposeTest`, `GenreDetailHeaderCropComposeTest`).
  - **Neon Flow ROI proof (`R45_NEON_RAIL`):**
    - `playingPopupDiff=1208 playingRailDiff=1208`
    - `reducedMotionPopupDiff=0 reducedMotionRailDiff=0`
    - `pausedPopupDiff=0 pausedRailDiff=0`
- **QA05 (`fdroidReleaseRuntimeClasspath`):** **0** GMS / Firebase / Billing dependencies. Third-party coordinates remain `unreviewed` (no self-approval).
- **QA06 Dual `git archive` Reproducibility (`9952dffa8dee8493f047bf107b27c077ac98e2f7`):**
  - `APK_A_SIZE = 272059758` B · `SHA-256 = b7bcb1d4ac66663b12fd763164497a2a5d04dc7d8646efc2d034c679f6dff90b`
  - `APK_B_SIZE = 272059758` B · `SHA-256 = b7bcb1d4ac66663b12fd763164497a2a5d04dc7d8646efc2d034c679f6dff90b`
  - `QA06_BIT_IDENTICAL = TRUE`
  - `MEGA_WAVE_16K_ELF = PASS` (8/8 64-bit native libraries aligned `>= 0x4000`)
  - `ZIPALIGN_16K = PASS` (`zipalign -c -P 16 4`)
  - `APKSIGNER = PASS`

---

## 4. External / Physical / Owner Blocks (Explicitly Pending)

These items are intentionally **not** claimed closed:

| Block ID | Scope | Required Action |
|---|---|---|
| **`OWNER-VISUAL-ACCEPT`** | Aero aesthetic approval of Signal Truth (Recorrido de señal, Ajustes de audio, Detalles técnicos, Neon Flow). | Owner visual review on screenshots and physical Xiaomi device. |
| **`PHYS-USB-DAC`** | Electrical USB DAC hotplug, OEM HAL behavior, real audio path, bit-perfect oscilloscope validation. | Connect physical Xiaomi + USB DAC and run real-device test plan. |
| **`PHYS-RTP-ACK` / `PHYS-TIER2-INSTRUMENT` / `PHYS-BT-CODEC`** | Live `michi-link` receiver ACK (`RTP05`/`RTP06` + `SignalTruthRtpJitterEstimator`), Tier2 instrument (`DIAG05`/`UI08`), real Bluetooth codec (`DIAG07`), physical 16 KiB & TalkBack checks. | Physical hardware bench. |
| **`EXTERNAL-TOOLCHAINS`** | USB12 firmware (`arm-none-eabi-gcc` + `pico-sdk`), AIFF JVM runner (`kotlinc`), native `FMT07`/`FMT08` rerun (pinned FFmpeg `db69d06e` + libFLAC `1507800d`). | Not installed on this host (prior R4.2 accreditations remain valid). |
| **`LEGAL-THIRD-PARTY-REVIEW`** | Human/legal review of ~278 third-party coordinates (`unreviewed`), release keystore signing (`RELEASE_GO = NO_GO`), Atlas editorial K32/MARG/Kitty approvals, and live `ARTFIX3` providers. | Owner/legal decision and production credentials. |
