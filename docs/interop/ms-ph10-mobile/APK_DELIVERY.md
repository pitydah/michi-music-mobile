# MS-PH10 Mobile — APK Delivery

No new APK exists yet for this sprint. Baseline candidate 945 is the current
functional reference; 943 and 941 remain historical.

## Current reference: versionCode 945

- Functional commit: `7993ad5d4a8a52e912aa6024445c4d2aad518cba`
- Package: `org.michimusic.mobile.debug`
- versionName: `0.1.0-alpha` (Normal/ZimaOS/lab), `0.1.0-alpha-fdroid`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | File | Bytes | SHA-256 | Embedded CA |
|---|---|---|---|---|
| Normal | `app-normal-debug-945.apk` | 259,321,108 | `345b4c90…3ff8` | none |
| F-Droid | `app-fdroid-debug-945.apk` | 259,321,120 | `1ae00886…8f48` | none |
| Normal + ZimaOS CA | `app-normal-debug-zimaos-ca-945.apk` | 260,158,276 | `5f7ef40a…83ba` | `43f51795…1438` |
| Normal + frozen lab CA | `app-normal-debug-frozen-lab-ca-945.apk` | 260,158,276 | `22dfb1b4…780c` | `71cb5fef…1164` |

Full hashes are in `EVIDENCE_INDEX.md` and
`docs/interop/R1732_PHYSICAL_PAIRING_APK_DELIVERY.md`.

## Install (preserves user data)

```bash
adb -s 26dfb91d install -r \
  build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-945.apk
```

No automatic physical install is performed by the agent without authorization.
The 2026-12-06 install was explicitly authorized during the physical test.

## New candidate rules

- Build only if functional code changes.
- Use the project's natural commit-count versionCode; never force it.
- Produce Normal, F-Droid, ZimaOS-CA and frozen-lab-CA variants where materials
  are available.
- Record size, SHA-256, signer, versionCode/Name, embedded CA fingerprint, and
  update compatibility.
- Never overwrite 945 or earlier artifacts; suffix the new version.
