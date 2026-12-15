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
- **RTP sender generation/lease binding fixed (audit finding):** the
  pre-audit tree left `activeRtpSenderGeneration` at `0L`, so
  `beginRtpWifiLease` returned immediately and sender receipts could never be
  observed. In code candidate `b8abc8a8`, `activeRtpSenderGeneration` is bound
  to `rtpAudioSender.currentSenderGeneration` only after a successful sender
  start in both the initial handoff and format renegotiation; renegotiation and
  teardown stop the previous lease and clear the generation. Regression tests
  assert the positive bound generation matches `getRtpMetrics().senderGeneration`
  and SSRC, and that renegotiation uses a fresh generation and local teardown
  clears it.
- **No production ACK consumer:** `evaluateIncomingAck` has no production caller;
  its only callers are `Wave2R275AppPoliciesTest`. `SignalTruthRtpSessionLedger`
  is also policy-only and has no production caller. `LinkClient.getReceiverLiteSession`
  exists but is not wired to an RTP ACK/playout confirmation, and the protocol
  does not define the required fields. Wiring it by guessing fields would invent
  a protocol.
- **RTP06 software session paths:** ReceiverLite create/negotiate, format
  renegotiation, cancel/revoke/error fallback, heartbeat lease renewal, handoff
  rejection and truthful "salida física no confirmada" reporting are exercised
  by the tests below. Physical two-node playout and receiver ACK acceptance
  remain pending.

### Executed evidence (current tree `b8abc8a8`)

Targeted RTP regression suite (via `gradle-run` bounded wrapper, exit 0):
`PlaybackSessionManagerTest` (41 tests), `Wave2R275AppPoliciesTest` (3),
`Wave2RtpSessionLeaseCoordinatorTest` (8), `SignalTruthRtpSenderReceiptTest` (5),
`SignalTruthRtpSenderReceiptV1Test` (9), and `RtpPcmAudioTapTest` (21) —
87 tests, 0 failures.

Full unit suites on the current tree (same bounded wrapper, `--rerun-tasks`,
exit 0): `:core:testDebugUnitTest`, `:data:testDebugUnitTest`,
`:michi-link-client:testDebugUnitTest`, `:aircat-transfer:testDebugUnitTest`,
`:player:testDebugUnitTest`, `:app:testNormalDebugUnitTest` — 8,503 total
test cases, 0 failures, 16 skipped; `sci_r3_adaptations.py --check` reports
8,487 executed PASS. Physical procedure:
`SCI_PHYSICAL_VALIDATION_PROTOCOL.md` section
"RTP05/RTP06 — two-node remote playout procedure".

## Status boundaries

- **RTP05:** software network/lease/fail-closed policy verified (including
  generation-bound productive lease/sender consumer after fix `b8abc8a8`);
  receiver confirmation runtime and authenticated ACK are
  `ORIGINAL_SCOPE_DEFERRED` and `BLOCKED_EXTERNAL` on a `michi-link` ACK
  contract. Not `VERIFIED`.
- **RTP06:** software session lifecycle verified; two-node physical playout and
  legitimate receiver ACK are `PHYSICAL_PENDING` / `BLOCKED_EXTERNAL`. Emulator
  or mocks cannot accredit it. Not `VERIFIED`.
- Next required external inputs: (1) a canonical ACK schema in `michi-link`
  (not invented here) and (2) two physical nodes with a conforming ReceiverLite
  implementation/audio path to execute the protocol in
  `SCI_PHYSICAL_VALIDATION_PROTOCOL.md`.
