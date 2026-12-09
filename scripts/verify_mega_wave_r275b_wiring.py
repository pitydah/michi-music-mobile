#!/usr/bin/env python3
"""Source-level checks. They do not prove Android ABI or physical transport."""
from pathlib import Path
import sys
root = Path(sys.argv[1] if len(sys.argv) > 1 else Path(__file__).resolve().parent.parent)
s = (root/'app/src/main/java/org/michimusic/mobile/playback/PlaybackSessionManager.kt').read_text()
di = (root/'app/src/main/java/org/michimusic/mobile/PlayerModule.kt').read_text()
a = (root/'app/src/main/java/org/michimusic/mobile/playback/Wave2AndroidRtpWifiLease.kt').read_text()
contract = (root/'app/src/main/java/org/michimusic/mobile/playback/Wave2RtpNetworkAndAckPolicy.kt').read_text()
tests = {
 'Context injected from app DI': 'rtpAndroidContext = androidContext()' in di,
 'One RTP session lease belongs to manager': 'private val rtpWifiLease = Wave2AndroidRtpWifiLease(rtpAndroidContext)' in s,
 'Owner epoch and sender generation bound': 'RtpLeaseBinding(sessionId, generation, _sessionEpoch.get(), endpointId)' in s,
 'Monitoring gated by remote owner': 'state.isRemoteActive' in s and 'isRemoteSelected &&' in s,
 'Network migration forces safe pause': 'RtpLeaseResult.NETWORK_CHANGED_REQUIRES_SAFE_PAUSE' in s and 'resumePlayback = false' in s,
 'Outage timeout forces safe pause': 'RtpLeaseResult.NETWORK_OUTAGE_REQUIRES_SAFE_PAUSE' in s,
 'Pause immediately silences local tap': 'Human Pause must silence the local PCM tap' in s,
 'Sender stop releases WifiLock': s.count('stopRtpWifiLease()') >= 5,
 'Android lock is not reference-counted': 'setReferenceCounted(false)' in a,
 'No fake receiver acknowledgement': 'authenticatedByHmac' in contract and 'MichiStreamRemoteAckReceiver' not in s,
 'No USBFS enablement': 'USBFS' not in a,
}
for name, ok in tests.items(): print(('PASS ' if ok else 'FAIL ') + name)
if not all(tests.values()): raise SystemExit(1)
print(f'R275B_WIRING_SOURCE_CHECK={len(tests)}/{len(tests)} PASS (Android E2E NOT_RUN)')
