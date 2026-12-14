# SCI-R3 — RTP05 / RTP06 scope delimitation

This document closes the software analysis of RTP05 and RTP06 without
inventing a receiver protocol or claiming physical playout. Neither criterion
is promoted to `VERIFIED`.

## Original scope and current contract

- RTP05 original line in `SCI_R3_CRITERIOS_ORIGINALES.md`:
  `Política de red y ACK: Wave2RtpNetworkAndAckPolicy (sin cierre receptor runtime)`.
  `SCI_ORIGINAL_MEGA_WAVE_BACKLOG.md` lists `RTP05 | Receiver confirmations |
  not implemented / deferred`.
- RTP06 original line: `Sesión remota completa con Wi-Fi/ACK y playout confirmado`.
  `SCI_ORIGINAL_MEGA_WAVE_BACKLOG.md` lists `RTP06 | Advanced remote playout |
  not implemented / deferred`.
- Read-only inspection of `pitydah/michi-link` (`contracts/receiver-v1-lite/openapi/michi-link-v1.yaml`
  at local HEAD `c21692c`) shows the canonical ReceiverLite surface:
  `POST/GET/PATCH/DELETE /api/v1/receiver-lite/session` plus
  `/receiver-lite/heartbeat`. `ReceiverSessionState` exposes `session_id`,
  `state` (`starting|playing|paused|stopping`), `lease_remaining_ms`, `volume`,
  `paused`, `stream_port`, `ssrc`, `packets_received`, `packets_rejected`,
  `packets_lost` and `underruns`.
- That contract has **no authenticated RTP ACK message** carrying
  `occurrenceId`, `senderGeneration`, `ssrc`, `authenticatedByHmac` or
  `receivedAtLocalElapsedMs`, and no confirmed-playout event. The REST session
  state is a lease/status surface, not a substitute for `IncomingRtpAckCandidate`
  and not proof of audible playout.

## Software verified on the current tree

- **RTP05 fail-closed policy:** `Wave2RtpNetworkAndAckPolicy.evaluateIncomingAck`
  rejects inactive/non-RTP owner, unauthenticated ACK, session/occurrence
  mismatch, generation/SSRC mismatch and expired/clock-regressed freshness.
  `Wave2RtpWifiLockLeasePolicy` and `Wave2RtpSessionLeaseCoordinator` enforce
  the bounded Wi-Fi lease; `Wave2AndroidRtpWifiLease` is consumed by
  `PlaybackSessionManager.beginRtpWifiLease` and releases on paused/stopped,
  route change, network change, 15 s outage and teardown.
- **No production ACK consumer:** `evaluateIncomingAck` has no production caller;
  its only callers are `Wave2R275AppPoliciesTest`. `SignalTruthRtpSessionLedger`
  is also policy-only and has no production caller. `LinkClient.getReceiverLiteSession`
  exists but is not wired to an RTP ACK/playout confirmation, and the protocol
  does not define the required fields. Wiring it by guessing fields would invent
  a protocol.
- **RTP06 software session paths:** ReceiverLite create/negotiate, format
  renegotiation, cancel/revoke/error fallback, heartbeat lease renewal, handoff
  rejection and truthful "salida física no confirmada" reporting are exercised
  by the targeted tests below. Physical two-node playout and receiver ACK
  acceptance remain pending.

### Executed evidence (current tree)

Command (via `gradle-run` bounded wrapper, 55 tests, 0 failures, exit 0):

```
./gradlew :app:testNormalDebugUnitTest \
  --tests org.michimusic.mobile.playback.Wave2R275AppPoliciesTest \
  --tests org.michimusic.mobile.playback.Wave2RtpSessionLeaseCoordinatorTest \
  --tests org.michimusic.mobile.playback.SignalTruthRtpSenderReceiptTest \
  --tests org.michimusic.mobile.playback.SignalTruthRtpSenderReceiptV1Test \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.handoffToReceiver_abortsWhenFormatIsUnknown \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.handoffToReceiver_doesNotTransferQueue \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_duringStreamRenegotiatesReceiverSession \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_toIncompatibleFormat_fallsBackToLocalCleanlyWithReason \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_createSessionFailure_tearsDownCleanlyWithReason \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_renegotiationFailure_resumesPlaybackWhenWasPlayingTrue \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_renegotiationFailure_doesNotPlayWhenWasPlayingFalse \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.dynamicFormatChange_successfulRenegotiation_rebindsSessionAndResumes \
  --tests org.michimusic.mobile.playback.PlaybackSessionManagerTest.rtpError_pausesLocalOutputBeforeReleasingMuteAndSetsRtpFailureIntent \
  :player:testDebugUnitTest --tests org.michimusic.player.RtpPcmAudioTapTest
```

- App results: 34 tests, 0 failures (PlaybackSessionManagerTest 9,
  SignalTruthRtpSenderReceiptTest 5, SignalTruthRtpSenderReceiptV1Test 9,
  Wave2R275AppPoliciesTest 3, Wave2RtpSessionLeaseCoordinatorTest 8).
- Player results: 21 tests, 0 failures (RtpPcmAudioTapTest).
- Physical procedure: `SCI_PHYSICAL_VALIDATION_PROTOCOL.md` section
  "RTP05/RTP06 — two-node remote playout procedure".

## Status boundaries

- **RTP05:** software network/lease/fail-closed policy verified; receiver
  confirmation runtime and authenticated ACK are `ORIGINAL_SCOPE_DEFERRED` and
  `BLOCKED_EXTERNAL` on a `michi-link` ACK contract. Not `VERIFIED`.
- **RTP06:** software session lifecycle verified; two-node physical playout and
  legitimate receiver ACK are `PHYSICAL_PENDING` / `BLOCKED_EXTERNAL`. Emulator
  or mocks cannot accredit it. Not `VERIFIED`.
- Next required external inputs: (1) a canonical ACK schema in `michi-link`
  (not invented here) and (2) two physical nodes with a conforming ReceiverLite
  implementation/audio path to execute the protocol in
  `SCI_PHYSICAL_VALIDATION_PROTOCOL.md`.
