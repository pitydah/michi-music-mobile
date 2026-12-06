# R1.7.3.2 Physical Pairing Recovery — Report

Status: `MOBILE_RECOVERY_CI_PASS_PENDING_PHYSICAL_RETEST`

> Terminal Hardening 01 supersedes this milestone. Final candidate: APK 943 from
> HEAD `b8f51d9a`, CI run `47586830998` 9/9 PASS. See
> `R1732_PHYSICAL_PAIRING_TERMINAL_HARDENING_REPORT.md`.

## Baseline

- Repository: `/home/cristian/michi-music-mobile`
- Branch: `fix/r1732-physical-pairing-recovery`
- Base master: `983a28c5b446bf9eb68f965bb25f5499e6114d9a`
- Functional fix commit: `2a5f11e3`
- T5/PR #34 integration preserved in ancestry.
- Micro Server: read-only `3511ecbdececd58ef68d1035aa75838cf807d1dd`
- Michi Link: read-only `c21692c8a47e6d141df8d3a26fed619a1cc531ff`

## Confirmed defects and corrections

### PH01/PH02 — CameraX crash

The physical log contains four `IllegalStateException: Not in application's main thread`
crashes at `QrCameraScanner.kt:76`. The analyzer thread called
`ProcessCameraProvider.unbindAll()` before the decoded payload reached the UI.

The fix replaces the shared `unbindAll()` with a per-scanner owning binding:

- one `Preview`, one `ImageAnalysis`, one analyzer executor and one release flag
  per scanner;
- `bindToLifecycle`, `clearAnalyzer` and `unbind(preview, analysis)` run on the
  main executor;
- the analyzer only offers the payload to `QrScannerDelivery`;
- `QrScannerDelivery` publishes on the main executor exactly once and rejects
  queued or future payloads after cancellation;
- the binding releases only its own use cases, never another CameraX consumer;
- initialization failure and bind failure produce an explicit manual-entry
  diagnostic instead of a silent black preview;
- `ImageProxy.close()` remains in `finally` exactly once.

Tests added:

- `QrScannerDeliveryTest`: 6 cases (single delivery, duplicate frames,
  cancellation before publication, cancelled sessions, release-before-callback,
  blank payload).
- Existing `QrScannerDialogTest` and `QrDecoderTest` remain green.

Physical retest: **NOT RUN** — the authorized phone disappeared from ADB before
install. The APK is prepared for that retest.

### PH03/PH04 — SERVER_CODE PIN

The frozen R1.7.3.2 contract has a public `POST /api/v1/pair/start` with an
Ed25519 challenge; the PIN is held for authorized HTTPS administration and is
never returned by `pair/start`.

Mobile still contained the R1.7.2 restriction that converted every
`SERVER_CODE` Micro Server into `LEGACY_ADMIN_QR` and never called the
canonical start. The canonical `beginChallengePairing` engine already existed.

Corrections:

- `ServerPinCapabilityPolicy` recognizes the definitive combination
  `service=michi-micro-server`, `api_version=v1`, `auth.strategy=SERVER_CODE`.
  `/server/info` has no dedicated pairing-start flag; the runtime result and
  the legacy QR option remain the fallback. This contract gap is recorded in
  the server backlog.
- `preparePairingDetailed` now returns `PairingNextAction.SERVER_PIN` without
  opening a session.
- `beginServerPinPairing` opens exactly one canonical session after the human
  explicitly chooses PIN.
- `confirmPairing` for `SERVER_CODE` confirms that canonical session; it never
  invents a PIN and never falls back to a weaker protocol.
- The PIN dialog appears only after a valid session exists. Devices and Sync
  screens offer an explicit choice between PIN and legacy admin QR.
- Home-capable servers are still routed to Home before any PIN decision.

### PH05 — Home enrollment

The Home classifier, coordinator, persistence and lease code were not
rewritten. The QR payload now reaches them on the main thread. Existing Home
tests and T5 guarantees remain part of the regression.

Home physical retest: **NOT RUN** — same device availability blocker.

### PH06 — TLS and physical CA

- Expected PEM SHA-256: `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`
  — matched.
- DER SHA-256: `3d595303a8183e11d4f6e17f7c7086075bd99b2c226bce8ee0477cc16310d8a4`
  — matched.
- ZimaOS-CA APK embeds exactly that CA.
- Plain Normal and F-Droid APKs contain no `res/raw/michi_lab_ca.pem`.
- No trust-all manager, hostname bypass or SPKI disable was introduced.

## Executed evidence

| Evidence | Result |
|---|---|
| `QrScannerDeliveryTest` | PASS 6/6 |
| `ServerPinCapabilityPolicyTest` | PASS 3/3 |
| `SyncViewModelTest` | PASS 39/39 |
| `QrScannerDialogTest`, `QrDecoderTest`, `PairingFlowStatusCardTest` | PASS |
| `R1732PinLabTest` against Micro `3511ecbd` | PASS: real pair/start, admin PIN read, wrong PIN rejected, correct PIN confirmed once, replay rejected, rate limit typed |
| Full JVM regression core/data/player/link/AirCat/app Normal | PASS, 227 s |
| Normal androidTest source compilation | PASS |
| APK 938 four variants | BUILT, signer `ffc9339e…b1fcf` |
| CI integral on `5efb312e` | PASS 9/9 — run `47538405438` |
| Physical install and CameraX/Home/PIN scenarios | NOT RUN — phone disconnected from ADB |

## H20 status

`PHYSICAL_VALIDATION_FAILED — PAIRING_DEFECTS_FOUND`

The CameraX defect has a code fix and unit evidence, but H20 is not promoted:
three successful scans, cancellations, reopenings, Home enrollment and PIN
confirmation on the physical phone have not been re-executed after the fix.
