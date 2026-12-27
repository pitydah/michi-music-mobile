# Sprint R4.1 — Convergencia Operativa Signal Truth + Mega Wave

**Base:** `f3d006c6dbd4eed7b8981fd977ff0605a84ba80a` (Signal Truth R3.1, CI `52039754930`, 9/9 `success`)  
**Rama:** `master` (Modo Búnker absoluto — cero ramas nuevas, worktrees, PRs, tags, releases o force-push)  
**Clean-Room:** 100 % implementación original basada en estándares abiertos públicos (ITU-R BS.1770-5, EBU Tech 3341, RFC 9639, RFC 3550, APIs públicas Android SDK, Media3 1.9.0, WCAG 2.2) + identidad Aero R1.5. Verificado por auditoría independiente de solo lectura (`deepseek-delegate` `20261227-101404-a6b5a4`): **cero** código, recursos, esquemas o marcas propietarios de Roon/RAAT/MUSE en fuentes productivas.  
**Esquemas Room:** `0` líneas de diff en `data/schemas` (`ArtistEnrichmentCacheDatabase` v20 y `MichiDatabase` v15 intactos).

## Arquitectura de 5 capas conectada en producción

`1. PCM observado` → `2. Metrología de audio (True Peak, LUFS, FLAC MD5)` → `3. Evidencia por sesión (SignalTruthOwnerKey, mediaEpoch, trackKey, cobertura, clase epistémica, timestamp)` → `4. SignalTruthTracker (fuente única de verdad, frescura 500 ms local PCM / TTL RTP emisor, snapshot inmutable)` → `5a. Signal Truth UI` & `5b. Exportación técnica (SignalTruthDiagnosticsExporter)` consumiendo exactamente el mismo snapshot filtrado por `SignalTruthRuntimeEvidenceGate`.

## Cambios principales implementados

1. **Metrología científica (`player/.../metrology/`):**
   - `SignalTruthTruePeakMeter.kt`: política `X4` (≤48 kHz), `X2` (≤96 kHz), `SAMPLE_PEAK_ONLY` (>96 kHz, anulando True Peak en modo muestra); `flush()` idempotente sin inflar `framesObserved`; `snapshot()` O(1).
   - `SignalTruthLoudnessMeter.kt`: `channelLayoutConfirmed = channelCount <= 2` (`SIN_DATOS` fail-closed para >2ch no confirmado); `lastIntegratedLufs` cacheado con `snapshot()` O(1) sin bucle `log10()` por buffer; comparaciones lineales exactas de gates BS.1770 y validación finita no negativa de pesos.
   - `SignalTruthFlacMd5Verifier.kt`: `Status.UNSUPPORTED_FORMAT`, `attachPulse()`, `feedAcceptedPcmContainer()` (16-bit, 24-bit packed, 24-in-32 con guarda estricta LSB == `0x00`, 32-bit), `finishAtEos()` separando desajuste de bytes como `NOT_COMPLETE`; propagación de `activeMediaEpoch` y `activeTrackKey` en **todos** los constructores `Result` (EOS, error, unsupported, incomplete).
2. **Pipeline en vivo 5 capas (`player/` & `core/`):**
   - `Wave2PostDspPcmObserver.kt`: trim solo de prefijo (`mixedHistoryFrames`), escaneo PCM + FIR/biquad **fuera** de `synchronized(evidenceLock)`, omisión de `loudnessMeter` cuando `ch > 2`, `onQueueEndOfStream()` con fence de evidencia, pulso reactivo 250 ms y `mediaEpoch` coherente.
   - `Wave2PrecisionCodecAudioRenderer.java`: override `onOutputFormatChanged(Format, MediaFormat)` fail-closed (sin fallback a `format.pcmEncoding` fuente; ausencia de `KEY_PCM_ENCODING` en `MediaFormat` no nulo → PCM16 según contrato Android), `AudioSink.WriteException` → `markNotComplete`, `flacInitialBufferPos` para reintentos parciales, reutilización de `periodKey` para `pendingFlacTrackKeyByOffset`. **Fix crítico detectado en emulador API 31:** se eliminó la activación ansiosa de FLAC MD5 en `onStreamChanged()`; `onPositionReset()` marca `NOT_COMPLETE` únicamente cuando el stream ya comenzó a decodificarse (`activeFlacStreamOffsetUs != Long.MIN_VALUE`), y durante el enable inicial solo invalida `atStart` cuando `offsetUs != positionUs`.
   - `SignalTruthTracker.kt`: monotonicidad estricta `>` por etapa (`lastPostDspFrames`, `lastUpstreamFrames`, `lastPeqFrames`) usando timestamps del productor; captura de `previousFlacTrackKey` **antes** de limpiar identidad en `clearPlayback()`, `onMediaItemTransitionPending()` y `onTrackChanged()`, permitiendo carreras gapless A→B y aislando repetición A→A.
   - `MichiPlaybackService.kt`: `signalTruthPcmPulse.pulses.sample(150L)` (sin inanición de `debounce`).
   - `PlayerController.kt`: vinculación de `renderer.flacMd5Verifier` (y `null` en ambos fallbacks).
   - `SignalTruthRuntimeEvidenceGate.kt` & `SignalTruthDiagnosticsExporter.kt`: filtrado fail-closed simétrico (23 líneas exportadas incluyendo `post_dsp_loudness_state` y `rtp_receiver_jitter=not_observed_from_mobile`).
3. **UI, accesibilidad y Neon Flow (`app/`):**
   - `SignalTruthFourAxisPanel.kt`: eliminados textos fijos (`"Sin observación activa"` / `"Sin verificación activa"`); muestra en vivo Sample Peak, True Peak, M/S/I LUFS, cobertura y los 8 estados `SignalFlacIntegrityStatus` con `LiveRegionMode.Polite`, `LocalTextStyle.current.merge(tnum)` y overrides TalkBack.
   - `SignalTruthMobileSheet.kt`: corrección del estrobo de 1 Hz en `MICHI_STREAM` (usa `currentSenderSample.active` con TTL RTP 3000 ms en lugar de corte PCM de 500 ms), `navigationBarsPadding()` fuera de `maxPopupHeight`, borde/fondo `highContrast` en `modeControlsPanel`, auto-scroll al abrir selector de modo, degradado superior solo con `scrollState.value > 0`, `stateDescription` de `ModeSelectorPill` condicionado a `modeAuthorityAvailable`, `heading()` en encabezados, switch TPDF deshabilitado en PCM32 observado y `contentDescription` ampliado en `Switch`.
   - `Wave2SignalTruthBackendSection.kt`: `LiveRegionMode.Polite` en interrupción USB / sonda / consulta BT / matriz, `clearAndSetSemantics` en chevrons decorativos, `contentDescription` en controles, `Arrangement.spacedBy(8.dp)` en pares de botones, `encLabel` en lugar de entero raw, `tnum` vía `merge` y contraste alto.
4. **Mega Wave Fase 3 (toolchains temporales fuera del repo en `/tmp/michi_mw_toolchains/`):**
   - **Fix real en `scripts/wave2-source-commit-ref/usb_descriptors.c:89`:** `TUD_AUDIO_DESC_STD_AS_ISO_FB_EP` requería 3 argumentos en TinyUSB 0.17+ (`MW2P_EP_AUDIO_FB, CFG_TUD_AUDIO_FUNC_1_EP_FB_SZ_FS, 0x01`).
   - **USB12 Pico RP2040 (`arm-none-eabi-gcc 13.3.1` + `pico-sdk 2.1.1`):** `.elf` (`696,676 B`, SHA-256 `c36ada52855bfaa111d6da4beb3c68300a39a86784c3348be627096d54bb28c4`), `.uf2` (`52,736 B`, SHA-256 `87c2e2a9473a957ab602632b9aa74c83f3b2b9f62eb7b104d62701220269bf23`), `.bin` (`26,312 B`).
   - **`kotlinc 2.1.20` (`FMT10` AIFF):** `scripts/mega-wave-aiff-jvm/run.sh` PASS (`AIFF_OFFLINE_TESTS=57/57`, `PLAYER_TESTS=8/8`, `149` casos).
   - **`libFLAC` (`1507800d...`) + `FFmpeg` (`db69d06e...`) 4 ABIs (`NDK 27.0.12077973`):** compilados y probados en emulador API 31 sin skips (`Wave2NativeLosslessAndroidTest` 5/5 PASS).
5. **Nuevas pruebas y correcciones de pruebas:**
   - `SignalTruthFlacRealPlaybackAndroidTest.kt`: reproducción real RFC 9639 `.flac` (`valid` → `MATCH` + True Peak/frames en vivo, `corrupt` → `MISMATCH`, `zero` → `NO_REFERENCE`).
   - `SignalTruthR41LiveStatesCaptureTest.kt`: 7/7 tests, 9 PNGs en vivo (`TP/LUFS`, `FLAC MATCH/MISMATCH/VERIFYING/NOT_COMPLETE`, `192kHz SAMPLE_PEAK_ONLY`, evidencia expirada, stream remoto no confirmado, alto contraste + RTL).
   - `SignalTruthR41PipelineAndCoherenceTest.kt`: pipeline 5 capas + simetría ST-R13 + transición A→B + carrera gapless A→B / aislamiento repeat-one B→B + 7 estados Neon Flow + benchmark RT (`mean=60.4 µs, p99=184.8 µs, budget=5333.3 µs`).
   - `SignalTruthUsbOperationalRecoveryIntegrationTest.kt`: aserciones deterministas incondicionales sobre `UsbDacManager` + `SignalTruthTracker` + `AudioRouteObserver`.
   - `scripts/mega-wave-gapless-jvm/native/run.sh`: stubs actualizados para `beginTrack(byte[], boolean, long, String)` y `Wave2PeriodGainRegistry.Key`.

## Verificación ejecutada

- **Host / Python:**
  - `scripts/mega-wave-gapless-jvm/native/run.sh`: **`WAVE2_NATIVE_GAPLESS=2620/2620 PASS`**, **`WAVE2_PRECISION_PCM=PASS checks=625`**.
  - `scripts/wave2-source-commit-ref/run_host.sh`: **`4194/4194`**, **`1185/1185`**, **`32/32 PASS`**.
  - `scripts/verify_mega_wave_integration.py`: **100 % PASS**.
  - `tools/check_settings_architecture.py`: **PASS**.
  - `test_wave2_*.py` (venv `/tmp/michi_qa_venv`): **174/174 OK** (incl. `test_wave2_cyclonedx_schema.py` **8/8 OK**).
- **JVM / Lint / Debug Builds (Gradle):**
  - `:core:test`, `:player:testDebugUnitTest`, `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:app:testPlaystoreDebugUnitTest`, `:app:lintNormalDebug`, `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, `:app:assemblePlaystoreDebug`: **`BUILD SUCCESSFUL`**.
  - Re-ejecución `:player:testDebugUnitTest` tras fix de `onPositionReset`: **`BUILD SUCCESSFUL`** (`20s`).
- **Emulador API 31 (`SciR3Api31`, `emulator-5554` únicamente; Xiaomi `26dfb91d` intacto):**
  - `:player:connectedDebugAndroidTest` (con `-PmichiNativeLosslessRoot` + `-PmichiNativeLosslessCorpus`):
    - `SignalTruthFlacRealPlaybackAndroidTest`: **PASS** (`2.292s`).
    - `Wave2Fmt10OperationalPipelineAndroidTest`: **PASS** (`1.03s`).
    - `Wave2NativeLosslessAndroidTest`: **5/5 PASS (0 skips!)**.
    - `Wave2Tier2InstrumentQualificationTest`: **SKIPPED** (requiere instrumento físico).
  - `:app:connectedNormalDebugAndroidTest`:
    - `MiniPlayerHostNowPlayingIntegrationTest` (36 ciclos reales): **PASS** (`32.497s`).
    - `AeroWavyMotionInstrumentedTest`: **6/6 PASS**.
    - `DiagnosticsLibraryIntegrityUiTest`: **3/3 PASS**.
    - `TramoCIntegrationVerificationTest`: **6/6 PASS**.
    - `SignalTruthR41LiveStatesCaptureTest`: **7/7 PASS** (`9` PNGs).
  - `SignalTruthR26VisualMatrixTest` (`320, 330, 360, 393, 480 dp` × `1.0x, 1.5x, 2.0x`, `480 dpi` exacto): **15/15 configs PASS, 45/45 PNGs** + 2 clips (`aero_wavy_r41.mp4`, `signal_truth_r41.mp4`). Emulador restaurado y cerrado limpiamente.
  - Inspección visual directa de 12 PNGs representativos (`393dp 1.0x` R/A/D, `320dp 2.0x` R/A/D, `480dp 1.0x` R, `live_states` TP/LUFS, FLAC `MATCH`/`MISMATCH`, `192kHz SAMPLE_PEAK_ONLY`, `high_contrast RTL`): sin solapamientos, sin recortes ni unidades partidas.
- **QA05:** `fdroidReleaseRuntimeClasspath` (1525 líneas): **0 deps GMS/Firebase/Play Billing**; `test_wave2_cyclonedx_schema.py` **8/8 OK**. Revisión humana de licencias `unreviewed` permanece pendiente.
- **Auditoría independiente DeepSeek (`deepseek-delegate --mode readonly`, run `20261227-101404-a6b5a4`, `deepseek/deepseek-flash`, `$0.054054`):**
  - 5/5 áreas **PASS** (0 CRITICAL, 0 HIGH, 0 MEDIUM).
  - 1 observación **LOW** no bloqueante registrada para seguimiento: en `SignalTruthMobileSheet.kt:1832-1852`, cuando el PCM observado es 32-bit y `tpdfEnabled == false`, el switch TPDF aparece deshabilitado sin texto explicativo específico en `statusOverride`.

## Veredictos honestos separados

- `ST_R4_1_SOFTWARE_GO`: sujeto a CI 9/9 `success` y `QA06` sobre el SHA final en `master`.
- `ST_PHYSICAL_GO = BLOCKED_HARDWARE`: sin validación física en teléfono real, DAC USB físico, Bluetooth A2DP/LE, TalkBack físico ni banco RP2040 / instrumento Tier 2.
- `ST_VISUAL_GO = PENDING_OWNER`: aprobación estética final de `Signal Truth` corresponde al propietario (45 PNGs + 9 estados en vivo + 2 clips generados).
- `QA05_LEGAL_GO = PENDING_REVIEW`: `0` deps propietarias en F-Droid y esquema CycloneDX 1.5.1 válido; revisión legal/licencias de coordenadas `unreviewed` pendiente.
- `RELEASE_GO = NO_GO`: sin publicación ni activación de flags experimentales de distribución.
