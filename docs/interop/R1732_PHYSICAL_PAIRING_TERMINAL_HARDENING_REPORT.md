# R1.7.3.2 — Physical Pairing Terminal Hardening (TH01–TH10)

## Status

- Verdict: `R1732_PAIRING_TH01_CI_PASS_PENDING_PHYSICAL_RETEST`
- Branch: `fix/r1732-physical-pairing-recovery`
- Final HEAD: `b8f51d9a` — UI lint fix on the terminal candidate
- Functional commit: `af706be8` — `feat(pairing): expose PIN as an explicit Home-safe alternative`
- Base: `6f420628` (CameraX/PIN recovery), master `983a28c5`
- Final CI: run `47586830998` on `b8f51d9a` — **9/9 PASS**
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
- All four APKs versionCode **943**, package `org.michimusic.mobile.debug`,
  signer `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
- The 943 artifacts were rebuilt from final HEAD `b8f51d9a`, after the UI lint
  fix. APK 941 is preserved as the pre-lint-fix historical artifact and is not
  the final candidate.
- Normal and F-Droid contain no embedded CA.
- ZimaOS embeds physical CA `43f51795…`; frozen-lab embeds `71cb5fef…`.
- No trust-all, hostname bypass or SPKI disable was introduced.

### APK 943

Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | Size (bytes) | SHA-256 |
|---|---:|---|
| Normal | 259,321,108 | `065c1ed73759ce5f0b828595c5c2afe52963142112425c91005caca0c6476406` |
| F-Droid | 259,321,120 | `5806af43a07d896bf313269327a4be550a6f7dae9356c2e7b69fd7f4c604cb68` |
| ZimaOS-CA | 260,158,276 | `32f17a95a0bb78955792cb34d8dd8e50698b83bdca852c25e1cacb0b95a9abcf` |
| Frozen-lab CA | 260,158,276 | `16209dcb9e4bbd2f2fe12209f4c4b1598f2167f9e7c77223df79ac765e812069` |

## TH09 — Documentation and history

- This report is the terminal hardening record.
- Final CI run `47586830998` on `b8f51d9a` passed all nine jobs (A–H and
  Quality Gate). The previous run `47584697089` failed Job A lint and is not
  counted as PASS.
- PR #36 is draft, MERGEABLE, and not merged.
- APK 941 is the preserved pre-lint-fix artifact; APK 943 is the final
  candidate for this HEAD. APK 938, 933 and all earlier artifacts remain
  preserved.
- H20 remains `PHYSICAL_VALIDATION_FAILED — PAIRING_DEFECTS_FOUND`.
- Add `PHYSICAL_RETEST_BLOCKED_DEVICE` for this increment.
- No H20 promotion from CameraX or JVM/lab evidence.

## Physical retest — BLOCKED_DEVICE

When `26dfb91d` is available, update-install preserving data:

```bash
adb -s 26dfb91d install -r build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-943.apk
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
4. Final CI is recorded above as an executed run on the exact HEAD; no
   unexecuted CI is claimed.
