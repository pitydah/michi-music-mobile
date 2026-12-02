# R1.7.3.2 — Mobile E2E Handoff (FINAL CLOSURE)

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


**Estado:** `ZIMAOS_PHYSICAL` **NOT_RUN**; teléfono `26dfb91d`
**BLOCKED_HARDWARE**.
**Docs:** `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`; **Docs CI:** run `46757233378` (intento 2) 9/9 PASS.
**Lab real:** Micro `64d831a1`, imagen `r1.7.3.2-64d831a142`,
tarball `318df524…`, PASS para QR legacy, Home, PIN real, TLS Android, AirCat
con integridad, SSE connect/event/revoke.
**Código:** `a3bced8a` (`03df176f`, `cfd1d8fa`, `a3bced8a`); CI `46746783142` (intento 3) **9/9 PASS**; docs `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`.

## 1. Artefactos

```text
build/verification/lote0732-apk/app-normal-debug-labca.apk
build/verification/lote0732-apk/app-normal-debug.apk
build/verification/lote0732-apk/app-fdroid-debug.apk
build/verification/lote0732-apk/app-normal-release-unsigned.apk
build/verification/lote0732-apk/app-fdroid-release-unsigned.apk
```

`versionCode 843`, `org.michimusic.mobile.debug`, firma debug `ffc9339e…1fcf`,
CA lab del freeze `3d2d904b…`; estándar/F-Droid/release sin CA. Release unsigned no
publicable.

## 2. Instalación sin pérdida

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0732-apk/app-normal-debug-labca.apk
```

No `pm clear`, no uninstall, no wipe. Actualización sobre 841/838 compatible por
firma/applicationId y versionCode monotónico.

## 3. Prueba física (cuando exista autorización)

1. Confirmar ZimaOS con `/server/info` commit esperado. Rechazar tags/imágenes
   sin procedencia; verificar imagen/digest y tarball.
2. Verificar CA privada + SPKI del QR; nunca `curl -k` ni trust-all.
3. Home-capable: QR Home → aprobación admin → membership → auth → operación
   protegida. No PIN automático.
4. Legacy/no-Home: QR `michi/v1` o PIN explícito; PIN sólo del admin.
5. Revocación admin: la app debe dejar de operar; reinicio/rollback no debe
   resucitar. `MEMBERSHIP_STALE` debe pedir QR nuevo, no “revocado”.
   `MEMBERSHIP_STORE_CORRUPT` debe mostrar diagnóstico y no borrar la membresía.
6. AirCat: manifest/authorize/download con lease Home, SHA-256 de archivo,
   cancelación/revocación en vuelo; no Stream-as-file-server.
7. Control: requiere un output/receptor pareado real. El lab devolvió
   `NO_OUTPUT_SELECTED`; no declarar PLAY/PAUSE/SEEK/HANDOFF sin ese output.
8. Discovery real multicast/mDNS y cambio IP; separar de la certificación lab.
9. SSE: reconnect/reauth/cambio IP/restart real; el lab sólo cubrió
   connect/event/revoke.

## 4. Evidencia a capturar

- `/server/info` commit/capacidades; `adb logcat` sin PIN/tokens.
- Capturas de Home/QR/PIN/revocado/stale/corrupt-store.
- `sha256sum` de APK y `apksigner verify --print-certs`.
- Resultado de `/playback/state` protegido, AirCat SHA-256 y SSE.
- `adb devices` con `26dfb91d`; no simular.

## 5. Límites

El lab es un contenedor aislado de host, no ZimaOS físico. Control real sin
output, AirCat cancel/resume/mid-stream y SSE reconnect/reauth/IP/restart no se
ejecutaron. CI código `a3bced8a` run `46746783142` (intento 3) 9/9; CI documental: run `46757233378` (intento 2) **9/9 PASS** en `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`. Los APK son artefactos del código `a3bced8a` con versionCode 843.

---

## Cierre 2026-12-02 — entrega bloqueada por freeze

- APK definitivo de este cierre: versionCode **851**, build limpio `b5e23e28`,
  hashes en `R1732_MOBILE_APK_DELIVERY.md`; lab-CA instalado y lanzado en
  emulador API 36.
- Freeze `FROZEN_CANDIDATE d8b9aaaf` validado: PIN/QR/Home/TLS/AirCat original/SSE
  event+revoke/Control commands **PASS**; harness v2.1 adversarial/Control/SSE restart **PASS**; UI Mobile adversarial NOT_RUN.
- Control: harness v2.1 **PASS** con output simulado; UI Mobile remota **NOT_RUN**.
- Físico `ZIMAOS_PHYSICAL` **NOT_RUN**; `26dfb91d` **BLOCKED_HARDWARE**.
- No desinstalar, no `pm clear`, no borrar datos; release unsigned.
