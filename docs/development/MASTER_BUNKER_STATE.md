# Master Bunker — Canonical State

Updated: 2026-12-16 (MASTER DEVELOPMENT BUNKER — MASTER ONLY / final convergence)

## Canonical branch

- Branch: `master` (only canonical and active development branch).
- Initial local master before convergence: `ae66a4f8`; `origin/master`: `425a2207`.
- Convergence base: `fdb7fb110d4fc67ac327ba2f96a3340df24b4dea` — fast-forward of local `master` to the integration head; tree clean before preservation commit.
- Lineage: `origin/master` `425a2207` (includes Mega Wave/UI9/MB2–MB4 and PR #35 merge `394ba4d4`) → `fix/sci-r1-unified-playback-authority` `9e6b41d8` (186 commits, includes SCI-R3 + AERO-NP-01 R1/R2) → `integration/artfix3-atlas-k57-aero03` `fdb7fb11` (3 commits: `36091bb4` ARTFIX3 D35, `5f7fa8ca` Atlas K57-AERO03, `fdb7fb11` convergence).
- Preserved unpublished work from the SCI-R3 worktree: `build/verification/michi-audio/skills-used.tsv` (+13 AERO-NP-01 R2 rows, blob `fa696ccc`).
- Convergence commits on `master`: `f855f9bd` (skills receipt preservation), `71816445` (technical debt, MASTER ONLY policy/state/matrix/evidence register), `315afa5e` (fix duplicate mosaic artwork read found by CI). Final state/evidence update follows as a docs-only descendant.

## Integrated in master

| Source | Method | Result |
|---|---|---|
| Mega Wave (`feat/mega-wave-integration` / `feat/mega-wave-r28.18-baseline`, PR #35) | Merged previously as `394ba4d4`; ancestry verified | Preserved; backup tags `backup/mega-wave-integration-50e046ac` and `backup/mega-wave-r28.18-fa1497f4` kept |
| SCI-R3 / `fix/sci-r1-unified-playback-authority` | Fast-forward lineage; `9e6b41d8` is ancestor of `master` | UI9, Mega Wave, unified playback authority, transactional recovery, adaptive Now Playing, Aero Dynamic Mesh, Signal Truth, RTP fixes, playlists/library corrections preserved |
| ARTFIX3 D35 | 154/154 candidate paths reconciled; commits `36091bb4`, `fdb7fb11` | Artist Enrichment/artwork/context flows integrated; 7 production gates remain `false` |
| Michi Atlas K57-AERO03 FINAL | 40/40 candidate paths integrated; commit `5f7fa8ca`, `fdb7fb11` | Autonomous core, Genre Fix integration, contextual navigation/editorial content preserved; editorial extension/Kitty inert |

## Preserved workstreams

Metadata Editor, Michi Intelligence, Genre Fix, Michi Link, AirCat, Michi Control, Michi Hub (where present), libraries/playlists, playback engine, UI9/Mega Wave, Settings/Aero, and Michi Micro Server interoperability. Historical WIP from old master was backed up before convergence in `/tmp/opencode/master-wip-backup-20261216/` and `stash@{0}`; `stash@{1}` remains untouched. No stash was dropped.

## Branch/worktree status (retired after preservation)

- `/home/cristian/michi-mobile-sci-r3` removed; local and remote `fix/sci-r1-unified-playback-authority` deleted after proving `9e6b41d8` is an ancestor of `master` and its only exclusive change (`skills-used.tsv`, blob `fa696ccc`) is committed in `f855f9bd`. PR #37 is `MERGED` / closed (merge commit observed `9e6b41d8`; no release).
- `/home/cristian/michi-mobile-artfix3-atlas` removed; local `integration/artfix3-atlas-k57-aero03` deleted after proving tip `fdb7fb11` is an ancestor of `master`.
- `/tmp/opencode/artfix3-atlas/base-artfix3` removed after verifying all 154 ARTFIX3 paths are present in `master` (147 byte-identical, 7 documented reconciliations) and preserving a backup patch at `/tmp/opencode/artfix3-atlas/base-artfix3-staged-20261216.patch` (SHA-256 `9ebba30f6ed4a762cf8a2a83a6e1cfdffcb5b8ddc8e86a2e6bbae9eb4f049b4c`).
- Historical detached worktrees `master-16f2d63b-build` (`16f2d63b`) and `master-docs` (`043a5178`) remain untouched; both stashes (`stash@{0}`, `stash@{1}`) remain untouched; backup tags for Mega Wave remain.

## Technical debt

Consolidated in `docs/development/MASTER_BUNKER_TECHNICAL_DEBT.md` with original IDs and the seven required categories. Open external obligations include TOUCH-64, RTP05, RTP06, QA05, physical certification, APK signing, R4-IB-03, Aero visual validation, Now Playing/Signal Truth physical validation, Artist Enrichment/Atlas residual regressions, Atlas T4/Kitty gates and the recorded legacy/interoperability items. None blocks the development merge; `RELEASE_GO` remains false.

## Validation and CI

- Local validation through `gradle-run` workflow `d288d31d2d5267caccf226370696a616` (broad scope, `exit_status=0`, `failed_tasks=[]`, `elapsed_seconds=1899.713`): `:core:testDebugUnitTest` 1181/0 fail, `:data:testDebugUnitTest` 1117/0 fail (incl. `Migration3To4Test`, `Migration10To11Test`, `Migration11To12Test`), `:player:testDebugUnitTest` 1403/0 fail, `:michi-link-client:testDebugUnitTest` 371/0 fail, `:aircat-transfer:testDebugUnitTest` 421/0 fail, `:app:testNormalDebugUnitTest` 5012/0 fail (10 skipped), `:app:testFdroidDebugUnitTest` 5012/0 fail (10 skipped), `:app:lintNormalDebug` 0 errors (185 warnings/info), `:app:assembleNormalDebug` and `:app:assembleFdroidDebug` PASS, `:app:compileFdroidDebugAndroidTestKotlin` PASS.
- Additional local checks: `tools/atlas` Python 24/24 PASS; `tools/tests/test_sci_r3_*.py` 83/83 PASS; `scripts/verify_michi_opencode_skills.sh --check` exit 0; `tools/check_settings_architecture.py` PASS; `git diff --check` on convergence commits clean.
- Exact-HEAD CI run `49788896957` on `718164459f58e558844ed8a5580d50cdd95a4a71`: 6 other jobs success; Job G failed with 3 real failures in `ArtistMosaicGridTest` caused by duplicate artwork load (torn Compose state read); fixed in `315afa5e`. Job B also hit a transient Maven Central HTTP 429.
- Local validation of fix via `gradle-run` workflow `261165e4ba645463848eb094d201589c`: `ArtistMosaicGridTest` 16/16 PASS, plus `ArtistPresentationInvalidationTest` and `ArtistScopedMosaicObservationTest` 18/18 PASS (API31); targeted artist/mosaic JVM tests PASS; `:app:lintNormalDebug`, Normal/F-Droid debug builds and F-Droid androidTest compile PASS.
- Exact-HEAD CI run `49795803724` on `315afa5e06d1bc9e2512ed938958c07a12b3769d`: **9/9 success** after rerunning Job B once (Maven 429). Job G API36 passed full instrumented suite: 306 tests, 0 failures, 46 skipped (opt-in/live). Job H classified `RELEASE_CERTIFIED_GO` for the technical release build; release signing/distribution remains pending (`R4-IB-02`). The docs-only state/evidence commit after `315afa5e` triggers its own CI run, reported in the delivery report.
- MPX-01 (MiniPlayer Aero Signature + Aero Pulse) on `master`, baseline `f248242dbba647b6a5c5a10ec56514d4f4e25f3a`: implemented stable opening identity/host lease, typed operational feedback + reconciled local command observation, Aero Signature layout/geometry/contrast/destination roles, Aero Pulse renderer/semantics/geometry, artwork receipt opt-in, bounded per-chrome 32-entry palette LRU, extracted lifecycle-aware host chrome and single-use exterior notice, preserving UI9/NowPlaying/Mesh/Link contracts. Local validation via `gradle-run` workflow `06a622490fd2b739520c76b2a0e95191` (exit 0 per command): `:app:testNormalDebugUnitTest` 5068 tests / 0 failures / 10 skipped; `:app:testFdroidDebugUnitTest` 5068 / 0 failures / 10 skipped; `lint` PASS; `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, Normal/F-Droid androidTest compile/assemble PASS; API31 emulator `SmokeNavigationTest` + `AeroPlayerTransitionComposeTest` 3/3 PASS; focused MPX JVM/UI tests (`MiniPlayerContentTest` 25, `PlaybackSessionManagerTest` 47, `MpxAeroPulseTest` 14, host harness 100-tick G8a) PASS. Residual G8b runtime comparison, H01–H12 physical, live remote/Stream and visual captures remain in `MASTER_BUNKER_TECHNICAL_DEBT.md` (rows `MPX01-*`). Candidate CI run is verified after push and reported in the delivery report.
