# R1.7.3.2 — Mobile Cross-Repo Certification

**Fecha:** 30 de noviembre de 2026
**Mobile:** `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (commits `62a4e6d0`, `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`); CI 9/9 run `46544195795` (intento 2), PR #33 draft.
**Micro Server:** `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` (`fix/r173-pairing-recovery`).
**Imagen:** `michi-micro-server:r1.7.3.1-6b2dc75e02`,
`sha256:7a99487d657123e37b90e730556f2274d6806a63cc796fab833b9899430e7419`.
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, contrato `v1+r1.7.2+ml006-locked`.
**Lab:** contenedor aislado, host network, HTTP 19090 / HTTPS 19443, CA
`Michi Lab Root CA`, certificado con SAN IP del host y pin SPKI del QR.
**ZimaOS físico:** **NOT_RUN**; no se desplegó ni modificó `192.168.31.69`.

## 1. Procedencia verificada

- El repo Micro local está en `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` y la
  imagen local se construyó para ese commit/tag.
- `GET /api/v1/server/info` del contenedor devolvió
  `commit=6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920`.
- Se rechazó cualquier resultado de imágenes `a1d04ec7`/`9c6232c` como
  certificación de esta fase; sólo se usaron para evidencia histórica.

## 2. Resultados reales

| Prueba | Resultado | Evidencia |
|---|---|---|
| `/server/info` commit final | PASS | commit 6b2 en respuesta |
| QR legacy real `michi/v1` | PASS | `M71LabMicroTest`, claim + protected read |
| Claim single-use | PASS | replay `ALREADY_USED` |
| Home QR generado por admin | PASS | 10 campos canónicos |
| Home enrollment → approval | PASS | `M71HomeLabTest` |
| Home auth + `/playback/state` | PASS | lease real |
| Revocación admin | PASS | lectura protegida falla |
| PIN Ed25519 real | PASS | `R1732PinLabTest`: PIN admin HTTPS, misma sesión, replay rechazado |
| TLS Android con CA debug | PASS | `M71LabTlsInstrumentedTest`, commit 6b2, `10.0.2.2:19443` |
| TLS JVM CA/hostname/SPKI/expired | PASS | `TlsTrustMatrixTest` |
| WSS desde Mobile | **NOT_RUN** | Mobile usa SSE |
| AirCat transfer real | **NOT_RUN** | sin catálogo/archivo de prueba |
| Control remoto real | **NOT_RUN** | sólo lectura protegida |
| Discovery multicast físico | **NOT_RUN** | emulador no certifica LAN |
| ZimaOS físico / teléfono | **NOT_RUN / BLOCKED_HARDWARE** | `26dfb91d` ausente |

## 3. Matriz de certificación

| Capacidad | Mobile | Micro final | Link | Certificación |
|---|---|---|---|---|
| Home priority | PASS | PASS | — | Lab PASS |
| QR legacy | PASS | PASS | delimitado | Lab PASS |
| Ed25519 PIN | PASS | PASS | `PAIRING.md` | Lab PASS |
| Home anti-rollback | PASS | PASS | — | Test JVM + diseño |
| Revocación | PASS | PASS | — | Lab PASS |
| TLS/SPKI | PASS | PASS | — | JVM + Android PASS |
| SSE | PASS | PASS | — | JVM/contratos; real NOT_RUN |
| WSS | no usado | PASS | — | NOT_RUN |
| AirCat | PASS JVM | PASS servidor | v1 | real NOT_RUN |
| Control | PASS JVM | PASS servidor | v1 | real NOT_RUN |
| Discovery | PASS JVM | PASS servidor | v1 | físico NOT_RUN |

## 4. Honestidad de certificación

- **Certificación cruzada de laboratorio:** sí, para QR legacy, Home
  enrollment/auth/revoke, PIN Ed25519 y TLS Android contra el commit final.
- **Certificación física:** no. El contenedor es host network, no el ZimaOS
  físico; el teléfono no estaba conectado.
- **WSS/AirCat/Control:** contrato revisado y tests JVM existentes, pero no se
  ejecutó el flujo real de extremo a extremo.
- La CA de laboratorio no está en release; no se usó `curl -k` ni trust-all.

## 5. Reproducción

```bash
# Imagen ya construida para el commit final
docker image inspect michi-micro-server:r1.7.3.1-6b2dc75e02
# Variables de lab: MICHI_TLS_CERT_PATH/KEY_PATH, MICHI_PUBLIC_HTTPS_URL,
# MICHI_AUTH_USERNAME/PASSWORD, /config y /music efímeros.
# Propiedades de test en /tmp/opencode/michi071/lab.properties (no repo).
./gradlew :app:testNormalDebugUnitTest --tests '*M71HomeLabTest' --tests '*R1732PinLabTest'
./gradlew :michi-link-client:testDebugUnitTest --tests '*M71LabMicroTest'
```

El lab se detuvo al terminar. No se modificó Micro/Link.
