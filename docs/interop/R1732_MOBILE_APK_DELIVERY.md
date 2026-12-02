# R1.7.3.2 — Mobile APK Delivery (FINAL CERTIFICATION)

## Terminal certification — 2026-12-02

- **Build/funcional:** `749a6b70c6d852b87c06e5af44734f8f94a02455`.
- **CI código:** run `46798891625`, intento 1, **9/9 PASS**.
- **Local:** 3056 app + 297 Link + 416 AirCat = **3769/0/4**; F-Droid 3056/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 856:** frozen-lab `627feea6…` (CA `dd69b57f…`), ZimaOS `ccc54794…` (CA `43f51795…`), Normal `34f8ca82…`, F-Droid `aa6caf8a…`; releases unsigned `d800243f…`/`beaed9e9…`.
- **Freeze:** `d8b9aaaf` validado (handoff `9fa6653e…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands.
- **NOT_RUN:** AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect/restart, ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


**Fecha:** 2 de diciembre de 2026
**Build SHA:** `749a6b70c6d852b87c06e5af44734f8f94a02455`
**Checkout:** limpio y detached en `/tmp/opencode/michi-mobile-frozen-b5e23e28` (sin working tree sucio).
**Funcional:** `749a6b70`; docs `c3d9cc24be27f1dc06768a12c7a9b69d8ca12d06`; docs CI `46801215905` intento 2 **9/9**; CI código `46798891625` 9/9; docs CI `46801215905` 9/9 (intento 2).
**Server freeze:** **FROZEN_CANDIDATE `d8b9aaafa6`** validado (`R1732_SERVER_FREEZE_HANDOFF.json` SHA-256 `9fa6653e…`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6`, tarball `0e2cdc67…`). `64d831a1` queda histórico.
**Directorio:** `build/verification/lote0732-apk/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-frozen-labca.apk` | `627feea688d4779fc0db413c2a38e5a28a45e258db1919fc5d4dcc0196a2b27c` | Sí (freeze) | Android Debug |
| `app-normal-debug-zimaos-ca.apk` | `ccc54794ff1e7c27a95ff77b17deed21b4b02e8aa287d985a33fdf09cb3952de` | Sí (ZimaOS) | Android Debug |
| `app-normal-debug.apk` | `34f8ca8265cc83b4e798484cff19e2b03e3d5ace77680ffda440dbd938d0b11c` | No | Android Debug |
| `app-fdroid-debug.apk` | `aa6caf8af7046388d37693c7daece3c72dc36c2a20989af2fa224b9a2de78538` | No | Android Debug |
| `app-normal-release-unsigned.apk` | `d800243face2a1f286940ed0f06935195aa7dc1186fd6768a2a48a0c2ccf4172` | No | Sin firmar |
| `app-fdroid-release-unsigned.apk` | `beaed9e9eb107c0fdcdd8b203f886ffc8daa6d8fca51b5f94615020b46632be0` | No | Sin firmar |

- `versionCode`: **856** (natural de `git rev-list --count 749a6b70`).
- `applicationId` debug: `org.michimusic.mobile.debug`; release `org.michimusic.mobile`.
- Firma debug: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- CA del freeze: `dd69b57ff520003e1c4fbf885029ba5385de1b8e49da9d7ec4692649ccce1257` (DER `a6ce9a2e…`), sólo en `app-normal-debug-frozen-labca.apk`.
- CA ZimaOS: `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` (DER `3d595303…`), sólo en `app-normal-debug-zimaos-ca.apk`. Las CAs son distintas y no se combinan.
- Standard/F-Droid/release sin `res/raw/michi_lab_ca.pem`; nunca se añade una segunda CA.
- `app-normal-debug-zimaos-ca.apk` valida el endpoint ZimaOS `192.168.31.69:19443`; `app-normal-debug-frozen-labca.apk` valida el harness `d8b9aaaf`.
- Release unsigned: **no publicable**.

## Emulador API 36

- APK lab `851` instalado con `adb install -r` sobre la versión previa, sin desinstalar ni borrar datos.
- `versionCode=851`, paquete `org.michimusic.mobile.debug`, `MainActivity` lanzada en frío (`Status: ok`).
- TLS/identidad contra el freeze `d8b9aaaf` (`https://192.168.31.224:19743`): **PASS**. AirCat original, SSE, PIN/QR/Home y Control commands se certificaron en JVM contra el mismo freeze; bordes no ejecutados quedan NOT_RUN.
- El APK de test Android (`androidTest`) corresponde al build de instrumentación local; el APK definitivo se verificó por separado.

## Reproducción desde checkout limpio

```bash
git worktree add --detach /tmp/opencode/michi-mobile-frozen-b5e23e28 b5e23e28
cd /tmp/opencode/michi-mobile-frozen-b5e23e28
cp /home/cristian/michi-music-mobile/local.properties .
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease
sha256sum app/build/outputs/apk/*/*/*.apk
```

No se reutilizaron hashes 843; todos los SHA-256 son de este build.

## Estado histórico

Los APK 841/843 y sus hashes quedan como evidencia histórica de fases anteriores.
No certifican el servidor congelado ausente.
