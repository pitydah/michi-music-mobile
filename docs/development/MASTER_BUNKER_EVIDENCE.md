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

## MB2/MB3 consolidated integration — 2026-12-09

Status: integration and local certification complete; exact-HEAD CI result recorded below. This is not physical/production certification.

### History and attribution
- `394ba4d4` merge(player): Mega Wave `50e046ac` integrated into UI9 master `ae66a4f8`; also the PR #35 merge commit.
- `2d798caf` merge(app): UI9 playlist surfaces and PSM legacy compatibility.
- `2051556c` audit checkpoint plus annotated tag `audit/master-bunker-02-integration-01`.
- `55017890` canonical Link UI9 queue/playback projection; `d210adcd` AndroidTest fixture recovery; `6a82ce10` lint gates; `4393b859` Data contracts; `23bce033` shared ReplayGain observation; `04f52aac` playlist evidence and effective-vs-saved ReplayGain; `5eddf01b` legacy remote command authority; `28e5de33` Home reauth and legacy handoff transfer; `d331c634` modal authority and catalog display; `88c81ca4` Signal Truth evidence and modal contracts; `1b031c87` semantic reorder and deck drag; `67ef2b76` per-deck release authority and per-class test isolation; `c09d488e` deck drag, dock geometry, navigation authority.

### Verified local evidence
- PSM five suites green: `PlaybackReauthTest`, `PlaybackSessionManagerTest`, `QueueMappingTest`, `RemoteCommandAuthorityTest`, `RemoteQueueAuthorizationTest`.
- `:data:testDebugUnitTest` 1117 tests green.
- `:michi-link-client:testDebugUnitTest` 352 tests green, 2 skipped.
- `:player:testDebugUnitTest` green; `:app:testNormalDebugUnitTest` and `:app:testFdroidDebugUnitTest` full suites green.
- Lint green: `:player:lintDebug`, `:app:lintNormalDebug`, `:app:lintFdroidDebug`.
- `tools/check_settings_architecture.py` PASS; AndroidTest compilation green for both flavors.
- `PlaylistDetailScreenTest` 41/41, `AddTracksDialogTest` 10/10, UI9 modal/deck/navigation/contact/pinned-drag suites green.

### APK artifacts at `c09d488e`
- Normal debug 266,446,086 bytes, sha256 `33b69cb3b2e940da66d121661dd02b156dc87a3792dc4f9f403528f5fff059b1`.
- F-Droid debug 266,446,102 bytes, sha256 `cbdc14fe3f8e409d44806ed5d023d40eb1219839663cd0d090bc95006fecac18`.
- Normal release unsigned 165,411,921 bytes, sha256 `4f55c043338ba817d896cc32b817879f269daa5bda6a8fe7cab8c122b58776d5`.
- F-Droid release unsigned 165,411,937 bytes, sha256 `f2626496d4fc5333f5c2b6fc9aef80705229c70d025a7aa27bfc473d61b0fb88`.
- versionCode 1024, versionName 0.1.0-alpha; debug signature `CN=Android Debug` SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`. Release signing requires the owner keystore; none was present, so release APKs are unsigned.

### KILLCRITIC
- Real Kotlin compilation plus wiring verification at `c09d488e`, using Gradle-cached `kotlin-compiler-embeddable 2.1.21` because no system `kotlinc` exists.
- `KILLCRITIC_RESPONSIVE=14/14 PASS`; `KILLCRITIC_WIRING=14/14 PASS`.

### Mega Wave preservation and retirement
- Both tips remain ancestors of `c09d488e`; zero canonical paths missing (662/662); zero deletions vs `50e046ac`.
- Remote branches `feat/mega-wave-integration` and `feat/mega-wave-r28.18-baseline` deleted after that proof; no remote `feat/mega-wave*` heads remain.
- PR #35 already merged as `394ba4d4` on 2026-12-09T02:14:09Z; no reopen.

### Exact-HEAD CI
- Run `48383701193` for `c09d488e`: Lint, Room, Build Normal, Build F-Droid, UI7 Gate success; Unit Normal, Unit F-Droid and Instrumented API 36 were in progress when this section was written.
