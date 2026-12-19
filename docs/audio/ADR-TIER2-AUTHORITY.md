# ADR-TIER2 — Autoridad independiente y admisión audible de laboratorio

Fecha: 2026-12-19 (OC-10). Estado: **POLÍTICA DE SEGURIDAD VIGENTE / ESCUCHA NO AUTORIZADA**.

## Contexto

- `AndroidTier2PlatformMixerPort`, `Wave2Tier2OwnerRuntime`, `Wave2Tier2LabEntry`, `Wave2Tier2InstrumentProvision` y `Wave2SwitchingAudioOutputProvider` existen en `player/src/main/java/org/michimusic/player/wave2/`.
- `Wave2Tier2InstrumentProvision` mantiene el gate de distribución en `false`; no hay provisión firmada ni autoridad/atenuación independiente acreditada en este entorno.
- `Wave2Tier2UiControls` y `UsbDacMixerControls` muestran diagnóstico/consentimiento/expiración y readback HAL, pero una preferencia HAL observable (`MIXER_BEHAVIOR_BIT_PERFECT` o equivalente) no equivale a salida audible confirmada ni a autorización de escucha.
- El C06.2/C06.3 exige además separar entrega USB/URB de playout confirmado; ver `ADR-USB12-PLAYOUT-AUTHORITY.md`.

## Decisión

1. Separar explícitamente cuatro planos: (a) diagnóstico control-plane sin PCM, (b) preferencia HAL observable con readback, (c) salida confirmada, y (d) autoridad independiente de atenuación/escucha.
2. No admitir reproducción audible Tier2 sin autoridad efectiva independiente, consentimiento one-shot, lease vigente y cleanup verificado. Ante duda, fallar cerrado y mostrar motivo/alternativa segura.
3. Mantener la acción de diagnóstico separada de cualquier acción de escucha; no habilitar Tier2 automáticamente ni tras recuperación.
4. No cambiar el alcance literal de DIAG04/DIAG05/UI08 sin decisión expresa del propietario y sin provisión revisada/fixture no-listening.

## Consecuencias

- `HAL_DIAGNOSTIC_GO` puede avanzar en software/readback; `TIER2_AUDIBLE_GO` permanece `BLOCKED_HARDWARE`/`BLOCKED_AUTHORITY`.
- Las pruebas de `Wave2Tier2InstrumentQualificationTest` sólo pueden ejecutarse con provisión revisada fuera del repo; no se generan credenciales ni claves privadas.
