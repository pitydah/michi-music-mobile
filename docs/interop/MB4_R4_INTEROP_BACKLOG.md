# MB4-R4 interoperability backlog

Date: 2026-12-10
Baseline: `a9cf5b57e930edc4402b9176766914c351588c5b`

This backlog records residual, non-blocking interoperability debt after MB4-R4.
None of these items is a release blocker for the CI/static/emulator certification
described in `docs/development/MASTER_BUNKER_EVIDENCE.md`.

## Open items

| ID | Area | Debt | Why it is non-blocking | Next evidence |
|---|---|---|---|---|
| R4-IB-01 | Physical certification | No H20/D5 physical-hardware certification was performed. | The available environment is CI plus an API 36 emulator; physical stream/receiver hardware is absent. | Physical device run of the authorized matrix with the final APK. |
| R4-IB-02 | Release signing | Release APKs are unsigned because no owner keystore is available. | Debug APKs are V2-signed and installable; release signing is an owner-supplied release operation. | Owner-provided keystore and signed-release verification. |
| R4-IB-03 | Sync wizard transport | The sync wizard can still build a `ConnectionManager` client directly instead of resolving through the Home lease. | This path is not a playback-command authority; playback and queue mutations already use `currentClient`. | Route wizard transport through the Home authority and add a regression test. |
| R4-IB-04 | Legacy queue declaration | Legacy queue commands require the explicit `LEGACY_QUEUE` capability; endpoints without it fail closed. | Fail-closed is the intended contract; no production endpoint currently relies on an undeclared legacy queue. | Contract-level capability advertisement in the external server ecosystem, if legacy hosts remain supported. |
| R4-IB-05 | Instrumented renderer coverage | AeroMotion instrumented tests assert phase/palette observers, not full pixel-level renderer output. | The animation-state contract is covered; pixel parity is a visual-quality concern, not a protocol contract. | Golden-image or device screenshot suite on physical hardware. |
| R4-IB-06 | Bluetooth permission suppression | `Wave2PublicBluetoothProfileQuery` keeps one class-level `MissingPermission` suppression justified by `permitted()` and `SecurityException` handling. | The effective permission gate and failure path are covered by tests; removing the suppression would require a different API shape. | Re-audit if the Bluetooth query implementation changes. |

## Closed in MB4-R4

- Effective queue authority no longer downgrades to legacy after modern version,
  revision, or degraded evidence.
- Legacy handoff verifies the destination occurrence and exact index before
  sending Play or pausing the origin.
- Legacy Play Now, Remove, Repeat, and Seek are fenced before dispatch and after
  every suspension.
- ReceiverLite token writes are encapsulated; deletion requires the exact
  token and cannot clear a newer session.
- Playback and queue wire types reject malformed `queue_version` and
  `current_index` instead of manufacturing defaults or falling back.
