# R1.7.3.2 — Mobile APK Delivery (FINAL CLOSURE)

**Fecha:** 1 de diciembre de 2026
**Código:** `a3bced8a02d5fbf587665e6b89e10339e776ca69` (`03df176f`, `cfd1d8fa`, `a3bced8a`); APK construidos del mismo contenido de producción.
**Docs:** `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb`; **Docs CI:** run `46757233378` (intento 2) 9/9 PASS.
**Micro certificado:** `64d831a1425ae7dfeb70c2094a0172502c9984f9`.
**Micro imagen/tarball:** `r1.7.3.2-64d831a142` (`sha256:56134e4f…`) /
`318df52493131ce35bd1374ce84a57e354c1f9dcab42c999d68d4a4a6cc211cf`.
**Directorio:** `build/verification/lote0732-apk/` (no versionado).
**Nota de build:** el `versionCode` 843 se fijó al construir, cuando era el conteo natural del repositorio. Los commits posteriores son tests/docs y elevan el conteo de commits, pero no cambian el código de producción; 843 sigue siendo monotónico sobre 841. No se usó override y los hashes siguen vigentes para `a3bced8a`.

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `5ff682d3b0160b3ee4aa35ac510f4532a0e9f6b2c04d28eb7d40188e757d41a1` | Sí | Android Debug |
| `app-normal-debug.apk` | `a9002d219d6a647834da5faf3fb833508cfd24f4e15a36dde531f701bc1f30f6` | No | Android Debug |
| `app-fdroid-debug.apk` | `3cd6dcd3258a8944a41bef4d9361e82fd0f322cbafee689618f72c9227438645` | No | Android Debug |
| `app-normal-release-unsigned.apk` | `79d70a36eb74a051cd171410179c4f5278149013dedf78e9a7cd40c37b08e7da` | No | Sin firmar |
| `app-fdroid-release-unsigned.apk` | `37c5f4d250359ee16efc917e11e4d7b0b44457c0d8dada1bac55830742af64df` | No | Sin firmar |

- `versionCode`: **843**; `versionName`: `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- `applicationId` debug: `org.michimusic.mobile.debug`; release:
  `org.michimusic.mobile`.
- Firma debug: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- CA embebida idéntica a `~/MICHI-R172-TLS/ca.crt`:
  `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- Sólo el APK lab-CA contiene `res/raw/michi_lab_ca.pem`; estándar, F-Droid y
  release no contienen CA.
- Release unsigned: **no publicable**.

## Instalación

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0732-apk/app-normal-debug-labca.apk
```

No `pm clear`, no uninstall, no wipe. Misma firma/applicationId; versionCode 843
supera al 841/838. Teléfono ausente: **BLOCKED_HARDWARE**.

## Reproducción

```bash
# Código de producción; versionCode 843 se fijó al construir (monotónico sobre 841).
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease
sha256sum build/verification/lote0732-apk/*.apk
```

Los hashes son de esta reconstrucción; no se reutilizaron los del borrador 841. CI del código `a3bced8a`: run `46746783142` (intento 3) 9/9.
