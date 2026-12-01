# R1.7.3.2 — Mobile APK Delivery

**Fecha:** 30 de noviembre de 2026
**Código:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`); APK reconstruidos después de publicar el código, sin reutilizar hashes del borrador 839.
**Micro final verificado:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920`.
**Directorio:** `build/verification/lote0732-apk/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `09bdb91f4f23b09ea7b29d0d5035790702d7a25838e3d58ffb26d63624ed52d3` | Sí | Android Debug |
| `app-normal-debug.apk` | `1cfae87c12e7561c870397a976f0f88b1e775d737406b3a9d49fef55e57c2c8d` | No | Android Debug |
| `app-fdroid-debug.apk` | `40f75d31e6c20a9e1292239d01f5706c206e6bd8aa796e6e9890cf0734dec067` | No | Android Debug |

- `versionCode`: **841** (monotónico > 838 de 07.3.1; incrementado por los commits `62a4e6d0`/`b5c9af5f`).
- `applicationId`: `org.michimusic.mobile.debug`.
- Certificado: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- CA embebida idéntica a `~/MICHI-R172-TLS/ca.crt`:
  `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- APK estándar/F-Droid sin `res/raw/michi_lab_ca.pem`.
- Release Normal unsigned `adef18416cf463eec3567bef8916b29ad3f206f8fc5260c862ef01b7a0e0f398`;
  F-Droid unsigned `4b8e5c90272c7398d55289be83bd10024159e9f460460264619e5fa357884c8b`.
  No publicables; sin CA lab.

Los cinco APK están en `build/verification/lote0732-apk/`. La compilación release
sufrió un crash transitorio del detector `GradleDetector` de lint-vital en el
primer intento; el rerun del mismo comando terminó **PASS** sin desactivar lint
ni relajar gates. CI de código: **9/9 PASS**, run `46544195795` (intento 2); CI documental **9/9 PASS**, run `46548541776` (intento 2).

## Instalación

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0732-apk/app-normal-debug-labca.apk
```

No desinstalar ni borrar datos. Misma firma/applicationId; versionCode 841 supera
al 838 instalado. Teléfono no disponible: **BLOCKED_HARDWARE**.

## Reproducción

```bash
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease
```

Los APK se generaron con el código de producción idéntico a `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (el segundo commit es test-only). No se reutilizaron hashes de lotes anteriores.
