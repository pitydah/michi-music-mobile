# R27.83 — scope of qualification

The reviewed provisioning/measurement protocol below is retained for a non-listening
laboratory fixture. Ordinary HAL diagnosis uses AndroidTier2PlatformMixerPort.inspect
without this protocol; the UI does not open a provisioned production playback session.
Providing a calibration file disables non-debug variants. This is not a waiver of the
independent safety requirement, nor permission to enable playback by consent alone.

---

# Tier 2 instrument integration — protocol v3 (R27.79)

This is a candidate interface for an independently calibrated physical safety instrument. It is not a listening safety certification, a general-purpose DAC driver, or an instrument firmware. No real instrument, key, calibration or release approval is shipped. `Wave2Tier2ProductionReleaseGate.approved()` remains false. Existing debug-only injection APIs cannot authorize the production branch.

## Reviewed provision

The distributor must review the exact device/fixture, physical route verification and a hardware-limited, independent, calibrated attenuation chain. A signed assertion authenticates the instrument's statement, not its measurement accuracy. A device label, VID/PID, Android volume, USB Feature Unit register or silence cannot substitute for calibration. A physical interlock must remain fail-safe independent of software and of serial open/close or modem control lines. Do not use the bridge with a device whose safety depends on these lines or that can interpret challenge frames as control commands. Do not connect headphones or use an unreviewed setup for integration tests.

The externally reviewed provision is nine ASCII lines with terminal LF; fields are ordered, no extra lines or whitespace:

1. `Michi/Wave2/Tier2Provision/v1`
2. Explicit localhost port (1024–65535).
3. Calibration identifier (1–128 ASCII alphanumeric/period/underscore/hyphen).
4. Calibrated negative ceiling in signed Q8.8 units (not SPL); no default.
5. Canonical standard Base64 of the exact Android USB route address (not display name).
6. Exact PCM sample rate, 8000–384000.
7. Android integer encoding 2, 21 or 22.
8. Positional channel mask 4 or 12; no index mask.
9. Canonical standard Base64 of DER X.509 SubjectPublicKeyInfo for the instrument's P-256 public key.

Build inputs `michiTier2ProvisionFile` and `michiTier2ProvisionSha256` must be supplied together, with the SHA-256 independently reviewed. They are incompatible with `michiExclusiveLab` and native lossless experiment. Supplying them alone does not approve distribution or activate Tier 2. No private key belongs in Android or the host relay. Android must also obtain fresh matching runtime consent and revalidate the exact supported source profile. API 34–35 scope remains unchanged.

## Physical instrument transport

`wave2_tier2_instrument_bridge.py` is an optional Linux relay from localhost to a **real** supported USB CDC/serial instrument (115200 baud, 8 data bits, no parity, one stop bit). An operator supplies the explicit tty, VID, PID, serial, reviewed provision and digest; it verifies the USB parent, opened character device and enumeration identity before/after exchanges. It has no auto discovery, network listener outside localhost, private key, sample generator, fake sensor or volume command. A separately authorized instrument must actually implement this protocol. It is not included. Connecting the Android loopback to the host requires an independently configured local forwarding mechanism in a controlled integration environment; none is installed by the app.

The frame is `MW2V` (network-order uint32 magic 0x4d573256), network-order uint32 payload length, exact payload. The Android request uses Java DataOutput: writeUTF domain `Michi/Wave2/CalibratedVolume/v3`, int64 owner revision, writeUTF service session, int64 media epoch, int64 route generation, int32 Android device ID, writeUTF route address, writeUTF reviewed provision SHA-256, int32 sample rate, int32 encoding, int32 channel mask, int32 index mask, boolean BIT_PERFECT, writeUTF calibration ID, int64 IEEE754 binary64 safe ceiling, 32 bytes CSPRNG nonce. The instrument must independently validate the approved provision, verify the exact physical route and live attenuation after challenge reception, and reject unsafe/ambiguous conditions. The response payload is binary64 observed attenuation/volume in the same calibrated domain, byte 0/1 attenuation verified, byte 0/1 single physical USB route verified, uint16 DER ECDSA signature size, signature. SHA256withECDSA signs the entire original challenge payload followed by the binary64 and the two boolean bytes. No response is accepted without a correct fresh signature, exact provision/route/profile binding, valid independent safety assertions and level at or below the calibrated ceiling. No retry can revive expired evidence. v1/v2 are unchanged and cannot satisfy v3.

The transport timeout is 800 ms on Android, 650 ms at the host relay; cryptographic verification must finish within the existing 1000 ms budget. Instrument renewals use the existing controller worker and monotonic evidence expiration; physical limiting must not rely on these software timings. The relay never proves physical safety and cannot manufacture a valid reply. No playback is initiated by preflight or receipt verification. The existing stopped-owner transaction must separately release the ordinary output, acquire HAL and verify preference; a new human Play is required afterward.

## Alternate concrete producer (R27.81)

See `wave2_tier2_t7_authority.md` for the independent LabJack T7 non-listening fixture endpoint. This is a real LJM consumer and signature producer, not a supplied physical fixture or certification. It uses the existing Android v3 client directly, not the serial relay; the gate stays false.

## R28.00 — Native-lossless USB playout qualification (MW2P/v1)

The native FLAC/ALAC projection and the legacy exclusive laboratory build were mutually
exclusive. An explicitly separate debug-only build input `michiNativeUsbQualification=true`
requires `michiNativeLosslessRoot`, the precision sink and no `michiExclusiveLab` or reviewed
Tier2 provision. It does not grant distribution, ordinary USB admission, Tier2, automatic
Play or acoustic safety. A trusted operator must install both independent instrument
exchanges, bind the currently observed native source, and retain the existing volume
instrument and claimed UAC register ceiling. No real instrument, trust key, physical
calibration or firmware is provided. The combination is a qualification candidate, not
an ordinary listening path. The release gate remains false.

The `Wave2LoopbackPlayoutInstrument` client uses explicit separate localhost port,
network-order magic `MW2P` (0x4d573250), uint32 payload length, and exact payload.
It is a bounded one-request socket with no discovery, listener, default ports, trust
on first use or automatic forwarding. The request (maximum 4096 bytes) is Java
DataOutput: writeUTF `Michi/Wave2/IndependentUsbPlayout/v1`, int64 owner revision,
writeUTF service session, int64 media epoch, int64 route generation, int32 Android
route ID, writeUTF route address, writeUTF exact USB device key, int32 sample rate,
int32 channel count, writeUTF source encoding enum name, writeUTF source signature,
int32 wire subslot bytes, int32 service interval in microseconds, writeUTF per-lease
random UUID, int64 sequence (starts at one), then 32 bytes of CSPRNG nonce.

The independently connected instrument must verify this exact physical chain and
measure the cumulative number of played source-rate PCM frames **after** receiving
the challenge, relative to zero at the start of that lease. It must reject unknown
or ambiguous physical identity and cannot use Android playback position, USBFS OUT
completions, feedback, or nominal elapsed time as a substitute. Its response payload
is int64 nonnegative measured frames, uint16 signature length (8–128), DER ECDSA
signature. `SHA256withECDSA` signs the exact original challenge bytes followed by
network-order int64 frames. Initial position must be zero; no regression, replay,
clock interpolation or cross-lease reuse. The socket deadline is 180 ms and the
whole verification budget is 250 ms. Freshness is measured from challenge start,
expires after 1500 ms, and expiration during a refresh is terminal. The IO worker
renews; the renderer only reads the cached validated value, additionally bounded
by the host completion prefix. The stopped preflight check is separate from the
claimed-register/write authority. A lost clock revokes instead of falling back.

A signature authenticates the instrument assertion, not the physical measurement.
Host tests use ephemeral keys, simulated measurements, real loopback sockets and
controller doubles; Android/Gradle/NDK and DAC integration are NOT_RUN. A physical
measurement producer/firmware for the exact instrument is still needed. Native
qualification is one occurrence only; ordinary queue renewal, real instrument
support, and release approval remain separate obligations. Never use this with an
unreviewed listening chain or as a justification to remove the independent limiter.

## R28.01 — Explicit MW2P Linux transport

`wave2_usb_playout_bridge.py` is the separate localhost-to-USB-serial relay for MW2P/v1. It requires the reviewed tty, VID, PID, serial, port and SHA-256 of the exact canonical request prefix from the domain through the interval field inclusive (before the per-lease UUID). The operator must derive that digest from the actual reviewed Android route/session/PCM configuration using the DataOutput field encoding above; there is no trust-on-first-use scope, default port or key. ASCII IDs only in this relay; unsupported UTF is rejected. One process serves one UUID and consecutive sequences starting at 1; the initial counter must be zero, and subsequent counters cannot regress. Revalidate the open character device and USB parent before and after exchange. Local exchange budget 150 ms within Android's 180 ms socket budget, terminal on malformed data, timeout or identity loss. Do not reopen the serial device automatically. The independent instrument must perform physical verification, measure and sign; the relay preserves bytes and never signs or generates a counter. No physical firmware, physical evidence or distribution approval is supplied. Host forwarding to Android is operator-configured, as above.

## R28.08 — MW2P/v1 producer for a reviewed T7 source-consumption fixture

`wave2_usb_playout_t7_authority.py` is an alternative endpoint to the R28.01 serial
relay, directly compatible with the Android localhost MW2P client. It performs
actual read-only LJM command-response acquisition and signs the measured integer
counter. The relay is still available for independent serial instruments; neither
mode modifies the audio stream. The T7 is a DAQ, not the USB DAC, and this software
cannot make an arbitrary DAC expose its consumption events.

### Independent physical interface (review required; not supplied hardware)

- Dedicated non-listening instrumented DAC chain, physically limited independently
  of this software. At the point of **actual source-frame consumption after the
  DAC's playback FIFO**, an independently validated monitor must emit exactly one
  pulse per source-rate PCM frame. An ordinary I2S LRCLK or BCLK, USB packets,
  feedback, Android positions, nominal clock or accepted-but-buffered input frames
  are not that event. A real source frame whose data happen to be zero is still a
  source frame; generated idle/underrun/repeated frames must not increment it.
- DIO16 (CIO0): source-consumption pulse. DIO17 (CIO1): exactly one start pulse for
  the reviewed occurrence, before its first consumed frame. DIO18 (CIO2): latched
  fault pulse on any route discontinuity, reset, invalid source/clock/format,
  unexpected marker or independent interlock loss. A separate externally
  supervised healthy latch must fail on such events even if the T7 is disconnected.
  DIO0..3: active-low supervised route A, route B, independent interlock, healthy
  latch. Open, unpowered or ambiguous connections must not read as healthy. The
  actual fixture must enforce this and be electrically reviewed; this is a logical
  interface specification, not wiring instructions or a supplied circuit.
- Hardware counters on DIO16/17/18 must be enabled at index 7, with clocks 0/1/2
  and streaming disabled. Digital supervision lines are inputs with EF disabled.
  Start all three counters at zero while stopped before the first challenge.
  Operator must ensure the reviewed fixture is dedicated to this run, no resets,
  reconfiguration or competing writers during it. The producer never configures
  a counter or reads `READ_A_AND_RESET`. Vendor documentation warns that resetting
  can miss edges. No plain elapsed-time counter or simulated CLI mode.
- This scope assumes a source-rate, 1:1, instrumented DAC consumption interface;
  it cannot certify analog conversion, acoustic safety, sample values, or any
  unsupported DAC by inference. The external source-commit monitor and its
  calibration are **not supplied** in R28.08. Validate event semantics, exact
  start, no false increments during idle, zero PCM, pause, abort and disconnect,
  electrical integrity, rate limits and failure latching before using the endpoint.

Primary references: [T-Series high-speed counter](https://support.labjack.com/docs/13-2-8-high-speed-counter-t-series-datasheet)
(DIO16..19, EF index 7, command-response READ_A, hardware conflicts and reset caveat),
[Appendix A-2](https://support.labjack.com/docs/a-2-digital-i-o-t-series-datasheet)
(5 MHz hardware counter limit under specified electrical conditions),
[Advanced DIO](https://support.labjack.com/docs/13-9-advanced-dio-control),
[LJM reconnect callback](https://support.labjack.com/docs/registerdevicereconnectcallback-ljm-user-s-guide),
[Python wrapper](https://github.com/labjack/labjack-ljm-python/blob/master/labjack/ljm/ljm.py)
(inspection blob `0c960a52ed304baa31b9dcf88f2aa927cc8f8992`).

### Reviewed producer provision and operation

No default fixture, public/private key, calibration or start/arm command is shipped.
Create a reviewed JSON file with exactly these fields (types in parentheses):

- `schema` (string): `Michi/Wave2/T7PlayoutFixture/v1`;
  `scope` (string): `NON_LISTENING_SOURCE_COMMIT_REVIEWED`.
- `scope_sha256` (64 lowercase hex characters): the Android prefix digest, exact
  domain through service interval inclusive. Trusted in-process debug operator
  installs the native qualification instrument using the existing API, then
  invokes `Wave2ExclusiveLabAccess.nativeUsbPlayoutScopeSha256(sessionId)` on
  Main before claim. Export only this digest. It does not prepare/play and is
  null on stale/mismatched/revoked/claimed provision. Do not approve a digest
  observed on an unreviewed request. A fresh decoder observation is still required
  for the offer; if the observation expires, re-observe the same exact occurrence
  and verify the digest again, without weakening its freshness limit.
- `serial` (positive integer): LJM T7 serial; `firmware` (positive number): exact
  `FIRMWARE_VERSION` readback; `usb_path` (string): explicit Linux physical USB
  topology path; `vid`, `pid` (four lowercase hex characters each), `usb_serial`
  (string): exact sysfs USB identity. `fixture_id` (string): independently reviewed
  physical fixture identifier. No discovery, wildcard, or reconnect grant.
- `rate` (integer, 8000..384000): source rate for this exact digest; `expires_unix`
  (integer): expiration of reviewed fixture calibration; `port` (integer,
  1024..65535): explicitly forwarded localhost port distinct from MW2V.
- `public_der_b64` (string): canonical Base64 DER X.509 SPKI of the reviewed P-256
  signing key (same key pinned by Android). Private key only on the instrument
  host in an owner-only regular file. Key is never transmitted to Android.

Invoke only in the independently reviewed non-listening setup:
`python3 scripts/wave2_usb_playout_t7_authority.py --fixture <reviewed-json> --fixture-sha256 <reviewed-sha256> --private-key <owner-only-pem>`.
Requires vendor LJM and its Python wrapper plus `cryptography` on the separate
Linux instrument host. An explicitly configured local forwarding channel is still
required; no forwarding/discovery/public listener installed by this script.

The producer accepts one lease UUID and consecutive requests, with a nonzero
nonce and exact prefix/rate. Two fresh scans per challenge, both with verified
configuration and route/interlock; identity checked before and after each scan
and before response. It signs exact challenge + int64 source frame count using
P-256/SHA256. First response zero only if both physical observations are zero
with no start marker. Later responses require no fault, monotonic integer count,
0 or 1 monotonic start marker and no frames before start. A maximum 30-minute
run bounds 32-bit wrap; physical-rate upper envelope only rejects impossible
counts, never generates counts. Deadline 150 ms, lease freshness 1500 ms from
last challenge start. Expiry, reconnect callback, USB enumeration change,
configuration change, fault, counter regression, scope/sequence mismatch or
read/write timeout terminate the run; no reopen, reset or retry. LJM may attempt
internal reconnect, but a reconnect notification or changed enumeration makes the
lease unusable. A missing/late response must revoke the Android authority; the
physical safety interlock cannot depend on the response latency. Timing budget
and register availability must be measured on the reviewed device/firmware.

The independent volume instrument, live UAC register authority, exact renderer
identity, explicit human Play, host completion prefix bound and release NO-GO are
unchanged. This is actual producer **software** for one specified physical
interface, not certified playout or proof the instrument is available. Tests use
simulated DAQ, real socket framing and ephemeral P-256 keys; no LabJack, DAC,
Android integration, or physical measurement executed.

## R28.09 — Finite AD5545 reference and exact signed/host reconciliation

The new `scripts/wave2-source-commit-ref/` library implements a one-shot
non-listening reference DAC update monitor for RP2040/Pico SDK + AD5545. It is
not a complete USB audio device. Source packets must be supplied by a reviewed
UAC OUT endpoint with the same generation, stereo signed PCM16 LE, 8000 Hz;
a serialized device-side scheduler must drive one tick per 125 us frame.
USB receiver/descriptors, pacing/feedback, volume Feature Unit and physical
interlock/limiter circuit are not supplied. Do not connect listening loads.
The 256-frame FIFO accepts only real source frames; silence values received in
source PCM are valid, but no underrun filler is synthesized. Each word is
mapped to the bipolar offset-binary register by XOR 0x8000, then loaded as
18-bit MSB-first address+data (A=01, B=10). Separate sense inputs at the DAC
pins witness CS/CLK/SDI/LDAC, not the MCU output latch. START occurs once before
first LDAC; COMMIT occurs only after the observed low/high LDAC transition
updating both channels. A sticky fault inhibits further events, including
underrun, late cadence, wrong generation, count mismatch or lost interlock.
This witnesses the digital update interface, not internal DAC state, analog
settling, sample-value certification or a generic commercial DAC.

Fixture v2 uses the same reviewed v1 fields, except `schema` is
`Michi/Wave2/T7PlayoutFixture/v2`, `scope` is
`NON_LISTENING_AD5545_REFERENCE_REVIEWED`, `rate` is 8000 and an additional
integer `expected_frames` is required (1..14400000). Challenge geometry must
be stereo NATIVE_16_IN_32_LE with a 2-byte wire subslot. DIO4 is a supervised
active-low physical ARM input, EF disabled; DIO3 remains supervised healthy.
Use a reviewed electrical mapping between board active-high logical signals
and T7 input polarities. No default pin assignment or electrical schematic
is supplied. With external reset and analog inhibit held, initialize the
Pico adapter using an independently reviewed distinct pin map and then
release setup-safe only when the reviewed fixture is ready. Initialize the
monitor exactly once with the approved scope digest, device-side generation
and exact finite budget, identical to the reviewed producer configuration.
Two initial T7 reads must show zero counters and inactive ARM. Only after
successful Android zero preflight and preparation may a human physically
arm the board, then issue explicit Play. The arm is sticky for the run;
disarm, reconnection, unexpected count or fault invalidates authority. Poll
through the final signed measurement and retire the fixture. The monitor
finite budget is not an Android natural-EOS assertion. This provisioning is
manual and does not constitute a cryptographic device-side session handshake.
Physical timing (especially GPIO bit-bang overhead), pin-level supervision,
packet source integration, firmware build, DAC/DAQ calibration and electrical
safety remain unverified. No physical deployment is authorized.

For exact signed Android leases the verified integer frame count is now kept
until AudioOutput; require a valid live host ledger and reject signed counts
beyond the submitted contiguous prefix. A signed count ahead of the completed
prefix is held (no speculative credit) until the completion ledger corroborates
it, for at most 500 ms; regression, malformed receipts or revocation terminate.
Only the last corroborated signed count is visible to Signal Truth. The host
health validator is not used as a physical measurement source. Ordinary USB
remains independent of MW2P. The 500 ms policy needs validation on real hardware.

Media3 1.9.0 `DefaultAudioSink.hasAudioOutputPendingData` calls
`Util.durationUsToSampleCount`, which uses `RoundingMode.UP` (exact blobs
74c9298bbe5f1ecada1d8e1fced38575fe43c19f and
2bc8e3e7073f7205b18008d69ee16f337212bbad). Consequently floor(frames * 1000000 / rate)
is the inverse-compatible representation for the admitted positive rates below
1 MHz. Ceil on the forward conversion can falsely imply another frame. Both
signed and ordinary operational clock use the shared overflow-checked floor
conversion; the previous operational ceil is corrected. No extrapolation or
new authority is granted by rounding.

Primary references: [AD5545/AD5555 Rev I datasheet](https://www.analog.com/media/en/technical-documentation/data-sheets/AD5545_5555.pdf),
[Pico SDK hardware API](https://www.raspberrypi.com/documentation/pico-sdk/hardware.html),
[Media3 1.9.0 Util](https://github.com/androidx/media/blob/1.9.0/libraries/common/src/main/java/androidx/media3/common/util/Util.java),
[DefaultAudioSink](https://github.com/androidx/media/blob/1.9.0/libraries/exoplayer/src/main/java/androidx/media3/exoplayer/audio/DefaultAudioSink.java).
Host C tests exercise simulated GPIO; Python uses simulated DAQ, signed
challenges and sockets; JVM uses Android/Media3 stubs. None establish physical
playout. The RP2040 adapter is candidate source, not a built SDK image.
