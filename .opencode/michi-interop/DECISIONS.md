# Decisiones

## D001 — Solo Mobile recibe cambios de código
Micro Server y Link son referencias de solo lectura. Sus hallazgos se entregan como Markdown en `~/Escritorio/MICHI_INTEROP_MOBILE/`.

## D002 — La norma criptográfica son el código y los vectores de Link, no la prosa del handoff
Los documentos de Micro R1.4 usan dominios `michi-home-*`, `\n` y `expires_at`; el código y los vectores usan `michi-link-*`, concatenación directa y `serial`. Mobile se implementó contra los vectores. Ticket MS-001.

## D003 — BLAKE3 directo, sin reflexión
`MichiIdentity` y el nuevo módulo Home usan `org.bouncycastle.crypto.digests.Blake3Digest` (BC 1.77 ya presente). Se elimina la dependencia de reflexión para la derivación de `michi_id`.

## D004 — Token Home separado del token legacy
`michi_home_*` vive en `LinkClient` (RAM + TTL) y nunca se escribe en `TokenStore`/`PairedDeviceRegistry`. `SERVER_CODE` sigue segregado. `LinkAuthStrategyGate` sigue rechazando `HOME_MEMBERSHIP` hasta que la UI/sesión estén cableadas.

## D005 — Cola: identidad de instancia, no de pista
`QueueDto` expone `items[{id,track_id,position}]` y `item_ids`. Delete/reorder/jump usan `queue_item_id`. Donde el productor sólo acepta índice (jump), Mobile resuelve item→index sobre snapshot fresco y exige `queue_version`; el gap se reporta en MS-002.

## D006 — Add-next sin primitiva atómica
El productor ignora `position: next` (MS-003). Mobile hace append + reorder por lista completa de `item_ids` y sólo confirma si observa la pista en la posición siguiente; si no, reporta `ACCEPTED`. No se inventa un endpoint.

## D007 — Errores tipados antes que HTTP status
`MEMBER_REVOKED`, `HOME_SESSION_REQUIRED`, `TLS_REQUIRED`, `REVOCATION_STORE_UNAVAILABLE` y `QUEUE_DEGRADED` se leen del body. Un 403 genérico ya no se etiqueta como “revocado”.

## D008 — AirCat: cinco flags canónicos con fallback legacy explícito
Un peer que anuncia cualquier flag canónico debe tener los cinco; un peer parcial no cae al alias `aircat`. Un peer claramente legacy conserva el alias anterior. La autorización real sigue siendo Home membership + grant; una feature no autoriza.

## D009 — Enrollment probado en JVM, UI pendiente
`HomeEnrollmentCoordinator` implementa challenge/PoP/request/pending/status/approved/auth con persistencia cifrada. No se conectó aún a la pantalla de Devices; se registra como MIM-05.5/MIM-11.2 pendiente. No se declara GO de enrollment físico.

## D010 — Publicación autorizada sólo en un lote anterior
El operador autorizó commit/push/CI del LOTE 01 a `origin/master` (commits `d4082d6f`..`64db675e`, CI `46071123540` verde). LOTE 02 vuelve a la regla por defecto: cambios en working tree, sin commit/push hasta nueva autorización.

## D011 — HomeSessionAuthority única y prueba de token no falsificable
`HomeSessionAuthority` serializa la autenticación con `Mutex`, usa TTL monotónico, generación de sesión, backoff con jitter y revocación terminal. `LinkClient.acceptVerifiedHomeSession` sólo acepta `VerifiedHomeSession`, una prueba de módulo que produce `HomeServerSessionVerifier` tras verificar membership y firma del servidor. Un prefijo no instala nada.

## D012 — Enrollment UI en trust screen, no auto-aprobación
`MichiLinkTrustHost` expone solicitud/pending/refresco/poll/auth por origen. El operador aprueba en WebUI; la app nunca se auto-aprueba ni convierte `/server/info` en conexión.

## D013 — Identidad de instancia en cola
Jump, delete y reorder aceptan `queue_item_id` capturado en el gesto y confirman la postcondición exacta (instancia ausente, secuencia exacta, instancia esperada). `removeFromQueue(index)` queda como compatibilidad y delega al item id si existe.

## D014 — Features: ausente ≠ vacío ≠ false
`ServerInfoDto.verifiedFeatures` devuelve `null` si el campo falta (conservar cache histórica) y una lista (posiblemente vacía) si el servidor lo envió. `ConnectionManager` ya no usa `ifEmpty` para borrar o conservar por accidente.

## D015 — Lifecycle de playback manda sobre `state`
El servidor envía `state=playing|paused` y `lifecycle`; `effectiveState` prioriza lifecycle, de modo que `stopped`/`ended`/`failed` no se convierten en `paused`. `generation_id` se conserva en el estado de sesión.

## D016 — AirCat Home antes que legacy
`AirCatOperationCoordinator` resuelve `HomeSessionAuthority` para un origen Home y falla cerrado si no hay lease; sólo usa deviceToken legacy cuando no existe ancla Home.

## D017 — Estado de acceso ortogonal (MIM-03)
`DeviceAccessState` separa availability, identityVerified, homeAuthorized, authenticated, capabilitiesVerified y authorization. Un peer REACHABLE o con identidad firmada no es Home-authorized; un HOME_ENROLLED sin lease no es authenticated y no habilita AirCat. Un descubrimiento nunca asigna capabilities.

## D018 — Dedup por identidad criptográfica
`LinkDiscovery` elimina observaciones previas con el mismo `michiId` verificado cuando cambia el `deviceId`; `LinkDeviceRosterProjector` deduplica contra la identidad fijada. Un `deviceId` legacy no crea un peer nuevo.

## D019 — Handoff confirmado en destino (MIM-09)
`handoffTo` no pausa el origen ni declara éxito tras un 200 de `transferQueue`. Lee `getPlaybackState`/`getQueue` y exige `playing` + track/índice esperados; si no confirma, deja el audio local activo y reporta el fallo. El índice -1 se normaliza a 0 en la petición y en la postcondición.

## D020 — Reauth de polling y SSE (MIM-07)
`refreshRemotePlayback`/`refreshRemoteQueue` renuevan la sesión Home con `HomeSessionAuthority` antes de leer; `EventClient` recibe un `tokenProvider` que relee el bearer en cada reconnect para no usar un token viejo tras reauth.

## D021 — Gaps de discovery declarados
mDNS `_michi-link._tcp` y Tailscale no tienen auto-discovery en Mobile; el roster Home no se consume (requiere admin). Quedan documentados como GAP, no se presentan como implementados. `LinkAuthStrategyGate` sigue rechazando `HOME_MEMBERSHIP` en el pairing legacy; el enrollment real vive en el trust screen.

## D022 — Autoridad explícita por petición (MIM04-06)
`LinkClient` ya no decide con `isAuthenticated`/`authHeader()`. Cada petición declara `PUBLIC`, `LEGACY_DEVICE`, `HOME_SESSION` o `ADMIN`. Un cliente creado desde un ancla Home (`homeAnchorRequired=true`) falla cerrado si no hay lease válida sobre HTTPS y **nunca** sustituye el bearer Home por el `SERVER_CODE` legacy. `michi_home_*` sólo se adjunta si el origen canónico coincide y el servidor fijado coincide con la sesión.

## D023 — Clave de sesión Home completa (MIM04-06)
`HomeSessionLease` incluye `homeId`, `serverMichiId`, `clientMichiId`, `canonicalOrigin`, `tlsSpkiSha256` y `generation`. `matches(anchor)` exige los cinco; dos servidores del mismo Home —o el mismo servidor con otro origen/pin— no reutilizan el lease. Un `BLAKE3/Ed25519` válido sin esa tupla no autoriza Home.

## D024 — El transporte AirCat pinneado hereda el lease Home (MIM04-07)
`pinnedAirCatSession` copia el token Home verificado y su contexto (origen, servidor, cliente, generación de confianza) al nuevo cliente TLS pinneado. Antes se creaba un `LinkClient` vacío y manifest/authorize/download quedaban sin bearer. La copia falla si el origen canónico no coincide.

## D025 — Whisker y mDNS convergen por identidad (MIM04-02/03/04)
Whisker firma Ed25519+BLAKE3 con replay/TTL/rate; mDNS sólo localiza y su TXT es un hint no firmado. La convergencia agrupa por `michi_id`, conserva endpoints alternativos y sólo asigna roles/features tras `GET /server/info` (`SERVER_VERIFIED`). Nombre, IP, puerto e interfaz nunca son clave. Un `public_key` mDNS ausente no se convierte en mismatch.

## D026 — R1.5 atómico, sin inferencia por versión (MIM04-08)
`LinkClient` envía `queue_item_id`, `server_boot_id`, `expected_queue_version` y `position: "next"` directamente. Los 409 se mapean a `ServerBootMismatch`, `QueueIdMismatch`, `QueueVersionConflict`; el cliente refresca y no reintenta a ciegas. El adaptador legacy por índice sigue explícito y sólo se usa si el host no expone IDs de instancia. No se detecta R1.5 por `version` de la app.

## D027 — SSE atado al transporte y a la generación (MIM04-09)
Cada binding remoto captura una época y un `LinkClient`; una reautenticación Home publica una nueva generación y reconstruye el binding (cierra listeners viejos, toma el transporte actual, reabre SSE y refresca playback+queue). Un evento de una época anterior se descarta. Sin lease Home y sin token legacy no se envía `Bearer ` vacío.

## D028 — Handoff sólo con IDs de servidor (MIM04-10)
Las pistas `STREAMING` se reutilizan sólo si su id no es un URI SAF/MediaStore ni un id numérico; en caso contrario se resuelven contra el catálogo remoto. Un id local nunca se envía como UUID de servidor. El handoff sigue confirmando track/índice/playing antes de pausar el origen.

## D029 — La evolución de Micro/Link es convergencia, no bloqueo
R1.5, R1.6 y las publicaciones sucesivas de Micro Server y Michi Link son la línea de convergencia del ecosistema, no un blocker de Mobile. Mobile fija como objetivo el contrato publicado más reciente (hoy Link `3dcf34a`, Micro `f7d0923` (R1.7.1)) y avanza de forma acumulativa; no espera a que el upstream “deje de moverse”. Un SHA externo nuevo se registra como baseline de convergencia y se compara contra lo implementado. Sólo es BLOCKED una carencia de contrato o un fallo reproducible atribuible a un tercero, no el hecho de que el upstream evolucione. Los NO-RUN por ausencia de servidor/red/hardware son límites de certificación, no del código Mobile.

## D030 — Discovery continuo con bootstrap visible (MIM05-01)
`LinkDiscoveryCoordinator` mantiene Whisker/mDNS mientras Michi Devices está visible. El indicador de búsqueda dura 10 s, pero el socket y NSD siguen recibiendo; un Micro que arranca después se detecta. `stop`/`close` cancelan el scan y liberan socket, lock y NSD. Un refresh manual reinicia sólo el indicador, nunca crea un segundo listener.

## D031 — Caché de verificación por contexto (MIM05-02)
`MichiVerificationCache` liga cada verificación a `michi_id + host + port + server_boot_id hint + public_key hint`. Mantiene verified/mismatch hasta TTL, conserva entradas aunque el peer desaparezca de una emisión, single-flight por contexto y token de request; una respuesta tardía no puede completar un contexto nuevo. Un `/server/info` autoconsistente no se reutiliza para otro endpoint.

## D032 — NSD generacional (MIM05-03)
Cada `start()` crea un `DiscoveryListener` con generación propia; `stop()` invalida la generación, cierra callbacks y cancela timeout. `finishResolve` sólo actúa sobre la generación actual y exactamente una vez; callbacks de unregister/late de una sesión anterior no finalizan la nueva. Cola máxima 32 y timeout de resolución 5 s.

## D033 — Evidencia de identidad separada de posesión (MIM05-04)
`DeviceIdentityEvidence` distingue `ANNOUNCED`, `SELF_CONSISTENT` (`/server/info` con BLAKE3 coherente), `SIGNED_ANNOUNCE` (Whisker), `LEGACY_PAIRED`, `POSSESSION_PROVEN` y `HOME_MEMBERSHIP`. Un `/server/info` autoconsistente no se presenta como autenticación criptográfica completa.

## D034 — Publicación atómica de lease Home (MIM05-06)
`HomeSessionAuthority.stateLock` cubre la comprobación de generación/revocación y la publicación de `activeLease`. `invalidate`/`revoke` usan el mismo lock. Una autenticación que termina después de una invalidación no puede publicar ni reactivar el lease.

## D035 — Guard de autoridad en transportes AirCat derivados (MIM05-07)
`pinnedAirCatSession`/`pinnedOriginalFileSource` aceptan un `authorityGuard` ligado al lease principal. Si la autoridad invalidó o reemplazó el lease, el transporte derivado falla cerrado con `HOME_SESSION_REQUIRED`; no sobrevive como copia de token.

## D036 — Versión 0 e índices de cola (MIM05-09)
`remoteQueueVersionKnown` separa “sin snapshot” de `queue_version = 0`. Las mutaciones envían 0 como precondición real. El jump remoto exige `queue_item_id`; si el host no lo expone, se reporta `UNSUPPORTED` y no se usa el índice legado.

## D037 — Enrollment se proyecta, no se infiere (MIM05-08)
Una sola función pura traduce hechos ya verificados (TLS, identidad, ancla, pending, membership, lease) a `HomeEnrollmentSurfacePhase` y a la acción que falta. Devices, AirCat y `SyncViewModel` consumen esa proyección; `canExplore` exige lease Home autenticado. `ConnectionManager` no publica CONNECTED para un ancla Home sin lease verificado, aunque `/server/info` responda. Un membership persistido gana sobre un pending viejo tras reinicio. No se piden credenciales admin en Mobile ni se autoaprueba.

## D038 — Handoff con confirmación y rollback del huérfano (MIM05-10)
El destino debe confirmar el track exacto (`content_hash` o firma metadata normalizada) y un lifecycle `playing` antes de pausar el origen. El match laxo por título/artista queda prohibido. Si el destino no confirma, o el epoch cambió, Mobile pausa el destino que él mismo inició y conserva el audio local; no se destruye cola/posición. No se afirma atomicidad distribuida.

## D039 — SSE sin replay y con bearer actual (MIM05-11)
Cada reconnect relee el bearer Home vigente; 401 y respuestas no-SSE se reportan como error, nunca CONNECTED. `replay=0` evita reenviar eventos de una sesión anterior; el binding/generación del playback descarta eventos tardíos. Reinicio de servidor, cambio de IP y recuperación offline se prueban con transporte real y MockEngine, no con funciones puras.

## D040 — Presencia Mobile serverless es un gap contractual (MIM05-05)
El perfil `michi-mobile` de R1.7 sigue exigiendo `host`/`port` en el announce. Mobile no ejecuta un servidor HTTP permanente y no anuncia un puerto ficticio. Se mantiene el ticket `ML-006` hasta que Link/Micro definan presencia serverless/foreground normativa. Mobile sigue siendo consumidor de discovery/control.

## D041 — Lote 05 se publica como unidad verificada
El commit `6231a8c3215fac13f36b3ea65927013359d7ed1c` agrupa código productivo y tests JVM de Lote 05. La documentación/evidencia se actualiza en un commit posterior con el SHA y el run de CI; no se reescribe el commit de implementación ni se usa force. La falta de entorno real sigue siendo NOT_RUN, no un blocker de código. El primer CI (`46199616828`) falló en `EventClientTest` por ocultar `ERROR` antes del backoff; `98c3ff17b99a0fb7a555a3dd86d6358741d79695` mantiene el error observable y el CI `46201374203` quedó 9/9 verde.

## D042 — Evidencia de verificación por endpoint, no por Michi ID (MIM06-01)
`MichiVerificationCache` liga cada resultado a `michi_id + scheme + host + port + network/discovery generation + server_boot_id hint + public_key hint`. `snapshot()` devuelve filas por contexto; `SyncViewModel` converge las observaciones originales de Whisker/mDNS con la evidencia de cada endpoint. Un resultado de IPv4/HTTP/boot-A no autoriza IPv6/HTTPS/boot-B. TTL monotónico, single-flight por contexto, límite de concurrencia, cancelación y backoff acotado; un fallo transitorio no crea un storm de requests.

## D043 — ML-006 serverless presence (MIM06-02)
Mobile emite un datagrama firmado `client_presence` sobre `224.0.0.167:53318` con `presence_mode=serverless_client`, sin `host`/`port`, roles `mobile_player|remote_controller|sync_client`, TTL 60, generación monotónica y emisión 20–30 s. Firma `michi-link-client-presence-v1\n` + JSON compacto ordenado sin `signature`. Solo foreground; no crea un servidor HTTP ni un receptor de streaming. Micro debe ver `reachable=false` y `receiver_available=false`; no autoriza Home.

## D044 — Lease Home revalidada contra identidad y membership (MIM06-03)
`ensureAuthenticated` no reutiliza un lease sin comprobar identidad local actual, `clientMichiId`, `serverMichiId`, Home ID, origen HTTPS, SPKI, trust epoch, generación de sesión, vigencia monotónica y membership vigente. Una identidad regenerada o membership reemplazada invalida el transporte y falla cerrado. `invalidateIfGeneration` evita que un 401 viejo invalide una sesión recién renovada.

## D045 — AirCat derivado exige el pin del lease (MIM06-04)
`pinnedAirCatSession` y `pinnedOriginalFileSource` solo aceptan el SPKI, origen, servidor y cliente autorizados por la sesión Home vigente. Un pin pasado por parámetro no es suficiente. La importación del bearer falla si falta el SPKI o el cliente/servidor no coinciden; el transporte derivado queda cerrado tras invalidar la autoridad.

## D046 — Control captura el gesto, no el estado posterior (MIM06-05)
Jump/remove/reorder/add/clear/repeat/shuffle capturan endpoint, queue ID, item ID, track esperado, version (incluido 0), boot ID, generación de sesión y command ID al gesto. La corrutina no sustituye esos valores por un refresco posterior. El handoff captura cola/posición antes de suspender; una cola vacía en el instante del gesto usa el primer snapshot pre-suspend, nunca un refresco tardío. HTTP 200 no confirma postcondición.


## D047 — `pair/start` es admin-only en R1.7.2 (LOTE 07)
`crates/michi-api/src/auth.rs` incluye `/pair/start` y `/pair/qr` en `is_admin_route()`. Mobile no crea ni pide una sesión admin. Para Micro `SERVER_CODE` el único camino es un QR generado por el administrador y reclamado por el endpoint público `POST /api/v1/pair/qr/{uuid}/claim`. Se elimina `startCodePairing` y cualquier intento anónimo de `pairStart`.

## D048 — Home tiene prioridad sobre SERVER_CODE (LOTE 07)
Si `/server/info` anuncia `michi_home_id` no vacío, `home_tls_spki_pinned` o estrategia `HOME_MEMBERSHIP`, la UI abre el enrollment Home existente. `SERVER_CODE`/PIN nunca se presenta como sustituto. Si TLS no está configurado se muestra un diagnóstico específico; si el certificado no es confiable se muestra `BLOCKED_TLS_UNTRUSTED` y no se cae a HTTP.

## D049 — El QR legacy es un UUID reclamado, no una sesión de PIN (LOTE 07)
`PairingQrClassifier` separa Home, `michi://pair` y `legacy_server_code_v1` (UUID crudo o JSON con UUID) antes de cualquier decisión de confianza. El claim verifica identidad y capacidades del servidor, persiste sólo tras un token válido y no declara `CONNECTED` sin una operación protegida. El UUID no se envía a `pair/start` ni se combina con un PIN.

## D050 — Sesión de receptor antes del código (LOTE 07)
Para `RECEIVER_BUTTON` el código lo muestra el receptor después de entrar en modo pairing. Mobile abre la sesión con challenge (`pairStart` con prueba Ed25519), espera el código (`WAITING_FOR_PIN`) y confirma exactamente esa sesión. Inicio y confirmación tienen single-flight; un código incorrecto conserva la sesión para los intentos restantes y una expiración la descarta.

## D051 — CA de laboratorio sólo en debug, opt-in (LOTE 07)
`-PmichiLabCa=/ruta/ca.crt` inyecta el ancla y un `network_security_config.xml` con `debug-overrides` únicamente en el source set debug. Sin la propiedad no se genera nada y se borra el ancla previa (es un `input`). X.509, hostname/SAN y pin SPKI siguen activos; release Normal/F-Droid no contiene el archivo ni la configuración. No se commitea CA ni clave privada.


## D052 — LOTE 07 se publica en rama y PR draft, sin merge (2026-11-29)
La rama `fix/lote07-pairing-recovery` se empuja a `origin` sin force y se abre el PR draft #33 contra `master` únicamente para disparar CI (el workflow no corre en push a ramas de trabajo). El merge queda prohibido en este lote; no se usa admin bypass ni se reescribe historia. El HEAD de código `a5e34023` obtuvo 9/9 jobs verdes en el run `46328202852`; el commit documental posterior se valida con el mismo workflow al actualizar el PR.


## D053 — El QR `michi/v1` declara, no dirige (LOTE 07.1)
Se acepta el payload real de R1.7.3 sólo con versión `v1`, UUID y URL sintáctica segura. La URL nunca se usa como endpoint ni para crear un cliente: debe coincidir con el peer descubierto (host, esquema y puerto TLS/HTTP). Un origen distinto se rechaza antes del claim. El claim se hace contra el peer con identidad Ed25519 y PoP verificados.

## D054 — Home membership se reutiliza antes de pedir QR (LOTE 07.1)
`preparePairingDetailed` consulta anchor, membership y lease Home antes de devolver `HOME_ENROLLMENT_QR`. Sólo una operación protegida convierte una lease en `CONNECTED`; membership sin operación queda en reintento, y revocación es explícita. Un QR legacy nunca sustituye Home.

## D055 — `pair/start` R1.7.3 no es fallback (LOTE 07.1)
R1.7.3 acepta `pair/start` anónimo con challenge Ed25519, pero crea una sesión con PIN administrativo. Mobile lo usa sólo en receptores compatibles con sesión previa al código; Micro Home-capable va a Home y Micro legacy va al QR público. Android no recibe credenciales admin.

## D056 — La CA de laboratorio es input de contenido, no sólo ruta (LOTE 07.1)
`MichiLabCaPolicy` valida PEM/X.509, rechaza claves privadas y archivos inválidos; el task declara el archivo como input y borra el ancla si se quita la propiedad. Sólo debug; release/F-Droid release no contienen el ancla. X.509, hostname/SAN y pin SPKI siguen activos.

## D057 — Epoch de pairing y claim (LOTE 07.1)
Cada preparación/claim captura un epoch monotónico; cancelar o iniciar otro servidor lo invalida. Una respuesta tardía no puede marcar `CONNECTED`, persistir un token ni pisar el flujo nuevo. El claim consume el QR en servidor, pero si queda obsoleto no se persiste.

## D058 — R1.7.3 exige serializar defaults Home (LOTE 07.1)
`purpose=home_enrollment`, `membership.version` y `membership.roles` no pueden omitirse. Se anotan con `@EncodeDefault`; el enrollment/auth real contra Micro R1.7.3 lo confirma. No se cambió el contrato Link, sólo la codificación de DTOs existentes.


## D059 — LOTE 07.1 se publica en PR #33 y CI 9/9 (2026-11-30)
La rama `fix/lote07-pairing-recovery` se actualiza con push normal; el PR #33 sigue draft. El HEAD de código `69ed438b` obtuvo **9/9 jobs PASS** en el run `46339744461` (Lint, Unit Normal/F-Droid, Room, Build Normal/F-Droid, Instrumented API 36, UI7 Release Gate y Quality Gate). No se mergea ni se usa force/admin. El commit documental posterior se valida con el mismo workflow.


## D060 — ED25519 también exige PIN en R1.7.3.1 (LOTE 07.3.1)
`PairConfirmRequest.pin` es `String` obligatorio para toda estrategia y Micro muestra el PIN sólo por el canal admin HTTPS. Mobile abre la sesión con challenge Ed25519, deja el flujo en `WAITING_FOR_PIN` y confirma esa misma sesión; no auto-confirma, no sintetiza ni registra PIN. La UI de Devices/Sync pide el código real.

## D061 — Fixtures R1.7.3.1 compartidos, no inventados (LOTE 07.3.1)
Los tests usan el server-info, QR legacy y QR Home exportados por Micro R1.7.3.1. Cualquier cambio silencioso de nombre/tipo/estructura rompe el test de contrato antes de una prueba física.

## D062 — Divergencias toleradas se documentan, no se “arreglan” cambiando Link (LOTE 07.3.1)
`QrClaimRequest.client_device_id` no es el campo nominal del `QrClaimBody` 3.1 (`device_name/device_type`); serde ignora el desconocido y devuelve un `device_id` autoritativo. No se cambia el contrato Link unilateralmente. El body legacy de `/pair/start` queda delimitado a servidores `PLAYER_PASSWORD/LEGACY`, nunca Micro.

## D063 — SSE vigente; WSS no se inventa (LOTE 07.3.1)
Mobile consume `/api/v1/events/sse`; Micro también expone `/api/ws`, pero no hay consumidor Mobile ni requisito funcional actual. No se añade un segundo canal ni se certifica WSS sin prueba real.


## D064 — LOTE 07.3.1 publica código y CI 9/9 (2026-11-30)
La rama `fix/lote07-pairing-recovery` recibe los commits `2a4d31a9` (PIN Ed25519) y `26e46e2f39f3fa235b9bd766b8382361ba5ab140` (fixtures/tests) con push normal. El run `46522797740` sobre `26e46e2f39f3fa235b9bd766b8382361ba5ab140` quedó **9/9 PASS**. PR #33 sigue draft; no se mergea ni se usa force/admin. La documentación se publica en un commit posterior y su HEAD se valida con el mismo workflow.


## D065 — `MEMBERSHIP_STALE` no es revocación (LOTE 07.3.2)
El Micro final rechaza memberships con `serial` menor al durable (`403 MEMBERSHIP_STALE`). Mobile limpia el certificado/pending local, publica `HomeSessionPhase.MEMBERSHIP_STALE`/`HomeEnrollmentSurfacePhase.STALE` y exige un QR nuevo; no lo etiqueta como `MEMBER_REVOKED` ni conserva una lease utilizable. `MEMBERSHIP_STORE_UNAVAILABLE` es BACKOFF temporal y no borra membership.

## D066 — Certificación sólo contra el commit final (LOTE 07.3.2)
La convergencia se ejecutó contra Micro `6b2dc75e02dc1889c8b9a7e24f9557ddef7f4920` y su imagen `r1.7.3.1-6b2dc75e02`; `/server/info` debía anunciar ese commit. Los resultados de `a1d04ec7`/`9c6232c` son históricos y no certifican 07.3.2.

## D067 — PIN real, no simulado (LOTE 07.3.2)
El test se ejecutó contra `6b2dc75` y quedó en el commit `b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b`.
`R1732PinLabTest` usa un challenge Ed25519 real, lee el PIN del endpoint admin HTTPS y confirma exactamente la sesión iniciada. Un segundo confirm falla. No se sintetiza, registra ni persiste el PIN.


## D068 — LOTE 07.3.2 publica código y CI 9/9 (2026-11-30)
La rama `fix/lote07-pairing-recovery` recibe `62a4e6d0` (stale/revocation) y
`b5c9af5f2dd4f2914c15d400b38df9e1322f0c9b` (PIN lab test) con push normal. El
run `46544195795`, intento 2, sobre `b5c9af5f` quedó **9/9 PASS**
(https://github.com/pitydah/michi-music-mobile/actions/runs/46544195795). El
intento 1 falló sólo en Job A por HTTP 429 de Maven Central; el rerun `--failed`
pasó sin cambio de código. PR #33 sigue draft; no se mergea ni se usa
force/admin. La documentación se publica en un commit posterior y se valida con
el mismo workflow.


## D069 — El timeout de `GenreDetailHeaderComposeTest` fue flaky, no regresión (LOTE 07.3.2)
El run documental `46548541776` falló en Job G por `ComposeTimeoutException` en
`detailHeaderAndRowsStayInsideTheBandAt480DpAndTwoXFont`. El mismo test pasó
5/5 en el emulador local y el rerun `--failed` del workflow quedó **9/9 PASS**
sin cambios de código ni de test. No se relajó el timeout ni se excluyó la
prueba.


## D070 — `MEMBERSHIP_STORE_CORRUPT` es fail-closed recuperable (2026-12-01)
Un `503 MEMBERSHIP_STORE_CORRUPT` no es revocación ni stale: Mobile conserva la membresía local, no publica lease, expone `HomeSessionPhase.MEMBERSHIP_STORE_CORRUPT`/`STORE_CORRUPT` y aplica un backoff de 60 s para diagnóstico. No se reintenta agresivamente ni se borra persistencia.

## D071 — `SESSION_STORE_UNAVAILABLE` es BACKOFF (2026-12-01)
Un lock/envenenamiento del store de sesiones del servidor es temporal: `BACKOFF` acotado, credenciales conservadas, sin `REVOKED`.

## D072 — Limpieza stale/revocada con CAS (2026-12-01)
`clearMembershipIf` compara el `HomeMembershipDto` completo bajo lock. Si una membresía más nueva reemplazó la observada, no se borra; se devuelve `MEMBERSHIP_SUPERSEDED` y se reintenta. La revocación tardía tampoco borra una membresía nueva.

## D073 — Certificación contra `64d831a1` (2026-12-01)
La imagen `r1.7.3.2-64d831a142`, su digest, el tarball `318df524…` y `/server/info` deben coincidir con `64d831a1425ae7dfeb70c2094a0172502c9984f9`. `6b2dc75`/`a1d04ec7` son históricos y no certifican este cierre.

## D074 — Control real no se simula (2026-12-01)
El lab no tiene output/receptor pareado; `play` devuelve `409 NO_OUTPUT_SELECTED`. Se verifican volume/stop, pero play/pause/resume/seek/queue/handoff real quedan NOT_RUN hasta disponer de un output real.


## D075 — Publicación de R1.7.3.2 y estabilidad instrumentada (2026-12-01)
El cierre se publicó en `03df176f` (Home corrupt/CAS), `cfd1d8fa` (tests Home) y
`a3bced8a` (lab AirCat/SSE/PIN). CI código `46746783142` quedó **9/9 PASS** en el
intento 3. Los intentos 1 y 2 fallaron en tests instrumentados distintos y no
relacionados (`GenreLibraryPanelComposeTest` y `MetadataEditorLibraryReopenInstrumentedTest`);
ambos pasaron enfocados/localmente y la suite completa local, sin cambios de
código ni debilitamiento de tests. La documentación se publica en un commit
posterior y su CI se valida por separado.


## D076 — CI documental de R1.7.3.2 (2026-12-01)
El commit documental `9aefe0371ff5b23ad5d0f82ee0b869879f0321cb` pasó CI run `46757233378` en intento 2, **9/9**. El intento 1 falló en `TrackAvailabilityCheckerTest` por un `IOException` de descarga de artefacto Robolectric (infraestructura), no por código; el rerun quedó verde. HEAD final de publicación 9aefe0371ff5b23ad5d0f82ee0b869879f0321cb; PR #33 sigue draft.


## D077 — CAS con resultado explícito y borrado durable (2026-12-02)
`clearMembershipIf` compara y elimina bajo un lock estático compartido por instancias del proceso. Devuelve `CLEARED` sólo con `commit()` exitoso, `SUPERSEDED` si existe otra membresía y `STORAGE_FAILED` si la escritura falla. El default no atómico se elimina; las implementaciones deben ser explícitas.

## D078 — Seam AirCat test-only aislado (2026-12-02)
`LinkClient.createForTest` y el transporte pinned de laboratorio se marcan `@MichiTestOnly` con `RequiresOptIn(ERROR)` y `@JvmSynthetic`. Producción no puede usarlos accidentalmente; la ruta productiva conserva pinner, CA, hostname y redirects cerrados. `assumePinnedAirCatForTest` sigue siendo sólo una bandera de test.

## D079 — Certificación bloqueada por freeze ausente (2026-12-02)
No existe `R1732_SERVER_FREEZE_HANDOFF.json` aprobado. No se certifican `64d831a1`, `6b2dc75` ni `a1d04ec7` como definitivos. PIN/QR/Home/AirCat/SSE final quedan `BLOCKED_WAITING_SERVER_FREEZE`; el cierre local se publica igualmente.


## D080 — Freeze d8b9aaaf válido y certificado parcialmente (2026-12-02)
El handoff `FROZEN_CANDIDATE` validó `d8b9aaafa64b78b347ea49a86d1515c9db75d760`, CI 23/23, imagen `r1.7.3.2-d8b9aaafa6` y tarball `0e2cdc67…`. Se ejecutó el lab real contra ese freeze: PIN/QR/Home/TLS/AirCat original/SSE/Control commands PASS; AirCat cancel/resume/mid-stream, Control handoff, SSE reconnect/restart y físico NOT_RUN. `64d831a1` queda histórico.
## D-R1732-01 — Merge autorizado y sin force
El operador autorizó el merge de PR #33. Se usó merge commit normal, preservando los 44 commits; no squash, rebase, force, admin ni borrado de rama. `master` no está protegido, pero se mantuvo el flujo PR + CI.

## D-R1732-02 — Micro no se asume congelado
`d8b9aaaf` queda `HISTORICAL_ONLY` hasta que Antigravity publique un `main` integrado y un handoff de freeze verificable. El estado es `BLOCKED_WAITING_SERVER_FREEZE`; no se inventan SHAs, imágenes ni runs.

## D-R1732-03 — Aprobación tardía con fence durable
`HomeMembershipPersistence.saveMembershipIf` compara request/pending/certificado y escribe secuencia, membresía, pending y outcome en un solo commit. Una aprobación vieja devuelve `ENROLLMENT_SUPERSEDED` y no borra estado nuevo.

## D-R1732-04 — Lease ligada a generación de membresía
`HomeSessionLease.membershipSerial` y el set de roles se comparan en la reutilización; un cambio de serial/roles o un reemplazo durante `/auth/session` obliga a autenticar de nuevo y nunca publica el token viejo.

## D-R1732-05 — APK 868 desde master integrado
Los APK se construyen desde `16f2d63b`, no desde la rama ni desde el APK de instrumentación. ZimaOS y harness efímero tienen CAs y artefactos separados; estándar/F-Droid/release no llevan CA.
