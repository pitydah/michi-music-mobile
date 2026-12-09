# Branch Consolidation Matrix — Master Bunker 01

Updated 2026-12-08. Baseline `master` = `983a28c5b446bf9eb68f965bb25f5499e6114d9a`.

## Remote branches requiring reconciliation

| Branch | SHA | Ahead | Behind | Classification | Destination |
|---|---|---:|---:|---|---|
| `fix/r1732-physical-pairing-recovery` | `953c178c645f86eceb1dd44b7de27656d84556c3` | 42 | 0 | MERGE_REQUIRED | merged with `--no-ff` as `be8bd6c5` |
| `docs/killcritic-merge-closure` | `2d8c28ec74b63996ac8b71824610105f00482951` | 1 | 273 | DOCUMENTATION_ONLY | cherry-picked as `cc81b3e4` |
| `automation/runtime-ui-capture-20260720` | `255538224f192b20af8340915a63c676026ec867` | 18 | 834 | SELECTIVE_RECOVERY_REQUIRED | capture script + manual workflow adapted; obsolete compatibility/source patches not imported |
| `feature/playlists` | `58df2da16188daf5ca0eea7ce7f50104fdbd7f5d` | 14 | 783 | EQUIVALENT_ALREADY_INTEGRATED | playlist features and identity recovery already present in master; obsolete replay-gain patch superseded |
| `feature/playlists-audio-import` | `3eefc938188a110e7d217f41216cfb8f2a6f581e` | 1 | 784 | SUPERSEDED | modern `PlaylistsViewModel` and context-aware replay-gain already present |

## Excluded

| Branch | SHA | Ahead | Behind | State |
|---|---|---:|---:|---|
| `feat/mega-wave-integration` | `50e046ac4915cf4ff57cbe30b312af5672e0796d` | 3 | 67 | AUTHORIZED_FOR_INTEGRATION, retire after preservation verified |
| `feat/mega-wave-r28.18-baseline` | `fa1497f4fa197db50bd297e6cd2c93bc66a8a3c8` | 1 | 311 | AUTHORIZED_FOR_INTEGRATION, retire after preservation verified |
| PR #35 | — | — | — | untouched |

## Local branches with exclusive commits

These are not necessarily unpublished remote work; they are local refs whose tips are not in `master`. They must be inspected before any branch cleanup.

| Branch | Ahead | Behind | Status |
|---|---:|---:|---|
| `fix/mf-p1-recovery-resume` | 1 | 189 | EQUIVALENT_ALREADY_INTEGRATED (`--cherry-pick` empty) |
| `fix/mf01-mp4-sample-integrity` | 1 | 195 | EQUIVALENT_ALREADY_INTEGRATED |
| `fix/mf02-03-library-overlay` | 2 | 195 | EQUIVALENT_ALREADY_INTEGRATED |
| `fix/mf04-05-profiles-publication` | 2 | 195 | EQUIVALENT_ALREADY_INTEGRATED |
| `me11v-ux-corrective` | 1 | 278 | EQUIVALENT_ALREADY_INTEGRATED |
| `qa/ui2-r09-base` | 1 | 614 | EQUIVALENT_ALREADY_INTEGRATED |

## Already contained

The remaining 36 remote branches audited on 2026-12-08 are ancestors of `master` by ancestry. Ancestry alone does not prove current feature preservation; the protected-workstream verification in `MASTER_BASELINE_MANIFEST.md` and the post-merge adversarial audit cover that.

## Deletion policy

No branch is deleted by this consolidation. Mega Wave branches are owner-authorized for integration (2026-12-08) and will be retired only after full preservation is verified. Historical branches remain available for audit.
