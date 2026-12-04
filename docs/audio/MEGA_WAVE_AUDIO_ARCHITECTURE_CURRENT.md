# Michi Music Mobile · Mega Wave — contrato VIGENTE de arquitectura de audio (R20)

**Fecha:** 2026-11-21 · **Base fija:** `master@ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`.
**Estado:** CÓDIGO CANDIDATO. **No existe certificación Android E2E, DAC físico ni bit-perfect de este parche.**
**Autoridad documental:** el Super Plan Master R20 almacenado junto al parche en Google Drive; el historial de R0–R18 es informativo y no sustituye esta tabla.
**Regla operativa:** aplicar **solo** el parche acumulativo R20 sobre la base exacta y limpia; nunca encadenar R17/R18/R19/R20. Nunca modificar GitHub durante la preparación/auditoría de Drive.

## 1. Frontera de responsabilidad (contrato de alcance)

INCLUIDO: motor de reproducción local Media3, cola e identidad de ocurrencia cuando determinan el audio; reproducción, play/pause/seek, foco/rutas/noisy/hotplug; decodificación y formatos de audio; PCM DSP (ReplayGain, PEQ, Crossfeed, dither, SRC, gapless); USB Host/UAC/USBFS y salida exclusiva **experimental no elegible**; audio de Michi Stream/RTP y arbitraje de autoridad; Signal Truth como verdad del recorrido audible, su evidencia y controles rápidos; pruebas, privacidad y accesibilidad de esas superficies.

METADATOS INCLUIDOS **solo como insumos para audio**: sample rate, bit depth, codec/containers, canales, duración, encoder delay/padding, ReplayGain, marcadores CUE, ID de pista/fuente/cola para ownership y provenance. Las rutas `PlaybackMediaMetadata`, `LibraryProvider`, `MichiMediaLibrarySessionCallback` se intervienen exclusivamente en lo necesario para reproducir correctamente y observar el audio. **Esto no autoriza reescribir el catálogo ni la edición global de etiquetas**.

FUERA DE ALCANCE: Artist Enrichment, biografías, imágenes de artista, artwork editorial, letras, scraping, MusicBrainz externo, autocompletado, tagging masivo, organización general del catálogo, recomendaciones, búsqueda y enriquecimiento de álbumes. Se trabajan en planes y parches independientes. Si un componente compartido necesita un cambio, registrar dependencia, propietario y archivo afectado; no absorber su roadmap en Mega Wave.

## 2. Un solo motor, una sola autoridad

```text
Biblioteca / selección de pista / cola (identidad de ocurrencia)
  -> MichiPlaybackService / PlayerController (Media3; propietario de play/pause/seek)
  -> Decodificador Media3 -> PCM + formato confirmado (cuando disponible)
  -> ReplayGain -> RTP TAP de Michi Stream [solo si corresponde a owner remoto RTP]
  -> PEQ local -> Crossfeed local -> salida Android AudioTrack
                   \-> evidencia por capa y por época para Signal Truth

Ramas aisladas NO instaladas: SRC opcional, stitcher gapless, cuantizador TPDF.
Rama alternativa NO ELEGIBLE: USB Exclusive con AudioOutputProvider/USBFS/UAC; no ejecutar
conmutación real ni prometer reloj DAC, PCM audible, bit-perfect o tasa física medida.
```

El diagrama es una **referencia del diseño candidato**. Exige revalidación en Android real y verificar el orden DSP efectivo; un grafo inferido no constituye evidencia. La ruta RTP no debe atribuír a móvil el DAC del receptor, ni permitir dos endpoints audibles. Signal Truth debe distinguir claramente `CONFIGURED`, `APPLIED` con receipt, `OBSERVED`, `DECLARED`, `UNKNOWN`, `STALE` y `REVOKED` conforme a sus contratos reales; no elevar una configuración a medición física.

## 3. Inventario de capacidades y estado de verdad

| ID | Componente / archivos principales | Evidencia actual | Estado **máximo** permitido | Cierre pendiente |
|---|---|---|---|---|
| AUDIO-01 | `MichiPlaybackService`, `PlayerController`, `AudioRouteObserver` | Lógica Play/pause y ruta candidata | `WIRED_CANDIDATE` | Compilación y hot-unplug real; Play explícito tras quitar DAC |
| AUDIO-02 | `ReplayGainAudioProcessor`, `HeadphonePeqAudioProcessor` (upstream), `HeadphoneProfileStore` | PCM DSP encadenado en fuente candidata | `WIRED_CANDIDATE` | Formatos, ruta, headroom, neutralidad y efectos simultáneos Android |
| AUDIO-03 | `Wave2CrossfeedAudioProcessor`, `Wave2CrossfeedKernel` | Mencionado en cadena productiva de R18 | `WIRED_CANDIDATE` | Tests reales de PCM/focus/remote y presupuestos CPU |
| AUDIO-04 | `SignalTruthTracker`, `SignalTruthResolver`, `SignalTruthGraphProjector`, `SignalTruthMobileSheet` | Modelo, UI, policies y tests aislados | `WIRED_CANDIDATE` | Correlación observada E2E pista-época-formato-salida, control rápido confirmado |
| AUDIO-05 | `RtpPcmAudioTap`, `RtpAudioSender`, `PlaybackSessionManager` | Audio RTP y fences de owner candidato | `WIRED_CANDIDATE` | Recepción/ACK/latencia, fin de stream, handoff real sin audio doble |
| AUDIO-06 | `Wave2Cue*`, `LibraryProvider`, `PlaybackMediaMetadata` | Pistas virtuales/cola/conversión con pruebas locales | `WIRED_CANDIDATE` | Prueba álbum real, múltiples pistas/seek, restauración y fallos de origen |
| AUDIO-07 | `Wave2SincPcmResampler`, `Wave2OptionalPcmSrcAudioProcessor` | JVM/stubs; no instalado en cadena principal | `CODED_ISOLATED` | Opt-in con un solo owner, selectividad y receipt antes de marcar aplicado |
| AUDIO-08 | `Wave2GaplessPcmStitcher` | JVM aislada; no reemplaza gapless nativo de Media3 | `CODED_ISOLATED` | Política única de priming/padding; pruebas físicas y compatibilidad Media3 |
| AUDIO-09 | `Wave2TpdfQuantizer` | Cálculo aislado | `CODED_ISOLATED` | Decidir destino efectivo y cuantización real; nunca dither oculto |
| AUDIO-10 | `Wave2UsbMedia3OutputProvider`, `Wave2UsbExclusiveEngine`, `wave2_usbfs_*` | Prototipo USBFS y stubs, clock no certificado | `CODED_ISOLATED` | AudioOutputProvider activo + reloj DAC + media path + permiso + 2 DAC |
| AUDIO-11 | `UsbHotplugRendererRecovery`, `Wave2ErrorSkipFence`, `Wave2StartupRestoreFence` | Fences candidatos, tests offline R17/R18 | `WIRED_CANDIDATE` | Reproducir y resolver falla de Play tras desconectar dongle en Android |
| AUDIO-12 | Android bit-perfect / formato de salida / Bluetooth | Políticas de presentación y observabilidad parciales | `RESEARCHED_PARTIAL` | Captura independiente de ruta física, HAL/codec/OEM, no inferencias |

**NOTA:** `WIRED_CANDIDATE` es evidencia de código candidato de cableado, **no equivale a `BUILT` o `E2E_VALIDATED`**. Los puntajes históricos (incluido «60% de código candidato») no son porcentaje E2E ni se elevan en R19.

## 4. Política de Signal Truth — sin duplicar ajustes

1. Cada nodo visible debe tener: `source`, `owner`, `playbackOccurrenceId/epoch`, tipo de evidencia, `observedAt`, vigencia, estado solicitado/efectivo y `reason` si falla. No atribuir el reloj local a un receptor remoto.
2. Un control rápido modifica **el almacén/configuración autoritativa existente**, no inventa estado paralelo. El resultado `APPLIED` exige confirmación de la etapa de PCM o controlador; si no existe, mostrar `CONFIGURED` o `UNKNOWN`.
3. Renderizar estado desconocido ante falta de telemetría, cambio de pista, reconexión, seek, pérdida de foco, revocación de owner o reloj USB no verificable. Nunca colorear como bit-perfect por preferencia de usuario ni por una etiqueta de calidad.
4. La vista debe poder explicar, por capa, ReplayGain, PEQ, Crossfeed, salida Android y lo que **no se conoce** de AudioFlinger/HAL/DAC/Bluetooth; si es Michi Stream, sólo afirmar envío RTP cuando haya receipt pertinente y no DAC remoto.
5. Priorizar navegación móvil y accesibilidad sin replicar una segunda pantalla de ajustes. La UI solo pertenece a este parche cuando cambia/observa audio.

## 5. DoD de cierre obligatorio

`RESEARCHED` -> `CODED_ISOLATED` -> `WIRED_CANDIDATE` -> `BUILT_ANDROID` -> `E2E_VALIDATED` -> `DEVICE_CERTIFIED` cuando la función exige hardware. No saltar etapas por aprobar contratos estáticos o stubs.

- B0 Integridad: SHA-256, HEAD/base, árbol limpio, `git apply --index --check` del **parche completo** (incluidas 38 fuentes upstream), orden de rutas, reversión y ausencia de files fuera de scope.
- B1 Construcción: compilación Gradle real con Media3 1.9.0 del commit, tests JVM/Android, ambas variantes `normal` y `fdroid`, lint pertinente y NDK si USBfs cambia.
- B2 Cableado: traza del UI/gesto -> autoridad -> Media3 -> etapa PCM -> sink -> Signal Truth; una sola sesión, ninguna opción fantasma.
- B3 Seguridad/fallos: pausa/stop/play explícito, focus/noisy, hotplug de DAC, cambios de owner y cola, reentrancia y actividad recreada. El fallo debe ser reproducible con scripts/logs anónimos y resultados.
- B4 Físico: cuando aplique, DAC y dispositivos representativos con muestras PCM de referencia, reloj real/loopback y verificación por etapa; sin afirmar bit-perfect sin prueba.
- B5 Entrega: resultado y evidencia registrados en plan; desconocidos permanecen en `deuda_tecnica.md` de Drive; fallos P0 bloquean promoción.

## 6. Política de cambios y repositorios

- Este parche contiene **solo** rutas previamente incluidas en R18 y cambios documentales/de preflight de R19. El inventario completo está fijado en `scripts/mega_wave_audio_scope_manifest.txt` y se valida con `scripts/verify_mega_wave_audio_scope.py`.
- Las adaptaciones a `LibraryProvider`, `PlaybackMediaMetadata`, `NowPlayingScreen` y `RemoteViewModel` son excepciones controladas por su acoplamiento con pista, control de audio y UI de Signal Truth; **no** deben extenderse a artist enrichment, artwork o tagging editorial.
- Las decisiones operativas actuales están en el plan R19 y este documento. `docs/wave2/WAVE2_AUDIO_QUALITY_PHASE_MASTER.md`, R0–R18 y sus cifras son antecedentes históricos con distintos baselines y no recetas de aplicación vigente.
- No hay permiso para ejecutar cambios, commits, pushes, PRs o merges en GitHub. No hacer fallback automático de la salida USB exclusiva a altavoz sin una intención autorizada; mantenerla no seleccionable hasta cierre físico.

## 7. Referencias y preguntas abiertas

Base GitHub: `https://github.com/pitydah/michi-music-mobile/commit/ac3e5b6e4a17979bb03380e9e7511bf56dc4c315`.
Referencias técnicas a verificar contra la versión real: `https://developer.android.com/jetpack/androidx/releases/media3`, `https://developer.android.com/reference/kotlin/androidx/media3/exoplayer/audio/AudioOutputProvider`, `https://developer.android.com/develop/connectivity/usb/host`, `https://source.android.com/docs/core/audio/usb`.
Para UX comparada (no verdad física): `https://help.roonlabs.com/portal/en/kb/articles/signal-path`.
**Pregunta/respuesta todavía no conocida:** ver el archivo Drive `deuda_tecnica.md`, con ID de deuda, experimentos y criterios de cierre; no introducir respuestas inventadas en los contratos.

## 8. R20 — contraste externo y corrección UI limitada

La auditoría de afirmaciones del aporte externo está en `docs/audio/MEGA_WAVE_RESEARCH_REVIEW_R20.md`.
Se corrigieron únicamente la key faltante `streamSelectedBySession` en el `remember()` de provenance y el truncamiento del aviso de incertidumbre física en la vista de ruta. Ambos son `WIRED_CANDIDATE`, **NO** E2E.
La degradación de instrumentación está parcialmente contenida en R19 (no permanentemente hasta reinicio para todos los casos), pero se mantiene la deuda de recuperación de evidencia dentro del mismo track/sink y de correlación física.
AOSP BIT_PERFECT es una capacidad opcional de HAL/OEM y no reemplaza un recibo físico; Media3 #3329 no prueba un bug PCM USB de R19.
