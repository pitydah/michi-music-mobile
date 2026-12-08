# MS-PH10 Mobile — APK Delivery

The current canonical candidate is versionCode 990, built from `master` at
`50187816` (KR-25–KR-29, including the AirCat verified-credential correction).
APK 985 is the previous MS-PH10.5 candidate; 976 is the MS-PH10.4 reference;
967 is the MS-PH10.3 reference; 952 is the earlier functional reference (D-011);
950, 947, 945, 943 and 941 remain preserved untouched.

## Current canonical reference: versionCode 990

- Source HEAD: `50187816` (`master`, exact-HEAD CI 9/9)
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/ms-ph105-990/`
- Upgrade: versionCode 990 > 985 > 976 > 967 > 952, same package/signer;
  `adb install -r` preserves user data. Normal/F-Droid embed no lab CA.

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-990.apk` | 264,290,734 | `6f69ccdb204c6fd7ff241f9795e77f3830074f899b3af53bbf914314aadaf68b` | none |
| F-Droid | `app-fdroid-debug-990.apk` | 259,435,808 | `9628716a1dfd74c5e2a677b23023fb6b2642c81a0191a708d9f630ec7ed004c8` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-990.apk` | 264,290,804 | `977a286da0c25dbe2dba11384d436ff46d56ef6b2289a308ee7ee60bc9de1590` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-990.apk` | 264,290,804 | `4bb2afec8dda60243b4a5e663cdc393928d55fc82a2937518421d3e5e4bd904a` | `71cb5fef…1164` |

All four report versionCode 990 and signer `ffc9339e…`. Extracted CA hashes match
ZimaOS `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`
and frozen lab `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164`.

## Previous candidate: versionCode 985

- Source HEAD: `01de1a32` (`master`, KR-25–KR-29)
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/ms-ph105-985/`
- Upgrade: versionCode 985 > 976 > 967 > 952, same package/signer; `adb install -r`
  preserves user data. Normal/F-Droid embed no lab CA.

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-985.apk` | 264,290,726 | `cc8a5d9cdbcf5b8dc6eb359df776d6a7a0bc565b2dd9685cc65bbb2575dd8e1f` | none |
| F-Droid | `app-fdroid-debug-985.apk` | 259,435,808 | `04a1be04e151249efecc552c6920e8563b76dad9e4388ff9675d9a9c8c8f5d72` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-985.apk` | 264,290,796 | `d2111dfb880b1c348b18942fc1a5d5f0c6a1afc3d31398985b6bd732861e6b4b` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-985.apk` | 264,290,796 | `a325904cad00b7379e0882616b19948a75766258ec28a725f9ec69d33a8ba759` | `71cb5fef…1164` |

All four report versionCode 985 and the same debug signer. Extracted CA hashes
match ZimaOS `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`
and frozen lab `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164`.

## Previous reference: versionCode 976

- Source HEAD: `27e479ab` (functional code `2e6cce12`)
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/ms-ph104-976/`
- Upgrade: versionCode 976 > 967 > 952, same package and signer; `adb install -r`
  preserves user data. No lab CA is embedded in Normal or F-Droid.

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-976.apk` | 264,274,342 | `0ba684b4c3e3a2c377796a76a47a09afe2162b069495b78fc49f63fb8aacfe19` | none |
| F-Droid | `app-fdroid-debug-976.apk` | 259,419,424 | `c4b7e0384bd7d744d0c53a3f2a0bbc0d97f593ca54d7b54b6cbaadde4a5a9dc7` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-976.apk` | 264,274,412 | `d5362861f88a989c3a367caa0f09f828179b7e4aa6bda7f047762ef5d0d541b9` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-976.apk` | 264,274,412 | `6f3ced4b8da935d4f2d9b92185f43b9d6d457a61e609eec00de463e1eeb59d44` | `71cb5fef…1164` |

All four report versionCode 976 through `aapt dump badging` and verify with the
same debug signer. The embedded CA files were extracted from the APKs and hashed:
ZimaOS `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`,
frozen lab `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164`.
Normal and F-Droid contain no `res/raw/michi_lab_ca.pem`.

## Previous reference: versionCode 967

Built from MS-PH10.3 HEAD `4257549c` (functional `2cc0f07d`); hashes and CA
details remain in `EVIDENCE_INDEX.md`.

## Previous reference: versionCode 952

- Functional commit: `7208745f068d7c4776c453f4b8a02e830aeb752a`
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-952.apk` | 260,174,406 | `25cdc6af519678a78d3b60b8ab6189f57871aee61c25c87207d546b9535e2751` | none |
| F-Droid | `app-fdroid-debug-952.apk` | 259,321,120 | `b2a75501fb2b1f69a3963176731ff774779c8e99822424154c8106e267919359` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-952.apk` | 260,174,660 | `bd0957777c55de3b9b42d6165e1b2f3498c716649336a49701a704696d499d55` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-952.apk` | 260,174,660 | `c9aae6b86ea9a9c61ec7d05aaa6fcd9444817ff95b8d5c99ddf6dee71785264e` | `71cb5fef…1164` |

All four report versionCode 952 through `aapt dump badging` and verify with the
same debug signer. APK 950 and earlier files are preserved untouched.

## Historical: versionCode 950

- Functional commit: `fe6a09fb` (D-009/D-010)
- Normal `12f8bc1d…6bf7` (260,158,022), F-Droid `78278845…4b7d`
  (259,321,120), ZimaOS-CA `a0d62399…c2270` (260,158,276), frozen-lab-CA
  `8eafbe5f…99ee1` (260,158,276).

## Historical: versionCode 947

- Functional commit: `2e6e7872` (D-008)
- Normal `76bc4200…5c80` (259,321,108), F-Droid `33e164bb…41f7`
  (259,321,120), ZimaOS-CA `66d7b9c3…b4a4` (260,158,276), frozen-lab-CA
  `7f7db85e…bee7` (260,158,276).

## Historical: versionCode 945

- Functional commit: `7993ad5d`
- Normal `345b4c90…3ff8` (259,321,108), F-Droid `1ae00886…8f48`
  (259,321,120), ZimaOS-CA `5f7ef40a…83ba` (260,158,276), frozen-lab-CA
  `22dfb1b4…780c` (260,158,276).
- Installed and physically exercised on 2026-12-06 (Home QR enrollment only).

## Install (preserves user data)

```bash
adb -s 26dfb91d install -r \
  build/verification/ms-ph103-967/app-normal-debug-zimaos-ca-967.apk
```

For the frozen lab use `app-normal-debug-frozen-lab-ca-967.apk`; for public
ZimaOS use the ZimaOS-CA variant. Do not install the CA variants on a phone that
does not trust that private CA.

No automatic physical install is performed by the agent without authorization.
The 2026-12-06 install of 945 was explicitly authorized during the physical test.
