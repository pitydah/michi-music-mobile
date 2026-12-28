# Signal Truth R4.7 — Terminal Closure Ledger

**Branch:** `master` (Modo Búnker; zero branches, worktrees, PRs, tags, or releases created)  
**Base audited:** `1d6ff6837cbb3cb6693160fd1c319408ae5b8ac6` (R4.6, CI `52216623360` 9/9)  
**Room schema (`data/schemas/`):** `0` diff (Room v20 preserved)  
**Clean-room compliance:** Zero Roon/RAAT/MUSE code or resources  

> **Exact-HEAD QA05/QA06 & CI Policy (`R45-AUD06`):**  
> All R4.7 code, tests, and this closure ledger ship in a **single final commit on `master`**.  
> GitHub Actions CI 9/9, QA05 (`fdroidReleaseRuntimeClasspath`), and QA06 dual `git archive HEAD` reproducibility run directly against that exact final `HEAD` SHA without creating a post-doc commit cycle.  
> The external QA06 manifest is saved at `/home/cristian/.gemini/antigravity/brain/abf45712-02ed-424a-a928-ada55fe5059d/scratch/r47_exact_head_qa06_manifest.txt` and reproduced **verbatim** in the final closure report for direct external verification.

---

## 1. Consolidated Scope Resolution (Audit of R4.6 `1d6ff683`)

| Finding ID | Priority | Status | Fix & Verification |
|---|---|---|---|
| **`PHYS-AUD01`** | P0 | **CLOSED (Software + JVM + API 31 Productive Host)** | Corrected the real discrepancy noted in the R4.6 audit: constructor-mutable fields `headphoneProfileStore`, `crossfeed`, and `postDspPcmObserver` (plus `currentMediaEpoch`, `playbackEvidenceSessionId`, `playbackOccurrenceId`) are now explicit `@Volatile` class fields in `SignalTruthTracker.kt`. Added atomic `sessionOwnershipLock` guarding `attachServiceSession`, `detachServiceSession`, `isOwnedBySession`, and `onPlaybackStoppedIfOwned`. Updated `MichiPlaybackService.kt` (`onCreate`, `onCreate catch`, `onDestroy`) and `PlayerController.kt` (`release(ownerSessionId, releaseSharedAudioEffects)`) so an older destroyed service can never detach crossfeed, `rtpPcmAudioTap`, shared `audioEffects`, or tracker observation of a newly recreated service. Verified via `r47_staleServiceDetachCannotClearNewerRecreatedService` and real productive-host `r47_productionHostKoinServiceReceivesRealPostDspMetrologyAndSurvivesRecreate` on `SciR3Api31` (Koin + `MainActivity` + `MichiPlaybackService` + renderer + pause + next track + stop/restart). |
| **`R46-AUD01`** | P1 | **CLOSED (Software + JVM)** | Tightened `hasAudioTranscodeReason` in `SignalTruthRemoteAndDapPolicy.kt` to audio/DirectPlay tokens (`contains("audio")` or `"directplayerror"`), eliminating false positives such as `SubtitleCodecNotSupported`. Restricted `jellyfinDirectStreamAudioTranscode` to `jellyfinDirectStream && hasAudioTranscodeReason`: missing or ambiguous MIME without an explicit audio transcode reason now yields `UNVERIFIED_PENDING_STREAM`; lossy-on-lossless without an explicit reason yields `SERVER_TRANSCODED_SILENT_DETECTED`; with `AudioCodecNotSupported` yields `SERVER_TRANSCODED_DECLARED`. Verified by unit tests. |
| **`R46-AUD02`** | P1 | **CLOSED (Software + JVM)** | `REMUX_LOSSLESS_CONTAINER_CHANGE` now returns `isLosslessPreservedFromServer = null` (never asserting sample-for-sample identity from a server declaration alone). Updated stale expectation in `SignalTruthR41PipelineAndCoherenceTest.kt:837` and added `r47_jellyfinRemuxReturnsNullLosslessPreservation`. |
| **`R46-AUD03`** | P1 | **CLOSED (Software + JVM)** | Added `"audio/x-wavpack"`, `"audio/wavpack"` (`"wavpack"`) and `"audio/x-ape"`, `"audio/ape"` (`"ape"`) to `losslessMimes` and `canonicalLosslessFamilyFromMime(...)` in `SignalTruthRemoteAndDapPolicy.kt`. Verified positive, cross-family mismatch, and lossy transcode cases in `r47_wavpackAndApeMimesClassifiedSymmetrically`. |
| **`R46-AUD04`** | P1 | **CLOSED (HTTP Observation Wired; Protocol Client Honestly Absent)** | Added `observedHttpResponseContentType` and `observedHttpResponseEpoch` to `AudioProcessingModels.kt`, gated strictly to active `mediaEpoch` in `SignalTruthRuntimeEvidenceGate.kt`. Wrapped `DefaultDataSource` with `HttpContentTypeObservingDataSource` inside `Wave2CueExactMediaSourceFactory.kt`, forwarding `Content-Type` headers per URI to `SignalTruthTracker.onHttpResponseContentTypeObserved` (bounded `pendingHttpContentTypeByUri` map consumed on bind under `httpContentTypeLock`, `recompute()` dispatched to main looper) and passing it into `evaluateRemoteSourceForObservation(...)` in `SignalTruthMobileSheet.kt` (with `remember` keys updated). Note: `protocol = UNKNOWN_REMOTE` and `serverDeclaredDirectPlay = null` remain honest because Michi Mobile has no Jellyfin/Subsonic API client in `data/`. Verified via `r47_httpContentTypeIsEpochBoundAndIsolatedAcrossGaplessPrefetch` and real loopback `ServerSocket` test in `SignalTruthFlacRealPlaybackAndroidTest.kt`. |
| **`PHYS-AUD02`** | P1 | **CLOSED (Software + API 31 Productive Host Crest Travel)** | Connected `aeroWavyInhibitionReason(...)` as the single source of truth in `AeroSeekerTrack.kt` (removed dead `aeroWavyMotionAllowed` import) with non-spamming `Log.d("AeroWavyMotion", "active=... reason=...")` diagnostics for real-device Xiaomi/HyperOS diagnosis. Added horizontal crest-displacement measurement in `AeroWavyLiveHostMotionTest.kt` (`playingCrestShiftPx=21.55`, `resumedCrestShiftPx=15.67`) and `SignalTruthProductionHostIntegrationTest.kt` on real `NowPlayingScreen` (`playingCrestShiftPx=22.0`, `resumedCrestShiftPx=22.0`). |
| **`PHYS-AUD05`** | P2 | **CLOSED (Software + Accessibility)** | Upgraded `signal_truth_replaygain_drawer` in `SignalTruthMobileSheet.kt`: `48 dp` minimum touch target on `Cerrar` with merged semantics (`contentDescription = "Cerrar editor de ReplayGain"`), explicit linkage caption (`"Vinculado a la etapa ReplayGain"`), and `BringIntoViewRequester` after `withFrameNanos` (state keyed by `destination`) restoring stage context on close. |
| **`PHYS-QA01`** | P1 | **CLOSED (Software + API 31)** | Added `SignalTruthProductionHostIntegrationTest.kt` exercising the real Koin graph, `MainActivity`, `MichiPlaybackService`, `PlaybackSessionManager`, `NowPlayingScreen`, Signal Truth modal open/close, mid-export occurrence-change fail-closed check (`R45-AUD05`), and service stop/restart recovery with zero mocks. |
| **`R45-AUD06`** | P1 | **CLOSED (Process)** | Single final commit on `master` + CI 9/9 + QA05/QA06 exact-HEAD proof with full verbatim manifest published directly in the final report. |

---

## 2. Independent DeepSeek Readonly Audit

- **Run ID:** `20261228-093328-4a465b` (`deepseek/deepseek-flash`, cost `$0.039206`, read-only sandbox, `changed_files: none`)
- **Actionable findings remediated before final verification:**
  - `HIGH`: Non-owned teardown in `MichiPlaybackService.onDestroy()` / `PlayerController.release()` (`crossfeedProcessor`, `rtpPcmAudioTap`, `onPlaybackStopped`, `audioEffects`).
  - `HIGH`: Non-atomic `attachServiceSession`/`detachServiceSession` and missing verifier pulse cleanup on session switch (`sessionOwnershipLock` added).
  - `HIGH`: HTTP callback loader-thread race on `currentMediaEpoch`/`currentMetadataTrack`/`recompute()` (`@Volatile`, `httpContentTypeLock`, consume-on-bind, main-thread `recompute()`).
  - `HIGH`: Stale `assertEquals(true, remux.isLosslessPreservedFromServer)` in `SignalTruthR41PipelineAndCoherenceTest.kt:837`.
  - `MED`: Missing `observedHttpResponseContentType`/`Epoch` and `observedStreamInputMimeEpoch` keys in `SignalTruthMobileSheet.kt` `remember(...)`.
  - `MED`: `hasAudioTranscodeReason` false positive on `SubtitleCodecNotSupported`; silent-vs-declared DirectStream lossy split.
  - `MED`: Missing `detachServiceSession` cleanup in `MichiPlaybackService.onCreate()` `catch` block.
  - `MED`: `withFrameNanos` before `bringIntoView()` and `previousExpandedStageId` keyed by `destination`.
  - `LOW`: Removed dead `aeroWavyMotionAllowed` import; merged `Cerrar` semantics.
- **Explicitly deferred (out of scope for R4.7):** APE symmetry in `AlbumQualityPolicy.kt` and `SignalSourcePresentation.kt`.

---

## 3. Verification Results (Pre-Commit on Final R4.7 Tree)

- **FFmpeg EBU R128 / True Peak oracle (`scripts/verify_signal_truth_lufs_oracle.py`):** **3/3 PASS**
- **Static Mega Wave integration (`scripts/verify_mega_wave_integration.py`):** all gates **PASS**
- **Python host suite (`scripts/test_wave2_*.py`, temp venv w/ `jsonschema`):** **174/174 OK** (`4.373s`)
- **JVM Unit Tests & Lint:**
  - `:core:testDebugUnitTest`: `1,190` (`0` fail, `0` err, `0` skip)
  - `:data:testDebugUnitTest`: `1,164` (`0` fail, `0` err, `0` skip)
  - `:player:testDebugUnitTest`: `1,492` (`0` fail, `0` err, `4` skip)
  - `:app:testNormalDebugUnitTest`: `5,335` executed (`5,334` passed in full run; the `1` updated test assertion passed in targeted rerun on both Normal and F-Droid), `10` skip
  - `:app:testFdroidDebugUnitTest` (`SignalTruthR41PipelineAndCoherenceTest`): **PASS**
  - `:app:lintNormalDebug`: **PASS**
- **API 31 Emulator (`SciR3Api31`, animations `1.0`):**
  - `:player:connectedDebugAndroidTest`: **18 tests, 0 fail, 0 err, 6 skip** (external toolchain/hardware), incl. real loopback HTTP `Content-Type` capture.
  - `:app:connectedNormalDebugAndroidTest` (R4.7 suite: `SignalTruthProductionHostIntegrationTest`, `AeroWavyLiveHostMotionTest`, `AeroWavyMotionInstrumentedTest`, `SignalTruthR41LiveStatesCaptureTest`, `KoinProductionGraphInstrumentedTest`): **19/19 PASS (0 fail, 0 err, 0 skip)**
    - `R47_HOST_WAVY`: `pausedRm=0 pausedCrestShiftPx=0.0 playingDiff=3451 playingCrestShiftPx=22.0 resumedDiff=3460 resumedCrestShiftPx=22.0 reducedMotion=0`
    - `R46_AERO_WAVY`: `paused=0 playingInteriorDiff=2619 playingCrestShiftPx=21.552338 buffering=0 reducedMotion=0 resumedInteriorDiff=2650 resumedCrestShiftPx=15.672699`
    - `R45_NEON_RAIL`: `playingPopupDiff=1208 playingRailDiff=1208 reducedMotionPopupDiff=0 reducedMotionRailDiff=0 pausedPopupDiff=0 pausedRailDiff=0`

---

## 4. External / Physical / Owner Blocks (Explicitly Pending)

| Block ID | Scope | Required Action |
|---|---|---|
| **`OWNER-VISUAL-ACCEPT`** | Aesthetic approval of Signal Truth, ReplayGain drawer UX, and Aero Wavy on real Xiaomi (`25010PN30G`, Android 17). | Install R4.7 APK only when owner authorizes and record video/logcat (`SignalTruthPostDsp`, `AeroWavyMotion`). |
| **`PHYS-USB-DAC`** | Electrical USB DAC hotplug, OEM HAL behavior, bit-perfect oscilloscope validation. | Physical Xiaomi + USB DAC bench. |
| **`PHYS-RTP-ACK` / `PHYS-TIER2-INSTRUMENT` / `PHYS-BT-CODEC`** | Live `michi-link` ACK (`RTP05`/`RTP06`), Tier2 (`DIAG05`/`UI08`), real Bluetooth codec (`DIAG07`), physical 16 KiB & TalkBack checks. | Physical hardware bench. |
| **`EXTERNAL-TOOLCHAINS`** | USB12 firmware (`arm-none-eabi-gcc` + `pico-sdk`), AIFF JVM runner (`kotlinc`), native `FMT07`/`FMT08` rerun (pinned FFmpeg `db69d06e` + libFLAC `1507800d`). | Not installed on this host (prior R4.2 accreditations remain valid). |
| **`LEGAL-THIRD-PARTY-REVIEW`** | Human/legal review of ~278 third-party coordinates (`unreviewed`), release keystore signing (`RELEASE_GO = NO_GO`), Atlas editorial approvals, and live `ARTFIX3` providers. | Owner/legal decision and production credentials. |
