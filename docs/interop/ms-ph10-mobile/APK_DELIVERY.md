# MS-PH10 Mobile — APK Delivery

The current sprint candidate is versionCode 967, built from MS-PH10.3 HEAD
`4257549c` (functional code through `2cc0f07d`). APK 952 remains the previous
functional reference (D-011); 950, 947, 945, 943 and 941 are historical and are
preserved untouched.

## Current reference: versionCode 967

- Source HEAD: `4257549c` (functional code `2cc0f07d`)
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/ms-ph103-967/`
- Upgrade: versionCode 967 > 952, same package and signer; `adb install -r`
  preserves user data. No lab CA is embedded in Normal or F-Droid.

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-967.apk` | 264,257,958 | `aa5f75cafc2dee0f219db26658f5193e2a494a19ebe571a247851f8678993d3a` | none |
| F-Droid | `app-fdroid-debug-967.apk` | 259,419,424 | `9bfbeba3cea53fc2f5d2e07ab2e4b3dc95a13946d5487b633c9a8ca79b345279` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-967.apk` | 264,258,028 | `2cf017e790478f5827d2f5c1c1fe1bd3a5e28f48d9853d8aa04edc884660bbeb` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-967.apk` | 264,258,028 | `50241b5d7b847a86983666325a6688fa323fd87bb1b2e233664c3a335d6f170b` | `71cb5fef…1164` |

All four report versionCode 967 through `aapt dump badging` and verify with the
same debug signer. The embedded CA files were extracted from the APKs and hashed:
ZimaOS `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438`,
frozen lab `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164`.
Normal and F-Droid contain no `res/raw/michi_lab_ca.pem`.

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
