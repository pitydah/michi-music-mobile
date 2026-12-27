package org.michimusic.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.diagnostics.SignalTruthDiagnosticsExporter
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.PcmFormat
import org.michimusic.core.models.SignalEvidenceType
import org.michimusic.core.models.SignalFlacIntegrityStatus
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalMeasurementCoverage
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEpistemicClass
import org.michimusic.core.models.SignalTruthEvidencePolicy
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthOwnerKey
import org.michimusic.core.models.SignalTruthPlaybackOccurrence
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.player.SignalTruthTracker
import org.michimusic.player.Wave2PostDspPcmObserver
import org.michimusic.player.metrology.SignalTruthFlacMd5Verifier
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * R4.1 end-to-end 5-layer pipeline verification:
 *   Wave2PostDspPcmObserver + SignalTruthFlacMd5Verifier
 *     -> SignalTruthTracker (single source of truth)
 *     -> SignalTruthSurfaceReader / SignalTruthRuntimeEvidenceGate
 *     -> Graph + FourAxis + DiagnosticsExporter (ST-R13 coherence)
 * Plus 7-state 500 ms Neon Flow causal activity contract & RT metrology budget baseline.
 */
class SignalTruthR41PipelineAndCoherenceTest {

    private var clockMs = 10_000L

    private fun buildStreamInfo(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSamples: Long,
        md5Hex: String,
    ): ByteArray {
        val data = ByteArray(34)
        data[0] = 0x10; data[1] = 0x00
        data[2] = 0x10; data[3] = 0x00
        data[10] = ((sampleRate ushr 12) and 0xFF).toByte()
        data[11] = ((sampleRate ushr 4) and 0xFF).toByte()
        data[12] = (((sampleRate and 0x0F) shl 4) or (((channels - 1) and 0x07) shl 1) or (((bitsPerSample - 1) ushr 4) and 0x01)).toByte()
        data[13] = ((((bitsPerSample - 1) and 0x0F) shl 4) or ((totalSamples ushr 32).toInt() and 0x0F)).toByte()
        data[14] = ((totalSamples ushr 24) and 0xFF).toByte()
        data[15] = ((totalSamples ushr 16) and 0xFF).toByte()
        data[16] = ((totalSamples ushr 8) and 0xFF).toByte()
        data[17] = (totalSamples and 0xFF).toByte()
        for (i in 0 until 16) {
            data[18 + i] = md5Hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return data
    }

    private fun generateStereoSinePcm16(fs: Int, frames: Int, dbFs: Double): ByteArray {
        val amp = 10.0.pow(dbFs / 20.0)
        val out = ByteBuffer.allocate(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val v = (amp * sin(2.0 * PI * 1000.0 * n / fs) * 32768.0)
                .roundToLong().coerceIn(-32768L, 32767L).toShort()
            out.putShort(v)
            out.putShort(v)
        }
        return out.array()
    }

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    @Test
    fun fullFiveLayerPipelinePropagatesTruePeakLufsAndFlacMd5SymmetricallyToUiAndExporter() {
        clockMs = 10_000L
        val fs = 48_000
        val frames = fs * 1 // 1.0 s -> enough for Momentary (400ms) & Integrated LUFS + True Peak X4
        val pcmBytes = generateStereoSinePcm16(fs, frames, -14.0)
        val refMd5 = md5Hex(pcmBytes)

        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { clockMs }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
        val verifier = SignalTruthFlacMd5Verifier()
        val tracker = SignalTruthTracker(
            elapsedClockMs = { clockMs },
            postDspPcmObserver = observer,
        )
        tracker.attachFlacMd5Verifier(verifier)

        val track = Track(
            id = "flac-1", title = "Sine 1kHz", artist = "Ref",
            album = "Test", format = "flac", bitrate = 1411,
            sampleRate = fs, channels = 2, filepath = "/test/sine.flac",
            source = TrackSource.LOCAL, sourceId = "local",
        )
        tracker.onMediaItemTransitionPending("flac-1", 10L, "sess-r41", "q-1")
        tracker.onTrackFileMetadata(track, null, 10L)
        tracker.setPlaybackActive(true)
        observer.beginMediaEpoch(10L)
        tracker.onPcmFormatDecoded(PcmFormat(fs, 2, 16, "pcm_s16le"), 10L, 1L)
        tracker.onAudioTrackInitialized(fs, 2, C.ENCODING_PCM_16BIT, 2L)
        tracker.onAudioTrackPlaybackSample(2L)

        // Start FLAC MD5 AFTER transition with full producer identity
        val gen = verifier.beginTrack(
            buildStreamInfo(fs, 2, 16, frames.toLong(), refMd5),
            fromFrameZero = true,
            mediaEpoch = 10L,
            trackKey = "local:flac-1",
            sessionId = "sess-r41",
            queueEntryId = "q-1",
            periodUidHash = 1,
            decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(
            gen, pcmBytes, pcmBytes.size, pcmBytes.size,
            bufferToken = 1L, outputPcmEncoding = C.ENCODING_PCM_16BIT,
        )
        observer.queueInput(ByteBuffer.wrap(pcmBytes))
        // Before EOS, coverage MUST be PARTIAL
        assertEquals(SignalMeasurementCoverage.PARTIAL, observer.currentStageReceipt().measurementCoverage)
        observer.queueEndOfStream()
        // Verify bit-identical pass-through
        val out = observer.getOutput()
        val outCopy = ByteArray(out.remaining()).also { out.get(it) }
        assertEquals(pcmBytes.size, outCopy.size)
        assertTrue(pcmBytes.contentEquals(outCopy))

        // Mid-stream: VERIFYING
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.VERIFYING, tracker.observation.value.flacMd5Status)

        // Finalize at EOS: MATCH
        verifier.finishAtEos(gen)
        tracker.recompute()

        val liveOccurrence = SignalTruthPlaybackOccurrence("sess-r41", 10L, "q-1", "flac-1", "local")
        val raw = tracker.observation.value
        val gated = SignalTruthSurfaceReader.read(
            observation = raw, visibleTrackId = "flac-1", visibleSourceId = "local",
            usesLocalDecoder = true, queueEntryId = "q-1",
            liveOccurrence = liveOccurrence, nowElapsedMs = clockMs,
        )
        // Verify live True Peak & LUFS arrived end-to-end
        assertEquals(SignalLevelState.VALOR_FINITO, gated.dspStatus.postDspTruePeakLevelState)
        assertNotNull(gated.dspStatus.postDspTruePeakSegmentDbtp)
        assertEquals(-14.0, gated.dspStatus.postDspTruePeakSegmentDbtp!!, 0.15)
        assertEquals("X4_POLYPHASE", gated.dspStatus.postDspTruePeakMode)
        assertEquals(SignalLevelState.VALOR_FINITO, gated.dspStatus.postDspLoudnessLevelState)
        assertEquals(-14.0, gated.dspStatus.postDspIntegratedLufs!!, 0.15)
        assertEquals(SignalMeasurementCoverage.COMPLETE, gated.dspStatus.postDspMeasurementCoverage)
        assertEquals(SignalFlacIntegrityStatus.MATCH, gated.flacMd5Status)
        assertEquals(SignalTruthEpistemicClass.E4_OBSERVED, gated.epistemicClass)
        assertEquals(clockMs, gated.lastPcmAdvanceElapsedMs)

        // Layer 5a (UI graph + 4-axis) vs Layer 5b (Exporter) symmetry (ST-R13)
        val ownerKey = SignalTruthOwnerKey(
            "local_phone", "LOCAL", "local", "flac-1", "q-1", "no-rtp-session",
            gated.trackGeneration, gated.audioTrackGeneration, gated.routeGeneration,
        )
        val provenance = SignalTruthResolver.resolveProvenance(gated, PlaybackEndpoint.LocalPhone, track, false)
        val graph = SignalTruthGraphProjector.project(
            provenance = provenance, observation = gated, destination = SignalDestination.LOCAL,
            ownerKey = ownerKey.toStableKey(), structuredOwnerKey = ownerKey,
            routeDescription = "Altavoz", routeObserved = true, nowElapsedMs = clockMs,
        )
        val fourAxis = SignalTruthFourAxisProjector.project(gated, graph)
        val exported = SignalTruthDiagnosticsExporter.createLocalReport(
            gated, clockMs, "q-1", "flac-1", "local", liveOccurrence,
        )
        assertEquals(ownerKey, graph.structuredOwnerKey)
        assertEquals(SignalTruthEpistemicClass.E4_OBSERVED, fourAxis.conversion.epistemicClass)
        assertTrue(exported.contains("epistemic_class=E4_OBSERVED"))
        assertTrue(exported.contains("post_dsp_true_peak_mode=X4_POLYPHASE"))
        val exportedLines = exported.lines().associate { line ->
            line.substringBefore('=') to line.substringAfter('=', "")
        }
        assertEquals(-14.0, exportedLines.getValue("post_dsp_true_peak_dbtp").toDouble(), 0.15)
        assertEquals(-14.0, exportedLines.getValue("post_dsp_lufs_integrated").toDouble(), 0.15)
        assertTrue(exported.contains("flac_md5_status=MATCH"))
        assertTrue(exported.contains("rtp_receiver_jitter=not_observed_from_mobile"))

        // ST-R13: Expired revision clears ALL live metrics simultaneously across UI & exporter
        val expiredNow = clockMs + 4_000L
        val expired = SignalTruthSurfaceReader.read(
            observation = raw, visibleTrackId = "flac-1", visibleSourceId = "local",
            usesLocalDecoder = true, queueEntryId = "q-1",
            liveOccurrence = liveOccurrence, nowElapsedMs = expiredNow,
        )
        assertNull(expired.dspStatus.postDspTruePeakSegmentDbtp)
        assertNull(expired.dspStatus.postDspIntegratedLufs)
        assertEquals(0L, expired.lastPcmAdvanceElapsedMs)
        val expiredExport = SignalTruthDiagnosticsExporter.createLocalReport(
            raw, expiredNow, "q-1", "flac-1", "local", liveOccurrence,
        )
        assertTrue(expiredExport.contains("post_dsp_true_peak_dbtp=unknown"))
        assertTrue(expiredExport.contains("post_dsp_lufs_integrated=unknown"))
    }

    @Test
    fun trackTransitionABPreventsInheritingPreviousFlacMd5Match() {
        clockMs = 5_000L
        val pcmBytes = generateStereoSinePcm16(48_000, 480, -12.0)
        val refMd5 = md5Hex(pcmBytes)
        val verifier = SignalTruthFlacMd5Verifier()
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        tracker.attachFlacMd5Verifier(verifier)

        val trackA = Track(
            id = "A", title = "A", artist = "Artist", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "/a.flac", sourceId = "local",
        )
        val trackB = Track(
            id = "B", title = "B", artist = "Artist", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "/b.flac", sourceId = "local",
        )

        tracker.onMediaItemTransitionPending("A", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(trackA, null, 1L)
        val genA = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5),
            fromFrameZero = true,
            mediaEpoch = 1L,
            trackKey = "local:A",
            sessionId = "s1",
            queueEntryId = "q1",
            periodUidHash = 1,
            decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genA, pcmBytes, pcmBytes.size, pcmBytes.size, 1L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genA)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // Transition to Track B BEFORE renderer calls beginTrack(B)
        tracker.onMediaItemTransitionPending("B", 2L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 2L)
        tracker.recompute()
        assertEquals("Track B MUST NOT inherit Track A's FLAC MATCH", SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)
        assertEquals(0L, tracker.observation.value.flacMd5MediaEpoch)
    }

    @Test
    fun gaplessFlacRaceAcceptsTrackBAndBlocksRepeatOneTrackA() {
        clockMs = 6_000L
        val pcmBytes = generateStereoSinePcm16(48_000, 480, -12.0)
        val refMd5 = md5Hex(pcmBytes)
        val verifier = SignalTruthFlacMd5Verifier()
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        tracker.attachFlacMd5Verifier(verifier)

        val trackA = Track(
            id = "A", title = "A", artist = "Artist", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "/a.flac", sourceId = "local",
        )
        val trackB = Track(
            id = "B", title = "B", artist = "Artist", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "/b.flac", sourceId = "local",
        )

        // Play A occurrence 1 to MATCH
        tracker.onMediaItemTransitionPending("A", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(trackA, null, 1L)
        val genA = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 1L, trackKey = "local:A", sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 1, decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genA, pcmBytes, pcmBytes.size, pcmBytes.size, 1L, C.ENCODING_PCM_16BIT)
        val resA = verifier.finishAtEos(genA)
        assertEquals("local:A", resA.trackKey)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // (a) Gapless A -> B race: renderer begins & finishes B with B's producer identity BEFORE main thread transition
        val genB = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 2L, trackKey = "local:B", sessionId = "s1", queueEntryId = "q2",
            periodUidHash = 2, decoderGeneration = 2L,
        )
        verifier.feedAcceptedPcmContainer(genB, pcmBytes, pcmBytes.size, pcmBytes.size, 2L, C.ENCODING_PCM_16BIT)
        val resB = verifier.finishAtEos(genB)
        assertEquals("local:B", resB.trackKey)
        tracker.onMediaItemTransitionPending("B", 2L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 2L)
        tracker.recompute()
        assertEquals("Gapless Track B started before transition must retain MATCH", SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // (b) Repeat-one B -> B: occurrence 2 MUST NOT inherit occurrence 1's MATCH when generation hasn't advanced
        tracker.onMediaItemTransitionPending("B", 3L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 3L)
        tracker.recompute()
        assertEquals("Repeat-one B -> B must NOT inherit previous occurrence MATCH", SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)
    }

    @Test
    fun neonFlowSevenStateCausalActivityContract() {
        val lastAdv = 10_000L
        val source = SignalStageUi("main:source", "main", "Archivo", "FLAC", SignalEvidenceType.DECLARED, "local_phone", 0L)
        val decode = SignalStageUi("main:decode", "main", "PCM", "48 kHz", SignalEvidenceType.OBSERVED, "local_phone", 0L, flowAccredited = true)
        val remoteUnconfirmed = SignalStageUi("rtp:remote-receiver", "rtp", "Receptor", "Desconocido", SignalEvidenceType.UNKNOWN, "remote_receiver", 0L)
        val graph = SignalGraphUi(
            "owner", SignalDestination.LOCAL,
            nodes = listOf(source, decode),
            edges = listOf(SignalEdgeUi("main:source", "main:decode", "main")),
        )
        // 1. PCM advancing within 500 ms -> active neon flow
        assertTrue(SignalTruthEvidencePolicy.isActivityFresh(lastAdv, lastAdv + 250L))
        assertTrue(SignalTruthFlowModel.eligibleEdges(graph, playbackActive = true).isNotEmpty())
        // 2. Pause -> stopped
        assertTrue(SignalTruthFlowModel.eligibleEdges(graph, playbackActive = false).isEmpty())
        // 3. Buffering without advance (lastAdv == 0) -> stopped
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(0L, lastAdv + 100L))
        // 4. Expired evidence (>= 500 ms without new sample advance) -> static
        assertTrue(SignalTruthEvidencePolicy.isActivityFresh(lastAdv, lastAdv + 499L))
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(lastAdv, lastAdv + 500L))
        assertFalse(SignalTruthEvidencePolicy.isActivityFresh(lastAdv, lastAdv + 900L))
        // 5. Track switch invalidates flow immediately via empty/fresh graph
        val emptyGraph = graph.copy(nodes = listOf(source), edges = emptyList())
        assertTrue(SignalTruthFlowModel.eligibleEdges(emptyGraph, playbackActive = true).isEmpty())
        // 6. DAC detach revokes observed route/edge
        val detachedNode = decode.copy(evidenceType = SignalEvidenceType.UNKNOWN, flowAccredited = false)
        assertTrue(SignalTruthFlowModel.eligibleEdges(graph.copy(nodes = listOf(source, detachedNode)), playbackActive = true).isEmpty())
        // 7. Unconfirmed remote receiver NEVER animates
        val remoteGraph = SignalGraphUi(
            "owner-r", SignalDestination.MICHI_STREAM,
            nodes = listOf(decode, remoteUnconfirmed),
            edges = listOf(SignalEdgeUi("main:decode", "rtp:remote-receiver", "rtp")),
        )
        assertTrue(SignalTruthFlowModel.eligibleEdges(remoteGraph, playbackActive = true).isEmpty())
    }

    @Test
    fun postDspObserverWithTruePeakAndLoudnessMeetsSoftwareRealTimeBudget() {
        val fs = 48_000
        val framesPerBuffer = 256 // 5.333 ms real-time audio quantum
        val bufferPeriodUs = framesPerBuffer * 1_000_000.0 / fs.toDouble()
        val pcm = generateStereoSinePcm16(fs, framesPerBuffer, -6.0)
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(1L)
        }
        // Warm-up JIT
        repeat(40) {
            observer.queueInput(ByteBuffer.wrap(pcm))
            observer.getOutput()
        }
        val runs = 200
        val durationsUs = DoubleArray(runs)
        for (i in 0 until runs) {
            val t0 = System.nanoTime()
            observer.queueInput(ByteBuffer.wrap(pcm))
            observer.getOutput()
            durationsUs[i] = (System.nanoTime() - t0) / 1_000.0
        }
        durationsUs.sort()
        val meanUs = durationsUs.average()
        val p99Us = durationsUs[(runs * 0.99).toInt().coerceAtMost(runs - 1)]
        println("R41_BM_POSTDSP_METROLOGY_US mean=${"%.1f".format(meanUs)} p99=${"%.1f".format(p99Us)} budget=${"%.1f".format(bufferPeriodUs)}")
        assertTrue("Expected mean < RT buffer period ($bufferPeriodUs us), got $meanUs us", meanUs < bufferPeriodUs)
    }

    // ST-AUD02: Strict producer identity rejects unowned mediaEpoch=0, late A after B, and A->B->A carryover
    @Test
    fun r42_flacMd5StrictProducerIdentityRejectsUnownedAndLateResults() {
        clockMs = 12_000L
        val pcm = generateStereoSinePcm16(48_000, 480, -12.0)
        val refMd5 = md5Hex(pcm)
        val verifier = SignalTruthFlacMd5Verifier()
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        tracker.attachFlacMd5Verifier(verifier)

        val trackA = Track(
            id = "A", title = "A", artist = "Art", album = "Alb", format = "flac",
            bitrate = 1411, sampleRate = 48_000, channels = 2, filepath = "/a.flac", sourceId = "local",
        )
        val trackB = Track(
            id = "B", title = "B", artist = "Art", album = "Alb", format = "flac",
            bitrate = 1411, sampleRate = 48_000, channels = 2, filepath = "/b.flac", sourceId = "local",
        )

        // 1. Unowned mediaEpoch=0 with non-null sessionId/queueEntryId MUST stay IDLE
        tracker.onMediaItemTransitionPending("A", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(trackA, null, 1L)
        val genUnowned = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 0L, trackKey = "local:A", sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 42, decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genUnowned, pcm, pcm.size, pcm.size, 1L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genUnowned)
        tracker.recompute()
        assertEquals("Unowned epoch=0 result with producer identity must be rejected", SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)

        // 2. Properly owned A matches
        val genA1 = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 1L, trackKey = "local:A", sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 42, decoderGeneration = 2L,
        )
        verifier.feedAcceptedPcmContainer(genA1, pcm, pcm.size, pcm.size, 2L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genA1)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // 3. Transition to B -> late A result MUST NOT leak onto B
        tracker.onMediaItemTransitionPending("B", 2L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 2L)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)

        // 4. Transition A -> B -> A (new occurrence q3, epoch 3) MUST NOT inherit old A (q1, epoch 1)
        tracker.onMediaItemTransitionPending("A", 3L, "s1", "q3")
        tracker.onTrackFileMetadata(trackA, null, 3L)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)
    }

    // ST-AUD03: Coverage reports all 5 states (NONE, WARMING_UP, PARTIAL, COMPLETE, DISCONTINUOUS)
    @Test
    fun r42_postDspCoverageReportsAllFiveStates() {
        var t = 1_000L
        val fs = 48_000
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { t }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
        }
        assertEquals(SignalMeasurementCoverage.NONE, observer.currentStageReceipt().measurementCoverage)

        // Clean start < 400 ms -> WARMING_UP
        observer.beginMediaEpoch(1L)
        val shortPcm = generateStereoSinePcm16(fs, fs / 10, -14.0) // 100 ms
        observer.queueInput(ByteBuffer.wrap(shortPcm))
        assertEquals(SignalMeasurementCoverage.WARMING_UP, observer.currentStageReceipt().measurementCoverage)

        // >= 400 ms -> PARTIAL
        val morePcm = generateStereoSinePcm16(fs, fs / 2, -14.0) // 500 ms
        t += 250L
        observer.queueInput(ByteBuffer.wrap(morePcm))
        assertEquals(SignalMeasurementCoverage.PARTIAL, observer.currentStageReceipt().measurementCoverage)

        // Clean EOS from beginMediaEpoch -> COMPLETE
        observer.queueEndOfStream()
        assertEquals(SignalMeasurementCoverage.COMPLETE, observer.currentStageReceipt().measurementCoverage)

        // Mid-stream flush (seek) -> DISCONTINUOUS
        observer.flush()
        t += 250L
        observer.queueInput(ByteBuffer.wrap(morePcm))
        assertEquals(SignalMeasurementCoverage.DISCONTINUOUS, observer.currentStageReceipt().measurementCoverage)

        // ST-AUD03 (DeepSeek MEDIUM): early digital silence (< 400 ms) must report WARMING_UP, not PARTIAL
        observer.beginMediaEpoch(2L)
        observer.queueInput(ByteBuffer.wrap(ByteArray((fs / 10) * 4))) // 100 ms silence
        assertEquals(SignalMeasurementCoverage.WARMING_UP, observer.currentStageReceipt().measurementCoverage)
    }

    // ST-AUD05: DSP receipt timestamp does NOT rejuvenate on read-clock calls
    @Test
    fun r42_dspReceiptDoesNotRejuvenateOnReadClock() {
        clockMs = 10_000L
        val peq = org.michimusic.player.HeadphonePeqAudioProcessor(elapsedClockMs = { clockMs })
        val track = Track(
            id = "peq-t", title = "PEQ", artist = "A", album = "B", format = "flac",
            bitrate = 1411, sampleRate = 48_000, channels = 2, filepath = "/p.flac", sourceId = "local",
        )
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs }, headphonePeq = peq)
        peq.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        peq.flush()
        tracker.onMediaItemTransitionPending("peq-t", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(track, null, 1L)
        tracker.setPlaybackActive(true)
        tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 1L, 1L)
        tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 1L)
        peq.queueInput(ByteBuffer.wrap(generateStereoSinePcm16(48_000, 256, -12.0)))
        peq.getOutput()
        tracker.recompute()
        val firstObserved = tracker.observation.value.dspStatus.postDspObservedAtElapsedMs
        val firstReceipts = tracker.observation.value.evidenceReceipts
            .filter { it.stage == SignalTruthEvidenceStage.PCM_PROCESSOR }
            .map { it.observedAtElapsedMs }

        // Advance clock by 20s WITHOUT processing any new audio buffer
        clockMs += 20_000L
        tracker.recompute()
        val afterStaleReceipts = tracker.observation.value.evidenceReceipts
            .filter { it.stage == SignalTruthEvidenceStage.PCM_PROCESSOR }
            .map { it.observedAtElapsedMs }
        assertTrue(
            "Stale DSP receipt (>15s without new buffer) must NOT rejuvenate to $clockMs (first=$firstReceipts, after=$afterStaleReceipts, postDsp=$firstObserved)",
            afterStaleReceipts.none { (it ?: 0L) >= clockMs },
        )
    }

    // ST-AUD06: Sustained multi-rate/multi-depth benchmark + 60/120 min loudness O(1) proof with p95/p99/max
    @Test
    fun r42_sustainedMetrologyBenchmark60And120Minutes() {
        val configs = listOf(
            Triple(48_000, C.ENCODING_PCM_16BIT, 256),
            Triple(96_000, C.ENCODING_PCM_24BIT, 512),
            Triple(192_000, C.ENCODING_PCM_32BIT, 1024),
        )
        for ((fs, enc, frames) in configs) {
            val bps = when (enc) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                else -> 4
            }
            val pcm = ByteArray(frames * 2 * bps)
            val observer = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
                configure(AudioProcessor.AudioFormat(fs, 2, enc))
                flush()
                beginMediaEpoch(1L)
            }
            // Warm up JIT on the configured observer before measuring p95/p99/max
            repeat(20) {
                observer.queueInput(ByteBuffer.wrap(pcm))
                observer.getOutput()
            }
            val runs = 120
            val durUs = DoubleArray(runs)
            val budgetUs = frames * 1_000_000.0 / fs.toDouble()
            for (i in 0 until runs) {
                val t0 = System.nanoTime()
                observer.queueInput(ByteBuffer.wrap(pcm))
                observer.getOutput()
                durUs[i] = (System.nanoTime() - t0) / 1_000.0
            }
            durUs.sort()
            val p95 = durUs[(runs * 0.95).toInt().coerceAtMost(runs - 1)]
            val p99 = durUs[(runs * 0.99).toInt().coerceAtMost(runs - 1)]
            val max = durUs.last()
            println("R42_BM fs=$fs enc=$enc p95=${"%.1f".format(p95)} p99=${"%.1f".format(p99)} max=${"%.1f".format(max)} budget=${"%.1f".format(budgetUs)}")
            assertTrue("p95 ($p95 us) must stay below RT budget ($budgetUs us) for $fs Hz enc=$enc", p95 < budgetUs)
            assertTrue("p99 ($p99 us) must stay below 2x RT budget (${budgetUs * 2} us) for $fs Hz enc=$enc", p99 < budgetUs * 2.0)
            assertTrue("max ($max us) must be finite positive", max.isFinite() && max > 0.0)
        }

        // Direct 60-min (36,000) and 120-min (72,000) O(1) appendBlockEnergy() latency benchmark
        // runs inside :player SignalTruthMetrologyTest.r42_loudnessAppendBlockEnergyStaysO1At60And120Minutes.
    }
}
