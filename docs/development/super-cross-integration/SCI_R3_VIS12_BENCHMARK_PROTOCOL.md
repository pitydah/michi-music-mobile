# SCI-R3 — Protocolo de benchmark VIS-12 (UI9-45/46)

Objetivo: comparar, en la misma revisión y el mismo dispositivo, el coste del
Aero Dynamic Mesh con `michi.dynamicMeshEnabled=true` y `false` sin sustituir
la medición Android por stubs JVM.

Fuente de aceptación: `SCI_R3_UI9_46_ACCEPTANCE_EXTRACT.md` (UI9-45/46).
Presupuestos UI9: frame 16.67 ms a 60 Hz, 11.11 ms a 90 Hz y 8.33 ms a 120 Hz;
no degradar CPU, GPU, memoria ni batería; si se degrada, bajar frecuencia o
amplitud antes de activar otro renderer.

## 1. Preparación

```bash
# Misma revisión, mismo emulador/dispositivo, misma duración.
adb shell dumpsys batterystats --reset
adb shell dumpsys gfxinfo org.michimusic.mobile reset
adb shell dumpsys meminfo org.michimusic.mobile > /tmp/opencode/sci-r3/mem-before.txt
adb shell dumpsys cpuinfo > /tmp/opencode/sci-r3/cpu-before.txt
```

El AVD de SCI-R3 expone 60 Hz (`dumpsys display`); 90/120 Hz requieren un
dispositivo con esos modos y se registran como pendientes físicos, no se
simulan.

## 2. Ejecución A/B

Compilar y ejecutar dos veces, cambiando solo el flag de build:

```bash
./gradlew :app:assembleNormalDebug -Pmichi.dynamicMeshEnabled=true
./gradlew :app:connectedNormalDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=org.michimusic.mobile.ui.motion.AeroMeshBenchmarkProbeTest \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBench=true \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBenchTag=mesh_on \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBenchSeconds=8

./gradlew :app:assembleNormalDebug -Pmichi.dynamicMeshEnabled=false
./gradlew :app:connectedNormalDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=org.michimusic.mobile.ui.motion.AeroMeshBenchmarkProbeTest \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBench=true \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBenchTag=mesh_off \
  -Pandroid.testInstrumentationRunnerArguments.michiAeroBenchSeconds=8
```

El probe escribe `filesDir/aero-bench/mesh_on.json` y `mesh_off.json` y emite
`AERO_BENCH` en logcat. Mide `FrameMetrics.TOTAL_DURATION`,
`FrameMetrics.GPU_DURATION` cuando está disponible, PSS y heap nativo.

## 3. Recogida host

```bash
adb shell dumpsys gfxinfo org.michimusic.mobile framestats > /tmp/opencode/sci-r3/gfxinfo-mesh_on.txt
adb shell dumpsys meminfo org.michimusic.mobile > /tmp/opencode/sci-r3/mem-after.txt
adb shell dumpsys cpuinfo > /tmp/opencode/sci-r3/cpu-after.txt
adb shell dumpsys batterystats > /tmp/opencode/sci-r3/battery-after.txt
adb pull /data/data/org.michimusic.mobile/files/aero-bench/mesh_on.json /tmp/opencode/sci-r3/
adb pull /data/data/org.michimusic.mobile/files/aero-bench/mesh_off.json /tmp/opencode/sci-r3/
```

En un dispositivo físico con GPU real, `GPU_DURATION` y la energía son la
evidencia principal. En el AVD con SwiftShader se documentan los frame timings
y la memoria, y se declara que GPU/batería no representan hardware físico.

## 4. Criterio de aceptación

| Métrica | Presupuesto | mesh_off | mesh_on | Veredicto |
|---|---|---|---|---|
| p95 frame ms @60 Hz | <= 16.67 | | | |
| p95 frame ms @90 Hz | <= 11.11 | | | |
| p95 frame ms @120 Hz | <= 8.33 | | | |
| jank % @60 Hz | comparar contra baseline | | | |
| PSS delta | sin crecimiento anómalo | | | |
| CPU/GPU | sin degradación atribuible | | | |
| batería | sin degradación atribuible | | | |

Si `mesh_on` supera el presupuesto, el plan manda reducir frecuencia o amplitud
antes de añadir otro renderer. Un resultado de emulador no se presenta como
certificación física H20/D5.

## 5. Estado de ejecución SCI-R3

La ejecución de este protocolo en el AVD API 36 se registra en
`SCI_R3_EVIDENCE.jsonl` con comando, SHA, resultado y rutas. La matriz de
90/120 Hz y la energía física quedan fuera de esa evidencia y se reportan como
pendientes de hardware, sin inferirlas.

## 6. Resultado API 36 (AVD, 2026-12-14)

Dispositivo: `Medium_Phone(AVD) - 16`, API 36, 1080x2400, 60 Hz,
`swiftshader_indirect`. Duración: 8 s por rama, misma revisión.

| Métrica | mesh_off | mesh_on |
|---|---|---|
| frames (Choreographer) | 480 | 480 |
| p50 / p95 / p99 (ms) | 16.667 / 16.667 / 16.667 | 16.667 / 16.667 / 16.667 |
| jank >16.67 ms | 0.00% | 0.00% |
| jank >11.11 ms (90 Hz) | 100% (panel de 60 Hz) | 100% (panel de 60 Hz) |
| jank >8.33 ms (120 Hz) | 100% (panel de 60 Hz) | 100% (panel de 60 Hz) |
| PSS antes → después | 174374 → 177387 KB | 176040 → 178034 KB |
| heap nativo antes → después | 16371712 → 16551344 B | 16378272 → 17187296 B |
| `GPU_DURATION` | 3.154 ms (1 muestra) | 75.010 ms (1 muestra) |

Lectura adversarial: el AVD solo expone 60 Hz, por lo que la cadencia de 16.667
ms no distingue ambas ramas y los porcentajes de 90/120 Hz no son válidos como
medición de esos paneles. `GPU_DURATION` llegó con una sola muestra por rama y
no se usa para aprobar GPU. La evidencia acredita que el protocolo y el probe
Android se ejecutan y que la rama con mesh no degrada la cadencia de 60 Hz ni
añade un crecimiento de memoria anómalo en esta corrida; no acredita la matriz
física ni los presupuestos de 90/120 Hz.

