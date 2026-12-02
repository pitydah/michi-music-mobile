# R1.7.3.1 — Mobile Test Report

**Fecha:** 30 de noviembre de 2026
**Código:** `26e46e2f39f3fa235b9bd766b8382361ba5ab140` (commits `2a4d31a9`, `26e46e2f39f3fa235b9bd766b8382361ba5ab140`) sobre `a427f22f`; CI código run `46522797740` **9/9 PASS**.
**Micro lab:** R1.7.3.1 `a1d04ec7…`, imagen `michi-micro-server:r1.7.3.1-a1d04ec7a6`.

## 1. Suites JVM

| Suite | Ejecutados | Fallos | Errores | Skipped | Run |
|---|---:|---:|---:|---:|---|
| `:app:testNormalDebugUnitTest` | 3043 | 0 | 0 | 1 | 0028 |
| `:michi-link-client:testDebugUnitTest` | 296 | 0 | 0 | 2 | 0027 |
| `:aircat-transfer:testDebugUnitTest` | 416 | 0 | 0 | 0 | 0027 |
| **Total** | **3755** | **0** | **0** | **3** | — |

Los skips son opt-in: `M71HomeLabTest` sin lab activo en la corrida final y dos
tests de Link (`M71LabMicroTest` con QR consumido / `Michi06LabTlsTest` sin
variables). No son fallos.

## 2. Instrumentado Android

- Primer run completo (0018) falló en un test **no relacionado**
  (`GenreDetailHeaderCropComposeTest`) por inestabilidad del emulador.
- Test aislado en emulador reiniciado (0020): **PASS**.
- Run completo final (0021): **234 tests, 208 ejecutados, 26 skipped, 0 failed**.
- TLS Android real contra Micro R1.7.3.1 con CA debug:
  `M71LabTlsInstrumentedTest` **1/1 PASS** (`https://10.0.2.2:19443`, commit
  `a1d04ec7…`), sin TrustManager permisivo ni hostname bypass.

## 3. Micro R1.7.3.1 real (lab aislado)

| Prueba | Resultado |
|---|---|
| `/server/info` commit `a1d04ec7…` | PASS |
| QR legacy exacto desde `/pair/qr` | PASS |
| `M71LabMicroTest`: claim + `/playback/state` | PASS |
| Home QR 10 campos generado por admin | PASS |
| `M71HomeLabTest`: challenge → request → approve → membership → auth → protected read | PASS |
| Revocación admin → lectura protegida `INVALID_TOKEN` | PASS |
| QR single-use / no replay | PASS (segundo claim `ALREADY_USED`) |

## 4. Gates

| Gate | Resultado |
|---|---|
| App lint (Normal/F-Droid/release) | **PASS** (0017) |
| F-Droid unit suite | **PASS** (0022) |
| Room migrations 3→4, 10→11, 11→12 | **PASS** (0026, rerun) |
| Settings architecture | **PASS** |
| JVM app/Link/AirCat | **PASS** 3755/0 |
| Instrumentado API 36 | **PASS** 208/0/26 (0021) |
| TLS Android R1.7.3.1 | **PASS** 1/1 |
| APK Normal lab-CA / Normal / F-Droid | **PASS** (0023/0024) |
| Release Normal/F-Droid | **PASS** compilación; unsigned |
| Release/estándar sin CA lab | **PASS** (0 entradas) |
| CI remoto código | **PASS** run `46522797740` (9/9) |

## 5. Tests nuevos 07.3.1

- `SyncViewModelTest.R1731 Ed25519 challenge opens a PIN session before asking for the code`.
- `R1731ContractFixtureTest` (4 tests): server-info, QR legacy, pair serialization,
  Home membership serialization.
- `R1731HomeQrFixtureTest` (2 tests): fixture de 10 campos y nonce/PIN inválidos.
- `M71LabMicroTest`/`M71HomeLabTest` actualizados para commit R1.7.3.1.

## 6. Cobertura no ejecutada

- Físico ZimaOS y teléfono `26dfb91d`: **NOT_RUN / BLOCKED_HARDWARE**.
- WebSocket `/api/ws`: **NOT_RUN** (Mobile usa SSE).
- AirCat real, revocación durante transferencia y muerte de proceso en dispositivo:
  **NOT_RUN**.
- CI del HEAD documental: se ejecuta al publicar; el código `26e46e2f39f3fa235b9bd766b8382361ba5ab140` ya tiene run `46522797740` 9/9 PASS.


## 7. CI remoto de código

Run `46522797740` sobre `26e46e2f39f3fa235b9bd766b8382361ba5ab140` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46522797740).

| Job | Resultado |
|---|---|
| Job A — Lint | PASS |
| Job B — Unit Tests (Normal) | PASS |
| Job C — Unit Tests (F-Droid) | PASS |
| Job D — Room Migrations & Schemas | PASS |
| Job E — Build Normal | PASS |
| Job F — Build F-Droid | PASS |
| Job G — Instrumented Tests (API 36) | PASS |
| Job H — UI7 Release Gate | PASS |
| Quality Gate — Release Candidate Stability | PASS |
