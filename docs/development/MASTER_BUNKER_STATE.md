# Master Bunker — Canonical State

Updated: 2026-12-08 (Master Bunker 01)

## Canonical branch

- Branch: `master`
- Master baseline before consolidation: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Non-destructive backup tag: `backup/master-before-bunker-01` (annotated, `4b0a91cb94ddb7dbc4d2077377ac8e9d5c7bf8cd`)
- PR #36 merge commit: `be8bd6c5b4af841924f772b620dbc61c565b3de7`
- Current local/remote HEAD after UI8 docs cherry-pick: `cc81b3e4` plus the uncommitted automation recovery below
- Base master before consolidation: `983a28c5` (0 commits behind the PR #36 branch head `953c178c`)

## Integrated

| Source | Method | Result |
|---|---|---|
| `fix/r1732-physical-pairing-recovery` / PR #36 | `git merge --no-ff`, 42 commits preserved | `be8bd6c5`; CI pending on master |
| `docs/killcritic-merge-closure` | `git cherry-pick 2d8c28ec` (docs-only) | `cc81b3e4` |
| `automation/runtime-ui-capture-20260720` | selective recovery of capture script + workflow, adapted to Java 21 and manual dispatch; temporary compatibility Python patchers removed; historical source patches not imported | uncommitted working tree |

## Excluded — Mega Wave

| Ref | SHA | State |
|---|---|---|
| `feat/mega-wave-integration` | `50e046ac4915cf4ff57cbe30b312af5672e0796d` | untouched |
| `feat/mega-wave-r28.18-baseline` | `fa1497f4fa197db50bd297e6cd2c93bc66a8a3c8` | untouched |
| PR #35 | — | untouched |

No Mega Wave commit or exclusive file was imported. The PR #36 diff contains no `mega`/`wave`/`r28.18` path and no matching commit subject.

## Branch reconciliation matrix (remote)

| Branch | Ahead | Behind | Decision |
|---|---:|---:|---|
| `fix/r1732-physical-pairing-recovery` | 42 | 0 | integrated via merge `be8bd6c5` |
| `docs/killcritic-merge-closure` | 1 | 273 | recovered as docs cherry-pick `cc81b3e4` |
| `automation/runtime-ui-capture-20260720` | 18 | 834 | selective script/workflow recovery only; historical source patches not imported |
| `feature/playlists` | 14 | 783 | EQUIVALENT_ALREADY_INTEGRATED: current master has all playlist features plus the identity recovery (`IdentityStorageRecovery`, `data_extraction_rules.xml`, `backup_rules.xml`); only obsolete replay-gain work remains superseded by `ReplayGainReader.read(context, path)` |
| `feature/playlists-audio-import` | 1 | 784 | SUPERSEDED: `PlaylistsViewModel.createPlaylist/addTracksToPlaylist` and context-aware replay-gain already exist in master |
| `feat/mega-wave-integration` | 3 | 67 | EXCLUDED |
| `feat/mega-wave-r28.18-baseline` | 1 | 311 | EXCLUDED |

## Local branches with exclusive commits (must preserve/audit)

| Branch | Ahead | Behind |
|---|---:|---:|
| `fix/mf-p1-recovery-resume` | 1 | 189 |
| `fix/mf01-mp4-sample-integrity` | 1 | 195 |
| `fix/mf02-03-library-overlay` | 2 | 195 |
| `fix/mf04-05-profiles-publication` | 2 | 195 |
| `me11v-ux-corrective` | 1 | 278 |
| `qa/ui2-r09-base` | 1 | 614 |

## Protected workstreams

Metadata Editor, Artist Enrichment, Michi Intelligence, Kitty AI, UI7/UI8/UI9, Library, Playlists, Media3/local playback, Signal Truth, Michi Control, Home, AirCat, SSE, Room, persistence.

## External dependencies

- Micro Server frozen `3511ecbd…`; K20.1 `9e9ca6a1…`; K20.2 `3ae87ea4…`; physical ZimaOS `9e9ca6a1…` read-only.
- Michi Link contract `c21692c8…`, contract baseline `v1+r1.7.2+ml006-locked`.
- SB-01, SB-04, ambiguous PIN confirmation reconciliation, physical Home divergence, physical H20 certification.

## Open tasks

1. Commit/push Master Bunker policy, state, branch matrix, baseline manifest, evidence, AGENTS.md section.
2. Audit the six local exclusive-commit branches and preserve or integrate their legitimate work.
3. Run master CI (Lint, Unit Normal, Unit F-Droid, Room, Build Normal, Build F-Droid, Instrumented API 36, UI7 gate, Quality Gate).
4. MS-PH10.5: KR-25 late credential revision/CAS; KR-26 durable SharedPreferences truth; KR-27 authorization truth; KR-28 Ktor resource ownership/jobs; KR-29 request-reuse observability; KR-30 exact-head multiversion labs; KR-31 reproducible lab/rate-limit isolation; KR-32 canonical docs.
5. Post-merge adversarial audit, fix regressions, rerun full regressions.
6. Build canonical APK after the substantive MS-PH10.5 set; preserve 945/952/967/976.
7. Physical H20 remains NO-GO unless real hardware evidence exists.

## Next executable action

Commit the policy/consolidation workspace set, push `master`, verify the first master CI, then audit local branches and start KR-25.
