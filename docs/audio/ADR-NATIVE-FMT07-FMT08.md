# ADR-NATIVE — FMT07 ALAC / FMT08 FLAC32 nativos (condicionada)

Fecha: 2026-12-19 (OC-10). Estado: **PROPUESTA CONDICIONADA / NO AUTORIZA DISTRIBUCIÓN**.

## Contexto

- `player/build.gradle.kts` sólo habilita `WAVE2_NATIVE_LOSSLESS` en variantes debug opt-in cuando se aporta `-PmichiNativeLosslessRoot=<root verificado>`; las variantes no debug mantienen el flag experimental deshabilitado y no se publica un decodificador nativo por defecto.
- La procedencia preflight (CC-26, `ab257939`) y el verificador de layout/alineación 16 KiB (CC-31, `bdbee786`/`c9d54c69`/`ea8179d9`) están preservados y sus pruebas host pasan.
- Los pines fijados por la orden son FLAC `1507800de4b70e21be71f38caa0d9079d0bc6e45` y FFmpeg `db69d06eeeab4f46da15030a80d539efb4503ca8`. En el entorno OC-10 no existe checkout materializado ni corpus ALAC/FLAC32 real; `scripts/mega-wave-aiff-jvm/run.sh` tampoco tiene `kotlinc` en PATH y se registró `BLOCKED_EXTERNAL`.
- La integración JNI/NDK real (`Wave2NativeLosslessAndroidTest`) y el corpus determinista independiente no se ejecutaron sobre dispositivo; no se sustituyen por stubs ni por tests omitidos.

## Decisión

1. Mantener la ruta nativa estrictamente opt-in en debug con root verificado; no modificar el gate de release ni el comportamiento stock de Media3/Precision Sink.
2. No promover FMT07/FMT08 a distribución hasta completar, en un entorno autorizado con red/NDK/corpus:
   - materialización de ambos checkouts con provenance (`source-archive-provenance.json`, `source-pins.txt`, `complete.txt`);
   - build CMake/ABI/JNI reales para `arm64-v8a`/`x86_64` (y 32-bit sólo si soportado) y verificación ELF/16 KiB;
   - corpus independiente con profundidad real confirmada, PCM entero exacto (ALAC MSB, FLAC32 sin pasar por Float32), seek/flush/EOS/negativos;
   - selección por contenedor/MIME y recibo de decoder efectivo bajo epoch;
   - revisión humana independiente de licencias/procedencia (`QA05`) y de la modalidad de enlace (dinámico/relink revisado), sin eliminar el gate.
3. Mientras falte cualquiera de esos puntos, el estado operativo es `BLOCKED_EXTERNAL` para I2/I3 nativos y la salida stock sigue siendo la única ruta distribuida.

## Consecuencias

- No se declara `FMT07/08_NATIVE_ANDROID_GO` ni se reduce el denominador histórico.
- Cualquier futura materialización debe registrar SHA de fuentes, toolchain, ABI, flags y log de pruebas sin skips.
