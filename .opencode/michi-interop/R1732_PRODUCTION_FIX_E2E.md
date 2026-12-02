# R1.7.3.2 — Producción: correcciones reales y E2E local (2026-12-02)

## Resumen ejecutivo

Este documento sustituye el cierre nominal anterior por evidencia ejecutada. No
se declara certificación física ni release. El cierre es **LOCAL_GO con brechas
explícitas**: JVM, F-Droid, API 36, lint, Room y el harness contractual pasan;
ZimaOS físico y el teléfono `26dfb91d` siguen fuera de alcance.

Puntajes de auditoría externa que se conservan sin inflar:

- Terminal: **4.5/12 (37.5 %)**.
- Histórico: **15.5/20 (77.5 %)**.

## Línea base y commits

| Elemento | Valor |
|---|---|
| Mobile previo (nominal) | `1d22f8f1e9fce6b483f3dfe4793b8309d17dfa90` |
| Mobile funcional previo | `749a6b70c6d852b87c06e5af44734f8f94a02455` |
| Mobile correcciones | `7d818a1b0aae09e1fd6b7d3b5a19666df626dded` |
| Mobile test de commit durable | `02ff75f1` (solo test) |
| Mobile HEAD final (código+tests) | `3ae175ee8223730f9c6c6d00513c5d4e6422c586` |
| Micro funcional congelado | `d8b9aaafa64b78b347ea49a86d1515c9db75d760` |
| Micro documentación congelada | `dccb9f2e58d0e580c4d9d91dc1378d99a50da4c9` |
| Handoff de freeze | `ab747a1d…` (`FROZEN_CANDIDATE`) |
| Michi Link | `c21692c8a47e6d141df8d3a26fed619a1cc531ff` |
| Imagen de laboratorio | `michi-micro-server:r1.7.3.2-d8b9aaafa6` |
| Fixture del harness | `r1.7.3.2-freeze-guard-v2.1` |

El APK 859 se construyó desde el checkout limpio y detached
`/tmp/opencode/michi-mobile-frozen-7d818a1b` en `7d818a1b`. El commit
`02ff75f1` solo añade un test JVM; no modifica el APK.

## Defectos corregidos

| ID | Defecto previo | Corrección verificada |
|---|---|---|
| P0-1 | `readMembershipState` era default y no distinguía corrupción de ausencia | `MembershipRead` es abstracto: `FOUND`, `ABSENT`, `CORRUPT`, `STORAGE_UNAVAILABLE`; el store real implementa los cuatro y `HomeSessionAuthority` falla cerrado ante `CORRUPT`/`UNAVAILABLE` |
| P0-2 | La limpieza causal usaba timestamps de reloj de pared | Secuencia persistente `store_sequence`; `clearPendingIf(homeId, requestId)` y `clearMembershipIf` comparan secuencia/identidad, no tiempo. Reloj invertido o igual ya no borra estado nuevo |
| P0-3 | Un fallo transitorio de Keystore borraba las preferencias cifradas | La inicialización nunca llama `deleteSharedPreferences`; el store queda `STORAGE_UNAVAILABLE`, reintenta con backoff de 30 s y solo una recuperación explícita confirmada puede borrar |
| P0-4 | Un pending de otra solicitud podía limpiarse por carrera | El coordinador limpia con `clearPendingIf(anchor.homeId, requestId)`; el pending y el outcome llevan secuencia y `enrollment_request_id` |
| P1-1 | Una lease válida sobrevivía a corrupción/indisponibilidad local | `invalidateLocked(...)` cierra la lease y deshabilita su reutilización; el test cubre corrupto y no disponible con backoff |
| P1-2 | El manifiesto APK declaraba `signed_debug:false` para APK con CA inyectada | Los cuatro APK debug están firmados v2 con certificado `ffc9339e…`; el manifiesto se corrigió con evidencia de `apksigner` |
| P1-3 | CA de ZimaOS y CA efímera del laboratorio podían confundirse | Artefactos separados: APK ZimaOS con `43f51795…` y APK frozen-lab con la CA efímera de la instancia; nunca se combinan |

## Verificación local ejecutada

| Gate | Resultado |
|---|---|
| `:app:testNormalDebugUnitTest` | **3063 / 0 fallos / 2 skips opt-in** |
| `:michi-link-client:testDebugUnitTest` | **297 / 0 / 2 skips opt-in** |
| `:aircat-transfer:test` | **416 / 0 / 0** |
| `:app:testFdroidDebugUnitTest` | **3063 / 0 / 2 skips opt-in** |
| Total JVM | **3776 / 0 / 4 skips opt-in** |
| `:app:connectedNormalDebugAndroidTest` (API 36) | **236 tests / 0 fallos / 26 skips** |
| `:app:lint` | PASS |
| Room `Migration3To4`, `Migration10To11`, `Migration11To12` | PASS |
| `HomeMembershipStoreClearInstrumentedTest` | 2/2 PASS en AVD API 36 |
| Test de fallo de `commit()` | PASS: devuelve `STORAGE_FAILED`, nunca `CLEARED` |

El primer intento de CI del commit `7d818a1b` falló en Job G por una
resolución de dependencia (`com.google.zxing:core:3.5.3`) y el rerun 9/9 pasó;
no se oculta el fallo de infraestructura.

## Harness contractual sobre la imagen congelada

Ejecución local:

```text
python3 scripts/r1732_opencode_lab_harness.py --mode verify \
  --image michi-micro-server:r1.7.3.2-d8b9aaafa6
```

Resultado (`verify_exit=0`, log `eff4f6342f62deeaa1123b992e9935b8175c9d249c5c08871eb6385ba4f1773a`):

```text
[FASE E PASS] Control + 8-case Handoff Matrix verified: 409 OUTPUT_REQUIRED,
unpaired(400), offline(500 OUTPUT_UNAVAILABLE), accepted, latency(350ms),
output-switch, /lab/reset recovery, play/seek/pause/resume/next/volume/queue/stop
+ 2 SSE lines
[FASE D PASS] AirCat adversarial verified: channel-isolated AirCat TCP drop
(SSE unaffected), Range 206 resume exact, mid-stream revoke cut
(3145728B < 3402072B)+resume refusal, revoked handoff(401), TOCTOU 409+restore
[FASE F PASS] SSE & Recovery verified: isolated SSE TCP drop+reconnect, Home
R15-09 rotation, live revoke, docker restart (boot fe486715->c2df4e42,
identity+catalog+revocations preserved, 1 new post-restart SSE lines)
ALL LABS (r1.7.3.2-freeze-guard-v2.1) PASSED 100%!
```

Esto cierra a nivel **contrato/servidor congelado** los escenarios adversariales
que antes figuraban como `NOT_RUN`. No sustituye una ejecución adversarial del
cliente Mobile en UI: cancelación/reanudación interactiva, caída de red del
dispositivo y recuperación visual siguen sin certificarse en hardware.

## APK 859 y procedencia

| Artefacto | SHA-256 | CA |
|---|---|---|
| `app-normal-debug-frozen-labca.apk` | `f1f4c38ed6eb196fa5bd027cd881ff83e2dde1ef3d3bc3069a0ce7f3c63d2435` | frozen-lab `95a4c8fd…` (DER `c3e06bac…`) |
| `app-normal-debug-zimaos-ca.apk` | `87e50131c86218b2f9d743c19d8d4330091cf03793a98345809192aa1ed608fd` | ZimaOS `43f51795…` (DER `3d595303…`) |
| `app-normal-debug.apk` | `357bf1e8d688c0316c64ffb255ed8c61852c2a3979b19a23ca67e834040073e4` | sin CA |
| `app-fdroid-debug.apk` | `7a39eae4c69a254b8f034b00519429872ea50ece5126ebf9cd83f3b62427db21` | sin CA |
| `app-normal-release-unsigned.apk` | `78be99294a8e3d16f7a336e443b52943c28518e5792398eaa91fc722d39da90b` | sin CA, sin firmar |
| `app-fdroid-release-unsigned.apk` | `e82461fab9b0af49555736ffbeb2f32f3ab2b3ca9686c17dda38118960a33d99` | sin CA, sin firmar |

- `versionCode` **859** (> 856), `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- Firma debug v2: certificado `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- El APK ZimaOS valida TLS contra `https://192.168.31.69:19443`; ese endpoint
  reporta `be9785cac5d1a464a9405d18d8516dc5f264e94a`, **no** el freeze
  `d8b9aaaf`. No se actualizó ZimaOS.

## Integración continua

| Run | Commit | Resultado |
|---|---|---|
| `46915016713` | `7d818a1b` | **9/9 PASS** (intento 2; intento 1 falló por resolución de dependencia) |
| `46930857776` | `69a6f3ad` (docs final) | **9/9 PASS** |
| `46920679811` | `4e7d51b0` (docs previos) | **9/9 PASS** |
| `46927259186` | `3ae175ee` (HEAD final) | **9/9 PASS** (workflow_dispatch) |

El run de `02ff75f1` falló por el flake de orden de `UI8PlaylistGeometryParityTest`;
se corrigió en `3ae175ee` y el run final pasó. Ningún run se empujó a `master`;
la rama es `fix/lote07-pairing-recovery` y el PR #33 sigue en draft. No hay
release ni certificación física.

## Brechas y estado de compuertas

- **Físico ZimaOS:** `NOT_RUN`; el endpoint no es el freeze.
- **Teléfono `26dfb91d`:** `BLOCKED_HARDWARE`.
- **Cliente Mobile adversarial en UI:** `NOT_RUN` (el harness valida el contrato
  del servidor; los tests JVM cubren políticas de reanudación y curso de la
  transferencia).
- **Certificación física / release:** `NO-GO`.
- **Estado global:** `LOCAL_GO` para software y contrato congelado, con las
  brechas anteriores declaradas.
