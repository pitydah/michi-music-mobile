# Estado MIM

## Checkpoint actual — R1.7.3.2 MASTER INTEGRATED (2026-12-02)

- **master:** merge `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a` (padres `55ab42bc` + `18da49e3`); **HEAD documental:** `254721fca2b12d30c7fba95f2328ec20b51049e9`; PR MERGED `2026-12-02T21:30:06Z`.
- **CI master:** run `46984230388`, intento 2, **9/9 PASS**; el intento 1 falló sólo por HTTP 429 de Maven Central/Room, no por código.
- **APK 868:** desde checkout limpio de `16f2d63b`: frozen-lab `7bc0afd9…` (CA `2b3fb172…`), ZimaOS `2901d717…` (CA `43f51795…`), Normal `474e376a…`, F-Droid `236d35e2…`; releases unsigned `e536fac4…`/`d09884d4…`; firma `ffc9339e…1fcf`.
- **Regresión:** app 3068 / F-Droid 3068 / core 1095 / data 1073 / player 234 / Link 297 / AirCat 416 = **6183 JVM, 0 fallos, 4 skips opt-in**; instrumentado **236/210/26/0**; lint/arquitectura/Room/builds PASS.
- **Micro:** `BLOCKED_WAITING_SERVER_FREEZE`; `origin/main` `9f198504`, PR #27 `a9df2bf6` open/draft, PR #26 `be9785c` open; handoff `d8b9aaaf` histórico.
- **Preservado:** Metadata, Artist, Intelligence, Atlas, Kitty, UI7/8/9, Signal Truth, Media3, library/playlists; `d223eb74` ya integrado como `e20de417`.
- **Estado:** `MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`; físico separado `NOT_RUN` (`26dfb91d` BLOCKED_HARDWARE).

## Checkpoint actual — R1.7.3.2 TERMINAL CERTIFICATION (2026-12-02)

- Mobile APK build `7d818a1b` (CAS pending/read-state); HEAD final `3ae175ee`; CI final `46927259186` **9/9**; docs `69a6f3ad`; CI docs `46930857776` **9/9**; freeze `FROZEN_CANDIDATE d8b9aaaf` (handoff `ab747a1d…`, CI 23/23).
- APK versionCode **859** desde checkout limpio: frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), standard `357bf1e8…`, F-Droid `7a39eae4…`; releases unsigned.
- Lab real: PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands PASS; harness v2.1 PASS AirCat adversarial/Control handoff/SSE restart; ZimaOS TLS APK PASS contra `192.168.31.69`.
- Local: 3063 app + 297 Link + 416 AirCat = **3776/0/4**; F-Droid 3063/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- Pendiente/ NOT_RUN: cliente Mobile adversarial en UI (cancel/resume/red), ZimaOS físico (`be9785c`, no freeze), teléfono `26dfb91d` BLOCKED_HARDWARE. PR #33 draft. Estado `LOCAL_GO_WITH_GAPS`.

## Checkpoint actual — LOTE 06 en working tree (2026-11-29)

- **Estado global:** LOTE 05 publicado en `f07e53e8e07d84e25cf63e962f837842ed6cd3c1`; CI `46203961122` 9/9 PASS. LOTE 06 implementado en `8e27cf57d5fbcabc9c0174f7241b0412d43a6d1b` y documentado en `727bfdfd39e5618c96f8beb665a8ca13512731d0`; CI [run `46215626283`](https://github.com/pitydah/michi-music-mobile/actions/runs/46215626283) **9/9 PASS**. No reinstalar ni repetir Lotes 01–05.
- **Baselines externos (convergencia, no blocker):** Micro `f7d0923e1dcb388e8450b89a49702f81e2704c99` (R1.7.1, vendor Link `3dcf34a`) y Link `c21692c8a47e6d141df8d3a26fed619a1cc531ff` (R1.7.2), read-only. R1.7.2 apareció durante el lote y no se consumió; el emisor ML-006 implementado es compatible con el formato R1.7.1/R1.7.2. No tocado por Mobile; Micro/Link presentaron cambios upstream durante el cierre (HEAD sin cambios). R1.7.1 publica ML-006 serverless presence; Mobile la implementó.
- **Avance Lote 05:** 84.0/100 (publicado). **Avance Lote 06:** 73.5/100 (caché 14/15, presencia ML-006 13/15, Home 14/15, AirCat 8/10, Control 7.5/10, enrollment/UX 7/10, integración Micro real 5/20 PARTIAL, APK/docs 5/5).
- **Avance global MIM (implementación):** 95.0/100 conservado; Lote 05 se mide aparte y no se suma al denominador histórico para evitar doble conteo.
- **Verificación JVM Lote 06:** link 277 (1 skipped lab opt-in, 0 fallos); app normal/fdroid 3013/3013; core 1095; data 1073; player 234; aircat 414; `./gradlew test` repo-wide PASS (run 0141, 497 s). Lint PASS (run 0151). Lab TLS real con LinkClient PASS (run 0146) contra Micro `f7d0923` (TLS+SPKI+PoP).
- **Instrumentado/APK:** API 36 **PASS** 232/0/25 (run 0147); APK debug **PASS** (run 0148), release unsigned **PASS** (runs 0149/0150); SHA en `14_MIM06_APK_DELIVERY.md`.
- **Certificación real:** `REAL_NETWORK` completo, `PHYSICAL_ANDROID`, `ZIMAOS_PHYSICAL`: **NOT_RUN**. Solo se verificó TLS/PoP del servidor de laboratorio; no Home/AirCat/Android E2E.
- **Trabajo pendiente exacto:** MIM06-07 completo de Home/AirCat/Control/biblioteca en Android/ZimaOS; el APK y la documentación ya están generados. Luego laboratorio A–O con Micro R1.7.1.
- **Repo:** `/home/cristian/michi-music-mobile`; solo Mobile modificado y publicado. Micro/Link/Player/Stream intactos. Laboratorio efímero en `/tmp/opencode` con volúmenes sintéticos; no se tocó el repo Micro.
- **Bloqueos reales:** ninguno P0 reproducido en Mobile. Límite de certificación: sin servidor LAN/ZimaOS ni físico (`REAL_NETWORK`/`PHYSICAL_ANDROID`/`ZIMAOS_PHYSICAL` = NOT_RUN). Sin commit/push/merge/force.

## Cambios principales LOTE 06

1. `MichiVerificationCache` guarda evidencia por `scheme+host+port+networkGeneration+boot+publicKeyHint`; `SyncViewModel` converge observaciones originales, no la lista ya reducida, con límite de concurrencia, TTL monotónico, backoff y cancelación.
2. ML-006 R1.7.1: `MichiClientPresence` firma `client_presence` serverless sin host/port; `LinkDiscovery` emite cada 25 s con TTL 2/60 s; `ClientPresencePublisher` incrementa generación y solo emite en foreground.
3. `HomeSessionAuthority.ensureAuthenticated` revalida identidad local, membership, ancla, pin, origen y trust generation; `invalidateIfGeneration` evita que 401 viejos maten una sesión nueva.
4. AirCat derivado exige que el pin/origen/cliente/servidor coincidan con el lease Home y falla cerrado; tests de pin y cliente distintos.
5. Control captura snapshot de gesto (queue/version/boot/item/track/generation) y no lo sustituye por refrescos; handoff captura cola/posición antes de suspender.
6. Enrollment/biblioteca siguen soportados; se preservaron Media3, UI9, Metadata Editor, Artist Enrichment, Intelligence, Kitty y settings.

## Cambios principales LOTE 05

1. Discovery continuo con bootstrap visible de 10 s y recepción Whisker/mDNS mientras Devices está visible.
2. `MichiVerificationCache` contextual (michi_id/host/port/boot/public key) con TTL, single-flight y late-response fencing.
3. NSD generacional con listener por sesión, timeout 5 s, cola 32 y unregister exacto.
4. `DeviceIdentityEvidence`; endpoint PoP R1.7 verificado cuando `endpoint_identity_proof_v1` está anunciado.
5. `HomeSessionAuthority` publica lease bajo `stateLock` atómico.
6. Transportes AirCat derivados con `authorityGuard`.
7. Fast discovery probe R1.7 y `queue_version=0`; jump remoto sin fallback por índice.
8. `HomeEnrollmentSurfacePhase` compartido: Devices/AirCat/SyncViewModel proyectan la acción faltante y `ConnectionManager` no publica CONNECTED sin lease Home verificado.
9. Handoff con confirmación acotada de track/lifecycle, rollback del destino huérfano, audio local preservado y matching exacto (hash o firma metadata normalizada).
10. `EventClient` con tests de reinicio/reconexión, bearer releído y handshake no-SSE rechazado.
11. `ConnectionManager` con seam determinista para rotación IP y recuperación offline.

## Cambios principales LOTE 04

1. **Whisker:** BLAKE3 directo, rate limit por fuente, replay/TTL/dedup, selección de interfaz multicast, TTL 1 y lock/lifecycle.
2. **mDNS:** `MichiNsdDiscovery` con `NsdManager` actual (callback API 34), IPv4/IPv6, TXT, lost, restart por `ConnectivityManager`.
3. **Registro/convergencia:** `MichiDiscoveryConvergence` agrupa por `michi_id`; `MichiDiscoveryVerifier` exige `/server/info` antes de `SERVER_VERIFIED`; `server_id`/`server_boot_id`/`home_id`/`receiver_id` separados.
4. **UI:** `MichiDevicePhase` con estados honestos; diagnóstico técnico oculto hasta verificar/vincular.
5. **Home auth:** política explícita `PUBLIC/LEGACY_DEVICE/HOME_SESSION/ADMIN`; lease con `homeId`+`clientMichiId`+`serverMichiId`+origen+SPKI+generación; sin fallback Home→legacy; `/server/info` público.
6. **AirCat:** `pinnedAirCatSession` hereda el bearer Home verificado (bug de pérdida corregido).
7. **R1.5:** jump por `queue_item_id`, `queue_id`, `expected_queue_version`, `server_boot_id`; add-next atómico; 409 tipados; lifecycle/nullable/mute; `reconcileQueue`.
8. **SSE:** rebinding por generación Home, cierre de listeners viejos, refresco playback+queue, rechazo de eventos tardíos.
9. **Control/handoff:** comandos canónicos y guard de IDs MediaStore/SAF.

## Qué no repetir

- No reinstalar, resetear, borrar memoria ni rehacer Lote 02/03.
- No commit/push/merge/force sin autorización.
- No escribir en Micro/Link/Player/Stream.


## LOTE 07 — Pairing Recovery (2026-11-29, publicada — PR #33)

- **Base:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` (LOTE 06 publicado).
- **Rama:** `fix/lote07-pairing-recovery` publicada en `origin`. **HEAD de código:** `a5e340234a18539383e0809ccdeded7ff94a0e3e`. **PR:** https://github.com/pitydah/michi-music-mobile/pull/33 (draft, sin merge).
- **Commits:** `02c60262`, `fac276a9`, `904c08ec` + documentación.
- **CI:** run `46328202852` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852).
- **Micro/Link:** R1.7.2 `be9785cac5d1a464a9405d18d8516dc5f264e94a` / `c21692c8…`, solo lectura. No se consumió R1.7.3.
- **Cambios:** clasificador Home/canónico/legacy; `SERVER_CODE` ya no llama `pair/start` anónimo; claim público del UUID; Home prioritario; TLS no confiable explícito; sesión de receptor antes del código; `CONNECTED` sólo con operación protegida; CA debug opt-in.
- **Tests:** app 3028 + Link 281 (1 skip opt-in) + AirCat 414 = **3723 JVM PASS**; instrumentado API 36 **207/0/25 PASS**; lint Normal Debug PASS. Workflow `a5615292173a231d298ccef17b151600`, runs 0042/0043/0046.
- **APK:** Normal lab-CA `97c71225…`, Normal `5bb348d4…`, F-Droid `54a96e12…`; firma debug `ffc9339e…` compatible con LOTE 06.
- **Estado:** `PUSHED_CI_GREEN` (código); `ZIMAOS_PHYSICAL` **NOT_RUN**, instalación en `26dfb91d` **BLOCKED_HARDWARE**.
- **Siguiente:** instalar el APK lab-CA en el teléfono físico, ejecutar `LOTE07_ZIMAOS_VALIDATION.md`, coordinar Micro R1.7.3 y no declarar PASS sin evidencia.


## LOTE 07.1 KILLCRITIC — Clarificación correctiva (2026-11-30, PR #33)

- **Base:** `b49b2b48e5fb40a025e93561e71e753d66cb6ec1` (LOTE 07 publicado). **HEAD código:** `69ed438b`. Rama `fix/lote07-pairing-recovery`; PR #33 draft, sin merge.
- **Micro auditado:** R1.7.3 `9c6232c5e7fea4584e6590476c38aa5311b84e16` (read-only). Link `c21692c8…` (read-only).
- **Corregido:** QR legacy real `michi/v1` con URL no confiable; claim atado al peer verificado+PoP y rechazo Home; reutilización de membership Home antes de QR; serialización `purpose`/`membership.version/roles`; CA como input de contenido; 429+Retry-After; epoch de pairing/claim.
- **Tests:** app 3042 + Link 292 (2 skip opt-in) + AirCat 414 = **3748 JVM PASS**; instrumentado API 36 **208/0/26** (run 0066); TLS Android lab **1/1**; Home/QR lab reales **PASS** (revocación `INVALID_TOKEN`).
- **APK:** Normal lab-CA `f7b4173a…`, Normal `1f60d26f…`, F-Droid `fe051bc0…`; versionCode 835; firma `ffc9339e…` compatible.
- **Estado:** `IMPLEMENTED_TESTED_REAL_LAB`; `ZIMAOS_PHYSICAL` **NOT_RUN**, teléfono `26dfb91d` **BLOCKED_HARDWARE**. Release sin firma.
- **CI código:** run `46339744461` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46339744461); HEAD documental se valida al publicar.
- **Siguiente:** instalar lab-CA en el teléfono físico, validar Home/QR en ZimaOS y registrar el CI del HEAD documental.


## LOTE 07.3.1 KILLCRITIC — R1.7.3.1 Final Closure (2026-11-30, commits publicados)

- **Base:** `a427f22f` (07.1). **Código:** `26e46e2f39f3fa235b9bd766b8382361ba5ab140` (commits `2a4d31a9`, `26e46e2f39f3fa235b9bd766b8382361ba5ab140`). **Micro:** R1.7.3.1 `a1d04ec7a696521452f5c5069e4bc82fd43dc5bb` (read-only). **Link:** `c21692c8…` (read-only).
- **Cambios locales:** `ED25519_CHALLENGE` abre sesión y pide PIN (antes confirmaba con `pin=null`); `PairConfirmRequestDto.pin` no nullable; fixtures canónicos R1.7.3.1 (server-info, QR legacy, Home QR, serialización); tests de contrato.
- **Tests:** app 3043 + Link 296 (2 skip opt-in) + AirCat 416 = **3755 JVM PASS**; instrumentado **208/0/26**; TLS Android 3.1 **1/1**; lab 3.1 QR claim + Home auth/revoke **PASS**; lint/F-Droid/Room/arquitectura **PASS**.
- **APK:** `lote0731-apk` versionCode 838, lab-CA `2121bc88…`, Normal `bc2809ff…`, F-Droid `fe678418…`; firma `ffc9339e…`, release unsigned sin CA.
- **Estado:** `IMPLEMENTED_TESTED_REAL_LAB`; `ZIMAOS_PHYSICAL` **NOT_RUN**, `26dfb91d` **BLOCKED_HARDWARE**. CI código run `46522797740` **9/9 PASS**; HEAD documental se valida al publicar.
- **Siguiente:** CI del HEAD documental, upgrade ZimaOS R1.7.3.1 y prueba física Home/QR/revocación.


## LOTE 07.3.2 — R1.7.3.2 FINAL CONVERGENCE (2026-11-30, histórico; ver FINAL CLOSURE 2026-12-01)

- **Base:** `97a327d6`; **código:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`); **Micro final:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` (imagen `r1.7.3.1-6b2dc75e02`); **Link:** `c21692c8…` read-only.
- **Cambio de producción:** `MEMBERSHIP_STALE` explícito (limpia certificado/pending, fase y proyección propias, QR nuevo), `MEMBERSHIP_STORE_UNAVAILABLE` como BACKOFF no revocatorio; UI no muestra CONNECTED falso.
- **Lab final:** QR legacy claim, Home enrollment/aprobación/auth, PIN Ed25519 real con PIN leído del admin HTTPS, revocación y TLS Android contra `6b2dc75` **PASS**.
- **Tests:** app 3046 + Link 296 + AirCat 416 = **3758 JVM PASS**, 0 fallos, 4 skips opt-in sin lab; con lab activo PIN real PASS. Instrumentado **208/0/26**; lint/F-Droid/Room/arquitectura PASS.
- **APK:** `lote0732-apk` versionCode 841; lab-CA `09bdb91f…`, Normal `1cfae87c…`, F-Droid `40f75d31…`; release unsigned sin CA.
- **Estado:** IMPLEMENTED_TESTED_REAL_LAB; `ZIMAOS_PHYSICAL` NOT_RUN; `26dfb91d` BLOCKED_HARDWARE. CI de código: **PASS 9/9**, run 46544195795 (intento 2).
- **Docs:** commit `26355cfb1f0fcf21b0e802233bed1a56b086f968`; CI documental run `46548541776` (intento 2) **9/9 PASS**. Intento 1: Job G falló por timeout flaky de `GenreDetailHeaderComposeTest`; el test local pasó 5/5 y el rerun verde.
- **Siguiente:** upgrade ZimaOS y certificación física. PR #33 sigue draft.


## LOTE 07.3.2 FINAL CLOSURE — R1.7.3.2 KILLCRITIC (2026-12-01, working tree sin commit)

- **Base:** `c01631d9`; **código publicado:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (`03df176f`, `cfd1d8fa`, `a3bced8a`); docs `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.
- **Micro funcional definitivo:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`; doc `6c65f7ca92061f7615176e0b687d33bc0f4efdd9`; imagen `r1.7.3.2-64d831a142` (`sha256:56134e4f…`); tarball `318df524…`. Link `c21692c8…`.
- **Nuevos estados:** `MEMBERSHIP_STORE_CORRUPT` (fail-closed, sin lease, membresía conservada, backoff 60 s); `SESSION_STORE_UNAVAILABLE` → BACKOFF; `MEMBERSHIP_STALE`/`MEMBER_REVOKED` con compare-and-clear y `MEMBERSHIP_SUPERSEDED`.
- **Lab real:** `/server/info` 64d, QR legacy, Home enrollment/auth/revoke, PIN wrong/replay/429, TLS Android, AirCat manifest/authorize/download/SHA-256/nonce replay/post-revocación, SSE evento/cierre por revocación **PASS**.
- **Control:** play real bloqueado por `409 NO_OUTPUT_SELECTED`; volume/stop PASS; convergencia play/pause/seek/queue/handoff **NOT_RUN**.
- **Tests:** app 3051 + Link 296 (1 skip) + AirCat 416 = **3763 JVM**, 0 fallos, 1 skip; F-Droid 3051/0/0; instrumentado 208/0/26; lint/Room/arquitectura PASS.
- **APK:** `lote0732-apk` versionCode 843; lab `5ff682d3…`, Normal `a9002d21…`, F-Droid `3cd6dcd3…`; release unsigned `79d70a36…`/`37c5f4d2…`; CA lab sólo debug.
- **CI código:** run `46746783142` (intento 3) **9/9 PASS** en `a3bced8a`; intentos 1/2 fallaron en tests instrumentados no relacionados y pasaron localmente. CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`. **Físico:** `ZIMAOS_PHYSICAL` NOT_RUN; `26dfb91d` BLOCKED_HARDWARE.
- **Siguiente:** CI documental, certificación física ZimaOS/teléfono y output real para Control.
