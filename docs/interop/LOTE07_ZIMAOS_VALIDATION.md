# LOTE 07 — ZimaOS Validation

**Fecha:** 29 de noviembre de 2026
**Objetivo:** validar en el servidor físico el pairing recuperado, sin desinstalar
la app ni borrar datos, y sin declarar PASS sin ejecución real.
**Estado:** **NOT_RUN / BLOCKED_HARDWARE**. Este documento define el protocolo y
los criterios; no es evidencia de una ejecución. La rama se publicó y el código
obtuvo CI 9/9 (run `46328202852`, SHA `a5e340234a18539383e0809ccdeded7ff94a0e3e`), pero eso no sustituye la prueba física.

## 1. Entorno observado (LOTE 06)

| Campo | Valor |
|---|---|
| Host | ZimaOS `192.168.31.69` |
| Micro | `1.0.0-rc.4`, commit `be9785cac5d1a464a9405d18d8516dc5f264e94a` (R1.7.2) |
| HTTP / HTTPS | 19090 / 19443 |
| `michi_id` | `FmGWJIXvU8JDHAZSC7G4Nv8h6If_4EmcyLR5IWK_B8M` |
| `michi_home_id` | `480pF7XZH_9vDXIYq3wWgIefqA5E2SaqCU48xJy5bwE` |
| Features | `home_tls_spki_pinned`, `endpoint_identity_proof_v1`, AirCat |
| Auth | `SERVER_CODE` (pair/start y pair/qr admin-only) |
| CA | `~/MICHI-R172-TLS/ca.crt`, CN `Michi Lab Root CA`, 2026-11-29 → 2027-11-29 |
| Descubrimiento | Whisker `224.0.0.167:53318`, mDNS `_michi-link._tcp.local.` |

Resultados físicos previos: discovery PASS, listener HTTPS PASS, cadena TLS con
`curl --cacert` PASS, identidad Micro persistente PASS, **pairing PIN FAIL**,
**pairing QR FAIL**. Este lote corrige las causas de esos dos fallos.

## 2. Qué debe observarse ahora

1. **Micro con Home (`michi_home_id` no vacío):** al tocar Vincular no aparece un
   PIN. Se abre el escáner del QR administrativo Home o, si `tls_ready=false`, un
   diagnóstico TLS específico. Nunca se presenta `SERVER_CODE` como sustituto.
2. **Micro sin Home / QR legacy:** el escáner acepta el UUID crudo del WebUI y lo
   reclama por `POST /api/v1/pair/qr/{uuid}/claim`. No hay PIN y no se llama
   `/pair/start` anónimo.
3. **Certificado no confiable:** la app dice que el certificado no es confiable y
   ofrece la vía de laboratorio; no cae a HTTP ni desactiva TLS.
4. **Sesión:** si el claim devuelve token pero la lectura protegida falla, el estado
   es “vinculado” (`PAIRED`), no `CONNECTED`.
5. **Home:** el QR se procesa con `AirCatHomeEnrollmentStore` +
   `HomeEnrollmentCoordinator`; se muestra servidor/identidad/solicitud y se manejan
   pending/approved/rejected/expired.

## 3. Preparación

```bash
# 1) APK de laboratorio con la CA debug (NO usar en release)
./gradlew :app:assembleNormalDebug -PmichiLabCa="$HOME/MICHI-R172-TLS/ca.crt"

# 2) Verificar que el APK contiene exactamente la CA
unzip -p app/build/outputs/apk/normal/debug/app-normal-debug.apk \
  res/raw/michi_lab_ca.pem | sha256sum
sha256sum "$HOME/MICHI-R172-TLS/ca.crt"
# deben coincidir: 43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438
```

El servidor debe seguir accesible y la app instalada
(`org.michimusic.mobile.debug`, certificado `ffc9339e…1fcf`) no se desinstala:

```bash
adb devices                      # debe listar 26dfb91d
adb -s 26dfb91d install -r app/build/outputs/apk/normal/debug/app-normal-debug.apk
```

Si el dispositivo no aparece, el paso queda **BLOCKED_HARDWARE**; no se usa
`adb uninstall`, `pm clear` ni borrado de datos como primera solución.

## 4. Protocolo de validación

### A. Discovery y TLS

1. Abrir Michi Devices; confirmar que ZimaOS aparece una sola vez.
2. Confirmar `https://192.168.31.69:19443/api/v1/server/info` con
   `curl --cacert ~/MICHI-R172-TLS/ca.crt` (control externo).
3. En la app, tocar Vincular. Esperado: “Verificando identidad…” y luego Home/QR
   legacy según capacidades; **no** diálogo PIN.

### B. QR legacy (sólo servidores sin Home)

> El Micro físico de este entorno es Home-capable (`michi_home_id` y
> `home_tls_spki_pinned`). Por contrato, Mobile debe rutarlo a Home y **no** debe
> reclamar un token legacy. Este apartado se conserva para un Micro sin Home; si se
> escanea un UUID contra este servidor, la app debe rechazarlo con el mensaje de
> prioridad Home.

1. En la WebUI admin de Micro, generar el QR legacy (`qr_code` UUID).
2. Escanearlo desde Michi Devices.
3. Verificar en logcat que se llama `/api/v1/pair/qr/<uuid>/claim` y **no**
   `/api/v1/pair/start`.
4. Confirmar que el estado pasa a `PAIRED` y, si `/playback/state` responde,
   a `CONNECTED`.

```bash
adb -s 26dfb91d logcat -v time | grep -E "pair/qr|pair/start|pair/confirm|MIM07"
```

### C. Home

1. En la WebUI admin, generar el QR `michi.aircat.home.enrollment.v1`.
2. Escanearlo en el flujo Home de Devices.
3. Aprobar la solicitud en el servidor; verificar que la app muestra la aprobación
   y publica la sesión sólo después de verificar la membership.
4. Rechazar/expirar una solicitud y confirmar que el estado no se convierte en
   sesión válida.

### D. Regresión

- Reproducción local, biblioteca, playlists, Metadata Editor, Artist Enrichment,
  Michi Intelligence, Music Atlas y Kitty AI siguen operativos.
- Sin crash ni diálogo PIN para Micro.
- Logcat sin tokens ni PIN en claro.

## 5. Criterios de aceptación

| Criterio | Evidencia requerida |
|---|---|
| Sin `pair/start` anónimo contra Micro | logcat/HTTP del servidor |
| Claim legacy válido → token persistido | estado `PAIRED`/`CONNECTED` + `/server/info` |
| Home nunca degrada a PIN | captura/estado de UI |
| TLS no confiable no cae a HTTP | mensaje + ausencia de tráfico cleartext |
| `CONNECTED` sólo con operación protegida | `/playback/state` 200 |
| Reinstalación sin pérdida de datos | `adb install -r` + app arranca con datos |

## 6. Estado y límites

- **No ejecutado en este lote:** el teléfono `25010PN30G` (`26dfb91d`) no estaba
  conectado (`adb devices` sólo mostró el emulador). Se reporta
  `BLOCKED_HARDWARE`, no FAIL ni PASS.
- La CA de laboratorio se validó en el APK (hash exacto) y en el resource merge,
  no contra el servidor físico desde Android.
- La coordinación M7 con Micro R1.7.3 y cualquier cambio de contrato siguen
  pendientes. No se modificó Micro/Link/Player/Stream.
