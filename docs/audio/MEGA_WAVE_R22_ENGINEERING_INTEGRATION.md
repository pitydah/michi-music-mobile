# Mega Wave R22 — Integración concreta Gemini → Michi

## Funcionalidad A: cuatro ejes de Signal Truth en UI productiva

- `SignalTruthFourAxisProjector` usa `AudioSignalObservation` filtrada por autoridad y el `SignalGraphUi` que ya muestra la cadena real. No inventa medidas de HAL/DAC.
- El componente Compose `SignalTruthFourAxisPanel` se monta DENTRO de `SignalGraphList` para conservar el scroll interno en pantallas pequeñas y accesibilidad por fila.
- Origen, DSP, conversión y frontera verificada se presentan por separado; un ReplayGain configurado no se eleva a aplicado; el RTP local no se eleva a recepción remota; igualdad de tasas no significa bit-perfect.
- Prueba JUnit: `SignalTruthFourAxisProjectorTest` (siete escenarios). Compilación offline con stubs como comprobación independiente; Gradle/Compose instrumentado pendiente.

## Funcionalidad B: importación CUE SAF con UTF-8/UTF-16 estricto

- `Wave2CueTextDecoder` acepta UTF-8 con/sin BOM y UTF-16LE/BE con BOM. Rechaza bytes truncados, sustituciones silenciosas, controles inesperados y entradas superiores a 256 KiB.
- Se enlaza directamente en `Wave2CueImportAction.readCuePreview`: todo CUE elegido por OpenDocument pasa por el decoder antes de resolver las referencias autorizadas mediante `Wave2CueOwnedQueuePolicy`.
- Mantiene la restricción de FILE a la cola local autorizada: el archivo CUE jamás autoriza abrir paths externos ni modificar la biblioteca por sí solo.
- Prueba JUnit: `Wave2CueTextDecoderTest` (cinco escenarios con parser real, incluido `../secret.flac`).

## Deuda que se reduce y lo que no se debe dar por terminado

- DT-AUD-022.RESUMEN4: `WIRED_CANDIDATE`, sin duplicar los editores y sin crear otra autoridad.
- DT-AUD-017.UTF16_SAF: `WIRED_CANDIDATE` y validación JVM del decoder/parser; queda pendiente validar permisos de SAF y UI Android.
- DT-AUD-010/011/018/019/024: semántica de verdad incorporada al resumen; no se cierran los tickets generales sin pruebas de hardware/flujo.
- DT-AUD-001/002: compilar proyecto completo en checkout real, pendiente. GitHub permanece sin modificaciones.

## Plan de pruebas de integración en repositorio completo

```bash
# En checkout limpio ac3e5b6... y después de aplicar SOLO R22:
./gradlew :player:testDebugUnitTest :app:testNormalDebugUnitTest :app:assembleNormalDebug :app:lintNormalDebug
# Escenarios UX: pantalla 320dp, fontScale 200 %, TalkBack; cambio local/RTP/host, seek, A→A.
# CUE: SAF UTF-16 con BOM, CUE UTF-8, permiso revocado, multi-file con rutas no autorizadas.
```

**No se ha ejecutado un APK completo ni se certifica hardware físico con estas pruebas offline.**
