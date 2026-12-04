package org.michimusic.player

private object Checks {
    var count = 0
    fun yes(condition: Boolean, message: String) {
        if (!condition) error("R16_USB_RESUME_COMMIT:$message")
        count++
    }
}
private val id = UsbHotplugRecoveryIdentity(2, 4, "song/c", "row-c", "content://music/c", 0, 70000, 8, 22)
private val expected = UsbHotplugResumeCompletion.Expected(31, 42, id, 17, 9)
private fun observed() = UsbHotplugResumeCompletion.Observed(
    31, null, 42, false, true, true, true, id, false, 17, 9)
fun main() {
    val before = observed()
    Checks.yes(UsbHotplugResumeCompletion.permits(expected, before), "valid user-commit")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(queueGeneration=32)), "queue replaced")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(pendingSpeakerId=42)), "still pending")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(authorizedSpeakerId=null)), "speaker revoked")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(authorizedSpeakerId=43)), "different speaker")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(recoveryRequired=true)), "unplug latch")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(nativeSpeakerMatches=false)), "not native speaker")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(outputIsLocalPhone=false)), "remote handoff")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(playbackIntentPermitsOriginalGeneration=false)), "MI transfer")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(controllerReleased=true)), "closed controller")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=null)), "missing media")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(mediaId="song/d"))), "track replaced")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(queueEntryId="row-d"))), "same ID different occurrence")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(ownerRevision=9))), "route authority revision")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(intentGeneration=23))), "MI generation changed")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(clippingEndMs=69000))), "clip changed")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(track=id.copy(uri="content://music/d"))), "different physical source")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected.copy(queueGeneration=-1),before), "invalid original generation")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected.copy(speakerId=-1),before), "invalid speaker")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(routeGeneration=18)), "topology changed even with same device ID")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,before.copy(cancellationGeneration=10)), "pause or focus cancelled original gesture")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected.copy(routeGeneration=-1),before.copy(routeGeneration=-1)), "invalid topology epoch")
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected.copy(cancellationGeneration=-1),before.copy(cancellationGeneration=-1)), "invalid cancellation epoch")
    // A reentrant `player.play()` can invalidate the lease after the first test.
    var current = before
    Checks.yes(UsbHotplugResumeCompletion.permits(expected,current), "before play")
    current = current.copy(authorizedSpeakerId=null, recoveryRequired=true)
    Checks.yes(!UsbHotplugResumeCompletion.permits(expected,current), "after play must revoke")
    for (local in listOf(false,true)) for (usb in listOf(false,true))
        for (exclusive in listOf(false,true)) for (loss in listOf(false,true)) {
            Checks.yes(UsbHotplugResumeCompletion.requireFreshPlayAfterFocusLoss(local,usb,exclusive,loss)==
                (local && loss && (usb||exclusive)),"focus ownership matrix $local/$usb/$exclusive/$loss")
        }
    Checks.yes(Checks.count >= 21,"coverage")
    println("MEGA_WAVE_R16_USB_RESUME_COMMIT=${Checks.count}/${Checks.count} PASS")
}
