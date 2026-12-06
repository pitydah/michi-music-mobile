# R1.7.3.2 — Physical Pairing Terminal Hardening (TH01–TH10)

## Status

- Verdict: `R1732_PAIRING_TH01_HARDWARE_INDEPENDENT_CLOSED_PHYSICAL_RETEST_BLOCKED`
- Branch: `fix/r1732-physical-pairing-recovery`
- Certified functional HEAD: `7993ad5d` — cancelled-session terminal mapping and
  production-path lab suite
- Previous terminal candidate: `b8f51d9a`, preserved as APK 943
- Base: `6f420628` (CameraX/PIN recovery), master `983a28c5`
- Final CI: run `47600298452` on `7993ad5d` — **9/9 PASS**
- PR: #36, draft, not merged
- Physical device: **BLOCKED_DEVICE** — `26dfb91d` absent from ADB
- APK: **945** (natural versionCode at `7993ad5d`), four variants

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
  `michi-micro-server:r1.7.3.2-3511ecbdec` (historical evidence, preserved):
  real `pair/start`, admin PIN read, wrong PIN rejected, correct PIN confirmed
  once, replay rejected, typed 429.
- `R1732PairingViewModelLabTest` **6/6 PASS** against the same frozen image.
  It drives the production `SyncViewModel` canonical PIN path through the real
  `LinkClient.createForTest` transport (private CA + SPKI pin), a real Ed25519
  identity and a real admin PIN read. This closes production-path TH05 and
  PIN-07/08/09/10/11/13/14 at the hardware-independent level:
  - wrong PIN produces `REJECTED`; the correct PIN produces `PAIRED`; the saved
    device carries the server `michiId`, public key, `SERVER_CODE`, token and
    paired client id; a protected read succeeds; admin revocation is respected.
  - an expired session and an administratively cancelled session both become
    terminal `EXPIRED`; two identities stay isolated; the exact nonce replay is
    rejected; the start limiter admits ten operations and types the eleventh.
- Defect fixed in `7993ad5d`: the server reports an administratively cancelled
  session as `404 PAIRING_NOT_FOUND`. The ViewModel previously mapped it to a
  generic `ERROR` and kept the dead session. It now maps it to terminal
  `EXPIRED`, clears the session and requires a new pairing start.
  `SyncViewModelTest` covers the mapping (43/43 PASS).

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
- `SyncViewModelTest`: **43/43 PASS**, including the cancelled-session mapping.
- `R1732PairingViewModelLabTest`: **6/6 PASS**, run 0006, 676.6 s, against the
  frozen lab. The suite skips when the lab properties are absent, so CI does not
  depend on the lab.
- Broad JVM regression core/data/player/Link/AirCat/app Normal: **PASS**,
  89.2 s (historical, preserved).
- All four APKs versionCode **945**, package `org.michimusic.mobile.debug`,
  signer `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- The 945 artifacts were built from `7993ad5d`. APK 943 (previous terminal
  candidate) and APK 941 (pre-lint-fix) are preserved.
- Normal and F-Droid contain no embedded CA.
- ZimaOS embeds physical CA `43f51795…`; frozen-lab embeds `71cb5fef…`.
- No trust-all, hostname bypass or SPKI disable was introduced.

### APK 945

Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | Size (bytes) | SHA-256 |
|---|---:|---|
| Normal | 259,321,108 | `345b4c90504e7f8796ef72ab28b7a4d72317dd9992822f19dc4dbaecfdf13ff8` |
| F-Droid | 259,321,120 | `1ae008863d3a579be25e7fcee48934d8083448b464b28a98bdbd0f9fb5458f48` |
| ZimaOS-CA | 260,158,276 | `5f7ef40a38a2f02df494414824262ff52887618828edf5ed59c2d87be41883ba` |
| Frozen-lab CA | 260,158,276 | `22dfb1b485b6e7b98abeb571c08f32ec2361f65186b06adb2c5c3eb0fbbc780c` |

APK 943 remains available with the hashes recorded in
`R1732_PHYSICAL_PAIRING_APK_DELIVERY.md`.

## TH09 — Documentation and history

- This report is the terminal hardening record.
- Final functional CI run `47600298452` on `7993ad5d` passed all nine jobs
  (A–H and Quality Gate).
- The previous functional CI run `47586830998` on `b8f51d9a` passed 9/9 for the
  prior candidate; run `47584697089` failed Job A lint and is not counted as
  PASS.
- PR #36 is draft, MERGEABLE, and not merged.
- APK 945 is the candidate for this HEAD; APK 943, 941, 938, 933 and all earlier
  artifacts remain preserved.
- H20 remains `PHYSICAL_VALIDATION_FAILED — PAIRING_DEFECTS_FOUND`.
- Add `PHYSICAL_RETEST_BLOCKED_DEVICE` for this increment.
- No H20 promotion from CameraX or JVM/lab evidence.

## Physical retest — BLOCKED_DEVICE

When `26dfb91d` is available, update-install preserving data:

```bash
adb -s 26dfb91d install -r build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-945.apk
```

Then execute: three successful scans, three cancellations, three reopenings,
one invalid scan, close-during-initialization, Home enrollment/approval/protected
operation, explicit PIN start/admin PIN/correct confirm, and confirm PIN does not
grant Home/AirCat. Do not uninstall or clear app data.

## Remaining limitations

1. Physical install, scans, cancellations/reopenings and the PIN confirmation on
   the real phone are still **BLOCKED_DEVICE**: `26dfb91d` is absent from ADB.
   PIN-08 is proven at the production-flow level (admin cancellation), not as a
   physical UI cancellation.
2. The Home physical matrix remains blocked by device absence.
3. H20 is not promoted; no physical validation is claimed.
4. The lab suites require the frozen lab properties and are skipped otherwise.
   No unexecuted CI is claimed: the recorded runs are the completed exact-HEAD
   runs above.
