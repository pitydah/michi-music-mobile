# R1.7.3.2 — Mobile Implementation (FINAL CLOSURE)

## Integrated master — 2026-12-02

> **CURRENT_STATE.** Las secciones siguientes son `HISTORICAL_ONLY`.

- **master:** `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a`; merge commit de PR #33 con padres `55ab42bc` + `18da49e3`.
- **PR #33:** MERGED el `2026-12-02T21:30:06Z`; 45 commits, 96 files.
- **CI master:** run `46975008809`, intento 2, **9/9 PASS**.
- **APK 868:** compilado desde checkout limpio de `16f2d63b`; frozen-lab `7bc0afd9…` (CA `2b3fb172…`), ZimaOS `2901d717…` (CA `43f51795…`), Normal `474e376a…`, F-Droid `236d35e2…`; releases unsigned `e536fac4…`/`d09884d4…`.
- **Regresión:** app Normal 3068 + F-Droid 3068 + core 1095 + data 1073 + player 234 + Link 297 + AirCat 416 = **6183 JVM / 0 fallos / 4 skips opt-in**; instrumentado API 36 **236/210/26/0**; lint, arquitectura, Room y builds PASS.
- **Preservado:** Metadata Editor, Artist Enrichment, Michi Intelligence, Music Atlas, Kitty AI, UI7/UI8/UI9, Signal Truth, Media3, library/playlists. `d223eb74` ≡ cherry-pick `e20de417`, ya ancestro de `master`.
- **Micro:** `BLOCKED_WAITING_SERVER_FREEZE`. `origin/main` sigue en `9f198504`; PR #27 `a9df2bf6` open/draft; PR #26 `be9785c` open. El handoff `d8b9aaaf` es histórico, no se asume final.
- **NOT_RUN:** cliente Mobile adversarial en UI, ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE). Certificación física separada.
- **Estado:** `MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`.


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

- CI final: run `46927259186` **9/9**; docs CI `46930857776` **9/9**.
- Control: el harness v2.1 certificó la matriz de 8 casos con output simulado;
  la UI Mobile remota sigue **NOT_RUN**.
- AirCat: el harness v2.1 certificó TCP drop, Range 206, revocación en vuelo y
  TOCTOU 409; la UI Mobile de cancelación/resume en vivo sigue **NOT_RUN**.
- SSE: el harness v2.1 certificó drop/reconnect, rotación y restart; la
  reconexión de la UI Mobile en red real sigue **NOT_RUN**.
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
original/SSE/Control commands. `64d831a1` sigue siendo histórico. El harness
v2.1 certificó AirCat adversarial, Control handoff y SSE restart a nivel
contrato; la UI Mobile adversarial y el hardware físico siguen NOT_RUN.
