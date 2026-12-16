# Master Bunker — Canonical State

Updated: 2026-12-16 (MASTER DEVELOPMENT BUNKER — MASTER ONLY / final convergence)

## Canonical branch

- Branch: `master` (only canonical and active development branch).
- Initial local master before convergence: `ae66a4f8`; `origin/master`: `425a2207`.
- Convergence base: `fdb7fb110d4fc67ac327ba2f96a3340df24b4dea` — fast-forward of local `master` to the integration head; tree clean before preservation commit.
- Lineage: `origin/master` `425a2207` (includes Mega Wave/UI9/MB2–MB4 and PR #35 merge `394ba4d4`) → `fix/sci-r1-unified-playback-authority` `9e6b41d8` (186 commits, includes SCI-R3 + AERO-NP-01 R1/R2) → `integration/artfix3-atlas-k57-aero03` `fdb7fb11` (3 commits: `36091bb4` ARTFIX3 D35, `5f7fa8ca` Atlas K57-AERO03, `fdb7fb11` convergence).
- Preserved unpublished work from the SCI-R3 worktree: `build/verification/michi-audio/skills-used.tsv` (+13 AERO-NP-01 R2 rows, blob `fa696ccc`).
- Convergence commits on `master`: pending commit of technical-debt/policy/state and preservation of `skills-used.tsv` (recorded in `MASTER_BUNKER_EVIDENCE.md` after push/CI).

## Integrated in master

| Source | Method | Result |
|---|---|---|
| Mega Wave (`feat/mega-wave-integration` / `feat/mega-wave-r28.18-baseline`, PR #35) | Merged previously as `394ba4d4`; ancestry verified | Preserved; backup tags `backup/mega-wave-integration-50e046ac` and `backup/mega-wave-r28.18-fa1497f4` kept |
| SCI-R3 / `fix/sci-r1-unified-playback-authority` | Fast-forward lineage; `9e6b41d8` is ancestor of `master` | UI9, Mega Wave, unified playback authority, transactional recovery, adaptive Now Playing, Aero Dynamic Mesh, Signal Truth, RTP fixes, playlists/library corrections preserved |
| ARTFIX3 D35 | 154/154 candidate paths reconciled; commits `36091bb4`, `fdb7fb11` | Artist Enrichment/artwork/context flows integrated; 7 production gates remain `false` |
| Michi Atlas K57-AERO03 FINAL | 40/40 candidate paths integrated; commit `5f7fa8ca`, `fdb7fb11` | Autonomous core, Genre Fix integration, contextual navigation/editorial content preserved; editorial extension/Kitty inert |

## Preserved workstreams

Metadata Editor, Michi Intelligence, Genre Fix, Michi Link, AirCat, Michi Control, Michi Hub (where present), libraries/playlists, playback engine, UI9/Mega Wave, Settings/Aero, and Michi Micro Server interoperability. Historical WIP from old master was backed up before convergence in `/tmp/opencode/master-wip-backup-20261216/` and `stash@{0}`; `stash@{1}` remains untouched. No stash was dropped.

## Branch/worktree status

Sprint worktrees/branches are pending final verification and retirement after push/CI:
- `/home/cristian/michi-mobile-sci-r3` + `fix/sci-r1-unified-playback-authority` (local/remote) — all commits are ancestors of `master`; only exclusive change (`skills-used.tsv`) copied to `master`.
- `/home/cristian/michi-mobile-artfix3-atlas` + `integration/artfix3-atlas-k57-aero03` — tip equals pre-convergence `master`.
- `/tmp/opencode/artfix3-atlas/base-artfix3` — ARTFIX3 application worktree; 154 staged paths must be verified preserved in `master` before removal.
- Historical detached worktrees `master-16f2d63b-build` (`16f2d63b`) and `master-docs` (`043a5178`) remain untouched.

## Technical debt

Consolidated in `docs/development/MASTER_BUNKER_TECHNICAL_DEBT.md` with original IDs and the seven required categories. Open external obligations include TOUCH-64, RTP05, RTP06, QA05, physical certification, APK signing, R4-IB-03, Aero visual validation, Now Playing/Signal Truth physical validation, Artist Enrichment/Atlas residual regressions, Atlas T4/Kitty gates and the recorded legacy/interoperability items. None blocks the development merge; `RELEASE_GO` remains false.

## Validation and CI

- Joint-tree validation executed through the mandatory `gradle-run` lifecycle: pending recording in `MASTER_BUNKER_EVIDENCE.md`.
- Exact-HEAD CI for the final pushed `master`: pending verification and recording.
