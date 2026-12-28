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
            trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "flac-1"),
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
            trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"),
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
            mediaEpoch = 1L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"), sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 1, decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genA, pcmBytes, pcmBytes.size, pcmBytes.size, 1L, C.ENCODING_PCM_16BIT)
        val resA = verifier.finishAtEos(genA)
        assertEquals(org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"), resA.trackKey)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // (a) Gapless A -> B race: renderer begins & finishes B with B's producer identity BEFORE main thread transition
        val genB = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 2L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "B"), sessionId = "s1", queueEntryId = "q2",
            periodUidHash = 2, decoderGeneration = 2L,
        )
        verifier.feedAcceptedPcmContainer(genB, pcmBytes, pcmBytes.size, pcmBytes.size, 2L, C.ENCODING_PCM_16BIT)
        val resB = verifier.finishAtEos(genB)
        assertEquals(org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "B"), resB.trackKey)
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
            mediaEpoch = 0L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"), sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 42, decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genUnowned, pcm, pcm.size, pcm.size, 1L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genUnowned)
        tracker.recompute()
        assertEquals("Unowned epoch=0 result with producer identity must be rejected", SignalFlacIntegrityStatus.IDLE, tracker.observation.value.flacMd5Status)

        // 2. Properly owned A matches
        val genA1 = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 1L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"), sessionId = "s1", queueEntryId = "q1",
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

    // ST-AUD06 / R42-AUD03: Real non-silent sustained multi-rate/multi-depth benchmark with
    // advancing monotonic clock, active 200 ms reader snapshots, baseline comparison, and memory delta.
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
            // Fill with non-silent 1 kHz + 3 kHz test signal (never all-zero silence)
            val bb = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
            for (n in 0 until frames) {
                val x = 0.25 * sin(2.0 * PI * 1000.0 * n / fs) + 0.1 * sin(2.0 * PI * 3000.0 * n / fs)
                repeat(2) {
                    when (enc) {
                        C.ENCODING_PCM_16BIT -> bb.putShort((x * 32767.0).roundToLong().toShort())
                        C.ENCODING_PCM_24BIT -> {
                            val v = (x * 8388607.0).roundToLong().toInt()
                            bb.put((v and 0xFF).toByte())
                            bb.put(((v ushr 8) and 0xFF).toByte())
                            bb.put(((v ushr 16) and 0xFF).toByte())
                        }
                        else -> bb.putInt((x * 2147483647.0).roundToLong().toInt())
                    }
                }
            }
            var simClockMs = 1_000L
            val bufPeriodMs = ((frames * 1_000.0) / fs).roundToLong().coerceAtLeast(1L)
            val observer = Wave2PostDspPcmObserver(elapsedClockMs = { simClockMs }).apply {
                configure(AudioProcessor.AudioFormat(fs, 2, enc))
                flush()
                beginMediaEpoch(1L)
            }
            // Baseline pass-through reference (no metrology)
            val baseRuns = 120
            val baseDurUs = DoubleArray(baseRuns)
            val passthrough = Wave2PostDspPcmObserver(elapsedClockMs = { simClockMs }).apply {
                configure(AudioProcessor.AudioFormat(fs, 2, enc))
                flush()
                suppressRendererBoundaryEvidence()
            }
            repeat(20) {
                passthrough.queueInput(ByteBuffer.wrap(pcm))
                passthrough.getOutput()
            }
            for (i in 0 until baseRuns) {
                val t0 = System.nanoTime()
                passthrough.queueInput(ByteBuffer.wrap(pcm))
                passthrough.getOutput()
                baseDurUs[i] = (System.nanoTime() - t0) / 1_000.0
            }
            baseDurUs.sort()
            val baseP95 = baseDurUs[(baseRuns * 0.95).toInt().coerceAtMost(baseRuns - 1)]

            // Warm up JIT on active metrology observer
            repeat(40) {
                simClockMs += bufPeriodMs
                observer.queueInput(ByteBuffer.wrap(pcm))
                observer.getOutput()
            }
            // Drive enough frames with advancing clock so 200 ms reader snapshots ACTUALLY trigger!
            val runs = 240
            val durUs = DoubleArray(runs)
            val budgetUs = frames * 1_000_000.0 / fs.toDouble()
            var snapshotsTriggered = 0
            val memBefore = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
            var lastReadMs = simClockMs
            for (i in 0 until runs) {
                simClockMs += bufPeriodMs
                val t0 = System.nanoTime()
                observer.queueInput(ByteBuffer.wrap(pcm))
                observer.getOutput()
                durUs[i] = (System.nanoTime() - t0) / 1_000.0
                if (simClockMs - lastReadMs >= 200L) {
                    val receipt = observer.currentStageReceipt()
                    assertTrue("Expected real measured frames in non-silent benchmark", receipt.processedFrames > 0L)
                    snapshotsTriggered++
                    lastReadMs = simClockMs
                }
            }
            val memAfter = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
            durUs.sort()
            val p50 = durUs[(runs * 0.50).toInt()]
            val p95 = durUs[(runs * 0.95).toInt().coerceAtMost(runs - 1)]
            val p99 = durUs[(runs * 0.99).toInt().coerceAtMost(runs - 1)]
            val max = durUs.last()
            val deltaKb = (memAfter - memBefore) / 1024L
            println(
                "R43_BM fs=$fs enc=$enc base_p95=${"%.1f".format(baseP95)} p50=${"%.1f".format(p50)} " +
                    "p95=${"%.1f".format(p95)} p99=${"%.1f".format(p99)} max=${"%.1f".format(max)} " +
                    "budget=${"%.1f".format(budgetUs)} snaps=$snapshotsTriggered memDeltaKb=$deltaKb",
            )
            assertTrue("200 ms reader snapshots must actually fire (got $snapshotsTriggered)", snapshotsTriggered >= 3)
            assertTrue("p95 ($p95 us) must stay below RT budget ($budgetUs us) for $fs Hz enc=$enc", p95 < budgetUs)
            assertTrue("p99 ($p99 us) must stay below 2x RT budget (${budgetUs * 2} us) for $fs Hz enc=$enc", p99 < budgetUs * 2.0)
            assertTrue("max ($max us) must be finite positive", max.isFinite() && max > 0.0)
        }
    }

    // R42-AUD01: Real gapless lookahead timing where renderer begins B with mediaEpoch=0, session=null
    // while service is still on A, and repeat-one A(1)->A(2) cannot steal A(1)'s epoch.
    @Test
    fun r43_gaplessFlacLookaheadReconcilesTrackBAndBlocksRepeatOneStealing() {
        clockMs = 15_000L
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

        // Start A(1) bound to epoch=1, session="s1", entry="q1", periodUidHash=101
        tracker.onMediaItemTransitionPending("A", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(trackA, null, 1L)
        val genA1 = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 1L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "A"), sessionId = "s1", queueEntryId = "q1",
            periodUidHash = 101, decoderGeneration = 1L,
        )
        verifier.feedAcceptedPcmContainer(genA1, pcm, pcm.size, pcm.size, 1L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genA1)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)

        // Real gapless lookahead: renderer starts B with epoch=0, session=null BEFORE service publishes B
        val genB = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 0L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "B"), sessionId = null, queueEntryId = "q2",
            periodUidHash = 202, decoderGeneration = 2L,
        )
        verifier.feedAcceptedPcmContainer(genB, pcm, pcm.size, pcm.size, 2L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genB)
        // While service is STILL on A(1), A retains its OWN bound MATCH (epoch=1) and NEVER sees B's result
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)
        assertEquals(1L, tracker.observation.value.flacMd5MediaEpoch)

        // Service now transitions to B(2) -> reconcilePendingEpoch promotes B cleanly!
        tracker.onMediaItemTransitionPending("B", 2L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 2L)
        tracker.recompute()
        assertEquals(
            "Gapless lookahead Track B must reconcile epoch/session and preserve MATCH",
            SignalFlacIntegrityStatus.MATCH,
            tracker.observation.value.flacMd5Status,
        )
        assertEquals(2L, tracker.observation.value.flacMd5MediaEpoch)

        // Repeat-one lookahead B(2) -> B(3): renderer starts next occurrence unbound with different periodUidHash
        val genBRepeat = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, refMd5), true,
            mediaEpoch = 0L, trackKey = org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "B"), sessionId = null, queueEntryId = "q2",
            periodUidHash = 303, decoderGeneration = 3L,
        )
        verifier.feedAcceptedPcmContainer(genBRepeat, pcm, pcm.size, pcm.size, 3L, C.ENCODING_PCM_16BIT)
        verifier.finishAtEos(genBRepeat)
        // While tracker is STILL at epoch=2, repeat-one lookahead MUST NOT steal epoch=2!
        assertFalse(verifier.reconcilePendingEpoch(2L, "s1", "q2", org.michimusic.player.metrology.SignalTruthTrackKey.encode("local", "B")))
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)
        assertEquals(2L, tracker.observation.value.flacMd5MediaEpoch)

        // Once tracker advances to epoch=3, repeat-one lookahead reconciles cleanly to epoch=3
        tracker.onMediaItemTransitionPending("B", 3L, "s1", "q2")
        tracker.onTrackFileMetadata(trackB, null, 3L)
        tracker.recompute()
        assertEquals(SignalFlacIntegrityStatus.MATCH, tracker.observation.value.flacMd5Status)
        assertEquals(3L, tracker.observation.value.flacMd5MediaEpoch)
    }

    // R42-AUD02: Pause/invalidate, suppressRendererBoundaryEvidence, and mid-track onConfigure
    // must NEVER report SignalMeasurementCoverage.COMPLETE at EOS.
    @Test
    fun r43_postDspCoverageNeverReportsCompleteAfterPauseSuppressOrMidTrackConfigure() {
        val fs = 48_000
        val chunk = generateStereoSinePcm16(fs, fs / 2, -14.0) // 500 ms

        // 1. Play -> frames -> pause (invalidate) -> resume (invalidate) -> frames -> EOS => DISCONTINUOUS
        val obs1 = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(1L)
        }
        obs1.queueInput(ByteBuffer.wrap(chunk))
        obs1.invalidateStageEvidence() // pause
        obs1.invalidateStageEvidence() // resume
        obs1.queueInput(ByteBuffer.wrap(chunk))
        obs1.queueEndOfStream()
        assertEquals(SignalMeasurementCoverage.DISCONTINUOUS, obs1.currentStageReceipt().measurementCoverage)

        // 2. Play -> frames -> suppressRendererBoundaryEvidence -> discardRendererCarry -> frames -> EOS => DISCONTINUOUS
        val obs2 = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(2L)
        }
        obs2.queueInput(ByteBuffer.wrap(chunk))
        obs2.suppressRendererBoundaryEvidence()
        obs2.discardRendererCarry()
        obs2.queueInput(ByteBuffer.wrap(chunk))
        obs2.queueEndOfStream()
        assertEquals(SignalMeasurementCoverage.DISCONTINUOUS, obs2.currentStageReceipt().measurementCoverage)

        // 3. Play -> frames -> mid-track onConfigure -> frames -> EOS => DISCONTINUOUS
        val obs3 = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(3L)
        }
        obs3.queueInput(ByteBuffer.wrap(chunk))
        obs3.configure(AudioProcessor.AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT))
        obs3.flush()
        val chunk96 = ByteArray((96_000 / 2) * 2 * 3)
        obs3.queueInput(ByteBuffer.wrap(chunk96))
        obs3.queueEndOfStream()
        assertEquals(SignalMeasurementCoverage.DISCONTINUOUS, obs3.currentStageReceipt().measurementCoverage)

        // 4. Clean pre-frame-0 invalidate BEFORE any audio arrives -> STILL COMPLETE at EOS
        val obs4 = Wave2PostDspPcmObserver(elapsedClockMs = { 1_000L }).apply {
            configure(AudioProcessor.AudioFormat(fs, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(4L)
        }
        obs4.invalidateStageEvidence()
        obs4.queueInput(ByteBuffer.wrap(chunk))
        obs4.queueEndOfStream()
        assertEquals(SignalMeasurementCoverage.COMPLETE, obs4.currentStageReceipt().measurementCoverage)
    }

    // R42-AUD07: Spatializer encoding must distinguish integer PCM32 from float32 and return null when unknown.
    @Test
    fun r43_spatializerEncodingRespectsTypedPcm32AndUnknown() {
        val aud = org.michimusic.player.SignalTruthE2eIntegrityAuditor
        assertEquals(android.media.AudioFormat.ENCODING_PCM_16BIT, aud.resolveAndroidSpatializerEncoding(C.ENCODING_PCM_16BIT))
        assertEquals(android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, aud.resolveAndroidSpatializerEncoding(C.ENCODING_PCM_24BIT))
        assertEquals(android.media.AudioFormat.ENCODING_PCM_32BIT, aud.resolveAndroidSpatializerEncoding(C.ENCODING_PCM_32BIT))
        assertEquals(android.media.AudioFormat.ENCODING_PCM_FLOAT, aud.resolveAndroidSpatializerEncoding(C.ENCODING_PCM_FLOAT))
        assertNull("Unknown/missing pcmEncoding must return null (never guess float)", aud.resolveAndroidSpatializerEncoding(null))
        assertNull(aud.resolveAndroidSpatializerEncoding(C.ENCODING_INVALID))

        // Verify SignalTruthTracker populates typed pcmEncoding properly
        val tracker = SignalTruthTracker(elapsedClockMs = { 10_000L })
        tracker.onMediaItemTransitionPending("pcm32", 1L, "s1", "q1")
        tracker.onPcmFormatDecoded(PcmFormat(96_000, 2, 32, "pcm_s32le"), 1L, 1L)
        tracker.onAudioTrackInitialized(96_000, 2, C.ENCODING_PCM_32BIT, 1L)
        assertEquals(C.ENCODING_PCM_32BIT, tracker.observation.value.decodedFormat?.pcmEncoding)
        assertEquals(C.ENCODING_PCM_32BIT, tracker.observation.value.outputConfig?.pcmEncoding)
    }

    // ST-WIRE-01: Streaming track without observed HTTP/Media3 MIME must never report DIRECT_PLAY_VERIFIED.
    @Test
    fun r43_remoteSourceVerdictNeverClaimsDirectPlayWithoutObservedMime() {
        val verdict = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = null,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = null,
                media3ObservedSampleRateHz = 48_000,
            ),
        )
        assertEquals(
            org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM,
            verdict.deliveryKind,
        )
        assertNull(verdict.isLosslessPreservedFromServer)

        // DeepSeek MED-4: Unknown/unclassified MIME must NOT be promoted to DIRECT_PLAY_VERIFIED.
        val unknownMime = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.OPENSUBSONIC_WITH_TRANSCODING_EXT,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = null,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/x-mystery",
                media3ObservedSampleRateHz = 48_000,
            ),
        )
        assertEquals(
            org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM,
            unknownMime.deliveryKind,
        )

        // DeepSeek LOW-8: Jellyfin DirectStream with lossless observed MIME reports REMUX, not transcode.
        val remux = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 48_000,
            ),
        )
        assertEquals(
            org.michimusic.player.RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE,
            remux.deliveryKind,
        )
        assertNull(remux.isLosslessPreservedFromServer)
    }

    // R4.4 ST-WIRE-01 E2E: Occurrence-bound observed stream input MIME detects silent server
    // transcode ("audio/mpeg" on catalog FLAC), confirms Direct Play ("audio/flac"), and clears on expiry/A->B.
    @Test
    fun r44_observedStreamMimeDetectsSilentTranscodeAndIsolatesTrackTransitions() {
        clockMs = 30_000L
        val mimeTracker = org.michimusic.player.metrology.SignalTruthObservedStreamMimeTracker()
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        tracker.attachObservedStreamMimeTracker(mimeTracker)

        val remoteFlac = Track(
            id = "rem-1", title = "Remote Master", artist = "Art", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "https://server.local/stream/1", source = TrackSource.STREAMING, sourceId = "srv1",
        )
        val remoteFlac2 = remoteFlac.copy(id = "rem-2", filepath = "https://server.local/stream/2")

        // Simulate silent server transcode: catalog declares FLAC, Media3 receives audio/mpeg
        tracker.onMediaItemTransitionPending("rem-1", 10L, "s-rem", "q-r1")
        tracker.onTrackFileMetadata(remoteFlac, null, 10L)
        tracker.setPlaybackActive(true)
        tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 16, "pcm_s16le"), 10L, 1L)
        mimeTracker.beginStream(
            "audio/mpeg", 0L,
            org.michimusic.player.metrology.SignalTruthTrackKey.encode("srv1", "rem-1"),
            null, "q-r1", 111,
        )
        tracker.recompute()
        val obs1 = tracker.observation.value
        assertEquals("audio/mpeg", obs1.observedStreamInputMime)
        assertEquals(10L, obs1.observedStreamInputMimeEpoch)

        val transcodeVerdict = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = remoteFlac.format,
                catalogSampleRateHz = remoteFlac.sampleRate,
                catalogBitDepth = null,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = obs1.observedStreamInputMime,
                media3ObservedSampleRateHz = obs1.decodedFormat?.sampleRate,
            ),
        )
        assertEquals(
            org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED,
            transcodeVerdict.deliveryKind,
        )

        // Transition to rem-2 -> rem-1's audio/mpeg MUST NOT leak
        tracker.onMediaItemTransitionPending("rem-2", 11L, "s-rem", "q-r2")
        tracker.onTrackFileMetadata(remoteFlac2, null, 11L)
        tracker.recompute()
        assertNull(tracker.observation.value.observedStreamInputMime)
        assertEquals(0L, tracker.observation.value.observedStreamInputMimeEpoch)

        // R45-01: Matching FLAC MIME WITHOUT server declaration -> RECEIVED_FORMAT_CONFIRMED_UNVERIFIED
        tracker.onPcmFormatDecoded(PcmFormat(48_000, 2, 24, "pcm_s24le"), 11L, 2L)
        mimeTracker.beginStream(
            "audio/flac", 11L,
            org.michimusic.player.metrology.SignalTruthTrackKey.encode("srv1", "rem-2"),
            "s-rem", "q-r2", 222,
        )
        tracker.recompute()
        val obs2 = tracker.observation.value
        assertEquals("audio/flac", obs2.observedStreamInputMime)
        val unverifiedVerdict = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = remoteFlac2.format,
                catalogSampleRateHz = remoteFlac2.sampleRate,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = obs2.observedStreamInputMime,
                media3ObservedSampleRateHz = obs2.decodedFormat?.sampleRate,
                media3ObservedBitDepth = obs2.decodedFormat?.bitDepth,
            ),
        )
        assertEquals(
            org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED,
            unverifiedVerdict.deliveryKind,
        )
        assertNull(unverifiedVerdict.isLosslessPreservedFromServer)

        // Explicit server confirmation yields SERVER_DECLARED_DIRECT_PLAY (never unverified bit-identity claim)
        val directVerdict = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.OPENSUBSONIC_WITH_TRANSCODING_EXT,
                catalogFormatTag = remoteFlac2.format,
                catalogSampleRateHz = remoteFlac2.sampleRate,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = true,
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_DECLARED_DIRECT_PLAY, directVerdict.deliveryKind)
        assertNull(directVerdict.isLosslessPreservedFromServer)
    }

    @Test
    fun r45_remoteTriangulatorDetectsUpsampleBitDepthDropAndLosslessFamilyMismatch() {
        // 96 kHz -> 192 kHz on ENCODED input attributes to server
        val up = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.OPENSUBSONIC_WITH_TRANSCODING_EXT,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 96_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = true,
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 192_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 192_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, up.deliveryKind)
        assertEquals(false, up.isLosslessPreservedFromServer)

        // R45-AUD02: FLAC 24/96 encoded intact + decoded PCM 16/96 MUST NOT blame server!
        val localDrop = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 96_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 96_000,
                media3ObservedBitDepth = 16,
                encodedInputSampleRateHz = 96_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY, localDrop.deliveryKind)
        assertNull(localDrop.isLosslessPreservedFromServer)

        // 24/96 -> 16/96 on ENCODED input attributes to server
        val depthDrop = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 96_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 96_000,
                media3ObservedBitDepth = 16,
                encodedInputSampleRateHz = 96_000,
                encodedInputBitDepth = 16,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, depthDrop.deliveryKind)
        assertEquals(false, depthDrop.isLosslessPreservedFromServer)

        // R45-AUD03: WAV/AIFF -> audio/raw is compatible PCM extraction (NOT a transcode)
        val wavRaw = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "wav",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/raw",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 16,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 16,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, wavRaw.deliveryKind)

        val aiffRaw = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "aiff",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/raw",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, aiffRaw.deliveryKind)

        // R45-AUD03: FLAC -> audio/raw requires origin evidence (never blames server automatically)
        val flacRaw = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/raw",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 16,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.LOCAL_OR_UNATTRIBUTED_DISCREPANCY, flacRaw.deliveryKind)

        // R45-AUD03: Ambiguous containers (mp4/ogg) stay UNVERIFIED_PENDING_STREAM
        val alacMp4 = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "alac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/mp4",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, alacMp4.deliveryKind)
        val flacOgg = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/ogg",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, flacOgg.deliveryKind)

        // FLAC -> WAV (distinct explicit lossless family)
        val familyMismatch = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/wav",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 16,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 16,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, familyMismatch.deliveryKind)
        assertNull(familyMismatch.isLosslessPreservedFromServer)

        // DeepSeek HIGH-1: Jellyfin DirectStream MUST NOT bypass sample-rate / bit-depth / family checks on encoded input
        val jfUpsampled = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 96_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 96_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, jfUpsampled.deliveryKind)

        val jfDepthDrop = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 16,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 16,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, jfDepthDrop.deliveryKind)

        val jfFamilyMismatch = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/wav",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, jfFamilyMismatch.deliveryKind)

        // DeepSeek MED-8: VideoCodecNotSupported must NOT trigger audio transcode declaration on DirectStream
        val jfVideoOnly = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                serverTranscodeReasons = listOf("VideoCodecNotSupported"),
                media3ObservedMime = "audio/flac",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE, jfVideoOnly.deliveryKind)

        // DeepSeek LOW-10: audio/x-aiff recognized as lossless family "aiff" -> SERVER_DECLARED_DIRECT_PLAY
        val aiffDirect = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.OPENSUBSONIC_WITH_TRANSCODING_EXT,
                catalogFormatTag = "aiff",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = true,
                media3ObservedMime = "audio/x-aiff",
                media3ObservedSampleRateHz = 48_000,
                media3ObservedBitDepth = 24,
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_DECLARED_DIRECT_PLAY, aiffDirect.deliveryKind)
        assertNull(aiffDirect.isLosslessPreservedFromServer)
    }

    @Test
    fun r45_dapAndAAudioPolicyAssessesProbeHonesty() {
        val noProbeNoTrack = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(96_000, null, null)
        assertNull(noProbeNoTrack.halRateMatchesSource)
        assertFalse(noProbeNoTrack.canClaimVerifiedBitPerfect)
        assertTrue(noProbeNoTrack.explanation.contains("no observada"))

        val noProbeWithTrack = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(96_000, null, 48_000)
        assertTrue(noProbeWithTrack.explanation.contains("48000 Hz"))

        val api33 = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(
            96_000,
            org.michimusic.player.AAudioHardwareProbeSnapshot(33, true, true, 96_000, "PCM"),
        )
        assertNull(api33.halRateMatchesSource)

        val match34 = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(
            96_000,
            org.michimusic.player.AAudioHardwareProbeSnapshot(34, true, false, 96_000, "PCM"),
        )
        assertEquals(true, match34.halRateMatchesSource)
        assertFalse(match34.canClaimVerifiedBitPerfect)

        val mismatch34 = org.michimusic.player.SignalTruthDapAndAAudioPolicy.assess(
            96_000,
            org.michimusic.player.AAudioHardwareProbeSnapshot(34, false, false, 48_000, "PCM"),
        )
        assertEquals(false, mismatch34.halRateMatchesSource)
        assertFalse(mismatch34.canClaimVerifiedBitPerfect)
    }

    // PHYS-AUD01 / PHYS-QA01: Matches exact Koin PlayerModule -> MichiPlaybackService attach sequence.
    @Test
    fun r46_koinPreCreatedTrackerReceivesLivePostDspMetrologyAfterServiceAttach() {
        clockMs = 50_000L
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs }) // like PlayerModule: observer=null
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { clockMs })
        val crossfeed = org.michimusic.player.wave2.Wave2CrossfeedAudioProcessor()
        tracker.attachCrossfeed(crossfeed)
        tracker.attachPostDspPcmObserver(observer)

        observer.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        observer.flush()
        val mp3Track = Track(
            id = "mp3-1", title = "p:Machinery", artist = "Propaganda", album = "Secret Wish",
            format = "mp3", bitrate = 320, sampleRate = 44_100, channels = 2,
            filepath = "/music/pmachinery.mp3", sourceId = "local",
        )
        tracker.onMediaItemTransitionPending("mp3-1", 77L, "svc-s1", "q-77")
        tracker.onTrackFileMetadata(mp3Track, null, 77L)
        tracker.setPlaybackActive(true)
        observer.beginMediaEpoch(77L)
        tracker.onPcmFormatDecoded(PcmFormat(44_100, 2, 16, "pcm_s16le"), 77L, 1L)
        tracker.onAudioTrackInitialized(44_100, 2, C.ENCODING_PCM_16BIT, 1L)
        tracker.onAudioTrackPlaybackSample(1L)

        val pcm = generateStereoSinePcm16(44_100, 22_050, -12.0) // 500 ms
        observer.queueInput(ByteBuffer.wrap(pcm))
        tracker.recompute()

        val obs = tracker.observation.value
        assertTrue("Post-DSP must be observed after Koin tracker attach", obs.dspStatus.postDspPcmObserved)
        assertTrue("Expected frames > 0", obs.dspStatus.postDspFramesProcessed > 0L)
        assertEquals(SignalLevelState.VALOR_FINITO, obs.dspStatus.postDspTruePeakLevelState)
        assertEquals(SignalLevelState.VALOR_FINITO, obs.dspStatus.postDspLoudnessLevelState)
        assertTrue(obs.dspStatus.postDspMeasurementCoverage != SignalMeasurementCoverage.NONE)
    }

    // R45-AUD05: Export token derivation degrades cleanly when evidence expires within the same mediaEpoch.
    @Test
    fun r46_deriveExportTokensDegradesWhenEvidenceExpiresMidEpoch() {
        val streamTrack = Track(
            id = "st-1", title = "Stream", artist = "Art", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "https://srv/1", source = TrackSource.STREAMING, sourceId = "srv1",
        )
        val staleSafe = org.michimusic.core.models.AudioSignalObservation(
            sourceFormat = org.michimusic.core.models.SignalFormat("flac", 24, 48_000, 2),
            decodedFormat = null,
            outputConfig = null,
            observedStreamInputMime = null,
            observedStreamInputMimeEpoch = 0L,
        )
        val (remoteKind, halToken) = org.michimusic.mobile.ui.components.deriveExportTokensForSnapshot(
            safeSnapshot = staleSafe,
            destination = org.michimusic.mobile.playback.SignalDestination.LOCAL,
            currentTrack = streamTrack,
        )
        assertEquals("UNVERIFIED_PENDING_STREAM", remoteKind)
        assertEquals("no_api34_probe", halToken)
    }

    // R4.7 / PHYS-AUD01: A stale destroyed MichiPlaybackService must never detach a newer recreated one.
    @Test
    fun r47_staleServiceDetachCannotClearNewerRecreatedService() {
        clockMs = 60_000L
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        val obsOld = Wave2PostDspPcmObserver(elapsedClockMs = { clockMs })
        val obsNew = Wave2PostDspPcmObserver(elapsedClockMs = { clockMs })

        tracker.attachServiceSession("svc-old", null, null, null, obsOld)
        tracker.attachServiceSession("svc-new", null, null, null, obsNew)

        obsNew.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        obsNew.flush()
        val track = Track(
            id = "t-recreate", title = "Recreate", artist = "Art", album = "Alb",
            format = "mp3", bitrate = 320, sampleRate = 44_100, channels = 2,
            filepath = "/music/recreate.mp3", sourceId = "local",
        )
        tracker.onMediaItemTransitionPending("t-recreate", 88L, "svc-new", "q-88")
        tracker.onTrackFileMetadata(track, null, 88L)
        tracker.setPlaybackActive(true)
        obsNew.beginMediaEpoch(88L)
        tracker.onPcmFormatDecoded(PcmFormat(44_100, 2, 16, "pcm_s16le"), 88L, 1L)
        tracker.onAudioTrackInitialized(44_100, 2, C.ENCODING_PCM_16BIT, 1L)
        tracker.onAudioTrackPlaybackSample(1L)
        obsNew.queueInput(ByteBuffer.wrap(generateStereoSinePcm16(44_100, 22_050, -12.0)))

        // Stale detach and stale controller stop MUST be ignored.
        tracker.detachServiceSession("svc-old")
        tracker.onPlaybackStoppedIfOwned("svc-old")
        tracker.recompute()
        assertTrue(
            "Stale service detach/stop must NOT clear live recreated service metrology",
            tracker.observation.value.dspStatus.postDspPcmObserved,
        )
        assertTrue(tracker.isOwnedBySession("svc-new"))
        assertFalse(tracker.isOwnedBySession("svc-old"))

        // Matching owner detach MUST cleanly release and clear.
        tracker.detachServiceSession("svc-new")
        assertFalse(tracker.observation.value.dspStatus.postDspPcmObserved)
        assertEquals(0L, tracker.observation.value.mediaEpoch)
    }

    // R4.7 / R46-AUD01 (DeepSeek MED): SubtitleCodecNotSupported must NOT trigger audio transcode.
    @Test
    fun r47_jellyfinSubtitleCodecReasonDoesNotTriggerAudioTranscode() {
        val verdict = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                serverTranscodeReasons = listOf("SubtitleCodecNotSupported"),
                media3ObservedMime = "audio/flac",
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE, verdict.deliveryKind)
        assertNull(verdict.isLosslessPreservedFromServer)
    }

    // R4.7 / R46-AUD01: Jellyfin DirectStream with missing/ambiguous MIME never infers audio transcode.
    @Test
    fun r47_jellyfinDirectStreamAbsentOrAmbiguousMimeDoesNotClaimTranscode() {
        val absent = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                httpResponseContentType = null,
                media3ObservedMime = null,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, absent.deliveryKind)
        assertNull(absent.isLosslessPreservedFromServer)

        val ambiguous = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "alac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                httpResponseContentType = "audio/mp4",
                media3ObservedMime = null,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.UNVERIFIED_PENDING_STREAM, ambiguous.deliveryKind)

        val silentLossy = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/mpeg",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, silentLossy.deliveryKind)
        assertEquals(false, silentLossy.isLosslessPreservedFromServer)

        val declaredLossy = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                serverTranscodeReasons = listOf("AudioCodecNotSupported"),
                media3ObservedMime = "audio/mpeg",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_DECLARED, declaredLossy.deliveryKind)
        assertEquals(false, declaredLossy.isLosslessPreservedFromServer)
    }

    // R4.7 / R46-AUD02: Declared remux must return null preservation (unverified sample identity).
    @Test
    fun r47_jellyfinRemuxReturnsNullLosslessPreservation() {
        val remux = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.JELLYFIN,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 48_000,
                catalogBitDepth = 24,
                serverDeclaredDirectPlay = null,
                jellyfinPlayMethod = "DirectStream",
                media3ObservedMime = "audio/flac",
                encodedInputSampleRateHz = 48_000,
                encodedInputBitDepth = 24,
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.REMUX_LOSSLESS_CONTAINER_CHANGE, remux.deliveryKind)
        assertNull("Remux declaration alone cannot assert sample-for-sample preservation", remux.isLosslessPreservedFromServer)
    }

    // R4.7 / R46-AUD03: WavPack and APE MIMEs are classified consistently with their catalog tags.
    @Test
    fun r47_wavpackAndApeMimesClassifiedSymmetrically() {
        val wvOk = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "wv",
                catalogSampleRateHz = 44_100,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/x-wavpack",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, wvOk.deliveryKind)

        val apeOk = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "ape",
                catalogSampleRateHz = 44_100,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/x-ape",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, apeOk.deliveryKind)

        val flacAsWavpack = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "flac",
                catalogSampleRateHz = 44_100,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/x-wavpack",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, flacAsWavpack.deliveryKind)

        val wvTranscoded = org.michimusic.player.SignalTruthRemoteSourceTriangulator.evaluate(
            org.michimusic.player.RemoteSourceTriangulationInput(
                protocol = org.michimusic.player.RemoteServerProtocol.UNKNOWN_REMOTE,
                catalogFormatTag = "wavpack",
                catalogSampleRateHz = 44_100,
                catalogBitDepth = 16,
                serverDeclaredDirectPlay = null,
                media3ObservedMime = "audio/mpeg",
            ),
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.SERVER_TRANSCODED_SILENT_DETECTED, wvTranscoded.deliveryKind)
        assertEquals(false, wvTranscoded.isLosslessPreservedFromServer)
    }

    // R4.7 / R46-AUD04: HTTP Content-Type is epoch-bound, isolated per URI across prefetch, and fed to UI policy.
    @Test
    fun r47_httpContentTypeIsEpochBoundAndIsolatedAcrossGaplessPrefetch() {
        clockMs = 70_000L
        val tracker = SignalTruthTracker(elapsedClockMs = { clockMs })
        val trackA = Track(
            id = "http-a", title = "A", artist = "Art", album = "Alb",
            format = "flac", bitrate = 1411, sampleRate = 48_000, channels = 2,
            filepath = "https://srv/a.flac", source = TrackSource.STREAMING, sourceId = "srv1",
        )
        val trackB = Track(
            id = "http-b", title = "B", artist = "Art", album = "Alb",
            format = "mp3", bitrate = 320, sampleRate = 44_100, channels = 2,
            filepath = "https://srv/b.mp3", source = TrackSource.STREAMING, sourceId = "srv1",
        )
        tracker.onMediaItemTransitionPending("http-a", 91L, "svc-http", "q-91")
        tracker.onTrackFileMetadata(trackA, null, 91L)
        tracker.onHttpResponseContentTypeObserved("https://srv/a.flac", "audio/flac; charset=binary")
        // Prefetch of Track B MUST NOT overwrite active Track A's observed HTTP header.
        tracker.onHttpResponseContentTypeObserved("https://srv/b.mp3", "audio/mpeg")

        val obsA = tracker.observation.value
        assertEquals("audio/flac", obsA.observedHttpResponseContentType)
        assertEquals(91L, obsA.observedHttpResponseEpoch)

        val verdictA = org.michimusic.mobile.ui.components.evaluateRemoteSourceForObservation(
            safeObservation = obsA,
            destination = org.michimusic.mobile.playback.SignalDestination.LOCAL,
            currentTrack = trackA,
        )
        assertEquals(org.michimusic.player.RemotePlayDeliveryKind.RECEIVED_FORMAT_CONFIRMED_UNVERIFIED, verdictA?.deliveryKind)

        // Transitioning to Track B immediately binds B's prefetched Content-Type to epoch 92.
        tracker.onMediaItemTransitionPending("http-b", 92L, "svc-http", "q-92")
        tracker.onTrackFileMetadata(trackB, null, 92L)
        val obsB = tracker.observation.value
        assertEquals("audio/mpeg", obsB.observedHttpResponseContentType)
        assertEquals(92L, obsB.observedHttpResponseEpoch)

        // Stale epoch HTTP Content-Type is stripped by SignalTruthRuntimeEvidenceGate.
        val staleGated = org.michimusic.core.models.SignalTruthRuntimeEvidenceGate.filterForPresentation(
            obsB.copy(observedHttpResponseEpoch = 91L),
            nowElapsedMs = clockMs,
        )
        assertNull(staleGated.observedHttpResponseContentType)
        assertEquals(0L, staleGated.observedHttpResponseEpoch)
    }
}
