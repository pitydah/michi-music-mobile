package org.michimusic.player.wave2

import kotlinx.coroutines.runBlocking
import org.michimusic.player.PeqBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class Wave2R1ContractsTest {
    private val ready = UsbCandidateReadiness(true, true, true, true, true)
    private val local = BackendSelectionContext(true, ready)
    private val snapshot = Wave2PlaybackSnapshot(
        "track-7", listOf("track-6", "track-7"), 1, 42_000L,
        Wave2TransportState.PAUSED, "local_phone",
    )

    private class FakePort(val original: Wave2PlaybackSnapshot) : Wave2BackendSwitchPort {
        var effective = AudioBackend.ANDROID_MEDIA3
        var current = original
        var failPrepare = false
        var failHandoff = false
        var failRollback = false
        var leakAutoplay = false
        var calls = 0
        var safePausedCalled = false
        override fun activeBackend() = effective
        override fun snapshot() = current
        override suspend fun prepareSilent(target: AudioBackend, before: Wave2PlaybackSnapshot): Boolean {
            calls++
            return !failPrepare
        }
        override suspend fun switchPrepared(target: AudioBackend, before: Wave2PlaybackSnapshot) {
            calls++
            if (failHandoff) throw IllegalStateException("Injected failure")
            effective = target
            if (leakAutoplay) current = current.copy(transport = Wave2TransportState.PLAYING)
        }
        override fun observedBackend(): AudioBackend? = effective
        override suspend fun rollbackSilent(previous: AudioBackend, before: Wave2PlaybackSnapshot): Boolean {
            calls++
            if (failRollback) return false
            effective = previous
            current = before
            return true
        }
        override suspend fun enterSafePaused(before: Wave2PlaybackSnapshot) {
            safePausedCalled = true
            current = current.copy(transport = Wave2TransportState.PAUSED)
        }
    }

    @Test fun backendSwitchPreservesPausedQueueAndTrack() = runBlocking {
        val port = FakePort(snapshot)
        val result = Wave2BackendCoordinator(port).select(BackendPreference.MICHI_USB_EXCLUSIVE, local)
        assertEquals(Wave2BackendPhase.ACTIVE, result.phase)
        assertEquals(AudioBackend.MICHI_USB_EXCLUSIVE, result.effective)
        assertFalse(result.bitPerfectVerified)
        assertEquals(snapshot, port.current)
    }

    @Test fun rejectedRemoteNeverTouchesPort() = runBlocking {
        val port = FakePort(snapshot)
        val result = Wave2BackendCoordinator(port).select(BackendPreference.MICHI_USB_EXCLUSIVE, local.copy(isLocalPlaybackAuthority = false))
        assertEquals(Wave2BackendPhase.REJECTED, result.phase)
        assertEquals(0, port.calls)
    }

    @Test fun failedPreflightNeverTouchesPlayback() = runBlocking {
        val port = FakePort(snapshot)
        port.failPrepare = true
        val result = Wave2BackendCoordinator(port).select(BackendPreference.MICHI_USB_EXCLUSIVE, local)
        assertEquals(Wave2BackendPhase.REJECTED, result.phase)
        assertEquals(AudioBackend.ANDROID_MEDIA3, port.effective)
        assertEquals(1, port.calls)
    }

    @Test fun unexpectedAutoplayForcesRollback() = runBlocking {
        val port = FakePort(snapshot)
        port.leakAutoplay = true
        val result = Wave2BackendCoordinator(port).select(BackendPreference.MICHI_USB_EXCLUSIVE, local)
        assertEquals(Wave2BackendPhase.ROLLBACK, result.phase)
        assertEquals(AudioBackend.ANDROID_MEDIA3, port.effective)
        assertEquals(snapshot, port.current)
    }

    @Test fun failedRollbackEndsInSafePausedNotSilentSpeakerFallback() = runBlocking {
        val port = FakePort(snapshot)
        port.failHandoff = true
        port.failRollback = true
        val result = Wave2BackendCoordinator(port).select(BackendPreference.MICHI_USB_EXCLUSIVE, local)
        assertEquals(Wave2BackendPhase.SAFE_PAUSED, result.phase)
        assertNull(result.effective)
        assertTrue(port.safePausedCalled)
    }

    @Test fun naturallyAdvancingPlayingPositionMayPassWithinMeasuredElapsed() {
        val playing = snapshot.copy(transport = Wave2TransportState.PLAYING)
        val after = playing.copy(positionMs = playing.positionMs + 320L)
        assertTrue(Wave2TransitionInvariants.violationsWithElapsed(playing, after, 320, 0).isEmpty())
        assertTrue(Wave2TransitionViolation.POSITION_DRIFT in
            Wave2TransitionInvariants.violationsWithElapsed(playing, after, 0, 100))
    }

    @Test fun pausedPositionNeverAdvancesWithWallClock() {
        val after = snapshot.copy(positionMs = snapshot.positionMs + 600)
        assertTrue(Wave2TransitionViolation.POSITION_DRIFT in
            Wave2TransitionInvariants.violationsWithElapsed(snapshot, after, 2000, 100))
    }

    @Test fun candidateUsbDescriptorDoesNotCertifyPcmOrReadiness() {
        val bytes = byteArrayOf(
            9, 4, 0, 1, 1, 1, 2, 0, 0, // interface: audio streaming alt1
            7, 5, 1, 1, 0, 2, 1, // isochronous OUT endpoint
        )
        val result = Wave2UsbDescriptorProbe.inspect(bytes)
        assertTrue(result.potentialUacStreamingDevice)
        assertNull(result.uacSpecBcd)
        assertEquals(1, result.audioStreamingAlternates.size)
    }

    @Test fun malformedUsbDescriptorsFailClosed() {
        assertFalse(Wave2UsbDescriptorProbe.inspect(byteArrayOf(0, 4)).structurallyValid)
        assertFalse(Wave2UsbDescriptorProbe.inspect(byteArrayOf(9, 4, 0, 0)).structurallyValid)
        assertFalse(Wave2UsbDescriptorProbe.inspect(ByteArray(17_000)).structurallyValid)
    }

    @Test fun graphPolicyNeverAllowsUncertifiedBitPerfect() {
        val conflicts = Wave2AudioGraphPolicy.conflicts(Wave2AudioGraphRequest(
            true, true, false, true, true, false, false, false,
        ))
        assertTrue(Wave2AudioGraphConflict.DSP_CONFLICTS_WITH_BIT_PERFECT in conflicts)
        assertTrue(Wave2AudioGraphConflict.USB_RUNTIME_NOT_CERTIFIED in conflicts)
    }

    @Test fun crossfeedBypassIsBitIdentical() {
        val kernel = Wave2CrossfeedKernel(48_000)
        val source = floatArrayOf(0.7f, 0f, -0.5f, 0.5f)
        val output = FloatArray(source.size)
        kernel.process(source, output, active = false)
        assertTrue(source.contentEquals(output))
    }

    @Test fun crossfeedMovesSomeLowFrequencySignalToOppositeChannel() {
        val kernel = Wave2CrossfeedKernel(48_000, 0.2)
        val source = FloatArray(480 * 2) { if (it % 2 == 0) 0.8f else 0f }
        val output = FloatArray(source.size)
        kernel.process(source, output)
        assertTrue(output[479 * 2 + 1] > 0f)
        assertTrue(output.all { it.isFinite() && it in -1f..1f })
    }

    @Test fun evidenceCannotMarkVerifiedWithoutTrace() {
        var thrown = false
        try { Wave2AudioBackendEvidence(AudioBackend.ANDROID_MEDIA3, Wave2EvidenceLevel.VERIFIED) }
        catch (_: IllegalArgumentException) { thrown = true }
        assertTrue(thrown)
    }

    @Test fun validCueWithTwoTracksAndSeparateIndex() {
        val cue = """TITLE "Album"\nFILE "side-a.flac" WAVE\n  TRACK 01 AUDIO\n    TITLE "Intro"\n    INDEX 01 00:00:00\n  TRACK 02 AUDIO\n    TITLE "Next"\n    INDEX 00 02:59:70\n    INDEX 01 03:00:00""".replace("\\n", "\n")
        val result = Wave2CueSheetParser.parse(cue)
        assertEquals(2, result.tracks.size)
        assertEquals(13_500L, result.tracks[1].index01Frames)
        assertEquals("Album", result.albumTitle)
    }

    @Test fun peqEstimatorNeutralProfileNeedsNoHeadroom() {
        val bands = listOf(PeqBand(60f, 0f, 1f), PeqBand(2000f, 0f, 1f))
        val result = Wave2PeqResponseEstimator.estimate(bands, 48_000)
        assertEquals(0.0, result.recommendedPreampDb, 0.0)
        assertEquals(0.0, result.conservativeBoundDb, 0.0)
    }

    @Test fun peqEstimatorNeverExceedsConservativeCeiling() {
        val bands = listOf(PeqBand(60f, 12f, .7f), PeqBand(8000f, 12f, 1.2f))
        val result = Wave2PeqResponseEstimator.estimate(bands, 96_000)
        assertTrue(result.peakBoostDbSampled > 10.0)
        assertTrue(result.recommendedPreampDb <= result.conservativeBoundDb)
        assertTrue(result.recommendedPreampDb >= result.peakBoostDbSampled)
        assertEquals(24.0, result.conservativeBoundDb, 0.0)
    }

    @Test fun cueRejectsImpossibleFrameTiming() {
        val cue = "FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:75"
        var thrown = false
        try { Wave2CueSheetParser.parse(cue) }
        catch (_: Wave2CueSheetParser.CueFormatException) { thrown = true }
        assertTrue(thrown)
    }

    @Test fun tpdfQuantizerDeterministicallyProducesBoundedSamples() {
        val a = Wave2TpdfQuantizer(0x12345678L)
        val b = Wave2TpdfQuantizer(0x12345678L)
        val seqA = (0 until 100).map { a.quantize(0.0, 16) }
        val seqB = (0 until 100).map { b.quantize(0.0, 16) }
        assertEquals(seqA, seqB)
        assertTrue(seqA.any { it != 0 })
        assertTrue(seqA.all { it in -1..1 })
    }

    @Test fun tpdfQuantizerClampsTruePeakAndRejectsNaN() {
        val dither = Wave2TpdfQuantizer(123L)
        repeat(200) {
            assertTrue(dither.quantize(1.0, 24) in 8388606..8388607)
            assertTrue(dither.quantize(-1.0, 24) in -8388608..-8388607)
        }
        var thrown = false
        try { dither.quantize(Double.NaN, 16) } catch (_: IllegalArgumentException) { thrown = true }
        assertTrue(thrown)
    }

    @Test fun graphPlannerKeepsLocalHeadphoneDSPAfterRtpTap() {
        val pipeline = Wave2AudioGraphRequest(false, true, true, true, true, false, true, false).plannedStages()
        assertTrue(pipeline.indexOf(Wave2AudioStage.RTP_TAP) < pipeline.indexOf(Wave2AudioStage.PERSONAL_PEQ))
        assertTrue(pipeline.indexOf(Wave2AudioStage.PERSONAL_PEQ) < pipeline.indexOf(Wave2AudioStage.PERSONAL_CROSSFEED))
        assertTrue(pipeline.indexOf(Wave2AudioStage.TPDF_DITHER) < pipeline.indexOf(Wave2AudioStage.OUTPUT_SINK))
    }

    @Test fun graphPlannerCannotPutHeadphoneDspOnRemoteEndpoint() {
        val pipeline = Wave2AudioGraphRequest(false, false, true, true, true, false, false, false).plannedStages()
        assertFalse(Wave2AudioStage.PERSONAL_PEQ in pipeline)
        assertFalse(Wave2AudioStage.PERSONAL_CROSSFEED in pipeline)
    }

    @Test fun remoteHostAudioGraphHasNoLocalPipeline() {
        val pipeline = Wave2AudioGraphRequest(false, false, true, true, true, true, true, true,
            remoteHostOwnsDecoder = true).plannedStages()
        assertTrue(pipeline.isEmpty())
    }

    @Test fun streamAudioGraphStopsAtNetworkSinkWithoutPersonalDSP() {
        val pipeline = Wave2AudioGraphRequest(false, false, true, true, true, true, true, true).plannedStages()
        assertTrue(Wave2AudioStage.RTP_TAP in pipeline)
        assertTrue(Wave2AudioStage.NETWORK_SINK in pipeline)
        assertFalse(Wave2AudioStage.PERSONAL_PEQ in pipeline)
        assertFalse(Wave2AudioStage.SAMPLE_RATE_CONVERSION in pipeline)
        assertFalse(Wave2AudioStage.TPDF_DITHER in pipeline)
    }

    @Test fun truncatedDescriptorFuzzNeverCrashesScanner() {
        val rng = java.util.Random(123L)
        repeat(1000) {
            val bytes = ByteArray(rng.nextInt(240))
            rng.nextBytes(bytes)
            Wave2UsbDescriptorProbe.inspect(bytes)
        }
    }

    @Test fun cueRejectsPathTraversal() {
        val cue = "FILE \"../out.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 00:00:00"
        var thrown = false
        try { Wave2CueSheetParser.parse(cue) }
        catch (_: Wave2CueSheetParser.CueFormatException) { thrown = true }
        assertTrue(thrown)
    }

    @Test fun cueRejectsDuplicateOrDescendingIndices() {
        val cue = "FILE \"a.flac\" WAVE\nTRACK 01 AUDIO\nINDEX 01 03:00:00\nTRACK 02 AUDIO\nINDEX 01 02:00:00"
        var thrown = false
        try { Wave2CueSheetParser.parse(cue) }
        catch (_: Wave2CueSheetParser.CueFormatException) { thrown = true }
        assertTrue(thrown)
    }
}
