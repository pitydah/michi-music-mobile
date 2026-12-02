# R1.7.3.2 — Mobile Implementation (FINAL CLOSURE)

## Terminal certification — 2026-12-02

- **Build/funcional:** `749a6b70c6d852b87c06e5af44734f8f94a02455`.
- **CI código:** run `46798891625`, intento 1, **9/9 PASS**.
- **Local:** 3056 app + 297 Link + 416 AirCat = **3769/0/4**; F-Droid 3056/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 856:** frozen-lab `627feea6…` (CA `dd69b57f…`), ZimaOS `ccc54794…` (CA `43f51795…`), Normal `34f8ca82…`, F-Droid `aa6caf8a…`; releases unsigned `d800243f…`/`beaed9e9…`.
- **Freeze:** `d8b9aaaf` validado (handoff `9fa6653e…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands.
- **NOT_RUN:** AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect/restart, ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


> **ESTADO ACTUAL — 2026-12-02 (FROZEN CANDIDATE `d8b9aaaf`):** build `749a6b70` (clean checkout), docs `c3d9cc24be27f1dc06768a12c7a9b69d8ca12d06`; docs CI `46801215905` intento 2 **9/9**, APK versionCode **856** (freeze CA `dd69b57f…`, ZimaOS CA `43f51795…`). Freeze `FROZEN_CANDIDATE` validado: funcional `d8b9aaafa6`, doc `9c6281c`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48568dbe…`), tarball `0e2cdc67…`. Lab real contra ese freeze: PIN/QR/Home/TLS Android/AirCat original/SSE event+revoke/Control commands **PASS**. Local: 3056 app + 297 Link + 416 AirCat = **3769 JVM/0 fallas/4 skips opt-in**; F-Droid 3056/0/2; instrumentado **236/210/26**. AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect y físico = **NOT_RUN**.


**Fecha:** 1 de diciembre de 2026
**Base:** `c01631d9ec088e4a21534214fa0a93b4b3255d40`; **código de cierre:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (`03df176f`, `cfd1d8fa`, `a3bced8a`).
**Código funcional base:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`
(`62a4e6d0` Home stale, `b5c9af5f` PIN lab).
**Micro definitivo:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`.
**Docs:** `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`; **Docs CI:** run `46757233378` (intento 2) 9/9 PASS.
**Estado:** código publicado en `a3bced8a`; docs `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`. CI código: run `46746783142` (intento 3) **9/9 PASS**; intentos 1/2 fallaron en tests instrumentados no relacionados, sin cambio de código. CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.

## 1. Cambios de producción

### 1.1 `HomeSessionAuthority`

- Nuevo `HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT`.
- `MEMBERSHIP_STORE_CORRUPT`:
  - no publica lease;
  - conserva membresía local y pending;
  - `retryAt = now + 60_000 ms`;
  - no se etiqueta como revocación;
  - UI/AirCat exponen diagnóstico recuperable.
- `SESSION_STORE_UNAVAILABLE` se une a `MEMBERSHIP_STORE_UNAVAILABLE` y
  `REVOCATION_STORE_UNAVAILABLE` en `BACKOFF` acotado (500 ms→30 s, jitter),
  sin borrar persistencia.
- `MEMBERSHIP_STALE` ahora hace compare-and-clear:
  - si la membresía local sigue siendo la observada, limpia certificado/pending;
  - si cambió, devuelve `MEMBERSHIP_SUPERSEDED` y no borra la nueva.
- `MEMBER_REVOKED` usa el mismo CAS:
  - sólo revoca el certificado exacto rechazado;
  - una respuesta tardía no borra una membresía más nueva;
  - si la membresía es la vigente, limpia y mantiene `REVOKED` sin resurrección.

### 1.2 Persistencia

- `HomeMembershipPersistence.clearMembershipIf(homeId, expected)`.
- `HomeMembershipStore` implementa el compare-and-clear bajo `mutationLock`,
  comparando el `HomeMembershipDto` completo y eliminando membership/pending/
  outcome sólo si coincide. No hay ventana load→remove en producción.

### 1.3 Superficies Android

- `HomeEnrollmentSurfacePhase.STORE_CORRUPT` + acción de diagnóstico.
- `DeviceUiModels` proyecta `STORE_CORRUPT` como `PROTOCOL_ERROR`, nunca
  `CONNECTED`.
- `AirCatExperienceModels` muestra “Almacén de membresías Home corrupto;
  diagnóstico del servidor”.
- `HomeEnrollmentPhase.STALE`/`STORE_CORRUPT` en la pantalla AirCat/trust, con
  textos distintos de revocación y sin botón de reenrollment para corrupción.

### 1.4 LinkClient

- Seam de test para el transporte pinned de AirCat: `createForTest` reutiliza el
  `HttpClient` con CA privada del lab, con `followRedirects=false`. Producción
  sigue creando su propio engine OkHttp con pin SPKI; no se relaja TLS.
- No se añadió WSS; SSE sigue siendo el canal Mobile.

## 2. Tests añadidos

- `HomeSessionAuthorityTest`:
  - `MEMBERSHIP_STORE_CORRUPT` sin lease, membresía conservada, backoff 60 s;
  - `SESSION_STORE_UNAVAILABLE` → BACKOFF, membresía conservada;
  - stale concurrente no borra membresía nueva;
  - revocación tardía no borra membresía nueva.
- `HomeEnrollmentProjectionTest`: `STORE_CORRUPT` y acción de diagnóstico.
- `M71HomeLabTest` ampliado:
  - AirCat manifest/authorize/download real, SHA-256 por archivo;
  - nonce de autorización duplicado rechazado;
  - SSE autenticado con evento real y cierre por revocación;
  - Control: `NO_OUTPUT_SELECTED` exacto, `set_volume=35` y `stop`;
  - denegación AirCat post-revocación.
- `R1732PinLabTest` ampliado: PIN incorrecto, misma sesión, replay y
  429/`Retry-After: 60` real.

## 3. Compatibilidad preservada

- QR legacy real `michi/v1`, claim single-use y `device_id` autoritativo.
- Home QR, enrollment, aprobación, auth, lease, revocación y anti-rollback.
- `MEMBERSHIP_STALE` no es revocación.
- `MEMBER_REVOKED` no resucita por reinicio, rollback, token viejo ni respuesta
  tardía.
- TLS/SPKI, CA lab sólo debug, TLS Android, PIN Ed25519, 429/Retry-After.
- SSE, AirCat, Control, Media3 local, biblioteca y playlists sin rediseño.

## 4. Límites

- CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.
- Control real play/pause/resume/seek/queue/handoff **NOT_RUN**: el lab no tiene
  output/receptor pareado (`NO_OUTPUT_SELECTED`).
- AirCat cancelación/interrupción/resume/archivo modificado/mid-stream
  **NOT_RUN**; tests JVM cubren esos bordes.
- SSE reconnect/reauth/cambio IP/restart real **NOT_RUN**; tests JVM cubren.
- `ZIMAOS_PHYSICAL` **NOT_RUN**; `26dfb91d` **BLOCKED_HARDWARE**.
- Release unsigned; no publicable.

---

## Cierre 2026-12-02 — CAS atómico y seam de test

- `HomeMembershipPersistence.clearMembershipIf` es abstracto; ya no existe el
  default `load+compare+clear` no atómico.
- Resultado explícito `MembershipClearResult`: `CLEARED`, `SUPERSEDED`,
  `STORAGE_FAILED`.
- `HomeMembershipStore` compara y elimina bajo el `mutationLock` estático
  (compartido por instancias del proceso), y sólo reporta `CLEARED` si el
  `commit()` durable tuvo éxito. Una membresía más nueva produce `SUPERSEDED`;
  un fallo de escritura produce `STORAGE_FAILED` sin declarar borrado.
- `HomeSessionAuthority` no autoriza ante `STORAGE_FAILED`; conserva el
  certificado y devuelve `MEMBERSHIP_PERSISTENCE_FAILED`/BACKOFF.
- `LinkClient.createForTest` y el transporte pinned de laboratorio están marcados
  `@MichiTestOnly` (`@RequiresOptIn` ERROR) y `@JvmSynthetic`; producción debe
  optar explícitamente para usarlos. Los tests negativos de cleartext/SPKI y la
  matriz CA/hostname/SPKI/expirado siguen vigentes.
- Tests añadidos: fallo durable de limpieza stale y rechazo de SPKI/cleartext en
  `pinnedOriginalFileSource`.

## Límite de certificación

El freeze `d8b9aaaf` fue validado y se reejecutaron PIN/QR/Home/TLS/AirCat
original/SSE/Control commands. `64d831a1` sigue siendo histórico. Los bordes
AirCat cancel/resume/mid-stream, Control handoff y SSE reconnect/restart quedan
NOT_RUN.
