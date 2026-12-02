# Backlog MIM

## R1.7.3.2 integrated master — 2026-12-02

| Gate | Estado |
|---|---|
| Merge PR #33 / master integrado | **PASS** (`16f2d63b`) |
| Master CI 9/9 | **PASS** (`46975008809` intento 2) |
| APK 868 / CA separation | **PASS** |
| Micro integrated freeze | **BLOCKED_WAITING_SERVER_FREEZE** |
| Physical certification | **NOT_RUN** (separate) |

Pesos definidos antes de ejecutar el lote. Avance = suma de subtareas implementadas con diff + wiring. La verificación se mide aparte (JVM / Android / red / físico).

| Hito | Peso | Estado | Avance | Evidencia |
|---|---:|---|---:|---|
| MIM-01 Contratos y baseline | 8% | DONE | 8.0/8 | Matriz `04_MATRIZ_CONTRATOS.md`; baseline verificado |
| MIM-02 Identidad y criptografía | 8% | TESTED_JVM | 8.0/8 | `HomeAuthCryptoTest` golden vectors |
| MIM-03 Discovery y capacidades | 8% | TESTED_JVM | 8.0/8 | Whisker+mDNS, convergencia por michiId, verificación server/info; roster admin NO-RUN |
| MIM-04 Transporte y confianza | 10% | TESTED_JVM | 10.0/10 | `homeTransportRefusal`, SPKI pin, tests |
| MIM-05 Enrollment | 12% | TESTED_JVM + UI parcial | 10.0/12 | Coordinator + store + trust UI; faltan hosts/estados |
| MIM-06 Membership y auth mutua | 14% | TESTED_JVM | 13.0/14 | Verificadores + coordinator + autoridad de sesión; falta revocación E2E |
| MIM-07 Sesiones y reconexión | 10% | TESTED_JVM | 9.0/10 | Authority + rebinding SSE por generación + reauth; E2E real NO-RUN |
| MIM-08 Control y cola | 12% | TESTED_JVM | 12.0/12 | R1.5 atómico por instancia, precondiciones, 409 tipados, lifecycle/mute |
| MIM-09 Handoff | 6% | TESTED_JVM | 5.5/6 | Confirmación exacta de track/índice/playing antes de pausar origen; falta E2E físico |
| MIM-10 AirCat Strict | 7% | TESTED_JVM | 7.0/7 | 5 flags + lease Home heredada por transporte pinneado; E2E real NO-RUN |
| MIM-11 UI y cierre | 5% | IMPLEMENTED_TESTED_JVM | 4.5/5 | Trust UI, fases TLS/diagnostics; instrumentado PASS, red/físico NO-RUN |
| **Total** | **100%** | | **95.0%** | Implementación; certificación separada (red/físico NO-RUN) |

## Lote 04 — sprint acumulado (2026-11-28, working tree)

Pesos del sprint Lote 04 (suma 100, no se suman al denominador global para evitar doble conteo):

| Hito | Peso | Estado | Avance | Evidencia |
|---|---:|---|---:|---|
| MIM04-02 Whisker productivo | 12% | IMPLEMENTED_TESTED_JVM | 12.0/12 | BLAKE3 directo, rate/TTL/replay/dedup, interfaz/TTL 1, lock; red real NO-RUN (certificación) |
| MIM04-03 mDNS NSD | 12% | IMPLEMENTED_TESTED_JVM | 12.0/12 | `MichiNsdDiscovery` API 34 callback, IPv4/IPv6, TXT R1.6, lost, restart; vectores r16 |
| MIM04-04 Registro/convergencia | 10% | IMPLEMENTED_TESTED_JVM | 10.0/10 | convergencia por michi_id + `/discovery/status` + `server/info` R1.6; identidades separadas |
| MIM04-05 UX Michi Devices | 8% | IMPLEMENTED_TESTED_JVM | 8.0/8 | fases TLS no configurado/TLS/protocolo, diagnóstico verificado, sin “Conectado” falso |
| MIM04-06 Home auth runtime | 18% | IMPLEMENTED_TESTED_JVM | 17.0/18 | política explícita, lease completo, single-flight, reauth 401 sólo lecturas; E2E real NO-RUN |
| MIM04-07 AirCat Home E2E | 10% | IMPLEMENTED_TESTED_JVM | 9.0/10 | `pinnedAirCatSession` hereda bearer; servidor real NO-RUN |
| MIM04-08 R1.5 queue/playback | 12% | IMPLEMENTED_TESTED_JVM | 12.0/12 | DTOs, atomicidad, precondiciones, 409 tipados, lifecycle, reconcile UI |
| MIM04-09 EventClient por contexto | 7% | IMPLEMENTED_TESTED_JVM | 7.0/7 | rebinding por generación, cierre de listeners, refresco; red real NO-RUN |
| MIM04-10 Control/handoff | 5% | IMPLEMENTED_TESTED_JVM | 5.0/5 | comandos canónicos, guard de IDs locales |
| MIM04-11 Tests/laboratorio A–O | 6% | TOOLING_PARTIAL | 5.0/6 | vectores R1.6, JVM e instrumentación; red/física NO-RUN |
| **Total Lote 04** | **100%** | | **97.0/100** | Implementación; certificación de red/física separada (NO-RUN). |

## Desglose de subtareas

### MIM-01 (8)
- 1.1 Inventario endpoint/auth/transporte/errores — 4 ✅
- 1.2 Baseline y pin Link — 1 ✅
- 1.3 Registro de divergencias con propietario — 3 ✅

### MIM-02 (8)
- 2.1 Base64URL estricto + dominios canónicos — 2 ✅
- 2.2 Membership (roles ordenados, serial, raíz) — 2 ✅
- 2.3 Server auth + `server_signature` antes de token — 2 ✅
- 2.4 Persistencia/recuperación de identidad — 2 ✅ (heredado verificado)

### MIM-03 (8)
- 3.1 `server/info` coherencia BLAKE3 — 2 ✅
- 3.2 5 flags AirCat + proyección `featuresMap` — 3 ✅
- 3.3 Gating por `HOME_MEMBERSHIP` activo — 2 🟡 (1.5/2; lease + access state, sin roster)
- 3.4 Source binding/dedup discovery — 1 ✅ (heredado + dedup por michiId)

### MIM-04 (10)
- 4.1 HTTPS + SPKI pin obligatorio — 3 ✅
- 4.2 Sin trust-all/redirect/downgrade — 2 ✅
- 4.3 Home calls sobre transporte pinneado — 2 ✅
- 4.4 Rotación de raíz/pin con QR nuevo — 2 ✅
- 4.5 Sin secretos en backup/logs — 1 ✅

### MIM-05 (12)
- 5.1 Challenge + PoP + request — 3 ✅
- 5.2 Persistencia pending + claim — 2 ✅
- 5.3 Polling acotado/cancelable — 2 ✅
- 5.4 Approved + verificación + persistencia — 2 ✅
- 5.5 UI QR → pending → approved — 3 🟡 (1.0/3; trust screen sí, hosts/estados no)

### MIM-06 (14)
- 6.1 Verificación membership contra raíz — 3 ✅
- 6.2 Challenge/client proof/session — 3 ✅
- 6.3 Server membership + firma antes de token — 3 ✅
- 6.4 Perfil `HOME_MEMBERSHIP` sin quitar gate — 2 🟡 (1/2; enum+gate, sin UI)
- 6.5 Permisos/revocación — 3 🟡 (2/3; mapeo y fail-closed, sin revocación real)

### MIM-07 (10)
- 7.1 Errores tipados 401/403/503 — 2 ✅
- 7.2 Token Home TTL/autoridad única — 2 🟡 (1/2)
- 7.3 Política de reauth/clear session — 2 ✅ (authority + polling/SSE)
- 7.4 Single-flight/stale fencing — 2 ✅
- 7.5 Backoff/cancelación — 2 ✅

### MIM-08 (12)
- 8.1 DTO items/version/degraded — 3 ✅
- 8.2 Comandos canónicos — 2 ✅
- 8.3 Reorder/delete por item id — 2 ✅
- 8.4 Jump por item + fencing — 2 ✅ (cliente)
- 8.5 Repeat/shuffle aliases — 1 ✅
- 8.6 UI degraded/duplicados — 2 🟡 (1.5/2; falta reconcile)

### MIM-09 (6)
- 9.1 Autoridad única conservada — 2 ✅
- 9.2 Item ids/posición en handoff — 2 🟡 (1.5/2; confirmación de destino, falta recuperación completa)
- 9.3 Sin doble reproducción/rollback — 2 ✅ (heredado)

### MIM-10 (7)
- 10.1 Grant/CA/SPKI — 2 ✅ (heredado)
- 10.2 5 flags — 2 ✅
- 10.3 Sesión Home compartida — 1 ✅ (AirCat; falta E2E)
- 10.4 Resume/Range/hash — 2 ✅ (heredado)

### MIM-11 (5)
- 11.1 UI cola degradada/duplicados — 2 ✅
- 11.2 UI enrollment Home — 1 🟡 (0.75/1; trust screen)
- 11.3 UX TLS/revocación — 1 🟡 (0.25)
- 11.4 Docs/runbook/F-Droid — 1 🟡 (0.75; runbook Home)

## Convergencia upstream (no bloqueante)

La evolución de Micro Server y Link es la línea de convergencia, no un blocker (D029). Mobile implementa contra el contrato publicado más reciente y acumula diferencias, sin esperar a que el upstream se congele.

- MS-001..MS-008 cerrados en origen (R1.5/R1.6 según `06_TICKETS_RESUELTOS.md`); ML-001..ML-005 cerrados en Link.
- R1.6 es el baseline de convergencia vigente: Link `710cc17`, Micro `db7a2b6`.
- Pendiente Mobile: consumir `/api/v1/discovery/status`, campos nuevos de `/server/info` (`device_type`, `ready`, `tls_ready`, `tls_port`, `discovery`), UX de TLS no configurado, vectores `r16-universal-discovery-vectors.json`, reauth por `server_boot_id` tras 401 y acciones de cola degradada.
- GAP Mobile conocidos: roster Home no consumido; laboratorio real A–O sin ejecutar.
- NO-RUN de certificación: red real, ZimaOS, AirCat/Home E2E y dispositivo físico. Es ausencia de entorno, no del contrato.

## Siguiente tarea exacta

Completar MIM06-07: Home/AirCat/Control/biblioteca y ML-006 desde Android físico contra Micro R1.7.1 `f7d0923` en LAN/ZimaOS (Stages A–E, p50/p95). `ML-006` ya está publicado e implementado; `MP-001`/`MSTR-001` siguen fuera de alcance. No inventar firma de release.

## Cierre de convergencia R1.6 (2026-11-28)

- `GET /api/v1/discovery/status` modelado/consumido; `/server/info` R1.6 (`device_type`, `ready`, `tls_ready`, `tls_port`, `deployment_platform`, `discovery`) nullable y compatible R1.5.
- UI `TLS_NOT_CONFIGURED` honesta; no “Conectado” falso y sin Home/Control/AirCat desde transporte sin TLS.
- Vectores `r16-universal-discovery-vectors.json` en tests JVM de TXT/convergencia; identidad cambiada, endpoints IPv4/IPv6, secretos y TTL/replay cubiertos.
- Reauth 401 single-flight sólo para lecturas; 409/boot mismatch refrescan snapshot sin reintentar mutaciones; `QUEUE_DEGRADED` tiene reconcile UI.
- La evolución R1.6 de Micro/Link es convergencia, no blocker (D029). Único límite restante: certificación real LAN/ZimaOS/física, `NOT_RUN`.

## Lote 05 — Final Integration (2026-11-28, working tree)

Pesos del mandato (suma 100; no se suman al global para evitar doble conteo):

| Área | Peso | Estado | Avance |
|---|---:|---|---:|
| Discovery continuo | 10% | IMPLEMENTED_TESTED_JVM | 10.0/10 |
| Caché de verificación | 8% | IMPLEMENTED_TESTED_JVM | 8.0/8 |
| NSD lifecycle | 8% | IMPLEMENTED_TESTED_JVM | 8.0/8 |
| Device Registry + presencia bidireccional | 10% | PARTIAL | 7.0/10 |
| Home Session Authority | 12% | IMPLEMENTED_TESTED_JVM | 11.0/12 |
| AirCat | 12% | PARTIAL_TESTED_JVM | 10.0/12 |
| Enrollment/UX | 8% | IMPLEMENTED_TESTED_JVM | 6.0/8 |
| Michi Control | 8% | IMPLEMENTED_TESTED_JVM | 7.0/8 |
| Handoff/eventos | 8% | IMPLEMENTED_TESTED_JVM | 7.0/8 |
| Integración/tests/artefactos | 12% | PARTIAL_TESTED_JVM | 7.0/12 |
| Documentación/handoff | 4% | PARTIAL | 3.0/4 |
| **Total Lote 05** | **100%** | | **84.0/100** |

### Cierre P1 locales (2026-11-28, continuación)

Implementación commiteada en `6231a8c3215fac13f36b3ea65927013359d7ed1c` y corregida en `98c3ff17b99a0fb7a555a3dd86d6358741d79695`; CI `46201374203` **9/9 PASS**.

- **MIM05-08:** proyección única `HomeEnrollmentSurfacePhase` consumida por Devices, AirCat y `SyncViewModel`; `ConnectionManager` exige lease Home verificado. Tests de pending/aprobación tras reinicio/revocación/identidad/fallo de persistencia y UI Robolectric.
- **MIM05-10:** confirmación acotada de track+lifecycle; rollback del destino huérfano; audio local preservado; matching exacto hash/firma metadata; tests de destino que no confirma, cola vacía, track ausente y cambio de controlador.
- **MIM05-11:** tests de restart SSE, bearer releído, handshake no-SSE, evento malformado, cambio IP y recuperación offline.
- **MIM05-12:** integración JVM sobre `HomeEnrollmentCoordinator`+`LinkClient`, `PlaybackSessionManager` y `ConnectionManager`; instrumentado/APK se ejecutan en el cierre.
- **Pendiente:** `ML-006` (presencia Mobile serverless), `MP-001`/`MSTR-001` (handoff Player/Stream), certificación LAN/ZimaOS/física y firma de release.

## Lote 06 — Final Corrective Closure & ZimaOS Readiness (2026-11-29, working tree)

Pesos del mandato (suma 100; se miden aparte del global histórico):

| Área | Peso | Estado | Avance |
|---|---:|---|---:|
| MIM06-01 Caché/convergencia por endpoint | 15% | IMPLEMENTED_TESTED_JVM | 14.0/15 |
| MIM06-02 Discovery + ML-006 serverless | 15% | IMPLEMENTED_TESTED_JVM | 13.0/15 |
| MIM06-03 HomeSessionAuthority final | 15% | IMPLEMENTED_TESTED_JVM | 14.0/15 |
| MIM06-04 AirCat strictly pinned | 10% | IMPLEMENTED_TESTED_JVM | 8.0/10 |
| MIM06-05 Control intención inmutable | 10% | IMPLEMENTED_TESTED_JVM | 7.5/10 |
| MIM06-06 Enrollment/biblioteca/UX | 10% | PARTIAL_TESTED_JVM | 7.0/10 |
| MIM06-07 Integración Micro real | 20% | PARTIAL_REAL_TLS | 5.0/20 |
| MIM06-08 Docs/porcentajes/APK | 5% | IMPLEMENTED_TESTED | 5.0/5 |
| **Total Lote 06** | **100%** | | **73.5/100** |

- **Núcleo MIM06-01..06:** 63.5/75 (84.7% del peso del núcleo), JVM.
- **Global MIM:** 95.0/100 conservado; Lote 06 no se suma al denominador histórico.
- **Laboratorio:** TLS real + SPKI + PoP con LinkClient de producción PASS contra Micro `f7d0923`; Home/AirCat/Android E2E **NOT_RUN**.
- **Física/ZimaOS:** NOT_RUN.
- **Pendiente:** MIM06-07 E2E completo en Android/ZimaOS; APK y cierre documental generados. ML-006 ya no es gap contractual.


## Lote 07 — Pairing Recovery (2026-11-29, publicada — PR #33)

El mandato no define pesos; se reportan dimensiones separadas.

| Área | Estado | Avance |
|---|---|---:|
| M1 PIN/sesión explícita | IMPLEMENTED_TESTED_JVM | 90% |
| M2 Prioridad Home | IMPLEMENTED_TESTED_JVM (físico NOT_RUN) | 80% |
| M3 QR Home/canónico/legacy | IMPLEMENTED_TESTED_JVM | 90% |
| M4 TLS laboratorio debug-only | IMPLEMENTED (build verificado; TLS físico NOT_RUN) | 75% |
| M5 UX de pairing | IMPLEMENTED_TESTED_JVM | 80% |
| M6 MM01–MM18 | 14 PASS, 4 PARTIAL; JVM + instrumentado API 36 verde | 85% |
| M7 Interoperabilidad real | NOT_RUN | 0% |
| **Implementación correctiva** | | **85%** |
| **Pruebas automatizadas** | | **85%** |
| **Build/empaquetado** | | **100%** |
| **Validación física** | BLOCKED_HARDWARE | **0%** |

- **CI:** run `46328202852` sobre `a5e340234a18539383e0809ccdeded7ff94a0e3e` — **9/9 PASS** (https://github.com/pitydah/michi-music-mobile/actions/runs/46328202852); PR draft #33 sin merge.
- **Global MIM:** 95.0/100 conservado; Lote 07 no se suma al denominador histórico.
- **Pendiente:** ejecutar `LOTE07_ZIMAOS_VALIDATION.md` en `26dfb91d`; coordinación Micro R1.7.3; test dedicado de 429; TLS/Home/claim reales.


## Lote 07.1 — Pairing Recovery Corrective Closure (2026-11-30)

| Área | Estado | Avance |
|---|---|---:|
| M71-01 QR legacy R1.7.3 | IMPLEMENTED_TESTED_REAL_LAB | 95% |
| M71-02 Home primero/reuse | IMPLEMENTED_TESTED (lab) | 90% |
| M71-03 Matriz SERVER_CODE R1.7.3 | IMPLEMENTED_DOCUMENTED | 90% |
| M71-04 CA incremental/validación | IMPLEMENTED_TESTED | 100% |
| M71-05 MM06/11/13/14 | 4 PASS (2 con lab real) | 90% |
| M71-06 Micro R1.7.3 real | QR + Home + revocación PASS | 85% |
| M71-07 concurrencia/fencing | IMPLEMENTED_TESTED | 90% |
| M71-08 gates | JVM/lint/Room/instrumentado/APK PASS | 95% |
| M71-09 APK | 3 debug + release unsigned | 100% |
| M71-10 docs/CI | run `46339744461` 9/9 PASS; docs finales | 95% |
| **Implementación correctiva** | | **90%** |
| **Tests automatizados** | | **92%** |
| **Seguridad/fencing** | | **90%** |
| **Empaquetado** | | **100%** |
| **CI** | run `46339744461` 9/9 PASS | **100%** (código) |
| **Validación física** | BLOCKED_HARDWARE | **0%** |

- **Global MIM:** 95.0/100 conservado; Lote 07.1 no se suma al denominador histórico.
- **Pendiente:** CI del HEAD final, física ZimaOS, coordinación Antigravity R1.7.3, release firmada.


## Lote 07.3.1 — R1.7.3.1 Final Closure (commits publicados)

| Fase | Estado | Avance |
|---|---|---:|
| A Contrato/fixtures | IMPLEMENTED_TESTED | 90% |
| B Discovery/identidad | AUDITED_TESTED | 85% |
| C TLS/HTTPS/SSE | AUDITED_TESTED (WSS NOT_RUN) | 80% |
| D Pairing/PIN | P0 corregido y testeado | 95% |
| E Home/epochs/revocación | TESTED lab 3.1 | 90% |
| F AirCat | AUDITED_TESTED (físico NOT_RUN) | 65% |
| G UI/UX | ED25519 PIN real; sin refactor visual | 85% |
| H Verificación | JVM/instrumentado/lint/APK PASS | 95% |
| **Implementación correctiva** | | **90%** |
| **Tests automatizados** | | **93%** |
| **Empaquetado** | | **100%** |
| **CI código** | run `46522797740` 9/9 PASS; docs al publicar | **100%** |
| **Validación física** | BLOCKED_HARDWARE | **0%** |

- **Global MIM:** 95.0/100 conservado.
- **Pendiente:** commit/push autorizado + CI, upgrade ZimaOS 3.1, física, WSS/AirCat real.


## Lote 07.3.2 — R1.7.3.2 Final Convergence (commits publicados)

| Fase | Estado | Avance |
|---|---|---:|
| A Preservación | PASS | 100% |
| B Convergencia Micro final | LAB PASS (6b2) | 95% |
| C PIN Ed25519 | REAL LAB PASS | 95% |
| D Home stale/revocación | IMPLEMENTED_TESTED | 90% |
| E Divergencia claim | DOCUMENTED | 85% |
| F TLS/SSE | JVM+Android PASS; WSS NOT_RUN | 85% |
| G Discovery | JVM; físico NOT_RUN | 70% |
| H AirCat/Control | contrato/JVM; real NOT_RUN | 65% |
| I Verificación | JVM/instrumentado/lint/APK PASS | 95% |
| J Artifacts | 3 debug + release unsigned | 100% |
| K Docs/state | docs + state + ledger + Desktop publicados; CI docs 9/9 | 100% |
| L Físico | BLOCKED_HARDWARE | 0% |
| **Desarrollo realizable** | | **93%** |
| **Tests automatizados** | | **95%** |
| **Certificación cruzada lab** | | **90%** |
| **Física** | | **0%** |
| **Artefactos** | | **100%** |

- **Global MIM:** 95.0/100 conservado; no se altera el denominador histórico.
- **Pendiente:** WSS/AirCat/Control reales, discovery físico y ZimaOS.


## Lote 07.3.2 FINAL CLOSURE — 2026-12-01 (working tree)

| Fase | Estado | Avance |
|---|---|---:|
| A Preservación | PASS | 100% |
| B Convergencia Micro 64d | LAB PASS exacto | 100% |
| C Nuevos errores Home | IMPLEMENTED_TESTED | 100% |
| D Persistencia/revocación CAS | IMPLEMENTED_TESTED | 95% |
| E PIN/QR | REAL LAB PASS; cancel/expiry JVM | 95% |
| F AirCat real | manifest/grant/download/SHA PASS; bordes JVM | 85% |
| G Control real | BLOCKED por falta de output | 40% |
| H SSE/discovery | SSE connect/revoke PASS; resto JVM/NOT_RUN | 75% |
| I Regresión | JVM/instrumentado/lint/Room/build PASS | 100% |
| J APK | versionCode 843, 5 artefactos | 100% |
| K Docs/state | docs en commit posterior; CI docs pendiente | 95% |
| L Físico | BLOCKED_HARDWARE / NOT_RUN | 0% |
| **Desarrollo realizable** | | **95%** |
| **Tests automatizados realizables** | | **98%** |
| **Certificación cruzada lab** | | **92%** |
| **Física** | | **0%** |
| **Artefactos** | | **100%** |

- **Global MIM:** 95.0/100 conservado; no se altera el denominador histórico.
- **Pendiente real:** CI docs; output real para Control; AirCat cancel/resume/mid-stream; SSE reconnect/IP/restart; ZimaOS/teléfono.


## R1.7.3.2 FINAL CERTIFICATION — 2026-12-02

| Área | Estado |
|---|---|
| CAS atómico/resultado explícito | PASS |
| Concurrencia local | PASS (tests deterministas) |
| Errores Home | PASS |
| Seam AirCat test-only | PASS (opt-in + negativos) |
| Regresión JVM/F-Droid/instrumentado/lint/Room | PASS |
| APK 856 desde checkout limpio (frozen-lab + ZimaOS) | PASS |
| CI 9/9 | PASS run `46776539577` |
| Server freeze | **FROZEN_CANDIDATE d8b9aaaf** validado; CI 23/23 |
| PIN/QR/Home/AirCat/SSE final | BLOCKED |
| Control/AirCat edges/SSE reconnect | NOT_RUN |
| Físico | NOT_RUN / BLOCKED_HARDWARE |

- **Desarrollo local realizable:** 98%
- **Regresión automatizada:** 98%
- **CI:** 100% (9/9)
- **Certificación cruzada final:** 0% (freeze ausente; histórica 64d no cuenta)
- **Artefactos:** 100% (5 APK + manifiesto)
- **Físico:** 0%
- **Global MIM:** 95.0/100 conservado
