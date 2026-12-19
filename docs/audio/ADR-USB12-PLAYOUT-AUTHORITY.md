# ADR-USB12 — Operación USB y playout independiente

Fecha: 2026-12-19 (OC-10). Estado: **SEPARACIÓN DE GATES / I4 PENDIENTE**.

## Contexto

- C06 cubre la salida USB operacional segura (admisión, ledger PCM/URB, feedback, reloj Media3, reconfiguración y recuperación tras unplug). C07/USB12 distingue la entrega de muestras al host de una prueba independiente de playout físico.
- `scripts/wave2-source-commit-ref/CMakeLists.txt` compila una biblioteca `STATIC` de referencia; la opción `MW2P_ENABLE_TINYUSB_INGRESS` está `OFF` y los descriptores/binding de endpoints quedan externos por diseño. `scripts/wave2-source-commit-ref/run_host.sh` ejecuta la referencia host con sanitizer UBSan y pasa (4194/1185/25 assertions/checks en el registro OC-10).
- `Wave2UsbMedia3OutputProvider`/`Wave2UsbExclusiveEngine` implementan la frontera operacional Media3; `Wave2PlayoutClockFence` y los recibos UAC feedback/URB no constituyen evidencia de consumo audible por el DAC.
- `scripts/wave2_usb_playout_t7_authority.py` y su suite Python verifican autoridad/firma/expiración/replay del contrato MW2P existente; `Wave2Tier2InstrumentProvision` mantiene el gate de distribución en `false`.

## Decisión

1. Mantener separados `USB_OPERATIONAL_GO` (C06, software/AVD/DAC autorizado) y `USB12_INDEPENDENT_GO` (fuente independiente + instrumentación física I4).
2. No usar feedback IN, completions de URB, LRCLK ni `packetsSent` como prueba de playout audible o bit-perfect; publicar cada recibo con su semántica de capa.
3. El firmware de referencia no adquiere descriptores/binding por defecto sin revisión de placa; no se crea un segundo protocolo de audio ni se sintetizan commits/muestras compensatorias.
4. PX08/I4 requiere equipo real, calibración, interlock/atenuación independiente, consentimiento y personal autorizado; sin ello permanece `BLOCKED_HARDWARE`.

## Consecuencias

- No se reduce el denominador histórico de USB12 ni se declara bit-perfect universal.
- Toda mejora futura de firmware debe registrar toolchain Pico SDK/TinyUSB pin, ELF/UF2, hashes y pruebas host; la validación física queda fuera del cierre software.
