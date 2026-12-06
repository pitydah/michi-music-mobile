# MS-PH10 Mobile — Physical Pairing Diagnostics

Obligation: B01–B04 / KR-07 / D-004. This procedure locates the first divergent
transition in a physical pairing attempt without exposing secrets and without
deleting user data.

## Stable log contract

- Tag: `MichiInterop` (single stable tag; no per-screen tags).
- Sink: allowlist-only structured event line. No free-form messages.
- Key order: `op`, `phase`, `modality`, `result`, `origin`, `epoch`, `method`,
  `path`, `status`, `code`, `durationMs`, `attempt`, `persistence`, `crypto`.
- Optional keys are omitted; the line never contains a PIN, token,
  `Authorization`, cookie, password, private key, QR payload, admin credential,
  or a full sensitive response body.
- `origin` is a pseudonym (`o_` + 12 hex chars of SHA-256), not a Michi ID.
- `path` has query/fragment removed and volatile segments replaced by `{id}`.
- `code` is an uppercase contract-style code or `INVALID_CODE`.
- Operation IDs are random per attempt; use them to group the transitions of one
  pairing attempt.

## Capture

```bash
# Terminal 1: clear old device logs, then capture only the stable tag
adb logcat -c
adb logcat -v threadtime -s MichiInterop > michi-pairing-$(date +%Y%m%d-%H%M%S).log

# Terminal 2: Micro Server / frozen lab logs, same wall-clock host
# Keep the server's own timestamps; do not rewrite them.
```

Start the capture before tapping "Vincular" / scanning the QR, and stop it after
the UI reaches a terminal state (approved, rejected, cancelled, or error).

## Expected phases per modality

Home membership:

1. `QR_RECEIVED`, `QR_VALIDATED`, `ANCHOR_REGISTERED`
2. `HOME_REQUEST_STARTED` → `HOME_REQUEST_SENT` (POST `/api/v1/home/enrollment/request`)
3. `RECONCILIATION` (GET `/api/v1/home/enrollment/{id}/status`)
4. `APPROVAL`, `MEMBERSHIP_VERIFIED`, `AUTHENTICATION`
5. `PROTECTED_OPERATION` once an authorized read is attempted

Separate PIN flow:

1. `PIN_START` (POST `/api/v1/pair/start`)
2. `PIN_CONFIRM` (POST `/api/v1/pair/confirm`)
3. `PERSISTENCE` with `persistence=SAVED` or `FAILED`

Shared:

- `REVOCATION` on trust removal.
- `CANCELLATION` when the local operation is cancelled.
- `ERROR` with a sanitized contract code on failure.

## First-divergence procedure

1. Identify the `op` of the failing attempt from the UI timestamp.
2. Confirm the last phase Mobile reached for that `op`.
3. Correlate by wall-clock timestamp with the server log for the same Michi ID
   (pseudonymized as `origin`) and the same contract path.
4. Classify the divergence:
   - no `HOME_REQUEST_SENT` and no server request: Mobile did not transmit;
   - `HOME_REQUEST_SENT` with a server rejection: inspect `status`/`code`;
   - server accepted but no `HOME_PERSISTED`/`APPROVAL`: inspect persistence and
     approval phases;
   - Mobile received approval but no `MEMBERSHIP_VERIFIED`: verification failure;
   - `AUTHENTICATION` failure: session or revocation boundary.
5. Capture only the relevant `op` lines plus the matching server lines. Redact
   anything outside the allowlist before attaching evidence.

## Correlating without a wire correlation ID

The Michi Link contract does not currently define a correlation header. Do not
invent one. Use:

- the Mobile operation ID for the local sequence;
- `origin` (pseudonymized identity) + method + sanitized path;
- the device and server wall-clock timestamps;
- the single outstanding request per source at a time (the client serializes
  enrollment operations).

Document the limitation in the evidence note; temporal correlation is weaker
than a contractual correlation ID.

## Safety rules

- Never attach the raw logcat to a report: filter to `MichiInterop` first.
- Never run `adb shell pm clear`, uninstall, or delete app data to "reset" a
  failed pairing. Use the in-app cancellation/revocation controls.
- If the log line count is zero, verify the tag filter and that the installed APK
  contains this build (the diagnostics were introduced with MS-PH10.3 Block B).
- A physical pass still requires the H20 matrix; a clean log is not a
  certification.

## Reproduce

```bash
adb logcat -v threadtime -s MichiInterop
```

Then repeat the same action from a known state: open Home trust, scan the QR,
press "Solicitar membresía", approve from the Home WebUI, and authenticate. The
sequence of `op` lines is the reproducible evidence.
