# Signal Truth + Mega Wave — Sprint R4.4 Final Software Closure

**Repositorio:** `pitydah/michi-music-mobile`  
**Rama:** `master` exclusivamente (Modo Búnker — cero ramas, worktrees, PRs, tags o releases)  
**Base auditada (R4.3):** `3f61f0c46e3363608d7553266aa44231ed40a947` (CI `52165355799` **9/9 `success`**; QA06 `QA06_BIT_IDENTICAL=TRUE`, `272,026,990 B`, SHA-256 `010cd90ad3ce2e22622be20737c9e6c01706984738e873ad5f6218aece31b3df`)  
**Fecha:** 2026-12-27  
**Clean-room:** 0 código, recursos o esquemas propietarios de Roon/RAAT/MUSE  
**Room v20 (`data/schemas/`):** 0 líneas de diff  

---

## 1. Brechas de software cerradas en R4.4

1. **DeepSeek `LOW-9` / `MED-5` — Cero asignación perezosa en hilo de audio (`SignalTruthLoudnessMeter.kt`)**
   - `exactBlockEnergies` se preasigna en construcción cuando `channelLayoutConfirmed == true`.
   - Cuando `channelLayoutConfirmed == false`, `processFrame()` y `preallocateExactBuffer()` retornan inmediatamente: cero biquads y cero asignación de 288 KB incluso tras >400 ms de audio.
   - Evidencia: `r44_loudnessMeterPreallocatesExactBufferAtConstructionOnlyWhenLayoutConfirmed`.

2. **`ST-WIRE-01` E2E — MIME de entrada de stream observado ligado a ocurrencia**
   - Nuevo `SignalTruthObservedStreamMimeTracker.kt` (aislamiento `WeakReference<Any>`, `reconcilePendingEpoch`, rechazo de epochs inferiores `< lastBoundEpoch`, `SignalTruthReactivePulse`).
   - Cableado en `Wave2PrecisionCodecAudioRenderer.java` (incluyendo marcadores `michi-native-lossless/v2/alac/` y `v2/flac/`, activación en `processOutputBuffer()` para streams no-FLAC y consumo en offsets repetidos sin activar `experimentalEnableProcessedStreamChangedAtStart()` fuera de `epochSink`), `PlayerController.kt`, `SignalTruthTracker.kt`, `AudioProcessingModels.kt`, `SignalTruthRuntimeEvidenceGate.kt` (normalizado + fail-closed por epoch/PCM) y `SignalTruthMobileSheet.kt`.
   - Evidencia: `r44_observedStreamMimeDetectsSilentTranscodeAndIsolatesTrackTransitions` y `r44_observedStreamMimeTrackerIsolatesPeriodsRejectsLowerEpochsAndClears`.

3. **Frontera gapless FLAC MD5 real (stock MediaCodec + nativo) y preservación de `MATCH` en lookahead**
   - `Wave2PrecisionCodecAudioRenderer.activateFlacStreamForOffset()` finaliza el predecesor con `finishAtEos()` tanto para MediaCodec stock como para FLAC nativo proyectado.
   - `SignalTruthFlacMd5Verifier.kt` conserva `previousBoundResult` + `resultForOccurrence()` para que la pista `A` mantenga su `MATCH` propio mientras `B` decodifica en lookahead, sin permitir jamás contaminación cruzada.
   - `SignalTruthTracker.recompute()` consulta `resultForOccurrence()` cuando hay ocurrencia vinculada.
   - Evidencia en emulador `SciR3Api31` (API 31) — **9/9 PASS, 0 skipped**:
     - `realGaplessPlaylistABReconcilesTrackBMd5ThroughWave2Renderer` (`1.056 s`): `A == MATCH`, `B (zero MD5) == NO_REFERENCE`, `observedStreamInputMime == "audio/flac"`.
     - `realGaplessRepeatOneIsolatesFirstAndSecondOccurrenceThroughWave2Renderer` (`4.087 s`): ocurrencia 2 finaliza `MATCH` en epoch `311`, `observedStreamInputMime == "audio/flac"`.
     - `realWavPlaybackUsbDetachSafePauseAndAuthorizedResumeEmitsNewPcmFrames` (`1.081 s`): asentamiento de buffer en vuelo tras pausa, cero autoplay en selección de destino, reanudación real con nuevos frames PCM.
     - `Wave2Fmt10OperationalPipelineAndroidTest` (`1.052 s`): PASS.

4. **Auditoría independiente DeepSeek Delegate (`readonly`)**
   - **Run:** `20261227-180044-7379c0` (`deepseek/deepseek-flash`, `$0.068048`, `0` archivos modificados por el worker, `0` violaciones clean-room).
   - Remediados todos los hallazgos accionables: `HIGH-1` (`v2/alac` & `v2/flac`), `HIGH-2` (activación MIME en offset repetido), `HIGH-3` (`lastBound*` monótono + rechazo `< lastBoundEpoch`), `HIGH-4` (`experimentalEnableProcessedStreamChangedAtStart()` condicionado a `epochSink != null` + activación desde `processOutputBuffer()`), `MED-5` (early-return en `!channelLayoutConfirmed`), `MED-7` (`SignalTruthReactivePulse` en tracker MIME), `MED-9` (`B` con MD5 cero + test aislado del tracker) y `LOW-11` (normalización en gate).

5. **Suite Python host de Mega Wave (incl. CycloneDX 1.5.1)**
   - En venv aislado temporal con `jsonschema`, `cryptography` y `packaging`: **`174/174 OK`** (`test_wave2_cyclonedx_schema.py` **`8/8 OK`** en `0.041 s`).
   - `verify_mega_wave_integration.py`: PASS (`12/12`); `check_settings_architecture.py`: PASS; `tools/atlas`: `25/25 OK`.

---

## 2. Bloqueos genuinos no solucionables en software (separados)

- **`OWNER-VISUAL-ACCEPT`:** aprobación estética final del propietario sobre las capturas y videos de Signal Truth.
- **`PHYS-USB-DAC`, `PHYS-RTP-ACK`, `PHYS-TIER2-INSTRUMENT`, `PHYS-BT-CODEC`:** certificación física en Xiaomi con DAC USB real, receptor `michi-link`, auriculares Bluetooth e instrumento Tier2 (requiere hardware físico).
- **`EXTERNAL-TOOLCHAINS`:** `arm-none-eabi-gcc` / `pico-sdk` (firmware USB12) y `kotlinc` (runner AIFF) no están instalados en el host actual; pines nativos FFmpeg/libFLAC fueron verificados en R4.2.
- **`LEGAL-THIRD-PARTY-REVIEW` / `RELEASE_GO = NO_GO`:** revisión humana/legal de dependencias QA05 y autorización explícita de publicación.
