# Mega Wave R24 — absorción de propuestas Gemini Bloques 11 y 12

**22-11-2026 | Base GitHub solo lectura:** `master@ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`.
**Artefactos canónicos:** mismo Plan y Patch de Drive que en R23; únicamente cambia la revisión interna.

## Resuelto como código de integración R24

- **BLOQUE-11 | ADAPTADO_EN_R24:** se declaran los leases de `AudioTrack` y se corrige el `intentGeneration` del commit de recuperación en `PlayerController`; se marca la colección de Flow como `@kotlin.OptIn(FlowPreview::class)`; se reubica el paquete de `SignalTruthR23ConsolidatedRegressionTest` a `:app`. La corrección conserva el registro original de instancias Media3, sin introducir un segundo sink.
- **BLOQUE-12 / DT-AUD-035, 027 | ADAPTADO_EN_R24:** `Wave2MediaSessionPlayGatePlayer` envuelve el ExoPlayer **solo dentro de `MediaLibrarySession`**. Los comandos directos `play()` y `setPlayWhenReady(true)` de MediaSession pasan por clasificación de su `ControllerInfo`; null, controlador desconocido, handoff en curso o owner remoto no autorizan altavoz tras hot-unplug. Se invoca `UsbDacManager.recoverToSpeakerAfterManualPlay()` **sin argumentos**, método existente del baseline, que activa el mismo rearme protegido por epochs de `PlayerController`.
- **BLOQUE-12 / DT-AUD-034 | ADAPTADO_EN_R24:** `AudioTrackAudioOutputProvider` incorpora el buffer PCM objetivo 500–750 ms para disminuir underruns en algunos OEM; se conserva un único proveedor y registro de generación.
- **BLOQUE-12 / DT-AUD-032 | ADAPTADO_EN_R24:** `Wave2Tier2SessionExclusions` mantiene todas las frecuencias fallidas durante una conexión USB. `UsbDacManager.markTier2RateRejectedForSession` limpia la preferencia HAL **sin borrar** el conjunto de tasas rechazadas; se revoca al perder físicamente el DAC. No activa por sí sola Tier 2 bit-perfect; la integración de negociación real continúa en R25.
- **BLOQUE-12 / DT-AUD-037 | PENDIENTE_LOCAL_O_HW:** el kernel/USB Host solo ofrece estimaciones del lado host; el nombre de un contador no demuestra playout físico del DAC. Se mantiene USBFS NO-GO, pendiente del prototipo y del laboratorio externo.

## Comprobaciones y frontera

- `bash scripts/verify_mega_wave_r24_play_gate_jvm.sh` compila los contratos Kotlin reales de Play, el guard de MediaSession y la tabla de exclusiones con stubs Media3 aislados; ejecuta 13 comprobaciones de comportamiento y 9 verificaciones de conexión de producción.
- La prueba JVM **no** sustituye el build Android ni certifica la recuperación USB física. Probar comandos directos MediaSession en API 33–36, focus, notificaciones reales y varios DACs sigue siendo la siguiente tarea de ingeniería.
- `scripts/verify_mega_wave_audio_scope.py <patch>` valida que el parche acumulativo R24 siga limitado a audio y no introduzca Artist Enrichment ni metadata editorial.
- GitHub no se modifica. Aplicar solo el parche maestro R24 sobre el commit base fijado, nunca como delta encima de R23.
