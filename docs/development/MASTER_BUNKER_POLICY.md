# Master Development Bunker — Master Only Policy

Effective: 2026-12-16. This policy supersedes the 2026-12-08 Master Bunker exception for sprint worktrees/branches and is permanent repository working policy until the project owner expressly states otherwise.

## Mandate

**MASTER DEVELOPMENT BUNKER — MASTER ONLY**

`master` is the only canonical and active development branch. Any earlier instruction requiring independent development branches, integration worktrees, open pull requests, or additional authorization before merging is superseded. **Merge to `master` and normal push to `origin/master` are expressly authorized.**

## Reglas permanentes

1. Todo nuevo desarrollo se realiza directamente en `master`.
2. Todas las correcciones se realizan directamente en `master`.
3. Todas las deudas técnicas se resuelven directamente en `master`.
4. No crear nuevas ramas de desarrollo.
5. No crear worktrees paralelos de integración.
6. No crear pull requests como mecanismo habitual de desarrollo.
7. Realizar commits incrementales y recuperables.
8. Publicar mediante push normal a `origin/master`.
9. Ejecutar y comprobar CI.
10. Corregir regresiones directamente en `master`.

No establecer mecanismos burocráticos, certificaciones adicionales ni supervisores artificiales que dificulten el desarrollo cotidiano.

## Cycle and authorization

Every cycle closes with `IMPLEMENT → LOCAL TEST → COMMIT → PUSH → CI → VERIFY`. A failed CI is fixed in `master`; it is never declared done or bypassed.

Standing authorization covers repository reads, audits, implementation, justified refactors, tests, builds through the required `gradle-run` lifecycle, authorized integrations, commits, normal pushes to `origin/master`, CI monitoring/fixes, documentation updates, and backlog continuation. Only actions outside scope, destructive operations, unavailable permissions, releases/APK distribution, or external production changes need human intervention.

## Hard limits

Never force-push, rewrite published history, reset `master` destructively, delete others' work, delete historical branches without authorization, disable branch protections, publish secrets, create releases or distribute APKs, delete phone data, or change external production services. Use authorized mechanisms; never bypass a protection. No `--ours`/`--theirs` wholesale resolution, `--reject` blind apply, or destructive cleanup without verifying content.

## Technical debt

All pending technical debt is consolidated in `docs/development/MASTER_BUNKER_TECHNICAL_DEBT.md`, preserving original identifiers and traceability and classifying each item as:

- Corrección de software
- Mejora funcional
- Optimización
- Validación física
- Dependencia externa
- Revisión humana
- Obligación de distribución

Do not invent or duplicate debt, and do not mark anything resolved without evidence. The existence of technical debt does not block consolidation in `master` unless it causes data loss, failed compilation, corruption, critical regression, or unsafe behavior. Do not require physical certification, licenses, signing, or external dependencies to merge development work; those obligations remain tracked for later resolution.

## Protected workstreams

Metadata Editor, Artist Enrichment, Michi Intelligence, Genre Fix, Kitty AI (inert until gates), UI7/UI8/UI9, Library, Playlists, Media3/local playback, Signal Truth, Michi Control, Home, AirCat, SSE, Room and persistence, Settings/Aero, and interoperability with Michi Micro Server. Protect legitimate existing functionality while integrating or correcting other work.

Mega Wave was owner-authorized for integration on 2026-12-08 and is integrated in `master` (`394ba4d4`). Its sprint branches and any other sprint integration branches/worktrees are retired only after proving all exclusive content is preserved in `master`; historical references and unrelated historical branches remain untouched.

## Evidence

Every cycle closes with `IMPLEMENT → LOCAL TEST → COMMIT → PUSH → CI → VERIFY`. Documentation must distinguish functional HEAD, build HEAD, APK candidate, automated certification, physical certification, and external blockers. State is in `MASTER_BUNKER_STATE.md`; branch decisions are in `BRANCH_CONSOLIDATION_MATRIX.md`; evidence is in `MASTER_BUNKER_EVIDENCE.md`.
