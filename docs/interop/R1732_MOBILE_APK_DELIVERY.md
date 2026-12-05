# R1.7.3.2 — Mobile APK Delivery (FINAL CANDIDATE)

## T5-HARDENING-01 — 2026-12-05

- **Candidato fusionado:** PR #34 MERGED como `fe781c08a26761f9dbde9ef2d0e2686f8d2146aa` (padres `043a5178` + `79aadcd6`; árbol `2543e097`, idéntico al candidato). HEAD funcional `e4a13617`; APK construido desde ese HEAD. CI funcional `47459895725` PASS 9/9 (attempt 1); CI post-merge de `master` `47475497498` PASS 9/9 (attempt 2).
- **versionCode:** **933**; `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- **Firma:** Android Debug v2, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- **Normal:** 259,271,956 B, `48a30c8bd2baca6f94fe41db69f2a220db1214d3c53d2db8a01c5c43be2423ce`.
- **F-Droid:** 259,271,968 B, `42cede44f29639467719c652339ce0fdb45daf633a3833b9eeadcd5e48dba53e`.
- **ZimaOS-CA:** 264,112,044 B, `aa97bc88c523d07f7410dca4d39628d027cdbb0d3cb7399ab5faf7d150e12bc1`, CA PEM `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- **Frozen-lab CA:** 264,112,044 B, `4d9b8bbd000673ccedb5152cf3bab7febd25a4e111fa83c3abd205db7986165a`, CA PEM `ea36217f4bdc576a3d688f16536475d8fa772ebc6e83d2bcfffa43bd0024f374` (lab `8c115891`).
- **Install/launch:** PASS en `emulator-5554`, PID 19418.
- **Histórico:** 868/891/898/905/914/921/926/931 preservados.

## Final Ascension IV — 2026-12-04 (HISTORICAL_ONLY)

- **Candidato:** `fix/r1732-post-merge-final-convergence`, HEAD funcional `43a04f71`, PR #34 DRAFT; CI definitivo 47383671524 9/9 PASS.
- **versionCode:** **926**; `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- **Firma:** Android Debug v2, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- **Normal:** 264,062,822 B, `0476fbf9f904d4da61a6e17b22be7297d7d3b60f8cd2e695527fb7d280492eb5`.
- **F-Droid:** 259,222,816 B, `6439eacf64285ea308633bc7b6a208c0f011788e2d264355d3d7386b38a4d287`.
- **ZimaOS-CA:** 264,062,892 B, `536d7165f91de08cf3494ba8d04c6c3b40aa649cf05ba66193e8c8c3f889e916`, CA PEM `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- **Frozen-lab CA:** 264,062,892 B, `e2bc09d0410fa66996c06f666ce0ecb2f82fbf087ed09c1df84a5da25814d2c4`, CA PEM `55c2fb93c8e97cda95414d09e82668f1195d720a6a33251e9b70a09b9476bce8`.
- **Install/launch:** PASS en `emulator-5554`, PID 7994.
- **Histórico:** 868/891/898/905/914/921 preservados.

## Final Ascension III — 2026-12-04 (HISTORICAL_ONLY)

- **Candidato:** `fix/r1732-post-merge-final-convergence`, HEAD funcional `aac187ba`, PR #34 DRAFT.
- **versionCode:** **914**; `versionName` `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- **Firma:** Android Debug v2, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- **Normal:** 264,045,218 B, `8fc8c7e5ca59375c543f563bae23b76bf18933b4b8ac85f0d783aedc7ad42a09`.
- **F-Droid:** 259,206,432 B, `82f6fff79679ceb1382788efa8c544678cb3d97772c8fa19fd6292ef2ec4031a`.
- **ZimaOS-CA:** 264,045,288 B, `ce9e77a98f5034b2dda15eb871c9bf560a79df68e4676f990e87fcef1fc09180`, CA PEM `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`.
- **Frozen-lab CA:** 264,045,288 B, `c5c371f539751a4b795e87ba526260660a24e99dc042a98b39b810e09e00e4ae`, CA PEM `6b8e2edf20e41331210421272d6d43bfdb4ffdf9ccfc7f473b836528003c8b6e`.
- **Install/launch:** PASS en `emulator-5554`, PID 5621.
- **Histórico:** 868/891/898/905 preservados.

## Integrated master — 2026-12-02 (HISTORICAL_ONLY)

- **master:** `16f2d63b7a48b1b1d8d5d92e51560c3160439f8a` (merge commit of PR #33).
- **Merge parents:** `55ab42bc628d6edd5c71d92caec9fdc6281b0f7e` + `18da49e30099e4ebabdf96d9091c63d0fea4f5bf`.
- **PR #33:** MERGED at `2026-12-02T21:30:06Z`, 45 commits, 96 files.
- **Master CI:** run `46975008809`, intento 2, **9/9 PASS**.
- **Build checkout:** clean detached worktree at `16f2d63b`, `/home/cristian/michi-mobile-master-16f2d63b-build`.
- **versionCode:** **868** (natural `git rev-list --count 16f2d63b`); > 859.
- **versionName:** `0.1.0-alpha` / `0.1.0-alpha-fdroid`.
- **applicationId:** debug `org.michimusic.mobile.debug`; release `org.michimusic.mobile`.
- **Firma debug:** v2, `C=US, O=Android, CN=Android Debug`, SHA-256
  `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- **Release:** unsigned, no publicable.

## Artifacts

Directorio: `build/verification/lote0732-integrated/` (no versionado).

| Artefacto | SHA-256 | CA lab | Firma |
|---|---|---:|---|
| `app-normal-debug-frozen-labca.apk` | `7bc0afd9591b1c7e4f4446804e6f00cb4be6d4b44a5433fd2d6bcd6ac20ec992` | Sí (harness efímero) | Android Debug v2 |
| `app-normal-debug-zimaos-ca.apk` | `2901d717304ead6d189c8b2ca38ec68a973ffde6f89d543b8b26cbe5accf1e78` | Sí (ZimaOS) | Android Debug v2 |
| `app-normal-debug.apk` | `474e376ae7cad349d34f6a168ce193058484069f83d0745969fe96e618510a72` | No | Android Debug v2 |
| `app-fdroid-debug.apk` | `236d35e2dcea3f4d514530512f17458368495cc26c4ce264d56e71bc6ca632c3` | No | Android Debug v2 |
| `app-normal-release-unsigned.apk` | `e536fac4979948d7ba5b90c46e64848da64d7f743b9cb55b5187f1721eee4b55` | No | Sin firmar |
| `app-fdroid-release-unsigned.apk` | `d09884d469f588d026883c67c874a84a0f55a8a7773a7b89f7e3d5f9dc54876d` | No | Sin firmar |

`apksigner verify --print-certs` confirma v2 y el certificado
`ffc9339e…1fcf` en los cuatro debug. Los releases no verifican (sin firma).

## CA separation

| CA | PEM SHA-256 | DER SHA-256 | Subject / serial |
|---|---|---|---|
| ZimaOS | `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` | `3d595303a8183e11d4f6e17f7c7086075bd99b2c226bce8ee0477cc16310d8a4` | `CN=Michi Lab Root CA` / `187965910C7D940A2969F986F39DC07E69CB74A1` |
| Harness efímero | `2b3fb1720f20840a2dda2809f7f4d9d09f6eb27bfb15a43084cd9639609cc335` | `dd84d7ca68fa032e8ab6ce6504e2cc9dd39f4cdbdbf3b18a216f0cadee210d54` | `CN=MichiR1732LabCA` / `2D58F154A30C8D0CFD670B0346210975970B718C` |

- Ambas CAs son distintas y no se combinan en un APK.
- `app-normal-debug-zimaos-ca.apk` valida TLS contra
  `https://192.168.31.69:19443` (`be9785cac5d1a464a9405d18d8516dc5f264e94a`,
  no el freeze).
- `app-normal-debug-frozen-labca.apk` valida TLS contra el harness efímero
  `https://10.0.2.2:19750` (imagen `d8b9aaafa6`, no un main integrado).
- Standard/F-Droid/release contienen `0` entradas `michi_lab_ca`.

## Exact-APK emulator verification (API 36)

- `app-normal-debug-frozen-labca.apk` instalado con `adb install -r`;
  `M71LabTlsInstrumentedTest` contra `https://10.0.2.2:19750`: **OK (1 test)**.
- `app-normal-debug-zimaos-ca.apk` instalado; TLS contra
  `https://192.168.31.69:19443`: **OK (1 test)**.
- `monkey -p org.michimusic.mobile.debug` lanzó la app; `pidof` devolvió
  proceso vivo y `dumpsys package` confirmó `versionCode=868`.
- El APK `androidTest` se usó sólo como arnés de instrumentación; **no es el
  entregable**.
- **No se ejecutó un E2E contra un Micro main integrado**: no existe todavía.
  Estado `BLOCKED_WAITING_SERVER_FREEZE`.

## Reproducción

```bash
git worktree add --detach /home/cristian/michi-mobile-master-16f2d63b-build \
  16f2d63b7a48b1b1d8d5d92e51560c3160439f8a
cd /home/cristian/michi-mobile-master-16f2d63b-build
cp /home/cristian/michi-music-mobile/local.properties .

./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug \
  :app:assembleNormalRelease :app:assembleFdroidRelease

# Ephemeral harness CA (separate artifact)
./gradlew :app:generateMichiLabTrust :app:assembleNormalDebug \
  --rerun-tasks -PmichiLabCa=/path/to/harness/ca.crt

# ZimaOS CA (separate artifact)
./gradlew :app:generateMichiLabTrust :app:assembleNormalDebug \
  --rerun-tasks -PmichiLabCa=/home/cristian/MICHI-R172-TLS/ca.crt

# Standard again, with no CA
./gradlew :app:generateMichiLabTrust :app:assembleNormalDebug --rerun-tasks
```

## Historical

Los APK 841/843/851/856/859 y sus hashes quedan como `HISTORICAL_ONLY`.
No certifican el master integrado ni un servidor final.
