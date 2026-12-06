# MS-PH10 Mobile — APK Delivery

The current sprint candidate is versionCode 950, built from the D-009/D-010
fixes. Baseline 947 remains the previous functional reference; 945, 943 and 941
are historical.

## Current reference: versionCode 950

- Functional commit: `fe6a09fb` (D-009/D-010)
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-950.apk` | 260,158,022 | `12f8bc1dd6a666c0cdf96822f480784ad9d0622face494db0d9afca35bd56bf7` | none |
| F-Droid | `app-fdroid-debug-950.apk` | 259,321,120 | `782788454c81899319d9d06663b33b09e8a8f42c1b87d3b8e9dfb37e7de24b7d` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-950.apk` | 260,158,276 | `a0d62399eec84286f5e9e54f23dda2256f321e30feb3e5d272ff8d02f23c2270` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-950.apk` | 260,158,276 | `8eafbe5f3ab068ea94499d69565599cd116f6126e43ba1f98b2ebe3992899ee1` | `71cb5fef…1164` |

All four report versionCode 950 through `aapt dump badging` and verify with the
same debug signer. The standard variants contain no `res/raw/michi_lab_ca.pem`;
their network security config allows cleartext only for the existing LAN hosts
(localhost, 127.0.0.1, michi.local). APK 947 and earlier are preserved.

## Historical: versionCode 947

- Functional commit: `2e6e7872` (D-008)
- Normal `76bc4200…5c80`, F-Droid `33e164bb…41f7`,
  ZimaOS-CA `66d7b9c3…b4a4`, frozen-lab-CA `7f7db85e…bee7`.

## Historical: versionCode 945

- Functional commit: `7993ad5d4a8a52e912aa6024445c4d2aad518cba`
- Normal `345b4c90…3ff8`, F-Droid `1ae00886…8f48`,
  ZimaOS-CA `5f7ef40a…83ba`, frozen-lab-CA `22dfb1b4…780c`.
- Installed and physically exercised on 2026-12-06 (Home QR enrollment only).

## Install (preserves user data)

```bash
adb -s 26dfb91d install -r \
  build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-950.apk
```

No automatic physical install is performed by the agent without authorization.
The 2026-12-06 install of 945 was explicitly authorized during the physical test.

## New candidate rules

- Build only if functional code changes.
- Use the project's natural commit-count versionCode; never force it.
- Produce Normal, F-Droid, ZimaOS-CA and frozen-lab-CA variants where materials
  are available.
- Record size, SHA-256, signer, versionCode/Name, embedded CA fingerprint, and
  update compatibility.
- Never overwrite 945 or earlier artifacts; suffix the new version.
