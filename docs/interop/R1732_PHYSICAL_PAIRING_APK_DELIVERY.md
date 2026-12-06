# R1.7.3.2 Physical Pairing — APK Delivery

## Final candidate

- versionCode: **945** (natural project count at certified HEAD `7993ad5d`)
- versionName: `0.1.0-alpha` / F-Droid `0.1.0-alpha-fdroid`
- Package: `org.michimusic.mobile.debug`
- Functional source commit: `7993ad5d`
- Certified HEAD: `7993ad5d` (cancelled-session terminal mapping and
  production-path lab suite)
- CI: run `47600298452` — **9/9 PASS**
- Signer SHA-256: `ffc9339e690a0e54979afe2a438f259db6bca0ffc8cfad255e4590adc63b1fcf`
- Directory: `build/verification/r1732-physical-pairing-terminal/`

| Variant | Size (bytes) | SHA-256 | Embedded CA |
|---|---:|---|---|
| Normal | 259,321,108 | `345b4c90504e7f8796ef72ab28b7a4d72317dd9992822f19dc4dbaecfdf13ff8` | none |
| F-Droid | 259,321,120 | `1ae008863d3a579be25e7fcee48934d8083448b464b28a98bdbd0f9fb5458f48` | none |
| ZimaOS-CA | 260,158,276 | `5f7ef40a38a2f02df494414824262ff52887618828edf5ed59c2d87be41883ba` | `43f51795d079d28788a7e597acbfdfb5c29f118b14d041f83ce86daeec931438` |
| Frozen-lab CA | 260,158,276 | `22dfb1b485b6e7b98abeb571c08f32ec2361f65186b06adb2c5c3eb0fbbc780c` | `71cb5fefef9a469f08b8b2a9ea2ee81294e9ffe23365c6aa5b9526c3cd721164` |

All four parse as `versionCode=945`; all four have the original debug signer.
The plain and F-Droid APKs contain no `res/raw/michi_lab_ca.pem`. The ZimaOS
variant embeds the authorized physical CA; the frozen-lab variant embeds the
ephemeral lab CA.

## Historical APK 943

Built from the previous certified HEAD `b8f51d9a` (UI lint fix), preserved as a
historical candidate and not replaced by 945:

| Variant | Size (bytes) | SHA-256 |
|---|---:|---|
| Normal | 259,321,108 | `065c1ed73759ce5f0b828595c5c2afe52963142112425c91005caca0c6476406` |
| F-Droid | 259,321,120 | `5806af43a07d896bf313269327a4be550a6f7dae9356c2e7b69fd7f4c604cb68` |
| ZimaOS-CA | 260,158,276 | `32f17a95a0bb78955792cb34d8dd8e50698b83bdca852c25e1cacb0b95a9abcf` |
| Frozen-lab CA | 260,158,276 | `16209dcb9e4bbd2f2fe12209f4c4b1598f2167f9e7c77223df79ac765e812069` |

APK 943 passed CI `47586830998` (9/9) on `b8f51d9a`.

## Historical APK 941

Built from `af706be8` (pre-lint-fix), preserved under the same terminal
directory:

| Variant | Size (bytes) | SHA-256 |
|---|---:|---|
| Normal | 264,177,198 | `f4de8ca6cb9accfb05fb373da51da7bc7860b513f9ce634810974eac9d50b737` |
| F-Droid | 259,321,120 | `2cd04823c91250d7f821cc36413eb28bbec99bf6b53be5e07b33cc325d892055` |
| ZimaOS-CA | 264,177,268 | `3cf4959edb0fdcdaf45e5b960c3d15dcfd75f16bee577a36ad6a3750e3a92f01` |
| Frozen-lab CA | 264,177,268 | `7939892cfa47ed2cd3b2dca1da528c0e14e5122efa77fdcbbd77d2a7f3b365cc` |

## Physical install

Not executed: `26dfb91d` was no longer present in `adb devices` after the APK
was built. No uninstall, `pm clear` or data deletion was attempted.

Recommended retest installation, preserving data:

```bash
adb -s 26dfb91d install -r build/verification/r1732-physical-pairing-terminal/app-normal-debug-zimaos-ca-945.apk
```

## Preservation

Historical APKs 868, 898, 905, 914, 921, 926, 931, 933, 938, 941 and 943
remain untouched. APK 891 was already absent before this increment. No release
or publication was created.
