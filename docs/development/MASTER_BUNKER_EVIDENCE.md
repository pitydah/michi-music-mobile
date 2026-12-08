# Master Bunker Evidence

## 2026-12-08 — Master Bunker 01 preflight and consolidation

### Preservation

- `git status --short --branch`: clean on `fix/r1732-physical-pairing-recovery`.
- `git stash list`: empty.
- Worktrees: main checkout plus historical detached worktrees; no uncommitted worktree changes were modified.
- Backup tag created: `backup/master-before-bunker-01` → annotated tag object `4b0a91cb94ddb7dbc4d2077377ac8e9d5c7bf8cd`, target `983a28c5b446bf9eb68f965bb25f5499e6114d9a`.

### Branch inventory

- 44 remote branches audited; 5 requiring reconciliation plus 2 Mega Wave exclusions.
- `fix/r1732-physical-pairing-recovery`: 42 ahead / 0 behind; no Mega Wave path or subject in its diff.
- `docs/killcritic-merge-closure`: 1 ahead / 273 behind; docs-only `2d8c28ec`, cherry-picked as `cc81b3e4`.
- `automation/runtime-ui-capture-20260720`: 18 ahead / 834 behind; only `.github/scripts/capture-runtime-ui.sh` and `.github/workflows/runtime-ui-capture.yml` recovered and adapted. Temporary compatibility patchers and old source edits were not imported.
- `feature/playlists`: 14 ahead / 783 behind; playlist features and encrypted-identity recovery already exist in master; old replay-gain change is superseded by context-aware `ReplayGainReader.read(context, path)`.
- `feature/playlists-audio-import`: 1 ahead / 784 behind; modern `PlaylistsViewModel.createPlaylist/addTracksToPlaylist` and context-aware replay-gain already exist.

### Integration

- PR #36 merged with `git merge --no-ff origin/fix/r1732-physical-pairing-recovery`; merge commit `be8bd6c5b4af841924f772b620dbc61c565b3de7`; 64 files, +8,287/−390.
- UI8 docs closure cherry-picked as `cc81b3e4`; 1 file, +48/−2.
- Automation capture workflow recovered selectively; source compatibility patches not imported.

### Mega Wave preservation

- `feat/mega-wave-integration` remains `50e046ac4915cf4ff57cbe30b312af5672e0796d`.
- `feat/mega-wave-r28.18-baseline` remains `fa1497f4fa197db50bd297e6cd2c93bc66a8a3c8`.
- PR #35 untouched. No cherry-pick, file copy, or merge from those refs.

### Pending evidence

- First master CI run after consolidation.
- Local exclusive-commit branch audit.
- MS-PH10.5 KR-25–KR-32 work, regressions, APK and final report.

## 2026-12-08 — MS-PH10.5 first corrective set

- `6fa90ddc`: KR-25 per-server revision and CAS (`saveDeviceIfCurrent`) used by canonical PIN, canonical QR, legacy PIN and legacy QR; KR-26 failed durable commit model; KR-28 live EventClient tracking/disconnect; KR-29 HOME_REQUEST_REUSED.
- `b423b80c`: KR-27 `getAuthorizedDevice` for ConnectionManager, AirCat identity checks and SyncWorker.
- Targeted tests: `PairedDeviceRegistryTest`, `LinkClientTest`, `SyncViewModelTest`, `HomeEnrollmentCoordinatorTest`, `PairingDiagnosticsTest` exit 0.
- K20.1 real lab (`9e9ca6a1…` on 19744): PIN 1/1 and Home membership 2/2 passed on master.
- K20.2 real lab (`3ae87ea4…` on 19745): PIN 1/1 and Home membership 2/2 passed on master.
- Lab properties restored after the differential run; frozen lab and physical ZimaOS untouched.
- `getAuthorizedDevice` returns null when the registry read is Corrupt/Unavailable, so a displayed historical snapshot cannot authorize a new connection.
- Mega Wave refs remain untouched.
