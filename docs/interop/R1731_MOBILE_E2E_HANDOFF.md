# R1.7.3.1 — Mobile E2E Handoff

**Estado:** `ZIMAOS_PHYSICAL` **NOT_RUN**; teléfono `26dfb91d` **BLOCKED_HARDWARE**.
**Lab ejecutado:** Micro R1.7.3.1 aislado, PASS; no es certificación física.
**Código:** `26e46e2f39f3fa235b9bd766b8382361ba5ab140`.

## 1. Artefactos

```text
build/verification/lote0731-apk/app-normal-debug-labca.apk
build/verification/lote0731-apk/app-normal-debug.apk
build/verification/lote0731-apk/app-fdroid-debug.apk
```

- `versionCode 838`, `applicationId org.michimusic.mobile.debug`.
- Firma debug `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- PEM lab coincide con `~/MICHI-R172-TLS/ca.crt`
  (`43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`).
- APK estándar y release sin `res/raw/michi_lab_ca.pem`.

## 2. Instalación sin pérdida de datos

```bash
adb devices
adb -s 26dfb91d install -r build/verification/lote0731-apk/app-normal-debug-labca.apk
```

No desinstalar, no `pm clear`, no borrar datos. La firma/applicationId son
compatibles con el APK instalado; `versionCode 838` es superior al 835 de 07.1.

## 3. Validación ZimaOS (cuando el teléfono esté disponible)

1. Confirmar que el servidor corre R1.7.3.1 `a1d04ec7…` y TLS 19443.
2. Comprobar `curl --cacert ~/MICHI-R172-TLS/ca.crt https://192.168.31.69:19443/api/v1/server/info`:
   `michi_home_id` no vacío y features Home/AirCat.
3. En Michi Devices, tocar Vincular:
   - Home-capable → debe abrir QR Home/enrollment, nunca PIN.
   - Sin Home → QR legacy o diagnóstico.
4. Generar QR Home en WebUI, escanear, aprobar en admin, verificar membership y
   sesión; la app debe mostrar `PAIRED` y sólo `CONNECTED` tras una operación
   protegida.
5. Probar revocación admin y confirmar que la app deja de operar y muestra estado
   revocado (sin resurrección).
6. Repetir con QR legacy sólo en un servidor sin Home; verificar single-use y
   origen correcto.
7. Instrumentación TLS opcional:
   ```bash
   adb shell am instrument -w \
     -e michi071.lab.url https://10.0.2.2:19443 \
     -e michi071.lab.commit a1d04ec7a696521452f5c5069e4bc82fd43dc5bb \
     -e class org.michimusic.mobile.devices.link.M71LabTlsInstrumentedTest \
     org.michimusic.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner
   ```

## 4. Evidencia a capturar

- `adb logcat` sin PIN/tokens; llamadas `/pair/*`, `/home/*`, `/auth/*`, `/playback/state`.
- Captura de UI de los estados: verificando, QR, esperando aprobación, autenticado,
  revocado.
- `sha256sum` del APK instalado y `apksigner verify --print-certs`.
- Resultado de la operación protegida y de la revocación.

## 5. Límites

No se ejecutó upgrade del ZimaOS físico ni se modificó Micro/Link/Player/Stream.
El lab R1.7.3.1 fue un contenedor efímero; no sustituye la certificación física.
El delta no se commiteó ni se publicó, por lo que CI remoto no cubre este working
tree.
