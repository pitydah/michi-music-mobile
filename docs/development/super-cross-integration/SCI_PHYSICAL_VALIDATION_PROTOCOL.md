# SCI physical validation protocol

Automated tests cannot certify the following. This protocol is a required manual
gate for any claim beyond structural/automated integration.

## Devices and software

- Physical Android phone, minSdk 31 and a current API level.
- USB DAC with known capabilities, plus a second DAC with different quirks.
- Wired headset and Bluetooth headset (AVRCP).
- Michi ecosystem peer: Desktop Player or Micro Server with Home/AirCat.
- Physical CUE sheet + matching lossless file on device storage/SAF.

## Matrix

| Case | Expected observation |
|---|---|
| Local play/pause/stop | Audio starts/stops only after explicit gesture; no ghost play |
| USB detach during play | Playback pauses; no automatic speaker transfer |
| Explicit Play after USB detach | Authorized recovery only for explicit origin; visible route state truthful |
| Automatic focus/receiver resume | Must not unlock sensitive USB recovery |
| DAC swap A→B | Same musical selection, new route; no silent song change |
| DAC swap A→B→A | No stale authorization or stale prepared queue |
| Notification/AVRCP Play | Authorized; duplicate events do not double-play |
| Media button during USB recovery | Gate denies unauthorized recovery; no bypass |
| CUE program | Virtual track bounds preserved across skip/seek/restore |
| CUE + physical queue | CUE cannot be appended/reordered as physical rows |
| Remote handoff | Destination readback proves queue/occurrence before source pause |
| Process death restore | Restored queue and position truthful; no automatic sensitive Play |
| Signal Truth | Local evidence never attributed to remote host; no invented codec |
| Precision Sink/DSP | Applied route evidence and physical output agree |

## RTP05/RTP06 — two-node remote playout procedure

This procedure is required before RTP06 can leave `PHYSICAL_PENDING`, and
before RTP05 can claim receiver runtime confirmation. It is intentionally not
runnable from emulators or mocks.

### Required setup

- Sender node: Android phone with the candidate build, `minSdk 31+`, real
  speaker/headphone output disabled for remote playout verification, on the
  same Wi-Fi LAN as the receiver.
- Receiver node: a physical Michi Stream / ReceiverLite implementation whose
  version and capability response advertise `audio.transports=["rtp_udp"]`,
  `pcm_s16le`, the negotiated rate/bit depth/channels, `packet_ms=10`,
  `payload_type=97`, and a verified `stream_port` in `49152..65535`.
- Network: isolated test SSID/AP with no client isolation; record sender IPv4,
  receiver IPv4, Wi-Fi band/channel and AP model. Disable cellular data on the
  sender to force the Wi-Fi path.
- Fix and record: app commit SHA, receiver build/commit, Android version/API,
  device model/serial, audio route/DAC state, and exact time (UTC).

### Execution and evidence capture

1. Start the app in local playback, select the receiver, and capture the
   ReceiverLite `POST /api/v1/receiver-lite/session` request/response
   (`session_id`, `session_token` redacted in stored evidence, `lease_seconds`,
   `effective.transport/codec/sample_rate/bit_depth/channels/packet_ms/
   payload_type/ssrc/stream_port/volume`) and the sender UI's truth label
   ("salida física no confirmada" unless later confirmed by a legitimate ACK).
2. Capture network state with `adb shell dumpsys connectivity` / Wi-Fi SSID and
   sender/receiver IPv4 before playback, then start playback and record the
   receiver's session status (`GET /api/v1/receiver-lite/session`: `state`,
   `lease_remaining_ms`, `ssrc`, `packets_received`, `packets_rejected`,
   `packets_lost`, `underruns`) at 0 s, 5 s, 15 s and 30 s.
3. Verify ACK semantics only if the canonical `michi-link` contract supplies a
   legitimate, authenticated receiver ACK (session id, occurrence/generation,
   SSRC, freshness and HMAC/session-token authentication). Record the raw ACK
   and provenance; **do not** count UDP send success, `packets_received > 0`,
   `state=playing` or `isPlaying` as confirmed audible playout.
4. Exercise renegotiation/format change, pause/resume, network roam (same SSID
   → another AP/address), receiver lease expiry/revocation, sender cancel and
   teardown while recording session id, ownership generation, UI result and
   whether any stale ACK was accepted. A stale/replayed ACK must be rejected.
5. Capture receiver playout evidence: physical line-out/headphone recording or
   receiver logs showing decoded PCM/playout with timestamp correlation, plus
   an external camera/audio capture of the receiving device output. Record
   actual audible start/stop and any underrun/rejection.
6. Restore the sender to local output, destroy the receiver session, and verify
   the Wi-Fi lease is released (`dumpsys wifi`/app logs) with no residual lock.

### Acceptance conditions

- Session creation/effective parameters match the negotiated PCM format;
  sender shows remote active only after verified session identity/queue rules.
- Receiver status shows received packets without rejected/lost/underrun growth
  beyond the agreed test tolerance; physical audio output is observed only when
  the legitimate ACK/playout evidence supports it.
- Network change/outage causes safe pause/release (no silent failover or double
  audio); stale ACK or old generation is rejected; revocation/teardown clears
  the lease; no false "confirmed playout"/DAC claim appears without evidence.
- Both devices are restored cleanly. Store the raw logs, recordings, redacted
  requests/responses, commit SHAs and acceptance checklist in the physical
  evidence record; until executed, RTP06 remains `PHYSICAL_PENDING` and RTP05
  receiver confirmation remains `ORIGINAL_SCOPE_DEFERRED` / `BLOCKED_EXTERNAL`.

## Evidence capture

- Screen recording of route, elapsed position, and audible output.
- `adb logcat` with the app’s evidence tags.
- DAC/route identity from the OS audio settings.
- Photo/serial of the DAC and phone if the claim includes hardware certification.

## Prohibitions

- No emulator result is physical certification.
- No ACK or `isPlaying` flag is physical audible proof.
- No bit-perfect claim without a matching route and observed format.
- No Bluetooth codec claim without OS/AVRCP evidence.
- No H20/D5 certification without this protocol executed on real hardware.
