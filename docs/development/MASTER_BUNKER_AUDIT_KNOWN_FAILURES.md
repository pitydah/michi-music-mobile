# Master Bunker 02 — Audit Checkpoint Known Failures

Date: 2026-12-08
Status: **AUDIT CHECKPOINT — NOT CERTIFIED, NOT A RELEASE**

This checkpoint publishes the UI9 + Mega Wave integration for independent review. It is not green.

## Verified before publication

- `./gradlew :app:assembleNormalDebug` — PASSED
- `./gradlew :player:testDebugUnitTest` — PASSED
- `:app:compileNormalDebugKotlin`, `:app:compileNormalDebugUnitTestKotlin` and all module unit-test source sets — PASSED
- `PlaylistDetailScreenTest` (41), `AddTracksDialogTest` (10), `CollectAsStateLifecycleTest` — PASSED in selective runs

## Known failing PSM classes

- `PlaybackReauthTest` — Home 401 reauthentication/read path.
- `PlaybackSessionManagerTest` — `requestQueuePlayback_*`, `handoffToRemote_*`, `handoffToLocal_*`, `playQueue_remotePlaybackHost_*`.
- `QueueMappingTest` — legacy track-id mapping for mixed/local/streaming queues.
- `RemoteCommandAuthorityTest` — legacy `playNow`, `removeFromQueue`, `setRepeatMode`, coalesced remote seek.
- `RemoteQueueAuthorizationTest` — legacy handoff preflight/confirmation paths.

## Known failing UI9/Compose classes

- `UI9ModalWindowComposeTest`
- deck/navigation/QR/MiniPlayer/PlaylistNoop/SignalTruth UI classes listed in the MB2 working inventory (UI9 deck, navigation authority, QR scanner, MiniPlayer, playlist deck, track action menu, musical dialog geometry, row gesture, artist review chrome).

## Policy

Do not treat this tag as physical or production certification. The canonical integration into `master`, CI 9/9, APK consolidation, KILLCRITIC audits and Mega Wave branch retirement remain pending.
