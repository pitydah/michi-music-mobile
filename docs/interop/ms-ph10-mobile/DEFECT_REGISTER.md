# MS-PH10 Mobile — Defect Register

Severity: P0 blocking interoperability or security; P1 wrong authorization or
terminal wrong state; P2 incorrect recovery/UX or latent race; P3 polish.

Status: CONFIRMED (reproduced), HYPOTHESIS (under investigation),
FIXED (regression green, pending release evidence), VERIFIED (released and
independently rechecked), NOT_A_DEFECT (closed with rationale).

| ID | Sev | Status | Summary | Evidence | Acceptance |
|---|---|---|---|---|---|
| D-001 | P1 | FIXED, VERIFIED in 945 | Admin-cancelled PIN session (`404 PAIRING_NOT_FOUND`) was classified as generic ERROR, leaving a dead session retryable. Fixed in `7993ad5d`: code is now in the terminal EXPIRED set; session cleared. | `SyncViewModelTest.MM05`; `R1732PairingViewModelLabTest.test02` (production ViewModel + real server) | Cancelled session reaches terminal EXPIRED, no PAIRED, no retry with stale session |
| D-002 | P1 | HYPOTHESIS | Operator report: Mobile completes Home enrollment but Micro Server shows no pairing. Local anchor persistence is proven; the membership request is a distinct explicit step. Frozen-lab production flow now proves request→approve→verified membership→authenticated protected read; the physical K20.1 server still has no observed request. | Physical 2026-12-06: anchor persisted, `michi_link_registry_secure.xml` untouched, UI offers «Solicitar membresía». Frozen lab: `R1732HomeMembershipLabTest` 2/2 PASS. Physical server routes exist (422 on empty body) but no request was sent. | Pressing «Solicitar membresía» yields a server-visible pending request or a precise, actionable failure; UI never implies pairing completion before approval |
| D-003 | P2 | HYPOTHESIS | `HomeEnrollmentCoordinator.refreshEnrollment` resolves `pendingRequest(anchor)` before `validateAnchor(anchor)`, so an invalid anchor can surface `NO_PENDING_ENROLLMENT` instead of `INVALID_ANCHOR`. | Source order at lines ~178-183. | Error precedence is deterministic and covered by a unit test |
| D-004 | P2 | HYPOTHESIS | Pairing diagnostics are effectively absent (only StrictMode/camera noise). Correlated, secret-free events are needed to locate the first divergent transition between Mobile and server. | 11,865-line physical logcat contains no pairing events. | Structured events for phase transitions, HTTP method/path/status/duration, session pseudonym, identity/trust result; no secrets |
| D-005 | P2 | HYPOTHESIS | Home membership request failures may be shown only as a generic enrollment message; verify actionable copy and retry ability for TLS, identity, 401/403/404/409/429/5xx. | `AirCatExperienceContent` renders `enrollment.message`; mapping to be audited. | Every failure class has truthful copy and a safe retry/cancel path |
| D-006 | P2 | HYPOTHESIS | `awaitApproval` is bounded (15 × 2 s in the UI controller); after the cap it returns Pending with a generic message. Verify the user can resume polling without duplicate requests and that backgrounding does not lose state. | `MichiLinkTrustController.pollEnrollment`; `HomeEnrollmentCoordinator.awaitApproval`. | Background/foreground resume preserves pending request; no duplicate enrollment |
| D-007 | P3 | HYPOTHESIS | Discovery/selection may publish a peer derived from a stale SSE or LAN announcement without invalidating in-flight pairing for the previous endpoint. | Pending MP02/MP04 audit. | Stale endpoint cannot complete a pending pairing; epoch/fence test |
| D-008 | P1 | FIXED (tests green, pending release) | Home trust screen lost durable enrollment truth: `load()` never restored pending/approved membership, the controller is recreated per screen entry, and one `enrollment` slot overwrote states for other Home sources; follow-up actions fell back to the first source. | `MichiLinkTrustControllerTest` 18/18, four new restoration/isolation tests; package `devices.aircat.experience.*` 70/70; workflow `af2a78a753b1f166a4dfa2bcecabdd7c` | Pending request and approved membership survive controller recreation; each source keeps its own enrollment state; refresh/poll/authenticate target the requested source |
| D-009 | P2 | FIXED (tests green, pending release) | A server-confirmed pairing whose credential could not be persisted left the flow stuck in CONFIRMING_PAIRING with no error or callback. | `SyncViewModelTest.MM10`: `saveDevice` throws, flow becomes ERROR with actionable message, no PAIRED | Persistence failure is visible, terminal for that attempt, and never claims PAIRED |
| D-010 | P2 | FIXED (tests green, pending release) | Pairing a second server left `currentClient` on the old endpoint and leaked the replaced client; other replacement sites also overwrote without closing. | `SyncViewModelTest.MM11`: after pairing A then starting B, reflected active client baseUrl is B; `installClient` used in four sites | Active transport matches the server being paired; replaced clients are closed |

| D-011 | P1 | FIXED (tests green, pending release) | `/server/info` `features.pair_start_v1` was never read: true, false and absent all produced UNKNOWN, and an invalid declaration never produced CONTRACT_MISMATCH. `parseBool` also treated any non-empty string (including `"false"`) and any non-primitive as true, so `verifiedFeatures`/`effectiveTokenRefresh` could report capabilities the server did not enable. | `ServerInfoDto.featureDeclaration` tri-state + strict `parseBool`; `ServerPinCapabilityPolicy` maps ENABLED→SUPPORTED, DISABLED→UNSUPPORTED, ABSENT→UNKNOWN, INVALID→CONTRACT_MISMATCH; both `SyncViewModel` evaluations pass the declaration. Tests: `ServerPinCapabilityPolicyTest` 7/7; `ServerFeatureTruthTest` 6/6. | Declared true/false/absent/invalid map exactly; string `"false"`/`"yes"`/objects never enable a feature |

## Closed without defect

- SB-01 `pair_start_v1` absence is a contract gap, not a Mobile defect. Policy
  behavior is defined by `ServerPinCapabilityPolicy` and must remain UNKNOWN,
  never UNSUPPORTED. Tracked in the handoff.
- The server per-identity (4) and per-source (8) session caps are documented
  server behavior; the lab test design cancels sessions to exercise the HTTP
  limiter. Not a Mobile defect.

## Next audits

MP01 continues across SyncViewModel, LinkClient, persistence, QR scanner, SSE,
and Compose state. New findings are appended; no hypothesis is promoted without
reproduction evidence.

## C01 / KR-01 — Home enrollment cancellation isolation (P1)

Status: FIXED (tests green, pending exact-head CI). Root cause: every
enrollment operation used one global `enrollmentJob`; `CancelEnrollment` from
any source cancelled whatever operation owned it and cleared the primary
enrollment's busy flag. A cancelled coroutine could also publish a late outcome
over a newer source. Fix: an operation epoch plus `activeEnrollmentSource`
fences results; cancellation is a no-op unless the requested source owns the
active operation, and only that source's busy state is cleared. Evidence:
`MichiLinkTrustControllerTest` 21/21 (workflow run 0032).
