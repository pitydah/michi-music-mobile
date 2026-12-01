# R1.7.3.2 — Mobile E2E Handoff

**Estado:** `ZIMAOS_PHYSICAL` **NOT_RUN**; teléfono `26dfb91d`
**BLOCKED_HARDWARE**.
**Lab ejecutado:** Micro `6b2dc75…`, imagen `r1.7.3.1-6b2dc75e02`, PASS para
QR legacy, Home, PIN real, revocación y TLS Android.
**Código:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`).

## 1. Artefactos

```text
build/verification/lote0732-apk/app-normal-debug-labca.apk
build/verification/lote0732-apk/app-normal-debug.apk
build/verification/lote0732-apk/app-fdroid-debug.apk
```

`versionCode 841`, `org.michimusic.mobile.debug`, firma debug
`ffc9339e…1fcf`, CA lab `43f51795…`; estándar/release sin CA.

## 2. Instalación sin pérdida

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0732-apk/app-normal-debug-labca.apk
```

No `pm clear`, no uninstall, no wipe. Actualización sobre 838/837 compatible por
firma/applicationId y versionCode monotónico.

## 3. Prueba física (cuando exista autorización)

1. Confirmar ZimaOS con `/server/info` commit esperado (`6b2dc75…` o el que el
   operador declare). Rechazar tags/imágenes sin procedencia.
2. Verificar CA privada + SPKI del QR; nunca `curl -k` ni trust-all.
3. Home-capable: QR Home → aprobación admin → membership → auth → operación
   protegida. No PIN automático.
4. Legacy/no-Home: QR `michi/v1` o PIN explícito; el PIN se lee sólo del admin.
5. Revocación admin: la app debe dejar de operar; reinicio/rollback no debe
   resucitar. `MEMBERSHIP_STALE` debe mostrar re-enrollment, no “revocado”.
6. AirCat: manifest/authorize/download con lease Home, SHA-256 de archivo,
   cancelación/revocación en vuelo; no Stream-as-file-server.
7. Discovery real multicast/mDNS y cambio IP; separar de la certificación lab.

## 4. Evidencia a capturar

- `/server/info` commit/capacidades; `adb logcat` sin PIN/tokens.
- Capturas de estados Home/QR/PIN/revocado/stale.
- `sha256sum` del APK y `apksigner verify --print-certs`.
- Resultado de `/playback/state` protegido y de AirCat.
- `adb devices` con `26dfb91d`; no simular.

## 5. Límites

El lab es un contenedor aislado de host, no ZimaOS físico. WSS Mobile, AirCat
real, Control real y discovery físico no se ejecutaron. CI del código **PASS
9/9** (run `46544195795`, intento 2); los APK son artefactos del código publicado.
