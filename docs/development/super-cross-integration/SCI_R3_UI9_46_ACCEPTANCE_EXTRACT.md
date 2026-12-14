# SCI-R3 — Extracto verificable del protocolo UI9-45/46

Fuente recuperada: `UI9_PLAN_ACUMULATIVO.md`, iteración **UI9-46**
(2026-12-08), Google Docs
`1rpWr3OcHl3vnRd2wvpPvWe1NUQ1260U6`, export de texto consultado el
2026-12-14. Base declarada en el documento:
`355454126f3a4a81b10e856c65af0e525c7e0800`.

Este extracto no sustituye el documento original: fija las condiciones
medibles que SCI-R3 puede ejecutar y las que el propio plan deja fuera. No
introduce una banda nueva ni convierte una preparación en certificación.

## TOUCH-64 — operación con una mano

Texto UI9-21 del plan (estado `PREPARADO UI9-21`):

> Se completa preparación de ergonomía de las rutas musicales principales:
> dock inferior, MiniPlayer, controles de transporte y acción inferior de
> cierre de Now Playing. **No se certifica alcance físico del pulgar**,
> geometría de todos los modales ni accesibilidad global.

Texto de aceptación táctil de la sección 5:

> targets >=48dp respetando restricciones reales. Medir (no fingir) latencia
> primer feedback p95 objetivo <=50ms y jank a 60/90/120 Hz (presupuestos
> 16.67/11.11/8.33 ms); comparar contra baseline, sin degradar CPU/batería.

Consecuencia para SCI-R3: el plan no define una banda numérica de alcance
físico del pulgar; expresamente la excluye de la preparación. La condición
`>=48dp` y la colocación inferior son necesarias, pero no equivalen por sí
solas a «operación con una mano». Sin una banda aceptada y medible,
TOUCH-64 no se acredita como `VERIFIED`.

## VIS-07 — energía y lifecycle

Texto UI9-45:

> Al detenerse la actividad, ahorrar energía, bajo RAM, alto contraste o
> movimiento reducido se retira la animación continua; si cambia la paleta en
> pausa y se permite movimiento, solo corre una transición finita sin drift.

Texto de aceptación de integración:

> Confirmar que pausa no mueve fase, transición cromática finita al seleccionar
> otra pista pausada, segundo plano/ahorro/low RAM/reduced motion sin drift,
> alto contraste sólido, retorno sin salto.

Condición ejecutable: en Android real, la fase dibujada no avanza con pausa,
segundo plano, ahorro de energía o movimiento reducido; al volver a primer
plano se reanuda sin saltos. No se infiere desde stubs JVM.

## VIS-09 — Canvas Android 12+

Texto UI9-45:

> Único Canvas existente, mismas preferencias, lifecycle, receptor de ahorro
> de energía y testTag. Sustituye el reloj de 125 ms y las tres animaciones de
> Color, no añade un segundo fondo.

Aceptación de integración:

> Confirmar compilación con Compose actual; [...] Probar pantallas 60/90/120 Hz
> y distintas proporciones.

Condición ejecutable: `minSdk 31`, Canvas estándar sin AGSL/RuntimeShader, y
dibujo real (píxeles no vacíos) en un dispositivo Android 12+ en varias
proporciones. La matriz de 90/120 Hz requiere modos de pantalla disponibles; un
AVD que solo expone 60 Hz no demuestra 90/120 Hz y se registra como límite.

## VIS-12 — regresiones y protocolo de benchmark

Texto UI9-45:

> A/B misma revisión con michi.dynamicMeshEnabled, frame timings, CPU/GPU,
> memoria y batería; si degrada presupuestos UI9, bajar frecuencia o amplitud
> antes de activar otro renderer. No sacrificar reproducción, latencia, ni
> geometría táctil para un efecto decorativo.

Texto UI9-46:

> Certificación Android, benchmarks y tickets TOUCH-38/44 diferidos no forman
> parte del porcentaje de preparación. [...] No se acredita rendimiento ni
> identidad visual en dispositivo.

Condición ejecutable: protocolo A/B reproducible sobre la misma revisión,
mismo dispositivo y misma duración, con `michi.dynamicMeshEnabled=true/false`,
midiendo frame timings, CPU/GPU, memoria y batería, y comparando contra los
presupuestos UI9 (16.67/11.11/8.33 ms). Un resultado de emulador documenta la
ejecución Android, pero no se presenta como certificación física.
