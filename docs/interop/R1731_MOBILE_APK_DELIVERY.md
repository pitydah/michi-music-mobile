# R1.7.3.1 — Mobile APK Delivery

**Fecha:** 30 de noviembre de 2026
**Base:** `a427f22f` + commits `2a4d31a9` (PIN Ed25519) y `26e46e2f39f3fa235b9bd766b8382361ba5ab140` (fixtures/tests).
**Directorio:** `build/verification/lote0731-apk/` (no versionado).
**CI código:** run `46522797740` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46522797740).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `2121bc88fddbcd1d882f31c42b169b4ba5df3c5dfa252adb68f17e17b57d2193` | Sí | Android Debug |
| `app-normal-debug.apk` | `bc2809ff4ace911b79ef17fa4523e1e37d768cf1d048543fae5fc4712d44c703` | No | Android Debug |
| `app-fdroid-debug.apk` | `fe6784186ba2a1532044cbc252f5fcc34c18202284e3d048739eea0220c0d445` | No | Android Debug |

- `applicationId`: `org.michimusic.mobile.debug`
- `versionCode`: **838**
- Certificado: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
  (mismo que LOTE 06/07/07.1).
- CA embebida idéntica a `~/MICHI-R172-TLS/ca.crt`:
  `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- Los APK estándar no contienen `res/raw/michi_lab_ca.pem`.
- Release Normal `ef0e6fe8bdf52af06c196ec9f94f147b5f9917cb847bd0e265eb46fe05926e43`
  y F-Droid `f867a75926ff4eb4e07f2b8b39123ab0cd61cc16bffc1c77d153a55076d3bd4b`,
  unsigned y sin CA lab; no publicables.

## Instalación

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0731-apk/app-normal-debug-labca.apk
```

No desinstalar ni borrar datos. La firma y `applicationId` son compatibles; el
`versionCode 838` supera al 835 de 07.1. El teléfono no estaba disponible:
instalación física **BLOCKED_HARDWARE**, no verificada.

## Reproducción

```bash
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease
```
