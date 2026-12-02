# R1.7.3.2 — Mobile APK Delivery (FINAL CERTIFICATION)

**Fecha:** 2 de diciembre de 2026
**Build SHA:** `b5e23e28c84699b83e9aebc6c6f422bfae709021`
**Checkout:** limpio y detached en `/tmp/opencode/michi-mobile-frozen-b5e23e28` (sin working tree sucio).
**Funcional:** `b5e23e28`; docs `00203c82`; CI `46776539577` (intento 2) **9/9**.
**Server freeze:** **BLOCKED_WAITING_SERVER_FREEZE**; no hay `R1732_SERVER_FREEZE_HANDOFF.json` aprobado. Los resultados de `64d831a1` son históricos, no certificación final.
**Directorio:** `build/verification/lote0732-apk/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-labca.apk` | `df288133b1a905ffd0c150c6b4f70c8861225de4976dfc1d86be098b3dc8e54a` | Sí | Android Debug |
| `app-normal-debug.apk` | `c55cf498c1ca7d40bf8346c4061380646867e50156493e30b2062f8eaa15015f` | No | Android Debug |
| `app-fdroid-debug.apk` | `1881364f78b6a55719687040f1c3546461c7ee3cf7061b16e58c2ea7f496745c` | No | Android Debug |
| `app-normal-release-unsigned.apk` | `47af6d3b1d6a000767bf83fc785cb728df98c36ec6ba0bd5431da1601ea5a739` | No | Sin firmar |
| `app-fdroid-release-unsigned.apk` | `8b7007b40d72b5aec9db10336b0c0f580111383e88069ffc9bbd2c1308e2e4a9` | No | Sin firmar |

- `versionCode`: **851** (natural de `git rev-list --count b5e23e28`).
- `applicationId` debug: `org.michimusic.mobile.debug`; release `org.michimusic.mobile`.
- Firma debug: `C=US, O=Android, CN=Android Debug`,
  SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- CA lab: `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`,
  sólo en `app-normal-debug-labca.apk`.
- Standard/F-Droid/release sin `res/raw/michi_lab_ca.pem`.
- Release unsigned: **no publicable**.

## Emulador API 36

- APK lab `851` instalado con `adb install -r` sobre la versión previa, sin desinstalar ni borrar datos.
- `versionCode=851`, paquete `org.michimusic.mobile.debug`, `MainActivity` lanzada en frío (`Status: ok`).
- TLS/identidad/enrollment/auth/AirCat/SSE contra servidor: **BLOCKED_WAITING_SERVER_FREEZE**; no se usó `64d831a1` como definitivo.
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
