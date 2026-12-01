# R1.7.3.2 — Mobile Test Report

**Fecha:** 30 de noviembre de 2026
**Código:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`) sobre `97a327d6`; CI de código: run [46544195795](https://github.com/pitydah/michi-music-mobile/actions/runs/46544195795) (intento 2), 9/9 jobs PASS.
**Micro final:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920`, imagen `r1.7.3.1-6b2dc75e02`.

## 1. JVM

| Suite | Ejecutados | Fallos | Errores | Skipped | Run |
|---|---:|---:|---:|---:|---|
| `:app:testNormalDebugUnitTest` | 3046 | 0 | 0 | 2 | rerun final 0005 |
| `:michi-link-client:testDebugUnitTest` | 296 | 0 | 0 | 2 | full 0005 |
| `:aircat-transfer:testDebugUnitTest` | 416 | 0 | 0 | 0 | full 0005 |
| **Total** | **3758** | **0** | **0** | **4** | — |

La corrida final se ejecutó sin el laboratorio levantado: los 4 skips son
opt-in (`M71HomeLabTest`, `R1732PinLabTest`, `M71LabMicroTest`,
`Michi06LabTlsTest`). Con el lab activo, `R1732PinLabTest` ejecutó el PIN real
(PASS) y el total de app fue 3046/0/0/0. Ningún skip es un fallo.

## 2. Instrumentado Android

- `:app:connectedNormalDebugAndroidTest` API 36 (run 0011): **234 tests, 208
  ejecutados, 26 skipped, 0 failed**.
- TLS Android real contra Micro final (commit 6b2, `https://10.0.2.2:19443`, CA
  debug): `M71LabTlsInstrumentedTest` **1/1 PASS**, tras instalar el APK lab-CA
  final (un primer intento con el APK estándar falló por trust anchor ausente;
  se corrigió la instalación, no se relajó TLS).

## 3. Laboratorio real definitivo

| Prueba | Resultado |
|---|---|
| `/server/info` commit `6b2dc75…` | PASS |
| QR legacy real + claim + protected read | PASS |
| Home QR 10 campos | PASS |
| Home enrollment → approve → membership | PASS |
| Home auth + `/playback/state` | PASS |
| Revocación admin | PASS (`INVALID_TOKEN`) |
| PIN Ed25519 real (`R1732PinLabTest`) | PASS: PIN admin HTTPS, misma sesión, replay FAIL |
| TLS Android final | PASS |

## 4. Tests nuevos 07.3.2

- `HomeEnrollmentProjectionTest`: `MEMBERSHIP_STALE` distinto de revocación y
  acción de re-enrollment.
- `HomeSessionAuthorityTest`: `MEMBERSHIP_STALE` limpia certificado/pending y no
  publica lease; `MEMBERSHIP_STORE_UNAVAILABLE` no revoca.
- `R1732PinLabTest`: PIN real del Micro final, mismo `session_id`, single-use.

## 5. Gates

| Gate | Resultado |
|---|---|
| JVM app/Link/AirCat | **PASS** 3758/0, 4 skip opt-in |
| Lint app (Normal/F-Droid/release) | **PASS** (run 0006) |
| F-Droid unit | **PASS** (run 0007) |
| Room migrations 3→4/10→11/11→12 | **PASS** (run 0012, rerun) |
| Arquitectura Settings | **PASS** |
| Instrumentado API 36 | **PASS** 208/0/26 |
| TLS Android final | **PASS** 1/1 |
| APK debug/release | **PASS**; release unsigned |
| CA lab sólo debug; release sin CA | **PASS** |
| CI remoto del código | **PASS 9/9**, run `46544195795` (intento 2) |
| CI intento 1 | Job A falló por HTTP 429 de Maven Central (dependencias), no por código; rerun `--failed` verde |
| URL CI | https://github.com/pitydah/michi-music-mobile/actions/runs/46544195795 |
| CI del HEAD documental | **PASS 9/9**, run `46548541776` (intento 2), commit `26355cfb1f0fcf21b0e802233bed1a56b086f968` |
| Intento 1 docs | Job G falló por timeout flaky de `GenreDetailHeaderComposeTest`; local 5/5 PASS; rerun verde |
| ZimaOS físico / `26dfb91d` | **NOT_RUN / BLOCKED_HARDWARE** |

## 6. No ejecutado

- WSS Mobile, AirCat transfer real, Control remoto real, discovery multicast
  físico, revocación durante transferencia, upgrade ZimaOS y teléfono físico.
- `MEMBERSHIP_STALE` real contra el servidor: cubierto por test unitario; no se
  forzó un rollback de serial en el lab.
