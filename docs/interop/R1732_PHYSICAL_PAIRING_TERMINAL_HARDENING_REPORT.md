# R1.7.3.2 — Physical Pairing Terminal Hardening (TH01–TH10)

## Status

- Verdict at implementation close: `R1732_PAIRING_TH01_CI_PASS_PENDING_PHYSICAL_RETEST`
- Branch: `fix/r1732-physical-pairing-recovery`
- Functional commit: `af706be8` — `feat(pairing): expose PIN as an explicit Home-safe alternative`
- Base: `6f420628` (CameraX/PIN recovery), master `983a28c5`
- PR: #36, draft, not merged
- Physical device: **BLOCKED_DEVICE** — `26dfb91d` absent from ADB

## TH02 — Home and PIN convergence

Home remains the recommended modality. A Home-capable Micro Server now exposes
an explicit PIN alternative without automatic degradation:

- preparation only reports the alternative and never starts a session;
- valid Home reuse/retry remains preferred;
- revoked Home and TLS failure never fall back to PIN;
- PIN does not create Home membership or AirCat authorization.

## TH03 — Capability negotiation

`ServerPinCapability` distinguishes `SUPPORTED`, `UNKNOWN`, `UNSUPPORTED` and
`CONTRACT_MISMATCH`.

- The definitive Micro Server currently yields `UNKNOWN` because
  `/api/v1/server/info` has no official `pair_start` capability flag.
- `UNKNOWN` is attemptable only after explicit user choice and never starts a
  session during discovery.
- Missing official capability flag: server backlog **SB-01**.

## TH04 — PIN session fencing

The PIN session is bound to:

- local identity, endpoint and pairing epoch;
- expected remote `michiId` when discovery supplies it;
- one canonical session id and one confirmation.

Stale, other-endpoint and other-server start responses are rejected without
publishing a session. Duplicate starts/confirms are refused. A blank PIN or a
missing session cannot reach `PAIRED`; connection is not declared from a token
alone.

## TH05 — Real PIN certification

- `R1732PinLabTest` PASS against
  `michi-micro-server:r1.7.3.2-3511ecbdec`: real `pair/start`, admin PIN read,
  wrong PIN rejected, correct PIN confirmed once, replay rejected, typed 429.
- Production-path lab test: **NOT_RUN** in this increment. The added
  `pairingClientFactory` seam enables it, but no new ViewModel lab execution was
  completed. This limitation is explicit and is not counted as PASS.

## TH06 — CameraX audit

Committed in `2a5f11e3`:

- CameraX bind/clear/unbind runs on the main executor;
- only scanner-owned `Preview`/`ImageAnalysis` are unbound;
- late provider callbacks and late frames are rejected;
- `ImageProxy` closes exactly once;
- analyzer/executor are released on disposal;
- camera errors are visible and manual entry remains available.

`QrScannerDeliveryTest` 6/6 and the scanner/dialog/decoder suites pass.

## TH08 — Tests, APK and security

- Targeted pairing/QR suites: **PASS**, run 0007, 11.8 s.
- Broad JVM regression core/data/player/Link/AirCat/app Normal: **PASS**, 89.2 s.
- All four APKs versionCode **941**, package `org.michimusic.mobile.debug`,
  signer `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- Normal and F-Droid contain no embedded CA.
- ZimaOS embeds physical CA `43f51795…`; frozen-lab embeds `71cb5fef…`.
- No trust-all, hostname bypass or SPKI disable was introduced.

### APK 941

Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | Size (bytes) | SHA-256 |
|---|---:|---|
| Normal | 264,177,198 | `f4de8ca6cb9accfb05fb373da51da7bc7860b513f9ce634810974eac9d50b737` |
| F-Droid | 259,321,120 | `2cd04823c91250d7f821cc36413eb28bbec99bf6b53be5e07b33cc325d892055` |
| ZimaOS-CA | 264,177,268 | `3cf4959edb0fdcdaf45e5b960c3d15dcfd75f16bee577a36ad6a3750e3a92f01` |
| Frozen-lab CA | 264,177,268 | `7939892cfa47ed2cd3b2dca1da528c0e14e5122efa77fdcbbd77d2a7f3b365cc` |

## TH09 — Documentation and history

- This report is the terminal hardening record.
- APK 938, 933 and all earlier artifacts remain preserved.
- H20 remains `PHYSICAL_VALIDATION_FAILED — PAIRING_DEFECTS_FOUND`.
- Add `PHYSICAL_RETEST_BLOCKED_DEVICE` for this increment.
- No H20 promotion from CameraX or JVM/lab evidence.

## Physical retest — BLOCKED_DEVICE

When `26dfb91d` is available, update-install preserving data:

```bash
adb -s 26dfb91d install -r build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-941.apk
```

Then execute: three successful scans, three cancellations, three reopenings,
one invalid scan, close-during-initialization, Home enrollment/approval/protected
operation, explicit PIN start/admin PIN/correct confirm, and confirm PIN does not
grant Home/AirCat. Do not uninstall or clear app data.

## Remaining limitations

1. Production ViewModel real-lab test not executed.
2. PIN-07/08/09/10/11/13/14 physical/lab edge coverage remains partial; only the
   LinkClient real lab cases above are counted as new PASS.
3. Home physical matrix remains blocked by device absence.
4. Final CI result must be recorded after the push; this document does not claim
   an unexecuted CI.
