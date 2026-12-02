# R1.7.3.2 — Mobile APK Delivery (FINAL CERTIFICATION)

## Terminal certification — 2026-12-02

- **Build/APK:** `7d818a1b0aae09e1fd6b7d3b5a19666df626dded`; **HEAD final (código+tests):** `3ae175ee8223730f9c6c6d00513c5d4e6422c586`.
- **CI código:** run `46927259186` (workflow_dispatch), **9/9 PASS**.
- **Local:** 3063 app + 297 Link + 416 AirCat = **3776/0/4**; F-Droid 3063/0/2; instrumentado **236/210/26**; lint/Room/arquitectura PASS.
- **APK 859:** frozen-lab `f1f4c38e…` (CA `95a4c8fd…`), ZimaOS `87e50131…` (CA `43f51795…`), Normal `357bf1e8…`, F-Droid `7a39eae4…`; releases unsigned `78be9929…`/`e82461fa…`.
- **Freeze:** `d8b9aaaf` validado (handoff `ab747a1d…`, CI 23/23); ZimaOS endpoint `be9785c`, TLS APK PASS pero versión no frozen.
- **PASS:** CAS, pending preservation, read FOUND/ABSENT/CORRUPT/UNAVAILABLE, PIN/QR/Home/TLS/AirCat original/SSE event+revoke/Control commands; harness v2.1 AirCat adversarial/Control handoff/SSE restart PASS.
- **NOT_RUN:** cliente Mobile adversarial en UI (cancel/resume/red), ZimaOS físico, teléfono `26dfb91d` (BLOCKED_HARDWARE).


**Fecha:** 2 de diciembre de 2026
**Build SHA:** `7d818a1b0aae09e1fd6b7d3b5a19666df626dded`
**Checkout:** limpio y detached en `/tmp/opencode/michi-mobile-frozen-7d818a1b` (sin working tree sucio).
**Funcional:** `7d818a1b`; docs `4e7d51b036a630047840ba270231809fabf968cf`; docs CI `46920679811` **9/9**; CI código `46927259186` 9/9; docs CI `46920679811` 9/9.
**Server freeze:** **FROZEN_CANDIDATE `d8b9aaafa6`** validado (`R1732_SERVER_FREEZE_HANDOFF.json` SHA-256 `ab747a1d…`, CI `46766172279` 23/23, imagen `r1.7.3.2-d8b9aaafa6`, tarball `0e2cdc67…`). `64d831a1` queda histórico.
**Directorio:** `build/verification/lote0732-apk/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-frozen-labca.apk` | `f1f4c38ed6eb196fa5bd027cd881ff83e2dde1ef3d3bc3069a0ce7f3c63d2435` | Sí (freeze terminal) | Android Debug |
| `app-normal-debug-zimaos-ca.apk` | `87e50131c86218b2f9d743c19d8d4330091cf03793a98345809192aa1ed608fd` | Sí (ZimaOS) | Android Debug |
| `app-normal-debug.apk` | `357bf1e8d688c0316c64ffb255ed8c61852c2a3979b19a23ca67e834040073e4` | No | Android Debug |
| `app-fdroid-debug.apk` | `7a39eae4c69a254b8f034b00519429872ea50ece5126ebf9cd83f3b62427db21` | No | Android Debug |
| `app-normal-release-unsigned.apk` | `78be99294a8e3d16f7a336e443b52943c28518e5792398eaa91fc722d39da90b` | No | Sin firmar |
| `app-fdroid-release-unsigned.apk` | `e82461fab9b0af49555736ffbeb2f32f3ab2b3ca9686c17dda38118960a33d99` | No | Sin firmar |

- `versionCode`: **859** (natural de `git rev-list --count 7d818a1b`).
- `applicationId` debug: `org.michimusic.mobile.debug`; release `org.michimusic.mobile`.
- Firma debug: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- CA del freeze: `95a4c8fda8253afb75d0d4d0e0245ca171a33859b390f4e25bda902bba605172` (DER `c3e06bac…`), sólo en `app-normal-debug-frozen-labca.apk`.
- CA ZimaOS: `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` (DER `3d595303…`), sólo en `app-normal-debug-zimaos-ca.apk`. Las CAs son distintas y no se combinan.
- Standard/F-Droid/release sin `res/raw/michi_lab_ca.pem`; nunca se añade una segunda CA.
- `app-normal-debug-zimaos-ca.apk` valida el endpoint ZimaOS `192.168.31.69:19443`; `app-normal-debug-frozen-labca.apk` valida el harness `d8b9aaaf`.
- Release unsigned: **no publicable**.

## Emulador API 36

- APK lab `851` instalado con `adb install -r` sobre la versión previa, sin desinstalar ni borrar datos.
- `versionCode=851`, paquete `org.michimusic.mobile.debug`, `MainActivity` lanzada en frío (`Status: ok`).
- TLS/identidad contra el freeze `d8b9aaaf` (`https://192.168.31.224:19743`): **PASS**. AirCat original, SSE, PIN/QR/Home y Control commands se certificaron en JVM contra el mismo freeze; el harness v2.1 cubrió los bordes adversariales/Control/SSE. La UI Mobile de esos bordes queda **NOT_RUN**.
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
