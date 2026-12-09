# Mega Wave R5 — CUE MediaSession offline boundary

- `verify_mega_wave_cue_jvm.sh` executes the real production parser, planner, owner receipt policy and 28 JUnit-style JVM cases using tiny JUnit stubs.
- `verify_mega_wave_cue_session_jvm.sh` compiles the **production** `Wave2CueSessionFactory` against minimal Android Uri / Media3 / Track / playback-metadata **shape stubs** and executes 10 additional tests for clip boundaries, queue-entry UUIDs, local URI construction and rejected sources.
- `verify_mega_wave_integration.py` checks that `PlaybackSessionManager`, `AudioController`, `LibraryProvider`, `PlayerController` and MI evidence rules retain the R5 wiring.
- These checks are **not** Android SDK typechecks, a real Media3 service session test, CUE UI, gapless validation or codec certification. The release gate must run real `:player:testDebugUnitTest`, `:app:assembleNormalDebug`, `:app:assembleFdroidDebug`, lint, and API 31–36/device playback with USB detach/recovery.
- No action here reads audio files, scans content URIs, opens USB or grants Android permissions.
