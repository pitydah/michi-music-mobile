# Audio Route & LDAC Support

LDAC is a Bluetooth system output negotiated by Android, not a codec implemented by Michi Music Mobile. The app never sets LDAC mode or claims that a Bluetooth link is lossless.

## Current implementation

| Capability | Implementation and limit |
|---|---|
| Detect output route | `AudioManager.getDevices(GET_DEVICES_OUTPUTS)` and the existing route/authority observers. |
| Observe Bluetooth connection and activity | `Wave2PublicBluetoothProfileQuery` opens a short-lived, permission-gated public A2DP or LE Audio profile proxy and reports connection state plus `isA2dpPlaying` for an exact route peer. It does not query the negotiated codec. |
| Observe a codec negotiation event | `Wave2BluetoothCodecTruthPolicy` can project Android 13+ public `CODEC_CONFIG_CHANGED` broadcast samples if a caller observes them. These broadcasts are non-sticky, may be unavailable, and do not prove the instantaneous bitrate or physical negotiation time. |
| Show negotiated codec when unobserved | `Wave2WirelessSignalPolicy` reports `Códec negociado no observable` or `DESCONOCIDO`. A device name, a Bluetooth route, or user preference never implies LDAC, AAC, SBC or LC3. |
| Lossless badge | Never claimed. `canClaimLosslessBadge` is always `false`, including for nominal lossless Bluetooth codecs. |

## Route detection

The app distinguishes Android route types; it does not infer a codec from the route:

```text
AudioDeviceInfo.type
├── TYPE_BUILTIN_SPEAKER
├── TYPE_WIRED_HEADPHONES
├── TYPE_BLUETOOTH_A2DP        → A2DP route; codec UNKNOWN unless an authorized event exists
├── TYPE_BLE_HEADSET           → LE Audio route (API 33+); codec UNKNOWN unless an authorized event exists
├── TYPE_BLE_SPEAKER           → LE Audio route (API 33+); codec UNKNOWN unless an authorized event exists
├── TYPE_USB_DEVICE            → USB audio route
└── other / unavailable        → explicit unknown or unavailable state
```

API 36 can report multiple simultaneous routes. In that case the app reports `MULTIRUTA_DESCONOCIDO` or an unverifiable state instead of assigning one codec to the wrong device.

## Why codec status is usually unknown

1. `BluetoothA2dp` codec status is not a public framework API for third-party apps on the supported API range. The app does not use hidden APIs or reflection to bypass that.
2. Public `CODEC_CONFIG_CHANGED` broadcasts are not sticky. If the app starts after the headset connected, no event may arrive, so the codec remains `DESCONOCIDO`.
3. `LDAC` codec-specific mode values can be ambiguous across devices; `Wave2BluetoothCodecTruthPolicy` labels the ambiguity instead of guessing a bitrate.
4. A codec configuration event is software-reported state. It does not verify the instantaneous RF bitrate, the headset DSP, or a bit-perfect path.

## Permissions and lifecycle

- Reading a profile requires `BLUETOOTH_CONNECT`. Without it, the app shows an explicit unavailable state and playback continues normally; the app does not request the permission just to populate diagnostics.
- The profile proxy is read-only, bounded in time, closed on every path, and revalidates route identity, permission and read consistency before publishing a snapshot.
- Route loss, permission loss, route-generation change or service teardown revokes the stored codec observation.
- LDAC quality modes remain controlled by the system or headset vendor settings, not by this app.

## USB audio

A USB DAC is detected through the Android audio route APIs. Android owns USB Audio Class enumeration and routing; detecting a DAC does not by itself prove bit-perfect playback or a specific hardware format.
