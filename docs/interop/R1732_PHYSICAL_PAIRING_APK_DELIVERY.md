# R1.7.3.2 Physical Pairing — APK Delivery

## Candidate

- versionCode: **938** (natural project count)
- versionName: `0.1.0-alpha` / F-Droid `0.1.0-alpha-fdroid`
- Package: `org.michimusic.mobile.debug`
- Functional source commit: `2a5f11e3`
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing/`

| Variant | Size (bytes) | SHA-256 | Embedded CA |
|---|---:|---|---|
| Normal | 264,155,526 | `65052eefca1ec6c1598804f4bb6b80604ce776e5c44e8975540457d9efc47b84` | none |
| F-Droid | 259,304,740 | `71235d5940f6ac875a343f48ec513569819a5b792c94d6316ccb956156d90c02` | none |
| ZimaOS-CA | 264,157,528 | `f10bbad3e734bca745d0c0b7e74543767213a5e733657c5abc72793650c1c136` | `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` |
| Frozen-lab CA | 264,157,528 | `0e34366b7f9e3f84bfca17c146f8072aac151ce8dc127fe7718ec12c3edff73c` | `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164` |

All four parse as `versionCode=938`; all four have the original debug signer.
The plain and F-Droid APKs contain no `res/raw/michi_lab_ca.pem`. The ZimaOS
variant embeds the authorized physical CA (`PEM 43f51795…`, `DER 3d595303…`).

## Physical install

Not executed: `26dfb91d` was no longer present in `adb devices` after the APK
was built. No uninstall, `pm clear` or data deletion was attempted.

Recommended retest installation, preserving data:

```bash
adb -s 26dfb91d install -r build/verification/r1732-physical-pairing/app-normal-debug-zimaos-ca-938.apk
```

## Preservation

Historical APKs 868, 898, 905, 914, 921, 926, 931 and 933 remain untouched.
APK 891 was already absent before this increment. No release or publication was
created.
