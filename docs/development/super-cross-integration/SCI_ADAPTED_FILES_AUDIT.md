# SCI adapted-files audit

## Reconstructed inventory

Using `043a5178` as the common base:

| Set | Paths |
|---|---:|
| UI9-changed paths (`ae66a4f8`) | 509 |
| Mega Wave-changed paths (`50e046ac`) | 662 |
| Shared paths changed by both | 19 |
| UI9-only changed paths | 490 |
| Mega Wave-only changed paths | 643 |
| Union of changed paths | 1,152 |

The historical “75 UI9 adaptations / 44 MW adaptations” labels are retained as
project-history metadata only. They are not reproducible as an exact file list
from the Git refs above, so this audit uses the reconstructed union and treats the
historical labels as non-authoritative.

## Classification rules

- **SEMANTICALLY_PRESERVED** — both lineages’ contracts remain exercised in the
  current composition.
- **COMPATIBLE_EXTENSION** — one lineage adds capability without changing the
  other’s authority or safety contract.
- **INTENTIONAL_REPLACEMENT** — one implementation replaces another with a
  documented, tested contract; the replaced contract is not silently lost.
- **FUNCTIONAL_REGRESSION** — productive behavior or safety property is missing.
- **DISCONNECTED_IMPLEMENTATION** — code exists but has no productive consumer.
- **UNVERIFIED** — no current evidence sufficient for a verdict.

## High-risk sampled adaptations

| Area | Files | Verdict | Evidence |
|---|---|---|---|
| Local engine Play | `UI9LocalQueueCommit`, `UI9ObservedResume`, `UI9PreparedHandoff`, `PlayerController` | COMPATIBLE_EXTENSION | Non-consuming mutation preflight + final `admitLocalPlay`; denied-admission tests |
| MediaSession wrapper | `UI9SessionPlayer`, `Wave2MediaSessionPlayGatePlayer`, `MichiMediaLibrarySessionCallback`, `MichiPlaybackService` | SEMANTICALLY_PRESERVED | Declared gate binding; API matrix test; wrapper callback test |
| USB/HAL/stall | `PlayerController`, `UsbDacManager`, `Wave2ManualStallRetryPolicy` | SEMANTICALLY_PRESERVED | Existing policy tests; Play origin propagation |
| CUE | `LibraryProvider`, `AudioController`, `PlaybackStateStore`, `MichiMediaLibrarySessionCallback` | COMPATIBLE_EXTENSION | CUE identity and queue mutation tests |
| Remote authority | `PlaybackSessionManager`, `LinkClient`, `UI9RemoteObservation` | SEMANTICALLY_PRESERVED | MB4-R4 K45–K50 regression suites |
| DSP/Precision Sink | `MichiPlaybackService`, `AudioController`, `PlayerDependencies` | SEMANTICALLY_PRESERVED | DSP/renderer tests and lint |
| Signal Truth / Aero | `MichiPlaybackService`, `NowPlayingScreen`, `SignalTruth*` | SEMANTICALLY_PRESERVED | Signal Truth projector/coordinator tests |
| Persistence/SAF | `PlaybackStateStore`, `LibraryProvider`, `MichiPlaybackService` | SEMANTICALLY_PRESERVED | restore/identity/CUE non-durable tests |

## Known disconnected or replaced code

- `UI9PlaybackErrorPolicy.pauseOnCurrentPlaybackError` has no production call
  site. Mega Wave’s `Wave2ErrorSkipFence` path replaced the simple pause policy
  for service errors. This is recorded as **INTENTIONAL_REPLACEMENT**, not as a
  wired UI9 authority. A future cleanup may remove or re-wire the policy, but it
  must not be claimed as exercised.
- Legacy queue metadata that lacks versioned occurrences is admitted only when an
  endpoint explicitly advertises `LEGACY_QUEUE`; an empty DTO alone is not
  authority.

## Unverified

Files not sampled above remain `UNVERIFIED` until a line-level audit or a passing
targeted regression names their productive consumer. File presence alone is not a
verdict.
