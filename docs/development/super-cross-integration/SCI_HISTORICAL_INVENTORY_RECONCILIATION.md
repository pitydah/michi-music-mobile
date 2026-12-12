# SCI historical inventory reconciliation

Status: **PARTIAL — Git facts verified; original UI9/Mega Wave criterion lists NOT_AVAILABLE**

## Verified refs

| Ref | Commit |
|---|---|
| UI9 original | `355454126f3a4a81b10e856c65af0e525c7e0800` |
| UI9 repaired | `0ccd8506fe552606420deb4debba3a526f70c5ab` |
| Common base | `043a5178f58c4cd8db5724ccfbc8cb1fed979302` |
| UI9 post-base master | `ae66a4f854d22ea62cb9dab92612fbdd0e5c0852` |
| Mega Wave R28.18 | `50e046ac4915cf4ff57cbe30b312af5672e0796d` |
| Mega Wave baseline | `fa1497f4fa197db50bd297e6cd2c93bc66a8a3c8` |
| Extra historical ref | `ac3e5b6e4a17979bb03380e9e7511bf56dc4c315` |
| SCI-R2 baseline | `8d14c26a520e5c9911be817b5f900f4d5d7e0fa7` |

## Verified Git counts

| Comparison | Paths |
|---|---:|
| `35545412..0ccd8506` (repaired UI9 delta) | 403 |
| `043a5178..ae66a4f8` (UI9 post-base) | 509 |
| `043a5178..50e046ac` (Mega Wave) | 662 |
| Shared UI9 repaired vs Mega Wave (`35545412..0ccd8506` ∩ `043a5178..50e046ac`) | 17 |
| Shared post-base UI9 vs Mega Wave (`043a5178..ae66a4f8` ∩ `043a5178..50e046ac`) | 19 |
| UI9/Mega Wave union at `043a5178` | 1152 (509 + 662 − 19) |
| SCI-R1 baseline delta `043a5178..8d14c26a` | 1203 |
| Current SCI-R2 branch delta `043a5178..871d31aa` | 1211 |
| Net growth beyond union | 59 paths (SCI-R1/SCI-R2 commits, docs, tests; not new historical features) |

## 17 shared paths (original UI9 ∩ Mega Wave)

```
app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt
app/src/main/java/org/michimusic/mobile/remote/RemoteViewModel.kt
app/src/main/java/org/michimusic/mobile/ui/components/HeadphoneStudioSection.kt
app/src/main/java/org/michimusic/mobile/ui/components/TrackActionMenu.kt
app/src/main/java/org/michimusic/mobile/ui/screens/NowPlayingScreen.kt
app/src/test/java/org/michimusic/mobile/remote/RemoteViewModelTest.kt
data/src/main/java/org/michimusic/data/cache/TrackDao.kt
michi-link-client/src/main/java/org/michimusic/link/rtp/RtpAudioSender.kt
player/src/main/java/org/michimusic/player/AudioController.kt
player/src/main/java/org/michimusic/player/HeadphoneProfileStore.kt
player/src/main/java/org/michimusic/player/LibraryProvider.kt
player/src/main/java/org/michimusic/player/MichiMediaLibrarySessionCallback.kt
player/src/main/java/org/michimusic/player/MichiPlaybackService.kt
player/src/main/java/org/michimusic/player/PlaybackMediaMetadata.kt
player/src/main/java/org/michimusic/player/PlaybackStateStore.kt
player/src/main/java/org/michimusic/player/PlayerController.kt
player/src/main/java/org/michimusic/player/PlayerDependencies.kt
```

## 19 shared paths post-base (adds two build/module paths)

The 17 above plus:

```
app/src/main/java/org/michimusic/mobile/PlayerModule.kt
player/build.gradle.kts
```

The 17/19 difference is explained by the post-base UI9 import adding
`PlayerModule` and the player Gradle configuration, not by a lost historical file.

## Historical route/criterion labels

The prior SCI-R1 inventory recorded UI9 403 routes (328 identical, 75 adapted;
68 TOUCH, 10 VIS) and Mega Wave 662 files (618 identical, 44 adapted; 92 criteria;
D2-S 95.9917%, D3-S 91.0583%, D2 92.7250%, D3 89.3917%). Those labels originate
from external historical documents and are not independently reconstructed from
this repository. The Google Docs referenced by the mandate
(`1rpWr3OcHl3vnRd2wvpPvWe1NUQ1260U6` and
`1i_DUtLv24fFXttW2HC0L1i-774nX3bxC`) were **NOT_AVAILABLE** in this environment.

## 170-row traceability status

`SCI_ORIGINAL_CRITERIA_TRACEABILITY.md` is **NOT COMPLETED**. The source lists
that define the 78 UI9 deliverables and 92 Mega Wave criteria are not present in
the repository, and inventing IDs or percentages would be false accreditation.
The verified aggregate path counts above remain authoritative structural
evidence. A future pass must import the original criterion tables from the owner
and map every ID to file/consumer/test/evidence before claiming a weighted
percentage.
