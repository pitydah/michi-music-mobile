# Master Baseline Manifest — Master Bunker 01 (historical)

Captured 2026-12-08 immediately after PR #36 integration and UI8 docs recovery. Hashes are SHA-256 of the working files at this baseline; MS-PH10.5 corrections will supersede them and must be recorded in the evidence file.

> **Superseded historical snapshot (2026-12-16).** This manifest records the MB-01 baseline only. Mega Wave was subsequently integrated into `master` (`394ba4d4`), and SCI-R3/ARTFIX3/Atlas converged at `fdb7fb11` and the following MASTER ONLY commits. The “Excluded” section below is historical and no longer describes current `master`.

## Repository identity

- Package: `org.michimusic.mobile`
- Canonical branch: `master`
- Baseline merge commit: `be8bd6c5b4af841924f772b620dbc61c565b3de7`
- UI8 docs cherry-pick: `cc81b3e4`
- Pre-consolidation backup tag: `backup/master-before-bunker-01`

## Protected implementation files

| SHA-256 | Path |
|---|---|
| `c03d658807d7731e1f6e266aae5489bdc4122e76053445554f696e5f51f00e50` | `app/src/main/java/org/michimusic/mobile/sync/SyncViewModel.kt` |
| `70bdab47b0243d3c2a017de09a74c123938267fd70b52f7a2b4ce6f01806cfff` | `app/src/main/java/org/michimusic/mobile/devices/home/HomeEnrollmentCoordinator.kt` |
| `cdcc09a4c32caeb6425e65ff3b07be9b87134f20b9c35e8bda89366870e27dc9` | `app/src/main/java/org/michimusic/mobile/devices/aircat/experience/MichiLinkTrustController.kt` |
| `756edd405d15922e896bc925319b3377b7a7e3f9f7c7967adc0e7f9e3a141501` | `app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt` |
| `ae5e54f7497e24ff23ea82c5e26431549d2ffa11de1b50c0f5fb845a3254afa4` | `michi-link-client/src/main/java/org/michimusic/link/PairedDeviceRegistry.kt` |
| `ee95125f0c8bb6465c117baaee84c959674d9520ff279b831548c4b3f7cb138d` | `michi-link-client/src/main/java/org/michimusic/link/identity/MichiIdentity.kt` |
| `e0edfdf7cdc4eda3a3e2dc2e186bc5e57b2f943c3e8a0075d0460eee9e3ff45d` | `app/src/main/java/org/michimusic/mobile/screens/PlaylistsViewModel.kt` |
| `2a825b434c7489be4d00cf24b033858109a8f347aefefe9930a81cb1bf50a090` | `data/src/main/java/org/michimusic/data/repository/LocalMediaRepository.kt` |

## Protected workstreams verified present

- Metadata Editor: recovery journal, exact index CAS, physical finalizer, SAF/Room paths.
- Artist Enrichment: identity, consent, persistence, artwork slots and recovery.
- Michi Intelligence / Kitty AI: module files and contracts retained.
- UI7/UI8/UI9: navigation, library, playlists, genres, cards, Now Playing and measured corrections retained.
- AirCat: A67/A71 experience, grant boundary, Home trust, transfers and recovery.
- Audio: Media3, local playback, queue, Signal Truth, outputs and sessions retained.
- Michi Control, Home, SSE, PairedDeviceRegistry, Room and persistence retained.

## Excluded

Mega Wave, PR #35 and R28.18 are not part of this manifest and must not appear in master diffs.

## Verification commands

```bash
git merge-base --is-ancestor backup/master-before-bunker-01^{commit} master
git diff --name-only master...origin/feat/mega-wave-integration | grep -E 'mega|wave|r28\.18' && exit 1
./gradlew test
./gradlew lint
```

The Android/Gradle commands must be run through the Chris Banes `gradle-run` lifecycle in agent sessions.
