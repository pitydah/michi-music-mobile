# SCI shared-files audit

Source: Git comparison from merge base `043a5178f58c4cd8db5724ccfbc8cb1fed979302`
to UI9 `ae66a4f8` and Mega Wave `50e046ac`. The exact intersection is **19**
paths (the earlier “17” historical count is superseded by this reconstruction).

Every current file is a custom union, not a byte-for-byte copy of either parent.

| # | Shared file | UI9 contract | Mega Wave contract | Current verdict |
|---:|---|---|---|---|
| 1 | `app/.../playback/PlaybackSessionManager.kt` | UI9 queue revision, exact occurrence, remote command fences, Home lease | USB/RTP handoff, receiver creation, remote snapshot, Home rebind | SEMANTICALLY_PRESERVED / COMPATIBLE_EXTENSION |
| 2 | `app/.../PlayerModule.kt` | UI9 services | MW Home trust/session/rebinder and RTP context | COMPATIBLE_EXTENSION |
| 3 | `app/.../remote/RemoteViewModel.kt` | UI9 remote control flow | Home-aware remote commands | SEMANTICALLY_PRESERVED |
| 4 | `app/.../ui/components/HeadphoneStudioSection.kt` | UI9 edit lease and revision | MW band-size coercion | SEMANTICALLY_PRESERVED |
| 5 | `app/.../ui/components/TrackActionMenu.kt` | UI9 owner/current-owner semantic dispatch | MW CUE import and artwork actions | COMPATIBLE_EXTENSION |
| 6 | `app/.../ui/screens/NowPlayingScreen.kt` | UI9 menu/playlist leases | MW CUE import action | COMPATIBLE_EXTENSION |
| 7 | `app/src/test/.../RemoteViewModelTest.kt` | UI9 remote view-model contracts | MW command expectations | SEMANTICALLY_PRESERVED |
| 8 | `data/.../cache/TrackDao.kt` | UI9 verified history queries | MW track/catalog queries | COMPATIBLE_EXTENSION |
| 9 | `michi-link-client/.../rtp/RtpAudioSender.kt` | UI9 owner fence and packet epoch | MW generation, metrics and overflow policy | SEMANTICALLY_PRESERVED |
| 10 | `player/build.gradle.kts` | UI9 test/source pins | MW source-pinned DSP and lab config | COMPATIBLE_EXTENSION |
| 11 | `player/.../AudioController.kt` | UI9 verified queue/transport | MW CUE program and DSP lifecycle | COMPATIBLE_EXTENSION |
| 12 | `player/.../HeadphoneProfileStore.kt` | UI9 edit revision | MW PEQ bank, crossfeed, OPRA, transient/SRC fields | SEMANTICALLY_PRESERVED |
| 13 | `player/.../LibraryProvider.kt` | UI9 catalog resolution and revalidation | MW verified CUE clip resolution | COMPATIBLE_EXTENSION |
| 14 | `player/.../MichiMediaLibrarySessionCallback.kt` | UI9 external queue authority | MW legacy media-key gate and CUE epoch | COMPATIBLE_EXTENSION |
| 15 | `player/.../MichiPlaybackService.kt` | UI9 local commit, history, session wrapper | MW DSP graph, renderer period, error skip, SAF restore | SEMANTICALLY_PRESERVED |
| 16 | `player/.../PlaybackMediaMetadata.kt` | UI9 catalog/index/cover extras | MW CUE physical extras and receipt | COMPATIBLE_EXTENSION |
| 17 | `player/.../PlaybackStateStore.kt` | UI9 identities and catalog revisions | MW CUE non-durable guard | SEMANTICALLY_PRESERVED |
| 18 | `player/.../PlayerController.kt` | UI9 pipeline and selection proof | MW USB/HAL, DSP, stall, error-skip | SEMANTICALLY_PRESERVED |
| 19 | `player/.../PlayerDependencies.kt` | UI9 playback dependencies | MW DSP/renderer registries | COMPATIBLE_EXTENSION |

## Method

- `git diff --name-only 043a5178..ae66a4f8` = 509 paths.
- `git diff --name-only 043a5178..50e046ac` = 662 paths.
- Intersection = 19 paths.
- Per-file byte comparison against both parents shows no current file is identical
  to either side; all are merged adaptations.

## High-risk verdicts

- **PlaybackSessionManager**: UI9 remote queue authority is the controlling
  authority; MW Home lease/rebind is retained for transport. Legacy command
  routes are explicit-capability gated.
- **MichiPlaybackService**: Mega Wave owns the DSP/renderer graph; UI9 owns local
  queue commit, history and session identity. The session exposes
  `UI9SessionPlayer`, and the error-skip fence now compares that exact wrapper.
- **AudioController**: UI9 verified queue is the command surface; CUE playback is
  installed through a non-playing commit and settled through the MediaSession gate.
- **PlayerController**: Mega Wave USB/HAL/stall machinery remains intact; UI9
  local queue admission now participates in the same Play authorization path.

No shared file was restored wholesale from history. No shared file is classified
as a functional regression on current evidence.
