# SCI original criteria traceability

Generated from `SCI_R3_CRITERIOS_ORIGINALES.md`
(SHA-256 `d6c72264275d74fd4eaf82cba76b0c26e3b944f683e9b8022a5b50d7849e1dc2`) and `SCI_R3_BACKLOG.json`.

Active denominator: **170** criteria —
68 TOUCH + 10 VIS + 92 Mega Wave.
TOUCH-38 and TOUCH-44 remain deferred and are listed separately; VIS-06 and
VIS-08 are excluded because those alternatives were not selected.

Status summary: PENDING: 151 · VERIFIED: 19.

A criterion is `VERIFIED` only with a productive consumer, an executed test or
audit recorded against an ancestor commit of HEAD, and no invalidating later
change. File existence, a generic suite, or an annex description is not
verification.

| ID | Descripción original | Alcance original | Blob/referencia | Archivo productivo vigente | Consumidor alcanzable | Contrato cruzado | Pruebas/resultados (SHA) | Estado software | Estado instrumentado/físico | Limitación |
|---|---|---|---|---|---|---|---|---|---|---|
| TOUCH-01 | Reordenar playlist usando la clave de ocurrencia que realmente usa LazyColumn; mover la pista exacta. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-02 | Recalcular destino durante autoscroll con dedo estacionario. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-03 | Compensar scroll y descartar cabecera/pie; conservar origen fuera del viewport. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-04 | Unificar autoridad tap/drag del seeker; no duplicar callbacks. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-05 | Limitar seek intermedio, entregar siempre posición final vigente. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-06 | Preview local del scrub independiente de confirmación del motor. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-07 | Revisar sentido de swipe en deck según contrato actual, sin cambiarlo arbitrariamente. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-08 | Evaluar velocidad y umbrales de swipe con fling legítimo. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-09 | Validar diagonal real en deck, no pasar siempre delta Y=0. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-10 | Verificar hitboxes de cartas traseras y consumo Initial. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-11 | Aislar drag de encuadre de playlist del scroll padre. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-12 | Evitar cancelación injustificada al cambiar escala; respetar modo de ajuste. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-13 | Evitar consumo de gestos durante settling de VinylCrate/CardDeck. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-14 | Ampliar pruebas físicas simuladas y conteo de callbacks, no solo performClick. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-15 | Play/Pause rápido: intención ordenada y estado confirmado. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9LocalControlPolicy.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-16 | Ordenar Next/Previous remotos sin eliminar saltos legítimos. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/playback/UI9HostTransportLane.kt<br>app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-17 | Deshabilitar interacciones del MiniPlayer durante salida. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/ui/components/MiniPlayer.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-18 | Cierre modal seguro con operación activa y resultado visible. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/ui/components/UI9ModalGate.kt<br>app/src/main/java/org/michimusic/mobile/ui/components/UI9ModalHandoffPermit.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-19 | Menú de canción desplazable con ventana pequeña y fuente grande. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/ui/components/UI9ModalListViewport.kt<br>app/src/main/java/org/michimusic/mobile/ui/components/UI9ModalListGeometry.kt<br>app/src/main/java/org/michimusic/mobile/ui/components/TrackActionMenu.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-20 | Epoch, endpoint y token del receptor verificados antes/después de IO. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt<br>app/src/main/java/org/michimusic/mobile/remote/RemoteViewModel.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-21 | Shuffle rápido sin perder intención ni confirmar estado falso. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9LocalControlPolicy.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-22 | Repeat rápido: ciclo completo, conservar semántica vigente. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9LocalControlPolicy.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-23 | Rechazar confirmaciones remotas fuera de secuencia. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-24 | MiniPlayer y Now Playing con disponibilidad coherente. | POR AUDITAR | ANEXO SCI-R3 | app/src/main/java/org/michimusic/mobile/ui/components/MiniPlayer.kt<br>app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-15-24 | VERIFIED | NO EJECUTADO | — |
| TOUCH-25 | Arbitraje selección externa/gesto en CoverFlow. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-26 | Abrir álbum mediante identidad estable, no índice obsoleto. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-27 | Captura actual de callbacks CoverFlow. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-28 | Medir y reducir recomposición por desplazamiento del pager. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-29 | Preservar clave seleccionada en carrusel de Inicio. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-30 | Botones de Inicio ligados al ítem, no índice mutable. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-31 | Evaluar indicador de página navegable y accesible. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-32 | Alturas adaptables en opciones contextuales. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-33 | Coordinar modal de metadatos y menú padre, foco y back. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-34 | Confirmación asociada a identidad compuesta, no ID simple. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-35 | Exclusión de reentrada sin bloqueo global. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-36 | Editar campo PEQ sobre última banda vigente, no copia obsoleta. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-37 | Política de persistencia/cancelación del drag PEQ. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-39 | Evitar navegación duplicada sin romper back stack. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-40 | Coordinar reserva de espacio y salida de MiniPlayer. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-41 | Rechazar índice inválido en entradas explícitas; ninguna sustitución. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9SavedQueueResolution.kt<br>player/src/main/java/org/michimusic/player/PlaybackStateStore.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-42 | Resolución de cola explícita de canciones preserva ocurrencia e índice; si no, el callback rechaza. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9QueueIdentity.kt<br>player/src/main/java/org/michimusic/player/LibraryProvider.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-43 | Resolver ID ambiguo por identidad canónica de origen/archivo, no firstOrNull. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/SignalTruthQueueResolutionPolicy.kt<br>player/src/main/java/org/michimusic/player/SignalTruthQueueEntryPolicy.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-45 | Error de selección explícita no salta silenciosamente; política separada de avance natural. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9SavedQueueResolution.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-46 | Recuperación de error verifica generación, ítem y sesión antes de actuar. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9SavedCatalogEvidence.kt<br>player/src/main/java/org/michimusic/player/PlaybackStateStore.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-47 | Restaurar identidad y ocurrencia guardadas, no índice desplazado. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/PlaybackStateStore.kt<br>player/src/main/java/org/michimusic/player/UI9QueueIdentity.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-48 | Reconciliar por identidad compuesta y entrada, nunca por ID simple ambiguo. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9QueueIdentity.kt<br>player/src/main/java/org/michimusic/player/UI9SavedQueueResolution.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-49 | Distinguir intención/preparación de identidad confirmada por motor e historial. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9SavedCatalogEvidence.kt<br>player/src/main/java/org/michimusic/player/LibraryProvider.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-50 | Salto de cola verifica entrada exacta y revisión del host/Media3. | POR AUDITAR | ANEXO SCI-R3 | player/src/main/java/org/michimusic/player/UI9EnginePositionReceipt.kt<br>player/src/main/java/org/michimusic/player/UI9QueueIdentity.kt | POR VERIFICAR | POR VERIFICAR | EV-TOUCH-41-50 | VERIFIED | NO EJECUTADO | — |
| TOUCH-51 | Capturar identidad exacta de fila desde down hasta up. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-52 | Invalidar gesto cuando fila cambia bajo el dedo. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-53 | Generación de intención más reciente vence; obsoletas no publican. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-54 | Comprobar correspondencia audio/metadatos/caratula e historial. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-55 | Scroll no reproduce accidentalmente. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-56 | Multitouch y acciones simultáneas con política explícita. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-57 | Auditar hitboxes, superposición y controles hijos. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-58 | Conservar ancla de scroll tras actualización. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-59 | Restaurar posición al volver desde detalle sin alterar intención de tab raíz. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-60 | Cancelar interacciones obsoletas al salir de pantalla. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-61 | Apertura de menú idempotente por gesto. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-62 | Seeker extremo, RTL, duración desconocida y cancelación. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-63 | Compatibilidad con back predictivo y gestos de sistema. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-64 | Operación con una mano sin rediseño de Aero. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-65 | Adaptación 320dp/tablet/landscape, hitboxes >=48dp. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-66 | Rendimiento con biblioteca grande, sin escaneo extra. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-67 | Feedback visual coherente de press/release/cancel. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-68 | TalkBack, Switch Access y teclado, acciones semánticas equivalentes. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-69 | Feedback háptico configurable y estado pendiente/confirmado/rechazado. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| TOUCH-70 | Diagnóstico local opt-in, acotado, sin URI/título/token completos. | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-01 | Marco fijo Cover Art — PREPARADO UI9-43 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-02 | Metadatos de altura estable — PREPARADO UI9-44 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-03 | Trayectorias orgánicas — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-04 | Paleta local avanzada — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-05 | Transición unificada — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-07 | Energía y lifecycle — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-09 | Canvas Android 12+ — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-10 | Contraste y profundidad — PREPARADO UI9-45 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-11 | Paleta de carátula remota visible — PREPARADO UI9-46 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| VIS-12 | Regresiones y protocolo de benchmark — PREPARADO UI9-45/46; ejecución Android pendiente | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST01 | Identidad de owner y ocurrencia de cola: PlayerDependencies, SignalTruthPlaybackOccurrence (R27.5/R27.10) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST02 | Identidad fuente/track y metadata: SignalTruthTrackCandidatePolicy, servicio (R27.5) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST03 | Recibo del decoder por época: formatReceipts de RTP tap, SignalTruthTracker (R27.5) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST04 | Ruta y generación AudioTrack: DefaultAudioRouteObserver asíncrono (R27.17), recibos del controller | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST05 | Observador post-DSP y pico PCM: Wave2PostDspPcmObserver, servicio (R27.5/R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST06 | Readback causal básico en los cuatro editores, limitado a su etapa (R27.10/R27.21/R27.22) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST07 | Recibo fresco de cuantización final con consumidor en editor (R27.27) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST08 | Diferenciación solicitado/observado/no medido: SignalTruthTracker y políticas de evidencia | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST09 | Exportación diagnóstica manual con lista cerrada, redacción y vista previa (R27.28) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| ST10 | Grafo local con ocho filas por etapa y recibos independientes; modo efectivo en etapa RG/preamp; Android effects solo configurado (R27.32; no prueba hardware ni alineación simultánea) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY01 | Restauración de cola atómica y pausada: Wave2StartupRestoreFence (R17) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY02 | Pausa y latch de recuperación al retirar DAC: UsbDacManager/PlayerController | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY03 | Reinicio pausado con gesto autorizado: UsbHotplugRendererRecovery (R27.10) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY04 | Vigilancia de stall y caducidad: ManualStallRetryGate (R27.10) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY05 | Toggle playWhenReady/buffering: AudioController/PlaybackSessionManager (R27.19) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY06 | Auto-skip cercado por ocurrencia/autoridad: Wave2ErrorSkipFence (R17) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY07 | Autorización de tecla hardware API31–32 con controller nulo (F-BUG-04; R27.30 callback síncrono, sin lease transferible) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| PLAY08 | Recuperación de foco y ruta completa sin autoplay en todos los cambios (no acreditada) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP01 | Autoridad local/remota y fence de handoff: PlayerDependencies/PlaybackSessionManager (historial R34/R50) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP02 | Identidad de cola y sesión RTP: R50, Wave2RtpSessionLeaseCoordinator | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP03 | Sender acotado y discontinuidad: BoundedPcmSender/RtpPcmAudioTap (base + candidato) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP04 | Renegociación PCM por token y formato: PlayerDependencies/RtpPcmAudioTap (historial R24/R50) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP05 | Política de red y ACK: Wave2RtpNetworkAndAckPolicy (sin cierre receptor runtime) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| RTP06 | Sesión remota completa con Wi-Fi/ACK y playout confirmado | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP01 | ReplayGain cuatro encodings y rampa por frame (R27.21) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP02 | Preamp y recibo causal de configuración (R27.21) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP03 | PEQ hasta 16 filtros tipados/shelf (R27.8/R27.9) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP04 | Importación OPRA individual con crédito y preamp (R27.9) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP05 | Reserva espectral por frecuencia real (R27.20; no cota de transitorios) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP06 | Bus local PEQ/Crossfeed 16/24→Float32 (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP07 | Cuantización única local/opt-in TPDF (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP08 | Bypass transparente y protección owner/ruta del bus local (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP09 | Bus completo ReplayGain + SRC + filtros, sin recuantización upstream | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DSP10 | Protección de picos transitorios PEQ opt-in: cota de norma L1 de IIR con cola completa, intervalos dirigidos, protección en renderer; R27.31; no pico SRC/DAC ni certificación IEEE | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF01 | Kernel complementario mono-plano (R27.16) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF02 | Procesador real Float32 y preservación de sobre-rango (R27.18) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF03 | Gate de ruta local y revocación de evidencia (R27.18) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF04 | Control e intensidad en perfil de auriculares (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF05 | Procesamiento en bus con cuantización única y partición invariante (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| CF06 | Recibo causal independiente Crossfeed por revisión exacta de perfil e intensidad (R27.28) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG01 | Inspector de descriptores UAC1/UAC2 sin reclamar (R27.25) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG02 | Mezclador DEFAULT y readback HAL / nueva generación AudioTrack (R27.22) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG03 | Lease DEFAULT y limpieza propia (R27.23) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG04 | Adaptador Android Tier2 y arbitraje de laboratorio (R27.23) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG05 | Admisión Tier2 en proveedor AudioOutput (R27.24; entrada usuario pendiente) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG06 | Política Bluetooth A2DP/LE honesta: coordinador consumido por panel técnico existente, owner y ruta observada, sin fuente de códec pública ni permiso solicitado (R27.33) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG07 | Receiver Bluetooth público conectado y correlacionado | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| DIAG08 | Observación multiruta API36 y ciclo de vida real de eventos | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB01 | Parser y negociación UAC2 con readback | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB02 | UAC1 FS PCM y negociación específica (R27.25) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB03 | Volumen/mute UAC2 con readback (R27.18/R27.19) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB04 | Feedback explícito y vencimiento de sesión (R27.17/R27.25) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB05 | USBFS ring/JNI: completación y fault terminal (R27.14/R27.16) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB06 | Lease, rollback y cierre comprobable (R27.15) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB07 | Frontera Media3: reloj acotado y revocación (R27.17) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB08 | Admisión PCM exacto y backpressure (R27.25) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB09 | UAC1 control de volumen/mute por Feature Unit | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB10 | Pacing SYNC/ADAPTIVE en anillo nativo comprobado (no solo motor JVM) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB11 | Feedback implícito mediante ISO IN y asociación inequívoca | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| USB12 | Fuente independiente playout y activación controlada del transporte real | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT01 | Extractor AIFF conectado a factory (R27.3/R27.16) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT02 | SRC sinc Kaiser y recuento EOS consumido por el bus local en PCM16/24; R27.31 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT03 | Adaptador SRC cuatro formatos instalado en bus; PCM32 con historial y coeficientes Double, Float32 directo (R27.32) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT04 | Reutilización scratch y coeficientes, límite de expansión; adaptador instalado dentro del bus local R27.31 | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT05 | Gapless stitcher con contrato de recorte (R17) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT06 | Corpus de referencia PCM consumido por el extractor AIFF de producción en runner JVM obligatorio del gate; 6 archivos y seek/PCM exactos; otros codecs solo referencia externa host (R27.33) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT07 | Decodificador ALAC nativo integrado | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT08 | Decodificador FLAC32 nativo y flush integrado | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT09 | SRC opt-in negociado en AudioSink dentro del bus local PCM16/24, recibo causal y revocación; R27.31, experimental; Android real pendiente | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| FMT10 | Gapless de decoder conectado con trim único y transición real | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB01 | Identidad track/sourceId inequívoca y resolución de cola (R17/R27.5) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB02 | CUE virtual separado de historial/persistencia (R7/R8) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB03 | CUE multiarchivo desde cola existente (R10) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB04 | Preflight SAF lectura efectiva en restauración (R27.2-B) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB05 | Presupuesto de grants sin evicción: preflight SAF (R27.2-A/B) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB06 | Preview CUE externo multiarchivo conectado a selección SAF y filas canónicas (R27.29) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB07 | Picker múltiple SAF y transacción CUE externa conectados (R27.29; mismo árbol indexado, programa temporal) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| LIB08 | Programa CUE externo guardado explícitamente, referencias físicas SAF revalidadas antes de reimportar; no auto-resume ni cola virtual persistente (R27.32) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI01 | Editor PEQ/OPRA con recibo causal (R27.10) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI02 | Editor ReplayGain/preamp (R27.21) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI03 | Editor modo AUTO/TRANSPARENT/DSP, recibo etapa RG (R27.22) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI04 | Editor mezclador USB DEFAULT (R27.22) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI05 | Headphone Studio Crossfeed y TPDF (R27.26) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI06 | Inspector USB UAC1/UAC2 y estados honestos (R27.25) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI07 | Catálogo OPRA navegable y completo con créditos | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| UI08 | Acción de usuario Tier2 segura con volumen/consentimiento | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA01 | Manifiesto de scope y gate estructural reproducible | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA02 | Runners JVM/C++ y verificador acumulativo | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA03 | Aviso y asset CC-BY-SA-4.0, gate estático (no certificación de distribución) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA04 | Runner visual de 15 celdas y harness integrado al gate Android por opt-in, propagación de fallos y conservación de informes verificadas en host; AVD NOT_RUN (R27.33) | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA05 | SBOM resuelto y verificado de F-Droid | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |
| QA06 | Build Normal/F-Droid, Lint, APK signing block y gate integral ejecutados | POR AUDITAR | ANEXO SCI-R3 | POR LOCALIZAR | POR VERIFICAR | POR VERIFICAR | — | UNVERIFIED | NO EJECUTADO | — |


## Deferred historical rows (not part of the active denominator)

| ID | Descripción original | Alcance | Blob/referencia | Archivo productivo | Consumidor | Contrato | Pruebas | Estado | Instrumentado/físico | Limitación |
|---|---|---|---|---|---|---|---|---|---|---|
| TOUCH-38 | Comprobar revisión/ocurrencia de cola al despachar acción. | DIFERIDO HISTÓRICO | ANEXO SCI-R3 | — | — | — | — | DEFERRED | NO EJECUTADO | Fuera del denominador activo |
| TOUCH-44 | Verificar URI resuelta y evitar sustitución de archivo; respetar SAF y autorizaciones. | DIFERIDO HISTÓRICO | ANEXO SCI-R3 | — | — | — | — | DEFERRED | NO EJECUTADO | Fuera del denominador activo |
