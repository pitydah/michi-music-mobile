# SCI-R3 KILLCRITIC findings

## MW-UI9-11 — false sensitive-play success
`admitLocalPlay` returned `PlaybackHandled` after calling a Unit recovery method that could reject without starting recovery or Play. Added `SensitivePlayOutcome` (`Dispatched`, `Handled`, `Rejected`, `Revoked`, `RecoveryPending(transactionId)`); sensitive admission now reports the real terminal result. Real-controller RED run 0145 failed on the old false success; GREEN run 0146 passed.

## MW-UI9-12 — post-Pause authority loss
Queue replacement could mutate items after Pause without a second output-authority preflight. `ui9InstallVerifiedQueue` now revalidates `preflightMutation()` and `current()` after Pause and before `setMediaItems`. `authorityLostAfterPauseNeverMutatesMediaItems` proves zero item mutations when authority is lost.

## MW-UI9-13 — implicit submit provenance
`submit` hardcoded `IN_APP_UI_BUTTON`. Origin is now an explicit parameter through `UI9LocalQueueCommit.submit`, `UI9LocalQueueTransport.submit` and `AudioController.submitSelection`; user selection and handoff preparation pass it explicitly.

## MW-UI9-14 — indiscriminate external edit invalidation
External replacement/removal invalidated recovery context even for inert insertion. `UI9ExternalQueueAuthority.edit` now invalidates only when the active occurrence is inside the replaced/removed range. Two tests cover active replacement and inert insertion.

## MW-UI9-15 — optional composed-session binding
A composed `UI9SessionPlayer` session could expose a gate without authority callbacks. The gate now requires both `legacyPlayAdmission` and `legacyPlayCurrent` for composed sessions and consumes denied/missing bindings; isolated direct-gate tests keep an explicit test-only policy.

## Residual
The full historical, 170-criterion, >=100-adversarial, external-CUE semantic and physical matrices remain incomplete. No `SCI_INTEGRATION_COMPLETE` or physical certification claim.
