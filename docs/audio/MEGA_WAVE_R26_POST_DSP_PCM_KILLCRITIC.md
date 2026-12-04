# Mega Wave R26 — Signal Truth: medición PCM pos-DSP en el inspector Aero

**Corte:** 2026-11-22. **Base del parche:** `master@ac3e5b6e4a17979bb03380e9e7511bf56dc4c315` (GitHub solo lectura). **Trabajo:** ST-UX-KC-05 / DT-AUD-011/016 y preparación de ST-UX-KC-06.

## Flujo ejecutado como código candidato

`Wave2PostDspPcmObserver` (después de Crossfeed en el pipeline local) → `SignalTruthTracker` (mismo tracker productor de `AudioSignalObservation`) → `DspPipelineStatus` (campos nulos/cero por defecto) → `SignalTruthEvidenceStage.POST_DSP_PCM` (recibo independiente y TTL 3 s) → `SignalTruthRuntimeEvidenceGate.filterForVisibleQueue` (servicio, época, fuente, fila exacta y recibo PCM anterior) → `SignalTruthGraphProjector` (solo destino LOCAL, antes de AudioTrack) → **`SignalTruthMobileSheet` existente**.

No se creó un segundo popup, store de preferencias, gráfico DSP ni autoridad de Play. El diseño KILLCRITIC conserva la superficie Aero Smoked, una sola ruta, expansión única, ajustes rápidos originales, estados Declarado/Configurado/Observado/Sin verificar y navegación original de Now Playing.

## Reglas contra observaciones falsas

1. La época lógica de reproducción y la revisión interna de `flush` del observador son distintas; un `flush` invalida muestras viejas pero los frames siguientes siguen perteneciendo a la misma pista hasta `beginMediaEpoch`.
2. `SignalTruthTracker` invalida la medición al detener/pausar, degradarse la instrumentación, cambiar pista u observar una nueva ruta. No exporta datos si faltan owner local, fuente, ocurrencia de cola, decoder receipt de época o timestamp monotónico fresco.
3. El nuevo recibo `POST_DSP_PCM` usa `PCM_PROCESSOR` como autoridad, una caducidad máxima de **3.000 ms** y un identificador de `SignalTruthEpoch`; es **distinto** de `DSP_APPLIED`, `ANDROID_AUDIO_TRACK` y `RTP_RECEIVER`.
4. El filtro público exige recibo POST_DSP de la sesión vigente **y** recibo independiente `PCM_PROCESSOR` de decodificación y la misma marca temporal que los campos de medidas. Un cambio de fila, servicio, propietario, época o expiración vacía **todas** las mediciones pos-DSP.
5. El grafo muestra **«PCM después del DSP»** únicamente para `LOCAL` y solo cuando el filtro permite OBSERVED: pico **desde inicio de época** en dBFS, frames procesados y cantidad de muestras float no finitas. No se afirma clipping físico ni bit-perfect. En `MICHI_STREAM`/`REMOTE_HOST` no se atribuyen estas medidas a receptor ni DAC remotos.
6. El pico de ventana corta no se muestra como lectura continua porque `consumeWindowSnapshot()` lo vacía al leer. El pico de época conserva una interpretación reproducible; caduca como observación actual en 3 s.

## QA real y pendiente

- `bash scripts/verify_mega_wave_r26_post_dsp_jvm.sh`: compila y ejecuta las fuentes Kotlin **reales** del observador y de la política de evidencia, con stubs aislados de modelos/Android/Media3. Incluye los tests JUnit de `SignalTruthRuntimeEvidenceGateTest` y `Wave2PostDspPcmObserverTest`. Es validación de **código aislado**, no build Android ni reproducción física.
- `SignalTruthR26PostDspGraphTest.kt`: añade tests de la presentación local, orden anterior a AudioTrack, ausencia de evidencia en RTP/HOST y rechazo de recibos caducados o ajenos. Estos tests deben ejecutarse mediante `:app:testNormalDebugUnitTest` en checkout Android real; no cuentan como PASS si Gradle no corrió.
- `SignalTruthR26VisualMatrixTest.kt`: test Compose instrumentado del popup funcional. No dibuja una UI falsa, ni reemplaza `SignalTruthMobileSheet`; verifica una sola ruta y no muestra PCM sin recibo. Puede guardar capturas PNG con etiqueta de anchura/escala.
- `bash scripts/verify_mega_wave_r26_visual_avd.sh`: preparado para ejecutar 12 combinaciones **320/360/393/480 dp × fuentes 100/150/200%** en AVD real, 24 PNG por dos estados de prueba. Requiere `adb`, Gradle y APK de test; `NOT_RUN` hasta disponer del entorno. Capturas y semántica automáticas NO sustituyen recorrido manual TalkBack, contraste alto, desempeño en hardware ni comprobación física DAC.

## Fronteras que siguen pendientes

Gradle Kotlin/AGP/Media3 integral en checkout auténtico, pruebas Compose de 12 celdas, TalkBack con hardware, reproducción USB→altavoz, métricas en condiciones OEM reales, interop con Michi Stream y decisión USBFS NO-GO. No se adelantan porcentajes E2E sin ejecutar esos gates. La matriz R26 queda como nueva orden de trabajo en Mega Plan y `deuda_tecnica.md`.
