# SCI-R2 KILLCRITIC findings

Status: **FIXED / AUTOMATED-TESTED for MW-UI9-03..10; terminal certification not claimed**

## MW-UI9-06 — legacy media-key UI9 authority

- Original state: `Wave2MediaSessionPlayGatePlayer.onLegacyMediaKey` classified a
  trusted API 31/32 key, then performed sensitive recovery or manual-stall Play
  without consulting `UI9ExternalQueueAuthority`. A stale or rejected UI9 queue
  could therefore reach an engine mutation through the legacy path.
- Joint contract: exact session, declared wrapper and gate identity; trusted
  human origin; `admitExplicitPlay(engine)` immediately before recovery; then
  `mayPlay(engine)` must still hold before recovery/execution. A denied event is
  consumed and never delegates later.
- Implementation: gate callbacks `legacyPlayAdmission` / `legacyPlayCurrent`,
  bound by `MichiPlaybackService` to the same authority used by `UI9SessionPlayer`.
- Tests: real gate with mock delegate/session/controller, declared wrapper,
  trusted and untrusted keys, allowed/denied admission, revoked current, duplicate
  key. `Wave2MediaSessionPlayGatePlayerTest`, 6 tests, API 32. Pure policy matrix
  `Wave2LegacyMediaKeyGateTest` covers API 30/31/32/33/36 and fail-closed
  malformed/duplicate keys.
- Commits: `4e121d4a`, `871d31aa`.

## MW-UI9-07 — post-admission revalidation

- Original state: `ui9InstallVerifiedQueue` called a Boolean admission and then
  `player.play()` with no revalidation; an admission could revoke the UI9
  generation or replace the output context and still return true.
- Implementation: `LocalPlayAdmission`; after `Allowed`, the code revalidates
  `current()`, player error, index, count, exact engine vector and active identity
  before the single `player.play()`. Observed and prepared resume paths perform
  the equivalent occurrence/queue revalidation.
- Tests: `admissionThatRevokesTheGenerationCannotPlay`, plus the handled-admission
  tests that prove no second Play.

## MW-UI9-08 — typed admission result

- Original state: `Boolean` conflated `Rejected`, `PlaybackHandled` (sensitive
  recovery or manual-stall retry already owns Play) and valid success. Returning
  false for `PlaybackHandled` left `UI9QueueRequestEpoch` blocked after a valid
  recovery.
- Implementation: `Allowed` is the only value that permits the caller's Play;
  `PlaybackHandled` returns installed success when the exact queue remains valid,
  without issuing a second Play, and allows the replacement epoch to confirm;
  `Rejected` and `Revoked` fail.
- Tests: install, prepared resume, observed resume and full `submit` replacement
  for `PlaybackHandled`; zero second Play and epoch remains resumable.

## MW-UI9-09 — implicit human-origin defaults

- Production boundaries no longer default to `IN_APP_UI_BUTTON`, permissive
  admission or empty interruption:
  - `UI9LocalQueueCommit` requires preflight, admission and interruption callbacks.
  - `AudioController.resumeObserved` requires origin and current.
  - Prepared/observed resume and transport require explicit origin.
- Explicit origins: user buttons/selection `IN_APP_UI_BUTTON`; receiver recovery,
  handoff restore and dynamic-format resume `AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK`.
  Sensitive-route lease consumption is limited to explicit human origins.
- Residual: low-level `ui9InstallVerifiedQueue` and `ui9ResumeObservedQueue`
  retain `Allowed` defaults for direct test construction; every production caller
  passes explicit admission. This is disclosed, not claimed eliminated.

## MW-UI9-10 — external MediaSession mutation and CUE

- Original state: external `setMediaItems`/seek reached the engine and could leave
  a manual-stall ticket or recovery context from the previous transport intention.
- Implementation: `UI9ExternalQueueAuthority` calls `onInterruption` immediately
  before external queue replacement and after an admitted external seek; the
  callback is the service controller's `invalidateManualStallTicket`. App CUE
  replacement through `AudioController`/MediaSession now uses this path.
- Tests: `verifiedExternalInstallInvalidatesManualStallBeforeEngineMutation`,
  `admittedExternalSeekInvalidatesManualStall`.
- Residual: no dedicated external-CUE identity matrix (virtual/physical file,
  duplicate occurrence, clipping, DAC change, restore). The interruption defect is
  fixed; CUE semantic certification remains outstanding.

## MW-UI9-03 — ReceiverLite old-token revocation

- Original state: `deleteReceiverLiteSession(oldToken)` advanced
  `receiverSessionClaim`, so a newer creation still waiting on HTTP was
  superseded by the deletion of an older session.
- Implementation: deletion does not advance the creation claim. It sends DELETE
  for the exact nonblank token and clears `currentReceiverSessionToken` only when
  it still equals that target. New creation keeps its own claim and can install.
- Test: `deletingAnOldTokenDoesNotSupersedeANewerPendingCreation` (LinkClientTest).
- Structured errors `ReceiverOwnerRetired` and `ReceiverSessionSuperseded` remain.

## MW-UI9-04 — remove after authority change

- Original state: legacy remove read playback state, then queue, then published;
  a Home/client replacement during the first suspension could spend the second
  request on a retired transport.
- Implementation: `ui9RemoteCommandClientCurrent` is checked between the state and
  queue reads and again before Main publication.
- Test: `remotePlayback_removeFromQueue_neverReadsAQueueFromARetiredClient`; the
  retired client performs zero post-removal queue reads and is not confirmed.

## MW-UI9-05 — malformed wire matrix

- `getQueue()` fails closed for present malformed `queue_version` (string, decimal,
  boolean, array, object, negative, overflow) and for `current_index` of malformed
  type. Negative/out-of-range integer index is not promoted into a revision;
  display item ids remain available without modern authorization.
- `UI9VersionedQueueWireTest` now has 20 tests, including
  `everyMalformedModernQueueVersionFailsClosed` and
  `contradictoryQueueIndexNeverProducesARevisionOrLegacyAuthorization`.

## Unresolved / not verified

- Historical UI9 403 / Mega Wave 662 / union 1152 reconciliation and original
  78/92 criterion matrices are not reconstructed from the unavailable Google Docs.
- The complete 85-scenario adversarial matrix, API 31/32 instrumented hardware,
  external-CUE semantic matrix and DAC/USB/Bluetooth physical tests are not run.
- No weight percentage is claimed while those denominators are unresolved.
