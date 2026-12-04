# Mega Wave — integración real en Michi Music Mobile

## Línea base y fuente de verdad

- Plan congelado R28.18, SHA-256 `83122d5f303ee2334bf5b1704fec6680e7d7cfd530423d162fe09c25f4ecd73d`.
- Mega Patch R28.18, SHA-256 `78fded0e402e867c2f176622c3d20e9173880d243cbeee2b6a78806df9b8c380`.
- Base histórica `ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`; instantánea materializada `fa1497f4fa197db50bd297e6cd2c93bc66a8a3c8` (661 rutas, 609 nuevas, 52 modificaciones, 38 ejecutables).
- Base actual de integración `043a5178f58c4cd8db5724ccfbc8cb1fed979302`: 244 commits posteriores a la base histórica.
- Rama de desarrollo: `feat/mega-wave-integration`. El parche acumulativo de Drive queda como referencia de importación; los cambios siguientes se desarrollan en los módulos reales y se prueban mediante CI. El Mega Plan y la deuda técnica conservan la historia y los criterios.

## Importación y conciliación

654 rutas idénticas a la instantánea; 7 adaptadas sobre master actual: PlayerModule, PlaybackSessionManager, RemoteViewModel, TrackActionMenu, NowPlayingScreen, TrackDao y libs.versions.toml. Se preservan las autoridades homeTrust/homeSession, las instantáneas de cola por gesto, la identificación canónica de pistas remotas, effectiveTracks y la confirmación de reproducción del host antes de transferir autoridad. Los conflictos del antiguo handoff que solo dependían del ACK HTTP se resolvieron a favor de la implementación más reciente. Se incorporan los fences de Mega Wave compatibles, CUE y contratos de generación RTP. Media3 sigue en 1.9.0. No se eliminan rutas de master. Este registro es la única ruta adicional al alcance original de importación.

## Matriz de aceptación (no se modifica por el import)

Indicadores de fuente candidatos R28.18: D2-S 95,9917%, D3-S 91,0583%; local sin RTP 97,0924% / 93,1793%. Matriz original D2 92,7250%, D3 89,3917%. 92 criterios, ponderaciones intactas. Estos números describen la revisión de origen, no resultados del build de esta rama. No se contabiliza la importación como una promoción de criterio. D4 (Android/Gradle/NDK) y D5 (físico) pendientes; RELEASE NO-GO.

| Criterio | Pendiente verificable | Prioridad |
|---|---|---|
| FMT07 | ALAC: materializar dependencia nativa, ABI/JNI, corpus y reproducción | P0 |
| FMT08 | FLAC32: materializar libFLAC, precisión PCM, flush y corpus | P0 |
| FMT10 | AAC #3489, continuidad causal multiperiodo, SRC y único trim | P0 |
| DIAG04 | Transacción HAL y autoridad independiente, sin apropiarse de preferencias ajenas | P0 |
| DIAG05 | Admisión Tier2 segura, readback y revocación | P0 |
| UI08 | Consentimiento y control Tier2 integrados con el renderer real | P0 |
| DIAG07 | Evidencia legítima de códec Bluetooth; no fabricar datos cuando la API pública no los expone | P0 |
| USB12 | Playout independiente y activación controlada; distinguir operación ordinaria e instrumentación | P0 posterior |
| QA05 | SBOM resuelto y revisión de licencias (S solo herramientas) | Gate |
| QA06 | Build Normal/F-Droid, Lint, firma y gate real (S solo herramientas) | Gate |
| RTP05 | Política red/ACK en receptor | Pospuesto |
| RTP06 | Sesión remota y playout confirmado | Pospuesto |

## Puertas de integración

1. Ejecutar el CI existente de master sobre PR borrador (Lint, unitarias, migraciones, variantes Normal/F-Droid, instrumentadas y release gate).
2. Resolver compilación Kotlin/Compose, dependencias Gradle, generación Precision Sink y CMake/JNI en el código real; no sustituir fallos por dobles ni omitir gates.
3. Reejecutar suites de audio, biblioteca y UI; verificar regresiones de interoperabilidad reciente. Preparar APK de prueba solo después de build válido.
4. Materializar dependencias lossless con proveniencia y licencias; validar DAC/USB/volumen/foco y Bluetooth en dispositivos con consentimiento. Mantener experimentos USB/Tier2 restringidos y no activar automáticamente playback.
5. Conservar evidencia por commit y actualizar la matriz únicamente al satisfacer criterios. Sin merge a master ni distribución hasta gates y revisión explícitos.

## Primer CI real — configuración Gradle

Run 47445959546 sobre `35c124ca`: Build Normal, F-Droid, Lint y demás jobs alcanzaron errores de compilación de `player/build.gradle.kts` (7 diagnósticos; JavaPluginExtension `java` oculta el paquete Java dentro de Kotlin DSL). Corrección: imports explícitos `File`, `MessageDigest` y `Base64`, sin variar los pines, hashes, parámetros opt-in ni el generador de Precision Sink. Pendiente el resultado de CI del commit de corrección. No se desactiva ningún gate.
