# Master Bunker — Canonical State

Updated: 2026-12-08 (Master Bunker 01 / MS-PH10.5 in progress)

## Canonical branch

- Branch: `master`
- Master baseline before consolidation: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Non-destructive backup tag: `backup/master-before-bunker-01` (annotated, `4b0a91cb94ddb7dbc4d2077377ac8e9d5c7bf8cd`)
- PR #36 merge commit: `be8bd6c5b4af841924f772b620dbc61c565b3de7`
- UI8 docs cherry-pick: `cc81b3e4`
- Master Bunker policy/automation commit: `370d4b3e`
- KR-25/26/28/29 commit: `6fa90ddc`
- KR-27 commit: `b423b80c`
- KR-29 test/documentation commit: `01de1a32`
- AirCat verified-credential and fixture commits: `fd99c807`, `8f526bc2`, `50187816`
- Current functional HEAD `50187816`; exact-HEAD CI 9/9; canonical APK 990 built from it.

## Integrated

| Source | Method | Result |
|---|---|---|
| `fix/r1732-physical-pairing-recovery` / PR #36 | `git merge --no-ff`, 42 commits preserved | `be8bd6c5` |
| `docs/killcritic-merge-closure` | `git cherry-pick 2d8c28ec` (docs-only) | `cc81b3e4` |
| `automation/runtime-ui-capture-20260720` | selective recovery of capture script + workflow, adapted to Java 21 and manual dispatch | `370d4b3e` |

## Local branch audit

The six local refs with exclusive commits (`fix/mf-p1-recovery-resume`, `fix/mf01-mp4-sample-integrity`, `fix/mf02-03-library-overlay`, `fix/mf04-05-profiles-publication`, `me11v-ux-corrective`, `qa/ui2-r09-base`) are **EQUIVALENT_ALREADY_INTEGRATED**: `git log --right-only --cherry-pick master...<branch>` returns no unique patch. Their work is already present in master through cherry-picks/reimplementation. No branch was deleted.

## Remote branch reconciliation

| Branch | Ahead | Behind | Decision |
|---|---:|---:|---|
| `fix/r1732-physical-pairing-recovery` | 42 | 0 | MERGED via `be8bd6c5` |
| `docs/killcritic-merge-closure` | 1 | 273 | DOCS cherry-picked `cc81b3e4` |
| `automation/runtime-ui-capture-20260720` | 18 | 834 | SELECTIVE script/workflow recovery |
| `feature/playlists` | 14 | 783 | EQUIVALENT_ALREADY_INTEGRATED (all features plus identity recovery present; old replay-gain superseded) |
| `feature/playlists-audio-import` | 1 | 784 | SUPERSEDED (modern create/add and context-aware replay-gain present) |
| `feat/mega-wave-integration` | 3 | 67 | AUTHORIZED_FOR_INTEGRATION (2026-12-08); retire after preservation verified |
| `feat/mega-wave-r28.18-baseline` | 1 | 311 | AUTHORIZED_FOR_INTEGRATION (2026-12-08); retire after preservation verified |

## MS-PH10.5 progress

| Finding | State | Evidence |
|---|---|---|
| KR-25 late credential revision | IMPLEMENTED | per-server `revision` + `saveDeviceIfCurrent`; canonical PIN, canonical QR, legacy PIN and legacy QR paths use it |
| KR-26 durable SharedPreferences truth | IMPLEMENTED | failed commit never reports success; fake models memory mutation on failed commit |
| KR-27 authorization truth | IMPLEMENTED | `getAuthorizedDevice` used by ConnectionManager, AirCat identity check and SyncWorker; historical snapshot cannot authorize new work |
| KR-28 transport resource ownership | IMPLEMENTED (bounded) | live EventClients tracked and disconnected before transport close; injected engine never closed |
| KR-29 truthful request observability | IMPLEMENTED | `HOME_REQUEST_REUSED` distinct from `HOME_REQUEST_SENT`; no signature reported for reuse; test asserts the event |
| KR-30 exact-head multiversion labs | DONE for available labs | K20.1 and K20.2 real PIN + Home membership tests passed on master |
| KR-31 reproducible lab isolation | DONE_LOCAL | isolated K20.1/K20.2 labs passed real PIN/Home; clean exact-HEAD master CI covers the broad regression without lab contamination |
| KR-32 canonical documentation | DONE | policy, state, matrix, manifest, evidence, APK docs and final report updated for master |

## Latest verification

- Targeted KR-25/26/28/29 suites: exit 0.
- KR-27 registry/ConnectionManager tests: exit 0.
- K20.1: `R1732PinLabTest` + `R1732HomeMembershipLabTest` exit 0 (real lab).
- K20.2: `R1732PinLabTest` + `R1732HomeMembershipLabTest` exit 0 (real lab).
- Master CI `47989359874` on `a741d974`: all nine jobs success. Earlier code-head CI `47986526020` on `50187816` was also 9/9.
- APK 990 built from `50187816`: Normal, F-Droid, ZimaOS CA and frozen-lab CA; all share signer `ffc9339e…`, versionCode 990, package `org.michimusic.mobile.debug`; Normal/F-Droid contain no lab CA. Hashes in `docs/interop/ms-ph10-mobile/APK_DELIVERY.md`.

## External dependencies

Micro Server frozen `3511ecbd…`; K20.1 `9e9ca6a1…`; K20.2 `3ae87ea4…`; physical ZimaOS `9e9ca6a1…` read-only; Michi Link contract `c21692c8…` / `v1+r1.7.2+ml006-locked`.

Residual external: D-002 physical Home request evidence, C05/KR-03 ambiguous PIN reconciliation (BLOCKED_CONTRACT), SB-01, physical H20. H20 remains NO-GO without hardware evidence.

## Next executable action

1. Commit the KR-29 test and this state/documentation update.
2. Verify the final master CI on the exact pushed tip; fix any failure.
3. Complete KR-31 reproducible lab runner and KR-32 WBS/docs.
4. Run the post-merge/second adversarial audit and full regressions.
5. Build the canonical APK after the substantial MS-PH10.5 set, preserve 945/952/967/976.
6. Physical H20 remains NO-GO.
