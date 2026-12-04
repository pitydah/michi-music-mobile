package org.michimusic.player.wave2

private fun checkCase(name: String, test: () -> Unit) { test(); println("PASS " + name) }
fun main() {
    checkCase("autoDefaultsAndroidAndCannotManufactureExclusive") {
        val d = Wave2BackendSelectionPolicy.decide(BackendPreference.AUTOMATIC,
            BackendSelectionContext(isLocalPlaybackAuthority = true))
        check(d.target == AudioBackend.ANDROID_MEDIA3)
        check(d.reason == BackendDecisionReason.AUTO_ANDROID_DEFAULT)
    }
    checkCase("remoteNeverRequestsUSBLease") {
        val d = Wave2BackendSelectionPolicy.decide(BackendPreference.MICHI_USB_EXCLUSIVE,
            BackendSelectionContext(false, UsbCandidateReadiness(true, true, true, true, true)))
        check(!d.accepted && d.reason == BackendDecisionReason.REMOTE_ENDPOINT_UNSUPPORTED)
    }
    checkCase("usbMissingPermissionFailsClosed") {
        val d = Wave2BackendSelectionPolicy.decide(BackendPreference.MICHI_USB_EXCLUSIVE,
            BackendSelectionContext(true, UsbCandidateReadiness(deviceConnected = true)))
        check(!d.accepted && d.reason == BackendDecisionReason.USB_PERMISSION_REQUIRED)
    }
    checkCase("usbReadyOnlyProducesRequestedTarget") {
        val d = Wave2BackendSelectionPolicy.decide(BackendPreference.MICHI_USB_EXCLUSIVE,
            BackendSelectionContext(true, UsbCandidateReadiness(true, true, true, true, true)))
        check(d.accepted && d.target == AudioBackend.MICHI_USB_EXCLUSIVE)
    }
    checkCase("usbIsoOutIsOnlyCandidate") {
        val result = Wave2UsbHostClassifier.classify(listOf(Wave2UsbHostInterfaceFacts(1, 2, 0x20, 1,
            listOf(Wave2UsbHostEndpointFacts(1, 0)))))
        check(result.hasIsoOutCandidate && result.advertisesUac2Protocol)
        check(result.shouldInvestigate)
    }
    checkCase("usbNonAudioEndpointCannotClaimCandidate") {
        val result = Wave2UsbHostClassifier.classify(listOf(Wave2UsbHostInterfaceFacts(3, 1, 0, 0,
            listOf(Wave2UsbHostEndpointFacts(1, 0)))))
        check(!result.hasIsoOutCandidate && !result.shouldInvestigate)
    }
    checkCase("crossfeedBypassIsSampleExact") {
        val a = floatArrayOf(0.3f, -0.2f, 0.2f, 0.1f)
        val out = FloatArray(4)
        Wave2CrossfeedKernel(48000).process(a, out, active = false)
        check(a.contentEquals(out))
    }
    checkCase("crossfeedActiveMixRemainsFinite") {
        val k = Wave2CrossfeedKernel(48000, 0.15)
        repeat(2000) { k.processStereoFrame(0.9, -0.6) }
        check(k.frameLeft.isFinite() && k.frameRight.isFinite())
        check(k.frameLeft in -1.0..1.0 && k.frameRight in -1.0..1.0)
    }
    checkCase("crossfeedStrengthRejectsNaNAndOverLimit") {
        val k = Wave2CrossfeedKernel(48000)
        check(runCatching { k.setAmount(Double.NaN) }.isFailure)
        check(runCatching { k.setAmount(0.31) }.isFailure)
    }
    checkCase("crossfeedComplementaryMonoFlat") {
        for (rate in listOf(44100,48000,96000,192000)) for (mix in listOf(0.15,0.30)) {
            val k=Wave2CrossfeedKernel(rate,mix)
            for (hz in listOf(20.0,650.0,10000.0,20000.0)) {
                k.reset()
                repeat(2048) { i -> val x=0.75*kotlin.math.sin(2*kotlin.math.PI*hz*i/rate)
                    k.processStereoFrame(x,x); check(k.frameLeft==x && k.frameRight==x) }
            }
        }
    }
    checkCase("crossfeedPreservesStereoSumAndFloatOverrange") {
        val k=Wave2CrossfeedKernel(48000,0.30)
        repeat(2048) { i -> val l=kotlin.math.sin(i*0.17); val r=kotlin.math.cos(i*0.09)
            k.processStereoFrame(l,r); check(kotlin.math.abs(k.frameLeft+k.frameRight-l-r)<1e-12) }
        k.reset();k.processStereoFrame(1.25,1.25);check(k.frameLeft==1.25 && k.frameRight==1.25)
    }
    println("MEGA_WAVE_W2_PURE_JVM=11/11_PASS")
}
