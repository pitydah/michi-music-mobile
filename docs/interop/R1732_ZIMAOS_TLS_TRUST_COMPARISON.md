# R1.7.3.2 — ZimaOS vs Frozen-Lab CA Trust Comparison

**Fecha:** 2026-12-02
**Alcance:** solo lectura; no se regeneró, sustituyó ni desplegó ninguna CA.

## 1. CAs

| Propiedad | ZimaOS | Frozen lab |
|---|---|---|
| Archivo/artefacto | `~/MICHI-R172-TLS/ca.crt` | PEM extraído de `app-normal-debug-frozen-labca.apk` |
| Subject/Issuer | `CN=Michi Lab Root CA` / igual | `CN=MichiR1732LabCA` / igual |
| Serial | `187965910C7D940A2969F986F39DC07E69CB74A1` | `NOT_RECORDED` (CA efímera del harness) |
| Validez | 2026-11-29 → 2027-11-29 | CA efímera de la invocación de laboratorio |
| PEM SHA-256 | `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` | `dd69b57ff520003e1c4fbf885029ba5385de1b8e49da9d7ec4692649ccce1257` |
| DER/X.509 SHA-256 | `3d595303a8183e11d4f6e17f7c7086075bd99b2c226bce8ee0477cc16310d8a4` | `a6ce9a2efb5321989b4894d7799542797b5f286882d1ee8964774d7a064a4ca2` |

Son CAs **genuinamente distintas**. La CA histórica `43f51795…` es la de ZimaOS;
la CA `dd69b57f…` es la efímera del harness congelado actual. No se debe confundir el
SHA-256 del PEM con el fingerprint DER/X.509.

## 2. Endpoint ZimaOS

- URL: `https://192.168.31.69:19443`
- Leaf: `CN=192.168.31.69`, issuer `CN=Michi Lab Root CA`,
  DER SHA-256 `a3da9ec7…`, serial `38CE0532…`, válido 2026-11-29 → 2027-02-27.
- `openssl verify -CAfile 43f…` → **OK**.
- `openssl verify -CAfile dd69…` → **falla** (`unable to get local issuer`).
- `/server/info`: commit `be9785cac5d1a464a9405d18d8516dc5f264e94a`,
  versión `1.0.0-rc.4`; **no** es el freeze `d8b9aaaf`. Certificación física
  funcional sigue **NOT_RUN** hasta upgrade autorizado.

## 3. APKs separados

| APK | CA embebida | Hash | Uso |
|---|---|---|---|
| `app-normal-debug-zimaos-ca.apk` | ZimaOS `43f51795…` | `ccc54794…` | TLS contra ZimaOS; instalación física cuando se autorice |
| `app-normal-debug-frozen-labca.apk` | Frozen lab `dd69b57f…` | `627feea6…` | harness `d8b9aaaf` |

Misma firma/applicationId/versionCode 856; distinto contenido de CA y distinto
SHA-256. Standard/F-Droid/release no contienen ninguna CA de laboratorio.
No se añadió una segunda CA ni se usó trust-all.

## 4. Emulador

- ZimaOS APK: TLS `M71LabTlsInstrumentedTest` contra `192.168.31.69:19443` **PASS**.
- Frozen APK: TLS contra el harness `d8b9aaaf` **PASS**.
- No se probó login/Home/AirCat contra ZimaOS porque su versión no es el freeze y
  no se autorizó upgrade físico.
