# Master Bunker 02 — Audit Checkpoint Known Failures

Date: 2026-12-08
Status: **AUDIT CHECKPOINT — NOT CERTIFIED, NOT A RELEASE**

> **Nota de vigencia (2026-12-17):** este archivo es una instantánea histórica del checkpoint del 2026-12-08 y se conserva como registro. Las listas de “Known failing” siguientes ya no describen el estado actual: en la ejecución completa de `:app:testFdroidDebugUnitTest` registrada el 2026-12-16 pasaron 5111 tests con 0 fallos/errores y 10 skipped (opt-in/live), incluyendo `PlaybackSessionManagerTest` 51/51, `RemoteCommandAuthorityTest` 30/30, `RemoteQueueAuthorizationTest` 18/18, `PlaybackReauthTest` 1/1, `QueueMappingTest` 6/6 y `UI9ModalWindowComposeTest` 5/5. Tras la corrección de estado del MiniPlayer (2026-12-17) pasaron además los conjuntos focales afectados: `MiniPlayerChromeHostTest` 15/15, `MiniPlayerContentTest` 34/34, `MpxNoticeDeliveryTest` 8/8, `UI9PlayerNavigationTest` 2/2 y `MichiNavHostMpxProductionTest` 4/4. Las advertencias de no release y de certificación física siguen vigentes.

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
