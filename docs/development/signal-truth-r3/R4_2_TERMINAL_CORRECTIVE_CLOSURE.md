# Signal Truth R4.2 — Terminal Corrective Closure

**Branch:** `master` (Modo Búnker — zero branches, worktrees, PRs, tags, releases, or force-push)
**Base audited commit:** `c57d18c096d3a2f00a74bc468b4bdd8780a283f0` (OpenAI R4.1 audit PDF, `ST-AUD01`–`ST-AUD10`, CI `52114523751` 9/9 `success`)
**Scope:** Close all 10 findings from the OpenAI R4.1 audit + local audit items (`ST-UI-LOW-01/02`, `ST-WIRE-01/02`, `ST-DOC-01`) + independent DeepSeek `--mode readonly` audit findings (`ST-AUD02`, `ST-AUD03`, `ST-AUD05`). Room schemas (`data/schemas`) remain **0 lines diff**.

---

## 1. Findings Closed (`ST-AUD01`–`ST-AUD10` + Local Audit)

| ID | Summary | Key Fix | Verification |
|---|---|---|---|
| **ST-AUD01** | Native projected FLAC lost STREAMINFO MD5 reference and bypass EOS never finalized | Added `Wave2NativeFlacStreamInfoEntry` (`Metadata.Entry`, carrying validated 34-byte `c.init.copyOf()`) in `Wave2NativeLosslessExtractor.kt`; removed stale `michi-native-lossless/flac/` prefix filter in `Wave2PrecisionCodecAudioRenderer.extractFlacStreamInfo()`; fixed `flacActiveBufferIndex` sentinel from `-1` to `Integer.MIN_VALUE` (bypass `AUDIO_RAW` passes `bufferIndex = -1`); added `flacDecodedAnyBuffer` guard and `isEnded()` bypass EOS finalization in `render()`. Added strict 16-in-32 MSB-aligned validation in `SignalTruthFlacMd5Verifier.kt`. | `Wave2NativeLosslessAndroidTest` **6/6 PASS (0 skips)** over 4-ABI pinned `libFLAC`/`FFmpeg` including `nativeFlacProjectedMd5ThroughWave2Renderer` (FLAC16/24/32 `MATCH`, `MISMATCH`, `NO_REFERENCE`, `NOT_COMPLETE`). `SignalTruthFlacRealPlaybackAndroidTest` **5/5 strict non-disjunctive PASS**. |
| **ST-AUD02** | Strict producer identity binding & unowned `mediaEpoch = 0` leak | Added `sessionId`, `queueEntryId`, `periodUidHash`, `decoderGeneration` on `SignalTruthFlacMd5Verifier.Result`. Remediated DeepSeek **HIGH** finding in `SignalTruthTracker.kt`: when occurrence is bound (`sessionId` + `queueEntryId`), unconditionally reject `mediaEpoch <= 0L`, require exact `sessionId`, `queueEntryId`, `trackKey`, and `mediaEpoch == currentMediaEpoch`, remove `previousFlacTrackKey` fallback, and never stamp `currentMediaEpoch` onto an unowned epoch-0 result. | `r42_flacMd5StrictProducerIdentityRejectsUnownedAndLateResults` + `gaplessFlacRaceAcceptsTrackBAndBlocksRepeatOneTrackA` + `trackTransitionABPreventsInheritingPreviousFlacMd5Match` PASS. |
| **ST-AUD03** | Coverage states + early silence / multichannel warming | Added `NONE`, `WARMING_UP`, `PARTIAL`, `COMPLETE` (clean EOS from `beginMediaEpoch`), `DISCONTINUOUS` (post-flush). Remediated DeepSeek **MEDIUM** finding in `Wave2PostDspPcmObserver.kt`: compute 400 ms `WARMING_UP` purely by frame count (`framesObserved < (sampleRate * 4) / 10`) so early digital silence and `> 2 ch` (`loudnessMeter == null`) never misclassify as `PARTIAL`. | `r42_postDspCoverageReportsAllFiveStates` (incl. 100 ms silence `WARMING_UP`) PASS. |
| **ST-AUD04** | Live FLAC MD5 progress during `VERIFYING` | Added `maybePublishProgressLocked()` (`PROGRESS_PUBLISH_STEP_SAMPLES = 12_000L`, `PROGRESS_PULSE_MIN_INTERVAL_MS = 250L`) pulsing `SignalTruthReactivePulse`. Added Aero `LinearProgressIndicator` (`signal_truth_flac_md5_progress`) with tabular `%` and sample counts in `SignalTruthFourAxisPanel.kt`. | `r42_flacMd5PublishesLiveProgressWhileVerifying` + `state_08_flac_md5_verifying.png` PASS. |
| **ST-AUD05** | DSP receipt non-rejuvenation & zero-alloc steady-state | `SignalTruthTracker.kt` uses producer-emitted monotonic timestamps (`elapsedRealtime`), never read-time rejuvenation. `HeadphonePeqAudioProcessor` accepts injectable monotonic clock. `ReplayGainRenderEvidence` preserves zero-allocation steady-state `Receipt` identity (`===`) while exposing zero-alloc `latestObservedElapsedMs()` and (after DeepSeek **MEDIUM** remediation) monotonic `latestProcessedFrames()`. | `r42_dspReceiptDoesNotRejuvenateOnReadClock` + `ReplayGainRenderEvidenceTest.stableBufferDoesNotAllocateAnotherReceipt` (`960L`) PASS. |
| **ST-AUD06** | Audio-thread O(1) loudness + throttled metrology snapshots | Removed `computeIntegratedLufs()` from audio-thread `appendBlockEnergy()`; lazy recompute via `histVersion`/`cachedIntegratedVersion`. Throttled `Wave2PostDspPcmObserver` snapshot commits to first buffer / 200 ms / EOS. | `r42_loudnessAppendBlockEnergyStaysO1At60And120Minutes` (`1 min p95=0.26 µs`, `60 min p95=0.09 µs / p99=0.20 µs`, `120 min p95=0.09 µs / p99=0.11 µs`) + `r42_sustainedMetrologyBenchmark60And120Minutes` (`48 kHz PCM16 p95=59.3 µs / max=90.3 µs`, `96 kHz PCM24 p95=55.0 µs / max=77.2 µs`, `192 kHz PCM32 p95=281.8 µs / max=371.2 µs`, budget `5333.3 µs`). |
| **ST-AUD07** | `SAMPLE_PEAK_ONLY` >96 kHz silence precedence | Checked `SAMPLE_PEAK_ONLY` before `CERO_MEDIDO` in `SignalTruthRuntimeEvidenceGate.kt` and `SignalTruthFourAxisPanel.kt` TalkBack `contentDescriptionOverride`, keeping `"No medido (> 96 kHz · solo pico de muestra)"` with NBSP non-breaking `>\u00A096\u00A0kHz`. | `r42_highRate192kSilenceReportsSamplePeakOnlyNotZeroMeasured` + `state_03_192k_sample_peak_only.png` PASS. |
| **ST-AUD08** | ITU-R BS.1770-5 / EBU Tech 3341 reference vectors | Added `r42_truePeakReferenceVectorsAndEdgeCases` (`Fs/4` 45° +3.01 dBTP, Dirac, step overshoot, 16-sample clip, silence, PCM32 min LSB, Float32 NaN/±Inf) and `r42_loudnessMultiRateAndSurroundLayoutConfirmation` (44.1/48/96 kHz `-20 / -38 dBFS` relative gate, confirmed vs unconfirmed 5.1 surround). | `SignalTruthMetrologyTest` PASS. |
| **ST-AUD09** | Real `PlayerController` USB DAC recovery matrix | Added `stAud09 reconnect same dac different dac id reuse and repeated play origins` in `AorRecoveryRootCauseTest.kt` (real `PlayerController` + `UsbDacManager` under Robolectric); honestly documented `SignalTruthUsbOperationalRecoveryIntegrationTest.kt` as a lightweight `UsbDacManager` contract test. | `AorRecoveryRootCauseTest` PASS. |
| **ST-AUD10** | Aero Hi-Fi metric tiles & progressive UI polish | Upgraded `Niveles y sonoridad` to responsive 2-up (`Pico post-DSP` / `True Peak (BS.1770)`) and 3-up (`Momentánea` / `Corto plazo` / `Integrada` LUFS) Aero glass tiles with `tnum`, NBSP units, `IntrinsicSize.Min` symmetrical heights, and stacking `< 280 dp` / `fontScale >= 1.30f`. Preserved `signal_truth_levels_card` and `signal_truth_integrity_card` tags. | 11 state PNGs + 45-PNG matrix (`15/15` configs @ `480 dpi`, `320dp–480dp` × `1.0–2.0x`) + 2 MP4 clips (`r42_neon_flow_live.mp4`, `r42_aero_wavy.mp4`) captured and visually inspected. |
| **ST-UI-LOW-01** | TPDF disabled explanation on PCM32 | Made `tpdfUnavailableOnPcm32` independent of `profileState.tpdfEnabled` so disabled TPDF on PCM32 always explains `"Omitido en PCM32 · ..."` even when toggled OFF. | `SignalTruthMobileSheet.kt` verified + DeepSeek PASS. |
| **ST-UI-LOW-02** | RTL BiDi isolation & unit locking | Kept `formatSignalDisplayUnits()` unchanged for LTR tests; added `formatSignalDisplayUnitsForDirection(text, isRtl)` using Unicode LRI/PDI (`\u2066...\u2069`) across `SignalTruthFourAxisPanel.kt` and all 5 summary call sites in `SignalTruthMobileSheet.kt`. | Verified visually in `state_07_high_contrast_rtl.png` (`AudioTrack Android` renders `48 kHz · 2 canales · 24 bits` cleanly) + `SignalTruthFourAxisProjectorTest` PASS. |
| **ST-WIRE-01/02** | Remote triangulator & Spatializer API 32+ wiring | Wired `SignalTruthRemoteSourceTriangulator.evaluate()` honestly for `TrackSource.STREAMING` (`serverDeclaredDirectPlay = null`, zero fabricated declarations). Wired real `AudioAttributes` + `AudioFormat` for `inspectSpatializer()` on API 32+. | Compiled & verified; `SignalTruthRtpJitterEstimator` remains intentionally disconnected pending `RTP05`/`RTP06`. |
| **ST-DOC-01** | Clean-room provenance register | Expanded `docs/development/signal-truth-r3/CLEAN_ROOM_PROVENANCE.md` with exact FIR/biquad coefficients, FLAC packing guards, and RFC 3550 §6.4.1 notes. | Zero proprietary Roon/RAAT/MUSE code, schemas, or assets. |

---

## 2. Independent DeepSeek Readonly Audit

- **Run:** `20261227-142506-2ddc69` (`deepseek/deepseek-flash`, `--mode readonly`, `$0.058909`, `changed_files: none`)
- **Actionable findings (all 3 remediated before commit):**
  1. **HIGH (`ST-AUD02`)**: Unowned `mediaEpoch = 0` acceptance via `previousFlacTrackKey` fallback when occurrence unbound → strictly rejected when bound occurrence present; fallback removed; `flacMd5MediaEpoch` never stamps `currentMediaEpoch` onto epoch-0.
  2. **MEDIUM (`ST-AUD03`)**: Early digital silence & `> 2 ch` misclassified as `PARTIAL` before 400 ms → frame-count warming threshold (`sampleRate * 4 / 10`).
  3. **MEDIUM (`ST-AUD05`)**: Steady-state zero-alloc `Receipt` froze `processedFrames` → added zero-alloc monotonic `latestProcessedFrames()` / `currentRenderProcessedFrames()`.

---

## 3. Verification Summary

- **Host scripts:** `WAVE2_NATIVE_GAPLESS=2620/2620 PASS`, `WAVE2_PRECISION_PCM=PASS checks=625`, `MW2P_AD5545_SOURCE_COMMIT_HOST=4194/4194`, `MW2P_STREAM_SCHEDULER_HOST=1185/1185`, `MW2P_TINYUSB_RX_HOST=32/32`, `verify_mega_wave_integration.py` (all 9 static suites PASS), `check_settings_architecture.py` PASS, `test_wave2_*.py` **174/174 OK**.
- **Gradle unit/lint/builds:** `:core:test`, `:player:testDebugUnitTest`, `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:app:testPlaystoreDebugUnitTest`, `:app:lintNormalDebug`, `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, `:app:assemblePlaystoreDebug` **ALL PASS**.
- **API 31 emulator (`SciR3Api31`, `emulator-5554` only; personal Xiaomi phone untouched):**
  - `Wave2NativeLosslessAndroidTest` (4-ABI pinned `libFLAC`/`FFmpeg`, **0 skips**): **6/6 PASS**.
  - `SignalTruthFlacRealPlaybackAndroidTest`: **5/5 strict PASS**.
  - `Wave2Fmt10OperationalPipelineAndroidTest`: **PASS** (`Wave2Tier2InstrumentQualificationTest`: honest hardware **SKIP**).
  - `SignalTruthR41LiveStatesCaptureTest`: **8/8 PASS** (11 PNGs incl. live ExoPlayer Neon Flow `state_10`/`state_11`).
  - `MiniPlayerHostNowPlayingIntegrationTest`: **36/36 cycles PASS**.
  - `AeroWavyMotionInstrumentedTest`: **6/6 PASS**.
  - `DiagnosticsLibraryIntegrityUiTest`: **3/3 PASS**.
  - `TramoCIntegrationVerificationTest`: **6/6 PASS**.
  - `SignalTruthR26VisualMatrixTest`: **15/15 configs (45 PNGs @ 480 dpi)** PASS.
- **QA05:** `fdroidReleaseRuntimeClasspath` (`1549` lines, **0** GMS/Firebase/Billing hits), `test_wave2_cyclonedx_schema.py` **8/8 OK**.
- **QA06 & CI 9/9:** Executed on exact final `HEAD` after commit/push on `master` (recorded in `scratch/st_r4_2_evidence/` and final report).

---

## 4. Honest Pending External / Physical / Owner Items

- Physical phone + USB DAC hotplug / bit-perfect oscilloscope validation (`BLOCKED_HARDWARE`).
- Physical `michi-link` receiver ACK telemetry for `RTP05`/`RTP06` (`BLOCKED_HARDWARE`).
- Owner visual acceptance of Signal Truth R4.2 captures (`PENDING_OWNER`).
- Independent legal/license review of `unreviewed` third-party dependencies for distribution (`PENDING_OWNER`).
