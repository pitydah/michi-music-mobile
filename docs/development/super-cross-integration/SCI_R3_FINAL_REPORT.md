# SCI-R3 Final Convergence — informe terminal

Fecha: 2026-12-15 (UTC)

## 1. Git, rama y PR

- Repositorio: `pitydah/michi-music-mobile`.
- Worktree: `/home/cristian/michi-mobile-sci-r3`.
- Rama: `fix/sci-r1-unified-playback-authority` (sin force-push, sin merge, sin release).
- PR #37: **OPEN / draft**, `MERGEABLE`, base `master`; sin fusión.
- Master protegido: `425a22074d4e5c550791470930269f0eca379ae5` (intacto; el linaje de la rama incluye `ae66a4f8` y no modifica master).
- Candidato de código verificado por CI: `150b03049a514f52a847dcc5893b8bf9f06247a2`.
- HEAD remoto verificado en CI (`head_sha` del run 49439267520): `3fc02e991764680813367de97ad5a938f13aa2ed` (docs-only sobre `150b0304`). El commit documental que añade este informe es descendiente docs-only y no cambia el árbol de código.
- Línea base de la sesión: código certificado `7c92cb53` / documental `31b4c6f7`.

## 2. Cambios productivos desde 7c92cb53

1. `eec2cb6f` — **verificador SBOM**: `validate_bom` rechaza BOMs que no declaren
   `bomFormat=CycloneDX` y `specVersion=1.5`; pruebas negativas añadidas.
2. `b8abc8a8` — **defecto RTP real corregido** (confirmado por auditoría):
   - `PlaybackSessionManager` ahora liga `activeRtpSenderGeneration` a
     `rtpAudioSender.currentSenderGeneration` tras un `start()` válido, en handoff
     inicial y renegociación de formato; detiene el lease Wi-Fi y limpia la
     generación a `0L` al renegociar/terminar.
   - `beginRtpWifiLease` y `SignalTruthRtpSenderReceipt` alcanzan por fin consumidor
     productivo con el `Context` inyectado por Koin.
   - Regresiones en `PlaybackSessionManagerTest`: generación positiva ==
     `getRtpMetrics().senderGeneration`, SSRC, renegociación con generación fresca
     y limpieza/teardown.
   - `tools/sci_r3_adaptations.py`: membresía histórica congelada en snapshot
     `7e361a93` (75/44) y cambios posteriores reportados en
     `post_snapshot_changes`, sin ampliar el denominador 119.
3. `150b0304` — **fixture Aero Motion**: `dumpsys battery unplug` +
   `dumpsys battery unplug -f` (fuerza broadcast de cambio de batería),
   `cmd power set-mode 1`, `settings put global low_power 1` incondicional,
   verificación real de `PowerManager.isPowerSaveMode` con diagnóstico y
   restauración en `finally` (`cmd power set-mode 0`, `low_power=0`,
   `dumpsys battery reset`). Sin mocks, sin skips nuevos, sin timeout inflado.
4. Documentación/evidencia: `SCI_R3_QA05_LICENSE_REVIEW.md`,
   `SCI_R3_RTP05_RTP06_SCOPE.md`, `SCI_R3_TOUCH64_SOFTWARE_PREP.md`, protocolo
   físico RTP de dos nodos, manifiesto semántico INF-06 regenerado y estado/gate.

## 3. Fallo Aero Motion: causa y corrección

- **Causa**: en API36 el fixture no dejaba a `BatterySaverStateMachine` observar
  la batería desenchufada con broadcast (`dumpsys battery unplug` sin `-f`) y
  escribía el setting condicionalmente; el test agotaba la espera de
  `PowerManager.isPowerSaveMode`. No era una regresión del motor visual.
- **Corrección** (`150b0304`): unplug + broadcast forzado, setting incondicional,
  verificación real y restauración en `finally`.
- **Verificación**: local API36 bucket motion 13/13 PASS
  (`AeroMotionComposeTest` 9 + `AeroCanvasAndroid12ComposeTest` 4); local API31
  caso `powerSaveModeFreezesTheActiveMeshWithoutInventingMotion` PASS; CI Job G
  API36 PASS en run 49439267520.
- `EV-VIS07-R3` registrada. VIS-07, VIS-09 y VIS-12 mantienen alcance software; la
  certificación física/90–120 Hz real sigue fuera del alcance acreditado.

## 4. Estado de criterios con obligaciones externas

Mantenidos en el denominador 170 (no se eliminan ni se convierten en PASS):

| Criterio | Trabajo software verificado | Estado | Obligación externa |
|---|---|---|---|
| TOUCH-64 | Targets ≥48dp, bounds disjuntos, 320dp/anchuras compactas, escalas de texto, dock inferior, MiniPlayer, transporte y cierre inferior; `navigationBarsPadding`, gestos nativos; sin rediseño Aero (`EV-TOUCH64-PREP-R2`, `SCI_R3_TOUCH64_SOFTWARE_PREP.md`) | `HUMAN_REVIEW_PENDING` / `BLOCKED_EXTERNAL` — no `VERIFIED` | Aceptación ergonómica/física del propietario o banda medible de una mano; el plan UI9-46 excluye alcance físico del pulgar y no define banda numérica |
| RTP05 | Política fail-closed (`evaluateIncomingAck`), lease Wi-Fi con consumidor productivo y generación ligada tras fix `b8abc8a8`; suite RTP dirigida 87 tests PASS (`EV-RTP05-R4`) | `ORIGINAL_SCOPE_DEFERRED` / `BLOCKED_EXTERNAL` — no `VERIFIED` | `michi-link` no define ACK autenticado de receptor (occurrence/generation/SSRC/HMAC) ni playout confirmado; `evaluateIncomingAck` y `SignalTruthRtpSessionLedger` siguen sin consumidor productivo. No se inventa protocolo |
| RTP06 | Ciclo de sesión ReceiverLite: create/negociación, renegociación de formato, cancelación/revocación/error/fallback, heartbeat, handoff y ausencia de claim falso de playout (`EV-RTP06-R4`, `SCI_R3_RTP05_RTP06_SCOPE.md`) | `PHYSICAL_PENDING` / `BLOCKED_EXTERNAL` — no `VERIFIED` | Prueba física con dos nodos reales, ACK legítimo y playout audible/verificado; procedimiento concreto en `SCI_PHYSICAL_VALIDATION_PROTOCOL.md`; emulador/mocks no acreditan |
| QA05 | CycloneDX 1.5 validado contra bundle oficial tag 1.5.1 commit `87bf83aa...` con hashes fijados; 37 tests de verificador PASS; forma de BOM 283 componentes/284 dependencias validada con ledger sintético; ledger producto 278/278 `unreviewed`; tabla de revisión en `SCI_R3_QA05_LICENSE_REVIEW.md` (`EV-QA05-R4`) | `HUMAN_REVIEW_PENDING` / `BLOCKED_EXTERNAL` — no `VERIFIED` | Aprobación humana independiente de las 278 coordenadas/licencias y 176 artefactos/102 metadata-only; después exportar BOM con ledger aprobado y bundle fijado. No se autoaprueba ni se inventan licencias |

## 5. Ratificación de Resurrection y escenarios

- **FB-01..FB-05**: ratificados por revisión independiente y evidencia; cadena
  `UI9RecoveryConsumption` / `SensitiveRecoveryLifecycle` / `PlayerController` /
  `AudioController` / `PlaybackSessionManager` / `UI9LocalQueueCommit` revisada,
  sin defectos bloqueantes. El fix RTP posterior invalidó rutas de evidencia de
  11 criterios/defectos verificados, revalidados con `EV-FINAL-REVAL-PSM`
  (suites unitarias completas, `b8abc8a8`).
- **Escenarios**: 120/120 en matriz, 0 abiertos. Ratificados SCN-014, 015, 017,
  088, 089, 113, 118, 119; pruebas y evidencia ligadas verificadas. Advisory no
  bloqueante: SCN-015 mapea cambio de ruta/generación; SCN-118 conserva texto
  histórico "Reabierto" en la limitación aunque su estado es PASS.
- **INF-06 / conciliación semántica**: 119/119 (75 UI9 + 44 Mega Wave, 101 rutas),
  estado `COMPLETE`, 0 sin resolver, 110 EXECUTED / 8 COMPILED_ONLY / 1
  STATIC_CHECK, 8,487 PASS / 0 FAIL, provenance `fresh=True`, manifiesto
  regenerado en `0f888891` con código `150b0304`; `AeroMotionComposeTest`
  actualizado a sus 9 métodos actuales. `EV-INF-06-R11`.
- **INF-05**: matriz 120/120 PASS ratificada.
- **INF-01**: state check 194 tareas/170/120 y 7 tests de estado PASS
  (`EV-INF-01-G`).

## 6. Auditoría independiente INF-07

- Auditor independiente read-only distinto del implementador
  (`profile-killcritic`, sesión `ses_d88f869beffeh25EzvrjeyxP1v`), tres rondas:
  1. Ronda inicial: **FAIL** por dos defectos bloqueantes reales: generación RTP
     nunca ligada (`beginRtpWifiLease` y receipt muertos) e INF-06 stale;
  2. Ronda 2 tras fixes `b8abc8a8`: **PASS** sin bloqueantes;
  3. Ronda 3 tras fix fixture Aero `150b0304`: **PASS** final, sin hallazgos
     bloqueantes; solo advisories (CI pendiente y límite de shell/pty denegado
     en la sesión del auditor, que compensó con inspección estática + evidencia
     ejecutada registrada).
- Evidencia final ligada al árbol `d962dc6d`/código `150b0304`:
  `EV-INF-07-AUDIT-2` (`independent_audit`) y `EV-INF-07-AUDIT-R2` (`audit`).
- La auditoría PASS no equivale a certificación física, legal ni `RELEASE_GO`.

## 7. Pruebas ejecutadas

- Suites unitarias completas (árbol `b8abc8a8`, wrapper `gradle-run`,
  `--rerun-tasks`): `:core`, `:data`, `:michi-link-client`, `:aircat-transfer`,
  `:player`, `:app:testNormalDebugUnitTest` → **8,503 casos totales, 0 fallos,
  16 skipped**; `sci_r3_adaptations --check` indexa **8,487 PASS / 0 FAIL**.
- Re-ejecución app tras fixture Aero (`150b0304`): 569 clases XML, **4,010 casos,
  0 fallos, 10 skipped**.
- RTP dirigido: 87 tests (PlaybackSessionManagerTest 41, Wave2R275AppPoliciesTest
  3, Wave2RtpSessionLeaseCoordinatorTest 8, SignalTruthRtpSenderReceiptTest 5,
  SignalTruthRtpSenderReceiptV1Test 9, RtpPcmAudioTapTest 21), 0 fallos.
- Verificador SBOM/licencias: 37 tests OK (29 + 8) y validación CycloneDX 1.5
  contra esquema oficial fijado; negativos (ledger UNREVIEWED, SPDX inválido,
  `specVersion` ≠ 1.5) rechazados.
- Tools/gate tests: 83 tests `tools/tests/test_sci_r3_*.py` OK; state check 7
  tests OK.
- Aero instrumentado local: API36 (AVD Medium_Phone API36.1) bucket motion
  13/13 PASS; API31 (SciR3Api31) power-save 1/1 PASS.
- Matriz adversarial: `python3 tools/sci_r3_scenario_audit.py --json` sin filas
  abiertas; gate local con `--verify-ci` valida CI remoto.

## 8. CI remoto

- Run: **49439267520** — head `3fc02e991764680813367de97ad5a938f13aa2ed`
  (código `150b0304`), conclusión **success**, **9/9 jobs success**:
  - Job A — Lint: success
  - Job B — Unit Tests (Normal): success
  - Job C — Unit Tests (F-Droid): success
  - Job D — Room Migrations & Schemas: success
  - Job E — Build Normal: success
  - Job F — Build F-Droid: success
  - Job G — Instrumented Tests (Normal, API 36): success (fixture Aero corregido)
  - Job H — UI7 Release Gate: success
  - Quality Gate — Release Candidate Stability: success
- Evidencia: `EV-CI-3fc0`. El commit documental posterior es docs-only; el gate
  acepta esa relación verificable sin reejecutar código.
- Run previo 49431219866 falló solo en Job G por el fixture Aero pre-fix; el
  defecto real fue corregido en `150b0304`.

## 9. Gate final y veredictos

- Gate local (`SCI_R3_EXECUTION_STATE.json`): **BLOCKED (20)** — no queda trabajo
  software ejecutable; `next_task = None`.
- Criterios abiertos: **4/170** (TOUCH-64, RTP05, RTP06, QA05), todos
  `BLOCKED_EXTERNAL` en estado externo/humano/físico; **0 P0 abiertos**.
- Escenarios abiertos: **0/120**; adaptaciones clasificadas: **119**;
  records de evidencia: **244**.
- Flags: `G1_TERMINAL_CONTRACT_VERIFIED=true`;
  `G2_SEMANTIC_CERTIFICATION_VERIFIED=false`;
  `G3_TERMINAL_RELEASE_GATE_VERIFIED=true` (sub-bandera del gate: 0 escenarios abiertos, 0 P0 y worktree limpio; no implica release);
  `SCI_SOFTWARE_INTEGRATION_COMPLETE=false`;
  `SCI_INTEGRATION_COMPLETE=false`; `SCI_R3_COMPLETE=false`;
  `PHYSICAL_CERTIFICATION=PENDING`; `RELEASE_GO=false`.
- **Veredicto software**: todo el trabajo software realizable está cerrado,
  corregido y evidenciado; no se declara `SCI_SOFTWARE_INTEGRATION_COMPLETE` ni
  `SCI_R3_COMPLETE` porque el gate vigente exige los 170 criterios `VERIFIED` y
  esas cuatro obligaciones no son software ejecutable.
- **Veredicto integración**: no completa; quedan obligaciones externas listadas.
- **Certificación física**: `PENDING` (H20/D5, DAC/USB/Bluetooth/API31/32,
  playout físico y energía/benchmarks físicos no disponibles).
- **`RELEASE_GO`**: **NO-GO** (no hay release gate evidence de firma,
  distribución y licencias aprobadas; no es una release).

## 10. Obligaciones externas restantes

1. **TOUCH-64**: aceptación ergonómica del propietario o banda medible de una
   mano; certificación física del alcance del pulgar fuera del plan UI9-46.
2. **RTP05**: contrato canónico en `michi-link` para ACK/confirmación de receptor
   (identidad de sesión/ocurrencia/generación/SSRC, autenticación y frescura).
3. **RTP06**: ejecución física del protocolo de dos nodos con ReceiverLite real,
   ACK legítimo y evidencia de playout audible; no sustituible por emulador.
4. **QA05**: revisión y aprobación humana independiente de las 278 coordenadas
   externas (176 artefactos + 102 metadata-only) en el ledger hoy `UNREVIEWED`;
   después exportar el BOM de producto con el ledger aprobado y el bundle
   CycloneDX 1.5 fijado.
5. **Certificación física / release**: hardware físico, matriz de dispositivos y
   evidencia de firma/distribución para cualquier `RELEASE_GO` futuro.
