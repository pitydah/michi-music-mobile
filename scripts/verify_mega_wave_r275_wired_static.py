#!/usr/bin/env python3
# source-level static verifier
from pathlib import Path
import sys
root=Path(sys.argv[1])
player=(root/'player/src/main/java/org/michimusic/player/PlayerController.kt').read_text()
service=(root/'player/src/main/java/org/michimusic/player/MichiPlaybackService.kt').read_text()
media=(root/'player/src/main/java/org/michimusic/player/Wave2MediaSessionPlayGatePlayer.kt').read_text()
audio=(root/'player/src/main/java/org/michimusic/player/AudioController.kt').read_text()
usb=(root/'player/src/main/java/org/michimusic/player/UsbDacManager.kt').read_text()
usbui=(root/'player/src/main/java/org/michimusic/player/Wave2UsbExclusiveUiControls.kt').read_text()
checks={
 "USB pause arms exact-entry resume only": 'usbResumeAfterPauseEntry = entry' in player and 'usbResumeAfterPauseEntry !== previous' in player,
 "USB Play rebuilds through existing authorized direct transaction": 'reprepareForAuthorizedPlay(this@PlayerController, previous, anchor, context)' in player and 'controller.captureUsbReentryAnchor(previous) != anchor' in usbui,
 "Generic Play cannot renew ISO IN": 'previous.allowImplicitFeedbackCapture' in player and '!it.offer.requiresImplicitCapture' in usbui,
 "USB rebuild stays single-flight and cancellable": 'usbResumeInProgress || exclusiveLabTransition' in player and 'manualStallCancellationGeneration.get() != anchor.cancellation' in player,
 "Pending rebuild UI toggle is Pause": 'if (Wave2UsbExclusiveUiControls.hasPendingAuthorizedResume()) return true' in audio,
 "Stop and Seek cancel rather than arm resume": 'guardedPlayer.onStopCommand' in service and 'controller.onUsbSeekCommand()' in service and 'onSeekCommand?.invoke()' in media,
 "Service forwards synchronous Play to actual PlayerController": 'controller.onAuthorizedManualStallPlay(origin)' in service,
 "Play wrapper differentiates already-true playWhenReady": 'onManualStallPlay(origin)' in media and 'override fun play()' in media,
 "In-app gesture requires one-use proof": 'Wave2InAppManualPlayLease.consume(' in media,
 "Only dedicated AudioController human Play arms proof": audio.count('Wave2InAppManualPlayLease.arm(')==1 and 'override fun playFromUserGesture()' in audio,
 "MediaSession pause revokes pending retry": 'override fun pause()' in media and 'onManualStallPause()' in media,
 "Watchdog creates ticket but cannot play": 'manualStallRetryGate.offer(' in player and 'Media3 stall: a fresh human Play' in player,
 "Actual renderer reset uses existing fenced helper": 'UsbHotplugRendererRecovery.reinitializePaused(' in player,
 "One-shot policy used at real mutation site": 'manualStallRetryGate.consume(' in player,
 "Physical topology and selection bump lease": usb.count('manualStallRouteEpoch.incrementAndGet()')>=3,
 "Renderer lease and topology lease are separated": 'manager.manualStallRouteGeneration' in player and 'activeTrackGeneration' in player,
 "USB detach revokes pending stall authorization": 'val disconnectCallback: () -> Unit = {\n                invalidateManualStallTicket()' in player,
}
for name,ok in checks.items(): print(('PASS' if ok else 'FAIL')+': '+name)
if not all(checks.values()): raise SystemExit(1)
print(f'R275_WIRED_STATIC={len(checks)}/{len(checks)} PASS (source-level; Android NOT_RUN)')
