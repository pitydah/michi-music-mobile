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
- `SignalTruthRtpSessionLedger` has no consumer. Its sender contract (session,
  generation, ssrc, packet count and the 3-second TTL) is implemented and used by
  `SignalTruthRtpSenderReceipt`; its authenticated receiver-ACK branch has no
  producer, so it is **not** preserved and not claimed. Recorded as
  INTENTIONAL_REPLACEMENT with that gap stated.
- `UI9PlaylistEditDialog` is only referenced by its own test. The three
  mutations it covered are shipped by `RenamePlaylistDialog`,
  `DeletePlaylistDialog` and `RemoveTrackFromPlaylistDialog` in
  `DialogComponents`, consumed by `PlaylistDetailScreen`. Recorded as
  INTENTIONAL_REPLACEMENT.

## Per-file reconciliation (INF-06)

`tools/sci_r3_adaptations.py` no longer classifies by diff or by module prefix.
For every one of the 119 memberships (75 UI9 + 44 Mega Wave, 101 physical paths)
`tools/sci_r3_adaptation_semantics.py` resolves, from the current sources:

1. **contract** — the file's public/internal top-level declarations; for Koin
   modules, the types it wires.
2. **consumer** — a real code usage (an unused import or a same-named type in
   another package does not count), walked backwards to a top-level
   `Application`/`Activity`/`Service`/`MediaLibraryService` class. The chain is
   stored hop by hop. A file whose only consumer is the host benchmark harness is
   marked `HOST_HARNESS` and is never described as entry-point reachable.
3. **assertion** — a test that uses a contract symbol (depth 1) or a producer
   that uses it (depth 2–3, marked `INDIRECT` with the producer named), whose
   executed methods appear as PASS in the module JUnit XML. Instrumented
   assertions are marked `COMPILED_ONLY`: the device run is not inferred from
   compilation. Skipped methods are listed and not claimed.

The JUnit index is bound to the tree by `junit_provenance`: a result directory
older than the newest Kotlin source of its module is stale and fails closed.
Results are written to `SCI_R3_ADAPTATION_MANIFEST.json` (`status`,
`semantic_reconciliation`, per-record `consumer`, `contract`, `assertion`,
`assertion_execution`, `limitation`). `python3 tools/sci_r3_adaptations.py
--check` exits non-zero while any record is unresolved.

Reconstructed membership note: the historical 75/44 file lists are not in the
repository. The deterministic reconstruction reproduces exactly 75 and 44
memberships and 18 shared physical paths; the historical denominator of 19
shared paths is retained only as history, not as a current count.

## Unverified

Nothing is sampled: a file is `UNVERIFIED` only when the reconciliation cannot
resolve its consumer or its assertion. In the current tree the only non-executed
assertions are the eight instrumented ones (`COMPILED_ONLY`, device required) and
the two documented replacements above.
