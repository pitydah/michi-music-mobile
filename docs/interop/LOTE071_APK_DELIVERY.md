# LOTE 07.1 — APK Delivery

**Fecha:** 30 de noviembre de 2026
**Código:** `69ed438b` sobre `b49b2b48`
**Builds:** runs `0064` (lab CA), `0065` (estándar/release)
**Directorio:** `build/verification/lote071-apk/` (no versionado)
**CI código:** run `46339744461` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46339744461).

## 1. Artefactos debug

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `f7b4173abbdabc67579a02a02ac56d38dd69268312eabf8d47abb835bb17ce90` | Sí | Android Debug |
| `app-normal-debug.apk` | `1f60d26f8df389cc87b8fc1a2553e1c7e4abc68d82eb2a2f8a8249eb3438f25b` | No | Android Debug |
| `app-fdroid-debug.apk` | `fe051bc0f165ebd7b4a6e4788c5d8f9d44dce1afd81c383cc816e84e44653317` | No | Android Debug |

- `applicationId`: `org.michimusic.mobile.debug`
- `versionCode`: **835**
- `versionName`: `0.1.0-alpha` (Normal) / `0.1.0-alpha-fdroid` (F-Droid)
- Certificado: `C=US, O=Android, CN=Android Debug`, SHA-256
  `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Mismo `applicationId`/certificado que LOTE 06/07: `adb install -r` es compatible
  sin desinstalar ni borrar datos.
- El PEM dentro del APK lab coincide con `~/MICHI-R172-TLS/ca.crt`:
  `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- Los APK estándar y el release no contienen `res/raw/michi_lab_ca.pem`.

## 2. Release (no publicable)

| Artefacto | SHA-256 | Firma |
|---|---|---|
| `app/build/outputs/apk/normal/release/app-normal-release-unsigned.apk` | `5556f49dba3d5c45234b7a7d34485357d4d75fe0de38654bc76ad51effded1e4` | Unsigned |
| `app/build/outputs/apk/fdroid/release/app-fdroid-release-unsigned.apk` | `0d3a65c139d6d4f379d1f7e2c6577e28f9588a4f985208579a9c22bdd98e0664` | Unsigned |

No se publica release: falta la firma autorizada. La CA de laboratorio no está
presente en ninguno de los dos.

## 3. Instalación para validación física

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote071-apk/app-normal-debug-labca.apk
```

- No desinstalar ni usar `pm clear`; la actualización conserva datos.
- El APK lab confía en la CA de laboratorio sólo mediante `debug-overrides`; el
  hostname/SAN y el pin SPKI siguen activos.
- Para el ZimaOS físico se debe usar el APK **lab-CA** si el certificado HTTPS es
  emitido por `Michi Lab Root CA`.
- El teléfono `26dfb91d` no estaba conectado durante este lote: instalación
  **BLOCKED_HARDWARE**, no verificada físicamente.

## 4. Reproducción

```bash
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease
```
