# MS-PH10 Mobile — APK Delivery

The current sprint candidate is versionCode 947, built from the D-008 fix.
Baseline 945 remains the previous functional reference; 943 and 941 are
historical.

## Current reference: versionCode 947

- Functional commit: `2e6e7872694bc3492e3d69f1a887d9e07904d629`
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-947.apk` | 259,321,108 | `76bc4200962955ad5ee775b625e9c41cb02bef29f9a22579a9ca3775d7775c80` | none |
| F-Droid | `app-fdroid-debug-947.apk` | 259,321,120 | `33e164bb0081267fbce897a9840dfd934b98777b904d7f47c4c1fc08710941f7` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-947.apk` | 260,158,276 | `66d7b9c349308619b630763e239788075a29c85af127b66e7b1624faad86b4a4` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-947.apk` | 260,158,276 | `7f7db85e6f715f76ff9a82862529ae2a4fe6f4d63f0f217c93bb5266ddaabee7` | `71cb5fef…1164` |

All four report versionCode 947 through `aapt dump badging` and verify with the
same debug signer. APK 945 and earlier files are preserved untouched.

## Historical: versionCode 945

- Functional commit: `7993ad5d4a8a52e912aa6024445c4d2aad518cba`
- Normal `345b4c90…3ff8`, F-Droid `1ae00886…8f48`,
  ZimaOS-CA `5f7ef40a…83ba`, frozen-lab-CA `22dfb1b4…780c`.
- Installed and physically exercised on 2026-12-06 (Home QR enrollment only).

## Install (preserves user data)

```bash
adb -s 26dfb91d install -r \
  build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-947.apk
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
