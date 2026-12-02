# R1.7.3.2 — Mobile E2E Handoff (FINAL CLOSURE)

## Terminal certification — 2026-12-02

- **Build/APK:** `7d818a1b0aae09e1fd6b7d3b5a19666df626dded`; **HEAD final (código+tests):** `3ae175ee8223730f9c6c6d00513c5d4e6422c586`.
- **CI código:** run `46927259186` (workflow_dispatch), **9/9 PASS**.
- **Local:** 3063 app + 297 Link + 416 AirCat = **3776/0/4**; F-Droid 3063/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 859:** frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), Normal `357bf1e8…`, F-Droid `7a39eae4…`; releases unsigned `78be9929…`/`e82461fa…`.
- **Freeze:** `d8b9aaaf` validado (handoff `ab747a1d…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands; harness v2.1 AirCat adversarial/Control handoff/SSE restart PASS.
- **NOT_RUN:** cliente Mobile adversarial en UI (cancel/resume/red), ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


> **ESTADO ACTUAL — 2026-12-02 (FROZEN CANDIDATE `d8b9aaaf`):** build/APK `7d818a1b` (clean checkout), HEAD `3ae175ee`, docs `69a6f3ad12277cc0c37a96463b50ad973728f88c`; docs CI `46930857776` **9/9**, CI final `46927259186` **9/9**, APK versionCode **859** (freeze CA `95a4c8fd…`, ZimaOS CA `43f51795…`). Freeze `FROZEN_CANDIDATE` validado: funcional `d8b9aaafa6`, doc `dccb9f2`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6` (`sha256:48598dbe…`), tarball `0e2cdc67…`. Lab real contra ese freeze: PIN/QR/Home/TLS Android/AirCat original/SSE event+revoke/Control commands **PASS**. Local: 3063 app + 297 Link + 416 AirCat = **3776 JVM/0 fallas/4 skips opt-in**; F-Droid 3063/0/2; instrumentado **236/210/26**. Contrato AirCat adversarial/Control handoff/SSE restart = **PASS** en harness v2.1; cliente Mobile adversarial en UI y físico = **NOT_RUN**.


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
