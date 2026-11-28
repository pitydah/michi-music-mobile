# MIM MASTER LOTE 05 — Final Integration, Interoperability & Production Readiness

Mandato del operador. Este archivo es la referencia de ejecución del lote; no sustituye `STATE.md`, `BACKLOG.md`, `BASELINE.md`, `DECISIONS.md` ni `EVIDENCE.md`.

## 0. Objetivo

Cerrar la implementación real de MIM. No basta con clases, DTOs, vectores o CI: cada capacidad debe estar conectada al runtime Android productivo. El resultado debe ser una app instalable y utilizable con Michi Micro Server en una LAN real.

No reinstalar el ejecutor, no reiniciar el proyecto, no borrar checkpoints, no repetir LOTE 01–04.

## 1. Baseline y límites

- Mobile: `bebba958f1e6bcf979ced3804e31d2a9958af57d` (`master`, Lote 04 publicado). Verificar HEAD/CI al iniciar.
- Micro Server: `6607bb4` en `refactor/killcritic-interop-r1`, PR #26, solo lectura.
- Michi Link: `710cc17`, solo lectura. Pin de Micro verificado.
- Antigravity trabaja en KILLCRITIC R1.7. Leer sus respuestas; no adoptar contratos no publicados.
- Solo `pitydah/michi-music-mobile` es escribible. No modificar Micro/Link/Player/Stream.
- No crear otro motor de playback, no reemplazar Media3, no reconstruir AirCat, no introducir otra autoridad de identidad ni un segundo protocolo de discovery.
- Preservar UI9, Metadata Editor, Artist Enrichment, Michi Intelligence, Kitty AI, bibliotecas locales, reproducción offline, playlists y settings.
- Usar skills del repo y `gradle-run`; nunca `./gradlew` directo.
- Sin commit/push/merge/force sin autorización explícita.

## 2. MIM05-01 P0 — Discovery continuo productivo

`LinkDiscoveryCoordinator.kt` usa `DISCOVERY_WINDOW_MS = 35_000L`; al expirar detiene Whisker/mDNS y puede retirar dispositivos observados, por lo que un Micro Server iniciado después nunca se detecta.

Requisitos:
- Separar fase de búsqueda inicial, indicador visual y recepción continua de presencia.
- El spinner puede terminar; la recepción debe seguir mientras Michi Devices esté visible/activo.
- Watch ligero compatible con Android; sin servicio permanente innecesario.
- Al salir de la superficie: cancelar trabajo, liberar `MulticastLock`, cerrar sockets si no hay consumidores, parar NSD correctamente.
- Si otras superficies necesitan presencia, política de lifecycle compartida; sin listeners duplicados.
- Tests: app abierta >35 s y Micro arranca después → detección; visible mientras está disponible; Micro se detiene → estado; Micro reinicia → re-detección sin duplicados; cambio de pantalla, retorno a foreground, refresh manual.

## 3. MIM05-02 P0 — Caché de verificación

Auditar `SyncViewModel.requestDiscoveryVerification()`: la lista de pending verification también se usa para retirar entradas de `verifiedDiscoveries`, de modo que un dispositivo correctamente verificado puede perder su caché.

Requisitos:
- Separar observed, present, pending, in-progress, verificaciones vigentes, expiradas y contradicciones de identidad.
- Conservar verificaciones válidas mientras su contexto siga vigente; no repetir HTTP indefinidamente.
- Cada verificación se liga a Michi ID, endpoint observado, contexto de red/interfaz, `server_boot_id`, generación de discovery, instante de observación y método.
- No reutilizar una verificación para otro endpoint sin continuidad justificada.
- TTL, single-flight por endpoint/contexto, backoff, cancelación, invalidación, protección ante respuestas tardías, límite de concurrencia.
- Tests: verificación exitosa permanece cacheada; sin bucle de requests; cambio de IP; cambio de puerto; reinicio de servidor; cambio de public key; mismo Michi ID en varios endpoints; mDNS falso junto a Whisker auténtico; respuesta stale tras nueva generación.

## 4. MIM05-03 P0 — NSD lifecycle

Auditar `MichiNsdDiscovery.kt`, callbacks y cola de resolución.

Requisitos:
- Generación explícita por ejecución de discovery.
- Identidad única por resolución; finalizar exactamente una vez.
- Cancelar resoluciones viejas; proteger callbacks posteriores a stop o de una red anterior.
- Unregister correcto; sin listeners ni `NetworkCallback` duplicados.
- Errores/timeout de registro; colas acotadas.
- Revisar `onServiceUpdated`, `onServiceLost`, `onServiceInfoCallbackUnregistered`, `finishResolve()`, `drainResolveQueue()`, `restart()`.
- Un callback de unregister no debe finalizar otra resolución posterior; un servicio desaparecido no debe quedar online tras cambio de red.
- Validar API 31–36/targetSdk; tests de lifecycle instrumentados cuando sea posible.

## 5. MIM05-04 P0 — Registro universal de dispositivos

Auditar `MichiDiscoveryConvergence`, `MichiDiscoveryVerifier`, `LinkDeviceRosterProjector`, `DeviceAccessState`, `PairedDeviceRegistry`, `ConnectionManager`, `SyncViewModel`.

Requisitos:
- Una representación coherente por identidad.
- Distinguir identidad anunciada, identidad autoconsistente, announce firmado, posesión criptográfica demostrada, confianza Home, membership y sesión autorizada.
- Una respuesta HTTP pública con public key cuyo hash coincide con Michi ID **no** demuestra por sí sola posesión de la clave privada; no etiquetarlo como autenticación criptográfica completa.
- Reconocer Micro Server/Player/Stream/Mobile/Big Server solo si existe productor compatible y tipos normativos Link; nunca fabricar componentes ni capabilities.
- Whisker y mDNS convergen en una tarjeta solo con evidencia suficiente de misma identidad.
- Endpoints provisionales no sustituyen silenciosamente endpoints autorizados; nunca dedup por nombre; no confundir receiver ID con Michi ID.
- Preservar historial de dispositivos paired cuando estén offline.

## 6. MIM05-05 P1 — Discovery bidireccional

- Verificar contrato Link publicado.
- Si existe presencia compatible: anunciar identidad Mobile real, tipo/roles permitidos, identidad Ed25519/BLAKE3 existente, announces firmados si aplica, sin datos innecesarios de biblioteca, respetando lifecycle/privacidad.
- No forzar un servidor HTTP permanente en Mobile; no representar Mobile como receptor de streaming si no lo soporta.
- Distinguir controller/client/producer/receiver.
- Divergencia de contrato → ticket Antigravity; adoptar solo solución normativa publicada.

## 7. MIM05-06 P0 — Home Session Authority final

`HomeSessionAuthority` usa un `Mutex` para auth y otra sincronización para invalidación; existe ventana entre validar generación y publicar lease.

Requisitos:
- Transición de estado atómica; una auth anterior nunca reactiva una sesión revocada.
- Sesión ligada a Home ID, client Michi ID, server Michi ID, origen HTTPS canónico, pin SPKI, generación de confianza y generación de sesión; todos participan en la comparación real.
- Invalidar ante cambio de identidad local, Home, servidor, ancla u origen; revocación de membership; expiración de token.
- Sesión del Servidor A inválida para Servidor B aunque compartan Home.
- Reauth single-flight por contexto; 401 concurrentes no invalidan repetidamente una sesión recién renovada.
- No reenviar mutaciones ambiguas; tokens solo en memoria; reloj monotónico; sin stores adicionales.

## 8. MIM05-07 P0 — AirCat continuidad de sesión

El bearer-loss se mitigó con `importVerifiedHomeSessionFrom()`, pero los transportes derivados copian campos de sesión. Cerrar la posibilidad de que una copia vieja sobreviva a la invalidación del lease principal.

Requisitos:
- Auth provider ligado a la autoridad real; binding exacto identidad/origen; verificar SPKI realmente usado.
- Invalidación coordinada de transportes derivados; cancelar operaciones nuevas tras revocación; renovación segura antes de reanudar transferencias; sin fallback legacy en contextos Home.
- Revisar `pinnedAirCatSession()`, `pinnedOriginalFileSource()`, `readRangeFromRoute()`, `AirCatOperationCoordinator`, `AirCatTransferClient`, `AirCatEligibilityPolicy`, `AirCatRecoveryJournal`.
- Flujo completo: discovery→enrollment→auth→manifest→selection→grant→download→interrupción→Range resume→SHA-256→promoción segura→biblioteca.
- Preservar permisos SAF, integridad, protección de temporales. AirCat solo Michi Devices; sin transcoding.

## 9. MIM05-08 — Home enrollment y UX final

Auditar `HomeEnrollmentCoordinator`, `HomeMembershipStore`, `HomeMembershipPersistence`, `MichiLinkTrustController`, `MichiLinkTrustHost`, `AirCatExperienceHost`, `SyncViewModel`, `DevicesScreen`.

Flujo coherente en cualquier superficie autorizada:
detectado→no vinculado→TLS no configurado si aplica→QR admin→confirmación de confianza→solicitud de membership→pending→aprobación→membership aprobada→sesión autenticada→capabilities operativas.

- El usuario debe ver claramente la acción que falta.
- Nunca pedir credenciales admin en Mobile; sin pairing por botón físico (el botón físico sigue siendo reset).
- Cubrir app close, reinicio Android, pending, aprobación estando fuera, revocación, cambio de identidad, rotación de ancla, fallo de persistencia.
- Nunca llamar conectado a un dispositivo solo descubierto.

## 10. MIM05-09 — Michi Control final

Completar R1.5/R1.6 y adoptar R1.7 solo con contratos publicados verificables.

Cola: jump por instancia, Add Next atómico, append, reorder, delete, clear, transfer, reconcile.
- Consumir `queue_item_id`, `queue_id`, `server_boot_id`, `expected_queue_version`.
- Capturar identidad/precondiciones en el gesto original; nunca sustituir valores de otra cola.
- No omitir `version == 0` por no ser positivo; distinguir campo ausente de cero.
- Eliminar fallbacks inseguros por índice.
- Verificar postcondición real y distinguir ACCEPTED/CONFIRMED/CONFLICT/UNKNOWN_OUTCOME/REJECTED/UNSUPPORTED; nunca éxito solo por HTTP 200.

Playback: play/pause/resume/stop/next/previous/seek/repeat/shuffle/mute/unmute/lifecycle/current-track/NowPlayingBar.
- Mantener la decisión de no incluir slider de volumen en NowPlayingBar.

## 11. MIM05-10 — Handoff y control multidispositivo

Completar transferencia local Mobile↔Micro Server↔Music Player cuando el contrato lo soporte↔otros destinos compatibles.

- Michi Stream es receptor, no servidor independiente; no asumir capabilities por nombre.
- Criterios: autoridad de control inequívoca; correspondencia de track verificable; preservar posición y cola; confirmación del destino; recuperación si falla; protección contra doble reproducción; sin pérdida silenciosa de sesión.
- Nunca enviar IDs MediaStore/SAF como UUID remoto.
- No afirmar atomicidad distribuida sin contrato.
- Falta de capability Player/Stream → ticket específico/handoff.

## 12. MIM05-11 — Eventos, reconexión y recuperación

Auditar `EventClient`, `PlaybackSessionManager`, `ConnectionManager`, `HomeSessionAuthority`.

- Binding por contexto; cerrar listeners viejos; rebind tras rotación; rechazar eventos viejos.
- Detectar reinicio por `server_boot_id`; recuperación de snapshot; backoff; sin tormentas de red; cancelación estructurada.
- Escenarios: reinicio Micro, cambio de red, pérdida Wi-Fi, suspensión Android, expiración de token, revocación, cambio de controlador, dos servidores mismo Home, servidor offline, recuperación posterior.
- La reproducción local no debe bloquearse por problemas de interop.

## 13. MIM05-12 — Pruebas de integración productivas

- Deben atravesar clases Mobile reales, no solo funciones puras. MockEngine no es transporte TLS real.
- Usar el entorno de laboratorio de Antigravity; si se autoriza, Micro de prueba con identidad/biblioteca/volúmenes aislados; nunca tocar música real.
- Escenarios obligatorios:
  - DISCOVERY: Micro nuevo, auto-detección, varios minutos con Devices abierto, Whisker, mDNS, dedup, reinicio, offline, cambio IP.
  - HOME: QR, enrollment, aprobación, auth, renovación, revocación, rechazo de token de otro servidor.
  - CONTROL: selección exacta, duplicados, cola concurrente, conflictos, playback, handoff, recuperación.
  - AIRCAR: manifest, grant, descarga original, interrupción, resume, hash, revocación.
- Niveles: UNIT_JVM, CONTRACT_FIXTURE, ANDROID_INSTRUMENTED, REAL_NETWORK, PHYSICAL_ANDROID, ZIMAOS_PHYSICAL.
- Sin inventar resultados; si falta entorno, implementar lo realizable, marcar NOT_RUN y continuar.

## 14. MIM05-13 — Artefactos finales

- Normal Debug APK, F-Droid Debug APK; Release si existe configuración autorizada.
- SHA-256 de artefactos y SHA exacto del código.
- Matriz de compatibilidad, instrucciones de instalación, runbook de primera conexión y resultados de tests.
- Nunca inventar firma de release; no publicar sin autorización; no afirmar que un APK existe si no se generó; no cambiar applicationId ni romper updates.

## 15. Coordinación Antigravity

Actualizar `Escritorio/MICHI_INTEROP_MOBILE/` y crear:
- `07_MIM_FINAL_INTEGRATION_STATUS.md`
- `08_MIM_FINAL_ACCEPTANCE_MATRIX.md`
- `09_MIM_ANDROID_INSTALLATION.md`
- `10_MIM_RESIDUAL_BLOCKERS.md`
- `11_MICHI_ECOSYSTEM_CONSUMER_HANDOFF.md`

Preservar tickets MS-*/ML-*. Si se necesitan cambios en Player/Stream, crear tickets MP-*/MSTR-* sin modificar esos repos. Leer respuestas R1.7; no adoptar cambios no publicados/incompatibles; registrar SHA exacto.

## 16. Pesos Lote 05

| Área | Peso |
|---|---:|
| Discovery continuo | 10% |
| Caché de verificación | 8% |
| NSD lifecycle | 8% |
| Device Registry + presencia bidireccional | 10% |
| Home Session Authority | 12% |
| AirCat | 12% |
| Enrollment/UX | 8% |
| Michi Control | 8% |
| Handoff/eventos | 8% |
| Integración/tests/artefactos | 12% |
| Documentación/handoff | 4% |

Mantener el porcentaje global MIM separado; reconciliar pesos/subtareas históricas; no arrastrar automáticamente 95% si hubo tareas mal marcadas; sin doble conteo.

## 17. Gates de entrega

`michi-link-client`, `core`, `data`, `player`, `aircat-transfer`, app Normal/F-Droid, lint, Room, arquitectura, instrumentación, regresión UI7/UI9, Quality Gate; añadir gates específicos de interop. No desactivar tests ni alterarlos para acomodar resultados incorrectos. Actualizar los cinco documentos persistentes; registrar defectos/decisiones/restricciones.

## 18. Definición de Done

- Rutas productivas conectadas.
- Discovery operativo/continuo donde corresponda.
- Sin defectos P0/P1 abiertos que bloqueen interop.
- Home sessions usadas correctamente por todos los consumidores.
- AirCat sin auth stale.
- Michi Control con contratos canónicos.
- Handoff con recuperación.
- CI aprobado.
- Artefactos disponibles.
- Matriz de aceptación verificable.

Separar estrictamente `IMPLEMENTATION_COMPLETE`, `INTEGRATION_TESTED` y `PHYSICAL_E2E_CERTIFIED`; nunca declarar el tercero a partir de los dos primeros. No detenerse en 95/97/99%. Si hay blocker externo, documentar causa exacta, continuar tareas independientes y preparar handoff.

## 19. Baseline verificado al iniciar Lote 05

- Mobile `bebba958f1e6bcf979ced3804e31d2a9958af57d`, árbol limpio.
- Micro `6607bb4654f441482e9b95343ce5bf04daa02be4`.
- Link `710cc1753ed2534883469d72981dbaf7f99b766f`.
- Lote 04 publicado; la evolución externa es convergencia, no blocker (D029).
