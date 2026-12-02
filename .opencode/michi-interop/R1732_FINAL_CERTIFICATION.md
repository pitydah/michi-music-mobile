# R1.7.3.2 — FINAL CERTIFICATION (KILLCRITIC, cierre definitivo)

**Fecha:** 1 de diciembre de 2026
**Rama:** `fix/lote07-pairing-recovery`; PR #33 draft.
**HEAD inicial:** `688e25d2d94f5e221140f55f5a9d3daf6a00c218`.
**Build candidato:** `b5e23e28c84699b83e9aebc6c6f422bfae709021`.
**Docs de cierre:** `00203c8291a2d1131da5e5c0698d95ac5dedff16`.
**CI:** run `46776539577` intento 2 **9/9 PASS**.
**APK:** versionCode **851**; hashes en `R1732_MOBILE_APK_DELIVERY.md`.
**Link:** `c21692c8a47e6d141df8d3a26fed619a1cc531ff`, `v1+r1.7.2+ml006-locked`.

## Estado del servidor: BLOCKED_WAITING_SERVER_FREEZE

No existe `docs/interop/R1732_SERVER_FREEZE_HANDOFF.json` en el repo Micro
(read-only, HEAD `d8b9aaaf`) ni en la entrega local. Se auditó el 2026-12-02 y
sigue ausente. El manifiesto Micro existente
(`R1732_COMMON_CERTIFICATION_MANIFEST.md`) cita `cb10dc36c6`, no un freeze
`FROZEN_CANDIDATE` con `server_functional_sha`/imagen/tarball/CI 23/23 aprobado.
Por tanto:

- **No se certifica** `64d831a1`, `6b2dc75` ni `a1d04ec7` como definitivos.
- Los resultados de laboratorio anteriores contra `64d831a1` son **históricos**,
  no certificación final de este cierre.
- No se inventan hashes, estado SQLite 517, revocation/control/aircat/sse ni un
  `server_functional_sha` no publicado.
- Se ejecuta todo lo local independiente: CAS, errores Home, seam AirCat,
  concurrencia, regresión, APK y documentación; la certificación real queda
  bloqueada hasta que Antigravity/operador entregue el freeze aprobado.

## Alcance de este cierre

1. Auditar y hacer atómico el compare-and-clear de membresías; no borrar una
   membresía/pending más reciente; no declarar borrado durable si la escritura
   falla.
2. Preservar `MEMBERSHIP_STORE_CORRUPT` (fail-closed, 60 s, diagnóstico),
   `SESSION_STORE_UNAVAILABLE` (backoff), `MEMBERSHIP_STALE` (CAS/QR nuevo),
   `MEMBER_REVOKED` (sin resurrección), `INVALID_TOKEN` (reauth, no reuso),
   `REVOCATION_STORE_UNAVAILABLE` (fail-closed), `HOME_SESSION_REQUIRED`.
3. Aislar el seam de test AirCat (`createForTest`) para que producción no pueda
   usarlo accidentalmente; conservar pin/SPKI/hostname/redirect/bearer/cierre.
4. Añadir pruebas deterministas de concurrencia y persistencia.
5. Regresión JVM/instrumentado/lint/Room/build; APK desde checkout limpio del
   commit candidato, versionCode natural, CA lab sólo debug.
6. Publicar commits/push/CI 9/9; PR #33 draft; sin merge/release/físico.
7. Documentación/estado/ledger/Desktop con hashes, CI y límites honestos.

## Criterios de aceptación

- El compare-and-clear es atómico en producción y devuelve un resultado explícito
  (`CLEARED`/`SUPERSEDED`/`STORAGE_FAILED`) sin borrar membresías nuevas.
- Los tests demuestran N+1 preservado, revocación tardía, dos auth/escrituras,
  cancelación, fallo de commit, reinicio/caché y lectura obsoleta.
- El seam AirCat no es utilizable desde código de producción ordinario; los
  tests negativos de CA/SPKI/hostname/expiración permanecen.
- Regresión y CI 9/9 en el SHA final; APK/hashes nuevos; árbol limpio.
- Certificación real = `BLOCKED_WAITING_SERVER_FREEZE`; físico = `NOT_RUN`;
  Control real = `NOT_RUN` sin output; AirCat bordes/SSE reconnect = `NOT_RUN`.

## Veredicto previsto

**CONDITIONAL GO** para el cierre local/publicación y **NO-GO de certificación
cruzada/física** mientras falte el freeze aprobado. No se declara 100% por CI.


## Resultado 2026-12-02

- CAS: `clearMembershipIf` abstracto con `CLEARED`/`SUPERSEDED`/`STORAGE_FAILED`; store atómico bajo lock estático; fallo durable no autoriza.
- Seam AirCat: `createForTest` con `@MichiTestOnly`/`@JvmSynthetic`; negativos de cleartext/SPKI y CA/hostname/expiración.
- Regresión: 3052 app + 297 Link + 416 AirCat = **3765/0/4**; F-Droid 3052/0/2; instrumentado 208/0/26; lint/Room/arquitectura PASS.
- CI `46776539577` intento 2 9/9; intento 1 falló en `UI8PlaylistCatalogAppearanceTest` (normal y F-Droid), local PASS, rerun verde.
- APK 851 desde checkout detached limpio; instalado/lanzado en emulador API36; TLS/identidad contra servidor final **BLOCKED**.
- PIN/QR/Home/AirCat/SSE/Control/físico: **BLOCKED/NOT_RUN**; no se certifica `64d831a1`.
