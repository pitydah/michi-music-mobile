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
| Feature truth suite | `michi-link-client/build/test-results/testDebugUnitTest/TEST-org.michimusic.link.ServerFeatureTruthTest.xml` (6 tests, 0 failures; run 0022) |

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
| Test XML | `app/build/test-results/testNormalDebugUnitTest/TEST-org.michimusic.mobile.devices.aircat.experience.MichiLinkTrustControllerTest.xml` (21 tests, 0 failures) |
| Gradle workflow | `af2a78a753b1f166a4dfa2bcecabdd7c` run 0032 |
