# OMEGA R2.2 — QA Evidence (`docs/development/omega-r2-2/QA_EVIDENCE.md`)

- **Base SHA:** `e735edbad2edd9cfa3f0b803d992206dd02aa648` (OMEGA R2.1, CI `51874010151` 9/9 `success`)
- **Note:** All counts below are freshly collected from **OMEGA R2.2 final JUnit XMLs** (zero R2.1 counts copied).

## Fresh JVM Unit Test Matrix (final XML reports, `task-4548` + `buildSrc`)

| Suite / Module | XML Files | Tests | Passed | Failures | Errors | Skipped | XML Report Directory |
|---|---:|---:|---:|---:|---:|---:|---|
| `buildSrc` | 2 | 11 | 11 | 0 | 0 | 0 | `buildSrc/build/test-results/test/` |
| `:core` (debug) | 132 | 1,183 | 1,183 | 0 | 0 | 0 | `core/build/test-results/testDebugUnitTest/` |
| `:data` (debug) | 177 | 1,142 | 1,142 | 0 | 0 | 0 | `data/build/test-results/testDebugUnitTest/` |
| `:player` (debug) | 159 | 1,422 | 1,418 | 0 | 0 | 4 | `player/build/test-results/testDebugUnitTest/` |
| `:michi-link-client` (debug) | 58 | 373 | 371 | 0 | 0 | 2 | `michi-link-client/build/test-results/testDebugUnitTest/` |
| `:aircat-transfer` (debug) | 35 | 421 | 421 | 0 | 0 | 0 | `aircat-transfer/build/test-results/testDebugUnitTest/` |
| `:app` (Normal debug) | 679 | 5,281 | 5,271 | 0 | 0 | 10 | `app/build/test-results/testNormalDebugUnitTest/` |
| `:app` (F-Droid debug) | 679 | 5,281 | 5,271 | 0 | 0 | 10 | `app/build/test-results/testFdroidDebugUnitTest/` |
| **TOTAL JVM** | **1,921** | **15,114** | **15,088** | **0** | **0** | **26** | Final XMLs only (+51 vs R2.1, 0 new skips) |

## API 31 Instrumented Matrix (`SciR3Api31`, `animator_duration_scale=1.0`, headless)

| Suite | Environment | Tests | Passed | Failures | Errors | Skipped | Task |
|---|---|---:|---:|---:|---:|---:|---|
| `SignalTruthR26VisualMatrixTest` + `AeroWavyMotionInstrumentedTest` + `MiniPlayerHostNowPlayingIntegrationTest` | `SciR3Api31` (API 31, emulator — NOT physical phone) | 9 | 9 | 0 | 0 | 0 | `task-4567` |
| `DiagnosticsLibraryIntegrityUiTest` (real `AndroidKeyStore`, Compose, `readDiagnosticSnapshot()`, root-change stale invalidation) | `SciR3Api31` (API 31, emulator) | 1 | 1 | 0 | 0 | 0 | `task-4583` |
| **TOTAL API 31 Targeted** | — | **10** | **10** | **0** | **0** | **0** | `app/build/outputs/androidTest-results/connected/debug/flavors/normal/` |

## Static, Lint, Build & Security Gates

| Gate | Result | Notes |
|---|---|---|
| `:app:lintNormalDebug` | **0 errors** | 155 Warning, 38 Information (`app/build/reports/lint-results-normalDebug.xml`) |
| `:app:assembleNormalDebug` / `FdroidDebug` / `PlaystoreDebug` | **PASS** | `task-4548` (`BUILD SUCCESSFUL in 3m 25s`) |
| `:app:compileNormalDebugAndroidTestKotlin` / `assembleNormalDebugAndroidTest` / `compileFdroidDebugAndroidTestKotlin` | **PASS** | `task-4548` |
| `git diff e735edba -- data/schemas` | **0 lines** | Room v20 `20.json` and MichiDatabase v15 untouched |
| `git diff --check` | **PASS** | Zero whitespace errors |
| `python3 tools/check_settings_architecture.py` | **PASS** | Settings + genres/playlists single-owner verified |
| `python3 scripts/verify_mega_wave_integration.py` | **PASS** | R8 static wiring 12/12 PASS (Mega Wave 13 frozen) |
| `python3 -m unittest discover -s tools/atlas -p 'test_*.py'` | **25/25 OK** | Atlas verification intact |
| `actionlint .github/workflows/*.yml` | **PASS** | Zero workflow issues |
| `gitleaks dir` (30 R2.2 changed/added files, 804.46 KB) | **0 leaks** | Clean scan |

## Hardware / External / Authority Gaps (Explicitly NOT Passed by Emulator/JVM)

- `AOR_PHYSICAL_GO=BLOCKED_HARDWARE`: requires physical USB DAC hotplug/detach test.
- `MPX_PHYSICAL_GO=PENDING_PHYSICAL_RETEST`: requires physical phone touch verification on MiniPlayer/NowPlaying.
- `GHOST_PHONE_DIAG_GO=BLOCKED_HARDWARE`: requires inspecting the real phone's ghost/blue-cover track using `DiagnosticsScreen`.
- `ST_VISUAL_GO=VISUAL_REVIEW_PENDING`: final owner aesthetic sign-off for Signal Truth.
- `ARTFIX3_R4_LIVE_GO=BLOCKED_EXTERNAL`, `ATLAS_R4_EDITORIAL_GO=BLOCKED_AUTHORITY`, `QA06_POLICY_GO=BLOCKED_AUTHORITY`, `MEGA_WAVE_13=FROZEN`, `RELEASE_GO=NO_GO`.
