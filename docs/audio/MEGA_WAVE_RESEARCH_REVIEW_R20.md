# Mega Wave R20 — Contraste de la bitácora «gemini search.md» y deuda técnica

**21-11-2026 · Base de trabajo fija:** `master@ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`.
**Fuente primaria del aporte:** texto de investigación proporcionado por el usuario el 21-11-2026; se conserva aparte de los contratos efectivos.
**Política:** investigación externa, código base GitHub y parche candidato son tres niveles de evidencia distintos. Nunca declarar DONE/E2E por haber leído una fuente.

## 1. Reglas de admisión

- Antes de convertir una recomendación en fix, contrastar el diagnóstico contra el **candidato R19/R20**, NO únicamente contra GitHub base sin parche.
- Distinguir problema reproducible, hipótesis plausible, cambio ya presente en candidato y evidencia de DAC/Android aún no disponible.
- No habilitar USB Exclusive ni declarar `BIT_PERFECT` por una tasa nominal, CLOCK_VALID, respuesta UAC o contadores URB.
- No copiar protocolos privados RAAT/Roon ni código `driver/Felicity/` al proyecto; Roon es referencia conceptual, no contrato de interoperabilidad.
- Nunca atribuir recepción/decodificación/DAC remoto a un receipt que solo confirma envío UDP local.

## 2. Contraste con R19: hallazgo → dictamen verificable

| Afirmación del manuscrito | Estado al contrastar R19 | Evidencia y acción |
|---|---|---|
| Hot-unplug deja `STATE_READY` y no rearma AudioTrack | **Parcialmente atendido en candidato; NO cierre** | R19 `PlayerController.kt` usa `UsbHotplugRendererRecovery.reinitialize()` para Play autorizado aun si READY; falta Android real y comprobar finalización de la carrera, DT-AUD-003/004. |
| Carrera entre preferredDevice y prepare/play | **Hipótesis aún válida** | Revisión de APIs/render looper y trazas de dispositivo; los fences de R19 no demuestran ACK físico. |
| Falso speakerMismatch de un AudioTrack previo | **Plausible, no reproducido** | Falta traza con `audioTrackGeneration` y correlación al mismo evento; mantener DT-AUD-003/004. |
| Play de notificación sin gesto autorizado | **Política por resolver** | Distinguir comandos MediaSession emitidos por usuario de callbacks automáticos; DT-AUD-035. |
| `markInstrumentationDegraded()` irreversible hasta reiniciar servicio | **NO aplica literalmente al candidato R19** | `SignalTruthTracker.kt` incorpora flag `permanent` y `allowFreshInstrumentationForNextTrack()`; no equivale a recuperación dentro de la misma pista. DT-AUD-010 sigue ABIERTA. |
| Colisión A→A y receipts entre épocas | **Protegido parcialmente, falta E2E** | R19 tiene `SignalTruthPlaybackOccurrence`, mediaEpoch/queueEntryId y filtros de receipts; seek/flush/route real deben probarse. |
| UI `remember()` omite `streamSelectedBySession` | **Defecto confirmado en R19; corregido en R20** | La lambda invoca `resolveProvenance(...,streamSelectedBySession)` pero el selector no estaba en las keys del `remember`; agregar dependencia. |
| UI trunca evidencia física a una línea | **Defecto confirmado; corregido en R20** | `SignalTruthRouteOverview` deja que `certainty` ocupe múltiples líneas; TalkBack/fontScale requiere device test. |
| Nodo preamp es siempre CONFIGURED | **Confirmado como presentación conservadora, no falsedad de aplicación** | GraphProjector usa CONFIGURED; el candidato separa `currentRenderReceipt`; investigar qué porcentaje de usuario ve un ACK aplicado. |
| Media3 `AudioOutputProvider` requiere cuidado del camino Android existente | **Confirmado como riesgo de diseño** | Builder actual documenta `setAudioOutputProvider`; migración desde `setAudioTrackProvider` exige conservar route observer y detección del AudioTrack. |
| GitHub usa Media3 1.9.0 | **Confirmado en `gradle/libs.versions.toml` del commit base** | Firma exacta en versión fijada y build Android todavía pendientes. |
| Media3 issue #3329 prueba deadlock en PCM USB de Michi | **Extrapolación NO demostrada** | Issue #3329 describe TrueHD→MAT en Media3 **1.10.1**, no USB PCM con 1.9.0. Usarlo solo para diseñar pruebas de dominios de frames. |
| Android 14+ bit-perfect universal y confirmado por selección | **Incorrecto** | AOSP establece atributo opcional dependiente de AIDL HAL/OEM; capacidad, preferencia solicitada, ruta efectiva y PCM físico son evidencias separadas. |
| `decent-player` USBFS MIT / Felicity AGPL | **Confirmado en auto-declaración del proyecto; revisar NOTICE/dependencias antes de copiar** | `libs/` MIT, `driver/Felicity/` AGPL-3.0; no trasladar afirmaciones de bit-perfect del autor a todos los DAC. |
| UAC2 feedback 16.16 equivale a timestamp DAC | **NO** | Un feedback de tasa/framing no constituye posición de playout independiente; mantener `NO-GO` hasta trazas correlacionadas con frames consumidos en DAC. |
| SRC, gapless y TPDF pueden cablearse en orden propuesto | **Solo propuesta arquitectónica** | Media3 trimming y orden DSP real necesitan experimento para evitar doble recorte, conversiones ocultas y cambio de tasa del RTP. |
| RAAT/Quality Roll-up de Roon puede replicarse exactamente | **No aprobado** | Referencia UX; no usar categorías propietarias como certificación Android o endpoint remoto. |

## 3. Fuentes externas consultadas y límites

- Media3 DefaultAudioSink.Builder: https://developer.android.com/reference/androidx/media3/exoplayer/audio/DefaultAudioSink.Builder — el proveedor de AudioOutput y `setAudioTrackProvider` deprecado; comprobar compatibilidad con versión 1.9.0 **en build**.
- androidx/media #3329: https://github.com/androidx/media/issues/3329 — reporta transcodificación TrueHD→MAT en versión 1.10.1; caso distinto a PCM USB de Michi.
- AOSP Preferred mixer attributes: https://source.android.com/docs/core/audio/preferred-mixer-attr — BIT_PERFECT opcional según OEM/HAL; CTS y comprobación física por separado.
- decent-player: https://github.com/Ma145/decent-player — licencia y arquitectura declaradas por autor; no es validación independiente de Michi.
- Roon Signal Path (concepto): https://help.roonlabs.com/portal/en/kb/articles/signal-path — sin reutilización de protocolos internos ni clasificación física sin evidencia.

## 4. Ruta de verificación, no activación anticipada

1. G0 aplicar R20 completo en checkout `ac3e5b6...`, 38 archivos modificados + nuevos; no usar R19 antes.
2. G1 Media3 1.9.0 y Gradle real: tests en `:player`, APK normal y F-Droid, lint y pruebas Compose.
3. G2 hot-unplug: reproducir DAC conectado→desconectado→Play explícito en READY/IDLE y por notificación, comparar rearme R19 con baseline, sin autoplay.
4. G3 Signal Truth: snapshots de MediaSession/owner/queue/seek/route; A→B→A; no los datos previos tras reconexión; test UI para selector de transporte y texto con fontScale alto.
5. G4 USB: mantener NO-GO; comprobar API real de `AudioOutputProvider`, contabilidad por dominio y señal DAC independiente con laboratorio.
6. G5 UX/DSP: medir cadena real (ReplayGain→RTP tap→PEQ→Crossfeed→sink) y delimitar SRC, gapless y dither antes de activar cada uno.

**Regla inalterable:** esta revisión y el test estático R20 NO significan Android BUILT, E2E_VALIDATED ni DEVICE_CERTIFIED.
