# R27.81 — concrete independent MW2V/v3 producer (LabJack T7)

**Scope: non-listening independently limited fixture only. NOT a certified safety device, not a DAC driver, not a production authorization.** No equipment or calibration has been acquired or tested. The independent physical limiter and interlock must prevent unsafe output regardless of DAQ, host, Android or network failure. T7 is a DAQ, not a limiter. Do not connect headphones or speakers for this qualification. Do not infer attenuation from silence, a DAC register, or the phone's volume. No wiring, thresholds, calibration or key are supplied as defaults.

## Concrete transport

`wave2_tier2_t7_authority.py` is an alternate host endpoint for the existing `Wave2LoopbackVolumeInstrument` Android client. It uses LabJack's LJM Python API on Linux and cryptography for ECDSA P-256. No change to the Android challenge, signature or gate; no USB serial firmware required for this endpoint. Use a separately controlled local forwarding mechanism (not installed by the app). The server listens only on 127.0.0.1 at the reviewed provision port. Unlike the serial relay, this is an instrument-side signing process, and its private key must never leave the independently administered instrument host. No key in Git, app or relay. The code does not write a hardware register, change attenuation or issue Play.

Official API references reviewed: https://support.labjack.com/docs/opens-ljm-user-s-guide ; https://support.labjack.com/docs/ereadnames-ljm-user-s-guide ; https://support.labjack.com/docs/gethandleinfo-ljm-user-s-guide ; https://github.com/labjack/labjack-ljm-python/blob/master/Examples/Basic/eReadNames.py . The LJM runtime/wrapper and Python cryptography still need a reviewed dependency pin/license and installation; no download or execution performed here.

## Reviewed inputs (no templates containing fabricated measurements)

Existing nine-line Android provision plus independently reviewed SHA-256. Separate JSON with independently reviewed SHA-256, exact keys:

- `schema`: `Michi/Wave2/T7Fixture/v1`; `scope`: `NON_LISTENING_REVIEWED_FIXTURE`.
- `provision_sha256`, `calibration_id`: exact values of the reviewed provision.
- `serial`: actual numeric T7 serial; `firmware`: exact numeric firmware readback; `expires_unix`: independently established calibration expiration.
- `route_a`, `route_b`, `interlock_a`, `interlock_b`: each has `register`, `low_v`, `high_v`; six distinct AIN0..AIN13 across all channels, strict bounds in the configured calibrated domain. Four supervised analog windows must independently indicate the correct single physical route and limiter/interlock feedback. A short, disconnected sensor or other fault must be outside the acceptance window in a reviewed fixture; software cannot establish that wiring property.
- `left`, `right`: each has `register`, `low_v`, `high_v`, `db_per_v`, `intercept_db`, `uncertainty_db`. A reviewed transducer must measure the independent attenuator state in the same calibrated dB domain as the provision even with no audio playing. The affine calibration applies only over its verified range, includes total uncertainty, and cannot be derived from audio RMS/silence. Positive uncertainty is mandatory. No extrapolation.
- `analog_settings`: exact map keyed by all six AIN names, each containing `negative_ch`, `range_v`, `resolution_index`, `settling_us` (reviewed actual register values). The DAQ readback must match before and after both scans; no implicit settings are written. Register reference: https://support.labjack.com/docs/14-3-0-analog-inputs-t7-t-series-datasheet .
- Private P-256 PEM, regular owner-only file, public DER exactly matches the provision. Use isolated host and reviewed key custody; this file-based signer is not hardware-backed or a security certification. A production deployment may require a hardware signing key and trusted clock; neither is provided.

The process opens only the specified T7 serial over USB, verifies serial/firmware and connection type, takes two bounded read sets after the actual challenge, then rechecks identity. It accepts only two complete sets, four valid contact windows and worst upper bound across both attenuation sensors and scans at or below ceiling. The time budget is 650ms; LJM can block internally, but no late response is signed/returned. On any request/instrument error the process closes rather than reconnecting; the Android verifier rejects missing/stale responses. No prior response is reused. The signed bytes are the exact v3 challenge + observed upper dB bound + two booleans (verified); cryptography authenticates the claim, not the physical truth. The host's clock, calibration and sensor/fixture integrity are prerequisites. The six-channel sampling is sequential, not atomic; transient safety relies on the physical interlock, never on software polling.

## Gates before any activation

1. Independently review and materialize a fixed single-route, independently limited non-listening fixture. Verify sensor fault detection, calibration, serial/firmware identity, limiter behavior even on power/USB failure and host trust. Do not substitute fake fixtures or test keys.
2. Verify LJM configuration/range/sensor mapping and prohibit other processes from modifying the DAQ. Verify clock, expiry and real challenge/response within deadlines, reject tampered inputs. No auto-reconnect/retry.
3. Run integration gates on Android with actual release/readback/revocation and physical fixture. No listening use. The current `Wave2Tier2ProductionReleaseGate.approved()` remains false; approval cannot be accomplished by passing command line arguments.

This is a concrete producer implementation, not evidence that the required hardware exists, is safe or is deployed. DIAG04/05 remain C under the frozen requirement; DIAG07 remains P. D4/D5 NOT_RUN, distribution NO-GO. Synthetic regressions in `test_wave2_tier2_t7_authority.py` are prepared only and must never be interpreted as physical evidence.

## Read-only Android qualification (R27.82)

See `wave2_tier2_readonly_qualification.md` for the future host-to-Android run with a reviewed non-listening fixture. The optional qualification token restricts the producer to two distinct test-session challenges, then terminates. It does not approve distribution or authorize playback.
