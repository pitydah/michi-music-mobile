# ARCHIVO HISTÓRICO — NO ESPECIFICACIÓN VIGENTE (Mega Wave R19)

Este archivo conserva investigaciones e hitos previos de Wave2. Sus rutas de aplicación,
porcentajes de avance y conclusiones pueden pertenecer a baselines anteriores y NO deben
seguirse como instrucciones operativas. Para los límites reales, estados de cableado,
criterios E2E y alcance de audio use:
`docs/audio/MEGA_WAVE_AUDIO_ARCHITECTURE_CURRENT.md` y el Super Plan Master R19 de Drive.
No utilizar este historial para activar USB Exclusive, proclamar bit-perfect o incluir
Artist Enrichment y tagging editorial en este parche.

---



## R11 — USB Exclusive / UAC2: implementación de preparación, deliberadamente sin salida activa

**Alcance comprobable en un parche Drive-only**: `Wave2Uac2Topology`, `Wave2Uac2ClockControl`,
`Wave2UsbIsoPcmPacer`, `Wave2UsbExclusiveEngine`, `Wave2AndroidUsbExclusiveHostPort`,
`Wave2UsbAuthorizedUac2Scan`. En Michi Music Mobile estas clases pertenecen a `:player`,
reutilizan el contrato de `Wave2BackendSelectionPolicy` y **NO** sustituyen el renderer de
`MichiPlaybackService`/Media3. Signal Truth ofrece una inspección *explícita* de descriptores
sólo para USB previamente autorizado; la vista de inventario pasivo permanece sin apertura.

| Tramo | Código R11 | Interpretación estricta |
|---|---|---|
| UAC2 PCM | Parseo limitado y defensivo de CONFIG, AC Header 2.0, INPUT_TERMINAL, CLOCK_SOURCE, AS_GENERAL, FORMAT_TYPE, ISO OUT y feedback | Sólo topología declarada; no capacidad negociada |
| Control de clock | GET_RANGE acotado, GET_CUR, SET_CUR con verificación y rollback best-effort | Acuse de control, **no** integridad PCM de DAC |
| USB Host | `UsbManager.hasPermission`, identidad dispositivo, `openDevice`, `claimInterface(..., false)`, `setInterface`, release/close | `claimInterface` no fuerza expulsar driver ALSA/Android; puede fallar legítimamente |
| PCM USB | Planificador entero de intervalos isócronos y límites máximos de bytes/intervalo | No transmite: falta el submitter USBFS/JNI y el feedback clock |
| Estado/seguridad | Ownership local, consentimiento, epoch de cola, permiso por paquete, detach, close y no-autoplay | Puerto ISO predeterminado `Wave2UsbIsoUnavailable` = **inactivo** |
| Signal Truth | Botón diagnóstico no automático, con USB previamente autorizado, sin reclamar interfaz | No eleva `MICHI_USB_EXCLUSIVE` a backend observado |

### Comportamiento de rechazo obligatorio

1. Sin motor ISO nativo real → `REJECTED` **antes** de llamar a `claimInterface`.
2. Sin permiso/consentimiento/autoridad local, endpoint isócrono OUT o reloj UAC2 válido → rechazo.
3. El reloj propuesto debe estar en rangos GET_RANGE, autorizar SET_CUR, responder al GET_CUR y
   mantener una fuente de control consistente; reversión tentativa si GET_CUR no coincide.
4. El intervalo USB debe venir de un port nativo que conoce velocidad del bus; **nunca** derivarlo
   de bInterval o prometer 44,1/192 kHz a partir de `UsbDevice` solamente.
5. OUT asíncrono requiere feedback explícito + port que lo implemente. No existe ese port todavía.
6. Al perder el permiso, dispositivo, epoch o aceptar menos datos que un intervalo completo,
   detener el flujo y cerrar la interfaz sin reanudar por el altavoz automáticamente.
7. La verdad del DAC, formato efectivo del sink, reloj, XRUN y bit-perfect permanece **UNKNOWN**.

### Trabajo real aún pendiente (sin prueba Android en esta etapa)

- Enlazar un **motor real de URBs isócronos USBFS/JNI/NDK** a `Wave2UsbIsoTransportPort`;
  garantizar buffers preasignados sin JNI allocations por paquete, concurrencia, orden,
  realimentación para relojes asíncronos, timestamps, reaping/cancel y manejo de errores.
- Integrar el puerto de audio al `AudioSink` / hilo de reproducción de Media3 y su contrato
  de audio-focus / pausas / hotplug, sin crear una segunda autoridad ni doble cola.
- Completar soporte UAC1, múltiples configuraciones y rutas de reloj complejas mediante
  pruebas/fixtures de descriptores adicionales antes de habilitarlos (R11 los rechaza).
- Revisión de seguridad de `UsbDeviceConnection.getFileDescriptor()` / JNI, control de
  exclusividad con audio Android y permisos por variante Normal/F-Droid.
- La verificación de DAC físico y bit-perfect **no se ejecuta en Google Drive** y se
  registra como validación posterior, excluida del objetivo de código offline.

Referencias de API Android para el contrato de preparación:
`https://developer.android.com/reference/android/hardware/usb/UsbDeviceConnection` y
`https://developer.android.com/reference/android/hardware/usb/UsbRequest`.

**R11 no afirma `USB_EXCLUSIVE_READY` ni activa un conmutador de salida funcional.**

# MICHI MUSIC MOBILE — WAVE 2
## Audio Quality Phase · USB Exclusive · Biblioteca audiófila · Signal Truth

> **Documento canónico de ejecución — W2-R4 / 2026-11-04**
> **Producto:** Michi Music Mobile (Android 12+, Kotlin, Jetpack Compose, Media3).
> **Repositorio:** `https://github.com/pitydah/michi-music-mobile` · **baseline verificada por lectura:** `master` / `b963c820041c18d81609daef79b783047bce6aaf` (2026-11-02).
> **Área de trabajo:** `wave_2` de Google Drive.
> **Artefactos vivos:** `WAVE2_AUDIO_QUALITY_PHASE_MASTER.md` (este documento), `WAVE2_CUMULATIVE_R4.patch` (snapshot acumulativo; incluye R0/R1/R2/R3) y parches R0/R1 históricos.
> **Naturaleza:** contrato, hoja de ruta y software incremental. R2 conserva todo R0/R1 e incorpora contrato de decodificadores opcionales, política de verdad del transporte Bluetooth y visualización de ruta efectiva en Signal Truth. **R3 conecta Crossfeed opt-in al motor Media3 local. R4 incorpora intensidad Crossfeed regulable y diagnóstico USB Host Android de solo lectura en Signal Truth. USB exclusive, CUE en biblioteca, SRC, decodificadores nativos y control LDAC siguen pendientes.**

---

## 0. Decisión del producto y principios no negociables

Wave 2 transforma Michi Music Mobile en un reproductor audiófilo **fiable, liviano y honesto** en la representación de la señal. No es una copia del reproductor Desktop ni pretende introducir sin medir cada formato o algoritmo.

**Dentro del alcance:** decodificación abierta modular (Media3 plataforma, evaluación de FLAC/Opus/FFmpeg), diagnóstico de ruta Bluetooth A2DP/LE Audio con codec desconocido cuando falte observación, FLAC/WAV de alta resolución, certificación de reproducción gapless, ampliación ALAC/AIFF, PEQ de 6 bandas y evolución controlada, headroom verificable, crossfeed, dithering, upsampling opcional, importación y escaneo de carpetas por permiso SAF, soporte CUE, edición masiva de etiquetas, privacidad/consumo y estudio de salida bit-perfect USB tanto por Android 14+ como por controlador exclusivo `Michi USB Audio` sin root. **Signal Truth será el punto de selección rápida del motor local**, además de observador de la cadena; Settings conservará la configuración avanzada.

**Exclusión expresa:** **MQA NO SE IMPLEMENTARÁ**: sin parser, decodificación, branding, logotipos ni promesas de MQA. **DSD/DSF/DFF/DoP permanecen fuera del runtime Mobile** conforme al ADR vigente. Investigar PCM USB exclusive **no** revoca esa decisión. Una nueva ADR y validación de seguridad serían necesarias para reconsiderar DSD en otro proyecto.

**Invariantes (hard gates):**

1. `Signal Truth` nunca emite `playQueue`, `skipToQueueIndex`, `seekToNextMediaItem`, `setMediaItems` ni inicia reproducción al tocar una tarjeta informativa. Solo controles rotulados y accesibles pueden solicitar cambios de ruta/backend; los cambios de backend son transacciones controladas.
2. Cambiar backend **no cambia canción, orden/identidad de cola, índice ni modo PLAYING/PAUSED**. El estado PAUSED nunca causa autoplay. La posición se restaura dentro de tolerancia documentada por fuente; un fallo conserva backend y estado previos o entra en estado de recuperación segura, nunca reproduciendo en el altavoz por sorpresa.
3. Autoridad única de reproducción (`PlaybackSessionManager` / sesión local). Un endpoint remoto/Michi Stream **no** recibe acciones de backend USB local. No heredar las mediciones de AudioTrack del teléfono para atribuirlas al DAC remoto.
4. `Requested ≠ Configured ≠ Observed ≠ Verified`. Una frecuencia pedida al mezclador de Android, una ruta reportada por Android o un LED del DAC **no son prueba de bits iguales en USB**. Nunca pintar “bit-perfect verificado” sin evidencia de muestras/transferencias reproducible.
5. El PEQ/crossfeed/dither/upsampling son opcionales y mutuamente compatibles bajo un **graph planner** que conoce orden, formato, headroom y dominio de salida. En ruta bit-perfect verificada, **DSP, ReplayGain, volumen software, crossfeed, dither y SRC deben estar desactivados**; no inventar bypass de Android.
6. El backend USB exclusive solo se activa tras permiso USB, comprobación del dispositivo, apertura segura de interfaces y negociación de formato; no autoconectar contra la voluntad del usuario.
7. Ninguna operación USB bloquea el hilo UI o el render thread; transferencias, URBs, reintentos y logs se gestionan fuera de Compose. Sin allocations de gran tamaño/compilación de coeficientes en callback PCM.
8. Nada de SDKs de publicidad, telemetría oculta ni llamadas de red superfluas. Sin bloquear la reproducción/streaming legítimos en segundo plano.
9. No integrar bibliotecas externas sin auditoría de licencia, procedencia, ABIs, CVEs, API pública y cobertura de pruebas. Mantener variant `fdroid` FLOSS.
10. Si la funcionalidad no pasa sus gates, permanece incubada y no se promociona en la UI principal como disponible.
11. **Códec de archivo ≠ contenedor ≠ códec del enlace Bluetooth ≠ tasa de salida del DAC.** Nunca inferir LDAC, LC3, SBC o AAC de una mera ruta A2DP/LE, nombre de auricular, frecuencia del archivo, preferencia del usuario o permiso `BLUETOOTH_CONNECT`.
12. Decodificadores opcionales deben ser **FLOSS verificable** y contar con pruebas por variantes `normal`/`fdroid`; nada de cargar FFmpeg/libFLAC/libopus por defecto si la ruta Media3 cumple. Oboe es salida vía plataforma, **no** driver exclusivo USBFS.

---

## 1. Línea base real y evidencia de repositorio

**Revisión:** código y documentos de `master` a commit `b963c82` (confirmado también como HEAD al preparar R1; verificar preflight por SHA antes de aplicar). No equivale a una compilación ni auditoría física realizada aquí.

| Capacidad | Estado fundamentado | Estimación de madurez W2-R0* | Fuente principal |
|---|---|---:|---|
| FLAC/WAV PCM y reproducción local | Media3/ExoPlayer integrado; falta matriz física de bit depth/frecuencias | 75% | `player/PlayerController.kt`, `gradle/libs.versions.toml` |
| ALAC / AIFF | Clasificación ALAC parcial; no extractor/decoder portable explícito | 15% / 5% | `SignalTruthTracker.kt`, dependencias |
| DSD/DoP; MQA | DSD excluido por ADR, MQA descartado por producto | 0%, fuera de alcance | `docs/contracts/ADR-MOB-DSD-LEGACY.md` |
| Bit-perfect USB | Datos de ruta/formato Android observados, sin certificación física | 10% | `UsbDacManager.kt`, `SignalTruthTracker.kt` |
| Driver USB exclusivo | No existe módulo USBFS/UAC2 de Michi | 0% | `:player` y dependencias |
| Gapless | Colas Media3, preservación de sink en transiciones; no prueba de continuidad de muestras | 65% | `AudioController.kt`, `PlayerController.kt` |
| PEQ | 6 filtros biquad en PCM con frecuencia/ganancia/Q, route gate, perfiles, tests | 80% | `HeadphonePeqAudioProcessor.kt`, `HeadphoneProfileStore.kt` |
| Dither / SRC / Crossfeed | No hay procesadores propios identificados | 0% | `:player` |
| Editar etiquetas / CUE | No hay escritura masiva ni pistas virtuales CUE | 0% | `:data`, `:core` |
| Carpetas autorizadas | MediaStore con exclusiones para WhatsApp/recorder; importación SAF por archivo | 35% | `LocalMediaRepository.kt`, `SafMediaRepository.kt` |
| Sin anuncios/telemetría | No se identificaron SDK ad/analytics; inspección estática no sustituye captura de red | 95% / 85% | Gradle, manifest, policy de backup |

\* Escala de priorización **heurística**, no porcentaje de líneas implementadas ni certificación.

**Hallazgos críticos:**

- `HeadphonePeqAudioProcessor.kt`: seis filtros de tipo peaking, PCM16/24/32/float, bank preparado fuera de `queueInput`, bypass byte-exact inactivo, transición ~5 ms y conteo de clipping. `peqHeadroomDb` suma cada boost positivo: 6 × +12 dB ⇒ atenuación conservadora de 72 dB. No corregir con un cap arbitrario; diseñar headroom útil con estimación de respuesta, validación numérica y política auditable.
- `MichiPlaybackService.kt`: cadena real `ReplayGainAudioProcessor → RtpPcmAudioTap → HeadphonePeqAudioProcessor → AudioTrack`; PEQ personal después del tap para no contaminar Michi Stream. No romper ese aislamiento.
- `UsbDacManager.kt`: `getSupportedMixerAttributes` y `setPreferredMixerAttributes` con API >=34, selección de ruta y recuperación por desconexión. Aceptación de atributo ≠ formato físico ni bit-perfect. Investigar `AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT` donde el HAL lo soporte.
- `SignalTruthTracker.kt`: separa fuente, PCM decodificado, DSP, configuración AudioTrack, timestamp y generaciones; `BitPerfectStatus.UNVERIFIABLE` por ADR. Debe ampliarse con **evidencia nueva de backend** sin inventar valores.
- `NowPlayingScreen.kt`: `SignalTruthDialog` es actualmente una lista de `SignalTruthCard` dentro de `Dialog` (máx. 580dp); no recibe callback para cambiar backend. Hay un acceso distinto `AudioRouteDialog`. Los dos deben converger sobre el mismo selector y autoridad, sin duplicar lógica.
- `LocalMediaRepository.kt`: filtros conservadores de carpetas no musicales, no selección estricta de raíces de exploración. `MusicLibraryRepository` ya tiene identidad/ubicaciones/memberships: reutilizar, no reconstruir catálogos paralelos.
- `gradle/libs.versions.toml` fija Media3 **1.6.1** aunque el README antiguo menciona 1.5.1; la versión real del build manda.
- `docs/contracts/ADR-MOB-DSD-LEGACY.md` (2026-10-22) prohíbe reclamar bit-perfect y excluye DSD/DoP. Investigar **PCM bit-perfect como posible revisión de política D-03**, sin modificar ni contradecir el ADR vigente hasta tener evidencia.

---

## 2. Diseño de arquitectura objetivo

```text
                                 PLAYBACK SESSION AUTHORITY
                           (Playlist/Queue/Track/Position/State)
                                          │
                                 AudioBackendCoordinator
                        request → preflight → lease → switch → verify
                                          │
                      ┌───────────────────┴────────────────────┐
                      │                                        │
              ANDROID_MEDIA3                           MICHI_USB_EXCLUSIVE
              MediaCodec/Media3                        PCM → native USBFS
              DefaultAudioSink                         UAC1/UAC2 → iso URBs
              Android Audio HAL                        DAC USB-C (no AudioTrack)
                      │                                        │
              Route observer                          USB state + clock feedback
                      └───────────────────┬────────────────────┘
                                          │
                                SignalTruth read-only model
                     SOURCE / DECODE / DSP / BACKEND / OUTPUT / DAC
```

**Componentes a introducir con interfaces pequeñas:**

- `AudioBackendId`: `ANDROID_MEDIA3`, `MICHI_USB_EXCLUSIVE`.
- `AudioBackendPreference`: `AUTOMATIC`, `ANDROID`, `USB_EXCLUSIVE`.
- `BackendAvailability`: `READY`, `NOT_IMPLEMENTED`, `NO_DEVICE`, `NEEDS_PERMISSION`, `UAC_UNSUPPORTED`, `BUSY`, `REMOTE_ENDPOINT`, `INITIALIZATION_FAILED`.
- `AudioBackendCoordinator`: propiedad de un *single writer*, serializa solicitudes y publica `StateFlow<BackendTransition>`; nunca escribe directamente la cola.
- `AndroidAudioBackendAdapter`: encapsula el motor actual y modo de mixer; no sustituir Media3 por duplicado.
- `UsbExclusiveAudioBackend`: **solo después de R02/R03**; procesa PCM hacia USBFS, con ownership de `UsbDeviceConnection`, descriptors, clock source, endpoints, alternate setting y transferencias isócronas.
- `UsbDeviceCapabilityProbe`: VID/PID + interfaces/altsettings + UAC version + formatos + reloj + endpoints + permisos; IDs de Android son efímeros y no identificador estable de hardware.
- `BackendEvidenceRepository`: por generación publica datos separados **solicitados/configurados/observados/verificados** con origen, timestamp, conf. del recurso y nivel de confianza.
- `AudioGraphPlanner`: PCM source/decoder → control de ganancia → RTP tap → procesamiento personal solo local → SRC opcional → dither al reducir profundidad → sink. Probar orden y evitar doble EQ HAL + PCM.
- `AudioTransitionSnapshot`: `trackCanonicalId`, `queueGeneration`, `queueIdsHash`, `queueIndex`, `positionMs`, `repeat`, `shuffle`, `playWhenReady`, `isPlaying`, `activeEndpoint`, `audioMode`, `playbackEpoch`.

**Regla de contexto:** Selector de backend controla **cómo sale la misma pista desde el teléfono**, distinto de selector de endpoint `Local/Micro/Big/Michi Stream`. Cambiar motor sin cambiar destino. En sesión remota debe mostrar un aviso informativo y bloquear solicitudes de motor local.

### 2.1 Transacción de cambio de backend

Estados propuestos: `IDLE → PREFLIGHT → PREPARING → HANDOFF → VERIFYING → ACTIVE | ROLLBACK | SAFE_PAUSED`; cada transición con `requestId`, `epoch`, último estado confirmado y error categorizado.

1. Capturar snapshot canónico bajo autoridad de reproducción; comprobar sesión local y dispositivo válido.
2. Si se selecciona USB exclusive, solicitar permiso desde acción del usuario; no desde recomposición Compose. Confirmar UAC soportado, reloj y velocidad de formato, lease y no colisión con otras apps.
3. Preparar sink nuevo en estado no audible; **no** abrir dos sinks audibles simultáneamente. Ante preflight fallido, conservar motor anterior.
4. Pausar/atenuar de manera controlada según la ruta; cerrar sink previo y activar nuevo bajo epoch; no disparar `playQueue` ni `skip` ni una cola nueva.
5. Restaurar seek/estado con comprobación de `trackCanonicalId`, `queueGeneration` y `epoch`. Si `PAUSED`, no emitir `play()`; si `PLAYING`, reanudar el mismo ítem luego de confirmar el sink. Evitar salto/duplicación por callbacks retrasados.
6. Verificar ruta y audio observado; publicar `ACTIVE` solo con evidencia efectiva. Solicitud USB no es confirmación de backend activo.
7. Fallo: rollback si el backend previo sigue válido; si DAC se desconectó, **SAFE_PAUSED**, con opción de pasar explícitamente a Android (sin altavoz sorpresivo). Nunca auto-play al recuperar USB.

**Prohibido:** tratar un `onMediaItemTransition`, emisión de estado de ruta, actualización de UI o callback de seek como nueva orden de transporte. La UI usa `eventId` idempotente y payload explícito, no `onClick` global del contenedor.

### 2.2 Gapless

- Certificar continuidad entre pistas FLAC/WAV igual formato, variantes de MP3/AAC con delay/padding, FLAC con cambio de frecuencia, PEQ activado/desactivado y reproducción local desde Sync.
- El cambio de backend es una **reconfiguración deliberada**, no una transición gapless. No atribuir falsamente gapless cuando hay reinicio de reloj USB.
- Medir mediante captura PCM/loopback externo: muestras perdidas/duplicadas, salto de DC, silencios mayores a lo codificado y discontinuidades de timestamp. Usar fixtures de tono y archivos concatenados conocidos.

---

## 3. Michi USB Audio — investigación exclusiva de dongle DAC

### 3.1 Hipótesis, alternativas, decisiones

**H-A (Android nativo):** en Android 14+ existe `getSupportedMixerAttributes`/`setPreferredMixerAttributes`; algunos dispositivos ofrecen comportamiento mixer bit-perfect. Requiere consultar atributos, solicitar `MIXER_BEHAVIOR_BIT_PERFECT` cuando esté ofrecido y verificar ruta/PCM real; no presumir que la plataforma siempre usa 48 kHz.

**H-B (Michi USB Exclusive):** conexión de usuario a DAC USB-C usando Android USB Host + JNI/C++ + `usbdevfs` + URBs isócronas (UAC1/UAC2). No requiere root en algunos dispositivos; el firmware/SoC/SELinux/kernel, endpoints y coexistencia del driver estándar limitan compatibilidad. Debe ser **opt-in, experimental y por capability**, no una promesa universal.

**Referencia FLOSS prioritaria:** `https://github.com/Ma145/decent-player`, revisar módulos `libs/decent-usb-audio-driver`, `libs/decent-usb-audio-wrapper-media3`, `libs/decent-media3-decoder-flac` y `docs/libs/KNOWN_LIMITATIONS.md`. Las librerías principales indican MIT; el arnés Felicity tiene AGPL. **No copiar ni distribuir** sin revisión de límites de licencias; auditar compatibilidad de su wrapper con **Media3 1.6.1** y el `DefaultAudioSink` instrumentado de Michi. Los resultados físicos del autor (Cayin RU7 y dos teléfonos) son evidencia preliminar externa, no certificación Michi.

**Inventario obligatorio del driver de referencia:**

| Subárea | Comprobaciones de auditoría |
|---|---|
| Enumeración | `UsbManager`, `UsbDevice`, `UsbInterface`, alternate settings, permisos, detach/hotplug |
| UAC | UAC1/UAC2, clock source ID, terminal links, feedback endpoint, sync asynchronous/adaptive |
| Transfer | `USBDEVFS_SUBMITURB`, iso packet descriptors, ring buffers, cancellation, draining, Xrun, short writes |
| Concurrencia | JNI ref lifetime, malloc/free, races, close fd, reconnect, thread priority, lock inversion |
| Formatos | LPCM 16/24/32, little-endian, channel count/mapping, 44.1-family y 48-family, reconfigure sink |
| Fidelidad | pruebas con patrón, captura USB, evitación de float round-trip salvo demostración exacta |
| Seguridad | no inyección de DoP en PCM no verificado; volumen seguro, altavoz, errores de permisos |
| Media3 | API `AudioSink`, offload, metadata/flac, resumption, `playWhenReady`, gapless y ruta RTP |
| Distribución | LGPL/BSD/MIT/GPL/AGPL, ABI arm64-v8a/armeabi-v7a/x86_64, reproducibilidad del build |

**Orden de prototipos:**

- `USB-01`: comparación Android native bit-perfect (API34+) vs USB exclusive; matriz de chipset/API/DAC. Ningún cambio de runtime aún.
- `USB-02`: sandbox `:usb-audio` aislado; detectar dongle y permisos, leer descriptores con tests por fixtures.
- `USB-03`: prototipo UAC2 PCM16/44.1 y 24/96, ring buffer sin real-time allocations; capturas externas.
- `USB-04`: conexión opcional Media3 por interfaz propia y preservación de `PlayerController` / `PlaybackSessionManager` / RTP tap.
- `USB-05`: políticas hotplug, focus, llamadas, exclusividad, fallback seguro, pantalla Signal Truth y Settings.
- `USB-06`: matriz física multi-DAC / multi-Android; veredicto GO/NO-GO. No despliegue sin hardware.

**Queda fuera del prototipo inicial:** DSD, DoP, MQA, modos propietarios de DAC, cambios de firmware, acceso root, soporte arbitrario para todos los endpoints, control de volumen hardware que no se haya validado.

### 3.2 Niveles de evidencia en Signal Truth

1. `DECLARED`: metadatos de archivo (codec, bits, rate, canal).
2. `OBSERVED_DECODED`: PCM del decodificador real con tiempo/generación.
3. `CONFIGURED`: backend/mixer/format elegido **solicitado o aceptado** (no claim físico).
4. `OBSERVED_OUTPUT`: `AudioTrack` creado o URB transmitida, tasa efectiva reportada por el backend.
5. `PHYSICAL_PROVEN`: medición externa o readback/protocolo suficientemente independiente y auditado; el nivel bit-perfect requiere comparación de muestras/bytes y bypass total DSP.
6. `UNKNOWN/STALE`: siempre que haya callback anterior a la generación, permiso perdido, desconexión o telemetría faltante.

**Salida física no verificable** es un resultado correcto. No mostrar `0 kHz`, “Nativo”, “Hi-Res certificado” o bit-perfect por estimación.

---

## 4. Signal Truth — UX/visual/fundamentos

### 4.1 Objetivo

Conservar su papel de **instrumentación verificable** y añadir un subpanel **Control de salida local** con motor seleccionable. Ahora hay `SignalTruthDialog` y `AudioRouteDialog`; no construir un tercer selector inconexo. La sección de Signal Truth se abre desde `AeroSignalRouteStrip` en Now Playing; Settings puede abrir el mismo componente de selección, nunca estado independiente.

### 4.2 Estructura exacta de la interfaz

```text
┌──────────────────────────────────────────────────────┐
│ Signal Truth                                   [ X ] │
│ Cadena de señal real · Local / Remoto                │
├──────────────────────────────────────────────────────┤
│ FUENTE      FLAC • 24 bit • 96 kHz       DECLARADO   │
│   ↓                                                  │
│ DECODER     PCM 24 bit • 96 kHz          OBSERVADO   │
│   ↓                                                  │
│ DSP         Sin efectos / PEQ ...       OBSERVADO    │
│   ↓                                                  │
│ SALIDA      Android Audio / Michi USB  OBSERVADO     │
│   ↓                                                  │
│ DAC         modelo, ruta y estado       NO VERIFIC.  │
├──────────────────────────────────────────────────────┤
│ Control de salida LOCAL                             │
│ Motor solicitado                                   ⌄ │
│ (●) Automático                                     │
│ ( ) Android Audio                                  │
│ ( ) Michi USB Audio (experimental)                 │
│      Diagnóstico [compatible / permiso / no listo]  │
│ Motor efectivo: Android Audio                        │
│ [Aplicar cambio]     [Cancelar]                      │
└──────────────────────────────────────────────────────┘
```

**No colocar `onClick` en tarjetas de procedencia**. Cada etapa de la cadena es lectura; los únicos componentes que escriben son opciones de selección y botón de aplicar, encapsulados por eventos con `semantics(Role.RadioButton)` / `Role.Button` y `testTag` distinguible. Etiquetar visualmente pedido y efectivo. No esconder selector bajo icono ambiguo.

**Diseño alineado Aero Premium:** Inter, paleta real del repositorio en `MichiTokens.kt`, `AeroMaterials.kt` y `AeroMaterialPolicy.kt` (nunca inventar nuevas constantes). Fondo flotante grafito con un único nivel de cristal por superficie; 12–16 dp de padding de tarjeta, ritmo vertical 8/12/16 dp, objetivos táctiles >= 48 dp, radio 12–20 dp según superficie existente, borde fino, tipografía jerarquizada, títulos en tono principal y metadatos secundarios legibles. Accent Rosa Michi solo para selección/acción, cyan para dato observado y ámbar para indeterminado, **no para decorar**. Iconos monocromáticos consistentes, de trazo homogéneo; no glows ni sombras animadas que repliquen el glitch del sidebar. Elegir un mismo `AeroSegmentedChoice` para elecciones siempre que soporte labels largos; si no, usar una radio-list accesible. Evitar tabs comprimidos, truncados o controles que parezcan texto.

**Responsive:** altura dinámica y desplazamiento solo en contenido, nunca esconder cierre; vertical para ancho < 360dp y fontScale >=1.3; contenido legible en 320dp y >=200% de fuente con TalkBack. Animación de flujo de señal opcional, desactivada en Reduce Motion y no equivalente a evidencia de actividad física.

**Estados UX obligatorios:** `NO_USB`, `DETECTED_NOT_ROUTED`, `NEEDS_PERMISSION`, `UNSUPPORTED_UAC`, `READY`, `CONNECTING`, `ACTIVE`, `ROLLBACK`, `SAFE_PAUSED`, `REMOTE_READ_ONLY`, `ERROR_RETRYABLE`. Mostrar por qué no se puede seleccionar un backend. Modo experimental detrás de opt-in desde Settings si aún está en investigación; **no incluir un selector funcional de mentira** mientras la conexión no exista.

**No autoplay por toques:** todos los tests de `SignalTruthDialog` deben demostrar que tocar tarjetas/no-op, elegir radio y cancelar no cambian `trackId`, `positionMs`, `queue` ni PLAY/PAUSE; aplicar puede reconfigurar la salida pero no editar transporte. Tests de Compose y Android reales, no solo verificación estática.

**Telemetría remota:** visualización de procedencia remota no modifica backend móvil. Si Michi Stream recibe RTP decodificado por Mobile, distinguir PCM local/tap del DAC remoto. No atribuir al receptor datos de `AudioTrack` del teléfono.

---

## 5. Audio Quality DSP — requisitos implementables

### 5.1 PEQ (extender, no sustituir)

- Preservar 6 bandas reales `PeqBand(frequencyHz: 20..20000, gainDb: -12..12, q: 0.3..8)` y presets existentes Neutral/Warm/Voice. Valores de los presets son preferencias, **no calibración medida**.
- Añadir tipos de filtro en evolución `PEAK`, `LOW_SHELF`, `HIGH_SHELF`, `LOW_PASS`, `HIGH_PASS`, guardados con versión de esquema; migrar perfiles viejos de modo determinista. No inferir auriculares a partir de un nombre USB.
- Sustituir **solo mediante evidencia** el cálculo de headroom actual suma-de-boosts por un envelope con respuesta máxima analítica/muestreo de filtros, margen de seguridad parametrizado, clipping pre/post y fallback conservador. Ningún cap silencioso que rompa garantías. Presentar `Gain reduction applied`, `Predicted peak`, `actual clipped samples` diferenciados.
- Calcular filtros fuera de `queueInput`; controles atomic snapshot por buffer; asegurar estabilidad numérica a 44.1/48/88.2/96/176.4/192 kHz, mono/estéreo. Crossfade de coeficientes sin chasquidos, resets de filtros en seek/start.
- Headphone PEQ solo en salida local autorizada y posterior al `RtpPcmAudioTap`; impedir stacking involuntario con Android session EQ. Modo `TRANSPARENT` y bit-perfect deben hacer byte-exact bypass.
- Diseñar editor de respuesta 20 Hz–20 kHz log, ±12/24 dB, curva combinada, nodos F/G/Q, granularidad numérica, A/B, deshacer, profiles con nombre, warnings de headroom. UI no dibuja una curva sin derivarla de coeficientes reales del motor.

### 5.2 Crossfeed

- Filtro estéreo L↔R con retardo corto, atenuación y filtro dependiente de frecuencia; sin ecualizar canales como una suma plana. `amount`, `cutoffHz`, `delayUs` con presets suave/medio/intenso; audio mono bypass.
- Conmutación segura durante reproducción sin click; no aplicar a Michi Stream ni a salida exclusiva bit-perfect.
- Test de matriz L/R, balance, latencia de grupo, ausencia de clipping, bypass byte-exact, CPU PCM24/192.

### 5.3 SRC/Upsampling

- Opcional y desactivado por defecto; rutas 44.1→88.2/176.4 y 48→96/192 únicamente cuando destino lo soporta. No convertir todas las pistas a 192 kHz en Android si el mixer volverá a remuestrear.
- Elegir FIR polifásico/windowed-sinc con prevención de aliasing y control de ringing; medir respuesta pasabanda, atenuación de banda de rechazo, CPU, latencia y estabilidad. Diferenciar calidad Balanced/High (no inventar mejoras audibles).
- Preservar duración/seek/cola y recalcular EQ coefficients tras cambio rate. Desactivar si backend bit-perfect está seleccionado.

### 5.4 Dither

- TPDF determinista para pruebas, semilla aleatoria segura en reproducción normal; agregar solo al cuantizar hacia menor profundidad después del último procesamiento. No aplicar en bypass ni en copia exacta PCM24→PCM24.
- Pruebas de distribución estadística, no correlación de errores, clipping, prueba de doble dithering y bit depth anunciado vs bytes reales.

### 5.5 ReplayGain / volumen

- Conservar protección antes del RTP, procedencia de ganancias de álbum/pista y preamp separados. No elevar por encima de unity sin consentimiento; diagnósticos de gain staging sin inventar clipping del DAC.
- En USB exclusivo bit-perfect, prohibir software volume/preamp/ReplayGain. El control de volumen deberá indicar `No disponible para mantener integridad de señal` o usar **hardware volume validado** con etiqueta distinta; cuidar niveles peligrosos al conectar.

### 5.6 Gapless, buffers y presupuesto

- El runtime no debe abrir threads de DSP sin utilidad; dormir cuando no reproduce, liberar en STOP, no crear bancos nuevos por cada recomposición Compose.
- Presupuesto de regresión propuesto (comparado con baseline por mismo teléfono/archivo): consumo CPU medio <= +10% relativo en modo Android sin DSP, memoria sostenida <= +20 MiB, descarga de batería por hora <= +10% relativo en modo normal; en USB exclusive definir línea base separada antes de fijar umbrales. **Estos son objetivos, no mediciones existentes**.
- Test de playback 30 minutos sin xrun, UI interacción 60fps y sin ANR en Android 12/14/16; captura Perfetto y Battery Historian en dispositivo físico representativo. Documentar thermal throttling.

---

## 6. Formatos y biblioteca

### 6.1 Matriz de formatos

| Formato | Política W2 | Gate antes de anunciarlo |
|---|---|---|
| FLAC 16/24-bit / 44.1–192 kHz | P0: mantener / certificar | decoder PCM real, exact bit-depth, tests USB/Android |
| WAV LPCM | P0 | RIFF/RF64 cuando aplique, PCM vs ADPCM, profundidad/canales |
| ALAC en MP4/M4A | P1 | decoder y extractor portable, sin depender del fabricante |
| AIFF/AIFF-C | P1 | parser big endian, AIFC codecs distinguibles, pruebas multiformato |
| MP3/AAC/Opus/Vorbis | Soporte actual: regresión/gapless | delay/padding, metadata y timings |
| CUE (.cue) | P1/P2 | índice tracks virtuales, seek exacto, playlists, sidecar UTF-8 y otras codificaciones justificadas |
| DSF/DFF/DoP | Fuera de alcance Mobile | ADR nueva requerida |
| MQA | **Excluido definitivamente de Wave 2** | No implementar |

**Advertencia:** no clasificar lossless por extensión, contenedor o frecuencia elevada; `codec+decoder+sample format` deben coincidir. Los decodificadores Android disponibles varían por fabricante; probar ALAC/AIFF mediante módulo propio o dependencia FLOSS compatible y auditar licencias.

### 6.2 Roots de biblioteca y selección estricta

- Introducir `ScannedRoot` (`treeUri`, `includeSubdirectories`, `enabled`, `priority`, `lastSuccessfulScan`) mediante `ACTION_OPEN_DOCUMENT_TREE` y `takePersistableUriPermission`. No solicitar `MANAGE_EXTERNAL_STORAGE` como shortcut.
- Modo `STRICT_SELECTED_ROOTS` **opt-in y persistente**; indexar solo roots autorizadas y música gestionada por Michi Sync conforme política; modo actual MediaStore conserva compatibilidad hasta migración explícita.
- Filtros de carpeta no musical siguen como defensa adicional, no autoridad principal. No borrar ni ocultar permanentemente audio legítimo por heurística si está dentro de root seleccionada.
- Worker incremental con paginación, cancelación, baja prioridad, progreso, invalidación de índices; gestión permisos revocados/archivo movido.
- Integrar con `MusicLibraryRepository` existente y `TrackLocationType.SAF/MEDIASTORE/SYNCED_MANAGED`; deduplicar por identidad y *location*, no borrar membresías de listas.

### 6.3 CUE

- `CueSheetParser` parsea `FILE`, `TRACK`, `TITLE`, `PERFORMER`, `INDEX 00/01`, `PREGAP`, `POSTGAP`, `REM`, rutas relativas y escapes; nunca permitir traversal a rutas no autorizadas.
- `CueVirtualTrack` enlaza un mismo archivo fuente con `startFrame`, `endFrame?`, `sourceUri`, `cueUri` y prefijo de ID estable. Reloj CUE 75 frames/s; usar aritmética entera para evitar drift.
- Android media item `ClippingConfiguration` o extractor dedicado debe respetar cortes sin insertar silencio falso; progresión gapless entre tracks virtuales; tests de offset, cue malformada y archivos faltantes.

### 6.4 Tagging masivo

- Separar editor de metadatos de biblioteca (Room, no destructivo) y editor físico de archivos (sidecar/SAF write cuando autorizado). Nunca reescribir FLAC/WAV/MP4 desde callback UI sin plan transaccional.
- Campos `title/artist/album/albumArtist/year/genre/track/disc/cover`, ReplayGain conservar/borrado explícito, vista previa de N pistas, *dry run*, backup/rollback cuando sea viable.
- Formatos y escritura por contenedor con biblioteca probada y compatible GPL/F-Droid. Permiso SAF con contrato documentado; no modificar remotos ni synced sin política de ownership.

---


### 6.5 W2-R2 — Decodificación abierta modular y diagnóstico inalámbrico (NUEVO)

**Decisión de arquitectura:** para archivos, la ruta primaria sigue siendo Media3/MediaCodec/decodificador Android; evaluar extensiones de Media3/FLAC/Opus/FFmpeg *solo* cuando una matriz de dispositivos muestre falta de compatibilidad, precisión o tolerancia a errores. Para auriculares Bluetooth, Android conserva el control de A2DP/LE Audio y la negociación del códec. No añadir una pila Bluetooth alternativa ni convertir a Michi Music Mobile en un receptor LDAC.

| Elemento | Naturaleza / licencia comprobada o a verificar | Ruta propuesta | Estado del parche R2 |
|---|---|---|---|
| FLAC / `libFLAC` | Decoder de archivo sin pérdida; revisar licencia de versión exacta (Xiph) | Media3/plataforma primero; extensión FLAC solo si aporta ventaja certificada | Política de selección; sin dependencia nativa |
| WAV/PCM | Contenedor/PCM, no un codec Bluetooth | Media3/Android y comprobación sample PCM | Ruta existente sin nueva certificación |
| Ogg/Opus / `libopus` | Codec de archivo/streaming; licencia BSD-style, verificar distribución | Android/Media3 primero; extensión Opus si faltan perfiles | Política de selección; sin decoder nuevo |
| ALAC (normalmente M4A/MP4) | Codec sin pérdida distinto del contenedor M4A | Validar extractor/formatos Android; fallback FFmpeg solo si conviene | Investigable; no certificado |
| AIFF/AIFC | Contenedor que precisa extractor compatible y decodificador del audio | Gate separado extractor + decoder, sin asumir que la extensión FFmpeg lo soluciona | No activado |
| FFmpeg | LGPL 2.1+ en configuración compatible; partes opcionales GPL/nonfree | Módulo opt-in controlado, ABI+SBOM, sin `--enable-gpl` ni `--enable-nonfree` si se exige LGPL | No agregado ni distribuido |
| AOSP `libldac` | Encoder de transmisión Bluetooth de Sony; revisar manifest/licencia exacta para build | **NO integrar para controlar A2DP**: Android ya administra su propio encoder | Fuera de runtime Michi |
| `libldacdec` | Decoder LDAC MIT, el autor declara proyecto experimental | Referencia I+D exclusivamente, NO dependencia en reproducción móvil | Incubado, sin código importado |
| LDAC/SBC/AAC/AptX Bluetooth | Códec de **transporte**, no decodificador del archivo FLAC/Opus | Dejar negociación al sistema Android; diagnóstico con evidencia real solamente | Política fail-closed y panel de ruta |
| LE Audio / LC3 | Android 13+ puede ofrecer LE Audio, condicionado por hardware y sistema | Android gestiona LC3; observar tipo de ruta LE **no prueba** codec negociado | Política fail-closed y panel de ruta |
| Oboe | Wrapper C++ de AAudio/OpenSL ES, Apache 2.0 | Posible investigación de latencia; **no evita AudioFlinger ni sustituye USBFS** | No integrado |

**Hallazgo de API:** `BluetoothA2dp.getCodecStatus()` es un `@SystemApi` restringido (según rama: BLUETOOTH_PRIVILEGED o asociación de Companion Device); `BluetoothA2dp.getSupportedCodecTypes()` requiere `BLUETOOTH_PRIVILEGED`. `BLUETOOTH_CONNECT` por sí solo no garantiza a una app normal la lectura del códec negociado. **PROHIBIDO** usar reflexión sobre API oculta, pedir permisos privilegiados no concedibles o leer ajustes del modo desarrollador como verdad oficial.

**Contrato de evidencia de Signal Truth inalámbrico:**

1. **Fuente:** mostrar el sample MIME/codec decodificado *únicamente si proviene del decoder o de metadatos etiquetados*, separado del contenedor (por ejemplo FLAC 24/96), sin inferir codec del auricular.
2. **Transporte físico:** la ruta Bluetooth A2DP o LE Audio podrá indicarse como *observada* solo con salida efectiva del `AudioRouteStatus.Confirmed`/`RoutedElsewhere` de AudioTrack; `Detected`, preferencias o `getDevices()` no autorizan esa etiqueta.
3. **Códec de enlace:** etiqueta `Códec negociado no observable` salvo que un servicio autorizado suministre `SYSTEM_NEGOTIATED` con procedencia/instante, o una medición externa documentada `EXTERNAL_MEASURED`. El parche R2 **no** implementa ese proveedor privilegiado.
4. **Remoto:** la salida de un host o receptor Michi Stream no hereda la ruta ni el códec Bluetooth del teléfono. No mostrar calidad Bluetooth remota como verificada.
5. **Calidad:** nunca equiparar Bluetooth LDAC/LC3 a PCM bit-perfect: hay compresión y negociaciones de sistema ajenas al archivo. No calcular bitrate/bit depth inalámbricos desde el archivo.
6. **Permisos:** no añadir nuevos permisos Bluetooth; reutilizar el `AudioRouteStatus` ya disponible. No registrar MAC/identificadores de auriculares en logs; cero telemetría nueva.
7. **UX:** añadir la sección `Transporte inalámbrico` en Signal Truth sin botones falsos, con etiquetas de procedencia y explicación de desconocimiento. No modificar controles de canción/cola.

**Matriz mínima de ensayos:** A2DP SBC/AAC/LDAC real cuando sea posible; LE Audio LC3 en equipo compatible; desconexión/hotplug; LE ↔ A2DP dual mode; FLAC → Bluetooth; Opus → Bluetooth; USB DAC → Bluetooth; host remoto; Android 12/13/14/16; ruta desconocida/no confirmada; no permisos Bluetooth; app F-Droid. Capturar evidencia autorizada con ADB en banco de pruebas (no depender de ella en producción). Gate de decoder: fixtures con samples de referencia, metadata y checksums, memoria/CPU y latencia, fallos corruptos, ABI arm64 y compatibilidad LGPL/F-Droid.

**Prioridad:** P0 veracidad Signal Truth y selección correcta Media3; P1 certificación FLAC/Opus + investigación ALAC/AIFF; P2 piloto FFmpeg limitado a necesidad probada; P3 experimental libldacdec solo si aparece caso de uso de recepción/decodificación en Mobile. **Sin MQA ni DSD/DoP.**

## 7. Privacidad, integridad y seguridad

- Capturar tráfico de variante `normal`, `fdroid`, `playstore` en reposo/reproducción local/Sync: demostrar ausencia de SDKs de analítica o publicidad; mantener red LAN de Michi Link permitida.
- Revisar `network_security_config.xml`: su `base-config cleartextTrafficPermitted=true` permite HTTP en general, aunque producto declara LAN-only. Implementar enforcement de destino LAN en clientes concretos, pruebas de SSRF/downgrade y excepciones remotas documentadas. No romper descubrimiento por cambiar XML sin tests.
- Revisar backups (`allowBackup`, Room, covers, historial). Mantener exclusión de llaves Keystore y permisos usuario sobre datos opcionales.
- Nativo USB: validar tamaños descriptores, límites, offsets y fd; nunca confiar en URBs/control transfer. Fuzz en parser con ASan/UBSan cuando sea posible.
- Android audio focus: durante llamada/notificación, respetar política de pausa y limitación de volumen; evitar interferir con sistema al tomar exclusiva.

---

## 8. Sprints ejecutables y entregables

| Sprint | Dependencia | Entregables concretos | Cierre / gate |
|---|---|---|---|
| **W2-R0 Baseline & contracts** | HEAD `b963c82` | Plan, contrato puro Kotlin de selección y tests, parche acumulativo | Sintaxis patch + pruebas aisladas |
| **W2-R1 Orchestration sandbox & truth surface** | R0 | Coordinador contractual, lector USB descriptors, Crossfeed kernel, CUE parser, estimador de PEQ, política del grafo, evidence, panel de estado en Signal Truth | Compilación aislada + smoke unitarios, sin claims de motor físico |
| **W2-S1 Audio truth & QA** | R0 | Oráculo AudioTrack/source, fixtures WAV/FLAC, baseline gapless/CPU, auditoría de R15 real | Sin inferencia de DAC físico ni salto de pista |
| **W2-S2 PEQ certification** | S1 | Headroom algorítmico, tests numéricos, respuesta real, accesibilidad/editor | 6 bandas efectivas, tests y clipping medidos |
| **W2-S3 Library discipline** | S1 | SAF strict roots, migración segura, exclusiones, worker indexación | WhatsApp fuera, música seleccionada dentro, sin pérdida |
| **W2-S4 Formats & gapless** | S1 | ALAC/AIFF portable, matriz codecs, tests gapless/CUE básico | Captura y tolerancias documentadas |
| **W2-W1 Wireless truth + codec policy** | R1 | Contratos Kotlin para codec/container/transporte, UI de ruta A2DP/LE en Signal Truth y 14 tests | Fallback desconocido honesto; sin atribución LDAC inventada (R2, aislado/lectura) |
| **W2-W2 Open codec extensions audit** | S4, W1 | PoC FLAC/Opus/FFmpeg, extractor ALAC/AIFF, SBOM/LICENCE/ABI, F-Droid | Habilitar solo si supera PCM oracle/licencia; opt-in por formato |
| **W2-S5 Crossfeed** | S2 | Processor estéreo y UI/Signal Truth, presets/bypass/tests | Desactivado en bit-perfect/remoto, sin chasquidos |
| **W2-S6 Dither & SRC** | S2, S4 | Algoritmos, control en Settings, presupuesto CPU | No doble conversión, tests espectrales |
| **W2-S7 Metadata** | S3 | Tagging masivo, preview, transacciones, permisos | Rollback y archivos íntegros |
| **W2-U1 USB R&D** | S1 | Auditoría de `decent-player`, Android 14 native bit-perfect, matriz H-A/H-B | Informe GO/NO-GO sin importar runtime |
| **W2-U2 USB sandbox** | U1 | `:usb-audio` incubado, descriptors/JNI/fixtures, PCM básico | Sin root en hardware objetivo, tests de seguridad |
| **W2-U3 USB hardware** | U2 | Capturas isócronas, 16/44.1, 24/96, hotplug, permisos, clock | Sin drops y niveles/formatos corroborados |
| **W2-U4 Backend coordinator** | U3, S1 | Transacciones sin autoplay, aislamiento remoto, rollback | Matriz estado PLAYING/PAUSED/STOPPED 100% |
| **W2-U5 Signal Truth selector** | U4 | Selector real + Settings unificados + UI premium | No tocar tarjetas transporta reproducción; TalkBack PASS |
| **W2-U6 USB certification** | U5 | 2+ móviles, 3+ DAC, Android API diversificado, batería | GO/NO-GO y compatibilidad por hardware |
| **W2-CLOSE** | gates anteriores | auditoría KILLCRITIC, rendimiento físico, release notes y ADR | Cerrar sin deudas P0 ni claims falsos |

**Paralelización:** `S2/S3/S4` en ramas aisladas tras S1; `U1` paralela a S2; `U2` solo tras dictamen U1. Merge de backend USB al runtime **solo U4–U6**. Sprints USB pueden permanecer incubados tras el cierre de mejoras de biblioteca/DSP.

### 8.1 Batería mínima de pruebas por gate

- `testWave2BackendSelectionPolicy` (incluido en patch R0): never remote, permiso, UAC, driver healthy, opt-in de automático, no asumir bit-perfect.
- `testBackendTransition`: snapshot de cola/pista/posición/PAUSED, idempotencia, callback stale, rollback, reattach DAC y audio focus.
- `testSignalTruthNonTransport`: toda tarjeta de información no interactiva, click de selector no transporta, Apply confirma, Cancel revierte solo draft, `TalkBack` labels.
- `testPeq`: coeficientes vs referencia, headroom, ganancia 0, sample formats 16/24/32/float, 24/192, NaN, buffer underflow, thread safety.
- `testGapless`: fixture PCM conocido sin gap entre 2–4 tracks, con y sin DSP y con CUE.
- `testUsbDescriptorFuzz`: truncados, malformed lengths, altsetting inválido, sync feedback, short URB, detach during send, denial/cancellation.
- `testLibraryRoots`: permisos, `content://`, path traversal, no WhatsApp, rooted song, duplicados, escaneo 100k, cancel.
- `testWirelessCodecTruth`: ruta Android A2DP/LE confirmada frente a solicitada; sin codec negociado → `UNKNOWN`; dispositivo remoto nunca hereda LDAC local; evidencia declarada no se eleva a observada; sin bit-perfect inventado.
- `testOpenDecoderMatrix`: contenedor Ogg no implica Opus; M4A no implica ALAC; FFmpeg debe validar extractor; FLAC/WAV ruta Android prioritaria; ALAC/AIFF gate; no MQA/DSD/DoP.
- `testTagWriter`: formatos válidos/dañados, no escribir remoto, preview ≠ apply, rollback.
- Release smoke: Android 12/14/16, `normal`+`fdroid` variants, APK build, JVM unit, instrumentation, lint, Perfetto.

**GO para Michi USB Exclusive:** PCM íntegro en DAC objetivo y reloj verificado, sin root, no glitches al cambiar canciones/rate, hotplug seguro, consumo dentro de presupuesto acordado, respeto audio focus, retorno a Android controlado, selección real desde Signal Truth y Settings, cero regresiones de Remote/Michi Stream, licencia FLOSS verificada.

---

## 9. Matriz de acciones, propietarios lógicos y archivos

| Propósito | Archivos actuales | Archivos nuevos propuestos |
|---|---|---|
| Backend selection | `player/PlayerController.kt`, `player/AudioModeManager.kt`, `app/playback/PlaybackSessionManager.kt` | `player/wave2/Wave2BackendSelectionPolicy.kt` (R0), `Wave2BackendCoordinator.kt` (R1; sin adaptador runtime) |
| USB Android | `player/UsbDacManager.kt`, `AudioRouteObserver.kt` | `AndroidBitPerfectPolicy.kt`, tests de mixer/HAL |
| USB exclusive | no existe | `:usb-audio` `UsbDeviceCapabilityProbe`, `UsbExclusiveAudioBackend`, JNI/NDK |
| Signal Truth | `app/ui/screens/NowPlayingScreen.kt`, `app/playback/SignalTruthResolver.kt`, `player/SignalTruthTracker.kt` | `SignalTruthBackendSelector.kt`, `AudioBackendEvidence.kt` |
| DSP | `player/HeadphonePeqAudioProcessor.kt`, `ReplayGainAudioProcessor.kt` | `wave2/Wave2CrossfeedKernel.kt` (R1, incubado), `Wave2PeqResponseEstimator.kt` (R1, asesor), `Wave2AudioGraphPolicy.kt` (R1), `SampleRateConverter.kt` y `TpdfDither.kt` (pendientes) |
| Catálogo | `data/LocalMediaRepository.kt`, `SafMediaRepository.kt`, `MusicLibraryRepository.kt` | `StrictFolderRootsRepository.kt` (pendiente), `wave2/Wave2CueSheetParser.kt` (R1, sin integración de biblioteca), `TagWriteTransaction.kt` (pendiente) |
| UX | `app/ui/components/HeadphoneStudioSection.kt`, `UsbMixerStudioSection.kt`, `SettingsScreen.kt` | `app/ui/components/wave2/Wave2SignalTruthBackendSection.kt` (R2: muestra estado bluetooth de ruta efectiva cuando existe; sigue no interactivo), selector unificado y editor PEQ (pendientes) |
| Decodificación abierta y Bluetooth | `player/PlayerController.kt`, `app/ui/screens/NowPlayingScreen.kt`, `UsbDacManager.kt`, `AudioRouteStatus` | `player/wave2/Wave2CodecCapabilityPolicy.kt`, `Wave2WirelessSignalPolicy.kt` (R2), pruebas; adaptadores Media3 opcionales/FFmpeg y medidas reales (pendientes) |

Las rutas nuevas de esta tabla son **propuestas**, no están presentes salvo la clase de R0 introducida por el patch.

---

## 10. Protocolo obligatorio de parches acumulativos

**Concepto:** un único `WAVE2_CUMULATIVE_RN.patch` corresponde al **diff completo desde un baseline fijado** hasta la revisión RN; no se concatena textual ni se vuelve a aplicar si ya está incorporado. Cada nueva revisión reemplaza el snapshot acumulado, conserva cambios anteriores compatibles y registra qué se corrigió; su diff se regenera y se comprueba íntegramente.

1. Baseline inicial: `b963c820041c18d81609daef79b783047bce6aaf`; si HEAD difiere, **detener** aplicación sin `--reject` ni `--3way` automático; rebase con auditoría.
2. Auditor/implementador debe registrar `git status --short`, `git rev-parse HEAD`, `git diff --stat`, `git apply --check` antes de aplicar. No sobrescribir cambios locales desconocidos.
3. Ejecutar `git apply --check WAVE2_CUMULATIVE_R2.patch`; luego `git apply WAVE2_CUMULATIVE_R2.patch`; comprobar con `git diff --check`, Gradle tests, lint, build.
4. En revisión R1, regenerar **todo** el diff contra baseline desde la rama de trabajo que ya contiene R0; no escribir `R0 + parche R1` pegados. La carpeta conserva `WAVE2_CUMULATIVE_R1.patch` como versión vigente y R0 solo para auditoría histórica; mantener manifiesto de revisiones en este `.md`.
5. Si el patch RN ya se aplicó, no aplicar de nuevo. Para cambios en un árbol que ya contiene una revisión, usar patch delta distinto con nombre `WAVE2_DELTA_RN_FROM_RN-1.patch`, **o** regenerar una nueva acumulativa desde baseline limpio, sin mezclar modos.
6. Una revisión no se declara aprobada si solo pasó análisis estático: adjuntar logs CI, tests físicos y capturas de Signal Truth observando el DAC. Fallas reproducibles obligan a corrección, no a `TODO` sin fecha.
7. Cualquier modificación al ADR de DSD/bit-perfect requiere propuesta/justificación separada y aceptación explícita. Ni patch R0 ni el plan autorizan cambiar la política de producto por accidente.
8. No incluir código de terceros de `decent-player` sin atribución/licencias verificadas, ni blobs binarios/compilados en patch textual.

**Comandos de validación (Fish/Bash, desde raíz del repo):**

```sh
set -l BASE b963c820041c18d81609daef79b783047bce6aaf  # fish, si usas fish
# Para Bash: BASE=b963c820041c18d81609daef79b783047bce6aaf
git rev-parse HEAD
git status --short
git apply --check WAVE2_CUMULATIVE_R2.patch
git apply WAVE2_CUMULATIVE_R2.patch
git diff --check
./gradlew :player:testDebugUnitTest
./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug
```

> Si existe un patch R15/R16 local aún **no incorporado a `master`**, inventariarlo en preflight antes de aplicar. El baseline leído es `b963c82`; parches independientes pueden estar basados en un árbol diferente.

### Historial de revisiones

| Revisión | Fecha | Baseline | Alcance real del parche | Evidencia disponible |
|---|---|---|---|---|
| **W2-R0** | 2026-11-02 | `b963c82` | Plan maestro, contrato Kotlin puro backend y tests unitarios | `git apply --check` contra árbol temporal; Gradle pendiente |
| **W2-R1** | 2026-11-02 | `b963c82` | **Snapshot completo R0+R1**: coordinador de transiciones sandbox, descriptor USB, CUE parser, Crossfeed kernel, TPDF quantizer, PEQ response estimator, política de grafo, evidence y tarjeta de estado de backend en Signal Truth | 36 pruebas Kotlin aisladas PASS (incluye 10 R0), bytecode JVM compilado; **CI Gradle, compilación Android y hardware pendientes** |
| **W2-R2** | 2026-11-04 | `b963c82` | **Snapshot R0+R1+R2**: decisiones técnicas de decodificadores libres, contratos de codec/container/ruta Bluetooth, evidencia fail-closed y diagnóstico de ruta efectiva en Signal Truth | compilación JVM de contratos y 14/14 tests en arnés aislado; patch aplicación/inversión PASS; **no se han integrado FFmpeg/LDAC ni probado Gradle/Android** |

---

## 11. Fuentes primarias

Repositorio: <https://github.com/pitydah/michi-music-mobile>
Baseline: <https://github.com/pitydah/michi-music-mobile/commit/b963c820041c18d81609daef79b783047bce6aaf>
ADR vigente: <https://github.com/pitydah/michi-music-mobile/blob/master/docs/contracts/ADR-MOB-DSD-LEGACY.md>
PEQ: <https://github.com/pitydah/michi-music-mobile/blob/master/player/src/main/java/org/michimusic/player/HeadphonePeqAudioProcessor.kt>
USB Manager: <https://github.com/pitydah/michi-music-mobile/blob/master/player/src/main/java/org/michimusic/player/UsbDacManager.kt>
Signal Truth: <https://github.com/pitydah/michi-music-mobile/blob/master/app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt>
Android 14 mixer: <https://source.android.com/docs/core/audio/preferred-mixer-attr>
Android USB Host: <https://developer.android.com/develop/connectivity/usb/host>
Referente USBFS Media3: <https://github.com/Ma145/decent-player>
Guía integración referente: <https://github.com/Ma145/decent-player/blob/main/docs/libs/GETTING_STARTED.md>
Limitaciones referente: <https://github.com/Ma145/decent-player/blob/main/docs/libs/KNOWN_LIMITATIONS.md>

Bluetooth AOSP encoder (Sony): <https://android.googlesource.com/platform/external/libldac>
LDAC decoder experimental: <https://github.com/hegdi/libldacdec>
Media3 decoders/extractors: <https://developer.android.com/media/media3/exoplayer/supported-formats>
Android BLE Audio/LC3: <https://developer.android.com/develop/connectivity/bluetooth/ble-audio/overview>
BluetoothA2dp API/status: <https://android.googlesource.com/platform/packages/modules/Bluetooth/+/refs/heads/main/framework/java/android/bluetooth/BluetoothA2dp.java>
Licencias FFmpeg: <https://ffmpeg.org/legal.html>
Oboe: <https://github.com/google/oboe>

**Criterio de verdad:** ante conflicto entre documentación, código fuente, CI o medición física, prevalece la evidencia más directa, reciente y reproducible. No certificar soporte con una intención de diseño o un README desactualizado.

---

## 12. R1: implementación auditada y frontera de funcionalidad

### 12.1 Exactamente qué se desarrolló en R1

| Componente | Estado de integración R1 | Limite técnico |
|---|---|---|
| `Wave2BackendCoordinator.kt` | Kotlin real, con `Mutex`, transición prepare/commit/observe/rollback/safe-paused y `StateFlow` | **Sin `Wave2BackendSwitchPort` real**, no invocable desde la sesión; USB no se puede encender |
| `Wave2BackendSelectionPolicy.kt` | R0 conservado y extendido con `violationsWithElapsed` | El tiempo audible lo debe aportar una autoridad observada; no usar wall-clock como muestra |
| `Wave2UsbDescriptorProbe.kt` | Parser puro de descriptores, checks de límites, alternates y endpoints isócronos OUT | **Candidato ≠ UAC interoperable**; no lee USBFS ni negocia reloj, frecuencia o formato |
| `Wave2SignalEvidence.kt` | Tipos de evidencia solicitada/configurada/observada/verificada, con ID de traza y frescura | La política actual no permite claim bit-perfect (ADR D-03 no revisado) |
| `Wave2CrossfeedKernel.kt` | Filtro estéreo de baja frecuencia con normalización y bypass idéntico | No es un Media3 AudioProcessor ni está en `MichiPlaybackService` |
| `Wave2PeqResponseEstimator.kt` | Modelo respuesta biquad sobre malla logarítmica para recomendar headroom | **Estimación no es límite matemático**: no sustituir el techo conservador del PEQ hasta certificación |
| `Wave2CueSheetParser.kt` | Parser defensivo CUE metadata, INDEX 00/01, varios FILE, controles de traversal | Sin resolver SAF, sin persistencia de pistas virtuales ni reproducción segmentada |
| `Wave2TpdfQuantizer.kt` | Cuantizador TPDF PCM float → 16/24 bit reproducible y con límites explícitos | No es Media3 AudioProcessor, no se aplica en producción y jamás en bit-perfect |
| `Wave2AudioGraphPolicy.kt` | Rechaza mezclas bit-perfect incompatibles; planifica orden lógico distinto para local, Stream y host remoto | No construye ni conmuta el grafo real |
| `Wave2SignalTruthBackendSection.kt` | Panel real de visibilidad en diálogo Signal Truth, muestra Android disponible y Michi USB en investigación | **Solo lectura en R1**: no hay callback a backend real; selección directa USB queda pendiente de U4-U5 |

### 12.2 Deuda técnica registrada (no bloquear evidencia)

- **P0: conexión runtime**: implementar `Wave2BackendSwitchPort` verdadero, con un único owner de ExoPlayer, snapshot atómico, seek, bloqueo de eventos tardíos, rollback real y pruebas Android. Hasta entonces no instanciar el coordinador de pruebas en producción.
- **P0: USB sandbox**: descriptor scanner de R1 nunca concede permisos USB ni infiere compatibilidad completa. Primero auditar UAC1/2, isochronous USBFS y API/SELinux kernel. Un driver que pasa descriptores pero no consigue lease debe fallar cerrado.
- **P0: Surface interactiva de Signal Truth**: solamente activar `onRequestBackend()` cuando el runtime tiene port comprobado y observabilidad. No habilitar radio de USB en un prototipo desconectado; no mandar nunca comandos de transporte al hacer click en tarjetas.
- **P1: Crossfeed**: envolver kernel en AudioProcessor de Media3 con route gate por buffer, control DSP only, smoothing de encendido/apagado, presets explícitos, perfil persistido, real-time budget y tests de PCM16/24/32/float. Nunca cruzar RTP tap.
- **P1: CUE**: resolver únicamente URIs bajo grants SAF, sin inferir permisos por nombres; tratar PREGAP, INDEX 00/01, cada FILE, encoding y pistas virtuales sin duplicar audio físico. Garantizar salida gapless mediante sample offsets verificables.
- **P1: PEQ**: comparar estimador con peak real/numérico y filtro IIR; su recomendación de preamp NO constituye guarantee. Conservar `peqHeadroomDb` original hasta oráculo conservador probado.
- **P1: ALAC/AIFF + SRC/dither**: no exponer soportes no certificados; probar decoders y DSP ordenados con medidores y clip counters.
- **P2: Tagging y carpeta estricta**: transacciones SAF, backup/rollback y política explícita de grants; ningún editor puede alterar archivos fuera de la selección.

### 12.3 Pruebas ejecutadas al construir R1

- `kotlinc` sobre archivos Wave 2 R1, usando una clase `PeqBand` stub de compilación aislada para sustituir el enlace Android del repositorio; incluye coroutines Core JVM.
- 36 tests del contrato R0 y R1 bajo runner JVM local que imita anotaciones `org.junit`: **36 PASS, 0 FAIL**. Este runner **NO sustituye JUnit/Gradle** y no prueba integración Android.
- Antes de distribuir, comprobar `git apply --check` en carpeta git temporal vacía, revisar nombres de archivos/paths y sintaxis de hunks; registrar SHA-256 del parche como artefacto.
- **NO EJECUTADO:** build real `./gradlew`, pruebas unitarias de Android, instrumentation, capturas de PCM, DAC USB físico, rendimiento, comprobación de UI Compose real. Sus resultados no pueden marcarse PASS.

### 12.4 Medición honesta de avance

El alcance de Wave 2 sigue dividido en dos indicadores: *madurez heredada* (~30%, estimación previa, sin certificación física global) y *funcionalidad nueva de Wave 2 integrada en producción* (aprox. 0% en R1). R1 mejora sustancialmente la **preparación verificable** y añade una sección visible de diagnóstico, pero no habilita USB, CUE, Crossfeed, dither ni bit-perfect. No inferir progreso de audio de la cantidad de clases, líneas, archivos o tests aislados.

### 12.5 Protocolo de entrega de un patch acumulativo

`WAVE2_CUMULATIVE_R1.patch` es el snapshot íntegro desde baseline `b963c82`. **No aplicar R0 antes de R1**; no combinar con R16/M60 no incorporados a baseline sin preflight. Si la rama ya contiene R0, generar un delta `WAVE2_DELTA_R1_FROM_R0.patch` o rebase manual, nunca reaplicar R0. El documento maestro actualizado está embebido dentro del patch; se entrega también como `.md` separado para auditoría.

Comandos recomendados (Fish):

```fish
set BASE b963c820041c18d81609daef79b783047bce6aaf
test (git rev-parse HEAD) = $BASE; or begin; echo 'BASELINE NO COINCIDE, NO APLICAR'; exit 2; end
git status --short
git apply --check WAVE2_CUMULATIVE_R2.patch; or exit 3
git apply WAVE2_CUMULATIVE_R2.patch; or exit 4
git diff --check
./gradlew :player:testDebugUnitTest :app:assembleNormalDebug :app:assembleFdroidDebug
```


### 12.6 Seguridad adicional de R1

- El coordinador exige observación efectiva del backend y preservación de pista, cola, endpoint, transporte y posición; el rollback valida también el snapshot antes de declararse exitoso. Si no logra recuperar salida segura, publica `SAFE_PAUSED` y **no escoge altavoz automáticamente**. El port nativo sigue pendiente de pruebas de interacciones reales.
- La exploración UAC solo retorna una lista de candidatos de interfaz/altsetting/endpoint OUT; no sustituye la enumeración `UsbManager` ni implica capacidad PCM o exclusividad. El parser tiene pruebas de entradas malformadas y fuzz breve con semilla determinista.
- `Wave2AudioGraphPolicy` distingue `remoteHostOwnsDecoder` de un Michi Stream con RTP local. En host remoto el plan de audio local es vacío. En Stream termina en `NETWORK_SINK`, sin filtros personales, SRC ni dither locales. En teléfono local permite PEQ/crossfeed después de RTP tap.
- El kernel TPDF no debe insertarse hasta demostrar una reducción efectiva de profundidad PCM. Prohibido aplicar dither a PCM entero sin conversión, incluso con la opción de UI activada.
- `scripts/wave2_preflight.fish` documenta un control estricto de baseline, árbol limpio y `git apply --check`; se instala con R1 para revisiones futuras.

### 12.7 Gates que bloquean el cierre integral de Wave 2

**No declarar '100% integrado' hasta que:** (a) bibliotecas ALAC/AIFF y gapless verificadas por fixtures; (b) PEQ numérico y Crossfeed activos con bypass probado; (c) dither/SRC con mapeo de formatos y pruebas espectrales; (d) SAF raíces estrictas, CUE y tagging con transacciones; (e) backend USB exclusivo UAC con permisos, URBs, reloj, hotplug y bit-perfect medido cuando corresponda; (f) selector de Signal Truth capaz de solicitar el cambio real sin tocar transporte, coherente con Settings; (g) CI y pruebas físicas Android/DAC sobre matriz documentada; y (h) revisión ADR para cualquier claim de bit-perfect. Los kernels y contratos R1 no satisfacen por sí solos esos gates.


---

## 13. R2 — Integración incremental de códecs abiertos y Bluetooth Truth

**Implementado en el snapshot acumulativo R2:**

- `Wave2CodecCapabilityPolicy`: modelo puro sin dependencias nativas. Separa extensión de contenedor/códec y ruta propuesta, marca fuera de alcance MQA, DSF/DFF/DoP; M4A/Ogg no implican ALAC/Opus. `platformCandidateAvailable` es expectativa de plataforma, **no certificación de formato**.
- `Wave2WirelessSignalPolicy`: etiquetas de A2DP/LE/USB/no verificado/host remoto con evidencia tipada `NONE`, `USER_DECLARED`, `SYSTEM_NEGOTIATED`, `EXTERNAL_MEASURED`. El sistema restringe la información oficial de códec; la política R2 **nunca adivina LDAC ni LC3**.
- `Wave2SignalTruthBackendSection` (Compose): lectura de `UsbDacManager.routeStatus` ya existente, mapea solo `Confirmed`/`RoutedElsewhere` a ruta efectiva. Muestra transporte y codec no observable cuando corresponda. No cambia la canción ni el motor.
- `Wave2R2CodecAndWirelessTest`: 14 casos JUnit de clasificación, discriminación, falsos positivos Bluetooth, evidencia y remoto. Compilación pura Kotlin y ejecución aislada cuando se provea un arnés de pruebas.

**No desarrollado por R2:** decoder libFLAC/libopus propio, extensión Media3 FFmpeg, JNI Oboe, encoder/decoder LDAC, control de codec A2DP, captura codec negociado en el teléfono, reproducción USBFS PCM, integración Crossfeed al sink, certificación Android/CI. El objetivo de integración completa **NO se puede declarar alcanzado**.

**Arquitectura de fallback a implementar en W2-W2 (no en R2):**

```text
Track URI + extractor candidato
   → Media3 extractor efectivo (señal observada)
   → DecoderSelectionPolicy (plataforma primero, adaptador opcional solo si certificado)
   → PCM format + Signal Truth layer DECODED
   → AudioGraphPlanner (no contaminar Michi Stream)
   → ANDROID_MEDIA3 / futuro USB_EXCLUSIVE
   → RouteObserver (A2DP/LE observada, codec negociado DESCONOCIDO por defecto)
```

**Criterio de seguridad:** ningún cambio a AudioTrack de producción, permisos, gradle, codec negociado, source URI, queue ni callbacks de transporte por el módulo Bluetooth. La UI no pide permisos adicionales ni muestra selectores de codec no implementados.

**Procedimiento de aplicación:** aplicar **solo** `WAVE2_CUMULATIVE_R2.patch` a un checkout limpio del commit fijado (`b963c82`). R0 y R1 son históricos. Si el checkout ya contiene R1, NO aplicar la acumulativa R2 encima; rebasar o construir el delta R1→R2 desde las fuentes validadas. Antes de merge: `./gradlew :player:testDebugUnitTest :app:assembleNormalDebug :app:assembleFdroidDebug`, luego lint + pruebas instrumentadas de Signal Truth/route y captura real A2DP/LE/USB.

**Estado de cierre:** R2 es ampliación de investigación + contratos + superficie de observabilidad. Las capacidades centrales de Wave 2 siguen abiertas, según los gates de las secciones 8 y 12. No extrapolar porcentaje de integración a partir de número de archivos/líneas.


---

## 14. W2-R3 — Crossfeed PCM local conectado a producción (incremento funcional)

**Alcance entregado por el parche acumulativo R3:** R0 + R1 + R2 + implementación concreta del `Wave2CrossfeedAudioProcessor`, conexión a la sesión Media3, opt-in persistente en Headphone Studio y estado de aplicación por buffers en Signal Truth. Este bloque pasa de algoritmo aislado a funcionalidad **diseñada para el runtime**, pero sigue pendiente el gate Gradle e instrumentación Android antes de marcarse CERTIFIED.

### 14.1 Cadena real, orden e invariantes

```text
Reproductor Media3 / PCM decodificado
      -> ReplayGainAudioProcessor / preamp protegido
      -> RtpPcmAudioTap               [PCM de Michi Stream capturado aquí]
      -> HeadphonePeqAudioProcessor  [solo teléfono, perfil habilitado y ruta confirmada]
      -> Wave2CrossfeedAudioProcessor [NUEVO: PCM estéreo local, toggle independiente]
      -> AudioTrack / Android HAL
```

`Wave2CrossfeedAudioProcessor` no altera el RTP ni altera la sesión remota. Se instala después de `RtpPcmAudioTap`. El gate de seguridad comparte la condición existente de `headphonePeqEligible` y además exige que la autoridad sea `local_phone` y que RTP no esté activo. Por tanto **Crossfeed solo se aplica cuando el perfil personal está habilitado, la ruta USB/cableada está confirmada con su timestamp y el modo de audio es DSP**. El toggle Crossfeed opt-in es independiente del contenido de las seis bandas del PEQ y persiste en `michi_headphone_profiles_v1` bajo `wave2_crossfeed_enabled`.

**Técnica:** kernel de paso bajo ~650 Hz y mezcla contralateral del 15 %, con ganancia normalizada `1/(1+mix)`, sin buffers allocados por frame. Soporta PCM16, PCM24, PCM32 y PCM float con 1..8 canales negociables, aunque **solo procesa estéreo de dos canales**; mono y multicanal se copian sin modificar. El bypass (perfil deshabilitado / ruta revocada / remoto / modo transparente / no estéreo) copia los bytes exactamente. Reinicio IIR en `flush()` y al perder el gate. El procesador comprueba el gate al iniciar cada buffer y cada 64 frames como máximo; el retardo máximo de revocación es ~1,45 ms a 44,1 kHz, sin depender exclusivamente de la UI. Los buffers se completan íntegros y su tamaño coincide con el original.

**Evidencia Signal Truth:** los datos `crossfeedActive`/`crossfeedFramesProcessed` se toman del procesamiento observado (`isApplied`, contador del propio DSP), no del valor guardado del switch. Nunca se atribuyen al host remoto o al receptor Michi Stream. Los indicadores de bit-perfect permanecen **no verificados** (D-03).

### 14.2 Archivos modificados

- `player/src/main/java/org/michimusic/player/wave2/Wave2CrossfeedKernel.kt`: procesamiento frame a frame sin objetos temporales.
- `player/src/main/java/org/michimusic/player/wave2/Wave2CrossfeedAudioProcessor.kt` **nuevo**: procesador Media3 de PCM con route gate y bypass exacto.
- `player/src/main/java/org/michimusic/player/MichiPlaybackService.kt`: integración después de RTP y PEQ; collector de preferencias y autoridad ya existente.
- `player/src/main/java/org/michimusic/player/HeadphoneProfileStore.kt`: estado y persistencia de opt-in de Crossfeed.
- `player/src/main/java/org/michimusic/player/PlayerDependencies.kt`: referencia a procesador y limpieza al cerrar servicio.
- `app/src/main/java/org/michimusic/mobile/ui/components/HeadphoneStudioSection.kt`: interruptor, explicación y `testTag` accesible.
- `core/src/main/java/org/michimusic/core/models/AudioProcessingModels.kt`: campos nuevos con defaults para preservar serialización.
- `player/src/main/java/org/michimusic/player/SignalTruthTracker.kt`: telemetría por buffer de Crossfeed.
- `app/src/main/java/org/michimusic/mobile/playback/SignalTruthResolver.kt`: cadena Signal Truth añade Crossfeed solo local cuando hay evidencia.
- `player/src/test/java/org/michimusic/player/wave2/Wave2CrossfeedAudioProcessorTest.kt` **nuevo**: 12 escenarios con PCM y gating.

### 14.3 Gates ejecutados y pendientes

| Gate | Evidencia R3 | Estado |
|---|---|---|
| Compilación Kotlin aislada del procesador Media3 con stubs de interfaz de prueba | `kotlinc` + JDK de pruebas | PASS con **stubs**, NO equivale a Gradle Media3 real |
| Pruebas unitarias del processor/kernellocal | 12/12 ejecutadas en arnés JVM con stubs | PASS aislado |
| Aplicación y reversión del parche sobre fixture de baseline | `git apply --check`, `git apply -R --check` | PASS de estructura; confirmar en checkout real |
| `./gradlew :player:testDebugUnitTest` | No ejecutado aquí (sin checkout completo y Android SDK) | **OPEN** |
| `./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug` | No ejecutado aquí | **OPEN** |
| Instrumentación de hotplug, PAUSED, PCM, transporte remoto y 2 DAC físicos | No ejecutado aquí | **OPEN** |
| Comparación numérica de DSP/latencia y presupuesto de CPU | No ejecutado aquí | **OPEN** |

**No declarar Wave 2 completo tras R3.** El controlador exclusivo USBFS no transmite PCM, el selector USB en Signal Truth sigue bloqueado, la biblioteca CUE no incorpora pistas virtuales, y no existen extensiones FFmpeg nativas instaladas. Al terminar el gate Gradle/Android, promover Crossfeed local a VERIFIED; antes, marcarlo *integrado en código / pendiente de certificación*.

### 14.4 Próximo sprint R4 y riesgos

1. Reproducir Crossfeed físicamente y construir oráculo PCM para cada encoding, cambios de sample-rate, pause/seek y reconexión.
2. Incorporar una matriz de latencia y CPU para evitar caída de frames, procesar en el hilo correcto y certificar compatibilidad con Media3 1.6.1.
3. Implementar un adaptador real de `Wave2BackendSwitchPort` para Android **solo cuando** se pueda garantizar que ninguna transición cambie la cola, pista, estado y posición; mantener la selección de USB exclusiva deshabilitada hasta que exista un backend físico certificado.
4. Laboratorio USB Host: permiso, descriptor íntegro, negociación de altsetting, clock, URBs y recuperación; auditoría de LGPL/MIT/Apache del código externo antes de reutilizar componentes.
5. Parser CUE a pistas virtuales, raíz SAF estricta y decoder fallback en ramas separadas; sin introducir regresiones de F-Droid.

**Protocolo de uso acumulativo:** aplicar **solo** `WAVE2_CUMULATIVE_R3.patch` en un checkout limpio de `b963c820041c18d81609daef79b783047bce6aaf`, nunca R0/R1/R2 antes de R3. Si el checkout ya recibió R2, generar exclusivamente el delta R2→R3 después de verificar la rama. `wave2_preflight.fish` mantiene guard de HEAD, árbol limpio y `git apply --check`.


---

## 15. W2-R4 — Diagnóstico USB Host verificable + Crossfeed configurable

**Fecha:** 2026-11-04 · **Entrega:** `WAVE2_CUMULATIVE_R4.patch` + este `.md` R4. Es un diff **acumulativo** contra el baseline de GitHub `b963c820041c18d81609daef79b783047bce6aaf`. R4 sustituye R3; nunca aplicar ambos en secuencia. Los archivos nuevos son parte de `:player` y `:app`; no crean un segundo reproductor ni modifican las dependencias Gradle.

### 15.1 Objetivo y decisiones del incremento

La prioridad de R4 es entregar un bloque funcional de bajo riesgo: **observar dispositivos físicos USB desde Android sin abrirlos** y ampliar la **personalización Crossfeed ya conectada a PCM local**. Se evita desarrollar una falsa selección USB exclusiva antes de tener un backend funcional. Wave 2 se mantiene bajo las políticas D-03 y D-02; **MQA y DSD/DoP siguen excluidos**.

| Requisito R4 | Implementación verificable | Límite / evidencia pendiente |
|---|---|---|
| Inventariar USB Host | `Wave2UsbHostSurvey` lee `UsbManager.deviceList`, interfaces, alternate settings, endpoints y `hasPermission` | Ni opens, URB, permiso solicitado, reloj, ni PCM al DAC |
| Reconocer USB Audio Class | `Wave2UsbHostClassifier` distingue AudioStreaming, protocolo 0x20/UAC2 *anunciado*, endpoints isócronos de salida | No certifica compatibilidad UAC2; descriptor incompleto o mal anunciado puede inducir falsos negativos |
| Mostrar evidencia en Signal Truth | `Wave2SignalTruthBackendSection` exhibe candidatos, VID/PID y estado de permiso; botón **Actualizar** | No promueve `AudioBackend.MICHI_USB_EXCLUSIVE` a disponible ni cambia motor |
| No bloquear UI | Inspección en `Dispatchers.Default` con `LaunchedEffect`, no en la composición | Validar tiempos de consulta USB en hardware real |
| Volumen de inspección | Máx. 32 dispositivos, 64 interfaces por dispositivo y 32 endpoints por interfaz | El límite acota CPU/memoria; truncamiento de dispositivos extremos debe documentarse |
| Crossfeed regulable | Ajuste persistente `crossfeedAmount` 0–0,30, slider 0–30%, opt-in independiente | Auditar estabilidad perceptual, picos y respuesta subjetiva en hardware |
| Evitar clicks por cambios en caliente | `Wave2CrossfeedKernel.setAmount()` interpola intensidad en ~10ms sin reconstruir filtros | No sustituye prueba real de artefactos transitorios ni del DSP Media3 completo |
| Bypass a intensidad cero | `Wave2CrossfeedAudioProcessor` copia PCM byte-exacto si disabled, no autorizado o cantidad cero | Solo la cadena Android/USB completa permite afirmar fidelidad física |

### 15.2 Contrato del inventario USB: sin root, sin permisos invasivos

```text
Signal Truth (Mobile, reproducción local)
  └── Componente Wave2SignalTruthBackendSection
      ├── Android Audio / Media3 [actual]
      ├── Michi USB Audio Exclusive [NO IMPLEMENTADO, NO seleccionable]
      └── Inventario USB Host · Actualizar
          └── [Dispatchers.Default]
              └── Wave2UsbHostSurvey(Context)
                  └── UsbManager.deviceList (sin UsbDeviceConnection)
                      ├── USB_CLASS_AUDIO / SUBCLASS_AUDIOSTREAMING
                      ├── protocol == 0x20 [solo declaración de interfaz UAC2]
                      ├── endpoint.type == ISO && endpoint.direction == OUT
                      └── manager.hasPermission(device)
```

**NO hacer:** abrir USB sin permiso, reclamar una interfaz, autoiniciar audio, generar un `UsbDeviceConnection` en la pantalla, solicitar permiso al ver Signal Truth, imprimir nombres del usuario o bytes de descriptores en logs remotos, mostrar sample-rate soportados no confirmados. VID/PID son datos técnicos efímeros; no se guardan en preferencias. El dispositivo detectado es un **candidato**; `hasIsoOutCandidate` jamás equivale a backend exclusivo válido ni bit-perfect. Si `UsbManager` es nulo, retorna `hostApiAvailable=false`; si hay error de seguridad/runtime, se presenta explicación y no información inventada.

**Autoridad:** la inspección no participa en `PlaybackSessionManager` ni `PlayerController`, por tanto no cambia pista, cola, posición, pause o endpoint. La sección se oculta a host remoto/Michi Stream y no atribuye observaciones locales a ellos. La lectura de `UsbDacManager.routeStatus` determina la ruta Android observable, no prueba que el dispositivo aparezca como endpoint USB exclusiva.

**Próximo laboratorio UAC:** identificación completa del altsetting y clock source en descriptores class-specific, permiso explícito, disputa con kernel/HAL, monitor de hotplug/focus, construcción de `UsbAudioSession` con single-flight, ring buffer y callback isócrono seguro, verificación de PCM y tiempos por hardware. Ninguna parte se marca implementada en R4.

### 15.3 Crossfeed — nuevo contrato de intensidad y reactividad

- **Dominio de control:** `HeadphoneProfileState.crossfeedAmount: Float` con valor inicial 0,15 y rango 0,00–0,30. El booleano `crossfeedEnabled` sigue siendo opt-in explícito. La opción no se autoactiva al insertar auriculares.
- **Persistencia:** SharedPreferences `wave2_crossfeed_amount`; el slider actualiza estado durante el arrastre sin I/O de preferencias por cada movimiento, y `onValueChangeFinished` persiste el snapshot. Los valores `NaN`/infinitos se rechazan o normalizan en carga; ningún float no finito alcanza el kernel.
- **Procesamiento:** `Wave2CrossfeedAudioProcessor.Request` agrupa enable/route gate/amount como un snapshot publicado `@Volatile`. `Wave2CrossfeedKernel` aplica un smoothing exponencial de unos 10ms, sin nuevos arrays ni locks en el bucle por muestra.
- **Bypass:** `amount == 0`, ruta revocada, mono/multicanal o modo TRANSPARENT vuelven a un simple `ByteBuffer.put` bit-exacto; no aplicar dither ni upsampling como efecto colateral.
- **Signal Truth:** el valor del slider expresa preferencia (`CONFIGURED`); la evidencia de aplicación continúa dependiendo de `crossfeed.isApplied` y frames procesados, jamás de `crossfeedEnabled`.
- **Host / Michi Stream:** la cadena permanece `ReplayGain -> RTP TAP -> PEQ -> Crossfeed -> AudioTrack`; PCM enviado por RTP se captura **antes** del Crossfeed. Si `outputAuthority` es remoto o el tap RTP está activo, el gate rechaza processing.

### 15.4 Pruebas R4 y puertas de certificación

| Comprobación | Resultado observado en esta preparación | Nivel de evidencia |
|---|---|---|
| 12 casos R3 de PCM / bypass / gate, repetidos en R4 | PASS 12/12 | `kotlinc` JVM con stubs Media3 |
| 4 pruebas nuevas de intensidad, bypass y memoria IIR | PASS 4/4 | JVM con stubs |
| 7 pruebas nuevas del clasificador USB Host | PASS 7/7 | JVM puro |
| Compilación Kotlin del adaptador Android USB Host | PASS con stubs de API UsbManager/Context | Compilación sintáctica aislada, no Android SDK real |
| `git diff --check` y coherencia acumulativa | A ejecutar antes de publicación | Estructural |
| `./gradlew :player:testDebugUnitTest` | NO EJECUTADO | Requiere checkout completo y Android SDK |
| `./gradlew :app:assembleNormalDebug :app:assembleFdroidDebug` | NO EJECUTADO | Requiere checkout completo y Android SDK |
| Lint y pruebas Compose de Signal Truth | NO EJECUTADAS | Requiere CI/emulador |
| UAC2 PCM real, latencia, XRUN, bit-perfect DAC físico | NO IMPLEMENTADO | Bloqueante de USB exclusive |

**Importante sobre la validez del parche:** los diffs se producen a partir de un fixture parcial que reconstruye las secciones modificadas del baseline; se verificó compatibilidad con los fragmentos consultados de GitHub. **No equivale a aplicar R4 en un clon completo certificado**, por lo que el preflight local `git apply --check` en un checkout limpio es puerta obligatoria antes de hacer merge. Nunca recurrir a `git apply --reject`/`--3way` para ocultar divergencias.

### 15.5 Métrica de avance del producto (heurística, ponderada)

Se mantiene la matriz de doce subsistemas del informe previo y los mismos pesos: 12% formatos, 8% gapless, 12% PEQ, 6% Crossfeed, 8% dither/SRC, 8% SAF, 5% CUE, 5% etiquetas, 6% Android bit-perfect, 15% USB exclusive, 9% Coordinator/Truth y 6% QA/privacidad.

| Área R4 | Peso | Madurez estimada con R4 | Notas |
|---|---:|---:|---|
| Formatos lossless y Hi-Res | 12% | 52% | Heredado, sin decoder adicional |
| Gapless | 8% | 65% | Pendiente certificación física |
| PEQ/headroom | 12% | 81% | Sin cambios estructurales |
| Crossfeed | 6% | 65% | Motor cableado + slider, sin CI real |
| Dither/SRC | 8% | 8% | Kernel TPDF aislado; SRC pendiente |
| SAF estricto | 8% | 35% | Pendiente raíz autorizada |
| CUE | 5% | 20% | Parser sin integración biblioteca |
| Tagging | 5% | 0% | Pendiente |
| Android bit-perfect | 6% | 10% | Sin certificación |
| USB exclusive | 15% | 8% | Inventario real, sin motor UAC/JNI |
| Coordinator/Signal Truth | 9% | 38% | Diagnóstico nuevo, selector exclusivo sin habilitar |
| Privacidad/QA | 6% | 50% | Sin nuevas pruebas integrales |
| **Total** | **100%** | **~37,7%** | **Heurístico, no cobertura, ni releases** |

Cálculo: `SUMA(peso × madurez / 100) = 37,72% ≈ 37,7%` con los valores mostrados. **Nuevas funciones validadas físicamente: 0**. El indicador de integración real permanece condicionado a los gates del apartado 15.4; un detector USB no es un controlador de audio.

### 15.6 Ruta de cierre posterior a R4

1. `R4-GATE`: ejecutar compilación Gradle y testes del checkout real; corregir cualquier referencia rota o dependencia antes de continuar. Certificar Crossfeed en Android API31–36, dos DAC y un cableado de prueba; actualizar Signal Truth si la telemetría difiere de buffers reales.
2. `USB-02b`: acceso USB Host con solicitud de permisos explícita y segura (solo laboratorio), parsing exhaustivo de clock, terminal links, alternate setting, feedback y formatos UAC; registrar evidencia negativa también.
3. `USB-03/04`: implementar driver exclusivo C++/JNI con UAC2 PCM verificado, USB lease, single-flight, backpressure, cancelación/closing y `AudioSink` Media3 sin duplicar estado de sesión. **No habilitar selector real** antes del gate físico.
4. `AUDIO-W2`: integrar CUE virtual tracks + escaneo estricto SAF, certificación ALAC/AIFF, TPDF solo en cuantización auténtica, crossfeed+PEQ simultáneos y pruebas gapless/latencia/batería.
5. `W2-CLOSE`: auditoría de privacidad/F-Droid, regresiones RTP y control remoto, certificación de bit-perfect solo con evidencia nueva y ADR revisada; consolidar la acumulativa canónica.

**Protocolo de aplicación:** antes de aplicar, en un clon completo y limpio del commit `b963c820041c18d81609daef79b783047bce6aaf`, ejecutar `git status --short` (debe estar vacío), `git rev-parse HEAD` (debe coincidir) y `git apply --check /ruta/WAVE2_CUMULATIVE_R4.patch`. Solo entonces `git apply /ruta/WAVE2_CUMULATIVE_R4.patch`. El script `scripts/wave2_preflight.fish` se instala con el propio parche y puede usarse en revisiones posteriores; no se supone que ya existe antes de R4. Si hay parches UI2/otros sprints aplicados, rebasar conscientemente y construir un delta específico. Nunca combinar varias acumulativas.
