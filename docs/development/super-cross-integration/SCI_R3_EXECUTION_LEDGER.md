# SCI-R3 execution ledger

Status: **IN PROGRESS — local automated gates green; exact-HEAD CI 9/9 for `d8d8d950`**

- Branch: `fix/sci-r1-unified-playback-authority`
- Baseline: `88bb0d256b5ca584ebb203ccff2557b2c20fc811`
- PR: #37, open draft, unmerged
- Annex: `SCI_R3_CRITERIOS_ORIGINALES.md`, SHA-256 `d6c72264275d74fd4eaf82cba76b0c26e3b944f683e9b8022a5b50d7849e1dc2`

## Closed in this wave

| ID | Contract | Evidence |
|---|---|---|
| MW-UI9-11 | Sensitive recovery refusal is no longer reported as success | `SensitivePlayOutcome`, truthful `LocalPlayAdmission`; real `PlayerController` RED run 0145, GREEN run 0146 |
| MW-UI9-12 | Authority is revalidated after observable Pause and before `setMediaItems` | `authorityLostAfterPauseNeverMutatesMediaItems`; run 0148 |
| MW-UI9-13 | `submit` origin is explicit through commit, transport and `AudioController` | signature propagation; run 0150 |
| MW-UI9-14 | External edit invalidation is proportional: active replacement/removal only | `replacingTheActiveOccurrenceInvalidatesManualStall`, `inertInsertionAfterTheActiveOccurrencePreservesRecoveryContext`; run 0155 |
| MW-UI9-15 | Composed MediaSession gate fails closed without authority bindings | `composedSessionWithoutAuthorityBindingsFailsClosed`, isolated direct-gate policy; run 0152 |

## Verification

| Gate | Result |
|---|---|
| `:player:testDebugUnitTest` | PASS run 0153, 18.7s |
| Targeted controller/queue/gate/external tests | PASS runs 0148, 0150, 0152, 0155 |
| `:player:testDebugUnitTest :app:testNormalDebugUnitTest :app:testFdroidDebugUnitTest` | PASS run 0156, 1564s |
| Player + app Normal/F-Droid lint + AndroidTest compile + metadata lint | PASS run 0157, 172s |
| `:data:testDebugUnitTest :michi-link-client:testDebugUnitTest` | PASS run 0158, UP-TO-DATE |
| Settings architecture gate | PASS |
| `git diff --check` | clean |

## Outstanding

Historical 75/44 adaptation classification, the 78/92/170 criterion matrix, the >=100 adversarial matrix, full external-CUE semantic matrix, API 31/32 instrumented execution, and physical H20/D5 certification are not complete. No completion or physical certification claim.
