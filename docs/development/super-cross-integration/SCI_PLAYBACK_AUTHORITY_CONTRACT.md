# SCI unified local playback authority contract

## Single engine

`MichiPlaybackService` owns one ExoPlayer. `PlayerController` is its product owner.
`UI9SessionPlayer` wraps `Wave2MediaSessionPlayGatePlayer` only for the
`MediaLibrarySession`; it does not create a second player or engine.

## Local UI9 commit path

`UI9LocalQueueCommit` is the service-side local queue implementation. Its Play
authority is split into two pure, ordered gates:

1. **Mutation preflight** (`preflightLocalQueueMutation`)
   - local phone owner only;
   - `MichiPlaybackIntentFence` must allow local playback and have no pending
     handoff;
   - on a sensitive USB/HAL route, only an explicit human origin is accepted;
   - no one-shot lease is consumed, and no recovery is performed.
2. **Final Play admission** (`admitLocalPlay`)
   - revalidates owner/intent and queue presence;
   - on a sensitive route, consumes the armed in-app manual Play lease or hands
     the request to the existing sensitive-Play transaction;
   - otherwise asks the existing manual-stall policy.

The engine mutation sequence is:

`identity/vector/catalog checks → current() → preflight → pause → current() →
setMediaItems → exact vector check → current() + preflight → prepare →
current() + admission → play → current()/error/vector check`

A false admission after installation never pauses. Sensitive recovery or a
one-shot stall retry may already own the final Play.

## Direct UI9 controls and interruption

Direct UI9 seek, jump, relative skip, pause, clear, cancel, insert, queue
mutations and explicit queue replacement reach the engine without passing
through the MediaSession gate hooks. `UI9LocalQueueCommit` therefore calls
`onInterruption` after its UI9 identity, current and receipt checks but before
dispatching those operations. `PlayerController.playQueue` and its local CUE
projection also invalidate before engine work. The service injects
`controller::invalidateManualStallTicket`, so a direct human control retires
one-shot manual-stall recovery context instead of leaving a stale ticket armed.
Automatic resume paths (`resumeCurrent`, `resumePrepared`) do not call
`onInterruption`; they are governed by `admitPlay` and may consume the armed
ticket through the final admission policy. App CUE replacement through the
MediaSession external queue authority is not claimed by this rule; it is a
disclosed residual.

## Origins

| Origin | Meaning | Sensitive-route authority |
|---|---|---|
| `IN_APP_UI_BUTTON` | Explicit in-app human gesture | Yes, subject to lease/recovery |
| `NOTIFICATION_MEDIA_BUTTON` | User media notification | Yes, subject to recovery |
| `WIRED_OR_BT_HEADSET_KEY` | Trusted headset/AVRCP key | Yes, subject to trusted-controller check |
| `AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK` | Automatic receiver/focus/system resume | No |
| `UNKNOWN_EXTERNAL_CONTROLLER` | Unverified controller | No |

`AudioController.play()` and `playFromUserGesture()` use the explicit in-app
origin. `resumeVerifiedOutput`, `resumeAutomatically` and
`resumePreparedHandoff` use `AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK`; they cannot
consume the in-app manual Play lease or claim a human gesture. PlaybackSessionManager
uses `resumeAutomatically()` for endpoint fallback, receiver restart, handoff
restore and dynamic-format renegotiation; the public PSM `play()` remains
explicit.

## Result meaning

- **REJECTED** — authority or identity denied before a mutation, or the engine
  rejected a command.
- **INSTALLED** — the exact queue is in the engine; it is not audible confirmation.
- **PREPARED** — the engine prepared the queue; a separate Play admission is
  still required.
- **PLAY_REQUESTED** — admission allowed the Play call; not evidence of sound.
- **PLAY_CONFIRMED** — reserved for evidence that the active occurrence is
  actually playing; UI9 selection proof waits for `isPlaying` and a ready state.
- **UNCERTAIN** — a command may have reached the engine but evidence is missing.
- **REVOKED** — a lease, ticket, token or generation was invalidated.

No caller may convert `INSTALLED` or `PREPARED` into `PLAY_CONFIRMED`.

## MediaSession path

`UI9SessionPlayer` validates external queue/seek/mode/prune commands through
`UI9ExternalQueueAuthority` before delegating to the gate. Play/Pause/Stop/Seek
then pass through `Wave2MediaSessionPlayGatePlayer`, which classifies the current
controller request. The gate is the only MediaSession-facing origin classifier;
the service callback handles the API 31/32 legacy key path.

## Non-negotiables

- No second player or parallel engine authority.
- No automatic callback may obtain human sensitive-route consent.
- No stale lease, ticket, token, command, endpoint or generation may play.
- No media item replacement may silently change the selected song.
- No stop/pause safety action requires Play consent.
- No physical/bit-perfect claim from ACK, `isPlaying`, or emulator evidence.
