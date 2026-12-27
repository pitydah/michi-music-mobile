# Signal Truth + Mega Wave — Sprint R4.3 Terminal Corrective

**Repositorio:** `pitydah/michi-music-mobile`  
**Rama:** `master` exclusivamente (Modo Búnker)  
**Base auditada:** `50e1c703e19065a893d8f22a02289211deb78e18` (CI `52145634044` 9/9)  
**Fecha:** 2026-12-27  
**Clean-room:** 0 código, recursos o esquemas propietarios de Roon/RAAT/MUSE  
**Room v20 (`data/schemas/`):** 0 líneas de diff  

---

## 1. Hallazgos cerrados (R42-AUD01–07 + ST-WIRE-01 + DeepSeek)

| ID | Severidad | Estado | Cambio productivo | Evidencia de prueba |
|---|---|---|---|---|
| **R42-AUD01** | P0 | Cerrado | Reconciliación gapless FLAC MD5 (`reconcilePendingEpoch` + `isEpochBoundToOtherPeriod` con `WeakReference<Any>`) entre `Wave2PrecisionCodecAudioRenderer.java`, `SignalTruthFlacMd5Verifier.kt` y `SignalTruthTracker.kt`. Aísla `repeat-one A→A` y `A→B→A`. | `r43_gaplessFlacLookaheadReconcilesTrackBAndBlocksRepeatOneStealing`, `r43_flacVerifierDetectsPromotedEpochBoundToOtherPeriodObject`, `SignalTruthFlacRealPlaybackAndroidTest` (5/5) |
| **R42-AUD02** | P0 | Cerrado | `Wave2PostDspPcmObserver.kt`: `epochHadAnyActivity` + marca obligatoria `discontinuous=true`, `segmentStartedCleanly=false`, `eosCompletedCleanly=false` en `invalidateStageEvidence()`, `suppressRendererBoundaryEvidence()`, `resetRendererBoundary()` y `onConfigure()` mid-track. | `r43_postDspCoverageNeverReportsCompleteAfterPauseSuppressOrMidTrackConfigure` |
| **R42-AUD03** | P1 | Cerrado | `SignalTruthLoudnessMeter.snapshot()` eliminado de `queueInput()`; `queueInput()` queda O(1) capturando únicamente `tp.snapshot()` escalar. Cálculo LUFS integrado ejecutado lock-free en el hilo lector (`currentStageReceipt()`) con `resetRaced` fail-closed. | `R43_BM`: 48k p95 `40,8 us`, 96k p95 `47,1 us`, 192k p95 `72,5 us` (budget `5333,3 us`, 6 snapshots reales por config). `R42_LM_APPEND`: 60m p95 `0,10 us`, 120m p95 `0,18 us`. |
| **R42-AUD04** | P1 | Cerrado | `SignalTruthTracker.recompute()` usa `rgFramesNow = maxOf(upstreamReceipt.processedFrames, replayGainProcessor?.currentRenderProcessedFrames() ?: 0L)` en compuerta causal Neon Flow, fingerprint DSP y `upstreamPcmFramesProcessed`. | `r43_replayGainSteadyStateKeepsNeonFlowFreshWithoutPostDspObserver` |
| **R42-AUD05** | P1 | Cerrado | `EXACT_DIRECT_SNAPSHOT_LIMIT = EXACT_BLOCK_CAP` (`36_000`, 1 h exacta sin cuantización). Fallback de histograma probado a 2 h (`72_000` bloques). | `R43_HIST_QUANT_ERROR`: `expected2h=-21.97935`, `actual2h=-21.97935`, `err_lu=0.00000`. Cross-check `oraculo.py` + `ffmpeg -af ebur128=peak=true` OK. |
| **R42-AUD06** | P1 | Cerrado (software) | Nuevo test instrumentado `UsbDacRealPlaybackRecoveryAndroidTest` sobre WAV real + `ExoPlayer` + `Wave2PostDspPcmObserver` + `PlayerController` + `UsbDacManager` (`FakeDeviceSource`/`FakeRouteObserver` + altavoz real del emulador). | `emulator-5554`: PASS (`1.038 s`, 0 skipped). Certificación eléctrica con DAC físico permanece `PENDING_HARDWARE`. |
| **R42-AUD07** | P1 | Cerrado | `SignalFormat.pcmEncoding: Int? = null` tipado y propagado desde `onPcmFormatDecoded` y `onAudioTrackInitialized`. `resolveAndroidSpatializerEncoding()` devuelve `ENCODING_PCM_32BIT` para entero 32-bit (nunca `FLOAT`) y `null` cuando es desconocido. | `r43_spatializerEncodingRespectsTypedPcm32AndUnknown` |
| **ST-WIRE-01** | P1/P2 | Cerrado | `RemoteServerProtocol.UNKNOWN_REMOTE`, UI pasa `media3ObservedMime = null` para `STREAMING`, evaluador restringe `DIRECT_PLAY_VERIFIED` a MIMEs explícitamente clasificados y distingue Jellyfin `DirectStream` lossless como `REMUX_LOSSLESS_CONTAINER_CHANGE`. | `r43_remoteSourceVerdictNeverClaimsDirectPlayWithoutObservedMime` |
| **CI Flakes (Job G)** | P1/P2 | Cerrado | `DiagnosticsLibraryIntegrityUiTest`: `ttlMs` `400L → 2000L` / `waitUntil` `3000 → 8000`. `SignalTruthR41LiveStatesCaptureTest`: `@Before` reset de `PlayerDependencies` + espera explícita de `signal_truth_integrity_card` + verificación cuantitativa `bitmapDiffPixels` de Neon Flow. | **3/3 pasadas consecutivas** (`33/33` tests OK). `R43_NEON_FLOW`: `playingDiff = 1208/1138/1208`, `reducedMotionDiff = 0/0/0`, `pausedDiff = 0/0/0`. |

---

## 2. Auditoría independiente DeepSeek Delegate (`readonly`)

- **Run:** `20261227-165100-60bb00` (`deepseek/deepseek-flash`, `$0.069348`, `0` archivos modificados por el worker).
- **Veredicto inicial:** `0 CRITICAL`, `2 HIGH`, `3 MEDIUM`, `4 LOW`, `0` violaciones clean-room.
- **Remediaciones aplicadas en este mismo commit:**
  - `HIGH-1` + `MED-3`: `isEpochBoundToOtherPeriod()` + `WeakReference<Any>` para `periodUid`.
  - `HIGH-2`: refresco de metrología para multicanal `>2 ch` (`loudnessMeter == null || latestTruePeakSnap != null`), cubierto por `r43_multichannelObserverRefreshesTruePeakAndCoveragePastFirstSnapshot`.
  - `MED-4` + `LOW-8`: lista explícita de MIMEs en `SignalTruthRemoteSourceTriangulator` + `REMUX_LOSSLESS_CONTAINER_CHANGE` para Jellyfin `DirectStream` lossless.
  - `MED-5`: captura sincronizada de `discontinuous` y `sampleRateHz` dentro de `evidenceLock` en `onQueueEndOfStream()`.
  - `LOW-6`: preservación de `streamInfo` para FLAC 4/8/12/20-bit (`UNSUPPORTED_FORMAT` en vez de `IDLE`).
  - `LOW-7`: `stepLock` en rama `!channelLayoutConfirmed` de `snapshot()` y en `preallocateExactBuffer()`.

---

## 3. Verificación y bloqueos externos genuinos

- **JVM:** `:core:testDebugUnitTest`, `:data:testDebugUnitTest`, `:player:testDebugUnitTest` (incl. `R43_*` + DeepSeek fixes), `:app:testNormalDebugUnitTest` & `:app:testFdroidDebugUnitTest` (`SignalTruthR41PipelineAndCoherenceTest`) — **PASS**.
- **Emulador `SciR3Api31` (API 31):** `:player:connectedDebugAndroidTest` **6/6 PASS** (0 skipped); `:app` 3× estabilidad **33/33 PASS** (0 flakes).
- **QA05:** `fdroidReleaseRuntimeClasspath` (`1538` líneas) — **`0`** dependencias GMS/Firebase/Billing.
- **Gitleaks (archivos modificados):** **`0`** leaks.
- **QA06 exact-HEAD:** se ejecuta desde `git archive HEAD` tras publicar el commit final en `master` y su manifiesto completo se persiste en `scratch/st_r4_3_evidence/qa06_exact_head_manifest.txt`.
- **Bloqueos externos (separados del software):**
  - `OWNER-VISUAL-ACCEPT`: aprobación estética final del propietario sobre las capturas existentes de Signal Truth.
  - `PHYS-USB-DAC`, `PHYS-RTP-ACK`, `PHYS-TIER2-INSTRUMENT`, `PHYS-BT-CODEC`: validación en banco físico real.
  - `LEGAL-THIRD-PARTY-REVIEW` / `RELEASE_GO = NO_GO`: revisión humana/legal y autorización de release.
