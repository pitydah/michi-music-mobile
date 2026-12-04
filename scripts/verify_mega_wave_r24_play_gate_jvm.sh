#!/usr/bin/env bash
set -Eeuo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v kotlinc >/dev/null || { echo "kotlinc not found"; exit 2; }
command -v java >/dev/null || { echo "Java not found"; exit 2; }
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
cat > "$TMP/stubs.kt" <<'KOTLIN_STUBS'
package androidx.media3.common
interface Player { fun play(); fun setPlayWhenReady(value: Boolean); fun pause() { setPlayWhenReady(false) } }
open class ForwardingPlayer(private val delegate: Player) : Player {
  override fun pause() = delegate.pause()
  override fun play() = delegate.play()
  override fun setPlayWhenReady(value: Boolean) = delegate.setPlayWhenReady(value)
}
KOTLIN_STUBS
cat > "$TMP/session.kt" <<'KOTLIN_SESSION'
package androidx.media3.session
open class MediaSession(
    var controllerForCurrentRequest: ControllerInfo? = null,
    var notificationControllerPackage: String? = null,
) {
    class ControllerInfo(val packageName: String)
    fun isMediaNotificationController(c: ControllerInfo) = c.packageName == notificationControllerPackage
}
KOTLIN_SESSION
cat > "$TMP/unstable.kt" <<'KOTLIN_UNSTABLE'
package androidx.media3.common.util
annotation class UnstableApi
KOTLIN_UNSTABLE
cat > "$TMP/clock.kt" <<'KOTLIN_CLOCK'
package android.os
object SystemClock { @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000L }
KOTLIN_CLOCK
cat > "$TMP/android_annot.kt" <<'KOTLIN_ANDROID_ANNOT'
package androidx.annotation
import kotlin.reflect.KClass
annotation class OptIn(val markerClass: Array<KClass<*>>)
KOTLIN_ANDROID_ANNOT
cat > "$TMP/RunR24.kt" <<'KOTLIN_RUNR24'
import androidx.media3.common.Player
import androidx.media3.session.MediaSession
import org.michimusic.player.*
import org.michimusic.player.wave2.Wave2Tier2SessionExclusions

private fun checkOutcome(name:String,cond:Boolean) { check(cond) { name }; println("PASS: $name") }
private class FakePlayer : Player {
 var playCount=0; var ready=true; var setCount=0
 override fun play() { playCount++ }
 override fun setPlayWhenReady(value:Boolean) { ready=value; setCount++ }
}
fun main() {
 val session = MediaSession()
 val fake = FakePlayer()
 var recoveryRequired=true
 var local=true
 var pending=false
 var approvals=0
 val gate = Wave2MediaSessionPlayGatePlayer(fake,"org.michimusic.mobile", { recoveryRequired }, {local}, {pending}) {
  approvals++
  recoveryRequired=false
  true
 }
 gate.sessionSupplier={session}
 gate.play()
 checkOutcome("Automatic callbacks cannot unlock recovery",fake.playCount==0&&approvals==0)
 session.controllerForCurrentRequest=MediaSession.ControllerInfo("com.example.spoof")
 gate.play()
 checkOutcome("Unknown controller cannot unlock recovery",fake.playCount==0)
 session.controllerForCurrentRequest=MediaSession.ControllerInfo("com.android.systemui")
 session.notificationControllerPackage="com.android.systemui"
 local=false
 gate.play()
 checkOutcome("Remote owner cannot unlock",fake.playCount==0)
 local=true; pending=true
 gate.play()
 checkOutcome("Pending handoff cannot unlock",fake.playCount==0)
 pending=false; gate.play()
 checkOutcome("Notification explicit Play authorizes exactly once",fake.playCount==1&&approvals==1)
 gate.play()
 checkOutcome("Subsequent normal Play does not reauthorize",fake.playCount==2&&approvals==1)
 recoveryRequired=true
 gate.setPlayWhenReady(false)
 checkOutcome("Pause never blocked",fake.setCount==1&&!fake.ready)
 session.notificationControllerPackage=null
 gate.setPlayWhenReady(true)
 checkOutcome("Unverified SystemUI package not an explicit notification",fake.setCount==1)
 session.controllerForCurrentRequest=MediaSession.ControllerInfo("com.android.bluetooth")
 gate.setPlayWhenReady(true)
 checkOutcome("Known headset allowed for local owner",fake.setCount==2&&fake.ready)
 val stalledPlayer=FakePlayer()
 stalledPlayer.ready=true  // ExoPlayer is still BUFFERING with playWhenReady=true.
 var ticketPending=true
 var manualRequests=0
 var cancelCount=0
 val stalledGate=Wave2MediaSessionPlayGatePlayer(
   delegate=stalledPlayer, appPackageName="org.michimusic.mobile",
   isUsbRecoveryRequired={false},isLocalPhoneOwner={true},hasPendingHandoff={false},
   onManualStallPlay={ origin ->
      if (!ticketPending) ManualStallPlayOutcome.NO_TICKET
      else if (origin == PlayCommandOrigin.IN_APP_UI_BUTTON) {
        manualRequests++;ticketPending=false;ManualStallPlayOutcome.RETRY_SUCCEEDED
      } else ManualStallPlayOutcome.RETRY_REJECTED
   },
   onManualStallPause={ cancelCount++ },
   onAuthorizeSpeakerRecovery={false},
 )
 val stalledSession=MediaSession()
 stalledGate.sessionSupplier={stalledSession}
 stalledGate.play()
 checkOutcome("Unattributed Play cannot consume a stall ticket",manualRequests==0&&stalledPlayer.playCount==0)
 stalledSession.controllerForCurrentRequest=MediaSession.ControllerInfo("org.michimusic.mobile")
 stalledGate.play()
 checkOutcome("Same-package callback without gesture lease is not human",manualRequests==0&&stalledPlayer.playCount==0)
 Wave2InAppManualPlayLease.arm(android.os.SystemClock.elapsedRealtime())
 stalledGate.play()
 checkOutcome("Human Play with already true playWhenReady consumes once",manualRequests==1&&stalledPlayer.playCount==0)
 stalledGate.play()
 checkOutcome("With no stall ticket ordinary playback delegates again",manualRequests==1&&stalledPlayer.playCount==1)
 stalledGate.setPlayWhenReady(false)
 checkOutcome("MediaSession pause revokes an in-flight ticket",cancelCount==1&&!stalledPlayer.ready)
 val x=Wave2Tier2SessionExclusions()
 x.markRejected(10,88200);x.markRejected(10,192000)
 checkOutcome("Multiple rejected rates survive in same USB session",x.snapshotFor(10)==setOf(88200,192000))
 checkOutcome("Other DAC is not excluded",!x.isRejected(11,88200))
 x.markRejected(-1,44100)
 checkOutcome("Invalid devices rejected",x.snapshotFor(-1).isEmpty())
 x.clearDevice(10)
 checkOutcome("Disconnect clears only its own lease",x.snapshotFor(10).isEmpty())
}
KOTLIN_RUNR24
kotlinc "$TMP"/*.kt \
  "$ROOT/player/src/main/java/org/michimusic/player/UsbHotplugMediaSessionPlayPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/Wave2ManualStallRetryPolicy.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/Wave2MediaSessionPlayGatePlayer.kt" \
  "$ROOT/player/src/main/java/org/michimusic/player/wave2/Wave2Tier2SessionExclusions.kt" \
  -include-runtime -d "$TMP/r24.jar"
java -jar "$TMP/r24.jar"
python3 - "$ROOT" <<'PYTHON_CHECK'
from pathlib import Path
import sys
p=Path(sys.argv[1])
service=(p/'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt').read_text()
controller=(p/'player/src/main/java/org/michimusic/player/PlayerController.kt').read_text()
manager=(p/'player/src/main/java/org/michimusic/player/UsbDacManager.kt').read_text()
provider=(p/'player/src/main/java/org/michimusic/player/wave2/Wave2SwitchingAudioOutputProvider.kt').read_text()
checks={
 'MediaSession wrapped by PlayGate': 'MediaLibrarySession.Builder(this, guardedPlayer, callback)' in service,
 'Session command supplier bound': 'guardedPlayer.sessionSupplier = { mediaLibrarySession }' in service,
 'Service identity fence adapted': 'mediaLibrarySession?.player === sessionPlayGatePlayer' in service,
 'Raw engine recovery authorization retained': 'UsbHotplugResumeCompletion.permits(' in controller,
 'Provider sole AudioTrack lease': 'providerOwnsAudioTrackLifecycle: Boolean = true' in controller,
 'Playback intent epoch corrected': 'expected.track.intentGeneration' in controller,
 'Error excludes rate after clearing HAL': 'tier2Exclusions.markRejected(deviceId, sampleRateHz)' in manager and 'clearTier2BitPerfect(deviceId)' in manager,
 'Session exclusions revoked on USB detach': 'tier2Exclusions.clearDevice(lost.id)' in manager,
 'PCM buffering mitigation connected': 'setAudioTrackBufferSizeProvider(' in provider,
}
for name,good in checks.items():
 print(('PASS' if good else 'FAIL')+': '+name)
if not all(checks.values()): raise SystemExit(1)
print('R24_PLAY_GATE_WIRING=PASS')
PYTHON_CHECK
