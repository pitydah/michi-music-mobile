# Signal Truth R4.6 — Terminal Closure Ledger

**Branch:** `master` (Modo Búnker; zero branches, worktrees, PRs, tags, or releases created)  
**Base audited:** `1a9ca5a55f587fab573675ab0b52de4b2f0aa813` (R4.5, code commit `9952dffa`, CI `52197252905` 9/9)  
**Room schema (`data/schemas/`):** `0` diff (Room v20 preserved)  
**Clean-room compliance:** Zero Roon/RAAT/MUSE code or resources  

> **Exact-HEAD QA05/QA06 & CI Policy (`R45-AUD06`):**  
> This ledger is committed together with all R4.6 code and tests in a **single final commit on `master`**.  
> GitHub Actions CI 9/9, QA05 (`fdroidReleaseRuntimeClasspath`), and QA06 dual `git archive HEAD` reproducibility run directly against that exact final `HEAD` SHA without creating a post-doc commit cycle.  
> The external QA06 manifest bound to that exact `HEAD` SHA is persisted at:  
> `/home/cristian/.gemini/antigravity/brain/abf45712-02ed-424a-a928-ada55fe5059d/scratch/r46_exact_head_qa06_manifest.txt`

---

## 1. Consolidated Scope Resolution (All 12 OpenAI R4.5 + Physical Xiaomi Video Findings)

| Finding ID | Priority | Status | Root Cause, Fix & Verification |
|---|---|---|---|
| **`PHYS-AUD01`** | P0 | **CLOSED (Software + JVM + API 31)** | `PlayerModule.kt` pre-created the Koin singleton `SignalTruthTracker` without `postDspPcmObserver`, `crossfeed`, or `headphoneProfileStore`, bypassing `MichiPlaybackService`'s `?:` fallback completely in real builds (causing Post-DSP / True Peak / LUFS to read "Sin datos" while ReplayGain counted frames). Added `@Volatile` fields and `attachHeadphoneProfileStore`, `attachCrossfeed`, `attachPostDspPcmObserver`, and `attachSignalTruthPulse` propagation in `SignalTruthTracker.kt`; attached all in `MichiPlaybackService.onCreate()` and detached all 6 in `onDestroy()`; passed `headphoneProfileStore = get()` in `PlayerModule.kt`. Verified via `r46_koinPreCreatedTrackerReceivesLivePostDspMetrologyAfterServiceAttach` in `SignalTruthR41PipelineAndCoherenceTest.kt`. |
| **`R45-AUD02`** | P0 | **CLOSED (Software + JVM + API 31)** | Separated encoded stream input properties from `decodedFormat` so local PCM16 decoding of intact FLAC24 never blames the server. Added `observedStreamInputSampleRateHz` and `observedStreamInputBitDepth` in `AudioProcessingModels.kt` and `SignalTruthRuntimeEvidenceGate.kt` (gated to `0` when `observedStreamInputMimeEpoch != mediaEpoch`). Extracted input rate/depth in `SignalTruthObservedStreamMimeTracker.kt`, `Wave2PrecisionCodecAudioRenderer.java`, and `SignalTruthTracker.kt` (cleared on prune/reset/disable). |
| **`R45-AUD03`** | P0 | **CLOSED (Software + JVM + API 31)** | Updated `SignalTruthRemoteAndDapPolicy.kt` so `WAV`/`AIFF → audio/raw` is compatible (not transcode), `FLAC → audio/raw` is `LOCAL_OR_UNATTRIBUTED_DISCREPANCY`, and ambiguous containers (`audio/mp4`, `audio/ogg`, `video/mp4`, `application/ogg`) are not classified as lossy. Added `wv`/`wavpack`/`ape`/`raw` families and allowlisted new verdicts in `SignalTruthDiagnosticsExporter.kt` and `SignalTruthFourAxisProjector.kt`. Verified via unit tests and real ExoPlayer HTTP loopback test in `SignalTruthFlacRealPlaybackAndroidTest.kt`. |
| **`R45-AUD04`** | P1 | **CLOSED (Software + JVM)** | Distinguished `SERVER_DECLARED_DIRECT_PLAY` from bit-verified `DIRECT_PLAY_VERIFIED` across `SignalTruthRemoteAndDapPolicy.kt`, `SignalTruthDiagnosticsExporter.kt`, and `SignalTruthFourAxisProjector.kt`. |
| **`R45-AUD01`** | P1 | **CLOSED (Software + Deterministic Barrier Test)** | Protected finalized discontinuous EOS (`DISCONTINUOUS`) as well as clean EOS (`COMPLETE`) against delayed non-EOS reader overwrites in `Wave2PostDspPcmObserver.kt` via `eosFinalized` (cleared in `beginMediaEpoch`/`resetObservationsLocked`) and duplicate-EOS guard (`eosFinalized || eosFinalizationPending`). Added internal `onBeforeReaderCommitForTest` hook and verified with `CountDownLatch` barrier in `r46_discontinuousFinalizedEosCannotBeOverwrittenByDelayedNonEosReader` (`SignalTruthMetrologyTest.kt`). |
| **`R45-AUD05`** + HAL copy | P1/P2 | **CLOSED (Software + JVM)** | Extracted `evaluateRemoteSourceForObservation(...)` and `deriveExportTokensForSnapshot(...)` in `SignalTruthMobileSheet.kt`, called inside `captureDiagnostic` on the exact same `gatedSnapshot` (`liveOccurrence = live`) so `remoteSourceDeliveryKind` and `halOutputAssessmentToken` cannot drift across snapshot reads. Added `audioTrackObservedRateHz` to `SignalTruthDapAndAAudioPolicy.assess(...)` for honest HAL copy when AudioTrack rate is unobserved. Verified via `r46_deriveExportTokensDegradesWhenEvidenceExpiresMidEpoch`. |
| **`PHYS-AUD02`** | P1 | **CLOSED (Software + API 31 Interior ROI)** | Real Xiaomi video had battery at 10% with power-saver enabled (`ValueAnimator.areAnimatorsEnabled() == false`). `AeroSeekerTrack.kt` now adds `aeroWavyInhibitionReason(...)` and re-reads `ValueAnimator.areAnimatorsEnabled()` on `ON_RESUME` and `PowerManager.ACTION_POWER_SAVE_MODE_CHANGED` (respecting all accessibility gates without bypassing reduced motion). Verified via `AeroWavyInhibitionReasonTest.kt` (7 branches) and `AeroWavyLiveHostMotionTest.kt` + `AeroWavyMotionInstrumentedTest.kt` (`8/8 PASS, 0 skipped` on `SciR3Api31`: `paused=0 playingInteriorDiff=2619 buffering=0 reducedMotion=0 resumedInteriorDiff=2650`). |
| **`PHYS-AUD03`** | P1 | **CLOSED (Software + Unit Tests)** | Replaced low-contrast dark-on-dark tokens in `SignalTruthReplayGainControls.kt` with explicit Aero dark & high-contrast tokens (`PureWhite`, `0xFFD8E2ED`, `MichiAuroraCyan`, disabled alpha `0.72f`). |
| **`PHYS-AUD04`** | P1 | **CLOSED (Software)** | Clarified `DISTRIBUTION_BLOCKED` copy for USB Exclusive in `Wave2SignalTruthBackendSection.kt` while keeping distribution safely closed. |
| **`PHYS-AUD05`** | P2 | **CLOSED (Software + Compose)** | Rendered the ReplayGain editor drawer (`signal_truth_replaygain_drawer`) outside `signal_truth_rail` in `SignalTruthMobileSheet.kt` when `expandedStageId == "main:replaygain"` so expanding it never stretches the vertical neon connector. |
| **`PHYS-AUD06`** | P2 | **CLOSED (Software + Unit Tests)** | Removed duplicated `"Tu reproducción está en pausa."` message in `AeroAudioOutputPresentation.kt` (`AeroAudioOutputPresentationTest.kt` updated and passing). |
| **`R45-AUD06`** | P1 | **CLOSED (Process)** | Single final commit on `master` containing all code, tests, and this closure ledger. QA05, QA06 dual `git archive HEAD`, and CI 9/9 bind directly to this exact final `HEAD` SHA with the QA06 manifest persisted externally in `scratch/r46_exact_head_qa06_manifest.txt`. |

---

## 2. Independent DeepSeek Readonly Audit

- **Run ID:** `20261227-232941-77cffe` (`deepseek/deepseek-flash`, cost `$0.045083`, read-only sandbox, `changed_files: none`)
- **Result:** **0 HIGH**, 7 MED/LOW — all actionable findings (`MED-1`, `MED-2`, `MED-3`, `LOW-4`, `LOW-5`, `LOW-7`) remediated and re-verified before final commit.

---

## 3. Verification Results (Pre-Commit on Final R4.6 Tree)

- **FFmpeg EBU R128 / True Peak oracle (`scripts/verify_signal_truth_lufs_oracle.py`):** **3/3 PASS**
  - `sine_1khz_minus12dbfs_48k_5s`: `I=-12.00 LUFS` (exp `-12.04`), `TP=-12.00 dBTP` (exp `-12.04`)
  - `sine_1khz_minus23dbfs_48k_5s`: `I=-23.00 LUFS` (exp `-23.00`), `TP=-23.00 dBTP` (exp `-23.00`)
  - `isp_fs4_45deg_0p707_48k_2s`: `I=0.30 LUFS`, `TP=-3.00 dBTP` (exp `-3.01`)
- **Static Mega Wave integration (`scripts/verify_mega_wave_integration.py`):** all gates PASS (`14/14`, `7/7`, `6/6`, `8/8`, `12/12`, `13/13`, `14/14`, `13/13`, `12/12`).
- **Python host suite (`scripts/test_wave2_*.py`, isolated temp venv w/ `jsonschema` + system site packages):** **174/174 OK** (`3.424s`).
- **JVM Unit Tests & Lint (`BUILD SUCCESSFUL in 30m 1s`):**
  - `:core:testDebugUnitTest`: `1,190` tests (`0` fail, `0` err, `0` skip)
  - `:data:testDebugUnitTest`: `1,164` tests (`0` fail, `0` err, `0` skip)
  - `:player:testDebugUnitTest`: `1,492` tests (`0` fail, `0` err, `4` skip)
  - `:app:testNormalDebugUnitTest`: `5,329` tests (`0` fail, `0` err, `10` skip)
  - `:app:testFdroidDebugUnitTest`: `5,329` tests (`0` fail, `0` err, `10` skip)
  - `:app:lintNormalDebug`: **PASS**
- **API 31 Emulator (`SciR3Api31`) — 35/35 executed checks PASS, 0 skipped:**
  - `:player:connectedDebugAndroidTest`: **11/11 PASS (0 skipped)** (`SignalTruthFlacRealPlaybackAndroidTest`, `Wave2Fmt10OperationalPipelineAndroidTest`, `UsbDacRealPlaybackRecoveryAndroidTest`).
  - `:app:connectedNormalDebugAndroidTest` Aero Wavy suite (`AeroWavyLiveHostMotionTest` + `AeroWavyMotionInstrumentedTest`): **8/8 PASS (0 skipped)** (`R46_AERO_WAVY: paused=0 playingInteriorDiff=2619 buffering=0 reducedMotion=0 resumedInteriorDiff=2650`).
  - `:app:connectedNormalDebugAndroidTest` Signal Truth & Genre Compose suite (same R4.6 code): **16/16 PASS (0 skipped)** (`R45_NEON_RAIL: playingPopupDiff=1099 playingRailDiff=1099, reducedMotion=0/0, paused=0/0`).

---

## 4. External / Physical / Owner Blocks (Explicitly Pending)

These items are intentionally **not** claimed closed:

| Block ID | Scope | Required Action |
|---|---|---|
| **`OWNER-VISUAL-ACCEPT`** | Aero aesthetic approval of Signal Truth (Recorrido de señal, Ajustes de audio, Detalles técnicos, Neon Flow) and ReplayGain drawer on real device. | Owner visual review on physical Xiaomi (`25010PN30G`, Android 17). |
| **`PHYS-USB-DAC`** | Electrical USB DAC hotplug, OEM HAL behavior, real audio path, bit-perfect oscilloscope validation. | Connect physical Xiaomi + USB DAC and run real-device validation plan. |
| **`PHYS-RTP-ACK` / `PHYS-TIER2-INSTRUMENT` / `PHYS-BT-CODEC`** | Live `michi-link` receiver ACK (`RTP05`/`RTP06`), Tier2 instrument (`DIAG05`/`UI08`), real Bluetooth codec (`DIAG07`), physical 16 KiB & TalkBack checks. | Physical hardware bench. |
| **`EXTERNAL-TOOLCHAINS`** | USB12 firmware (`arm-none-eabi-gcc` + `pico-sdk`), AIFF JVM runner (`kotlinc`), native `FMT07`/`FMT08` rerun (pinned FFmpeg `db69d06e` + libFLAC `1507800d`). | Not installed on this host (prior R4.2 accreditations remain valid). |
| **`LEGAL-THIRD-PARTY-REVIEW`** | Human/legal review of ~278 third-party coordinates (`unreviewed`), release keystore signing (`RELEASE_GO = NO_GO`), Atlas editorial approvals, and live `ARTFIX3` providers. | Owner/legal decision and production credentials. |
