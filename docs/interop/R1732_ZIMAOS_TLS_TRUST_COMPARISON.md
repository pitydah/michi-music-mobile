# R1.7.3.2 — ZimaOS vs Frozen-Lab CA Trust Comparison

**Fecha:** 2026-12-02
**Alcance:** solo lectura; no se regeneró, sustituyó ni desplegó ninguna CA.

## 1. CAs

| Propiedad | ZimaOS | Frozen lab (harness efímero) |
|---|---|---|
| Archivo/artefacto | `~/MICHI-R172-TLS/ca.crt` | PEM extraído de `app-normal-debug-frozen-labca.apk` |
| Subject/Issuer | `CN=Michi Lab Root CA` / igual | `CN=MichiR1732LabCA` / igual |
| Serial | `187965910C7D940A2969F986F39DC07E69CB74A1` | `2D58F154A30C8D0CFD670B0346210975970B718C` |
| Validez | 2026-11-29 → 2027-11-29 | CA efímera de la invocación de laboratorio |
| PEM SHA-256 | `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` | `2b3fb1720f20840a2dda2809f7f4d9d09f6eb27bfb15a43084cd9639609cc335` |
| DER/X.509 SHA-256 | `3d595303a8183e11d4f6e17f7c7086075bd99b2c226bce8ee0477cc16310d8a4` | `dd84d7ca68fa032e8ab6ce6504e2cc9dd39f4cdbdbf3b18a216f0cadee210d54` |

Son CAs **genuinamente distintas**. La CA `43f51795…` es la de ZimaOS; la CA
`2b3fb172…`/DER `dd84d7ca…` es la efímera del harness de esta invocación. No se
debe confundir el SHA-256 del PEM con el fingerprint DER/X.509.

## 2. Endpoint ZimaOS

- URL: `https://192.168.31.69:19443`
- Leaf: `CN=192.168.31.69`, issuer `CN=Michi Lab Root CA`,
  DER SHA-256 `a3da9ec7…`, serial `38CE0532…`, válido 2026-11-29 → 2027-02-27.
- `openssl verify -CAfile 43f…` → **OK**.
- `/server/info`: commit `be9785cac5d1a464a9405d18d8516dc5f264e94a`,
  versión `1.0.0-rc.4`; **no** es un main integrado ni el freeze histórico
  `d8b9aaaf`. Certificación física funcional sigue **NOT_RUN** hasta upgrade
  autorizado.

## 3. APKs integrados (versionCode 868)

| APK | CA embebida | SHA-256 | Uso |
|---|---|---|---|
| `app-normal-debug-zimaos-ca.apk` | ZimaOS `43f51795…` | `2901d717…` | TLS contra ZimaOS; instalación física cuando se autorice |
| `app-normal-debug-frozen-labca.apk` | Harness `2b3fb172…` | `7bc0afd9…` | harness efímero de esta invocación |
| `app-normal-debug.apk` | ninguna | `474e376a…` | estándar |
| `app-fdroid-debug.apk` | ninguna | `236d35e2…` | F-Droid |

Misma firma/applicationId/versionCode 868; distinto contenido de CA y distinto
SHA-256. Standard/F-Droid/release no contienen ninguna CA de laboratorio.
No se añadió una segunda CA ni se usó trust-all.

## 4. Emulador API 36

- ZimaOS APK exacto: TLS `M71LabTlsInstrumentedTest` contra
  `192.168.31.69:19443` **OK (1 test)**.
- Frozen APK exacto: TLS contra el harness efímero `10.0.2.2:19750`
  **OK (1 test)**.
- El APK integrado se lanzó en frío; `versionCode=868`.
- No se probó login/Home/AirCat contra ZimaOS porque su versión no es un main
  integrado y no se autorizó upgrade físico.
- E2E contra Micro integrado: `BLOCKED_WAITING_SERVER_FREEZE`.

## 5. Estado

`MASTER_INTEGRATED_CI_PASS — BLOCKED_WAITING_SERVER_FREEZE`.
La certificación física ZimaOS/teléfono permanece separada y `NOT_RUN`.
