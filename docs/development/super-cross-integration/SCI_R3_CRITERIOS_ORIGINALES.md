# SCI-R3 — Anexo de criterios originales UI9 × Mega Wave

Extracción documental para OpenCode, 11 de diciembre de 2026. **No es una matriz de integración aprobada.** Cada criterio activo inicia con integración `UNVERIFIED` hasta comprobar su implementación y pruebas en el HEAD evaluado. No aplicar parches a partir de este anexo.

## Procedencia y alcance

- UI9: [UI9_PLAN_ACUMULATIVO.md](https://docs.google.com/document/d/1rpWr3OcHl3vnRd2wvpPvWe1NUQ1260U6/edit), UI9-46, 2026-12-08. Sección 3 «Backlog trazable» y tabla de alcance visual UI9-46. Base `355454126f3a4a81b10e856c65af0e525c7e0800`. Se reproducen las acciones/aceptaciones TOUCH y los títulos VIS del plan. 70 TOUCH históricos, 68 activos; 10 VIS activos. TOUCH-38/44 diferidos; VIS-06/08 alternativas no seleccionadas. No se declaran cerrados los diferidos. Preparación histórica no equivale a integración.
- Mega Wave: [MEGA_WAVE_SIGNAL_TRUTH_WAVE2_SUPER_PLAN_MASTER_R23.md](https://drive.google.com/file/d/1i_DUtLv24fFXttW2HC0L1i-774nX3bxC/view), documento de 1.779.086 caracteres recuperado mediante Drive. Tabla histórica completa «Inventario de criterios (identidades estables; antes → después si cambia)», líneas 2826–2919 (numeración 1-based del texto recuperado). Se reproducen ID y descripción, conservando el contexto histórico de cada fila; los estados W/C/P de aquella tabla se omiten deliberadamente para no confundirlos con R28.18. El inventario restante del mismo maestro se resume aparte. Esta tabla no constituye una certificación ni el estado actualizado de cada criterio.
- Total activo para trazabilidad SCI: 68 + 10 + 92 = 170. Este anexo incluye adicionalmente los dos TOUCH diferidos, señalados como tales (172 filas de inventario, 170 activas). Los estados de integración deben asignarse tras auditoría. Los pesos históricos no se sustituyen por un recuento simple.

## 1. UI9 — TOUCH (70 históricos)

| ID | Acción y aceptación original |
|---|---|
| TOUCH-01 | Reordenar playlist usando la clave de ocurrencia que realmente usa LazyColumn; mover la pista exacta. |
| TOUCH-02 | Recalcular destino durante autoscroll con dedo estacionario. |
| TOUCH-03 | Compensar scroll y descartar cabecera/pie; conservar origen fuera del viewport. |
| TOUCH-04 | Unificar autoridad tap/drag del seeker; no duplicar callbacks. |
| TOUCH-05 | Limitar seek intermedio, entregar siempre posición final vigente. |
| TOUCH-06 | Preview local del scrub independiente de confirmación del motor. |
| TOUCH-07 | Revisar sentido de swipe en deck según contrato actual, sin cambiarlo arbitrariamente. |
| TOUCH-08 | Evaluar velocidad y umbrales de swipe con fling legítimo. |
| TOUCH-09 | Validar diagonal real en deck, no pasar siempre delta Y=0. |
| TOUCH-10 | Verificar hitboxes de cartas traseras y consumo Initial. |
| TOUCH-11 | Aislar drag de encuadre de playlist del scroll padre. |
| TOUCH-12 | Evitar cancelación injustificada al cambiar escala; respetar modo de ajuste. |
| TOUCH-13 | Evitar consumo de gestos durante settling de VinylCrate/CardDeck. |
| TOUCH-14 | Ampliar pruebas físicas simuladas y conteo de callbacks, no solo performClick. |
| TOUCH-15 | Play/Pause rápido: intención ordenada y estado confirmado. |
| TOUCH-16 | Ordenar Next/Previous remotos sin eliminar saltos legítimos. |
| TOUCH-17 | Deshabilitar interacciones del MiniPlayer durante salida. |
| TOUCH-18 | Cierre modal seguro con operación activa y resultado visible. |
| TOUCH-19 | Menú de canción desplazable con ventana pequeña y fuente grande. |
| TOUCH-20 | Epoch, endpoint y token del receptor verificados antes/después de IO. |
| TOUCH-21 | Shuffle rápido sin perder intención ni confirmar estado falso. |
| TOUCH-22 | Repeat rápido: ciclo completo, conservar semántica vigente. |
| TOUCH-23 | Rechazar confirmaciones remotas fuera de secuencia. |
| TOUCH-24 | MiniPlayer y Now Playing con disponibilidad coherente. |
| TOUCH-25 | Arbitraje selección externa/gesto en CoverFlow. |
| TOUCH-26 | Abrir álbum mediante identidad estable, no índice obsoleto. |
| TOUCH-27 | Captura actual de callbacks CoverFlow. |
| TOUCH-28 | Medir y reducir recomposición por desplazamiento del pager. |
| TOUCH-29 | Preservar clave seleccionada en carrusel de Inicio. |
| TOUCH-30 | Botones de Inicio ligados al ítem, no índice mutable. |
| TOUCH-31 | Evaluar indicador de página navegable y accesible. |
| TOUCH-32 | Alturas adaptables en opciones contextuales. |
| TOUCH-33 | Coordinar modal de metadatos y menú padre, foco y back. |
| TOUCH-34 | Confirmación asociada a identidad compuesta, no ID simple. |
| TOUCH-35 | Exclusión de reentrada sin bloqueo global. |
| TOUCH-36 | Editar campo PEQ sobre última banda vigente, no copia obsoleta. |
| TOUCH-37 | Política de persistencia/cancelación del drag PEQ. |
| TOUCH-38 | Comprobar revisión/ocurrencia de cola al despachar acción. |
| TOUCH-39 | Evitar navegación duplicada sin romper back stack. |
| TOUCH-40 | Coordinar reserva de espacio y salida de MiniPlayer. |
| TOUCH-41 | Rechazar índice inválido en entradas explícitas; ninguna sustitución. |
| TOUCH-42 | Resolución de cola explícita de canciones preserva ocurrencia e índice; si no, el callback rechaza. |
| TOUCH-43 | Resolver ID ambiguo por identidad canónica de origen/archivo, no firstOrNull. |
| TOUCH-44 | Verificar URI resuelta y evitar sustitución de archivo; respetar SAF y autorizaciones. |
| TOUCH-45 | Error de selección explícita no salta silenciosamente; política separada de avance natural. |
| TOUCH-46 | Recuperación de error verifica generación, ítem y sesión antes de actuar. |
| TOUCH-47 | Restaurar identidad y ocurrencia guardadas, no índice desplazado. |
| TOUCH-48 | Reconciliar por identidad compuesta y entrada, nunca por ID simple ambiguo. |
| TOUCH-49 | Distinguir intención/preparación de identidad confirmada por motor e historial. |
| TOUCH-50 | Salto de cola verifica entrada exacta y revisión del host/Media3. |
| TOUCH-51 | Capturar identidad exacta de fila desde down hasta up. |
| TOUCH-52 | Invalidar gesto cuando fila cambia bajo el dedo. |
| TOUCH-53 | Generación de intención más reciente vence; obsoletas no publican. |
| TOUCH-54 | Comprobar correspondencia audio/metadatos/caratula e historial. |
| TOUCH-55 | Scroll no reproduce accidentalmente. |
| TOUCH-56 | Multitouch y acciones simultáneas con política explícita. |
| TOUCH-57 | Auditar hitboxes, superposición y controles hijos. |
| TOUCH-58 | Conservar ancla de scroll tras actualización. |
| TOUCH-59 | Restaurar posición al volver desde detalle sin alterar intención de tab raíz. |
| TOUCH-60 | Cancelar interacciones obsoletas al salir de pantalla. |
| TOUCH-61 | Apertura de menú idempotente por gesto. |
| TOUCH-62 | Seeker extremo, RTL, duración desconocida y cancelación. |
| TOUCH-63 | Compatibilidad con back predictivo y gestos de sistema. |
| TOUCH-64 | Operación con una mano sin rediseño de Aero. |
| TOUCH-65 | Adaptación 320dp/tablet/landscape, hitboxes >=48dp. |
| TOUCH-66 | Rendimiento con biblioteca grande, sin escaneo extra. |
| TOUCH-67 | Feedback visual coherente de press/release/cancel. |
| TOUCH-68 | TalkBack, Switch Access y teclado, acciones semánticas equivalentes. |
| TOUCH-69 | Feedback háptico configurable y estado pendiente/confirmado/rechazado. |
| TOUCH-70 | Diagnóstico local opt-in, acotado, sin URI/título/token completos. |

TOUCH-38: ENCAMINADO UI9-41 · DIFERIDO: parche posterior Micro Server/Mobile. TOUCH-44: ENCAMINADO UI9-41 · DIFERIDO: integración Android/OpenCode. Conservar trazabilidad, no incluir en denominador activo ni declarar completos por el anexo. Las capacidades parciales importadas sí requieren revisión de compatibilidad.

## 2. UI9 — VIS (10 activos)

| ID | Título original | Preparación histórica |
|---|---|---|
| VIS-01 | Marco fijo Cover Art | PREPARADO UI9-43 |
| VIS-02 | Metadatos de altura estable | PREPARADO UI9-44 |
| VIS-03 | Trayectorias orgánicas | PREPARADO UI9-45 |
| VIS-04 | Paleta local avanzada | PREPARADO UI9-45 |
| VIS-05 | Transición unificada | PREPARADO UI9-45 |
| VIS-07 | Energía y lifecycle | PREPARADO UI9-45 |
| VIS-09 | Canvas Android 12+ | PREPARADO UI9-45 |
| VIS-10 | Contraste y profundidad | PREPARADO UI9-45 |
| VIS-11 | Paleta de carátula remota visible | PREPARADO UI9-46 |
| VIS-12 | Regresiones y protocolo de benchmark | PREPARADO UI9-45/46; ejecución Android pendiente |

Resumen de condiciones del plan visual: un único Canvas Aero existente, marco de portada 1:1 estable, reserva de dos líneas título y una artista, cuatro regiones radiales con trayectorias periódicas, reloj único acotado nominalmente a ~30 actualizaciones/s, transición cromática de 1.500 ms, paletas monocromáticas honestas, namespace de artwork por origen, cancelación y ausencia de cargas nuevas para la paleta remota (resultado Coil ya visible), pausa de fase y lifecycle/reduced motion/ahorro/low RAM, contraste y pruebas A/B de rendimiento. VIS-06 AGSL y VIS-08 Bézier no seleccionadas; no añadir otro renderer. No afirmar FPS o benchmark medido por leer el objetivo nominal.

## 3. Mega Wave — 92 criterios originales

| ID | Criterio / fuente en el maestro (descripción histórica) |
|---|---|
| ST01 | Identidad de owner y ocurrencia de cola: PlayerDependencies, SignalTruthPlaybackOccurrence (R27.5/R27.10) |
| ST02 | Identidad fuente/track y metadata: SignalTruthTrackCandidatePolicy, servicio (R27.5) |
| ST03 | Recibo del decoder por época: formatReceipts de RTP tap, SignalTruthTracker (R27.5) |
| ST04 | Ruta y generación AudioTrack: DefaultAudioRouteObserver asíncrono (R27.17), recibos del controller |
| ST05 | Observador post-DSP y pico PCM: Wave2PostDspPcmObserver, servicio (R27.5/R27.26) |
| ST06 | Readback causal básico en los cuatro editores, limitado a su etapa (R27.10/R27.21/R27.22) |
| ST07 | Recibo fresco de cuantización final con consumidor en editor (R27.27) |
| ST08 | Diferenciación solicitado/observado/no medido: SignalTruthTracker y políticas de evidencia |
| ST09 | Exportación diagnóstica manual con lista cerrada, redacción y vista previa (R27.28) |
| ST10 | Grafo local con ocho filas por etapa y recibos independientes; modo efectivo en etapa RG/preamp; Android effects solo configurado (R27.32; no prueba hardware ni alineación simultánea) |
| PLAY01 | Restauración de cola atómica y pausada: Wave2StartupRestoreFence (R17) |
| PLAY02 | Pausa y latch de recuperación al retirar DAC: UsbDacManager/PlayerController |
| PLAY03 | Reinicio pausado con gesto autorizado: UsbHotplugRendererRecovery (R27.10) |
| PLAY04 | Vigilancia de stall y caducidad: ManualStallRetryGate (R27.10) |
| PLAY05 | Toggle playWhenReady/buffering: AudioController/PlaybackSessionManager (R27.19) |
| PLAY06 | Auto-skip cercado por ocurrencia/autoridad: Wave2ErrorSkipFence (R17) |
| PLAY07 | Autorización de tecla hardware API31–32 con controller nulo (F-BUG-04; R27.30 callback síncrono, sin lease transferible) |
| PLAY08 | Recuperación de foco y ruta completa sin autoplay en todos los cambios (no acreditada) |
| RTP01 | Autoridad local/remota y fence de handoff: PlayerDependencies/PlaybackSessionManager (historial R34/R50) |
| RTP02 | Identidad de cola y sesión RTP: R50, Wave2RtpSessionLeaseCoordinator |
| RTP03 | Sender acotado y discontinuidad: BoundedPcmSender/RtpPcmAudioTap (base + candidato) |
| RTP04 | Renegociación PCM por token y formato: PlayerDependencies/RtpPcmAudioTap (historial R24/R50) |
| RTP05 | Política de red y ACK: Wave2RtpNetworkAndAckPolicy (sin cierre receptor runtime) |
| RTP06 | Sesión remota completa con Wi-Fi/ACK y playout confirmado |
| DSP01 | ReplayGain cuatro encodings y rampa por frame (R27.21) |
| DSP02 | Preamp y recibo causal de configuración (R27.21) |
| DSP03 | PEQ hasta 16 filtros tipados/shelf (R27.8/R27.9) |
| DSP04 | Importación OPRA individual con crédito y preamp (R27.9) |
| DSP05 | Reserva espectral por frecuencia real (R27.20; no cota de transitorios) |
| DSP06 | Bus local PEQ/Crossfeed 16/24→Float32 (R27.26) |
| DSP07 | Cuantización única local/opt-in TPDF (R27.26) |
| DSP08 | Bypass transparente y protección owner/ruta del bus local (R27.26) |
| DSP09 | Bus completo ReplayGain + SRC + filtros, sin recuantización upstream |
| DSP10 | Protección de picos transitorios PEQ opt-in: cota de norma L1 de IIR con cola completa, intervalos dirigidos, protección en renderer; R27.31; no pico SRC/DAC ni certificación IEEE |
| CF01 | Kernel complementario mono-plano (R27.16) |
| CF02 | Procesador real Float32 y preservación de sobre-rango (R27.18) |
| CF03 | Gate de ruta local y revocación de evidencia (R27.18) |
| CF04 | Control e intensidad en perfil de auriculares (R27.26) |
| CF05 | Procesamiento en bus con cuantización única y partición invariante (R27.26) |
| CF06 | Recibo causal independiente Crossfeed por revisión exacta de perfil e intensidad (R27.28) |
| DIAG01 | Inspector de descriptores UAC1/UAC2 sin reclamar (R27.25) |
| DIAG02 | Mezclador DEFAULT y readback HAL / nueva generación AudioTrack (R27.22) |
| DIAG03 | Lease DEFAULT y limpieza propia (R27.23) |
| DIAG04 | Adaptador Android Tier2 y arbitraje de laboratorio (R27.23) |
| DIAG05 | Admisión Tier2 en proveedor AudioOutput (R27.24; entrada usuario pendiente) |
| DIAG06 | Política Bluetooth A2DP/LE honesta: coordinador consumido por panel técnico existente, owner y ruta observada, sin fuente de códec pública ni permiso solicitado (R27.33) |
| DIAG07 | Receiver Bluetooth público conectado y correlacionado |
| DIAG08 | Observación multiruta API36 y ciclo de vida real de eventos |
| USB01 | Parser y negociación UAC2 con readback |
| USB02 | UAC1 FS PCM y negociación específica (R27.25) |
| USB03 | Volumen/mute UAC2 con readback (R27.18/R27.19) |
| USB04 | Feedback explícito y vencimiento de sesión (R27.17/R27.25) |
| USB05 | USBFS ring/JNI: completación y fault terminal (R27.14/R27.16) |
| USB06 | Lease, rollback y cierre comprobable (R27.15) |
| USB07 | Frontera Media3: reloj acotado y revocación (R27.17) |
| USB08 | Admisión PCM exacto y backpressure (R27.25) |
| USB09 | UAC1 control de volumen/mute por Feature Unit |
| USB10 | Pacing SYNC/ADAPTIVE en anillo nativo comprobado (no solo motor JVM) |
| USB11 | Feedback implícito mediante ISO IN y asociación inequívoca |
| USB12 | Fuente independiente playout y activación controlada del transporte real |
| FMT01 | Extractor AIFF conectado a factory (R27.3/R27.16) |
| FMT02 | SRC sinc Kaiser y recuento EOS consumido por el bus local en PCM16/24; R27.31 |
| FMT03 | Adaptador SRC cuatro formatos instalado en bus; PCM32 con historial y coeficientes Double, Float32 directo (R27.32) |
| FMT04 | Reutilización scratch y coeficientes, límite de expansión; adaptador instalado dentro del bus local R27.31 |
| FMT05 | Gapless stitcher con contrato de recorte (R17) |
| FMT06 | Corpus de referencia PCM consumido por el extractor AIFF de producción en runner JVM obligatorio del gate; 6 archivos y seek/PCM exactos; otros codecs solo referencia externa host (R27.33) |
| FMT07 | Decodificador ALAC nativo integrado |
| FMT08 | Decodificador FLAC32 nativo y flush integrado |
| FMT09 | SRC opt-in negociado en AudioSink dentro del bus local PCM16/24, recibo causal y revocación; R27.31, experimental; Android real pendiente |
| FMT10 | Gapless de decoder conectado con trim único y transición real |
| LIB01 | Identidad track/sourceId inequívoca y resolución de cola (R17/R27.5) |
| LIB02 | CUE virtual separado de historial/persistencia (R7/R8) |
| LIB03 | CUE multiarchivo desde cola existente (R10) |
| LIB04 | Preflight SAF lectura efectiva en restauración (R27.2-B) |
| LIB05 | Presupuesto de grants sin evicción: preflight SAF (R27.2-A/B) |
| LIB06 | Preview CUE externo multiarchivo conectado a selección SAF y filas canónicas (R27.29) |
| LIB07 | Picker múltiple SAF y transacción CUE externa conectados (R27.29; mismo árbol indexado, programa temporal) |
| LIB08 | Programa CUE externo guardado explícitamente, referencias físicas SAF revalidadas antes de reimportar; no auto-resume ni cola virtual persistente (R27.32) |
| UI01 | Editor PEQ/OPRA con recibo causal (R27.10) |
| UI02 | Editor ReplayGain/preamp (R27.21) |
| UI03 | Editor modo AUTO/TRANSPARENT/DSP, recibo etapa RG (R27.22) |
| UI04 | Editor mezclador USB DEFAULT (R27.22) |
| UI05 | Headphone Studio Crossfeed y TPDF (R27.26) |
| UI06 | Inspector USB UAC1/UAC2 y estados honestos (R27.25) |
| UI07 | Catálogo OPRA navegable y completo con créditos |
| UI08 | Acción de usuario Tier2 segura con volumen/consentimiento |
| QA01 | Manifiesto de scope y gate estructural reproducible |
| QA02 | Runners JVM/C++ y verificador acumulativo |
| QA03 | Aviso y asset CC-BY-SA-4.0, gate estático (no certificación de distribución) |
| QA04 | Runner visual de 15 celdas y harness integrado al gate Android por opt-in, propagación de fallos y conservación de informes verificadas en host; AVD NOT_RUN (R27.33) |
| QA05 | SBOM resuelto y verificado de F-Droid |
| QA06 | Build Normal/F-Droid, Lint, APK signing block y gate integral ejecutados |

## 4. Estados históricos y alcance diferido

UI9-46: 68/68 TOUCH activos y 10/10 VIS preparados; histórico TOUCH 68/70 y 97,37062937% ponderado. Mega Wave R28.18: D2-S 95,9917%, D3-S 91,0583%; matriz original D2 92,7250%, D3 89,3917%. Mantener indicadores históricos separados. Las descripciones de la tabla anterior reflejan una revisión anterior a R28.18, por tanto no trasladar sus afirmaciones de madurez al HEAD sin verificar.

Inventario restante identificado en el maestro (matriz original, revisión histórica posterior a la tabla de 92): RTP05 C, RTP06 P, DIAG04 C, DIAG05 C, DIAG07 P, USB12 P, FMT07 P, FMT08 P, FMT10 P, UI08 C, QA05 P, QA06 P. Las capacidades parciales ya implementadas sí entran en la auditoría de compatibilidad; no se exige ampliar el alcance original para cerrar SCI. QA05/06 conservan gates de licencias, dependencias, firma y distribución según corresponda. No declarar certificación física ni firma por CI debug verde.

## 5. Uso obligatorio de trazabilidad

Construir una matriz de 170 registros activos con columnas: ID original, descripción, alcance original implementado/parcial/diferido, referencia/blob, archivo productivo vigente, consumidor alcanzable, contrato cruzado, pruebas y resultados con SHA, estado software, estado instrumentado/físico, limitación. Registrar además TOUCH-38/44 por separado. Un criterio original incompleto no se convierte en funcionalidad completa por integrarlo; evaluar únicamente la parte existente y documentar el resto. Si la descripción resumida no basta, consultar el maestro íntegro cuando esté disponible o marcar esa parte como no verificada. No inventar los detalles faltantes, ni cerrar un criterio por el nombre del archivo o por CI genérico.
