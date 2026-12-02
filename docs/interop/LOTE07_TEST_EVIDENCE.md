# LOTE 07 — Test Evidence

**Fecha:** 29 de noviembre de 2026
**Rama:** `fix/lote07-pairing-recovery`
**Implementación:** `fac276a9` · **Build:** `904c08ec`
**Workflow `gradle-run`:** `a5615292173a231d298ccef17b151600` (sin `./gradlew` directo)

## 1. Resumen ejecutable

| Suite | Ejecutados | Fallos | Errores | Skipped | Run |
|---|---:|---:|---:|---:|---|
| `:app:testNormalDebugUnitTest` | 3028 | 0 | 0 | 0 | 0042 |
| `:michi-link-client:testDebugUnitTest` | 281 | 0 | 0 | 1 | 0042 |
| `:aircat-transfer:testDebugUnitTest` | 414 | 0 | 0 | 0 | 0042 |
| `:app:connectedNormalDebugAndroidTest` (API 36) | 207 | 0 | 0 | 25 | 0046 |
| **Total** | **3930** | **0** | **0** | **26** | — |

- El skip de Link es el test opt-in de laboratorio TLS, no una regresión.
- `:app:lintNormalDebug` **PASS** (run 0043, 1 m 35 s).
- **CI remoto GitHub Actions:** run `46328202852` sobre `a5e340234a18539383e0809ccdeded7ff94a0e3e` — **9/9 jobs PASS**
  (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852).
- Instrumentado API 36 **PASS**: 207 ejecutados, 0 fallos, 25 skipped (run 0046, 4 m 53 s); el emulador no certifica LAN/multicast.
- Los tests se ejecutaron con `StandardTestDispatcher` + Robolectric/Compose y un
  servidor HTTP local real (`ServerSocket`) para pairing/claim; no se sustituyó el
  transporte por mocks que oculten el defecto.

## 2. Matriz MM01–MM18

| ID | Caso | Estado | Evidencia ejecutable |
|---|---|---|---|
| MM01 | `pairStart` antes del PIN | **PASS JVM** | `MM01 MM02 MM03 receiver start precedes the code…`; `micro server routes SERVER_CODE to admin QR…` (0 llamadas a `pairStart`) |
| MM02 | `pairConfirm` reutiliza la sesión | **PASS JVM** | `startSessions == confirmSessions` en los tests de receptor |
| MM03 | Introducir el PIN no crea sesión nueva | **PASS JVM** | mismo test: 1 start, 1 confirm, mismo `session_id` |
| MM04 | Taps duplicados no abren sesiones concurrentes | **PASS JVM** | `MM04 duplicate receiver taps…` (segundo intento rechazado, 1 start/1 confirm) |
| MM05 | Expiración y cancelación | **PASS JVM** | `MM05 cancelling…`, `MM05 an expired pairing…` (`EXPIRED`, sin reutilización) |
| MM06 | PIN incorrecto / rate limit | **PARTIAL** | 401 → `REJECTED` y reintento con la misma sesión: PASS (`MM06`); el mapeo 429 existe pero no tiene test dedicado |
| MM07 | Detección y proceso del QR Home | **PASS JVM** | `PairingQrClassifierTest.home enrollment json…`; `AirCatTrustedEnrollmentPolicyTest`; enrollment físico NOT_RUN |
| MM08 | Rechazo de QR incompatible | **PASS JVM** | `PairingQrClassifierTest` (UUID inválido, tipo desconocido, tamaño); `MM08 an invalid QR…`; `QrScannerDialogTest` |
| MM09 | Certificado no confiable | **PASS JVM** | `MM09 an untrusted TLS endpoint…` (handshake TLS real fallido → `BLOCKED_TLS_UNTRUSTED`, sin fallback) |
| MM10 | SPKI incorrecto | **PASS JVM (existente)** | `HomeSessionAuthorityTest.same Home on a different origin or pin never reuses the lease`; `MichiVerificationCacheTest` |
| MM11 | TLS válido con CA debug | **PARTIAL** | APK debug contiene exactamente `ca.crt` (SHA-256 `43f51795…`); HTTPS real desde Android NOT_RUN |
| MM12 | Home pending → approved | **PASS JVM (existente)** | `HomeEnrollmentCoordinatorTest` (pending/approved/rejected/expired); físico NOT_RUN |
| MM13 | Autenticación Home real | **PARTIAL** | `HomeEnrollmentCoordinatorTest.authenticate publishes token only after…`, `hostile server confirmation…`; red real NOT_RUN |
| MM14 | Revocación | **PARTIAL** | `HomeSessionAuthorityTest` de invalidación/membership; revocación E2E NOT_RUN |
| MM15 | Recuperación tras reinicio de Mobile | **PASS JVM (existente)** | `HomeEnrollmentCoordinatorTest.approval written by a previous process…` |
| MM16 | Regresión de auto-discovery | **PASS JVM** | Suite completa app/Link/AirCat; `MichiDiscoveryConvergenceTest`, `R16DiscoveryContractTest` |
| MM17 | No `CONNECTED` sin autenticación protegida | **PASS JVM** | `a stored token plus public server info is not CONNECTED without a protected operation` |
| MM18 | Sin CA de laboratorio en release | **PASS build** | `app-normal-debug.apk` y `app-fdroid-debug.apk` sin `res/raw/michi_lab_ca.pem`; `mergeNormalReleaseResources` sin el ancla |

## 3. Tests nuevos o ampliados

- `michi-link-client/src/test/.../PairingQrClassifierTest.kt` — 4 tests de
  clasificación Home/canónico/legacy/inválido y límite de tamaño.
- `michi-link-client/src/test/.../QrPairingParserTest.kt` — fixtures de identidad
  con longitud canónica; el parser sigue rechazando endpoint no HTTP, UUID inválido
  e identidad no verificada.
- `app/src/test/.../SyncViewModelTest.kt` — 11 tests nuevos de pairing:
  Micro admin-QR, prioridad Home, token sin operación protegida, sesión de receptor
  (MM01–MM03), taps duplicados (MM04), expiración/cancelación (MM05), PIN rechazado
  (MM06), claim legacy (MM08), QR inválido (MM08) y TLS no confiable (MM09).
- `app/src/test/.../PairingFlowStatusCardTest.kt` — 3 tests Compose de estados,
  cancelación y cierre.
- `app/src/test/.../QrScannerDialogTest.kt` — UUID crudo aceptado y mensaje de QR
  inválido actualizado.

## 4. Artefactos

Directorio: `build/verification/lote07-apk/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `97c71225031697c222554f9766b51d0e6b1fa9e12bf166e6e48e4192c4c76de6` | Sí (583 B) | `ffc9339e…1fcf` |
| `app-normal-debug.apk` | `5bb348d4a64e8e7e1e29fac9001b9fced5ef0a5dd54a2a610496de8ae8d36f1e` | No | `ffc9339e…1fcf` |
| `app-fdroid-debug.apk` | `54a96e122ed8aa6b3fc6463d95a969e2b56ec5ae612e42de4a9b4fe1e65173c6` | No | `ffc9339e…1fcf` |

- `applicationId` debug: `org.michimusic.mobile.debug`; `versionCode` 822.
- Certificado: `C=US, O=Android, CN=Android Debug`, SHA-256
  `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Es el mismo certificado y `applicationId` del APK LOTE 06 entregado
  (`14_MIM06_APK_DELIVERY.md`), por lo que una actualización con `adb install -r`
  es compatible sin desinstalar ni borrar datos. La instalación física no se
  ejecutó en este lote (`BLOCKED_HARDWARE`).
- El PEM dentro del APK lab coincide byte a byte con `~/MICHI-R172-TLS/ca.crt`
  (`43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`).

## 5. Comandos reproducibles

```bash
# Suites
./gradlew :app:testNormalDebugUnitTest :michi-link-client:testDebugUnitTest :aircat-transfer:test

# Lint
./gradlew :app:lintNormalDebug

# APK con CA de laboratorio (sólo debug)
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"

# APK estándar (sin CA)
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug
```

## 6. CI remoto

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

- Run: `46328202852`, SHA `a5e340234a18539383e0809ccdeded7ff94a0e3e`, PR draft https://github.com/pitydah/michi-music-mobile/pull/33.
- El PR no se mergea; el commit documental posterior se valida con el mismo workflow.

## 7. NO-RUN / BLOCKED

- `ZIMAOS_PHYSICAL`, `PHYSICAL_ANDROID`, `REAL_NETWORK`: **NOT_RUN**.
- Instalación/actualización en `25010PN30G` (`26dfb91d`): **BLOCKED_HARDWARE**
  (dispositivo ausente de `adb devices`).
- Home enrollment/approval, claim QR real, HTTPS con CA desde el teléfono y
  revocación E2E: **NOT_RUN**. No se declara certificación física.
