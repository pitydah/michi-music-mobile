# LOTE 07.1 — Test Evidence

**Fecha:** 30 de noviembre de 2026
**Código:** `69ed438b` (base Lote 07 `b49b2b48`)
**Workflow `gradle-run`:** `e08e3e911f9f5c752b31777e99b4feab`

## 1. Suites JVM

| Suite | Ejecutados | Fallos | Errores | Skipped | Run |
|---|---:|---:|---:|---:|---|
| `:app:testNormalDebugUnitTest` | 3042 | 0 | 0 | 0 | 0063 |
| `:michi-link-client:testDebugUnitTest` | 292 | 0 | 0 | 2 | 0063 |
| `:aircat-transfer:testDebugUnitTest` | 414 | 0 | 0 | 0 | 0063 |
| **Total JVM** | **3748** | **0** | **0** | **2** | — |
| `:app:connectedNormalDebugAndroidTest` (API 36) | 208 | 0 | 0 | 26 | 0066 |
| Test Android TLS opt-in (emulador, APK lab) | 1 | 0 | 0 | 0 | adb instrument |

- Los dos skips de Link son opt-in reales: el QR de lab ya consumido en una corrida
  anterior y `Michi06LabTlsTest` sin variables. No son fallos.
- `:app:lint` **PASS** (run 0055). `python3 tools/check_settings_architecture.py`
  **PASS**.
- `:data:testDebugUnitTest` migraciones 3→4, 10→11, 11→12 **PASS** (run 0050).

## 2. M71-05 / M71-06 evidencia real

### QR legacy R1.7.3

- Imagen `michi-micro-server:r1.7.3-9c6232c5e7`, commit
  `9c6232c5e7fea4584e6590476c38aa5311b84e16`, TLS 19443.
- Payload real del `qr_svg_handler`:
  `{"michi":"v1","url":"https://192.168.31.224:19443","code":"660b5c0c-4026-4318-a58b-00f97181dadd"}`.
- `M71LabMicroTest` **PASS**: clasificación, `/server/info` real, claim público y
  `/playback/state` protegido con el token, todo con `LinkClient` de producción y
  CA de laboratorio.
- Un segundo intento de claim devuelve `ALREADY_USED` (single-use), tratado como
  skip de repetibilidad en la corrida posterior.

### Home real R1.7.3

- `M71HomeLabTest` **PASS** con `HomeEnrollmentCoordinator` de producción:
  QR real (`michi.aircat.home.enrollment.v1`), challenge, PoP, request pending,
  aprobación admin HTTPS, membership verificada, `authenticate`, `/playback/state`
  protegido y revocación admin.
- Tras revocar, la lectura protegida falla con
  `ServerError(code=INVALID_TOKEN)`; el token no se reutiliza.
- Dos defectos reales descubiertos y corregidos: `purpose` y
  `membership.version/roles` no se serializaban (R1.7.3 los exige).

### TLS desde Android/emulador

- `M71LabTlsInstrumentedTest` **PASS** en API 36 con `https://10.0.2.2:19443`,
  usando la Network Security Config debug generada por `-PmichiLabCa`; sin
  TrustManager permisivo ni hostname bypass.
- Matriz JVM `TlsTrustMatrixTest` **PASS**:
  CA/hostname/SPKI correctos → PASS; CA distinta, hostname distinto, SPKI distinto
  y certificado expirado → FAIL cerrado.
- Para evitar interferencia del agente Robolectric con el servidor TLS local, el
  módulo Link ejecuta cada clase de test en su propio JVM (`forkEvery=1`); el
  suite completo pasó dos veces.

## 3. CA incremental

Runs del task `:app:generateMichiLabTrust`:

| Caso | Run | Resultado |
|---|---|---|
| PEM válido | 0013 | PASS; raw + NSC debug generados |
| Misma ruta, contenido cambiado | 0014/0015 | PASS; task re-ejecutado y copia actualizada (`d190b2c7…`) |
| Propiedad eliminada | 0016 | PASS; directorio generado ausente |
| Clave privada inválida | 0017 | FAIL explícito: “must contain only a public CA certificate, not a private key” |
| Release/estándar sin CA | builds 0065 | 0 entradas `michi_lab_ca.pem` |

## 4. MM01–MM18 actualizado

| ID | Estado 07.1 | Evidencia |
|---|---|---|
| MM01 | PASS | receptor `pairStart` antes del código; Micro sin `pairStart` |
| MM02 | PASS | confirm reutiliza la sesión iniciada |
| MM03 | PASS | PIN/código no crea segunda sesión |
| MM04 | PASS | taps duplicados: 1 start/1 confirm |
| MM05 | PASS | cancelación y expiración sin confirmación |
| MM06 | **PASS** | 429 + `Retry-After: 42`, mensaje accionable, 1 request |
| MM07 | PASS | QR Home real en lab; policy existente |
| MM08 | PASS | v1 inválido, origen distinto, Home rechaza legacy |
| MM09 | PASS | TLS no confiable → `BLOCKED_TLS_UNTRUSTED`, sin HTTP |
| MM10 | PASS | SPKI incorrecto (JVM TLS matrix + authority tests) |
| MM11 | **PASS (JVM + Android)** | CA válida/hostname/SPKI; negativos cerrados |
| MM12 | PASS (JVM/lab) | pending → aprobado |
| MM13 | **PASS (lab R1.7.3)** | enrollment, PoP, membership, auth, protected read |
| MM14 | **PASS (lab R1.7.3)** | revocación admin → INVALID_TOKEN, sin reutilización |
| MM15 | PASS | coordinador reanuda approval tras reinicio (test existente) |
| MM16 | PASS | suites discovery completas |
| MM17 | PASS | `CONNECTED` sólo con operación protegida |
| MM18 | PASS | release/estándar sin CA lab |

## 5. Tests nuevos

- `PairingQrClassifierTest` + `QrPairingParserTest`: v1 real, versión, UUID, URL
  con credenciales/fragmento/query/path/esquema, parser legacy estricto.
- `SyncViewModelTest`: claim v1 contra peer, origen distinto, Home rechaza legacy,
  Home reuse/retry/revoked, Home sin TLS, 429, epoch de preparación tardía.
- `HomePairingDecisionTest`: reuse sólo con operación protegida; revocación gana.
- `MichiLabCaPolicyTest`: CA válida, clave privada, PEM inválido, archivo ausente,
  NSC debug.
- `TlsTrustMatrixTest`, `RateLimitErrorTest`, `M71LabMicroTest`, `M71HomeLabTest`,
  `M71LabTlsInstrumentedTest`.

## 6. Gates

| Gate | Estado |
|---|---|
| JVM app/Link/AirCat | **PASS** 3748/0, 2 skip opt-in |
| Lint app (Normal/F-Droid/release) | **PASS** |
| Room migrations | **PASS** |
| Instrumentado API 36 | **PASS** 208/0/26 (run 0066) |
| TLS real Android lab | **PASS** 1/1 |
| Real Micro R1.7.3 QR claim | **PASS** |
| Real Micro R1.7.3 Home auth/revocation | **PASS** |
| APK debug/release | **PASS** (release unsigned) |
| CI remoto | **PASS** — run `46339744461`, 9/9 jobs |
| `ZIMAOS_PHYSICAL` | **NOT_RUN** |
| Teléfono `26dfb91d` | **BLOCKED_HARDWARE** |


## 7. CI remoto

Run `46339744461` sobre `69ed438b496674cdab81ce80f34425d3f1379a6d` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46339744461).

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

El commit documental posterior es docs-only y se valida con el mismo workflow al
actualizar el PR; su run se reporta en el cierre.
