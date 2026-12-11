# SCI physical validation protocol

Automated tests cannot certify the following. This protocol is a required manual
gate for any claim beyond structural/automated integration.

## Devices and software

- Physical Android phone, minSdk 31 and a current API level.
- USB DAC with known capabilities, plus a second DAC with different quirks.
- Wired headset and Bluetooth headset (AVRCP).
- Michi ecosystem peer: Desktop Player or Micro Server with Home/AirCat.
- Physical CUE sheet + matching lossless file on device storage/SAF.

## Matrix

| Case | Expected observation |
|---|---|
| Local play/pause/stop | Audio starts/stops only after explicit gesture; no ghost play |
| USB detach during play | Playback pauses; no automatic speaker transfer |
| Explicit Play after USB detach | Authorized recovery only for explicit origin; visible route state truthful |
| Automatic focus/receiver resume | Must not unlock sensitive USB recovery |
| DAC swap A→B | Same musical selection, new route; no silent song change |
| DAC swap A→B→A | No stale authorization or stale prepared queue |
| Notification/AVRCP Play | Authorized; duplicate events do not double-play |
| Media button during USB recovery | Gate denies unauthorized recovery; no bypass |
| CUE program | Virtual track bounds preserved across skip/seek/restore |
| CUE + physical queue | CUE cannot be appended/reordered as physical rows |
| Remote handoff | Destination readback proves queue/occurrence before source pause |
| Process death restore | Restored queue and position truthful; no automatic sensitive Play |
| Signal Truth | Local evidence never attributed to remote host; no invented codec |
| Precision Sink/DSP | Applied route evidence and physical output agree |

## Evidence capture

- Screen recording of route, elapsed position, and audible output.
- `adb logcat` with the app’s evidence tags.
- DAC/route identity from the OS audio settings.
- Photo/serial of the DAC and phone if the claim includes hardware certification.

## Prohibitions

- No emulator result is physical certification.
- No ACK or `isPlaying` flag is physical audible proof.
- No bit-perfect claim without a matching route and observed format.
- No Bluetooth codec claim without OS/AVRCP evidence.
- No H20/D5 certification without this protocol executed on real hardware.
