# R27.90 — entrega de desarrollo desde Drive, sin Android

El desarrollo acumulativo no es un APK ni una rama. Base inmutable `ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`. Aplicar solamente una revisión acumulativa, nunca sobre una anterior. El SHA-256 está en el Mega Plan externo; no hay hash autorreferente en el parche.

## Puertas separadas

| Evidencia | Fase | Significado |
|---|---|---|
| `verify_mega_wave_drive_only.py` | Drive | SHA externo, alcance, sintaxis y apply/reverse de archivos nuevos respecto de la base; preimágenes existentes NO verificadas |
| `--run-host` | Drive | Ejecuta una selección de arneses host aislados (Python/JVM/C++/CMake) de un parche confiable fijado por SHA; no ejecuta Android ni contacta GitHub |
| `mega_wave_preflight.sh` | Integración posterior | HEAD exacto, checkout limpio, `git apply --index --check` del acumulativo completo |
| `verify_signal_truth_candidate.sh` | Integración posterior | Worktree temporal del commit base, apply íntegro y gates host; Android solo por opt-in futuro |
| QA05 revisión jurídica y SBOM real | Integración posterior | Dependencias efectivamente resueltas, esquema oficial fijado, revisión humana independiente |
| QA06 Gradle/SDK, Lint, firma, APK, reproducibilidad | Integración posterior | Ejecutar gates sobre checkout real con políticas independientes; jamás inferir de fixtures |
| D5 | Integración posterior | Pruebas físicas, continuidad, autoridad acústica, evidencia legítima |

## Uso del gate de Drive

Extraer **solo** `scripts/verify_mega_wave_drive_only.py` de la sección nueva correspondiente a un archivo local fuera del checkout y ejecutar:

```sh
python3 verify_mega_wave_drive_only.py /ruta/Mega.patch --sha256 <SHA256_DEL_PLAN>
python3 verify_mega_wave_drive_only.py /ruta/Mega.patch --sha256 <SHA256_DEL_PLAN> --run-host
```

La segunda orden ejecuta código del parche; usar exclusivamente un acumulativo revisado y un entorno de confianza. Requiere herramientas host previamente disponibles: Python, packaging, jsonschema, referencing, Git, Java/Kotlin, compilador C++ con UBSan, CMake. No descarga ni instala dependencias. Reporte JSON distingue `PASS`, `NOT_RUN`, `NOT_VERIFIED` y `NOT_AUTHORIZED`. Cualquier error devuelve código no cero. No usa un fixture parcial como sustituto de una aplicación completa; se materializan exclusivamente secciones de archivos nuevos y se comprueba su reversión exacta. No generar firma, APK ni autorizar distribución.

## Código candidato vs aceptación original

QA05-S: captura de inventario Gradle, verificador de ledger, validación SPDX, diferencias, exportación CycloneDX con esquema fijado, entrada al runner. La ejecución real, la autenticidad de los artefactos, el alcance native/relink y la aprobación jurídica conservan las puertas originales.
QA06-S: runner Normal/F-Droid, test/Lint/build programados para integración, inspección APK, firmas, DEX y permisos, comparación de bytes, recibo y gate Drive independiente. La validación Android, ART, firma real y procedencia independiente siguen sin ejecutar. El componente es candidato para el alcance de desarrollo de herramientas, no cierre legal o de distribución.
FMT07/08-S: extracción/proyección experimental de ALAC y FLAC, ciclo de decoder, receta y pins; host dobles de JNI y arnés C++ de proyección entera. Las bibliotecas nativas reales y su verificación quedan pendientes de integración. FMT10 conserva las limitaciones de causalidad y geometría de Media3, aun con pruebas de trim multiocurrencia.

No modificar GitHub. No habilitar USB Exclusive ordinario ni Tier 2 por estos avances. RTP pospuesto. NO-GO distribución.
