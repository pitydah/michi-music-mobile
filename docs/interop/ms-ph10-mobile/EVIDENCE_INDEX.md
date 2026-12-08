# MS-PH10 Mobile — Evidence Index

All paths are repository-relative unless absolute. Never store secrets.

## Git / CI

| Evidence | Value |
|---|---|
| Sprint baseline HEAD | `cef2f985f9c66062122bc6d8f1538c1b7bb5dc7c` |
| Functional baseline | `7993ad5d4a8a52e912aa6024445c4d2aad518cba` |
| D-008 functional HEAD | `2e6e7872694bc3492e3d69f1a887d9e07904d629` |
| D-008 CI | run `47683167848` on `2e6e7872`; Job B failed before tests on Maven Central HTTP 429; rerun pending |
| Home lab CI | run `47684103577` on `481ffb2e` (Home membership lab); exact-head result pending |
| D-009/D-010 local | workflow `af2a78a753b1f166a4dfa2bcecabdd7c` run 0011; `SyncViewModelTest` 45/45 |
| Functional CI (945) | run `47600298452`, 9/9 PASS on `7993ad5d` |
| Docs CI (945) | run `47601776353`, 9/9 PASS on `cef2f985` |
| PR #36 | OPEN, draft, MERGEABLE, base master, not merged |

## Tests

| Evidence | Path / value |
|---|---|
| Production ViewModel lab | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.sync.R1732PairingViewModelLabTest.xml` (6 tests, 0 failures, 676.6 s) |
| ViewModel unit suite | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.sync.SyncViewModelTest.xml` (45 tests; `MM10`/`MM11` added by D-009/D-010) |
| Home trust controller suite | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.devices.aircat.experience.MichiLinkTrustControllerTest.xml` (18 tests, workflow `af2a78a753b1f166a4dfa2bcecabdd7c`) |
| Home membership lab | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.devices.home.R1732HomeMembershipLabTest.xml` (2 tests, 0 failures, 2.2 s, same workflow) |
| Lab properties | `/tmp/opencode/michi071/lab.properties` (contains secret admin token; never commit) |
| Lab CA | `/tmp/r1732-lab-20261205T154051Z-dc39fc46-23c1r6ge/ca.crt` |
| Frozen lab container | `michi-r1732-lab-20261205T154051Z-dc39fc46`, image `michi-micro-server:r1.7.3.2-3511ecbdec` |

## APK 950

Directory `build/verification/r1732-physical-pairing-terminal/`.

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-950.apk` | 260,158,022 | `12f8bc1dd6a666c0cdf96822f480784ad9d0622face494db0d9afca35bd56bf7` |
| F-Droid | `app-fdroid-debug-950.apk` | 259,321,120 | `782788454c81899319d9d06663b33b09e8a8f42c1b87d3b8e9dfb37e7de24b7d` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-950.apk` | 260,158,276 | `a0d62399eec84286f5e9e54f23dda2256f321e30feb3e5d272ff8d02f23c2270` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-950.apk` | 260,158,276 | `8eafbe5f3ab068ea94499d69565599cd116f6126e43ba1f98b2ebe3992899ee1` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
Embedded CA PEM: ZimaOS `43f51795…`, frozen lab `71cb5fef…`.
Build: gradle workflow `af2a78a753b1f166a4dfa2bcecabdd7c` runs 0012–0017.
No standard variant contains a CA PEM.

## APK 967 (MS-PH10.3)

Directory `build/verification/ms-ph103-967/`.
Source HEAD `4257549c`, functional code `2cc0f07d`, natural versionCode 967.

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-967.apk` | 264,257,958 | `aa5f75cafc2dee0f219db26658f5193e2a494a19ebe571a247851f8678993d3a` |
| F-Droid | `app-fdroid-debug-967.apk` | 259,419,424 | `9bfbeba3cea53fc2f5d2e07ab2e4b3dc95a13946d5487b633c9a8ca79b345279` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-967.apk` | 264,258,028 | `2cf017e790478f5827d2f5c1c1fe1bd3a5e28f48d9853d8aa04edc884660bbeb` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-967.apk` | 264,258,028 | `50241b5d7b847a86983666325a6688fa323fd87bb1b2e233664c3a335d6f170b` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
for all four. Embedded CA PEM: ZimaOS
`43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`, frozen lab
`71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164`; Normal and
F-Droid contain no CA PEM. Build runs 0024–0029, workflow
`c784510de5d156567dfb041ecbc0de7d`.

## APK 976 (MS-PH10.4)

Directory `build/verification/ms-ph104-976/`.
Source HEAD `27e479ab`, functional code `2e6cce12`, natural versionCode 976.
Exact-HEAD CI run `47948051366` on `27e479ab`: all nine jobs success
(Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build F-Droid,
Instrumented API 36, UI7 Release Gate, Quality Gate).

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-976.apk` | 264,274,342 | `0ba684b4c3e3a2c377796a76a47a09afe2162b069495b78fc49f63fb8aacfe19` |
| F-Droid | `app-fdroid-debug-976.apk` | 259,419,424 | `c4b7e0384bd7d744d0c53a3f2a0bbc0d97f593ca54d7b54b6cbaadde4a5a9dc7` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-976.apk` | 264,274,412 | `d5362861f88a989c3a367caa0f09f828179b7e4aa6bda7f047762ef5d0d541b9` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-976.apk` | 264,274,412 | `6f3ced4b8da935d4f2d9b92185f43b9d6d457a61e609eec00de463e1eeb59d44` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
for all four. Normal and F-Droid contain no CA PEM; the CA variants embed
ZimaOS `43f51795…1438` and frozen lab `71cb5fef…1164` respectively.
Build runs 0020–0024, workflow `7038d466b88d628faa337bba7dea027b`.

## APK 952

Directory `build/verification/r1732-physical-pairing-terminal/`.
Functional commit `7208745f068d7c4776c453f4b8a02e830aeb752a`, natural versionCode 952.

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-952.apk` | 260,174,406 | `25cdc6af519678a78d3b60b8ab6189f57871aee61c25c87207d546b9535e2751` |
| F-Droid | `app-fdroid-debug-952.apk` | 259,321,120 | `b2a75501fb2b1f69a3963176731ff774779c8e99822424154c8106e267919359` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-952.apk` | 260,174,660 | `bd0957777c55de3b9b42d6165e1b2f3498c716649336a49701a704696d499d55` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-952.apk` | 260,174,660 | `c9aae6b86ea9a9c61ec7d05aaa6fcd9444817ff95b8d5c99ddf6dee71785264e` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
Embedded CA PEM: ZimaOS `43f51795…1438`, frozen lab `71cb5fef…1164`.
Build runs 0026–0029, workflow `af2a78a753b1f166a4dfa2bcecabdd7c`.

## APK 947 (historical) (historical)

Directory `build/verification/r1732-physical-pairing-terminal/`.

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-947.apk` | 259,321,108 | `76bc4200962955ad5ee775b625e9c41cb02bef29f9a22579a9ca3775d7775c80` |
| F-Droid | `app-fdroid-debug-947.apk` | 259,321,120 | `33e164bb0081267fbce897a9840dfd934b98777b904d7f47c4c1fc08710941f7` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-947.apk` | 260,158,276 | `66d7b9c349308619b630763e239788075a29c85af127b66e7b1624faad86b4a4` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-947.apk` | 260,158,276 | `7f7db85e6f715f76ff9a82862529ae2a4fe6f4d63f0f217c93bb5266ddaabee7` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
Embedded CA PEM: ZimaOS `43f51795…`, frozen lab `71cb5fef…`.
Build: gradle workflow `af2a78a753b1f166a4dfa2bcecabdd7c` runs 0004–0007.

## APK 945 (historical)

Directory `build/verification/r1732-physical-pairing-terminal/`.

| Variant | File | Bytes | SHA-256 |
|---|---|---|---|
| Normal | `app-normal-debug-945.apk` | 259,321,108 | `345b4c90504e7f8796ef72ab28b7a4d72317dd9992822f19dc4dbaecfdf13ff8` |
| F-Droid | `app-fdroid-debug-945.apk` | 259,321,120 | `1ae008863d3a579be25e7fcee48934d8083448b464b28a98bdbd0f9fb5458f48` |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-945.apk` | 260,158,276 | `5f7ef40a38a2f02df494414824262ff52887618828edf5ed59c2d87be41883ba` |
| Normal + frozen-lab CA | `app-normal-debug-frozen-lab-ca-945.apk` | 260,158,276 | `22dfb1b485b6e7b98abeb571c08f32ec2361f65186b06adb2c5c3eb0fbbc780c` |

Signer SHA-256 `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`.
Embedded CA PEM: ZimaOS `43f51795…`, frozen lab `71cb5fef…`.

## Physical (2026-12-06)

| Evidence | Value |
|---|---|
| Device | `26dfb91d`, Xiaomi 25010PN30G (`xuanyuan_global`) |
| Installed APK | ZimaOS-CA 945, `Success`, versionCode 945 |
| Installed base.apk SHA-256 | `5f7ef40a…` (byte-equal to repo variant) |
| Home anchor | `shared_prefs/michi_aircat_home_anchors_secure.xml` (2504 bytes) |
| Registry untouched | `michi_link_registry_secure.xml` mtime 2026-11-15 |
| Server identity | `9e9ca6a`, `u-dgNXvsXBBf…`, `re2mWIDTQeIc…` |
| SPKI | `0PuN3hPVTvr+mG0DQPHYna+lhNJJLjoYSRKc0m0dnXs=` |
| App logcat | `/tmp/opencode/michi-app-uid.log` (uid 10491) |
| Screenshot | `/tmp/opencode/michi-pairing-screen.png` |
| Operator report | `/home/cristian/Escritorio/intento vinculacion.md` |

## Sprint ledger

- `docs/interop/ms-ph10-mobile/EXECUTION_STATE.md`
- `docs/interop/ms-ph10-mobile/DEFECT_REGISTER.md`
- `docs/interop/ms-ph10-mobile/TEST_MATRIX.md`

## MP03 capability (D-011)

| Evidence | Path / value |
|---|---|
| Policy suite | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.sync.ServerPinCapabilityPolicyTest.xml` (7 tests, 0 failures; workflow `af2a78a753b1f166a4dfa2bcecabdd7c` run 0020) |
| Feature truth suite | `michi-link-client/build/test-results/testDebugUnitTest/TEST-org.michimusic.link.ServerFeatureTruthTest.xml` (7 tests, 0 failures; run 0011) |

## D-011 capability certification

| Evidence | Value |
|---|---|
| D-011 functional commit | `7208745f068d7c4776c453f4b8a02e830aeb752a` |
| D-011 exact-head CI | run `47686776718`, 9/9 PASS (Jobs A–H + Quality Gate) |
| APK 952 | four variants built from `7208745f`, versionCode 952 |
| APK 952 build runs | workflow `af2a78a753b1f166a4dfa2bcecabdd7c` runs 0026–0029 |

## C01 / KR-01

| Evidence | Value |
|---|---|
| Test XML | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.devices.aircat.experience.MichiLinkTrustControllerTest.xml` (33 tests, 0 failures on the sprint diff) |
| Sprint commit | `0424aee0` (uniform finalizer, ownership-checked publication/cancel) |
| Gradle workflow | `c784510de5d156567dfb041ecbc0de7d` runs 0002–0006, 0016, 0018 |

## MS-PH10.3 sprint (2026-12-06)

### Commits

| Commit | Scope |
|---|---|
| `0424aee0` | A02/A04/A05/KR-09/KR-11/KR-12/C02: enrollment finalizer, uniform publication, pending reuse, anchor precedence |
| `c25f973a` | C06/KR-05: typed recovery (`HomeEnrollmentRecovery`, `PendingRead`), no destructive collapse |
| `6b3b4e1f` | B01–B04/KR-07: allowlist pairing diagnostics, sanitization tests, ADB procedure |
| `11ae8b68` | C01/C03/C04/C05/C07: recovery gating, actionable copy, poll-window truth, persist-orphan copy, scheduling diagnostics |
| `ca291ac9` | D04/KR-10: fence late PIN confirm after cancel; single-flight confirm ownership |
| `5fc37afc` | D01/D-007: concurrent discovery ledger + duplicate/expiry regression |
| `9a3e1afa` | D03/D06: explicit-null feature truth; SSE bearer redirects rejected |
| `051e4586` | D07: paired-device storage fail-closed (`commit`, strict reads, migration guard) |
| `bb03793f` | E02: fence late receiver commands after endpoint/handoff change |
| `6bd54d4c` | G01: terminal diagnostics for thrown/cancelled request/refresh/authenticate |
| `6a586c48` | G03: fail-closed pending/membership reads; blocked request action after storage failure |
| `2cc0f07d` | G03 consumer: typed membership reads in route/UI/authority; corrupt storage never becomes an absent membership or a new QR |
| `4257549c` | Docs: Blocks A–G evidence, WBS, differential matrix, run ledger |

Functional HEAD `4257549c`; the final documentation commit follows it and is
docs-only. PR #36 draft. Exact-HEAD CI run `47725625167` on `4257549c` is 9/9
success (Lint, Unit Normal, Unit F-Droid, Room Migrations, Build Normal, Build
F-Droid, Instrumented API 36, UI7 Release Gate, Quality Gate).

### Test runs (workflow `c784510de5d156567dfb041ecbc0de7d`)

| Run | Scope | Result |
|---|---|---|
| 0002 | controller 31, coordinator 16, membership store 29 | exit 0 |
| 0005/0006 | controller 31→32, coordinator 20, diagnostics 5, SyncViewModel 45→46, AirCat UI 18 | exit 0 |
| 0008 | SyncViewModel 46 (late confirm) | exit 0 |
| 0010 | LinkDiscovery 11 | exit 0 |
| 0011 | LinkClient 44, ServerFeatureTruth 7, ServerPinCapabilityPolicy 7 | exit 0 |
| 0013 | PairedDeviceRegistry 8, SyncViewModel 46, R1732PairingViewModelLab 6 | exit 0 |
| 0014 | Home membership lab 2 (real frozen server), PlaybackSessionManager 38, AirCat eligibility 14, token binding 6 | exit 0 |
| 0015 | `:aircat-transfer` 34 suites (trusted enrollment 16, contract 32, signed grant 42, recovery 15, Home peer 5) | exit 0 |
| 0016 | coordinator 20, controller 32, diagnostics 5 | exit 0 |
| 0017 | broad `./gradlew test` (pre-G03 diff) | exit 1: only `R1732PinLabTest` hit `RateLimited(60s)` from the real lab; isolated retry 0019 passed, so classified environment, not code |
| 0018 | coordinator 23, controller 33, diagnostics 5 (G03) | exit 0 |
| 0019 | `R1732PinLabTest` isolated retry | exit 0 (1/1) after rate-limit window |
| 0020 | broad `./gradlew test` on the G03-committed diff (compiled the consumer edits) | exit 1: one stale `HomeSessionAuthorityTest` fixture (overrode `loadMembership`; fixed to typed reads) and `R1732PinLabTest` real-lab 429 |
| 0021 | G03 consumer suites after the authority fixture fix | exit 1: only `certificate replaced before publication...` still used the old `loadMembership` override |
| 0022 | SyncViewModel 46, HomeSessionAuthority 27, HomePairingDecision 7, AirCat UI 18, coordinator 23, controller 33, diagnostics 5 | exit 0 |
| 0023 | broad `./gradlew test` on final committed `4257549c` | exit 1: only `:app:testFdroidDebugUnitTest` failed; the sole failing suite was `R1732PinLabTest` with the real lab's `RateLimited(60s)`. Normal variant had no failing suite. Classified environment, not code; exact-HEAD CI runs the same suites without the local lab. |

### Frozen lab / environment probes

| Evidence | Value |
|---|---|
| Frozen lab container | `michi-r1732-lab-20261205T154051Z-dc39fc46`, image `michi-micro-server:r1.7.3.2-3511ecbdec`, healthy |
| Frozen server info | commit `3511ecbd`, api v1, 23 features, `pair_start_v1` absent |
| Physical ZimaOS probe | `https://192.168.31.69:19443/api/v1/server/info`, commit `9e9ca6a1`, api v1, 23 features, `pair_start_v1` absent, read-only |
| ADB | `adb devices` empty; physical certification blocked |

### Audits and docs

| Evidence | Value |
|---|---|
| G01 adversarial audit | full `695791ee..HEAD` production diff; one terminal-diagnostic gap fixed in `6bd54d4c`; D-012–D-023 recorded |
| G03 second adversarial audit | consumers re-read: request/refresh dedupe and authenticate collapsed corrupt/unreadable stores into absence; fixed fail-closed in `6a586c48`; D-024 recorded |
| D05 CameraX audit | existing ownership/late-frame/rotation coverage; no code change |
| E01 SSE audit | existing replay/backoff/authority-resync coverage; only D-016 redirect fixed |
| E03 AirCat audit | eligibility/token/trusted-enrollment suites green; no implicit permission |
| WBS | `docs/interop/ms-ph10-mobile/WBS.md` (39 obligations, 39.0 denominator, frozen 2026-12-06) |
| Differential matrix | `docs/interop/ms-ph10-mobile/DIFFERENTIAL_MATRIX.md` |
| Diagnostics procedure | `docs/interop/ms-ph10-mobile/PHYSICAL_DIAGNOSTICS.md` |

## MS-PH10.4 sprint (2026-12-07)

### Commits

| Commit | Scope |
|---|---|
| `5d55996b` | KR-15/16 activation fencing, KR-17 strict canonical booleans, KR-18 transport ownership, KR-19/20 atomic fail-closed registry, KR-21 structured errors, KR-23 semantic diagnostics |
| `31d4c5ce` | KR-15/16 A-after-B and stale-persistence regressions; K20.1/K20.2 differential evidence; WBS v2 (43.0 denominator) |

Local and remote functional HEAD on this sprint: `31d4c5ce`; MS-PH10.3 delivery HEAD remains `7f98a046`.

### Test runs (workflow `7038d466b88d628faa337bba7dea027b`)

| Run | Scope | Result |
|---|---|---|
| 0003 | SyncViewModel 48, LinkClient 46, registry 10, feature truth 7 | exit 0 |
| 0004/0005/0006 | diagnostics semantic allowlists and terminality | exit 0 after fixes; 8/8 |
| 0007 | consolidated affected suites: SyncViewModel 48, LinkClient 46, registry 10, feature truth 7, diagnostics 8, controller 33, coordinator 23 | exit 0 |
| 0008 | K20.1 real PIN (Ed25519, admin PIN, wrong/correct/replay/429) | exit 0, 1/1 |
| 0010 | K20.2 real PIN | exit 0, 1/1 (forced rerun) |
| 0011 | K20.2 Home request/approval/auth/protected read | exit 0, 2/2 |
| 0012 | K20.1 Home request/approval/auth/protected read | exit 0, 2/2 |
| 0013/0014 | SyncViewModel with late confirmation, A-after-B and stale-persistence-failure | exit 0; 50/50 |

### Multiversion labs

| Lab | Image | Revision | Endpoint | Evidence |
|---|---|---|---|---|
| K20.1 | `michi-micro-server:wui-k201-stage-9e9ca6a155` | `9e9ca6a15579634e9a01871d080a6f9d7e6d3fd6` | `https://127.0.0.1:19744` | server info 23 features, no `pair_start_v1`; PIN 1/1; Home 2/2 |
| K20.2 | `michi-micro-server:wui-k202-stage-3ae87ea40e` | `3ae87ea40e0be2e153d6481e75c66679b0da9367` | `https://127.0.0.1:19745` | server info 23 features, no `pair_start_v1`; PIN 1/1; Home 2/2 |

Both labs run in isolated directories with distinct identities, admin credentials and rate-limit state. The frozen lab and physical ZimaOS were not modified.

### KR mapping

KR-15→D-026/A01+D04, KR-16→D-027/A07, KR-17→D-028/D03, KR-18→D-029/D02+D06, KR-19→D-030/D07, KR-20→D-031/D07+C06, KR-21→D-032/A08, KR-22→D-033/F01+F02+F05, KR-23→D-034/B01+B03+B05, KR-24→D-035/H01.

### Pending at this checkpoint

Broad JVM regression, second adversarial audit, exact-HEAD CI, consolidated APK and the final MS-PH10.4 report remain open.

## MS-PH10.4 G03 update (2026-12-07)

- Local HEAD: `95cd7491` (G03 legacy/QR fencing + corrupt-roster suppression).
- MS-PH10.4 commits: `5d55996b` (KR-15–21 + KR-23), `31d4c5ce`
  (KR-15 expanded tests, K20.1/K20.2 evidence, WBS v2), `dffdd24d`
  (KR-24 docs), `95cd7491` (KR-20 roster read truth; legacy PIN and
  canonical QR activation fences).
- Targeted run 0016: `LinkDeviceRosterProjectorTest` 20/20,
  `SyncViewModelTest` 50/50, `MichiLinkTrustControllerTest` 33/33,
  `HomeEnrollmentCoordinatorTest` 23/23, `PairingDiagnosticsTest` 8/8.
- Remote HEAD remains `7f98a046` until the MS-PH10.4 push; the earlier
  table above describes the pre-G03 revision and is retained as history.
