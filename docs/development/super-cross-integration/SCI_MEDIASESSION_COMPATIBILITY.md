# SCI MediaSession compatibility

## Production composition

```
ExoPlayer
  └─ Wave2MediaSessionPlayGatePlayer        (origin / USB / stall gate)
       └─ UI9SessionPlayer                   (external queue/seek/mode fences)
            └─ MediaLibrarySession           (one session)
```

`PlayerController` retains the raw ExoPlayer reference for its own engine-owner
transactions. That is not a second authority: controller mutations are fenced by
controller lifetime, queue generation, output/owner/intent and USB/HAL state.

## Gate binding

`UI9SessionPlayer` declares:

```kotlin
internal interface Wave2SessionPlayerBinding {
    val boundGate: Wave2MediaSessionPlayGatePlayer
}
```

`wave2SessionGate(player)` resolves:

1. a direct `Wave2MediaSessionPlayGatePlayer`, or
2. a declared `Wave2SessionPlayerBinding` gate, or
3. `null` for any unrelated wrapper.

No reflection and no arbitrary nested-player traversal is used.

## API matrix

| API | Media button path | Evidence |
|---|---|---|
| 30 | Not applicable (minSdk 31) | pure matrix |
| 31 | `MediaSession.Callback.onMediaButtonEvent` → declared gate | test |
| 32 | Same legacy callback path | test |
| 33 | MediaSession command handling; callback returns false | test |
| 35 | MediaSession command handling | pure matrix |
| 36 | MediaSession command handling; instrumented emulator in CI | pure matrix + CI emulator |

Robolectric 4.12.2 in this project does not provide SDK 36. The branch decision is
tested as a pure API matrix; API 36 execution remains an emulator test, not
physical certification.

## Legacy media key

`Wave2MediaSessionPlayGatePlayer.onLegacyMediaKey` requires:

- the supplier still owns the same `MediaSession`;
- the exposed player resolves to this exact gate;
- trusted controller identity for headset keys;
- local-phone owner, no pending handoff, non-empty queue and available
  play/pause command;
- the existing legacy key state machine for repeat/cancel classification.

## Error-skip identity

`MichiPlaybackService.onPlayerError` checks `serviceAlive` against
`mediaLibrarySession?.player === sessionQueuePlayer`. Comparing the session player
to the inner gate would reject every valid recovery because the session exposes
`UI9SessionPlayer`.

## Not claimed

- Bluetooth AVRCP physical behavior is not certified.
- API 31/32 emulator branches are tested at the callback boundary; full AVRCP
  transport remains a physical test.
- No media button path may bypass USB sensitive recovery or UI9 queue identity.
