# Master Bunker Evidence

## 2026-12-30 — Artist Enrichment R5.1.5 E4 Residual Closure (`P01–P07`, base `ca44fdab`)

- Branch: `master` (Modo Búnker; cero ramas, worktrees, PRs, tags, releases ni force-push). Room `ArtistEnrichmentCacheDatabase` v22 intacto (`git diff data/schemas/` vacío).
- Static checks: `MAIN_SRC_FIXTURE_HITS=0`, `APK_FIXTURE_HITS=0` en `normalDebug`, `fdroidDebug` y `playstoreDebug`; `git diff --check` limpio; `actionlint` limpio; `gitleaks stdin` 0 leaks (~186 KB).
- DeepSeek Delegate (`--mode readonly`):
  - Review #1 (`ses_d3b3a7e30ffeLolcALbzkSvl5k`, `20261229-232647-1d2ce5`, `$0.047048`): 5 P1 + 5 P2 (`DS-01..DS-10`), 10/10 corregidos.
  - Review #2 (`ses_d3b346659ffev1yMft8Lwu0fgK`, `20261229-233326-8a6f85`, `$0.070719`): 3 P1 + 4 P2 (`R2-01..R2-07`), 7/7 corregidos.
- `gradle-run` workflow `b84cc68c46d5a612df3945ecdadcf8ba` (finalizado con `finish`): suite unitaria `:core`, `:data`, `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest` (logs `0009`/`0010`), `:app:lintNormalDebug` (`0014.log`, exit `0`), 5 APKs debug/androidTest (`0016.log`/`0017.log`, exit `0`).
- AVD `SciR3Api31` (`emulator-5554`, `ro.kernel.qemu=1`, apagado limpiamente con `emu kill`; Xiaomi `26dfb91d` intacto):
  - Recorrido A two-PID (`verifyCachedArtwork` real): `normalDebug` PID `30674 → 30837`, `fdroidDebug` PID `31236 → 31383`, ambos `verificar_recorrido_ae.py --observado` exit `0`, `net_reopen=0`, `approval_count=1`, `page_clicks=0`.
  - `controlNegativoObservadorTransporte`: `normalDebug` 1/1 PASS, `fdroidDebug` 1/1 PASS.
  - Catálogo B two-PID (`normalDebug`): `comprobar_catalogo_b.py` exit `0` (`Balance válido · 44 créditos · 33 perfiles · 97 campos disponibles · 2 ausencias`) + 5/5 mutaciones negativas rechazadas.
  - `ArtistEnrichmentP06P07UiAndroidTest` (`T17–T19`, 320/360/412 dp, `fontScale 1.0/2.0`, 600 artistas virtualizados): `normalDebug` 6/6 PASS, `fdroidDebug` 6/6 PASS.
  - `E49` live probe (`-e michiLiveProviders true`): `ArtistProviderQuotaException` en ambos tests (`PENDING_EXTERNAL_PROVIDER`, sin falso verde).
  - Capturas PNG reales inspeccionadas: `vista_antes.png`, `vista_comparar.png`, `vista_despues.png`.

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
- Run `48383701193` for `c09d488e` initially had Lint, Room, Build Normal, Build F-Droid and UI7 Gate green; it ultimately failed Unit F-Droid and Instrumented API 36. Those defects were fixed by `7f00faa0`, `4fb626fe`, `02d57650`, `ec4ed65e` and `0365ba4f`.

## 2026-12-09 — Canonical master CI green at `0365ba4f`

Status: static/build/emulator CI certification. This is **not** physical H20/D5 certification and not a signed production release.

### Final canonical commits
- `55017890` Link canonical UI9 queue/playback projection and verified-Home wire fixture.
- `d210adcd` AndroidTest fixtures for the current session authority.
- `6a82ce10` player/app Normal/app F-Droid lint gates.
- `4393b859` Data visibility and playlist evidence contracts (Data 1117 tests).
- `23bce033` shared ReplayGain preference observation; `04f52aac` playlist evidence and saved-vs-effective ReplayGain.
- `5eddf01b` legacy remote command authority; `28e5de33` Home reauth and legacy handoff transfer.
- `d331c634`, `88c81ca4`, `1b031c87`, `67ef2b76`, `c09d488e`, `7f00faa0`, `4fb626fe`, `02d57650` app/UI/test stabilization.
- `ec4ed65e` isolates every `PlaybackSessionManager` test scope (36 managers) and repairs the emulator runner script. This removed the CI-only `UncaughtExceptionsBeforeTest` and `isRemoteActive` flake.
- `0365ba4f` replaces unstable AeroMotion pixel capture with an opt-in rendered-phase observer; the CI emulator was dying during repeated `captureToImage` of a moving SwiftShader surface.

### Exact-HEAD CI — run `48418366676`
- Head SHA `0365ba4ff0c23bdba5aad0ced982d2db8799db4e`.
- Status `completed`, conclusion `success`; created `2026-12-09T22:16:16Z`, completed `2026-12-09T22:36:08Z`.
- URL https://github.com/pitydah/michi-music-mobile/actions/runs/48418366676
- All nine jobs green:
  - Job A — Lint
  - Job B — Unit Tests (Normal)
  - Job C — Unit Tests (F-Droid)
  - Job D — Room Migrations & Schemas
  - Job E — Build (Normal)
  - Job F — Build (F-Droid)
  - Job G — Instrumented Tests (Normal, API 36)
  - Job H — UI7 Release Gate
  - Quality Gate — Release Candidate Stability
- Instrumented artifact: AeroMotion class ran first on the fresh emulator (8 tests), then the remaining suite ran with AeroMotion excluded: **233 tests, 0 failures, 0 errors, 45 skipped**, 569.34s. Combined instrumented total: 241 tests, 0 failures.
- Earlier run `48411533916` failed because the AeroMotion pixel-capture test killed the emulator; it is superseded by this result.

### Local evidence at `0365ba4f`
- `:app:compileNormalDebugKotlin`, `:app:lintNormalDebug`, `:app:lintFdroidDebug`: green.
- Full `:app:testNormalDebugUnitTest` and `:app:testFdroidDebugUnitTest`: green.
- `AeroMotionComposeTest` full class (8 tests) and the focused motion-gating test: green on local `Medium_Phone` API 36.
- Previously verified and unchanged at this commit: Data 1117, Michi Link 352 (2 skipped), player unit tests, PSM five suites, settings architecture gate, AndroidTest compilation for both flavors.
- KILLCRITIC at `0365ba4f`: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.

### APK artifacts at `0365ba4f`
Directory `/tmp/opencode/mb2/apk-0365ba4f/` (not in Git history).
- Normal debug 266,446,086 bytes, sha256 `536b7b73640c580769d8db31f023ee62d72a8f3973442e709c2ddfdbae5f390c`.
- F-Droid debug 266,446,102 bytes, sha256 `8cd4ddcd0badbdec982f6929cccc56700f1b8f6a80acfb90bbf3c1d06a3c5646`.
- Normal release unsigned 165,411,921 bytes, sha256 `5960cac65942c7b51308c304b5418d21a36a680b2af6933d7b74d6b2e64f5ceb`.
- F-Droid release unsigned 165,411,937 bytes, sha256 `8790a1c51a6027684d5a83a61abc6590794ae3f0a24fc8fcb7fda40a7fc01a1e`.
- versionCode **1029**; versionName `0.1.0-alpha` (normal) / `0.1.0-alpha-fdroid`; debug package `org.michimusic.mobile.debug`, release package `org.michimusic.mobile`.
- Debug V2 signer `CN=Android Debug`, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Release APKs are unsigned (`DOES NOT VERIFY`, no META-INF/MANIFEST.MF): no owner keystore was available. Release signing remains an owner action.
- Consolidated bundle `/tmp/opencode/mb2/michi-music-mobile-0365ba4f-apk-bundle.zip`, 681,416,911 bytes, sha256 `0b7775dc3fa96ca936ff51a5494d1634c2859afc572fa9ff3363c7080f4ed240`.

### Preservation and repository state
- `master` = `origin/master` = `0365ba4ff0c23bdba5aad0ced982d2db8799db4e`.
- PR #35 merged as `394ba4d4`; both Mega Wave tips remain ancestors; canonical inventory 662/662 present; zero deletions vs `50e046ac`.
- Remote Mega Wave branches were retired only after that proof; no `refs/heads/feat/mega-wave*` remains.
- Annotated audit tag `audit/master-bunker-02-integration-01` remains at `2051556c`.
- No force-push, no new branch, no history rewrite.

## 2026-12-10 — Final canonical green revision `26c94453`

Status: CI (build, lint, unit, emulator instrumented, Room, release gate) green. **Not physical H20/D5 certification; release APKs remain unsigned because no owner keystore is present.**

### Flake closure after the first green checkpoint
The first green run (`48418366676`, `0365ba4f`) still had two CI-only classes of instability:
- `PlaybackSessionManagerTest` leaked process-wide `Dispatchers.Main` state and PSM collector jobs across test methods; this caused an intermittent `isRemoteActive` assertion and `UncaughtExceptionsBeforeTest`.
- `AeroMotionComposeTest` used repeated `captureToImage()` of a moving SwiftShader Canvas; the emulator graphics process died mid-test and UTP recorded an empty failure.

Fixes, each verified locally and in CI:
- `ec850d5d`: per-class JVM isolation in `app/build.gradle.kts` (`forkEvery = 1`, `maxParallelForks = 1`); AeroMotion probes the resolved palette through an opt-in callback instead of pixel capture; all PSM test classes pass an explicit `testScope`.
- `fdf09838`: PSM teardown cancels its scope, drains best-effort, and always resets Main in `finally`; a teardown leak can no longer skip `Dispatchers.resetMain()`.
- `26c94453`: the coalesced legacy remote seek uses the manager's injected `ioDispatcher` instead of `Dispatchers.IO`, so `advanceUntilIdle()` deterministically observes `sendSeek(9900)`.

AeroMotion now runs first on a fresh emulator via a single-line Gradle command; the remaining suite runs with that class excluded. Both invocations pass.

### Exact-HEAD CI — run `48444009457`
- Head SHA `26c94453190a2578a350cf01ace63d9a5d147f31`.
- Status `completed`, conclusion `success`; created `2026-12-10T00:55:38Z`, completed `2026-12-10T01:23:30Z`.
- URL https://github.com/pitydah/michi-music-mobile/actions/runs/48444009457
- All nine jobs green: Lint; Unit Tests Normal; Unit Tests F-Droid; Room Migrations & Schemas; Build Normal; Build F-Droid; Instrumented Tests (Normal, API 36); UI7 Release Gate; Quality Gate.
- Instrumented: AeroMotion 8/8 on the fresh emulator, then 233 tests with 0 failures/45 skipped in 686.19s. Combined 241 tests, 0 failures.

### Local evidence at `26c94453`
- Full `:app:testNormalDebugUnitTest` and `:app:testFdroidDebugUnitTest` green with per-class JVM isolation.
- PSM five suites, Data 1117, Michi Link 352 (2 skipped), player unit tests, settings architecture gate: green (previously verified; only the PSM seek one-liner changed afterwards and was re-tested).
- `:app:lintNormalDebug`, `:app:lintFdroidDebug`, AndroidTest compilation both flavors: green.
- KILLCRITIC: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.

### APK artifacts at `26c94453`
Directory `/tmp/opencode/mb2/apk-26c94453/`.
- Normal debug 266,446,086 bytes, sha256 `1703631fafe11a33d3a10f02e26fb356ad6f7be53156c94fecf1c8d1e8c43560`.
- F-Droid debug 266,446,102 bytes, sha256 `24ddcc576cf7007e8644bed7363bc1fff6a2ee4d9b5443e74ad805a97f9de911`.
- Normal release unsigned 165,411,921 bytes, sha256 `b0374e350b4411e66761af7e3c5a10cf6aba641bedd4ef3fb9076600f7cfcd0e`.
- F-Droid release unsigned 165,411,937 bytes, sha256 `d0825c55e50c8841787f19e7e5ab0887c3eb667b6a670d0d8a38c0608a206b65`.
- versionCode **1033**; versionName `0.1.0-alpha` / `0.1.0-alpha-fdroid`; debug package `org.michimusic.mobile.debug`, release `org.michimusic.mobile`.
- Debug V2 signer `CN=Android Debug`, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Release APKs: `DOES NOT VERIFY` (missing META-INF/MANIFEST.MF); owner keystore required to sign.
- Bundle `/tmp/opencode/mb2/michi-music-mobile-26c94453-apk-bundle.zip`, 681,415,326 bytes, sha256 `864fa89948db507ee356da2761308948e66ba131dd8f73381a75e45ec97f8704`.

### Repository state
- `master` = `origin/master` = `26c94453190a2578a350cf01ace63d9a5d147f31` at the time of this evidence.
- Annotated tag `audit/master-bunker-02-integration-01` remains at `2051556c`; PR #35 merged as `394ba4d4`; Mega Wave branches retired only after 662/662 canonical preservation and zero deletions; no force-push or history rewrite.

## 2026-12-10 — Final code HEAD `0d320af4` (test-only closure)

`0d320af4` contains only test-side closure on top of `26c94453`: the legacy remote-control test no longer auto-confirms a pending queue action it intends to prove was not written; a test-only `CoroutineExceptionHandler` prevents a leaked background collector from being re-reported as `UncaughtExceptionsBeforeTest`; and all PSM test scopes are drained best-effort while `Dispatchers.resetMain()` always runs.

- Exact-HEAD CI run `48458063623` for `0d320af47098cd2ee76f7ea2ada2a4f7329c4fc4`: **success**, all nine jobs green (Lint; Unit Normal; Unit F-Droid; Room; Build Normal; Build F-Droid; Instrumented API 36; UI7 Gate; Quality Gate).
- URL https://github.com/pitydah/michi-music-mobile/actions/runs/48458063623
- Instrumented Job G: success (AeroMotion on a fresh emulator, then the remaining suite).
- APK bytes are unchanged from `26c94453` because `0d320af4` touches only `app/src/test`; use the hashes in the `26c94453` section above.
- `master` = `origin/master` = `0d320af47098cd2ee76f7ea2ada2a4f7329c4fc4`.

Status remains CI/static/emulator certification, not physical H20/D5 certification and not a signed production release.


## 2026-12-10 — MB4 post-green hardening (G1–G7)

Baseline before this block: `c595ff0b1a1000a13c8879d2512050d3226803b8` (CI 9/9 run `48463114288`). Code HEAD at evidence capture: `535fc52e37be108e103578b3545834a909755b09`.

Status: CI, lint, unit and emulator instrumented suites green. **Not physical H20/D5 certification; release APKs remain unsigned because no owner keystore is present.**

### G1 — explicit remote queue authority
- `LinkClient.getPlaybackState()` now projects `ui9Fields` from raw JSON presence only (`state`, `playing`, `shuffle`/`shuffle_enabled` alias conflict -> null, `repeat`/`repeat_mode` alias conflict -> null) and `ui9CurrentIndex` with explicit zero preserved. Absent, null and contradictory fields never borrow evidence; explicit `track_id:null` remains the canonical idle `""`.
- `LinkClient.getQueue()` builds an explicit `UI9QueueRevision` for empty queues too, requires exact item positions, non-blank unique item/track ids, non-degraded payloads, and current item/track correspondence. Degraded or contradictory queues keep display data but never receive a revision.
- `PlaybackSessionManager.remoteQueueAuthority(queue, state)` distinguishes `MODERN`, `MODERN_DEGRADED`, `LEGACY_DEMONSTRATED` and `UNKNOWN`. Legacy is admitted only when all versioned occurrence fields are absent, not merely when `ui9QueueRevision` is missing. Degraded, contradictory and unknown authorities are rejected with explicit messages; no legacy fallback runs on an invalid Home lease.

### G2 — exact musical selection
- Legacy `playNow` no longer confirms on `playback.playing && queue != null`. It requires the active queue occurrence, the playback identity and the requested track to agree. A host playing B after a request for A stays `ACCEPTED`; it is never declared `CONFIRMED`.
- Adversarial tests cover duplicate track identities (active occurrence still confirms), contradictory queue/state identity (never confirms) and authority change to another endpoint before completion (never confirms the previous endpoint).

### G3 — safe handoff
- Handoff classifies the destination queue with the same explicit authority enum. A title-only search result can never authorize a local track: local tracks require a non-blank content hash and a unique digest match; streaming tracks require the canonical wire id.
- An occupancy preflight still asks for confirmation instead of mutating an active host.
- After a transfer ACK, the source is paused only after the destination readback proves queue order, current index and current track. An unproven transfer keeps the origin active and reports failure; an attach failure restores local playback when the origin was playing.

### G4 — transport, concurrency and Home authority
- Every PSM playback acquisition/fence now uses the Home-aware `currentClient(deviceId)`; `RemoteViewModel` volume no longer bypasses the Home lease.
- ReceiverLite creation uses `createReceiverLiteSessionOwned` so ownership is installed atomically and a superseded claim cannot become the active session.
- Absolute repeat/shuffle commands are confirmed by the canonical mutation response (`QueueRepeatResponseDto.effectiveMode`, `QueueShuffleResponseDto.effectiveShuffle`), with contradictory readback blocking confirmation. Relative commands wait for the previous absolute target.
- Legacy seek uses a lock-protected drain loop; a burst of 100 requests produces exactly one `sendSeek` with the final position, and a seek arriving during a send is preserved.
- Versioned remove/skip/move/clear keep preconditions, post-read confirmation and structured failure mapping; ambiguous mutations are not retried.

### G5 — test integrity
- All PSM test scopes now record unexpected coroutine failures and fail their owning test in teardown. `grep` finds no empty `CoroutineExceptionHandler { _, _ -> }` in app, link, data or player tests.
- Scopes are cancelled and drained best-effort; `Dispatchers.resetMain()` always runs.
- `.github/workflows/ci.yml` preserves the AeroMotion instrumented reports under `connected-aero` before the second invocation and uploads both report/output sets.
- Tests modified during MB3/MB4 were audited. The changes strengthen contracts: explicit `testScope` ownership, ReceiverLite `Owned` stubs, digest-bearing handoff fixtures, post-transfer readback fixtures, exact queue authority, no auto-confirmation of pending actions, and no pixel-capture dependency in motion tests.

### G6 — Signal Truth, SSE and ReplayGain
- `EventClientTest` covers the real SSE handshake with bearer authorization, parsed events, blank-bearer zero-request rejection, non-SSE content rejection without a false `CONNECTED`, and token-provider evaluation at connection time.
- `LinkDiscoveryTest`/`R16DiscoveryStatusTest` and `LinkClientTest` remain the discovery/transport coverage. No regression was accepted in this block.
- Bluetooth profile access keeps one justified class-level `MissingPermission` suppression; the effective `permitted()` gate and `SecurityException` handling remain.
- `ReplayGainPreferenceModeObserverTest` verifies live SharedPreferences reactivity, including invalid values mapping to `OFF`.
- `ReplayGainAudioProcessor.modeState` exposes the effective configured mode as a `StateFlow`; `SignalTruthReplayGainControls` collects it and `SignalTruthReplayGainControlsTest` proves recomposition from `OFF` to `TRACK` while the saved preference remains a separate fact.

### G7 — final verification and artifacts
- Full local suites at `535fc52e`: `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:data:testDebugUnitTest`, `:michi-link-client:testDebugUnitTest`, `:player:testDebugUnitTest` — exit 0, no failed tasks (1597s).
- Lint at `535fc52e`: `:player:lintDebug`, `:app:lintNormalDebug`, `:app:lintFdroidDebug` — exit 0.
- KILLCRITIC at `535fc52e`: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.
- Exact-HEAD CI run `48545248744` for `535fc52e`: **success 9/9** — Lint; Unit Normal; Unit F-Droid; Room; Build Normal; Build F-Droid; Instrumented API 36; UI7 Release Gate; Quality Gate. URL https://github.com/pitydah/michi-music-mobile/actions/runs/48545248744

### APK artifacts at `535fc52e`
Directory `/tmp/opencode/mb2/apk-535fc52e/` (earlier checkpoints preserved in `/home/cristian/michi-apk-archive/`).
- Normal debug 266,462,474 bytes, sha256 `ebd09f00a99dacfb53ec154e84203cdd6c4683d824415a28842ea0485f32de72`.
- F-Droid debug 266,462,486 bytes, sha256 `da6469c1bfc9d127d0900f59c506ad0b1ac296cf93badb6c6ec53ce2a0d93b17`.
- Normal release unsigned 165,428,305 bytes, sha256 `39f888da6c5eca96479353a362c41eb87c168f0f9cfd8cf55897286f560689d0`.
- F-Droid release unsigned 165,428,321 bytes, sha256 `bcc973dbb8a91ec17810b96c1c6c73706129f2ed6abc86e3e3f8f80db5e96ddb`.
- versionCode **1042**; versionName `0.1.0-alpha` / `0.1.0-alpha-fdroid`; package `org.michimusic.mobile.debug` (debug), targetSdk 35, native ABIs `arm64-v8a armeabi-v7a x86 x86_64`.
- Debug V2 signer `CN=Android Debug`, SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Release APKs: `DOES NOT VERIFY`; no owner keystore exists in the repository or worktree.
- Bundle `/tmp/opencode/mb2/michi-music-mobile-535fc52e-apk-bundle.zip`, 681,435,747 bytes, sha256 `8f6cdc04084d774b44de2735bcff24d6e722c31d4985954a4582069e96e2acf6`.

### Repository state
- `master` code HEAD at evidence capture: `535fc52e37be108e103578b3545834a909755b09`; this documentation commit follows it.
- Previous APK 1033 (`26c94453`), 1029 (`0365ba4f`) and 1026 (`4fb626fe`) artifacts are preserved outside the repository.
- Annotated tag `audit/master-bunker-02-integration-01` remains at `2051556c`; PR #35 merged as `394ba4d4`; no Mega Wave branch remains and no force-push or history rewrite occurred.

Status remains CI/static/emulator certification, not physical H20/D5 certification and not a signed production release.

## 2026-12-10 — MB4 test-only closure and exact-HEAD CI

After the MB4 verification block, three test/documentation-only commits followed:

- `1dc05225` — MB4 evidence document.
- `35def754` — stabilized the 480dp/2x genre-detail instrumented navigation with semantics activation and isolated the two instrumented report directories between the AeroMotion and full-suite invocations.
- `1e231a9b` — restored the EventClient SSE reconnect, server-restart and malformed-event tests (7 tests total) and kept token-provider-at-connection coverage.

Exact-HEAD CI run `48558840567` for `1e231a9b8391d85d930656e315d6b80323507d44`: **success 9/9** — Lint; Unit Normal; Unit F-Droid; Room; Build Normal; Build F-Droid; Instrumented API 36; UI7 Release Gate; Quality Gate. URL https://github.com/pitydah/michi-music-mobile/actions/runs/48558840567

The APK 1042 artifacts above were built at `535fc52e`. The later commits touch only documentation, CI workflow and `app/src/androidTest`/`michi-link-client/src/test` files, so the product binary is unchanged; use the `apk-535fc52e` hashes. `master` = `origin/master` = `1e231a9b8391d85d930656e315d6b80323507d44`.

Status remains CI/static/emulator certification, not physical H20/D5 certification and not a signed production release.

## 2026-12-10 — MB4-R2 final authority hardening (K33–K38)

Baseline: `535fc52e37be108e103578b3545834a909755b09` (MB4 G1–G7 green, CI 9/9 run `48545248744`). Code HEAD: `7c6271f22380e131f033f21d57a9fec525bd6ae7`.

### Closed routes
- **K33 — Play before verification:** legacy `requestReservedQueuePlayback` now transfers, reads the installed queue/state, verifies order, identity and occurrence, rechecks authority, and only then sends Play; post-command readback is the only confirmation source. Mismatch, extra row, permutation, wrong track, missing state, ambiguous occurrence and authority change all produce zero Play calls and truthful messages.
- **K34 — Explicit legacy capability:** `RemoteQueueAuthority` keeps MODERN/MODERN_DEGRADED/LEGACY_DEMONSTRATED/UNKNOWN, but legacy requires the verified `LEGACY_QUEUE` capability; empty DTOs no longer imply legacy. Home-anchored contexts cannot downgrade. `LinkClient` records raw `queue_version` presence/validity, rejects malformed modern payloads instead of legacy fallback, and never manufactures version zero.
- **K35 — Transactional handoff:** destination queue, index, track identity, playing state and position tolerance are verified before pausing the source; title-only mapping remains removed; failure keeps the origin and avoids stale-session rollback.
- **K36 — Legacy command fencing:** `playNowLegacy`, `removeFromQueueLegacy`, `setRepeatModeLegacy`, `drainLegacySeeks`, handoff and requestQueuePlayback use session epoch, endpoint identity, current client/Home lease and command identity before mutations and after each suspension. Reauth replaces `effectiveAllow` with a bounded epoch/endpoint/client/barrier predicate, never `{ true }`.
- **K37 — Exact remove:** pre-queue occurrence/order/authority is validated; post-queue is compared exactly; empty-list absence is not proof; ambiguous item/track occurrences reject without mutation.
- **K38 — Seek ownership:** immutable `LegacySeekRequest` carries endpoint, epoch, client, track/occurrence, sequence and position; coalescing preserves the latest request while an earlier send is suspended and rejects authority changes.

### Verification
- Full local suites: `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:data:testDebugUnitTest`, `:michi-link-client:testDebugUnitTest`, `:player:testDebugUnitTest` — exit 0, no failed tasks.
- Lint: `:player:lintDebug`, `:app:lintNormalDebug`, `:app:lintFdroidDebug`, `:metadata-fixture:lintDebug` — green.
- AndroidTest compile Normal + F-Droid — green. Settings architecture gate PASS.
- KILLCRITIC at `7c6271f2`: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.
- Exact-HEAD CI run `48603275292` for `7c6271f2`: **SUCCESS 9/9** after rerunning failed jobs. Initial failures were environmental: Maven Central HTTP 429 for `metadata-fixture` lint and one `UI8PlaylistCatalogAppearanceTest` suite-order failure that passed in isolation and on rerun. All nine jobs completed success.

### APK 1048
Directory `/tmp/opencode/mb2/apk-7c6271f2/`; versionCode **1048**, versionName `0.1.0-alpha` / `0.1.0-alpha-fdroid`, package `org.michimusic.mobile.debug`, minSdk 31, targetSdk 35, compileSdk 36, ABIs `arm64-v8a armeabi-v7a x86 x86_64`; debug V2 signer `CN=Android Debug` SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`; release APKs unsigned.
- normal debug `f6f7b4bb2da5ae1abc5cf28c03462824edbdc4332e74814543af217b945d10eb`
- fdroid debug `1a65a59233e144d9932ba52eece81c44d13aa7f2c23186e51d792ff4e6f5732d`
- normal release unsigned `58fde9d35c7f9a93295534b5c5bb6f4d0928c6b1ce108584ab17585b58f0651f`
- fdroid release unsigned `869d8d75c0a2282960fc0053936bd4eb6e7b25cbad73f83aa1fecba6fac41cdb`
- bundle `michi-music-mobile-7c6271f2-apk-bundle.zip` 681,453,694 bytes sha256 `5720218e7db908ff02c967788208e683f7d1dfe66b9ebb85b3fdf7a3bc82d8d3`.

APK 1042 and 1033 remain archived. This is CI/static/emulator certification, not physical H20/D5 certification; release APKs remain unsigned.

## 2026-12-10 — MB4-R3 modern-authority and transaction hardening (K39–K44)

Baseline: `f8322fd9424678b7af7289e4dbbe67548a3a0849` (MB4-R2 green, CI 9/9 run `48613298130`). Code HEAD: `f3a3fed5389698d76e5b28dc4f6e03c95a82b962`.

### Closed routes
- **K39 — Modern authority over legacy capability:** `legacyQueueAuthorityAllowed(endpoint, revision)` requires the verified `LEGACY_QUEUE` capability, no Home anchor, and no observed `ui9QueueRevision`; a modern revision forces modern commands even when the endpoint declares legacy support.
- **K40 — Exact handoff occurrence:** legacy handoff derives the destination occurrence with `ui9RemoteObservedIndex`, then requires the exact index, a nonblank exact track id and a known position within 3000 ms before pausing the source. Unknown or ambiguous destination occurrences reject and the origin keeps playing.
- **K41 — Command fencing:** legacy `playNow` and `setRepeatMode` admit through `ui9RemoteCommandAdmitted`, recheck client authority after each suspension, and publish only when the command is still current. Older results cannot overwrite a newer command.
- **K42 — Seek drain:** every exit path of the coalesced seek drain rechecks for a newer pending request under the lock and continues; a request queued while a failed or superseded send is finishing is never orphaned.
- **K43 — Strict queue wire:** a present `queue_version` that is not a non-negative integer fails the response with a structured `IllegalStateException`; there is no legacy fallback and no manufactured version zero. Legacy `items` rows without positions remain legacy.
- **K44 — Atomic ReceiverLite ownership:** claim and token installation share one critical section; `createReceiverLiteSession` delegates to the owned path; deletion clears only its exact token; retired and superseded creations return structured `LinkException.ReceiverOwnerRetired` / `LinkException.ReceiverSessionSuperseded`.

### Verification
- Targeted K39–K44 suites: `RemoteCommandAuthorityTest`, `QueueMappingTest`, `LinkClientTest`, `UI9VersionedQueueWireTest` — exit 0, no failed tasks.
- Full local suites: `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:data:testDebugUnitTest`, `:michi-link-client:testDebugUnitTest`, `:player:testDebugUnitTest` — exit 0, no failed tasks.
- Lint: `:player:lintDebug`, `:app:lintNormalDebug`, `:app:lintFdroidDebug`, `:metadata-fixture:lintDebug` — green. AndroidTest compile Normal + F-Droid — green. Settings architecture gate PASS.
- KILLCRITIC at `f3a3fed5`: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.
- Exact-HEAD CI run `48663198227` for `f3a3fed5`: **SUCCESS 9/9** — Lint; Unit Normal; Unit F-Droid; Room; Build Normal; Build F-Droid; Instrumented API 36; UI7 Release Gate; Quality Gate. URL https://github.com/pitydah/michi-music-mobile/actions/runs/48663198227

### APK 1050
Directory `/tmp/opencode/mb2/apk-f3a3fed5/`; versionCode **1050**, versionName `0.1.0-alpha` / `0.1.0-alpha-fdroid`, debug package `org.michimusic.mobile.debug`, release package `org.michimusic.mobile`, minSdk 31, targetSdk 35, compileSdk 36, ABIs `arm64-v8a armeabi-v7a x86 x86_64`; debug V2 signer `CN=Android Debug` SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`; release APKs unsigned.
- normal debug 266,478,854 bytes `f5344a899dfa7b67f60ff68ef51b06edffeb9cc761f77c5f828ef6a04266428e`
- fdroid debug 266,495,254 bytes `2d6ecc442a3a11719749bdc3cbaa42c3efb8e9b9c0d4f6c7564482d505cc89ff`
- normal release unsigned 165,428,305 bytes `abd363943a5d98615eb51dec28eec02d286520022135e89969bc6165eaa3038b`
- fdroid release unsigned 165,428,321 bytes `e066546b3fd7855ecb3231c7bb094c79c1ea4dea6727ad7f337547607513f66c`
- bundle `michi-music-mobile-f3a3fed5-apk-bundle.zip` 681,454,652 bytes sha256 `b886430a07db656e5c63cda1bacf891a9138e5b3e3984ca29ba995a6bf35a849`.

APK 1048, 1042 and 1033 remain archived. This is CI/static/emulator certification, not physical H20/D5 certification; release APKs remain unsigned.

## 2026-12-10 — MB4-R4 terminal closure (K45–K50)

Baseline: `08a6aff4ee456da1d8b497c9acdf41cbf5e4c346`. Code HEAD: `a9cf5b57e930edc4402b9176766914c351588c5b`.

### Closed routes
- **K45 — Effective queue authority:** legacy is permitted only with the explicit `LEGACY_QUEUE` capability, no Home anchor, no queue revision, no observed queue-version evidence, and no degradation. A modern revision, queue-version presence or degraded evidence outranks the legacy declaration. `applyRemoteState` and `applyRemoteQueueOnly` now record queue-version presence explicitly.
- **K46/K50 — Handoff occurrence:** legacy mapping uses the canonical `ui9HandoffCatalogId` route; the destination queue must exactly match the mapped order and `currentIndex == idx` before Play. Unknown or ambiguous occurrences reject before Play and keep the origin active. The adversarial fixture now proves the transfer phase is reached, exactly one transfer occurs, and neither Play nor origin pause is called.
- **K47 — Command fencing:** legacy Play Now, Remove and Repeat verify the current client, epoch, command and endpoint immediately before dispatch and after every suspension; stale results cannot publish or overwrite a newer command. Play Now identity/occurrence confirmation and the seek drain preserve K41/K42 behavior.
- **K48 — Receiver token ownership:** `currentReceiverSessionToken` has a private setter and a locked test seam. Deletion without an exact nonblank token fails with structured `ReceiverSessionTokenRequired` before any HTTP request and cannot clear a newer session. Claim, cancellation, revocation and supersession remain coordinated under the receiver lock.
- **K49 — Wire type parity:** `getPlaybackState` and `getQueue` reject malformed `queue_version` and `current_index` with structured `IllegalStateException` instead of manufacturing defaults or falling back to legacy. Queue-version presence/validity remains explicit.
- **K19/K21–K23:** structured errors preserved; the seven EventClient SSE tests cover handshake, blank bearer, non-SSE rejection, token-provider-at-connect, reconnect bearer refresh, server restart without replay and malformed-event drop. Bluetooth suppression remains one justified class-level suppression gated by `permitted()` and `runCatching(SecurityException)`; owner/route validity remains enforced.

### Verification
- Targeted adversarial and PSM/Link suites: `RemoteCommandAuthorityTest`, `QueueMappingTest`, `PlaybackSessionManagerTest`, `PlaybackReauthTest`, `RemoteQueueAuthorizationTest`, `LinkClientTest`, `ReceiverLiteTest`, `UI9VersionedQueueWireTest` — exit 0, no failed tasks.
- Full local suites: `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:data:testDebugUnitTest`, `:michi-link-client:testDebugUnitTest`, `:player:testDebugUnitTest` — exit 0, no failed tasks.
- Lint: `:player:lintDebug`, `:app:lintNormalDebug`, `:app:lintFdroidDebug`, `:metadata-fixture:lintDebug` — green. AndroidTest compile Normal + F-Droid — green. Settings architecture gate PASS.
- KILLCRITIC at `a9cf5b57`: `KILLCRITIC_RESPONSIVE=14/14 PASS`, `KILLCRITIC_WIRING=14/14 PASS`.
- Exact-HEAD CI run `48678846482` for `a9cf5b57`: **SUCCESS 9/9** — Lint; Unit Normal; Unit F-Droid; Room; Build Normal; Build F-Droid; Instrumented API 36; UI7 Release Gate; Quality Gate. URL https://github.com/pitydah/michi-music-mobile/actions/runs/48678846482

### APK 1052
Directory `/tmp/opencode/mb2/apk-a9cf5b57/`; versionCode **1052**, versionName `0.1.0-alpha` / `0.1.0-alpha-fdroid`, debug package `org.michimusic.mobile.debug`, release package `org.michimusic.mobile`, minSdk 31, targetSdk 35, compileSdk 36, ABIs `arm64-v8a armeabi-v7a x86 x86_64`; debug V2 signer `CN=Android Debug` SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`; release APKs unsigned.
- normal debug 266,478,858 bytes `cd3f80762a303e06836a7661fd6f5b8dc6e26b5eda419a25219c88ced118ed92`
- fdroid debug 266,495,254 bytes `6544566a1f56b2a1b9b586cb22c417fcbe9b110836b2163ca568830b2da0c9f6`
- normal release unsigned 165,428,305 bytes `ce415a6513bc1edc1e1adbf34ff022ab460e8949e293b0b74f4d2bb05528e28a`
- fdroid release unsigned 165,428,321 bytes `430fed768528a2fa778d34075d22dc59abc5513af0ba9e6318b32a53cc33e7c8`
- bundle `michi-music-mobile-a9cf5b57-apk-bundle.zip` 681,460,802 bytes sha256 `0abd0859c69b87b8ff40e8301720048ecbaaa4362abacf82218d22f6be012824`.

APK 1050, 1048, 1042 and 1033 remain archived. Residual non-blocking interoperability debt is classified in `docs/interop/MB4_R4_INTEROP_BACKLOG.md`. This is CI/static/emulator certification, not physical H20/D5 certification; release APKs remain unsigned.

## 2026-12-16 — MASTER DEVELOPMENT BUNKER: final convergence (MASTER ONLY)

### Lineage, preservation and cleanup

- Initial local `master`: `ae66a4f8` (`origin/master` `425a2207`). Integration lineage: `origin/master` (includes Mega Wave/UI9/MB2–MB4 and PR #35 merge `394ba4d4`) → `fix/sci-r1-unified-playback-authority` `9e6b41d8` → `integration/artfix3-atlas-k57-aero03` `fdb7fb11` (`36091bb4` ARTFIX3 D35, `5f7fa8ca` Atlas K57-AERO03, `fdb7fb11` convergence). `master` was fast-forwarded to `fdb7fb11` without conflicts.
- Old dirty `master` WIP was backed up before convergence in `/tmp/opencode/master-wip-backup-20261216/` and `stash@{0}`; `stash@{1}` remains untouched. No stash was dropped.
- Unpublished scientific receipt from the SCI-R3 worktree was preserved and committed as `f855f9bd`: `build/verification/michi-audio/skills-used.tsv` blob `fa696ccc` (+13 AERO-NP-01 R2 rows; verified identical to worktree).
- Convergence commits: `f855f9bd` (receipt preservation), `71816445` (technical debt, MASTER ONLY policy/state/matrix/register), `315afa5e` (fix duplicate mosaic artwork read found by CI). Final state/evidence docs commit follows as docs-only descendant.
- Branch/worktree retirement after preservation checks: PR #37 was already reported `MERGED`/closed by GitHub (merge commit observed `9e6b41d8`); remote and local `fix/sci-r1-unified-playback-authority` deleted; `/home/cristian/michi-mobile-sci-r3` removed. `/home/cristian/michi-mobile-artfix3-atlas` and local `integration/artfix3-atlas-k57-aero03` removed; `/tmp/opencode/artfix3-atlas/base-artfix3` removed after verifying all 154 ARTFIX3 paths present in `master` (147 identical, 7 documented reconciliations) and backing up its staged patch (`/tmp/opencode/artfix3-atlas/base-artfix3-staged-20261216.patch`, SHA-256 `9ebba30f6ed4a762cf8a2a83a6e1cfdffcb5b8ddc8e86a2e6bbae9eb4f049b4c`). Historical detached worktrees `master-16f2d63b-build` (`16f2d63b`) and `master-docs` (`043a5178`), backup tags, and other historical branches were not touched.
- No force-push, history rewrite, release or APK publication was performed.

### Local validation (gradle-run lifecycle)

- Workflow `d288d31d2d5267caccf226370696a616` (broad scope, exit 0, `failed_tasks=[]`, elapsed 1899.713 s), before the CI-discovered fix:
  - `:core:testDebugUnitTest` 1181 tests, 0 failures, 0 skipped; `:data:testDebugUnitTest` 1117 / 0 failures (Room migrations `Migration3To4Test`, `Migration10To11Test`, `Migration11To12Test` executed); `:player:testDebugUnitTest` 1403 / 0 failures, 11 skipped; `:michi-link-client:testDebugUnitTest` 371 / 0 failures, 2 skipped; `:aircat-transfer:testDebugUnitTest` 421 / 0 failures; `:app:testNormalDebugUnitTest` 5012 / 0 failures, 10 skipped; `:app:testFdroidDebugUnitTest` 5012 / 0 failures, 10 skipped.
  - `:app:lintNormalDebug` exit 0 (152 warnings, 33 info, 0 errors), `:app:assembleNormalDebug` and `:app:assembleFdroidDebug` PASS, `:app:compileFdroidDebugAndroidTestKotlin` PASS.
- Additional local checks: `tools/atlas` Python `test_maip_review.py test_release_preflight.py` 24/24 PASS; `tools/tests/test_sci_r3_*.py` 83/83 PASS; `scripts/verify_michi_opencode_skills.sh --check` exit 0; `tools/check_settings_architecture.py` PASS; `git diff --check` clean on convergence commits.
- Regression audit: no files deleted (`git diff --diff-filter=D` empty vs `425a2207`/`9e6b41d8`), test annotation occurrences increased from 8865 (`9e6b41d8`) to 9888 (`HEAD`); the three modified tests strengthen/align fixtures and assertions (no test removed or skipped to force green).

### CI run 1 and repair

- Run `49788896957` on `718164459f58e558844ed8a5580d50cdd95a4a71`: jobs A/B/C/D/E/F/H success; Job G failed 3 tests in `ArtistMosaicGridTest` (`allLibrariesReactsToPersistedArtworkWithoutNavigation`, `artworkRevisionReloadsTheMosaicWithoutLeavingTheScreen`, `allLibrariesShowsPhotoWhenEveryLibraryConfirmsSameMbid`). Root cause: `ArtistMosaicGrid` read live Compose state inside a `LaunchedEffect` keyed on a value captured earlier, causing duplicate artwork reads (2 → 4). Fixed in `315afa5e` by capturing consensus/revision/signal values for keys and effects; no test weakened.
- Local post-fix validation via `gradle-run` workflow `261165e4ba645463848eb094d201589c`: `ArtistMosaicGridTest` 16/16 PASS; `ArtistMosaicGridTest + ArtistPresentationInvalidationTest + ArtistScopedMosaicObservationTest` 18/18 PASS on API31 emulator; targeted artist/mosaic JVM tests PASS; `:app:lintNormalDebug`, Normal/F-Droid debug build and F-Droid androidTest compile PASS.

### CI run 2 (exact code HEAD)

- Run `49795803724` on `315afa5e06d1bc9e2512ed938958c07a12b3769d`: first attempt Job B failed on Maven Central HTTP 429 resolving `org.bouncycastle:bcpkix-jdk18on:1.77` (infrastructure), while Job G passed; `gh run rerun --failed` reran Job B. Final result: **SUCCESS 9/9** (Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid, Instrumented API36, UI7 Release Gate, Quality Gate).
- Job G artifact: `AeroMotionComposeTest` 16/16; remaining connected suite 290 tests, 0 failures, 0 errors, 46 skipped (opt-in/live-provider and opt-in capture tests). Job H classified `RELEASE_CERTIFIED_GO` for the technical release build (release signing/distribution still pending).
- The final docs-only state/evidence commit is a descendant of `315afa5e`; its own CI run is checked in the delivery report. `master` local and `origin/master` coincide at each published step.

## 2026-12-16 — MPX-01 MiniPlayer Aero Signature + Aero Pulse

### Scope and implementation
- Baseline `f248242dbba647b6a5c5a10ec56514d4f4e25f3a` (`master == origin/master`, clean); direct development on `master` per MASTER ONLY. No new branches/worktrees/PRs; no release/APK publication; no Drive/Docs changes.
- Navigation/contacts: `MiniPlayer` opening identity stabilized by mount/host opening scope, independent from transport target/epoch/playing/track; UI9 guards preserved; `MichiNavHost` extracts lifecycle-aware production chrome (`MichiMiniPlayerChrome`) as sibling of the NavHost, keeps single real opening callback/`singleTop` lease, removes root playback-state collection, and mounts chrome only for non-immersive routes.
- Feedback/authority: typed `UI9OperationalState` priority model and correlated local command outcome in `PlaybackSessionManager` (`CONFIRMED` with buffering independent of new-command authorization, lagging snapshot reconciliation without re-execution/late haptic, `ACCEPTED`/`REJECTED` explicit, duplicate entries compared by `entryId`, superseded/epoch invalidation); haptic `UI9RemoteOutcomeFeedback` remains separate from visual state; single-use exterior notice controller with 4 s timeout, lifecycle/focus/route/modal retirement and suppression on destinations owning a competing SnackbarHost.
- Aero Signature: normative 66 dp surface / 74 dp occupancy (no forced height), 48 dp art radius 8, 3 lines Inter 16/12/11 sp with 20/16/14 sp and 1 dp gaps, 28/24 dp transport glyphs in 48 dp targets, adaptive profiles/thresholds and height budget (`mpxMiniPlayerPlan`), fixed 8 dp bottom band; destination role via `MichiControlGlyph`/EndpointType without name heuristics; static 12→4% sRGB tint under content, contrast envelope and high-contrast solid fallback; direct single-layer title/art without Crossfade/AnimatedContent/shared elements.
- Aero Pulse: bottom band 8 dp, rail 2 dp with Q=max(P,17), marker 2.5×8 dp, exact fraction/sentinel/clamp/temporal identity validation, frozen stale handling, unknown rail without marker, RTL mirror and gradient direction, cached `drawWithCache` renderer painted after `drawContent()` inside card outline clip; passive read-only semantics (`ProgressBarRangeInfo`, stale/unknown descriptions, no `SetProgress`/slider/live region/ticker).
- Artwork/palette: `AlbumArtView` opt-in receipt reusing the same Coil/embedded request, branch owner gate, principal failure survives fallback changes, one `resolveVisibleBitmapSample` pass with opaque evidence; 32-entry per-chrome LRU of colour evidence only (no bitmaps/URIs/disk); serialized non-blocking sample gate; palette table fixtures for chromatic/achromatic/absent/unusable/high contrast.

### Local validation (gradle-run workflow `06a622490fd2b739520c76b2a0e95191`)
- `:app:testNormalDebugUnitTest`: 655 XML suites, 5068 tests, 0 failures, 0 errors, 10 skipped (includes new `MiniPlayerContentTest` 25, `PlaybackSessionManagerTest` 47, `MpxAeroPulseTest` 14, `UI9OperationalFeedbackTest` 7, `MpxNoticeDeliveryTest` 4, `MiniPlayerChromeHostTest` 8, `AlbumArtReceiptTest` 1).
- `:app:testFdroidDebugUnitTest`: 655 XML suites, 5068 tests, 0 failures, 0 errors, 10 skipped.
- `lint` PASS; `:app:assembleNormalDebug` + `:app:assembleFdroidDebug` PASS; `:app:compileNormalDebugAndroidTestKotlin`, `:app:assembleNormalDebugAndroidTest`, `:app:compileFdroidDebugAndroidTestKotlin` PASS; playback/navigation/components/motion focused regressions PASS.
- API31 emulator (`SciR3Api31`, Android 12): `SmokeNavigationTest` + `AeroPlayerTransitionComposeTest` 3/3 PASS through `connectedNormalDebugAndroidTest`.
- G8a host harness: 100 temporal samples consumed, 0 recompositions in card/pulse/root during ticks, final fraction correct, discrete track/pause control positive. G8b comparison runtime, H01–H12 physical, live remote/Stream/handoff and visual captures remain pending as recorded in `MASTER_BUNKER_TECHNICAL_DEBT.md` (`MPX01-G8B-PERF`, `MPX01-H01..H12-PHYSICAL`, `MPX01-REMOTE-LIVE`, `MPX01-VISUAL-CAPTURE`).
- Local debug APKs: `app/build/outputs/apk/normal/debug/app-normal-debug.apk` sha256 `9ff1b80fd1f3c3dcf6a18bfb3216d9398f7b986f7c80aedd6fa94a7f2880c815`; `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk` sha256 `dfbd7540d51d747f2625bc79449802fbea1dda6f377e6fb4c1afbce08cbb9965`. No release artifact produced.
- Exact-HEAD CI for the MPX-01 candidate commit is verified after push and reported in the delivery report; this slice is code/CI/emulator evidence, not physical H certification or distribution approval.

## 2026-12-16 — MPX-01 R2 (terminal convergence)

### Scope and implementation
- Commit de código `6b600b240c23fc7f0255256a0fbce564422f38f3` sobre `d978ebb3` (master), baseline de comparación `f248242dbba647b6a5c5a10ec56514d4f4e25f3a`; sin ramas/worktrees/PRs ni artefactos release públicos. No se modificó Drive.
- R01/R05: `MiniPlayerStableModel` publica `transportTarget`, `transportRevision`, `emptyNotice`, capacidades por acción y estado operacional en un único estado inmutable; callbacks de chrome capturan el modelo presentado (nunca leen el target vivo al pulsar); revisión A→B→A; habilitación real por ruta (Next deshabilitado en Stream receiver), `AUTHORITY_UNAVAILABLE` neutro ante captura incoherente.
- R03: autoridades temporales `LOCAL_PHONE`, `STREAM_RECEIVER`, `REMOTE_HOST`; Stream usa reloj/ocurrencia del teléfono sin exigir cola remota; host remoto exige cola alineada/itemIds únicos no vacíos o `UI9QueueRevision` alineada; captura `PlaybackSessionManager.ui9CapturePlaybackPresentation` lee dos veces owner/epoch/estado local/pending/queueIntent y marca `coherent=false` (temporal inválido y target nulo) si no converge.
- R04: `UI9LocalTransportOutcome.trackKey`, validación por epoch/endpoint/trackKey/occurrence/queueIntent, retirada de outcomes obsoletos al cambiar pista/ocurrencia/queueIntent/operaciones/revocación/reconciliación, `ui9RemoteVisualEventKey` unificado y `MpxTransientNoticeController.reconcile(activeKey)` con validación owner/endpoint/eventKey y retiro inmediato al confirmarse/sustituirse/prioridad; sin cola nueva.
- R02: `mpxArtworkKeys` separa songId/occurrence de recursos; principal normalizado sin revisión versionada; paleta LRU 32 solo versionada sin bitmaps; `AlbumArtView` recibe resourceKey por rama/gate y reemite receipt sin nueva petición Coil; `MpxArtworkPaletteState` conserva evidencia entre pistas del mismo recurso, invalida al cambiar recurso/superficie/fallo y respeta alto contraste; `MpxMiniArtwork` reutiliza gate.
- Renderer/geometría: `MichiMiniPlayerChrome` mide los textos reales visibles (título/artista/destino) con `TextMeasurer` para el presupuesto de altura; resto de geometría Aero Signature/Pulse sin cambios de contrato.

### Local validation (gradle-run workflow `345f60cc779b9ad716ec5fbf0c895b88`)
- `:app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest` (broad, `exit_status=0`, `failed_tasks=[]`, elapsed 1993.004 s): Normal 656 suites/5105 tests/0 failures/0 errors/10 skipped; F-Droid 656/5105/0/0/10. Incluye nuevos/actualizados `UI9OperationalFeedbackTest`, `UI9TransportAuthorityTest`, `PlaybackSessionManagerTest`, `MpxNoticeDeliveryTest`, `MiniPlayerChromeHostTest`, `MichiNavHostMpxProductionTest`, `MiniPlayerContentTest`, `MpxAeroPulseTest`, `UI9AdaptiveTouchLayoutTest`, `AlbumArtReceiptTest`.
- `:player:testDebugUnitTest :app:assembleFdroidDebug :app:compileFdroidDebugAndroidTestKotlin lint` (broad, `exit_status=0`, `failed_tasks=[]`, elapsed 141.238 s): player 157 suites/1403 tests/0 failures/0 errors/11 skipped; lint PASS (Analyze/Report Normal+F-Droid); F-Droid debug APK y androidTest compile PASS.
- `:app:assembleNormalDebug :app:assembleNormalDebugAndroidTest` (elapsed 11.762 s, exit 0): APK normalDebug `97a535d8815d46c88d8bc7eb0d5487b72f5c20e6f9383b914005f998142d840a`; APK F-Droid `dbb097251009fd349045d733491a4dd0dc9799c348ea42a684f954cec4a0fba9`; androidTest normal `5d13cc51fa22aed6259faca8c3b75439ee97d2d3692a991e71514be953c3fd26`. Sin variante release.
- `python3 tools/check_settings_architecture.py` PASS; `git diff --check` limpio; `scripts/verify_michi_opencode_skills.sh --check` exit 0 (RECEIPT_FORMAT_PASS, no es GO).

### G8a productivo y G8b comparativo (emulador API31)
- G8a (`MichiNavHostMpxProductionTest`, Robolectric con MichiNavHost+chrome+dock de producción, PlaybackSessionManager real y Coil real con listener): 100 ticks entregados 1:1, probes host/dock/chrome/card/artwork/pulse sin incremento, Coil requests/decodes/samples sin incremento, 0 llamadas a clientes de conexión, controles positivos Play/Pause y cambio de pista/portada; 4 pruebas de la clase PASS (incluye 20 ciclos y restauración).
- G8b (emulador `SciR3Api31`, API31 Android 12 x86_64, 1080x1920, densidad 2.625/420dpi, fontScale 1.0, 60 Hz, headless con `-gpu swiftshader_indirect`, animaciones del sistema desactivadas): APK baseline `f248242d` (normalDebug `4b203475de13f9481a774578526fae341917b2900d8a74b444c6193cbf59a1c0`, árbol extraído con `git archive`, sin crear ramas/worktrees) vs candidato `6b600b24` (`97a535d8…`). Misma escena W360dp MiniPlayerContent de producción sobre obsidiana, mismas portadas locales, `VisualPreferences(reducedMotion=true)`, 3 series por escenario de 10 s warm-up + 60 s reproducción (240 ticks) + 20 aperturas/cierres + 30 cambios de artwork con 30 portadas distintas, `Window.OnFrameMetricsAvailableListener` (`TOTAL_DURATION`) y PSS de proceso al final de cada escenario. Informes: `build/verification/mpx-r2-g8b/candidate-absolute.tsv` (sha256 `35faa9d0ecda9b3dca05850e990f2427bb2a3369145efc3d1c14c5cc5527f1e2`) y `build/verification/mpx-r2-g8b-baseline/baseline-absolute.tsv` (`3ca919465166a50f03872489e3601b9fd70e98fc77d6de817d77cb1dfac16944`).
  - `playback_60s` (frames 212/212): mediana baseline→candidato p50 10.61→5.33 ms (ruido 9.18, umbral max(ruido,10%) 9.18; Δ -5.28), p95 16.77→16.75 ms (umbral 1.68), jankRate 0.4858→0.4104 (umbral 0.0849), PSS 183249→181308 KiB (umbral 18325).
  - `nav_20_cycles` (frames baseline 40/candidato 59–60; se compara tasa, no conteo): p50 7.04→6.38 ms (umbral 10.86), p95 16.77→16.75 (1.68), jankRate 0.4250→0.3898 (0.2250), PSS 179984→183616 KiB (Δ +3632 ≤ umbral 17998).
  - `artwork_30_changes` (frames 29–30/candidato 60–61): p50 16.72→14.97 ms (umbral 1.67), p95 16.76→16.75 (1.68), jankRate 0.5333→0.5000 (0.0690), PSS 183887→182112 KiB (umbral 18389).
  - Ninguna métrica candidata empeora más allá del umbral de revisión de §12.2.1; G8a+G8b quedan acreditados en emulador comparable, no como rendimiento físico.

### Visual, host productivo y ciclos (emulador, APK candidato)
- Matriz de estados/perfiles: `build/verification/mpx-r2-visual/` (21 PNG + `manifest.tsv` sha256 `2ee200fec6e4200783db69391113a32c8f3bd4c499d63ad1c0bb15f64668e1b7`) desde `MpxVisualMatrixCaptureTest` (3 tests PASS): W328/W280/W240, fontScale 2 (H≈163.81 dp), alto contraste (23 colores vs 112 normal), perfiles Discreto/Equilibrado/Cristalino, textura off, portada oscura/clara/ausente, progreso 0/43/50/100/desconocido, playing/paused/buffering/no confirmado/rechazado, transición misma portada principal, RTL 0 y destino remoto simulado fixture; en todas las escenas 3 targets táctiles ≥126 px (48 dp × 2.625) y textos dentro de la superficie.
- Host productivo: `build/verification/mpx-r2-host/` (24 PNG + `host-manifest.tsv` sha256 `b1a370b306b0e055c2bcdcb0a579461c6d14469d844b02cb203a02b73282e90b`) desde `MpxProductionHostCaptureTest` con MainActivity+NavHost+chrome+dock reales y MP3 local embebido con portada APIC: escenas Inicio/Biblioteca W328×66 dp (984×198 px a densidad 3.0), alto contraste, Discreto/Cristalino, microtexturas off, reduced motion, compacto (291 dp de superficie a densidad 3.46) y fontScale 2.0 (328×163 dp); 20 ciclos reales apertura/cierre de Now Playing con bounds estables (`host_cycle_01/20_*`).
- Ciclos/emulador: `build/verification/mpx-r2-cycles/` (4 PNG + `manifest.tsv` sha256 `3972dec1acd2e67c86cdb11e4116329db0bf54f9bb71e65dbef3629b23a1def1` + video `cycles-20-emulator.mp4`, 8.53 s, sha256 `a503eb5aa17d8e15e9676d062e0e5d2454d65dc29173da805c7e15da4bf5830e`) desde `MpxCycleVisualEvidenceTest`: 20 aperturas/cierres, una sola superficie visible, sin capa fantasma y bounds estables 861×197 px.
- Instrumentación focal emulador API31: `MpxVisualMatrixCaptureTest` 3/3, `MpxProductionHostCaptureTest` 2/2 (opt-in `mpxHostCapture`), `MpxCycleVisualEvidenceTest` 1/1, `SmokeNavigationTest` 1/1, `AeroPlayerTransitionComposeTest` 2/2 = 9/9 PASS. `MpxG8bCandidateBenchmarkTest` y `MpxG8bBaselineBenchmarkTest` corrieron en modo opt-in (`mpxG8b=1`) para G8b; los tests de captura/benchmark quedan opt-in para no alargar CI.

### Residual
- H01–H12 físico/TalkBack, rendimiento físico H12 y remote/live contra Micro/Music Server/receptor Stream real siguen bloqueados por ausencia de hardware/red/pairing autorizados y permanecen en `MASTER_BUNKER_TECHNICAL_DEBT.md` (`MPX01-H01..H12-PHYSICAL`, `MPX01-REMOTE-LIVE`, `MPX01-G8B-PERF`). No se declara cierre físico ni `RELEASE_GO`. CI del SHA exacto de este commit/docs se verifica tras push y se reporta en la entrega.

## 2026-12-16 — Sprint terminal ARTFIX3 + Atlas R2 (activación y convergencia)

### Alcance y cambios
- Base `master` `00da47e019696a94f836e7055b0c6a45edc5b652` (`origin/master` coincidente, árbol limpio al arranque); ejecución directa en `master` conforme MASTER BUNKER. Sin ramas/worktrees/PRs, sin releases ni APKs públicos, sin Drive.
- Artist Enrichment 7/7: `ArtistBatchDownloadRelease`, `ArtistVariantConfirmationRelease`, `ArtistIndividualConfirmationRelease`, `ArtistContextProfileRelease`, `ArtistContextMembershipRelease`, `ArtistContextAssociationRelease` y `ArtistContextDeleteRelease` pasan a `certified = true` en producción. Se conservan guardas de consentimiento, scope, lease, propósito, CAS, readback, cancelación/revocación y los tests negativos mediante parámetros `release=false`/`certified=false`; no se añadió bypass.
- Integración Room real Android: `ArtistRoomInterbaseIntegrationTest` abre dos bases Room file-backed (`MichiDatabase` + `ArtistEnrichmentCacheDatabase`), usa el lease/store/mutators productivos con los defaults reales y verifica G04 (resolveIdentity/refresh, reopen, rechazo stale/duplicado), G05 (BIND_PENDING), G06 (RESOLVE_VIEW + REPLACE preservando identidades/vecinos), G07 (borrado contextual preservando filas musicales) y rechazo de propósito cruzado/escritura directa. 5/5 PASS en emulador API31.
- D08: retirada de `ArtistBulkPreviewHost.kt` y `ArtistBulkPermissionPanel.kt` sin consumidores; se conservaron contratos NO_IO/tests; el centro es la entrada única y añade consulta histórica local idempotente y no accionable de recibos Room (`queryHistorical`), preservando originales y mostrando filas sin propietario/ilegibles sin acciones. El host añade `WindowInsets.safeDrawing` para no quedar bajo barras/teclado.
- Atlas K04: `AtlasArtistProjection` conserva claves exactas de álbum/pista del género sin inferir MBID; `resolveAtlasArtistRoute` resuelve únicamente destino local exacto verificado (estándar/ficha o ticket de pertenencia exacta) con rechazo de homónimos, propietarios ajenos, agregados ambiguos, evidencia no lista y épocas obsoletas; cableado en `AlbumsScreen` → `GenreLibraryPanel` → `MichiAtlasGenreScreen`, con cache acotada por estado, row guard UI9 y retorno sin nuevo NavHost. Tests puros y Compose del host real; sin red ni mutaciones al abrir/navegar.
- K02/K03/K05/K06: manifiesto candidato `tools/atlas/candidates/k32_batch1_manifest.json` + `K32_CANDIDATE_BATCH.md` (12 claves candidatas únicas/no semilla de la auditoría histórica MI26; 1 expediente Ska preparado pendiente de revisión/derechos/firma y 11 incompletos sin acceso verificado a fuentes; 19 semillas intactas). Preflight ejecutado en modo `--help` con lista exacta de insumos T4 faltantes; autoridad editorial producción sigue null y sin `AtlasGeneratedReleaseConfig`. Kitty verificado por contrato/gateway inerte con 10 tests; no se añadió runtime/modelo. Presupuesto lógico Atlas confirmado 24 MiB tarjetas + 6 MiB conocimiento + 2 MiB corpus con pruebas de admisión/evicción/cancelación.

### Evidencia local (gradle-run workflow `1d9d7af92e57afe630ce67a2dee28ac2`)
- `:core:testDebugUnitTest`, `:data:testDebugUnitTest`, `:player:testDebugUnitTest`, `:michi-link-client:testDebugUnitTest`, `:aircat-transfer:testDebugUnitTest`, `:app:testNormalDebugUnitTest`, `:app:testFdroidDebugUnitTest`, `:app:compileNormalDebugAndroidTestKotlin`, `:app:compileFdroidDebugAndroidTestKotlin`, `:app:assembleNormalDebugAndroidTest`: exit 0, `failed_tasks=[]`, elapsed 1864.867 s, log `0028.log`: `:core:testDebugUnitTest` 132 suites/1181 PASS; `:data:testDebugUnitTest` 172/1117 PASS; `:player:testDebugUnitTest` 157/1403 (1392 PASS, 11 skipped); `:michi-link-client:testDebugUnitTest` 57/371 (369 PASS, 2 skipped); `:aircat-transfer:testDebugUnitTest` 35/421 PASS; `:app:testNormalDebugUnitTest` 656/5111 (5101 PASS, 10 skipped); `:app:testFdroidDebugUnitTest` 656/5111 (5101 PASS, 10 skipped); compilaciones AndroidTest normal/fDroid y `assembleNormalDebugAndroidTest` PASS; 0 FAIL/ERROR en todos los módulos`.
- `:app:testNormalDebugUnitTest` focalizado: `ArtistBatchDownloadControlsTest`, `ArtistPostDownloadCoverageTest`, `ArtistIndividualCandidateReviewTest`, `ArtistIndividualCommitIsolationTest`, `ArtistVariantConfirmationTest`, `ArtistContext*CommitTest`, `ArtistBulk*` NO_IO, `MichiAtlasGenrePolicyTest` (54), `MichiAtlasEditorialCatalogTest`, `MichiAtlasKittyGatewayTest` (10), `MichiAtlasCacheAdmissionTest` — PASS sin fallos.
- Android emulador API31 (`SciR3Api31`): `ArtistRoomInterbaseIntegrationTest` 5/5 PASS; `MichiAtlasNavigationComposeTest` 27/27 + `GenreLibraryPanelComposeTest` 15/15 PASS (1 skip opcional de captura); lote focal API31 adicional 50/50 PASS (0 skipped; log 0030): `MichiAtlasEvidenceTransactionRuntimeTest`, `ArtistMosaicGridTest`, `ArtistEnrichmentPanelTest`, `ArtistEditorialHeroLayoutTest`, `GenreDetailHeaderCropComposeTest`, `GenreDetailHeaderComposeTest`, `ArtistContextDestinationSelectorTest`.
- Python `tools/atlas`: `PYTHONPATH=. python3 -m unittest -v test_maip_review.py test_release_preflight.py` → 25/25 OK (incluye validador del manifiesto K32 y encode estructural del expediente Ska contra registro sintético, no MARG auténtico).
- `python3 tools/check_settings_architecture.py` PASS; `git diff --check` limpio.
- Rendimiento interno (sin hardware físico): proyección Atlas 10k pistas sintéticas = 6 proyecciones en 6 ms; búsqueda lineal 1k/10k/50k = 18/37/140 ms; `LibraryLargeScrollPerformanceTest` 1200 pistas sin reescaneo/recomposición masiva. `ATLAS-PERF`/`ARTFIX3-PERF` M0–M6 con audio activo/PSS/jank/TalkBack permanecen bloqueados por hardware físico.

### Bloqueos externos y residual
- `ARTFIX3-LIVE-PROVIDER`: sin tráfico real autorizado/credenciales/revisión de licencias/bytes reales; los tests opt-in permanecen skipped (no se declaran cubiertos).
- `ATLAS-T4-INPUTS`: faltan MARG auténtico del HEAD, pin SHA independiente, CSV auditado vigente, pins SPKI públicos y expediente/firma MAIP revisado; autoridad inactiva.
- `ATLAS-SEEDS / Ska`: revisión editorial/derechos y aprobación humana pendientes; 19 semillas sin cambios; candidatos K32 no empaquetados.
- `ATLAS-KITTY / KA-01–07`: sin runtime/adaptador/modelo autorizado, licencia o mediciones; gateway inerte.
- `ATLAS-T3/T5`, `ATLAS-PERF`, `ARTFIX3-VISUAL`, `K57-AERO03`, protocolo físico H01–H11: sin teléfono/DAC/red/pairing autorizados en esta sesión; solo emulador API31. No se declara `PHYSICAL_CERTIFIED`, `RELEASE_GO`, `EDITORIAL_READY` ni `KITTY_READY`.
- CI del SHA final: `pendiente de verificación tras el push de este cambio; se reporta en la entrega terminal (no se usan resultados de otro SHA)`.

## 2026-12-17 — MPX-01 R3 (terminal convergence)

### Alcance, base y commits
- Base real de inicio: `0ab71abb28a593c0876a1d101cabe8b5e171a86e` (`master == origin/master`, árbol limpio). Trabajo directo en `master`; sin ramas/worktrees/PRs, sin force-push, sin reescritura de historia, sin release/APK público y sin Drive. Artefactos históricos R2 `build/verification/mpx-r2-*` preservados.
- Commits propios: `1f51f05e24b1a474c5e632c1d5b63837aade5df5` (`fix(mpx01): close R3 authority, capture and chrome freshness gaps`, 23 archivos), `c21b88c03ad7c543a3b82128d5a8b8319bb81515` (`test(mpx01): capture R3 track-change return evidence in cycle test`) y `12b10779325be0f10c4d354cd5aaea714414a920` (`test(mpx01): verify modal touch-scope notice retirement in production host`). El maestro original `MICHI_MOBILE_MPX01_MINIPLAYER_AERO_SIGNATURE_MASTER_SPRINT.md` no se encontró localmente y no se accedió a Drive; no se cotejó la matriz original de 176 casos (0/176 acreditados como cotejados; no se declara 164/164).
- C01: `MichiMiniPlayerChrome.kt` captura sincrónicamente el owner vigente en la frontera de activación y asocia la muestra temporal a `activationGeneration`; las acciones/avisos se gobiernan por lifecycle `RESUMED`, foco/lease y revisión publicada vigente, la captura se retira en STOP y los collectors no se duplican en transiciones. `MiniPlayer.kt` conserva la caché cromática acotada sin convertirla en permiso; `MpxRecompositionProbe.kt` publica el probe de modelo estable. Pruebas nuevas/actualizadas en `MiniPlayerChromeHostTest` (22/22): primer estado interactivo y muestra fresca al volver con B pausada, ausencia de pista no resucita A, nueva ocurrencia misma pista, host desconectado honesto, A→B→A antes de recomposición, cambio de cola con mismo track/índice y 20 ciclos con cambios de canción; `MichiNavHostMpxProductionTest#productionHostImmersiveReturnFirstCompositionShowsFreshPausedTrack` verifica la primera composición productiva, target y muestra temporal fresca y una sola ejecución de comando.
- C02: `UI9TransportAuthority.kt`, `PlaybackCapture.kt`, `ActivePlaybackPresentation.kt`, `PlaybackSessionManager.kt` y `NowPlayingScreen.kt` derivan target/capacidades/autorización por ruta (`LOCAL_PHONE`, `STREAM_RECEIVER`, `REMOTE_HOST`) exigiendo la evidencia de ocurrencia/file evidence que exige cada operación; Stream mantiene Next deshabilitado justificadamente; el dispatcher revalida acción+target+queue/occurrence inmediatamente antes de ejecutar. Pruebas: `UI9TransportAuthorityTest` 13/13, `UI9OperationalFeedbackTest` 16/16, `PlaybackSessionManagerTest` 54/54 y `MiniPlayerContentTest` 35/35 cubren occurrence nulo/blanco, file evidence distinta, duplicados/posiciones, cola vacía/índice inválido, selección/buffering/error/handoff, repeat/shuffle/CUE, Stream toggle/Next, host remoto sin occurrenceId local, contadores de ejecución real 0/1 y recuperación sin tick temporal.
- C03: `PlaybackCapture.kt` resuelve la evidencia remota compartida exigiendo igualdad ordenada entre revisión y `queueItemIds` cuando ambas describen la cola vigente, y compara file evidence sin aceptar fuentes contradictorias; `ActivePlaybackPresentation.kt`/`MiniPlayer.kt` ligan el target remoto a occurrence/revisión/generación/queue owner y `UI9TransportAuthority.kt`/`PlaybackSessionManager.kt` revalidan al despachar; `AeroPulseProgress.kt` no crea un primer sample stale ni revive tras revocación (stale solo congela última muestra válida de la misma identidad). Pruebas: `UI9OperationalFeedbackTest#remoteRevisionAndItemVectorMustAgreeInExactOrder`, `remoteFileEvidenceMismatchDegradesOccurrenceInsteadOfBorrowingIdentity`, `remoteTargetIsInvalidatedByOccurrenceRevisionGenerationAndFileEvidence`, `localOccurrenceEvidenceIsRequiredForTargetCapabilitiesAndClock`, `streamReceiverToggleRequiresOccurrenceAndNeverAuthorizesNext`, `queueChangeWithSameTrackAndIndexInvalidatesTargetBinding`, `remoteHostTargetBindsOccurrenceRevisionGenerationAndFileEvidence`, `abaReturnsWithFreshGenerationAndRejectsFirstOwner`, `missingOrBlankOccurrenceDisablesTransportsUntilEvidenceReturns`, `staleNeedsAPriorValidSampleOfTheSameIdentity`; `MpxAeroPulseTest` 17/17.
- C04–C06: `MichiNavHost.kt` retira el aviso transitorio al cerrar el touch-scope/modal (`LaunchedEffect(mpxTouchScope?.isOpen)` y ocultación con `isOpen != false`); `MichiNavHostMpxProductionTest#laterConfirmationDismissesTransientNoticeImmediatelyInProductionHost` mide bounds de aviso antes/durante/después (sin reflow, ancho ≤surface, aviso sobre chrome, retirada inmediata al confirmar) y `modalTouchScopeClosureRetiresTransientNoticeInProductionHost` verifica retirada al abrir un modal hijo y no reaparición tras cerrarlo; `MpxNoticeDeliveryTest` 8/8; artwork cubierto con `productionHostSamePrincipalReusesReceiptAcrossMetadataFallbackAndOccurrence`, `productionHostHighContrastReusesAvailableReceiptWithoutNewImageWork`, `AlbumArtReceiptTest` 3/3 y `MiniPlayerContentTest` (misma portada/fallback/high contrast/ABA); `MpxAeroPulseTest` 17/17 conserva renderer/geometría/semántica y el diseño Aero sin reinterpretación.
- C07–C08: capturas y video del candidato exacto en emuladores API31/API36; G8a productivo reejecutado y G8b comparado contra R2 `6b600b24` y baseline `f248242d` con los TSV guardados (ver abajo). No se sustituyó la estética, no se añadió ticker/polling, no se reescribió Now Playing y no se modificó Link/trust/DAC/Room/playlists.

### Validación local (gradle-run workflow `62e0071bddf2ff2bb42817aad18e5741`)
- Logs focales `0001`–`0012` (tests MPX modificados y compilaciones), `0013` normal, `0014` módulos + F-Droid, `0015` lint + assemble F-Droid, `0016`–`0017` androidTest normal: todos `exit_status=0`, `failed_tasks=[]` (verificado también el último estado del workflow: log `0015.log`, elapsed 194.443 s). Logs `0018`–`0026` son iteraciones de depuración de la nueva prueba modal (fallos propios únicamente en esa prueba mientras se ajustaba el seam de test; sin cambio de producción); log `0027` `:app:testNormalDebugUnitTest --tests "org.michimusic.mobile.navigation.MichiNavHostMpxProductionTest"` 8/8 PASS, `exit_status=0`, `failed_tasks=[]`.
- Suite integral (commit de código `1f51f05e`, antes de añadir el test modal) — `:core:testDebugUnitTest` 132 suites / 1181 tests / 0 fail / 0 err / 0 skip; `:data:testDebugUnitTest` 172 / 1117 / 0 / 0 / 0; `:player:testDebugUnitTest` 158 / 1407 / 0 / 0 / 4 skip; `:michi-link-client:testDebugUnitTest` 57 / 371 / 0 / 0 / 2 skip; `:aircat-transfer:testDebugUnitTest` 35 / 421 / 0 / 0 / 0; `:app:testNormalDebugUnitTest` 656 suites / 5135 tests / 0 fail / 0 err / 10 skip; `:app:testFdroidDebugUnitTest` 656 / 5135 / 0 / 0 / 10 skip. No se cuentan skips como PASS. El árbol final añade solo el test modal (8/8 focal PASS); la suite completa del SHA final se revalida en CI.
- Clases MPX relevantes en Normal (JUnit XML): `MiniPlayerChromeHostTest` 22/22, `MichiNavHostMpxProductionTest` 8/8 (7 en la suite integral + test modal añadido después, 8/8 focal), `MpxNoticeDeliveryTest` 8/8, `PlaybackSessionManagerTest` 54/54, `UI9OperationalFeedbackTest` 16/16, `UI9TransportAuthorityTest` 13/13, `AlbumArtReceiptTest` 3/3, `MiniPlayerContentTest` 35/35, `MpxAeroPulseTest` 17/17; 0 fail/0 err/0 skip en todas.
- `lint :app:assembleFdroidDebug` PASS (`exit_status=0`, elapsed 194.443 s; Analyze/Report Normal+F-Droid). `:app:assembleNormalDebug`, `:app:assembleNormalDebugAndroidTest`, `:app:compileNormalDebugAndroidTestKotlin` y `:app:compileFdroidDebugAndroidTestKotlin` PASS en la misma workflow (logs `0012`, `0016`, `0017`). `python3 tools/check_settings_architecture.py` PASS (`175 root lines, 8 domain panels`, `GENRES/PLAYLISTS ARCHITECTURE PASS`); `git diff --check` limpio antes de commits/docs.
- APK debug locales (sin release ni APK público): normal `app/build/outputs/apk/normal/debug/app-normal-debug.apk` 270,240,950 bytes sha256 `69c4d5e431c29104ccc314a07c0d1c75afa84ee493a6e5624f920fc2c0475914`; F-Droid `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk` 270,257,346 bytes sha256 `a6459745f7a73e685081e0c7cf82e8b515435fa4a832faed7ad509f4a25ba6cf`; androidTest normal `app/build/outputs/apk/androidTest/normal/debug/app-normal-debug-androidTest.apk` 6,015,880 bytes sha256 `e9b0d9f1ff94996a66dbf6310042d33296f57d100c58a85ea6a7ac497ac3c28c`. El APK normal instalado en `emulator-5554` y el test APK coincidían con esos hashes.

### Emuladores e instrumentación
- API31 (`emulator-5554`, `sdk_gphone64_x86_64`, Android 12, 1080x1920, 420 dpi/2.625, fontScale 1.0, 60 Hz, GPU `emulation/ranchu`, animaciones del sistema desactivadas): `MpxVisualMatrixCaptureTest` 3/3 PASS; `MpxProductionHostCaptureTest` 2/2 PASS con `-e mpxHostCapture 1` + dos reejecuciones de `productionHostConfiguredViewportCapture` (density 554/fontScale 1 y density 480/fontScale 2) 1/1 cada una; `MpxCycleVisualEvidenceTest` 2/2 PASS; `SmokeNavigationTest` 1/1 PASS; `AeroPlayerTransitionComposeTest` 2/2 PASS = 10 tests distintos PASS. `MpxG8bCandidateBenchmarkTest` 1/1 PASS con `-e mpxG8b 1` (229.348 s).
- API36 (`emulator-5556`, `emu64xa`, Android 16/API36, 1080x2400, density 420): paquete candidato y test reinstalados; `SmokeNavigationTest`, `AeroPlayerTransitionComposeTest`, `MpxVisualMatrixCaptureTest` y `MpxCycleVisualEvidenceTest` 8/8 PASS (`OK (8 tests)`, 23.442 s). No sustituye la suite completa de Job G del CI.
- Emulador API31 sin teléfono físico conectado: `adb devices -l` solo lista `emulator-5554` y `emulator-5556`; H01–H12 y TalkBack físico no se ejecutaron ni se declaran PASS.

### Evidencia visual R3 (generada sobre el candidato)
- `build/verification/mpx-r3-visual/`: 21 PNG + `manifest.tsv` sha256 `2ee200fec6e4200783db69391113a32c8f3bd4c499d63ad1c0bb15f64668e1b7` (mismo contenido de manifiesto que R2, regenerado sobre R3): W328/W280/W240, fontScale 2 (H 163.81 dp), alto contraste, Discreto/Equilibrado/Cristalino, textura off, reduced motion, portada oscura/clara/ausente, misma portada nueva pista, progreso 0/43/50/100/unknown, playing/paused/buffering/no confirmado/rechazado, RTL y remoto simulado; todas las escenas con 3 targets ≥126 px y textos dentro de superficie.
- `build/verification/mpx-r3-host/`: 26 PNG + `host-manifest.tsv` sha256 `a722553c1152d6b692583dc3e5fe790bb44f625b6ebc77415a054f69494893f3` (11 escenarios): host productivo real MainActivity+NavHost+chrome+dock con MP3 fixture/APIC: Inicio/Biblioteca W328×66 dp (984×198 px a densidad 3.0), alto contraste, Discreto/Cristalino, microtexturas off, reduced motion, viewport configurado W360 font1.0, W311×66.43 dp (1008×230 px, densidad 3.46), W360-font2 328×163 dp (984×489 px), 20 ciclos reales apertura/cierre con bounds estables.
- `build/verification/mpx-r3-cycles/`: `manifest.tsv` sha256 `3972dec1acd2e67c86cdb11e4116329db0bf54f9bb71e65dbef3629b23a1def1` (4 PNG ciclos, 20 ciclos una sola superficie, bounds 861×197 px), `return-b-manifest.tsv` sha256 `1692ad23606cc4cb90828f9f390c82c79ff733886c68a53e2226894460b6413d` con secuencia `return-a-closed.png`, `return-a-open.png`, `return-b-closed.png` (A cerrado con bar 861×197, NowPlaying abierto con 0 barras/1 nodo/1 arte, B cerrado con bar 861×197, título `Aero Return B`, sin `Aero Cycle` fantasma), y video `cycles-20-emulator.mp4` 9.55 s sha256 `ebaff6b800d26b5dd875c0da4a59472a79621fd1bb5a4ecaf6c3a66cff4850ed`.
- Inspección visual real (archivos abiertos): R3 `normal_w328_playing`, `high_contrast_w328`, `fontscale2_w328`, `rtl_zero_w328`, `narrow_w240`, `compact_w280`, `unconfirmed_next_w328`, `artwork_absent_w328`, `progress_50_w328`, `cycle-20-closed`, `return-a-closed`, `return-a-open`, `return-b-closed`, host `host_w360_font1.0`, `host_w328_home_playing`, `host_w328_high_contrast`, `host_w311_font1.0`, `host_w360_font2.0`, `host_w360_font2.0_full`; R2 abiertos `normal_w328_playing`, `host_w328_playing`, `host_w360_font2.0`, `cycle-20-open` y frames de video R2/R3. Sin glifos cortados, solapamiento de metadata, cuarta fila, portada flotante visible ni fantasma en las escenas abiertas; no se afirma inspección manual de cada PNG no abierto (los asserts automáticos cubren bounds/targets/textos en todas las escenas generadas).

### G8a/G8b R3 (emulador API31 comparable)
- G8a (`MichiNavHostMpxProductionTest`, 8/8 PASS): el test productivo existente de 100 ticks consumidos 1:1 mantiene delta 0 en probes host/dock/chrome/card/artwork/pulse, 0 requests/decodes/samples Coil, 0 llamadas a clientes de conexión, controles positivos Play/Pause y cambio de pista/portada; se añadieron casos C01/C05 de primer retorno, receipt y high contrast y el caso C04 de retirada de aviso al abrir modal.
- G8b: mismo harness `MpxG8bCandidateBenchmarkTest`, emulador API31 `sdk_gphone64_x86_64` 1080x1920, 420 dpi/2.625, fontScale 1.0, 60 Hz, GPU `emulation/ranchu`, `composeBom=2025.05.00`, `media3=1.9.0`, 3 series por escenario con 10 s warm-up + 60 s playback (240 ticks), 20 ciclos nav y 30 cambios de artwork (50 artworkSuccesses/0 errors, sampleProbeTotal=50), `FrameMetrics.TOTAL_DURATION` y PSS. Baseline histórico R2 `6b600b24` TSV sha256 `35faa9d0…` y `f248242d` TSV sha256 `3ca91946…` reutilizados sin reconstruir APK (R2 APK no estaba local; APK f248 disponible en `/tmp/opencode/mpx-baseline-f248/...` con sha256 `4b203475…` no reejecutado). R3 `candidate-absolute.tsv` sha256 `2a3f0fc5dc020f97cd7aba178a59dd24a555df55f78191ee4762ea6df9994f6e`:
  - `playback_60s` R3 frames 212/212/212; series p50 4.29/4.11/4.11 ms, p95 16.73/16.73/16.73, jank 0.1840/0.1085/0.1132, PSS 176702/176519/178518 KiB → mediana R3 p50 4.11 (4.11–4.29), p95 16.73 (16.73–16.73), jank 0.1132 (0.1085–0.1840), PSS 176702 (176519–178518). R2 mediana p50 5.33, p95 16.75, jank 0.4104, PSS 181308; umbral max(rango R2, 10%) p50 11.55, p95 1.675, jank 0.1604, PSS 18130.8 → R3 sin regresión. Frente a f248 medianas 10.61/16.77/0.4858/183249 también dentro de umbral (p50 4.11, p95 16.73, jank 0.1132, PSS 176702).
  - `nav_20_cycles` R3 frames 59/60/59; series p50 5.55/4.91/4.56 ms, p95 16.73/16.74/16.73, jank 0.2203/0.1833/0.1695, PSS 180762/182051/178898 KiB → mediana R3 p50 4.91 (4.56–5.55), p95 16.73 (16.73–16.74), jank 0.1833 (0.1695–0.2203), PSS 180762 (178898–182051). R2 mediana p50 6.38, p95 16.75, jank 0.3898, PSS 183616; umbral 0.638 / 1.675 / 0.1274 / 18361.6 → R3 sin regresión. Frente a f248 (7.04/16.77/0.4250/179984): PSS +778 KiB ≤ umbral 17998.4 y resto sin regresión.
  - `artwork_30_changes` R3 frames 58/59/60; series p50 5.51/5.43/5.60 ms, p95 16.73/16.73/16.74, jank 0.1897/0.2712/0.2667, PSS 180716/177567/181982 KiB → mediana R3 p50 5.51 (5.43–5.60), p95 16.73 (16.73–16.74), jank 0.2667 (0.1897–0.2712), PSS 180716 (177567–181982). R2 mediana p50 14.97, p95 16.75, jank 0.5000, PSS 182112; umbral 10.9 / 1.675 / 0.2413 / 18211.2 → R3 sin regresión. Frente a f248 (16.72/16.76/0.5333/183887) también sin regresión.
- Conclusión C08: G8a+G8b PASS en emulador comparable; no acredita fluidez física ni sustituye H12 en teléfono real. Cifras SwiftShader/emulador no se extrapolan a dispositivo físico.

### Bloqueos reales y veredicto (provisional hasta CI exacto)
- Físico H01–H12: sin teléfono físico conectado (solo emuladores API31/API36), sin DAC, TalkBack físico ni baseline físico => `BLOCKED_HARDWARE` para H01–H05, H08–H12; H06/H07 además `BLOCKED_EXTERNAL_CONTRACT` por ausencia de Micro/Music Server/Stream reales con pairing autorizado. La validación física de 16 KB page queda sin verificar.
- Remoto live: `MPX01-REMOTE-LIVE` sigue `BLOCKED_EXTERNAL_CONTRACT`; C02/C03 se acreditan con fixtures/pruebas deterministas, no con red real.
- Matriz original: maestro `MICHI_MOBILE_MPX01_MINIPLAYER_AERO_SIGNATURE_MASTER_SPRINT.md` no disponible localmente y Drive no consultado (sin credenciales); `MATRIZ ORIGINAL: NOT_RUN/BLOCKED` con denominador 164+12 intacto, sin atribuir PASS a casos no leídos. Los bloques C01–C08 y H de la orden R3 son los cubiertos aquí.
- Veredicto de código provisional: `MPX01_CODE_PASS_PHYSICAL_PENDING` si CI exacto del SHA final queda 9/9 en verde (incluido Job G API36 y Quality Gate); si CI falla o se exige cotejo de la matriz original para el veredicto, `MPX01_CODE_INCOMPLETE`. Nunca `MPX01_COMPLETE` sin H01–H12 físicos y aceptación física. CI y SHA final exactos se verifican tras el push y se reportan en la entrega terminal (no se usan resultados de un SHA ancestro).

## 2026-12-18 — ARTFIX3 + Atlas R3 (cierre funcional total)

### Orden, base y commits
- Orden ejecutada: `/home/cristian/Descargas/MICHI_MOBILE_ARTFIX3_ATLAS_CIERRE_TOTAL_R3.md`. Base `e340656fc50ddcd025e8783b9a441044030f9f7a` (`master`); ejecución directa en `master`, sin ramas/worktrees/PRs/force-push/releases/APK público. Se preservaron las entradas históricas MPX-01 R3/R2.
- Commits funcionales: `8cc8ba18` `fix(atlas): require exact occurrence coverage for artist navigation`; `a9881194` `test(artist): fix interbase reopen fixture and cover G02/G03 on Room`; `81051644` `fix(artist): redact live HTTP diagnostics and sensitive URLs`; `600286e9` `fix(artist): paginate local historical receipts by exact owner`; `c51a7f18` `perf(atlas): index exact artist route resolution`; `539de9c2` `test(artist): close interbase, contextual host and history UI cases`; `c18d3635` `docs(atlas): complete K32 candidate dossiers and structural validation`; `2c395261` `test(atlas): verify Kitty inert default and cooperative timeout fallback`. El commit de documentación Bunker es descendiente directo de estos.
- A01: `AtlasArtistOccurrence` retiene `trackIdentity`, `albumId`, `literalCredit`; la proyección marca `ambiguous` ante crédito/clave inválidos, duplicados contradictorios o exceso de 2048 ocurrencias; `resolveAtlasArtistRoute` valida cobertura exacta del conjunto solicitado, owner/scope/epoch, MBID canónico único o ausencia común, entrada de presentación única y ausencia de fallback por álbum; la UI muestra “Identidad por revisar” cuando no hay ruta segura.
- P01: `resolveAtlasArtistRoute` construye índices inmutables `exactRows`, `rowsByTrackCredit` y `ownerRowsByCredit` por llamada. `MichiAtlasGenrePolicyTest#atlasArtistRouteUsesBoundedIndexAtOneHundredThousandRows` (100.000 filas, 2.048 ocurrencias objetivo) midió 102/92/67 ms en 3 muestras (umbral 3000 ms); proyección de 10.000 pistas: 1 ms.
- E01/E02/E04/E05: `ArtistRoomInterbaseIntegrationTest` recrea store/refresh/tickets tras `close(); open()`, añade G02 variantes positiva/conflicto, G03 individual y G01 file-backed con cliente HTTP determinista (perfil + artwork, SHA-256, atribución/licencia, Room + filesystem, reopen READY): 9/9 PASS API31. `ArtistContextManagementPanelHostTest` 4/4 JVM (panel real + Room): G04 confirmación de identidad/perfil desde candidato explícito, G05 binding pendiente, G06 resolución histórica sin rebinding, G07 borrado preservando filas musicales; `ArtistContextManagementPanel` acepta gateway inyectable con default de producción sin cambios. `ArtistBatchCenterHostTest` 1/1 API31: `queryHistoricalPage` keyset (20/página, máximo 50), dos páginas estables, fila corrupta visible, solo lectura y cero mutaciones; tag `artist_batch_legacy_unreadable_<id>`.
- E03 redacción: `ArtistHttpDiagnostic` acepta solo vocabulario fijo (proveedor/operación/estado/content-type/bytes/bucket) y nunca URL/query/body; `ArtistEnrichmentNetworkTest` 7/7 por sabor prueba marcador secreto ausente. Fixture live artwork siembra identidad Room real antes de persistir (causa raíz del antiguo `CACHE_ERROR`).
- A03: 12 expedientes K32 estructuralmente completos en `tools/atlas/candidates/` (`k30_ska_next.json` + `k32_{blues,disco,dub,flamenco,funk,house,jazz,merengue,reggaeton,samba,soul}_next.json`) con manifiesto y `K32_CANDIDATE_BATCH.md` actualizados; fuentes institucionales citadas (UNESCO, Smithsonian, Carnegie Hall, Canadian Encyclopedia, City of Chicago, JIS, EREA/OpenEdition, Oxford Bibliographies, USP, MIREX). Todos permanecen `CANDIDATE_DOSSIER_PREPARED_REVIEW_PENDING`; ninguno se publica ni importa y las 19 semillas no cambian.
- A04: `MichiAtlasKittyGatewayTest` 12/12 PASS; nuevos casos: ranker por defecto inerte sin runtime (sin sugerencia) y ranker no cooperativo con timeout cooperativo devuelve fallback sin sugerencia inválida (<5 s). Gateway sin adaptador/modelo/pin/licencia productivo.

### Validación local (workflow `gradle-run` `8b5d29cfeb97d89d03fcd64e8fd0477d`)
- Log `0023` (broad, `exit_status=0`, `failed_tasks=[]`, elapsed 1690.702 s): `:core:testDebugUnitTest` 132 XML/1181 tests/0 skip/0 fail; `:data:testDebugUnitTest` 172/1117/0/0; `:player:testDebugUnitTest` 158/1407/4 skip/0 fail; `:michi-link-client:testDebugUnitTest` 57/371/2 skip/0 fail; `:aircat-transfer:testDebugUnitTest` 35/421/0/0; `:app:testNormalDebugUnitTest` 657/5151/10 skip/0 fail/0 error; `:app:testFdroidDebugUnitTest` 657/5151/10 skip/0 fail/0 error; `:app:compileNormalDebugAndroidTestKotlin`, `:app:compileFdroidDebugAndroidTestKotlin` y `:app:assembleNormalDebugAndroidTest` PASS. Los skips son opt-in/live/captura; no se cuentan como PASS.
- Logs focales: `0021` `ArtistContextManagementPanelHostTest` 4/4; `0022` `MichiAtlasGenrePolicyTest` 61/61 y `MichiAtlasKittyGatewayTest` 12/12; `0010` `ArtistBatchCenterHostTest` 1/1 API31; `0011` `ArtistRoomInterbaseIntegrationTest` 9/9 API31; `0015` `ArtistEnrichmentLiveProviderTest` 2/2 live; `0017` `ArtistArtworkLiveE2ETest#federationDownloadsTwoCropsPersistsAndNeverCrossesArtists` 1/1 live.
- Log `0024` (exit 0): `lint`, `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, `:app:assemblePlaystoreDebug` PASS (0 errores de lint; warnings existentes). Log `0025`: `buildSrc test` exit 0.
- Log `0026` (API31 `SciR3Api31`, exit 0): 65 tests, 64 PASS, 1 skip opcional (`GenreLibraryPanelComposeTest.captureMosaicoAndEditorialEvidence`), 0 FAIL: `ArtistBatchCenterHostTest` 1, `ArtistRoomInterbaseIntegrationTest` 9, `GenreLibraryPanelComposeTest` 15 (1 skip), `MichiAtlasNavigationComposeTest` 27, `MichiAtlasEvidenceTransactionRuntimeTest` 13.
- Python `tools/atlas`: `PYTHONPATH=. python3 -m unittest -v test_maip_review.py test_release_preflight.py` → 25/25 OK. `python3 tools/check_settings_architecture.py` PASS. `bash scripts/verify_michi_opencode_skills.sh --check` exit 0; `build/verification/michi-audio/skills-used.tsv` incluye filas R3 con sesión `ses_da7c11aa5ffeV6em1QCxGrphO7` y workflow `8b5d29cfeb97d89d03fcd64e8fd0477d`. `git diff --check` limpio.

### Evidencia live opt-in (API31, `-e michiLiveProviders true`)
- `ArtistEnrichmentLiveProviderTest` 2/2 PASS: búsqueda explícita y perfil confirmado para Midnight Oil (MBID `05072650-4b05-4e8b-83d0-dba2576e306a`, Q48284) y A Flock Of Seagulls (MBID `aaa436da-b331-4e58-a0fd-3d64d090c120`, Q300409); biografía no vacía y retrato clasificado SUCCESS con licencia/atribución; MusicBrainz devolvió 503 transitorio y se reintentó hasta 200. Salida de proveedor redactada mediante `ArtistHttpDiagnostic` (sin query, cuerpo ni URL completa; `Content-Length` bucketizado por duración).
- `ArtistArtworkLiveE2ETest#federationDownloadsTwoCropsPersistsAndNeverCrossesArtists` 1/1 PASS: MusicBrainz/Wikidata/Commons reales; `ARTIST_THUMB` asset `sha256:2d1c6464ba646f65d754f3a9234663f788aef2f73585060bbe5be412106b12c1` (1.085.529 bytes, 1335x1000) y `ARTIST_HERO` asset `sha256:75f5e502861482e67f827569229eabe8394b3affa4d4e3187ab68851c9beef65` (480.729 bytes, 1920x1280), ambos CC BY-SA 2.0, persistidos en Room/file-backed y recargados READY tras nueva identidad; el segundo artista no comparte asset. No se versionaron bytes de terceros ni respuestas completas.
- No ejecutado aún: negativo legítimo real (`NO_P18`/`NO_ALLOWED_LICENSE`), reparación live de bytes/mtime y cadena completa G03→G01→ficha/centro. `ARTFIX3_LIVE_GO` no se declara.

### Bloqueos reales y veredictos
- `ARTFIX3_SOFTWARE_GO`: verificado en software/API31/JVM para G01–G07 sin P0/P1 conocido; condicionado a CI exacta del SHA final.
- `ARTFIX3_LIVE_GO`: no acreditado (positivo parcial live; faltan negativo legítimo, reparación live y cadena completa host).
- `ATLAS_SOFTWARE_GO`: A01/A02 y núcleo sin autoridad/Kitty verificados por suites JVM/API31; residual AVD U01–U15/A02-15/16/17 (force-stop de fixture, audio activo, TalkBack físico) no ejecutado.
- `ATLAS_EDITORIAL_GO`: no acreditado; 12 expedientes `CANDIDATE_DOSSIER_PREPARED_REVIEW_PENDING`, 19 semillas publicadas, elegibles desconocidas hasta MARG auténtico; faltan MARG export, SHA independiente, CSV auditado vigente+SHA, pins SPKI y expediente/firma MAIP.
- `ATLAS_KITTY_GO`: no acreditado; gateway inerte, sin runtime/modelo/pin/licencia autorizados.
- `DEVICE_GO`: no acreditado; sin teléfono físico/DAC/TalkBack físico (`adb devices` solo emulador API31); `BLOCKED_HARDWARE`. API36 local no ejecutado; CI Job G completo queda para el SHA final.
- `COMBINED_MASTER_GO`: condicionado a CI 9/9 del SHA final tras push y verificación de que los commits propios están en `origin/master`; no usar resultados de un SHA ancestro.

## 2026-12-19 — Dossier SCI-R3 R1.24 (PH-01–PH-12 / ST-R00–R06)

### Base, rama y commit
- Orden: `/home/cristian/Descargas/MICHI_MOBILE_DOSSIER_REGRESIONES_FISICAS_SCI_R3.md` §17; base `c01d1e9fde6b68f653c165c668fc0aea89728592`; commit de código en `master`: `78b7539fccbc8bc7dc15ed1491e328972491d48e`. Dossier entregado sin modificar; 165 IDs y denominadores históricos preservados; sin ramas/PRs/worktrees/force-push/releases/APK público.
- Cambios de código: `SignalTruthSurfaceReader` compartido; `SignalTruthRuntimeEvidenceGate` conserva metadata de fuente propia y limpia lo ajeno; `NowPlayingScreen`/`SignalTruthMobileSheet` usan el mismo lector, ocurrencia y reloj monotónico con polling `RESUMED`; `SignalTruthDspStageProjection` con IDs por etapa, `SignalTruthGraphProjector` con ReplayGain/PEQ causales, Crossfeed, SRC, Cuantización, rama USBFS Exclusive y RTP validado por recibo de emisor; `SignalTruthHeadphoneControls` reutiliza `HeadphoneProfileStore`; `AudioRouteEvidence` añade etiquetas BLE; `UI9NowPlayingAdaptiveLayout` fija cabecera fuera del scroll; inspector compacto con cierre X de 48 dp, riel medido y animación por frame clock gated. Pruebas nuevas/ampliadas en `SignalTruthSurfaceReaderTest`, `SignalTruthDspStageProjectionTest`, `SignalTruthPipelineIntegrationTest`, `SignalTruthGraphProjectorTest`, `SignalTruthFourAxisProjectorTest`, `SignalTruthChainPresentationTest`, `SignalTruthPopupTest`, `UI9NowPlayingAdaptiveLayoutTest`, `AudioRouteEvidenceTest` y `SignalTruthRuntimeEvidenceGateTest`.

### Validación local (gradle-run)
- Workflow `8b5d29cfeb97d89d03fcd64e8fd0477d`: log `0038`/`0041` API31 focal 14/14 PASS (0 skipped, 0 failed; `SignalTruthR26VisualMatrixTest` 2, `SignalTruthVisualPanelComposeTest` 1, `SignalTruthUiTrailComposeTest` 2, `SignalTruthVisualAccessibilityTest` 1, `AeroSignalRouteStripGeometryTest` 2, `AeroSignalStripMetadataLayoutTest` 3, `AeroPlayerTransitionComposeTest` 2, `SmokeNavigationTest` 1); log `0039` broad exit 0: core 132 XML/1183 tests/0 fail, data 172/1117/0, player 158/1407/4 skip, michi-link-client 57/371/2 skip, aircat-transfer 35/421/0, app Normal 659/5168/10 skip/0 fail/0 error, app F-Droid 660/5171/10 skip/0 fail/0 error, compile Normal/F-Droid androidTest, assembleNormalDebugAndroidTest, lint y assemble Normal/F-Droid/Playstore PASS; log `0040` focal post-guard JVM y log `0042` F-Droid focal + lint + builds PASS. Los skips son opt-in/live/captura y no se cuentan como PASS.
- Workflow `680a0654e63491d3aa423e1dcc806449` (estado final con polling y reloj ligados a `RESUMED`): log `0001` exit 0 (144.331 s): core `SignalTruthRuntimeEvidenceGateTest` 37/37; app Normal 204 pruebas/0 fallos y app F-Droid 204/0 (187 `SignalTruth*` incluyendo `SignalTruthPipelineIntegrationTest` 3/3 + `AudioRouteEvidenceTest` 11 + `UI9NowPlayingAdaptiveLayoutTest` 6); `lintNormalDebug`, `assembleNormalDebug`, `assembleFdroidDebug`, `assemblePlaystoreDebug`, `compileNormalDebugAndroidTestKotlin` y `compileFdroidDebugAndroidTestKotlin` PASS; log `0002` API31 14/14 PASS; log `0003` Now Playing/UI9 (NowPlayingNoVolume 2, NowPlayingSemantics 7, SettingsNowPlayingBackground 5, UI9NowPlayingMenuIdentity 2, UI9NowPlayingArtworkSlotCompose 1, UI9NowPlayingMetadataBlockCompose 3) PASS.
- APK debug actuales: Normal `app/build/outputs/apk/normal/debug/app-normal-debug.apk` 276.880.204 bytes sha256 `fb62db267f3f514702c533ce1c30437495db5b140ab2b0d07ef5ab29dfcf7f35`; F-Droid `app/build/outputs/apk/fdroid/debug/app-fdroid-debug.apk` 276.886.316 bytes sha256 `c6b81b90ba4de9a360cffce91516f941a52c659d65f20e980f442bba4ae89f1a`. `scripts/verify_mega_wave_16k_elf.sh` PASS 8/8 `.so` (arm64-v8a/x86_64, `PT_LOAD Align >= 0x4000`); `zipalign -c -P 16 -v 4` exit 0 (`Verification successful`) en ambos. Sin release ni APK firmado público.
- `build/verification/michi-audio/skills-used.tsv`: filas `sci-r3-dossier-*` añadidas con sesión `ses_da7c11aa5ffeV6em1QCxGrphO7` y workflow `680a0654e63491d3aa423e1dcc806449`; `bash scripts/verify_michi_opencode_skills.sh --check` y `git diff --check` ejecutados en la verificación final.

### Bloqueos y veredicto software
- `adb devices -l` sólo muestra `emulator-5554` API31; sin teléfono físico, DAC, receptor Stream real ni TalkBack físico. PH-01 prueba 16 KB en dispositivo, PH-02 gesto, PH-03/04 viewport físico, PH-05/07 propietario/TalkBack, PH-06/08/10 captura simultánea raw/safe, PH-09 Stream, PH-11 activación física y PH-12 E2E Media3→Now Playing→inspector quedan `BLOCKED_HARDWARE`/`BLOCKED_EXTERNAL`/`NOT_RUN`; API36 no se ejecutó localmente. No se acredita 95/100, 100% ni `RELEASE_GO`.
- Veredicto de software: PH-01–PH-11 con PASS_SOFTWARE en el ámbito host/API31 indicado y PH-12 parcial, condicionado a CI 9/9 del SHA final tras push; no sustituye aceptación física ni del propietario.

## 2026-12-19 — OC-10 / OC-10.1: hallazgos auditados, hardening y ST-VIS-RECOVERY

### Base, rama y commits
- Base al corte: `f832719456c550e2de6d846525023318461fb654`; trabajo directo en `master`, sin ramas/worktrees/PRs, sin force-push, releases ni APK público. Se conservaron todas las integraciones SCI-R3/ARTFIX3/Atlas/UI9 previas.
- La orden local `/home/cristian/Descargas/MICHI_MOBILE_MEGA_WAVE_OC10_CIERRE_CONSOLIDADO.md` fue ampliada con la adenda `§17 Adenda OC-10.1 — Hallazgos auditados incorporados al ciclo` (`OC10-AUD-01..11`); no se modificaron denominadores históricos. El documento local no incluía la sección `8.1 — ST-VIS-RECOVERY`; la recuperación visual se guió por el dossier §§9.9–9.12 y el diseño Aero existente.
- Commits de código/docs (sobre `origin/master` `7b0f9a5c`): `a3c89132` (token de ocurrencia en metadata Media3 y dedupe del gate), `5fac4134` (reloj fresco, cuatro ejes, PEQ 6..16, polling `RESUMED`, slider Crossfeed, BLE speaker), `7b0f9a5c` (backup/device-transfer, migración legacy de tokens al inicio, origen canónico SyncWorker, LinkCoverCache atómico/canonical), `598a056c` (asistente Sync por lease Home vigente + pruebas), `e16bdfbc` (recuperación visual Aero Neon Flow de Signal Truth), `ed1e40e5` (REST sin redirects y validación de endpoint SSE), `d59746fa` (test de resumen declarado), `3697b5bf` (test de orígenes de Play para recuperación tras USB detach), `ed32b343` (filas DSP locales nunca en rama Stream), `188119fd` (ADRs Native/Tier2/BT/USB12), `f1406e82` (lifecycle `RESUMED` de los sondeos restantes de editores/backend), `f65a30ae` (presupuesto de proyección Atlas separado de ambigüedad).

### Hallazgos OC10-AUD corregidos
- `OC10-AUD-01` P0: `PlaybackMediaMetadata` conserva `queueEntryId`; `UI9LocalQueueCommit`, `PlayerController` y `LibraryProvider.resolveForPlayback/revalidateForCommit/withEmbeddedArtwork` lo propagan; `UI9SongResolutionTest` cubre ida y vuelta y revalidación. Sin token, Signal Truth no enlazaba ocurrencia en reproducción normal.
- `OC10-AUD-02`: `backup_rules.xml`/`data_extraction_rules.xml` excluyen `michi_home_membership_secure.xml`, `michi-artwork-provider-keys.xml` y `michi_link_tokens.xml`; migración legacy movida a IO al inicio de `MichiApp`; `BackupExclusionContractTest` PASS.
- `OC10-AUD-03`: `SignalTruthSurfaceReader.evaluationNow(maxOf(tick, elapsedRealtime))` en cápsula e inspector evita evaluar recibos con reloj cacheado más viejo que su `observedAtElapsedMs`; `SignalTruthSurfaceReaderTest` PASS.
- `OC10-AUD-04`: `SyncWorker` exige igualdad de origen canónico `scheme://host:port`, sin bypass `localhost`/`127.0.0.1` ni downgrade HTTPS→HTTP; `SyncWorkerSecurityTest` PASS.
- `OC10-AUD-05`: `SignalTruthFourAxisProjector` reconoce `main:usbfs-transport` observado en boundary local y conserva fuente `DECLARED` sin `sourceFormat`; `SignalTruthFourAxisProjectorTest` PASS.
- `OC10-AUD-06`: `SignalTruthHeadphoneCoordinator`/readback alineados con `bandsCount in 6..16`; `expandedBankCanBeEnabledAndKeepsPresetOnObservedRoute` PASS.
- `OC10-AUD-07`: `SignalTruthSrcControls`/`SignalTruthPeqReadbackStatus` y los sondeos restantes de `UsbDacMixerControls`/`Wave2SignalTruthBackendSection`/`SignalTruthReplayGainControls`/`SignalTruthAudioModeControls` se ejecutan sólo en `RESUMED` y limpian evidencia al pausar; pruebas focales de compilación y comportamiento existentes PASS.
- `OC10-AUD-08` / MOB-02: slider Crossfeed con `enabled = enabled && !legacyBandsTruncated`, validación de autoridad/store en callbacks y persistencia al final del gesto; `SignalTruthCrossfeedControlsTest` 4/4 PASS.
- `OC10-AUD-09`: `TYPE_BLE_SPEAKER` etiquetado «Altavoz Bluetooth LE Audio», separado de auriculares BLE; `AudioRouteEvidenceTest` 11/11 PASS.
- `OC10-AUD-10`: `LinkCoverCache` valida allowlist `coverId`, canonicaliza y escribe atómicamente por temporal; `LinkCoverCacheTest` PASS.
- `OC10-AUD-11` parcial: REST deshabilita redirects y SSE valida endpoint local/HTTPS (`EventClientTest`); `base-config` cleartext se mantiene por contrato LAN con IPs privadas (Android no acepta CIDR) y el bearer HTTP LAN queda `BLOCKED_REVIEW` (`K16-08/K16-26`), documentado en `ADR`/Bunker.

### MOB y decisiones de alcance
- `MOB-01`/R4-IB-03: `SyncViewModel` resuelve el manifiesto por el lease Home vigente y revalida cliente/generación/origen antes de aceptar respuestas; fallo cerrado sin fallback legacy en endpoints Home; `SyncWizardTransportAuthorityTest` 4/4 PASS.
- `MOB-03`: eliminada duplicación `epoch != null` en `SignalTruthRuntimeEvidenceGate`; gate 37/37 y reader 5/5 PASS.
- `MOB-04`: `AtlasArtistProjection` separa `ambiguous` (contradicción de identidad) de `projectionLimitExceeded` (presupuesto de 2.048 ocurrencias/clave); el builder acota el mapa de duplicados y la UI muestra motivo honesto no navegable sin etiquetar como «Identidad por revisar»; pruebas nuevas de 2.048/2.049, clave sobredimensionada y contradicción conservada.
- `C06.6`: prueba negativa/positiva de orígenes explícitos de Play (UI/notificación/tecla cable-BT) frente a focus/controlador desconocido/handoff añadida a `Wave2FocusAndRouteNoAutoplayTest`; suites de recuperación USB conservadas; E05/DAC físico queda `BLOCKED_HARDWARE`.
- `EP07/ST-VIS-RECOVERY`: `SignalTruthMobileSheet` recupera cabecera fija con hairline Aero y resumen sólo de fuente declarada, cadena con nodos semánticos de 24 dp, riel geométrico cacheado por layout, Neon Flow multi-lóbulo (60 dp/s, patrón 132 dp, halo 6 dp, fase compartida y base continua), títulos configurables en cian sin subrayado/engranaje, expansión inline con `animateContentSize` respetando `reducedMotion` y raíl/nodos medidos; animación sólo con lifecycle `RESUMED`. El grafo además ignora filas DSP locales al proyectar destinos Stream/remoto (`ed32b343`).
- ADRs creadas: `docs/audio/ADR-NATIVE-FMT07-FMT08.md`, `ADR-TIER2-AUTHORITY.md`, `ADR-BT-CODEC-SCOPE.md`, `ADR-USB12-PLAYOUT-AUTHORITY.md`.

### Evidencia host y artefactos actuales (se completa con broad/visual/APK/CI)
- `build/verification/mega-wave-oc10/host/integration.log`: `verify_mega_wave_integration.py` exit 0, 84 `PASS`, 0 `FAIL`; `settings_arch.log`: PASS (175 líneas raíz, 8 paneles); `scripts_all_unittest.log`: 174 tests OK (exit 0); `atlas_tools.log`: 25 tests OK; `source_commit_host.log`: `MW2P_AD5545_SOURCE_COMMIT_HOST=4194/4194 PASS`, `MW2P_STREAM_SCHEDULER_HOST=1185/1185 PASS`, `MW2P_TINYUSB_RX_HOST=25/25 PASS`; `usbfs_native.log`: ring USBFS host linux/compat + ASan/UBSan (multi 68/68, host-paced 1008/1008, implicit 63/63, lifecycle 39/39, sealed-feedback 85/85, terminal 73/73, packet-ledger 45/45, handle-slot 1284/1284; JNI host compile `NOT_RUN_NO_JDK_HEADERS`) exit 0; `aiff_jvm.log`: `kotlinc: orden no encontrada` exit 127 (`BLOCKED_EXTERNAL`).
- `scripts/verify_michi_opencode_skills.sh --check`: `RECEIPT_FORMAT_PASS` (nueve skills Chris Banes); `git diff --check` limpio.
- `gradle-run` workflow `4771ad2a57a0ea7fe6caca19fb481f31` log broad `0016`: core 132 XML/1183 tests/0 fail, data 172/1117/0, player 158/1409/0 (4 skip), michi-link-client 58/373/0 (2 skip), aircat-transfer 35/421/0, app Normal 663/5187/0 (10 skip), app F-Droid 663/5187/0 (10 skip); 14.877 ejecuciones, 0 fail/error, 26 skip opt-in/live/captura; lintNormalDebug y builds/AndroidTest Normal/F-Droid/Playstore PASS. Los skips no se cuentan como PASS.
- Focales post-delta `gradle-run` logs `0018` (Normal) y `0019` (F-Droid): `MichiAtlasGenrePolicyTest` 63/63, `SignalTruthReplayGainControlsTest` 1/1 y `SignalTruthCrossfeedControlsTest` 4/4 por sabor (68/68, 0 FAIL/SKIP); `verify_wave2_junit_gate.py` exit 0 con 68 `PASS` y 0 problemas (`focal_junit_gate_normal.json`, `focal_junit_gate_fdroid.json`); compilación/lint/APKs log `0020` exit 0, `failed_tasks=[]`.
- Matriz visual C04.5/EP07 en API31 (`emulator-5554`, APK Normal final): 15/15 celdas (320/330/360/393/480 dp × fontScale 1.0/1.5/2.0), 30/30 PNG no vacíos en `build/verification/mega-wave-oc10/signal-truth-visual/screenshots/` con logs `signal_truth_*`; `manifest.tsv` (30 filas, sha256 `83177fbf471b00204ba725d9d92d67e32bcea5d36741ab3e802662996ebaeb70`) y hojas de contacto `contact_empty.png`/`contact_system_font.png` (sha256 `e15454e4905ecc129b70a28e66d972b08c43d401909ceba848507e2d10b10c2c`). Lote focal API31 (`android/focal_api31.txt`): 12/12 PASS; antes del delta de cierre log `0014` 14/14 PASS. La revisión estética/TalkBack y la aceptación del propietario siguen `BLOCKED_REVIEW`.
- APK debug finales tras `f1406e82`/`f65a30ae`: Normal `270.421.358` bytes sha256 `58588bde501696859ef9ba8e6256ab3d60318ce2983226bedd32c1f59fc381ca`; F-Droid `270.437.758` bytes sha256 `d2023adcfc7a07e0b04b0dd7f700fb0c2d0aa0d7859b1975dc445d3dcc30d8e0`; Playstore `270.437.742` bytes sha256 `0ca39fe3347c82888cd18f6b2f65d0af55fe4b4a041b0b187b2dbd94422e49fb`; androidTest Normal `6.015.880` bytes sha256 `229c90e152c6f472804e6b7ea543997846db086f27f0b28f816c5357643e310a`. `verify_mega_wave_16k_elf.sh` PASS 8/8 `.so` (arm64-v8a/x86_64, `PT_LOAD Align >= 0x4000`) y `zipalign -c -P 16 -v 4` `Verification successful` en Normal y F-Droid (`build/verification/mega-wave-oc10/apk/`); sin release ni APK público. `ledger.tsv` final actualizado con 260 filas y estados separados. CI exacta del SHA final: se informa en la entrega terminal tras push normal; no se reutiliza el resultado del run ancestro `50516899594` (que falló Job G por flake `performMeasureAndLayout called during measure layout`; en preflight API31 con APK previo al delta Atlas, `MichiAtlasNavigationComposeTest` 27/27 repitió PASS 6 veces).

## 2026-12-19 — OC-10.4 P0 parcial (ST-VIS-RECOVERY + convergencia MPX/UI9)

- Alcance implementado en `master` (base `60148d2f6dbb1009d9c5e7e4a58a74339d386123` + candidato local): inspector Signal Truth compacto Hi-Fi Aero (cabecera fija con modo compacto y X, sin hero/CTA duplicada, destino accionable único, cadena protagonista con riel medido, disclosures Ajustes/Detalles cerrados por defecto, efectos Android configurados como filas de texto fuera de la cadena); `ReplayGain` en paso/ganancia unitaria separado de transformación efectiva; `SignalTruthFlowModel` puro para máscara de actividad/evidencia, distancia acumulada por rama y fase compartida; `NowPlayingScreen` consume una captura coherente única del owner para metadata/capacidades/transporte/seek y representa unknown/stale honestamente (`—:—`, seeker indeterminado, sin cero/100% falsos); `ui9CapturePlaybackPresentation` adjunta `seekTarget` de la misma lectura.
- Evidencia focal: Normal 19 clases / 202 tests PASS (run `0013`); F-Droid 19 clases / 202 tests PASS (run `0014`); app Normal broad 665 clases / 5199 tests / 0 fail / 0 error / 10 skips opt-in (run `0015`, workflow `3e79175106982df40cba2fdab2dd2eba`, terminado). API31 `emulator-5554`: `SignalTruthR26VisualMatrixTest`/`SignalTruthVisualPanelComposeTest`/`SignalTruthVisualAccessibilityTest` 4/4 PASS; `MpxProductionHostCaptureTest` 3/3 PASS (incluye captura productiva real de Signal Truth desde MainActivity/NavHost/Media3/Now Playing y 20 ciclos); matriz 15/15 celdas/30 PNG nuevos en `build/verification/mega-wave-oc10/signal-truth/candidate_api31_60148d2f_work/matrix_v2/` (fixture etiquetado FIXTURE) y capturas productivas `signal_truth_production_{open,settings,details}.png` inspeccionadas (320dp/2x, 393dp/1x, 480dp/1x).
- Persistencia local: `build/verification/mega-wave-oc10/{STATE.md,commands.tsv,worklog.md,blockers.md,artifacts/oc104_p0/}` y `signal-truth/candidate_api31_60148d2f_work/REPORT.md`; APK Normal debug candidato `276.480.936` bytes sha256 `fc3fe14e9ce209bbffd2e794ccbef7a655453fd1ac7a6996106f6fb3c1f00865`.
- Límites: `ST_VISUAL_OWNER_ACCEPTANCE_PENDING`; V-C clip de movimiento/revocación y V-G rendimiento A/B/C `NOT_RUN`; TalkBack físico, DAC/Stream, 16 KiB físico, QA05/revisión/CI exacto pospush permanecen pendientes. No se declara `ST_VISUAL_GO`, `MPX_UI9_SOFTWARE_GO`, `RELEASE_GO` ni 100 % Mega Wave. `ledger.json` OC-10.4 sigue con filas pendientes hasta revalidar contra el commit exacto.

## 2026-12-19 — OC-10.4 + Aero R1.2 (`AG-AUD-01..13`): refinamiento de fidelidad y convergencia

### Base, alcance y no-rediseño
- Base `master`: `27965119fd69f33b13f1a859b87010cedc1936af` (árbol limpio, exclusividad de OpenCode confirmada antes de editar). Trabajo directo en `master` bajo modo Búnker; cero ramas/worktrees/PRs/force-push/releases ni APK público.
- Documentos ejecutivos: `MICHI_MOBILE_MEGA_WAVE_OC10_CIERRE_CONSOLIDADO.md` (`OC10_4_MPX_UI9_TERMINAL_MASTER`, sha256 `939faec8db18b32b2a0d25bf4ea5f56ea25f83f4be7843a3e3e681f850651d75`) y `MICHI_MOBILE_ANTIGRAVITY_AERO_DESIGN_FIDELITY_REFINEMENT.md` (`AG_AERO_FIDELITY_R1_NO_REDESIGN` + §15 `AG_R12_OC104_27965119_AUDIT_DELTA`).
- Lenguaje visual Aero preservado sin rediseño: MiniPlayer Aero Signature, Now Playing UI9, Home Atelier, Biblioteca, Playlists, Atlas, Ajustes, Dispositivos y dock intactos en identidad y composición.

### Correcciones funcionales y visuales (`AG-AUD-01..13`)
- **AG-AUD-01/02 (rutas y USB mixer):** en `SignalTruthGraphProjector.kt`, `main:route` pasa a `action = SignalStageAction.NONE` (click abre exclusivamente el selector de salidas) y se expone `settings:usb-mixer` (`SignalStageAction.USB_MIXER`) en `controls` sólo cuando `destination == LOCAL && routeObserved && canConfigureUsb`. En `SignalTruthMobileSheet.kt`, `destinationStageId` resuelve `main:route` → `main:usbfs-host` → fallback textual compacto único (`signal_truth_change_output`, ≥48 dp en ambas dimensiones) sin inventar control local para Stream/remoto.
- **AG-AUD-03 (evidencia ReplayGain):** `SignalTruthGraphProjector.kt` y `SignalTruthDspStageProjection.kt` discriminan primero evidencia: nunca etiquetan `CONFIGURED` ni ganancia no finita como «Paso PCM»/`1×`/`Bypass`; `peq` exige `facts.peq != null && requested.peq`, `crossfeed` exige `amount > 0.0` y `post-dsp` usa `transforms = false`.
- **AG-AUD-04 (flujo acreditado vs transformación):** `SignalStageUi` añade `flowAccredited` y `alertAnomaly` con `effectiveTransformation` por defecto `false`. `SignalTruthFlowModel.eligibleEdges` exige `playbackActive` + (`from.flowAccredited` o `main:source` declarado) + (`to.evidenceType == OBSERVED && to.flowAccredited`); `tone()` mapea `alertAnomaly → ALERT`, `UNKNOWN/CONFIGURED → NEUTRAL`, `DECLARED` lossy → `LOSSY`, `effectiveTransformation → DSP`, y paso → `PRESERVATION`; riel dibujado por `edgeTone(from, to)`. `SignalTruthEvidencePolicy.kt` corrige pluralización a «1 canal».
- **AG-AUD-05/06/07 (cabecera, lease de retorno y modo):** nuevo `SignalTruthReturnLease.kt` con `SignalTruthUiSnapshot` público (`expandedStageId`, `showSettings`, `showTechnicalDetails`, `scrollPosition`), `SignalTruthReturnLease.isCompatibleWith(...)` y `signalTruthHeaderSummary(...)` (sólo «A → B» para PCM compatibles acreditados; nunca mezcla códec con nombre de etapa ni pico post-DSP). `SignalTruthMobileSheet.kt` usa `currentMode` nullable (`Modo N/D` deshabilitado si falta manager, sin fallback a `DSP`), clave de `showModeControls` ligada a `(graph.ownerKey, outputAuthority.revision, modeAuthorityAvailable)`, cabecera responsive con `BoxWithConstraints` (`maxWidth < 340.dp || fontScale >= 1.35f`), restauración de disclosures/scroll vía `snapshotFlow`, y limpieza de warnings Kotlin.
- **AG-AUD-09/10/11 (convergencia MiniPlayer–UI9–Now Playing):** `PlaybackCapture.kt` añade `signalQueueEntryId` y exige `capture.coherent` antes de congelar `lastAccredited`. `PlaybackSessionManager.kt` deriva `signalQueueEntryId` atómicamente en `ui9CapturePlaybackPresentation` (`null` si incoherente). `MichiPlaybackControls.kt` propaga `gestureIdentity` en skip/play-pause/shuffle/repeat. `NowPlayingScreen.kt` envuelve collectors en `repeatOnLifecycle(STARTED)`, elimina lecturas separadas de `isStreamReceiver`/`queueEntries`, limpia `lastAccreditedTemporal` al cambiar identidad (A→B→A), atenúa etiquetas stale (`0x80FFFFFF`) con `stateDescription`, añade `DiscreteTransportRevision` (no-snapshot) + `mayInteract()`/`mayDispatchTransport()` y enlaza `SignalTruthReturnLease` con `AudioRouteDialog` y `EqualizerDialog`.
- **Tests ampliados/corregidos:** `SignalTruthGraphProjectorTest`, `SignalTruthFourAxisProjectorTest`, `SignalTruthFlowModelTest`, `SignalTruthGraphRenderEvidenceTest` (7 casos RG + crossfeed 0.0 + paridad FourAxis), `UI9TemporalReadingTest`, `SignalTruthPopupTest` (Stream/remoto, manager nulo, snapshot restore, 320dp/2.0x, `GradientProgressBar(maxValue=0f)`), `SignalTruthR26VisualMatrixTest` (assert MP3, ≥48 dp en ambas dimensiones, bounds 393dp/1.0x, `routeCalls` real, 30 PNG) y `MpxProductionHostCaptureTest` (toggle modo, retorno `AudioRouteDialog` vía `ui9_audio_route_done`, y `productionSignalTruthMotionEvidenceAndProfilePerf` opt-in `-e mpxMotionClip 1`).

### Validación local (`gradle-run` workflow `76c184e79f59c2950ba8430dc1dbdc20`)
- Focales previos: Normal 23 clases / 245 tests / 0 fail; F-Droid 23 clases / 245 tests / 0 fail.
- Suite amplia multimódulo (`0011`, exit 0, `failed_tasks=[]`, 1759.667 s): `:app:testNormalDebugUnitTest` 665 suites / 5207 tests / 0 fail / 0 err / 10 skip; `:app:testFdroidDebugUnitTest` 665 / 5207 / 0 / 0 / 10; `:player:testDebugUnitTest` 158 / 1409 / 0 / 0 / 4; `:core:test` (debug+release) 2×(132 / 1183 / 0 / 0 / 0); `:data:testDebugUnitTest` 172 / 1117 / 0 / 0 / 0; `:michi-link-client:test` (debug+release) 2×(58 / 373 / 0 / 0 / 2). **Total: 2040 suites, 16052 tests, 0 fail, 0 err, 28 skip opt-in/live.**
- Build & Lint (`0010`, exit 0): `:app:assembleNormalDebug :app:assembleFdroidDebug :app:lintNormalDebug` sin errores de lint. `tools/check_settings_architecture.py` PASS; `git diff --check` limpio.
- APKs debug finales (`build/verification/mega-wave-oc10/antigravity-design/final_apk_sha256.txt`): Normal `276.575.332` bytes sha256 `0639d176595702db08c574192e01bc932ead1d3a11107d856adb576540adb3f6`; F-Droid `276.577.968` bytes sha256 `7cf3078fd7957c52a20dca473ed34e5298ee6874f65329eb22b9ade62c2d2b38`; androidTest Normal `6.033.192` bytes sha256 `3b844f6ff4aede5ae6f9fb1dee6a392dcd6196d0911297a2f413d3dc79d8420a`. Ambos APKs debug pasan `verify_mega_wave_16k_elf.sh` (`MEGA_WAVE_16K_ELF=PASS`, 8/8 `.so`) y `zipalign -c -P 16 4`. Nota §15.4 sobre tamaño: primer build limpio 270.536.046 bytes (+114 KB vs 270.421.358); el incremento incremental a 276,5 MB responde a padding de sharding DEX en `mergeProjectDex`.

### Emulador API31, evidencia visual, V-C y G8b
- `MpxProductionHostCaptureTest` (`-e mpxHostCapture 1`): OK (3 tests), 28 archivos en `after/host/` (`modePanel=true; returnRestored=true`).
- `MpxVisualMatrixCaptureTest`: 21 PNG + `manifest.tsv` en `after/mpx_visual/`. `MpxCycleVisualEvidenceTest`: OK (2 tests), 9 archivos en `after/mpx_cycles/`.
- `SignalTruthR26VisualMatrixTest`: 15/15 celdas (320/330/360/393/480 dp × 1.0/1.5/2.0x; 330dp en `990x1920@480dpi`), 30/30 PNG en `after/matrix/`; pantalla restaurada (`1080x1920@420dpi`, `font_scale=1.0`).
- **V-C determinista (`-e mpxMotionClip 1`):** OK (1 test, 12.3 s), `cDiffMax=0`, `aDiffMax=2958` (`[2958, 2705, 2296, 1841, 1810, 2127, 2571, 2948, 2957, 2896, 2551]`), `rDiff=0`; bordes inferiores no acreditados y área de texto con 0 px cambiados; clip `clips/signal_truth_vc_neon_flow.mp4`.
- **V-C Choreographer real (60 Hz):** `screenrecord --time-limit 12` sobre `MainActivity` sin modificar → `clips/signal_truth_vc_real_choreographer.mp4` (7.053.642 bytes), 8 frames (`rail_changed_gt3` 3225–4353 px, `max_diff` 112–134). `dumpsys gfxinfo` bajo `screenrecord` en SwiftShader/ranchu: 425 frames, 100% janky, p50 69 ms, p95 117 ms (no extrapolable a dispositivo físico; no se declara fluidez 60 FPS física).
- **G8b (`MpxG8bCandidateBenchmarkTest`, 230.0 s, 3 series vs R3 `build/verification/mpx-r3-g8b/candidate-absolute.tsv`):** `playback_60s` p50 4.18 vs 4.11 ms, p95 **5.52** vs 16.73 ms (−67%), jank **2.36%** vs 11.32% (−8.96 pp), PSS 179.389 vs 176.702 KB (+1.5%); `nav_20_cycles` p50 **4.40** vs 4.91 ms (−10.4%), p95 **12.37** vs 16.73 ms (−26%), jank **3.39%** vs 18.33% (−14.9 pp), PSS 181.465 vs 180.762 KB (+0.39%); `artwork_30_changes` p50 **4.73** vs 5.51 ms (−14.2%), p95 16.73 vs 16.73 ms, jank **11.67%** vs 26.67% (−15.0 pp), PSS 183.618 vs 180.716 KB (+1.6%); `errors=0`, `sampleProbeTotal=50/100/150`.
- Inspección de píxeles completada sobre capturas productivas, matriz (320/330/393/480 dp), MiniPlayer y frames V-C. Artefactos detallados en `build/verification/mega-wave-oc10/antigravity-design/`.

### Límites y CI
- `ST_VISUAL_OWNER_ACCEPTANCE_PENDING`: aprobación estética/ergonómica del propietario y TalkBack físico siguen pendientes.
- `BLOCKED_PHYSICAL` / `BLOCKED_EXTERNAL`: sin teléfono físico (Xiaomi `26dfb91d` ausente), DAC USB, receptor Stream real, dispositivo 16 KiB real, provisión Tier2, QA05 humano 278/278, firma release ni `kotlinc` para script legado AIFF.
- CI exacta 9/9 del SHA final: pendiente de verificación tras push normal a `origin/master` (se adjunta en la entrega terminal y en `build/verification/mega-wave-oc10/ci.json`).

## 2026-12-19 — Aero Fidelity R1.5 (`AG_R13` / `AG_R14` / `AG_R15` `MWF-LIB-GHOST`)

### Base, alcance y preservación
- Base `master`: `da5e0285333366afd253cfe15ec59a528ad24de1` (CI `50562551286` 9/9 `success`). Trabajo exclusivo en `master` bajo modo Búnker; cero ramas/worktrees/PRs/force-push.
- Contratos ejecutados: `MICHI_MOBILE_ANTIGRAVITY_AERO_DESIGN_FIDELITY_REFINEMENT(1).md` (166.216 B, §§16–18), `MICHI_SIGNAL_TRUTH_AERO_MAQUETA.html` y `MICHI_SIGNAL_TRUTH_AERO_VISTA_PREVIA.png`.
- MiniPlayer Aero Signature, Now Playing UI9, Home Atelier, Biblioteca, Playlists, Atlas, Ajustes, Dispositivos y dock preservados sin rediseño.

### Cambios productivos y pruebas
- **§18 `AG_R15_HOME_GHOST_TRACK_FIXTURE_ISOLATION` (`MWF-LIB-GHOST`):** nuevo `MichiTestFixturePolicy.kt` (sesión en memoria vacía en producción; exclusión reversible de las 15 carpetas staging exactas de `androidTest`/`metadata-fixture`, sin clasificar por título/artista/duración/silencio/portada); `LocalMediaRepository.kt` aplica exclusión staging y `canonicalTrackAliasKey`/`deduplicateCatalogAliases` (owner+source+filepath/id); `HomeScreen.kt` filtra `LOCAL` sin `filepath` en fallback `De tu biblioteca`, añade `resolveHomeTrackQueueIndex` (exacto o `(id, source, sourceId)` único, `-1` si ausente/ambiguo) y `key` estable en `LazyRow`; `MpxProductionHostCaptureTest.kt` y `MetadataEditorLibraryReopenInstrumentedTest.kt` usan ledger persistente (`michi_test_fixture_ledger`) con limpieza crash-safe y opt-in/revoke explícito. Nuevos tests `MichiTestFixturePolicyTest` y `HomeLibraryGhostTrackIsolationTest`.
- **§§16–17 `AG_R13` / `AG_R14` Signal Truth Aero Hi-Fi:** nuevo `SignalTruthIcons.kt` (15 glifos vectoriales 24×24 outline + report/chevron); `SignalTruthGraphProjector.kt` añade `SignalStageIconKind`, icono por tipo Android y controles `settings:crossfeed`/`src`/`tpdf` en `LOCAL`; `SignalTruthFlowModel.kt` implementa perfil smoothstep A-R13 `(0,0)→(.14,.10)→(.30,1.0)→(.48,.55)→(.76,.10)→(1,0)` y tonos fieles a evidencia; `SignalTruthChainPresentation.kt` añade jerarquía de 3 niveles (`display()`, decimales localizados con coma, regex `canal(?:es)?` para `8 kHz · 1 canal · 16 bits`); `SignalTruthFourAxisPanel.kt` introduce `SignalTruthSpecCard` y `SignalTruthSpecPair` responsivos; `SignalTruthDspStagePanel.kt`, `SignalTruthDiagnosticsExportControls.kt` y `Wave2SignalTruthBackendSection.kt` adoptan tarjetas homogéneas Aero sin caja negra; `SignalTruthMobileSheet.kt` actualiza cabecera fija de 2 bandas + pill `[ DSP ▾ ]` con wrap, scroll recortado (`clipToBounds`), riel A-R13 continuo, ritmo vertical ajustado para mostrar 6 nodos + 2 disclosures colapsados en `open.png`, y `Ajustes de audio` agrupado con `Switch` reales.
- **Pruebas actualizadas:** `SignalTruthFlowModelTest`, `SignalTruthGraphProjectorTest`, `SignalTruthPopupTest`, `HomeRecentIntegrityTest`, y `SignalTruthR26VisualMatrixTest` ampliado a 3 vistas (`initial`, `settings`, `details` = 45 PNG) con aserción de diámetro de disco `D`.

### Validación local y emulador API31
- Suite amplia multimódulo (`gradle-run` `ab93a0e981af4a1f6cb2b5145c310993`, `0007.log`, exit 0, 1806.112 s, finalizado con `finish`): `:app:testNormalDebugUnitTest` 666/5211, `:app:testFdroidDebugUnitTest` 666/5211, `:player:testDebugUnitTest` 158/1409 (4 skip), `:core:test` 2×(132/1183), `:data:testDebugUnitTest` 173/1121, `:michi-link-client:test` 2×(58/373, 2 skip). **Total: 2043 suites, 16064 tests, 0 fail, 0 err, 28 skip opt-in/live.**
- `:app:lintNormalDebug` (`0005.log`, exit 0) sin nuevos warnings en archivos R1.5.
- Cero assets `silence`/`fixture` en APKs productivos (`normal` y `fdroid`). `verify_mega_wave_16k_elf.sh` **PASS (8/8)** y `zipalign -c -P 16 4` **OK** en ambos APKs (`build/verification/mega-wave-oc10/antigravity-design/final_apk_sha256.txt`).
- API31 `emulator-5554`: `MpxProductionHostCaptureTest` **OK (4 tests)** + MediaStore limpio; clip A-R13 (`-e mpxMotionClip 1`, `OK (1 test)`): `cDiffMax=0`, `aDiffMax=4215`, `rDiff=0`, `st_r14_live.mp4` (6,3 MB); `SignalTruthR26VisualMatrixTest` **15/15 celdas, 45/45 PNG**; `MpxVisualMatrixCaptureTest` **OK (3 tests, 21 PNG)**; `MpxCycleVisualEvidenceTest` **OK (2 tests, 7 PNG)**; `MpxG8bCandidateBenchmarkTest` (`-e mpxG8b 1`, **OK (1 test, 230.156 s)**): `playback_60s` p50 `4.16–4.42 ms` / p95 `5.49–5.80 ms` / jank `0.94–1.42%`, `artwork_30_changes` `150/150` éxitos, `0` errores, PSS acotado (`175–185 MB`).
- Medición real de píxeles (`r14-visual-candidate/`): disco `D = 36.00 dp` en 393dp (`36.19 dp` en host), hueco de riel `0 px`, contraste WCAG vs `#252C36`: título `14.07:1`, valor `10.74:1`, contexto `6.96:1`, acción cian `9.11:1`, pérdida ámbar `6.98:1`, preservación violeta `5.47:1`, DSP cian `8.61:1`, borde neutro `4.82:1`.

### Límites y estado
- `ST_VISUAL_OWNER_ACCEPTANCE_PENDING`: no se autoaprueba `ST_VISUAL_GO` ni `RELEASE_GO`.
- `LIBRARY_PLAYBACK_SOFTWARE_GO`: prevención/aislamiento de fixtures y deduplicación canónica verificados en software/AVD; `LIB-GHOST-01` sobre las filas reales `p:Machinery` del teléfono físico permanece `BLOCKED_PHYSICAL` (Xiaomi `26dfb91d` ausente).
- CI exacta 9/9 del SHA final: se registra tras push normal a `origin/master`.

## 2026-12-20 — MW-T13 R1.2 (13 pendientes Mega Wave + 12 correctivos `AUD01–AUD12`)

### Base y alcance
- Base `master`: `75276ed456f4169e64eef5809357aed0f9571c3d` (CI `50576017060` 9/9 `success`). Trabajo exclusivo en `master` bajo modo Búnker; cero ramas/worktrees/PRs/force-push; cero ediciones a repos externos (`michi-link`, Micro Server, Stream, Desktop); flags de distribución mantenidos en `false`.

### Correctivos acumulados `AUD01–AUD12`
- **T0 (`AUD09`):** restaurados `if (showTechnicalDetails && destination == SignalDestination.LOCAL)` en `SignalTruthMobileSheet.kt` y etiqueta `"Michi USB Audio Exclusive"` en `Wave2SignalTruthBackendSection.kt`. `verify_mega_wave_integration.py` (R0–R8) **ALL PASS**, `check_settings_architecture.py` **PASS**.
- **T0A (`AUD01–AUD05`):** snapshot elegible único `eligibleHomePlaybackSnapshot` + `homeTrackIdentityKey` y `resolveHomeTrackQueueIndex` exacto `(id, source, sourceId, filepath)` en `HomeScreen.kt`; deduplicación única antes de `visible`/`LocalCatalogProjection` y preservación de IDs virtuales CUE (`cue-v1-...`) en `LocalMediaRepository.kt`; nuevo `MichiTestFixtureCleanup.kt` crash-safe con guardia `matchesStagingFolder` en `MpxProductionHostCaptureTest.kt` y `MetadataEditorLibraryReopenInstrumentedTest.kt`. Actualizado `HomeScreenTest.kt` con `filepath` real en pistas fixture.
- **T0B (`AUD06–AUD08`):** `SignalTruthGraphProjector.kt` emite siempre los controles `LOCAL` en `Ajustes de audio`; `SettingsReplayGainTransaction.kt` / `SettingsReplayGainGateway.kt` persisten `replaygain_last_enabled_mode` para restaurar `ALBUM`/`TRACK` al pasar `OFF→ON`; `SignalTruthChainPresentation.kt` preserva el nombre real de ruta observada (`Salida de audio · Altavoz del teléfono / Ruta observada`).
- **T0C (`AUD10–AUD12`):** `MichiNavHost.kt` navega directo `navController.navigate("nowplaying") { launchSingleTop = true }` tras validar `chromeLease.current() && ui9MayOpenNowPlaying(...)`; `UI9RowGesturePolicy.kt` tolera únicamente redondeo subpíxel real `<=0.5f` verificando todas las esquinas (`topRight`, `bottomLeft`, `bottomRight`) y bordes de clip con `width`/`height` exactos (conservando revocación ABA de 2 px); `SignalTruthAudioModeControls.kt` (pills Aero compactos `>=48dp`), halo dual-layer A-R13 en `SignalTruthMobileSheet.kt` y jerarquía `12.5.sp`/`13.5.sp` en `SignalTruthFourAxisPanel.kt`; `AeroSeekerTrack.kt` con fase pura `aeroWavyPhase(elapsedActiveNanos, 1600L)` draw-only + `withFrameNanos` bajo `repeatOnLifecycle(RESUMED)` sin `snapTo(0f)`.

### Mega Wave `T1–T6` (`FMT07`/`FMT08`, `USB12`, `QA05`)
- **`FMT07`/`FMT08` (ALAC/FLAC32 nativos):** corregidos en `scripts/build_wave2_native_lossless.sh` `-DINSTALL_MANPAGES=OFF` (pandoc ausente) y `-DHAVE_FSEEKO=1` (Bionic 32-bit API 31 `__RENAME(fseeko64)` no detectado por `check_function_exists(fseeko)`). Compilados pines exactos `libFLAC 1507800de4b70e21be71f38caa0d9079d0bc6e45` y `FFmpeg db69d06eeeab4f46da15030a80d539efb4503ca8` para **las 4 ABIs** (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `x86`) fuera del repo (`/tmp/michi-wave2-lossless-out`). `player-debug-androidTest.apk` (`0004.log`, 4.367 s): `MEGA_WAVE_16K_ELF=PASS` (4/4 libs incl. `libmichi_wave2_lossless.so`) y `Wave2NativeLosslessAndroidTest` **OK (3 tests, 0.559 s)** en `emulator-5554`. Proveniencia archivada en `build/verification/mega-wave-t13/fmt07_08/`.
- **`USB12`:** añadidos `scripts/wave2-source-commit-ref/{tusb_config.h,usb_descriptors.c,firmware_main.c}` y opción CMake `MW2P_BUILD_REFERENCE_FIRMWARE` (default `OFF`, fail-closed sin header de placa revisado). `arm-none-eabi-gcc` y `pico-sdk` ausentes en host (`BLOCKED_EXTERNAL`).
- **`QA05`:** inventario resuelto fresco `:app:wave2FdroidResolvedInventory` (`0007.log`, 4.241 s) + `verify_wave2_fdroid_inventory.py --draft-review`: **284 componentes resueltos, 278 coordenadas externas `unreviewed`, 176 artefactos** (sin deriva respecto al histórico; archivado en `build/verification/mega-wave-t13/qa05/`).

### Validación local y emulador API31
- Suite amplia multimódulo (`gradle-run` `eaa407119acf5b59a01c7ff7d162f0d4`, `0011.log`, exit 0, 1759.959 s): `:app:testNormalDebugUnitTest` 669/5219 (10 skip), `:app:testFdroidDebugUnitTest` 669/5219 (10 skip), `:player:testDebugUnitTest` 158/1409 (4 skip), `:core:test` 2×(132/1183), `:data:testDebugUnitTest` 173/1123, `:michi-link-client:test` 2×(58/373, 2 skip), `:aircat-transfer:testDebugUnitTest` 35/421. **Total: 2084 suites, 16503 tests, 0 fail, 0 err, 28 skip opt-in.**
- Scripts unittest (`test_wave2_*`, 7 módulos): **113/113 OK** (0.554 s). `verify_mega_wave_usbfs_native.sh`: **ALL PASS**. `lintNormalDebug` (`0006.log`): exit 0.
- Higiene APKs productivos (`0010.log`, `normal` SHA-256 `7a163f144e587127161579517948e819227b077c67837e67dc818f4e3fff40fc`, `fdroid` SHA-256 `c2fe491045fa95268872fbc92f267af5f1f09b5092243086de1e1375973c619c`): **0** assets `silence`/`fixture`/`michi_test`, `MEGA_WAVE_16K_ELF=PASS` (8/8) y `zipalign -c -P 16 4` PASS en ambos.
- API31 `emulator-5554`: `MiniPlayerToNowPlayingNavigationTest` **OK (1/1, 6.445 s, re-verificado tras ajuste `<=0.5px`)**; `AeroWavyMotionInstrumentedTest` **OK (2/2, 2.096 s)** con deltas ROI uniformes (`t0→t250: 7982px`, `t250→t500: 7814px`, `t500→t750: 7958px`, `t0→t750: 10167px`, máx `219`); `MpxProductionHostCaptureTest` `-e mpxHostCapture 1` **OK (4/4, 30.236 s)** + MediaStore idéntico (12 filas, 0 leaks); `-e mpxMotionClip 1` **OK (4/4, 39.143 s)** (`cDiffMax=0`, `aDiffMax=4246`, `rDiff=0`); `SignalTruthR26VisualMatrixTest` **15/15 celdas (30/30 tests, 45/45 PNGs)** a `420dpi` nativo; `MpxVisualMatrixCaptureTest` **OK (3/3, 21 PNGs)**; `MpxCycleVisualEvidenceTest` **OK (2/2, 7 PNGs)**; `MpxG8bCandidateBenchmarkTest` **OK (1/1, 230.069 s, `playback_60s` p50 `4.43–4.61 ms` / p95 `5.71–5.92 ms`, `artwork_30_changes` `0.0000%` jank, `errors=0`, PSS `177–187 MB`)**.

### Bloqueos externos/físicos y estado
- `BLOCKED_PHYSICAL` / `BLOCKED_EXTERNAL`: Xiaomi `26dfb91d` ausente (`LIB-GHOST-01`, videos `244154/244155` no presentes localmente, TalkBack/60 FPS físicos, 16 KiB real), DAC USB, receptor Stream real (`RTP05`/`RTP06`), `arm-none-eabi-gcc`/`pico-sdk` (`USB12`), `kotlinc` legado AIFF, provisión Tier2, QA05 humano (`278` coordenadas `unreviewed`), política QA06 v2 y firma release.
- Veredictos separados: **NO** se autodeclara `MEGA_WAVE_100_GO`, `ST_VISUAL_GO` ni `RELEASE_GO`. CI exacta 9/9 y QA06 reproducible se ejecutan sobre el SHA publicado en `origin/master`.

## 2026-12-20 — MW-T13 R1.3 (Correctivos A01–A06, E2E B01–B03 y Tramo C)

### Base y alcance
- Base `master`: `ded288ae88d3def1aac1b7f6b197132615258917` (CI `50595324852` 9/9 `success`). Modo Búnker exclusivo en `master`; cero ramas, worktrees, PRs ni force-push; cero cambios a repos externos; flags de distribución en `false`.

### Tramo A — Correctivos obligatorios (`A01–A06`)
- **`A01` (P0 — Integridad Home/colas):** `HomeScreen.kt` y `HomeEditorialPolicy.kt` unifican todos los productores de cola (Hero pista/álbum/playlist, «Todo», «Mezclar», `QuickPicksSection`, accesos rápidos `Favoritos`/`Más Escuchadas`/`Recientes`, `libraryPicks`) bajo `eligibleHomePlaybackSnapshot` e identidad canónica `(source, sourceId, id, filepath)`, preservando segmentos CUE (`cue-v1-`) y repeticiones legítimas. Nuevo `HomeQueueProducersIntegrityTest.kt` (incluye corrección de etiqueta `"Más Escuchadas"`).
- **`A02` (P1 — ReplayGain migración y rollback atómico):** `SettingsReplayGainTransaction.kt` y `SettingsReplayGainGateway.kt` añaden `storedLastEnabledMode`, migración legacy `ALBUM`/`TRACK → OFF → ON` y persistencia/rollback atómico de ambas claves (`commit()` único). Corregida precedencia en `applyTo()` para que `clearLastEnabledOnNull` preceda a `value != ReplayGainMode.OFF` durante rollbacks legacy; ampliado `SettingsReplayGainLastModeTest.kt`.
- **`A03` (P1 — Limpieza de fixtures):** `MichiTestFixturePolicy.kt` introduce `FixtureUriAction` y `classifyFixtureUriQuery` (diferencia consulta fallida/nula o `RELATIVE_PATH` nulo como `UNCERTAIN_RETAIN`, nunca como borrado confirmado); `MichiTestFixtureCleanup.kt` re-consulta MediaStore tras `delete()` y valida `editor.commit()`. Demostrado en vivo en API 31: `Music/A04Host` (fuera de allowlist) fue preservado como `REUSED_USER_URI` sin borrar filas ajenas; al usar `Music/MPXHost`, MediaStore quedó exactamente en las 12 filas base de Gmail (`0` residuales).
- **`A04` (P0 — MiniPlayer y UI9):** `UI9RowGesturePolicy.kt` ancla `gestureAnchorHitbox` en `begin()` impidiendo deriva subpíxel acumulativa `>0.5f`. Nuevo `MiniPlayerHostNowPlayingIntegrationTest.kt` sin MockK (usa `MainActivity`, `MichiNavHost`, `MichiMiniPlayerChrome`, `NowPlayingScreen`, `PlaybackSessionManager`, `LocalMediaRepository.loadTracks()` y Media3 reales): **36 ciclos completos reales** (Home/Biblioteca/Playlists × `[A, B, A]` verificando ocurrencias distintas `A#1`/`B`/`A#2` × pausa/reproducción × taps de carátula/texto × un solo Back) + separación de gestos (`swipeLeft`, play/pause, next, seek). **OK (1/1, 28.872 s)** + `MiniPlayerToNowPlayingNavigationTest` **OK (1/1, 6.129 s)**.
- **`A05` (P1 — Aero Wavy):** ampliado `AeroWavyMotionInstrumentedTest.kt` con caso incondicional `playingWithReducedMotionEnabledStaysStaticInInteriorRoi` y transiciones dinámicas (`pause/resume`, cambio de pista, diálogo). Ejecución explícita con `animator_duration_scale=1.0`: **OK (4/4, 0 omitidas, 4.45 s)**; paridad CI con `0.0`: **2 aprobadas, 2 omitidas (2.204 s)**; restaurado `1.0`.
- **`A06` (P1 — Signal Truth Aero Hi-Fi):** `SignalTruthFourAxisProjector.kt` formatea `Origen` limpio (`MP3 · 8 kHz` en vez de `mpeg · 8000 Hz`). Capturadas y auditadas **45/45** PNGs de `SignalTruthR26VisualMatrixTest` (`15` celdas × `3` vistas a `420dpi`) en `build/verification/mega-wave-t13/signal_truth_45_inspection.tsv` + capturas productivas (`open`, `settings`, `details`) + prueba de movimiento real (`cDiffMax=0`, `aDiffMax=4246`, `rDiff=0`). Hallazgo visual menor registrado honestamente: salto de línea `'kb/'` + `'s'` huérfana en `330dp/1.3x` y `320dp/1.5x`; `Conversión` muestra `8000 Hz` crudo en `details`.

### Tramo B (`B01–B03`) y Tramo C
- **`B01` (`FMT07`/`FMT08`):** `Wave2NativeLosslessAndroidTest.kt` añade `endToEndFileToRendererAndEligibleSinkBoundary` + `CapturingPrecisionSink` (`file:// → extractor → JNI → PCM32 → Wave2PrecisionCodecAudioRenderer → AudioSink` con rechazo fail-closed de FLAC corrupto; implementado `getAudioTrackBufferSizeUs`). `MEGA_WAVE_16K_ELF=PASS (4/4)` y **OK (4/4, 7.584 s, 0 omitidas)** en API 31.
- **`B02` (`USB12`):** corregida inconsistencia descriptor/configuración (`CFG_TUD_AUDIO_ENABLE_FEEDBACK_EP 1`), añadidos `_Static_assert`, callbacks UAC2 feedback/clock GET/SET y corregido padding de estructura C a layout empaquetado de 14 bytes. `run_host.sh` UBSan: **`4194/4194`, `1185/1185`, `32/32 PASS`**. (`.elf`/`.uf2` bloqueado externamente por falta de `arm-none-eabi-gcc`/`pico-sdk`).
- **`B03` (`QA05`):** inventario fresco `:app:wave2FdroidResolvedInventory` sin deriva (`284` componentes, `278` coordenadas externas `unreviewed`, `176` artefactos, `97` POMs / `96` licencias declaradas) y correlación APK documentada en `build/verification/mega-wave-t13/qa05/qa05_apk_correlation.md` (`0` GMS/Firebase/Billing en `app-fdroid-debug.apk`, licencias empaquetadas verificadas).
- **Tramo C (`FMT10`, `UI08`/`DIAG05`, `DIAG07`, `QA06`):** `TramoCIntegrationVerificationTest` + `KoinProductionGraphInstrumentedTest` + `M22PlaybackAuthorityTest` **OK (5/5, 1.78 s)** en API 31. Añadidos flags deterministas CMake (`-ffile-prefix-map`, `-fdebug-prefix-map`, `-Wl,--build-id=none`) en `player/src/main/cpp/CMakeLists.txt`.

### Verificación multimódulo, APKs y API 31
- Suite amplia (`gradle-run` `932c72e85c0b7d65c429dfdd2979313f`, `0013.log`, exit 0, 1761.905 s): `:app:testNormalDebugUnitTest` 670/5225 (10 skip), `:app:testFdroidDebugUnitTest` 670/5225 (10 skip), `:player:testDebugUnitTest` 158/1409 (4 skip), `:core:test` 264/2366, `:data:testDebugUnitTest` 173/1124, `:michi-link-client:test` 116/746 (4 skip), `:aircat-transfer:testDebugUnitTest` 35/421. **Total: 2086 suites, 16516 tests, 0 fail, 0 err, 28 skip opt-in.**
- Gates estáticos: `verify_mega_wave_integration.py` ALL PASS, `check_settings_architecture.py` PASS, unittest Python **113/113 OK**, `verify_mega_wave_usbfs_native.sh` ALL PASS.
- 3 flavors (`normal`, `fdroid`, `playstore`) + `normalDebugAndroidTest` + `lintNormalDebug` (`0008.log`, exit 0): `FIXTURE_ENTRIES=0`, `MEGA_WAVE_16K_ELF=PASS` (8/8), `zipalign -c -P 16 4` PASS, `apksigner -Werr` PASS en los 3 APKs.
- API 31 suites adicionales: `SignalTruthVisualAccessibilityTest`..`MpxVisualMatrixCaptureTest` **OK (15/15, 32.108 s)**, `MpxG8bCandidateBenchmarkTest` **OK (1/1, 229.999 s)**, `MpxProductionHostCaptureTest` `-e mpxHostCapture 1` **OK (4/4)**, `-e mpxMotionClip 1` **OK (1/1)**, sin flags **OK (4/4 omitidas limpias)**.
- CI 9/9 y QA06 de reproducibilidad de 2 builds se ejecutan sobre el SHA publicado en `origin/master`. No se autodeclaran `MEGA_WAVE_100_GO`, `ST_VISUAL_GO` ni `RELEASE_GO`.

## 2026-12-20 — MW-T13 R1.4 (Mega Wave Terminal & Signal Truth Signature)

### Base y alcance
- Base `master`: `653c87664de7a5b56aa2a33c4ae96654c263bf42` (CI `50639220424` 9/9 `success`). Modo Búnker exclusivo en `master`; cero ramas, worktrees, PRs ni force-push; cero cambios a repos externos; flags de distribución en `false`.

### Signal Truth Signature (P0 visual) + `R13-04`
- Nuevo `SignalTruthDisplayFormatting.kt` (`formatSignalRateKhz`, `formatSignalRateNumber`, `formatSignalRateRange`, `formatSignalDisplayUnits` con `\u00A0` y `kb/\u2060s` aplicado exclusivamente en la capa de renderizado Compose, preservando los contratos ASCII en `SignalSourcePresentation` y TalkBack `contentDescription`).
- `SignalTruthFourAxisProjector.kt`: `Conversión` normalizada (`96 → 48 kHz`, `44,1 kHz`, `8 kHz hasta entrada de AudioTrack`, eliminando `8000 Hz` crudo); actualizado `SignalTruthFourAxisProjectorTest.kt` + nuevo caso de unidades/tasas bajas.
- `SignalTruthMobileSheet.kt`, `SignalTruthFourAxisPanel.kt` y `Wave2SignalTruthBackendSection.kt`: gradiente diagonal glass Aero + brillo especular superior, discos semánticos (`32dp`/`36dp` exactos con `.testTag` antes de `.padding(1.25.dp)`) con aro interior y halo exterior solo en nodos activos/observados, riel Neon Flow de 3 capas estrictamente causal (`activeEdgeKeys` + brillo estático sutil cuando `motionAllowed == false`), tipografía `tnum`/`FontWeight.Medium`, tarjetas Aero rebajadas en `Ajustes de audio` con punto de estado semántico (`Observado`/`Activo`/`Configurado`/`Desactivado`), ficha Hi-Fi con divisores hairline y `kHz` normalizados.
- `SignalTruthR26VisualMatrixTest`: **16/16 configs (48/48 PNGs: matriz completa 45/45 + 3 PNGs extra `330dp/1.3x`) PASS**. Auditoría visual real en `open`, `settings`, `details`, `profile_a_06`, `initial_330dp_1.3x`, `initial_320dp_1.5x`, `details_330dp_1.3x`, `settings_330dp_1.3x`: cero ruptura de `kb/s`, cero `8000 Hz` crudo. Movimiento vivo `mpxMotionClip`: `profile_a` hasta **`5,098` px cambiados (`max_delta=141`)**, `profile_c` y `revoked` **`0` px** de deriva entre frames estáticos.

### Residuales `R13-01`..`R13-05` y provisión controlada de toolchains
- **`R13-01`:** `MichiTestFixtureCleanup.kt` endurecido con `readLedger`, copias defensivas `HashSet`, y verificación `commit()` + readback (1 reintento) en `register` y `cleanup`; los 3 callers (`MpxProductionHostCaptureTest`, `MetadataEditorLibraryReopenInstrumentedTest`, `MiniPlayerHostNowPlayingIntegrationTest`) exigen `register == true`.
- **`R13-02`:** `HomeScreen.kt` añade `eligibleHomeCollectionAgainstCatalog` e interseca `eligibleRecent`, `eligibleTop` y `eligibleFavorites` contra `eligibleQueue` por identidad canónica (`source|sourceId|id|filepath`), preservando repeticiones legítimas y segmentos CUE; test añadido en `HomeLibraryGhostTrackIsolationTest.kt` y fixture `HomeScreenTest.kt:224` corregido (`listOf(t1, t2)`).
- **`R13-03`:** `MiniPlayerHostNowPlayingIntegrationTest.kt` exige tokens `occurrenceId`/`signalQueueEntryId` no nulos, no vacíos y distintos (`A#1 ≠ A#2`), y verifica incondicionalmente `now_playing_seeker` con avance > 2 s sin cierre/navegación duplicada (`OK (1/1, 30.111 s)` en API 31).
- **`R13-05`:**
  - `Wave2NativeLosslessAndroidTest.kt`: añade `endToEndFileToOperationalWave2PrecisionAudioSink` con `Wave2PrecisionAudioSink` operacional real (`PCM_32BIT`, longitud exacta, SHA-256 byte-a-byte exacto post-rampa anti-pop de 20 ms de Media3 en `alac` y `flac32`) → **OK (5/5, 9.106 s)**.
  - `TramoCIntegrationVerificationTest.kt`: añade `r13_01_fixtureCleanupPersistsVerifiesReadbackAndClearsConfirmedGone`, `fmt10MultiTrackGaplessStitcherContinuityAndMedia3Transition` (rampa continua de 2 pistas + transición Media3 real de 2 WAVs) y `usbWirelessAndRtpPositiveOperationalContracts` → **OK (6/6, 3.909 s)**.
- **`kotlinc 2.1.21` (resuelto en `/tmp`, fuera del repo):** `scripts/mega-wave-aiff-jvm/run.sh` **EXIT 0 (`57/57` offline, `8/8` player, `149` casos nombrados PASS)**. Log: `build/verification/mega-wave-t14/aiff_jvm_run.log`.
- **`USB12` ARM Cortex-M0+ (resuelto en `/tmp`, fuera del repo):** corregidos 3 bugs reales de TinyUSB descubiertos por la compilación cruzada en `scripts/wave2-source-commit-ref/{tusb_config.h,usb_descriptors.c,tinyusb_ingress.c,host_stubs/tusb.h,test_source_commit.c}` (`CFG_TUD_AUDIO_FUNC_1_DESC_LEN=125` + `CFG_TUD_AUDIO_FUNC_1_EP_OUT_SZ_MAX`, primitivas reales de descriptor UAC2 con `_Static_assert`, y `AUDIO_FEEDBACK_METHOD_FREQUENCY_FIXED` con `mclk_freq=2048000u`). `run_host.sh` UBSan: **4194/4194, 1185/1185, 32/32 PASS**. Firmware RP2040 compilado con `arm-none-eabi-gcc 13.3.1` + `pico-sdk 2.0.0` (`efe2103f...`) + `tinyusb` (`42326428...`) + `picotool v2.0.0` (con header sintético de prueba en `/tmp`, nunca commiteado): `.elf` `648 KB` (`text=278432`, `bss=5736`), `.uf2` `51 KB`, `.bin` `25.4 KB`. Evidencia: `build/verification/mega-wave-t14/usb12/firmware_compile_evidence.txt`.

### Verificación multimódulo, API 31 y reconciliación
- Host gates: `verify_mega_wave_integration.py` ALL PASS, `unittest` scripts **174/174 OK**, `verify_mega_wave_usbfs_native.sh` ALL PASS (`104/104`, `1008/1008`, `1284/1284`).
- APKs 3 flavors (`normal`, `fdroid`, `playstore`) + `normalDebugAndroidTest` + `lintNormalDebug`: EXIT 0 (sin `-PmichiNativeLosslessRoot`).
- API 31 `SciR3Api31`: `MiniPlayerHostNowPlayingIntegrationTest` **1/1**, `MiniPlayerToNowPlayingNavigationTest` **1/1**, `AeroWavyMotionInstrumentedTest` **4/4 (0 skips)** a `scale=1.0` y **4/4** a `scale=0.0` (restaurado a `1.0`), `TramoCIntegrationVerificationTest` **6/6**, `Wave2NativeLosslessAndroidTest` **5/5**, `MpxProductionHostCaptureTest` (`mpxHostCapture` + `mpxMotionClip`) PASS, `SignalTruthR26VisualMatrixTest` **16/16 (48/48 PNGs)** PASS. MediaStore BEFORE == AFTER (**12 filas Gmail, 0 restos**).
- Suite JVM 7 módulos (`gradle-run` `16094ae2f100a5200bb862690ac93da6`, `0009.log` + `0010.log` + `0011.log`): `:core` 132/1183, `:data` 173/1124, `:player` 158/1409 (4 skip), `:michi-link-client` 58/373 (2 skip), `:aircat-transfer` 35/421, `:app:normal` 670/5227 (10 skip), `:app:fdroid` 670/5227 (10 skip). **Total exacto (7 tareas distintas): 1,896 suites / 14,964 tests / 0 fail / 0 err / 26 skip opt-in.**
- Registro individualizado de los 64 IDs bloqueados en `build/verification/mega-wave-t13/r14_64_blocked_ids_reconciliation.md` y `r14_ledger.json`. CI 9/9 y `QA06` (`R13-06`) se ejecutan sobre el SHA final publicado en `origin/master`. No se autodeclaran `ST_VISUAL_GO`, `MEGA_WAVE_100_GO` ni `RELEASE_GO`.

## 2026-12-28 — Artist Enrichment R5.1 (`master`, base `8cfeaf3af5ec3d7406504fecc6d890f21257a48e`)

### Evidencia por capa (software controlado vs externo)
- **Migración Room `ArtistEnrichmentCacheDatabase` v20 → v21:** esquema exportado en `data/schemas/org.michimusic.data.artist.ArtistEnrichmentCacheDatabase/21.json` (incl. `localEvidenceJson`); `Migration20To21Test` y `ArtistEnrichmentMigrationTest` **PASS** (`gradle-run` `bfdd42b14274549c8aba06615b019c1c`, log `0006.log`, 3,812 s).
- **Auditoría independiente DeepSeek readonly (`20261228-112358-1e9be4`, sesión `ses_d42f69ad4ffe3jOr8lxLq84doI`, `deepseek/deepseek-flash`, `$0.043845`, `changed_files: none`):** 0 errores de esquema/migración, 0 *special-casing* de catálogos sintéticos en `app/src/main` o `data/src/main`. **12/13 hallazgos corregidos:** (#1 privacidad por campo en `downloadFieldsForUnit`, #2 TTL/cuota/permisos en `retryField`, #3 TTL y `break` en `QUOTA`, #4 coincidencia estricta de MBID artista para `TRACK_CORROBORATED`, #5 reutilización E20 de `identityId` local previo, #6 validación de `session.rootSourceId/rootEpoch`, #7 botón Reanudar cuando muere en `RUNNING`/`PLANNING`, #8 `albumBindings` en Detail y Search, #9 clave literal `items.first().credit` en `AlbumsScreen`, #10 persistencia incremental por unidad + `replaceGroupedUnits` atómico, #11 `ArtistArtworkWriteGate` en `refreshProfile`, #12 `keepSeparate` no autorreferencial).
- **Pruebas JVM focales y verificador Anexo A (`0011.log`, 18,16 s, `exit_status=0`):** `ArtistEnrichmentR51CatalogABTest` (`@Config(sdk=[34])`, Catálogo A vertical + reapertura offline + homónimos + Catálogo B 44/62/70 → 33 → 96/99 → reintento hero C32 → 97/99 + rechazo total), `ArtistEnrichmentR51ScaleAndMatrixTest` (Catálogo C 0..65, 25 álbumes/500 pistas, 600 identidades con expiración TTL, Catálogo E M1–M6, matriz E09/E10/E14/E15/E21/E30/E51/E53/E54/E55/E62/E63/E65), `ArtistIndividualCandidateReviewTest` (Unicode y >24 pistas, rechazo >8192) y `ArtistVariantConfirmationTest` (Unicode, rechazo `a-ha` vs `aha`). Salida exacta Anexo A Python: `Balance válido · 44 créditos · 33 perfiles · 97 campos disponibles · 2 ausencias`.
- **Instrumentación real en Android API 31 (`SciR3Api31`, `emulator-5554`, `0014.log`, 25,09 s, `exit_status=0`):** **27/27 PASS** (`ArtistEnrichmentR51UiE2EAndroidTest` con Room real en disco + CTA real → propuesta colectiva → aprobación → 4 pistas y 3 campos → restauración offline sin red, `ArtistBatchCenterHostTest`, `ArtistRoomInterbaseIntegrationTest` 9/9 y `ArtistMosaicGridTest` 16/16).
- **Regresión detectada y corregida en validación amplia:** `0015.log` (921,316 s) falló únicamente en 2 casos de `SearchViewModelR23RecoveryTest` porque sus mocks no tenían stub para `observeAlbumBindings()` ni `getFullIdentitySnapshot()` del contrato v21; stubs actualizados y verificados (`0016.log`, 3,706 s, `exit_status=0`).
- **Validación amplia final (`0017.log`, 2000,97 s, `exit_status=0`):**
  - `:data:testDebugUnitTest`: 180 suites / 1.165 tests / 0 fail / 0 err / 0 skip.
  - `:core:testDebugUnitTest`: 132 suites / 1.190 tests / 0 fail / 0 err / 0 skip.
  - `:app:testNormalDebugUnitTest`: 686 suites / 5.342 tests / 0 fail / 0 err / 10 skip.
  - `:app:testFdroidDebugUnitTest`: 686 suites / 5.342 tests / 0 fail / 0 err / 10 skip.
  - **Total:** **1.684 suites / 13.039 tests / 0 fail / 0 err / 20 skip opt-in.**
  - `:app:lintNormalDebug`, `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, `:app:assemblePlaystoreDebug`, `:app:compileNormalDebugAndroidTestKotlin`, `:app:compileFdroidDebugAndroidTestKotlin`: **PASS**.
  - Logs administrados por `gradle-run` (`bfdd42b14274549c8aba06615b019c1c`) eliminados limpiamente con `finish` (solo logs propiedad del wrapper).
- **Checks estáticos:** `git diff --check` PASS, `tools/check_settings_architecture.py` PASS (`175 root lines, 8 domain panels`).

### Pendientes externos separados (no simulados)
- **`E49` (proveedor público real MusicBrainz/Wikidata/Commons):** `NOT_RUN` en este cierre; las pruebas controladas no acreditan el canal público vivo.
- **`E50` (teléfono físico autorizado del propietario):** `PENDING_OWNER_DEVICE`; no se instaló ningún APK en el teléfono personal.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push normal de cierre.

## 2026-12-28 — Artist Enrichment R5.1.1 (`master`, base `d70402209e6ba6bbc40b2605885c76cf86e2ae6f`, CI previa `52325335332` 9/9)

### Evidencia por capa
- **Auditoría independiente DeepSeek readonly (`20261228-131755-c41fe0`, sesión `ses_d428e4a11fferzEwrp04bGQXBw`, `deepseek/deepseek-flash`, `$0.077521`, `changed_files: none`):** **16/16 hallazgos accionables** (11 HIGH, 5 MEDIUM) remediados en código productivo: unqueried rivals marcados `evidenceTruncated = true` (#1), `retryAt = clock() + retryAfterMs` post-backoff (#2), relanzamiento de `ArtistProviderQuotaException` en `stage()` y no cachear errores transitorios + `forceRefresh` en `retryField` (#3), `HTTP_429`/`HTTP_503` en `report.outcomes` de Commons/Wikimedia (#4), propagación de `DownloadPauseReason` en `confirmManualCandidate` (#5), validaciones TTL/raíz/owner/read-only/epoch y fallo cerrado en `confirmLocalOnly` (#6), pertenencia a `candidatesJson` y `applyUnitIdentityGuarded == 1` (#7), guarda de cancelación y preservación de `isBusy` (#8), reintento de `ERROR_TEMPORAL` tras vencer cuota (#9), `unitId` agrupado con `libId` + SHA-256 (#10), validación de asociación destino + rechazo de MBID ajeno + `bumpArtworkRevisionAndReturn` en `mirrorVerifiedSelection` (#11), sanitización `\r`/`\n`/80 chars y filtrado individual en consultas dirigidas (#12), `readableFiles` en `LocalArtistTagProbe` (#13), `boundAlbumIds` en `ArtistDetailScreen` (#14), `ArtistIdentityProjectionMap.from(...)` fail-closed en `AlbumsScreen` (#15) y `onDone()` en `Dispatchers.Main.immediate` (#16).
- **Pruebas de frontera real (`gradle-run` `0756ebe33e5d5e9dc5155250949f4b9e`):**
  - `0003.log`: `Migration20To21Test` (Catálogo D: arte manual, asset compartido, journal), `ArtistEnrichmentR51CatalogABTest` (incl. Anexo A Python), `ArtistEnrichmentR51ScaleAndMatrixTest`, `ArtistIdentityProjectionTest`, `ArtistPresentationReadGateTest`, `SearchViewModelR23RecoveryTest` **PASS**.
  - `0004.log`: `ArtistEnrichmentR51P0FixesTest` **6/6 PASS** (10,2 s; interceptor OkHttp HTTP 429 + `Retry-After` real, snapshot 1-álbum, mirroring sin sobrescribir manual + homónimos en búsqueda, supervivencia a cancelación de UI scope, P1-4 controles).
  - `0006.log`: re-verificación de las 6 suites focales JVM tras los 16 fixes de DeepSeek **PASS** (34,301 s).
  - `0007.log`: **28/28** pruebas instrumentadas en `SciR3Api31` (`emulator-5554`, 37,284 s, 0 fallos, 0 omitidas), incluida la nueva prueba de «Identificar» + chip de nombre preferido + visibilidad entre pestañas.
  - `0008.log`: validación amplia final (`exit_status=0`, 2366,558 s): `:data` **180/1165**, `:core` **132/1190**, `:app:normal` **687/5348** (10 skip), `:app:fdroid` **687/5348** (10 skip) — **total 1.686 suites / 13.051 tests / 0 fail / 0 err / 20 skip opt-in**; `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug` y `compile{Normal,Fdroid}DebugAndroidTestKotlin` **PASS**.
  - `gradle_run.py finish` eliminó solo logs propiedad del wrapper.
- **Checks estáticos:** `git diff --check` PASS, `tools/check_settings_architecture.py` PASS.

### Pendientes externos separados
- **`E49` (proveedor público real):** `NOT_RUN` (listo para ejecutarse tras los fixes P0-1 y P0-6).
- **`E50` (teléfono físico autorizado):** `PENDING_OWNER_DEVICE`.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push de R5.1.1.

## 2026-12-28 — Artist Enrichment R5.1.2 (`master`, base `64f1c2ed534006f718aee9565ef62d254e4b830d`, CI previa `52343616413` 9/9)

### Evidencia por capa
- **Migración Room `ArtistEnrichmentCacheDatabase` v21 → v22:** esquema `22.json` exportado (`100K`), `Migration21To22Test` **PASS** (`gradle-run` `0df9a363011996f10cffedc475b9bd1c`, log `0002.log`, 5,291 s, 0 warnings).
- **Auditoría independiente DeepSeek readonly (`20261228-190900-0bb5c5`, `deepseek/deepseek-flash`, `$0.050332`, `changed_files: none`):** todos los hallazgos accionables P0/P1/P2/P3 corregidos (header duplicado en `CatalogABTest`, no adopción silenciosa de `catalogRevision`/`selectionEpoch` en `renewConsentAndResumeSession`, forwarding de epoch en `launchApproveProposals`, compensación `undoMerge` si falla `mergeJournalId`, lectura fail-closed sin tragar `CancellationException`, preservación de `savedAtMs` en refrescos combinados, `DECODE_ERROR` transitorio en caché + `wikidataCovered` estricto, preservación de flags de exclusión concurrentes y fusión de `localEvidenceJson` al reagrupar).
- **Pruebas JVM R5.1/R5.1.2 (`0006.log`, 34,368 s, `exit_status=0`):** **24/24 PASS** (`ArtistEnrichmentR512CorrectiveTest` 10/10, `ArtistEnrichmentR51CatalogABTest` 3/3 con `comprobar_catalogo_b.py` empaquetado + 3 contrapruebas E66, `ArtistEnrichmentR51P0FixesTest` 6/6, `ArtistEnrichmentR51RealFileScanTest` 1/1, `ArtistEnrichmentR51ScaleAndMatrixTest` 4/4).
- **Instrumentación API 31 (`SciR3Api31`, `0007.log` + `0008.log`):** **12/12 PASS** (`ArtistEnrichmentR51UiE2EAndroidTest` 2/2, `ArtistBatchCenterHostTest` 1/1, `ArtistRoomInterbaseIntegrationTest` 9/9).
- **AE14 (`E49` live providers API 31, `0009.log` + `0010.log`):** evidencia redactada real en logcat:
  - `A Flock Of Seagulls`: `LIVE provider=musicbrainz operation=profile mbid=aaa436da-b331-4e58-a0fd-3d64d090c120 type=Group area=United Kingdom bioOutcome=SUCCESS bioPresent=true portraitOutcome=SUCCESS license=CC BY-SA 2.0 attributionPresent=true` (**PASS**, `7,651 s`).
  - `Midnight Oil`: `LIVE_HTTP provider=musicbrainz operation=search status=503` ×3 en ambos intentos → `ArtistProviderQuotaException` (límite temporal real del servidor público, no falsa ausencia).
- **Validación amplia final (`0011.log`, 2457,42 s, `exit_status=0`):** `:data` **181/1166**, `:core` **132/1190**, `:app:normal` **689/5359** (10 skip), `:app:fdroid` **689/5359** (10 skip) — **total 1.691 suites / 13.074 tests / 0 fail / 0 err / 20 skip opt-in**; `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug` y `compile{Normal,Fdroid}DebugAndroidTestKotlin` **PASS**; `gradle_run.py finish` eliminó solo logs propiedad del wrapper.
- **Checks estáticos:** `git diff --check` PASS, `tools/check_settings_architecture.py` PASS (`175 root lines, 8 domain panels`).

### Pendientes externos separados
- **`E49` (`AE14`):** `PARTIAL_LIVE_VALIDATED` (1/2 artista completo HTTP 200 en 4 etapas; 1/2 HTTP 503 público real de MusicBrainz clasificado como cuota).
- **`E50` (`AE15`):** `PENDING_PHYSICAL_VALIDATION` (sin instalación no autorizada en el teléfono personal).
- **Matriz detallada:** `docs/development/ARTIST_ENRICHMENT_R5_1_2_E01_E66_MATRIX.md`.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push de R5.1.2.

## Evidencia Artist Enrichment R5.1.3 (2026-12-28)

- **Workflow `gradle-run`:** `e5f2bdd94357d98b9eb7afc83140a120` (finalizado con `finish`, eliminando solo logs propiedad del wrapper).
- **Auditorías DeepSeek readonly:**
  - `#1` `20261228-211354-25800a` (`deepseek/deepseek-flash`, `$0.050777`, `changed_files: none`): 2 P1 + 7 P2 identificados y resueltos.
  - `#2` `20261228-212223-bba67d` (`deepseek/deepseek-flash`, `$0.011417`, `changed_files: none`): **PASS** (9/9 puntos verificados, cero P0/P1 nuevos).
- **Targeted unit tests (`0004.log`, `exit_status=0`, `92.998s`):** `:data:testDebugUnitTest` (181/1166/0 fail), `:app:testNormalDebugUnitTest` (`ArtistEnrichmentR51*` incl. `r513_01`–`r513_10`, `r513_02b`, `catalogE`, `ArtistEnrichmentR51RealFileScanTest` FLAC RFC 9639, `ArtistManualSlotJournalTest`, `ArtistIdentityResolutionAndMergeTest`) — **0 fail / 0 err**.
- **Instrumentación API 31 (`SciR3Api31`, `0007.log`, `exit_status=0`, `20.285s`):** **13/13 PASS** (`ArtistEnrichmentR51UiE2EAndroidTest` 3/3, `ArtistBatchCenterHostTest` 1/1, `ArtistRoomInterbaseIntegrationTest` 9/9).
- **R513-09 two-PID `am force-stop` (API 31, `ArtistEnrichmentR513ProcessKillAndroidTest`):**
  - Fase 1: `OK (1 test)` (`0.128s`), sesión `aes_5573f074-299b-4f88-bcbe-12fcad9aaab1`, PID `20201`, PNG SHA-256 `02a3e298f1533f62558c58e4c70edcab9af5a50d62d925fd5390942020fb0fb8`.
  - Kill: `adb shell am force-stop org.michimusic.mobile.debug` → `PID_AFTER_KILL=[]`.
  - Fase 2: `OK (1 test)` (`0.059s`), `Process.myPid() != 20201`, restauración offline Room y SHA-256 PNG coincidente.
- **R513-12 (`E49` live providers API 31, espaciado 15 s):**
  - `midnightOilHasAVerifiableBiographyAndClassifiedPortrait` (`0010.log`, `15.133s`): **PASS** (`skip=False`, `time=7.558s`).
  - `flockOfSeagullsRecordsALegitimatePortraitOutcome` (`0011.log`, `11.062s`): **PASS** (`skip=False`, `time=3.782s`).
- **Validación amplia final (`0012.log`, `2184.111s`, `exit_status=0`):** `:data` **181/1166**, `:core` **132/1190**, `:app:normal` **690/5368** (10 skip), `:app:fdroid` **690/5368** (10 skip) — **total 1.693 suites / 13.092 tests / 0 fail / 0 err / 20 skip opt-in**; `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug` y `compile{Normal,Fdroid}DebugAndroidTestKotlin` **PASS**.
- **Checks estáticos:** `git diff --check` PASS, `tools/check_settings_architecture.py` PASS (`175 root lines, 8 domain panels`).

### Pendientes externos separados
- **`E49` (`R513-12`):** `LIVE_VALIDATED` (**2/2 `PASS`**, `skip=False`).
- **`E50` (`R513-13`):** `PENDING_PHYSICAL_VALIDATION` (sin instalación no autorizada en el teléfono personal).
- **Matriz detallada:** `docs/development/ARTIST_ENRICHMENT_R5_1_3_E01_E66_MATRIX.md`.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push de R5.1.3.

## Evidencia Artist Enrichment R5.1.4 (2026-12-28)

- **Workflow `gradle-run`:** `d36ae76a05d631448e88abe790e70b8d` (finalizado con `finish`, eliminando solo logs propiedad del wrapper).
- **Auditorías DeepSeek readonly:**
  - `#1` `20261228-230612-637ced` (`deepseek/deepseek-flash`, `$0.016988`, `changed_files: none`): diseño Fase 0.
  - `#2` `20261228-234217-4b148e` (`deepseek/deepseek-flash`, `$0.033708`, `changed_files: none`): 1 P1 + 4 P2/INFO detectados y todos corregidos.
- **Instrumentación API 31 (`SciR3Api31`):**
  - Controladas: **15/15 PASS** (`ArtistEnrichmentR51UiE2EAndroidTest` 4/4 incl. `r514_q14_and_x12_*`, `ArtistBatchCenterHostTest` 1/1, `ArtistRoomInterbaseIntegrationTest` 9/9, `ArtistEnrichmentR514ScannerLabAndroidTest` `S01–S10` 1/1 en `0.374s`).
  - **Two-PID `M06` (`ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest`):** sesión `aes_b6954256-07a9-4085-bc12-960fb048f1a1`, unidad `lgrp_b2afdc39d85b153a`, `PID1=20961` → `am force-stop` (`pidof` vacío) → Fase 2 nuevo PID (`0.104s`, OK), reconciliado `APPROVED` → `APPLIED` + undo reversible.
  - **Two-PID `R513-09` (`ArtistEnrichmentR513ProcessKillAndroidTest`):** sesión `aes_0d4d40fd-ed66-4e04-866d-4e14c081ceeb`, `PID1=21093` → `am force-stop` (`pidof` vacío) → Fase 2 nuevo PID (`0.061s`, OK), PNG SHA-256 `02a3e298f1533f62558c58e4c70edcab9af5a50d62d925fd5390942020fb0fb8` preservado.
  - **`E49` live E2E (`ArtistEnrichmentR514LiveE2EAndroidTest`, opt-in `-e michiLiveProviders true`, `skip=false`):**
    - `L01` (`Midnight Oil`): `PASS` `12.828s`, `mbid=05072650-4b05-4e8b-83d0-dba2576e306a`, `bioStatus=READY` (399 chars), `portraitStatus=READY` (`COMMONS_P18`, `480,729B` JPEG, `sha256=75f5e502861482e67f827569229eabe8394b3affa4d4e3187ab68851c9beef65`), `l01_positive_midnight_oil.png` (`42,822B`).
    - `L02` (`Talk Talk`): `PASS` `6.399s`, `mbid=a74f43e4-50c4-4b19-a2ce-c05ce9bccb03`, `bioOutcome=SUCCESS`, `portraitOutcome=NO_P18`, `l02_verified_negative_talk_talk.png` (`43,038B`). (`A Flock Of Seagulls` devolvió `bio=SUCCESS, portrait=SUCCESS` en vivo y falló estrictamente L02.)
    - `L03` (`REPAIR` real tras truncar JPEG a 4 bytes): `PASS` `2.813s`, restaurado `480,729B` (`sha256=75f5e502861482e67f827569229eabe8394b3affa4d4e3187ab68851c9beef65`), `l03_repaired_midnight_oil.png` (`42,822B`).
  - **Smoke `ArtistEnrichmentLiveProviderTest` (15 s después):** **1/2 PASS** (`flockOfSeagulls` PASS; `midnightOil` HTTP 503 transitorio real de MusicBrainz → `ArtistProviderQuotaException`).
- **Fix post-`0025.log`:** `0025.log` detectó 3 regresiones en `:app:testNormalDebugUnitTest` (`ArtistEnrichmentNetworkTest` ×2 por `DEFAULT_QUOTA_FALLBACK_MS=15_000L > MAX_RETRY_AFTER_MS=5_000L` y `catalogE` `8` vs `9` por cooldown compartido de MusicBrainz). Corregidos separando `parseExplicitRetryAfterMs` del cooldown durable en `ArtistProviderQuotaAuthority.kt`/`ArtistEnrichmentRepository.kt`/`ArtworkHttp.kt` y alineando `catalogE` con R5.1 §15.5 + Q03. Run focal `0026.log` (`36.087s`, `exit_status=0`).
- **Validación amplia final (`0027.log`, `1999.666s`, `exit_status=0`):** `:data` **181/1166**, `:core` **132/1190**, `:app:normal` **693/5399** (10 skip), `:app:fdroid` **693/5399** (10 skip) — **total 1.699 suites / 13.154 tests / 0 fail / 0 err / 20 skip opt-in**; `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug` y `compile{Normal,Fdroid}DebugAndroidTestKotlin` **PASS**; 0 warnings Kotlin.
- **Suites clave (`testNormalDebugUnitTest`):** `ArtistEnrichmentNetworkTest` 7/7, `ArtistEnrichmentR512CorrectiveTest` 10/10, `ArtistEnrichmentR513CorrectiveTest` 9/9, `ArtistEnrichmentR514LegacyExclusionsTest` 9/9, `ArtistEnrichmentR514LocalMergeTest` 11/11, `ArtistEnrichmentR514QuotaTest` 11/11, `ArtistEnrichmentR51CatalogABTest` 3/3, `ArtistEnrichmentR51P0FixesTest` 6/6, `ArtistEnrichmentR51RealFileScanTest` 1/1, `ArtistEnrichmentR51ScaleAndMatrixTest` 4/4, `ArtistIdentityResolutionAndMergeTest` 7/7, `ArtistManualSlotJournalTest` 10/10.
- **Higiene de APKs y checks estáticos:** `app-normal-debug.apk` (`277,870,528B`), `app-fdroid-debug.apk` (`273,255,806B`), `app-playstore-debug.apk` (`273,255,790B`) → **0** entradas `r514_scanner_lab`; `app/src/main` → **0** coincidencias; `git diff --check` OK; `data/schemas/` diff **0 líneas**; `check_settings_architecture.py` PASS.
- **Matriz detallada:** `docs/development/ARTIST_ENRICHMENT_R5_1_4_E01_E66_MATRIX.md`.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push de R5.1.4.

## Evidencia Artist Enrichment R5.1.5 Edition 4 (2026-12-29)

- **Workflow `gradle-run`:** `55925151994d05baf2eb399c45630941` (finalizado con `finish`, eliminando solo logs propiedad del wrapper).
- **Auditorías DeepSeek readonly:**
  - `#1` `20261229-131339-e36dc3` (`deepseek/deepseek-flash`, `$0.042130`, `changed_files: none`): diseño Fase F0.
  - `#2` `20261229-134715-d4d08e` (`deepseek/deepseek-flash`, `$0.038980`, `changed_files: none`): 5 hallazgos P1/P2 accionables, todos corregidos y revalidados.
- **Maqueta y verificador A:** `probar_maqueta_ae.cjs` PASS (33 visitas, 221 checks, 21 estados, 284 acciones, 439 salidas); `verificar_recorrido_ae.py --autoprueba` PASS (18 mutaciones rechazadas).
- **Instrumentación API 31 (`SciR3Api31`, `ro.kernel.qemu=1`, detenido limpiamente):**
  - `normalDebug`: `ArtistBatchCenterHostTest` 1/1 (`2.565s`), `ArtistEnrichmentR51UiE2EAndroidTest` 4/4 (`10.392s`), `ArtistRoomInterbaseIntegrationTest` 9/9 (`1.029s`), `ArtistEnrichmentR514ScannerLabAndroidTest` 1/1 (`0.554s`), `ArtistEnrichmentR513ProcessKillAndroidTest` 2/2 2-PID, `ArtistEnrichmentR514ProcessKillLocalMergeAndroidTest` 2/2 2-PID + barrera `T14`, `ArtistEnrichmentR515JourneyAndroidTest` 2/2 (PID `21122 → 21219`, `verificar_recorrido_ae.py` exit `0`).
  - `fdroidDebug`: `ArtistEnrichmentR51UiE2EAndroidTest` 4/4 (`10.572s`), `ArtistEnrichmentR515JourneyAndroidTest` 2/2 (PID `21476 → 21567`, `verificar_recorrido_ae.py` exit `0`).
  - **`E49` live E2E (`michiLiveProviders=true`):** MusicBrainz devolvió HTTP 429 real → `PAUSED_QUOTA` (`PENDING_EXTERNAL_PROVIDER`, sin falsos verdes).
- **Validación amplia final (`0014.log`, `2498.644s`, `exit_status=0`):** `:data` **181/1166**, `:core` **132/1190**, `:app:normal` **694/5414** (10 skip), `:app:fdroid` **694/5414** (10 skip) — **total 1.701 suites / 13.184 tests / 0 fail / 0 err / 20 opt-in skip**; `lintNormalDebug`, `assemble{Normal,Fdroid,Playstore}Debug` y `compile{Normal,Fdroid}DebugAndroidTestKotlin` **PASS**.
- **Higiene de APKs y checks estáticos:** `app-normal-debug.apk` (`280,832,020B`, `sha256=7f01b5b894b25bf6789a72ea4f3858f5e49b73dcaeab5feff7f7264eca504d6c`), `app-fdroid-debug.apk` (`280,832,612B`, `sha256=ffeb0ee94afe487df21a3646a88634586e63678d58cdeeb9a260bf4349b62516`), `app-playstore-debug.apk` (`273,698,882B`, `sha256=1c08fca1c4b1c0a6d2c8e56028be88ab4b7a91cd65b6d2480480f2ea1cfeea95`) → **0** fixtures `r514_scanner_lab`/`r515_`; `MAIN_SRC_FIXTURE_HITS=0`; `SCHEMA_DIFF_LINES=0`; `git diff --check` OK; `check_settings_architecture.py` PASS.
- **Matriz detallada:** `docs/development/ARTIST_ENRICHMENT_R5_1_5_E01_E66_MATRIX.md`.
- **CI exacta 9/9 del SHA final:** se valida sobre `origin/master` tras el push de R5.1.5.

## 2026-12-29 — Artist Enrichment R5.1.5 E4 delta (`D01`–`D07` sobre `7540c8d7`)

- **Suite amplia (`gradle-run` `96ef619000e0391085f16c56d638a58b`, cerrado con `finish`):**
  - `0040.log` (`2342.7s`, `exit_status=0`): `:data` **181/1.166**, `:core` **132/1.190**, `:app:normal` **695/5.421** (10 skip), `:app:fdroid` **695/5.421** (10 skip) → **1.703 suites / 13.198 tests / 0 fail / 0 err / 20 opt-in skip**.
  - `0041.log` (`202.393s`, `exit_status=0`): `:app:lintNormalDebug`, `:app:assemble{Normal,Fdroid,Playstore}Debug`, `:app:compile{Normal,Fdroid}DebugAndroidTestKotlin`.
- **APKs debug (`MAIN_SRC_FIXTURE_HITS=0`, `fixture_hits=0` en los 3 APKs):**
  - `app-normal-debug.apk`: `280,446,028` B (`sha256=e3520545ddca17dd8b95565be952fe812abd4b4778132433dfa2b86e8a4d324b`).
  - `app-fdroid-debug.apk`: `280,465,012` B (`sha256=d46abfd9abd33ec6eb24ff9ae4776994613daddbff8aa51783eaa55c876437e3`).
  - `app-playstore-debug.apk`: `273,780,802` B (`sha256=954d4a019670caf5a0af4839c6db8dc6480de938e388617fc19071cd1033e067`).
- **AVD `SciR3Api31` (API 31, `ro.kernel.qemu=1`, detenido limpiamente):**
  - `normalDebug`: Journey A real `MainActivity` (`PID 26759 → 26919`, `inv=8ceb92a9f1ca`, `net=0`, `verificar_recorrido_ae.py` **exit 0**), `ArtistBatchCenterHostTest` **1/1**, `ArtistEnrichmentR515ComponentPersistenceAndroidTest` **1/1**, `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**.
  - `fdroidDebug`: Journey A real `MainActivity` (`PID 27430 → 27573`, `inv=511b0c2c68af`, `net=0`, `verificar_recorrido_ae.py` **exit 0**), `ArtistEnrichmentR515ComponentPersistenceAndroidTest` **1/1**, `ArtistEnrichmentR51UiE2EAndroidTest` **4/4**.
  - Capturas reales: `vista_antes.png` y `vista_despues.png` inspeccionadas visualmente (ambas variantes).
  - Sonda honesta `E49` (`-e michiLiveProviders true`): `1/3` (`l02` PASS, `l01` `PAUSED_QUOTA` real MusicBrainz, `l03` requiere `l01`) → `PENDING_EXTERNAL_PROVIDER`.
- **DeepSeek readonly:** `#1` `20261229-181443-7a1388` (`$0.024466`), `#2` `20261229-181644-808c8d` (`$0.055156`), `#3` `20261229-190643-048a4e` (`$0.049572`, `changed_files: none`).
- **Estáticos:** `check_settings_architecture.py` PASS, `actionlint` OK, `git diff --check` OK, `gitleaks stdin` (250.69 KB, 0 leaks), `git diff 3ae930b5..HEAD -- data/schemas/` vacío.
- **CI exacta 9/9 del SHA final (incluye nueva etapa serial two-PID Journey A API 36):** se verifica sobre `origin/master` tras push.
