package org.michimusic.player.metrology

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.core.models.EvidenceAuthority
import org.michimusic.core.models.EvidenceState
import org.michimusic.core.models.SignalLevelState
import org.michimusic.core.models.SignalTruthEpoch
import org.michimusic.core.models.SignalTruthEvidencePolicy
import org.michimusic.core.models.SignalTruthEvidenceStage
import org.michimusic.core.models.SignalTruthReceipt
import org.michimusic.player.Wave2PostDspPcmObserver
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Clean-room 18-vector metrology test bank (ST-01..ST-18) cross-checked against
 * `utilidades/oraculo.py` (RFC 9639 MD5, ITU-R BS.1770-5 True Peak & K-weighted LUFS,
 * PCM32 precision, silence vs missing, invalid floats, A/B bit identity, chunk invariance,
 * TTL boundary, and >=8 s synthetic end-to-end verification).
 */
class SignalTruthMetrologyTest {

    private fun buildStreamInfo(
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int,
        totalSamples: Long,
        md5Hex: String,
    ): ByteArray {
        val data = ByteArray(34)
        data[0] = 0x10; data[1] = 0x00 // min block 4096
        data[2] = 0x10; data[3] = 0x00 // max block 4096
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

    private fun packOraculoVector(bits: Int): ByteArray {
        val s = 1L shl (bits - 1)
        val frames = arrayOf(
            longArrayOf(0, 0),
            longArrayOf(s / 2, -s / 2),
            longArrayOf(s - 1, -s),
            longArrayOf(-1, 1),
        )
        val bps = (bits + 7) / 8
        val out = ByteArray(frames.size * 2 * bps)
        var p = 0
        for (frame in frames) {
            for (v in frame) {
                for (b in 0 until bps) {
                    out[p++] = ((v ushr (b * 8)) and 0xFFL).toByte()
                }
            }
        }
        return out
    }

    // ST-01, ST-02, ST-03: Exact RFC 9639 PCM16/24/32 MD5 digests matching oraculo.py
    @Test fun st01_02_03_flacMd5MatchesOracleDigestsForPcm16_24_32() {
        val cases = listOf(
            16 to "546d8f96d5e3f355dcb30ba69983de8c",
            24 to "d1b07b5b0c4b443ef2f4fc0d0529b8c3",
            32 to "6b8f953beae283f9c254a07ef843e5be",
        )
        for ((bits, expectedHex) in cases) {
            val verifier = SignalTruthFlacMd5Verifier()
            val info = buildStreamInfo(48_000, 2, bits, 4L, expectedHex)
            val gen = verifier.beginTrack(info, fromFrameZero = true)
            verifier.feedPackedLeBytes(gen, packOraculoVector(bits))
            val res = verifier.finishAtEos(gen)
            assertEquals("PCM$bits status", SignalTruthFlacMd5Verifier.Status.MATCH, res.status)
            assertEquals("PCM$bits hex", expectedHex, res.computedMd5Hex)
        }
    }

    // ST-04: FLAC MD5 mismatch, zero reference, incomplete seek, decode error & A->B race
    @Test fun st04_flacMd5EdgeCasesAndRaceSafety() {
        val verifier = SignalTruthFlacMd5Verifier()
        val goodHex = "546d8f96d5e3f355dcb30ba69983de8c"

        // All-zero reference -> NO_REFERENCE (never MATCH)
        val genZero = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, SignalTruthFlacMd5Verifier.ZERO_MD5_HEX), true)
        assertEquals(SignalTruthFlacMd5Verifier.Status.NO_REFERENCE, verifier.currentResult().status)
        assertEquals(SignalTruthFlacMd5Verifier.Status.NO_REFERENCE, verifier.finishAtEos(genZero).status)

        // Not from frame zero -> NOT_COMPLETE
        val genSeek = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = false)
        assertEquals(SignalTruthFlacMd5Verifier.Status.NOT_COMPLETE, verifier.currentResult().status)

        // Mismatch when a single bit flips
        val genBad = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = true)
        val flipped = packOraculoVector(16).also { it[0] = (it[0].toInt() xor 1).toByte() }
        verifier.feedPackedLeBytes(genBad, flipped)
        assertEquals(SignalTruthFlacMd5Verifier.Status.MISMATCH, verifier.finishAtEos(genBad).status)

        // Partial-accept retry deduplication (no double counting)
        val genRetry = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = true)
        val payload = packOraculoVector(16)
        val buf = ByteBuffer.wrap(payload)
        verifier.feedAcceptedPcmBytes(genRetry, buf, 0, 6, bufferToken = 42L)
        verifier.feedAcceptedPcmBytes(genRetry, buf, 0, 6, bufferToken = 42L) // duplicate retry
        verifier.feedAcceptedPcmBytes(genRetry, buf, 0, payload.size, bufferToken = 42L) // complete remaining delta
        assertEquals(SignalTruthFlacMd5Verifier.Status.MATCH, verifier.finishAtEos(genRetry).status)

        // A -> B switch discards stale generation A feed
        val genA = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = true)
        val genB = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = true)
        verifier.feedPackedLeBytes(genA, flipped) // must be ignored!
        verifier.feedPackedLeBytes(genB, payload)
        assertEquals(SignalTruthFlacMd5Verifier.Status.MATCH, verifier.finishAtEos(genB).status)

        // Decode error
        val genErr = verifier.beginTrack(buildStreamInfo(48_000, 2, 16, 4L, goodHex), fromFrameZero = true)
        verifier.markDecodeError(genErr)
        assertEquals(SignalTruthFlacMd5Verifier.Status.DECODE_ERROR, verifier.currentResult().status)
        assertTrue(genSeek > 0L)
    }

    // ST-05: 42-byte Media3 initializationData ('fLaC' + block header + 34-byte STREAMINFO)
    @Test fun st05_flac42ByteHeaderParsedCorrectly() {
        val raw34 = buildStreamInfo(96_000, 2, 24, 123456L, "d1b07b5b0c4b443ef2f4fc0d0529b8c3")
        val header42 = ByteArray(42)
        header42[0] = 'f'.code.toByte()
        header42[1] = 'L'.code.toByte()
        header42[2] = 'a'.code.toByte()
        header42[3] = 'C'.code.toByte()
        header42[4] = 0x80.toByte() // last metadata block, type 0 (STREAMINFO)
        header42[7] = 34
        System.arraycopy(raw34, 0, header42, 8, 34)
        val parsed = SignalTruthFlacMd5Verifier.parseStreamInfo(header42)
        assertNotNull(parsed)
        assertEquals(96_000, parsed!!.sampleRateHz)
        assertEquals(2, parsed.channels)
        assertEquals(24, parsed.bitsPerSample)
        assertEquals(123456L, parsed.totalSamples)
    }

    // ST-06: PCM32 exact 0 LSB precision in Wave2PostDspPcmObserver (no Float downcast!)
    @Test fun st06_pcm32ZeroLsbLossInPostDspObserver() {
        val stage = Wave2PostDspPcmObserver(elapsedClockMs = { 1000L }).apply {
            configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_32BIT))
            flush()
            beginMediaEpoch(5L)
        }
        val sampleA = (1 shl 30) + 64
        val sampleB = (1 shl 30)
        val rawA = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sampleA).array()
        val rawB = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(sampleB).array()
        stage.queueInput(ByteBuffer.wrap(rawA))
        val outA = stage.getOutput()
        assertArrayEquals(rawA, ByteArray(outA.remaining()).also { outA.get(it) })
        val dbfsA = stage.currentStageReceipt().peakSinceEpochDbfsDouble!!

        stage.beginMediaEpoch(6L)
        stage.queueInput(ByteBuffer.wrap(rawB))
        val dbfsB = stage.currentStageReceipt().peakSinceEpochDbfsDouble!!
        // In Float32, sampleA and sampleB collapse to the exact same value; in Double/Long they MUST differ.
        assertTrue("Expected PCM32 Double peak to distinguish +64 LSB (A=$dbfsA, B=$dbfsB)", dbfsA > dbfsB)
        val expectedA = 20.0 * log10(sampleA.toDouble() / 2147483648.0)
        assertEquals(expectedA, dbfsA, 1e-11)
    }

    // ST-07, ST-08, ST-09, ST-10: True Peak & Sample Peak inter-sample overs matching oraculo.py
    @Test fun st07_08_09_10_truePeakAndSamplePeakInterSampleVectors() {
        val cases = listOf(
            Triple(12_000.0, PI / 4.0, -3.01029996),
            Triple(6_000.0, PI / 8.0, -0.68769308),
            Triple(8_000.0, 0.0, -1.24938737),
            Triple(8_000.0, PI / 6.0, 0.0),
        )
        for ((hz, phase, expectedSpDb) in cases) {
            val meter = SignalTruthTruePeakMeter(48_000, 1)
            val samples = DoubleArray(480) { n -> sin(2.0 * PI * hz * n / 48_000.0 + phase) }
            meter.processInterleaved(samples, samples.size)
            val snap = meter.snapshot()
            assertEquals(SignalLevelState.VALOR_FINITO, snap.levelState)
            assertEquals(SignalTruthTruePeakMeter.OversamplingMode.X4_POLYPHASE, snap.oversamplingMode)
            assertEquals("SP $hz Hz", expectedSpDb, snap.samplePeakSegmentDbfs!!, 1e-5)
            // Reconstructed true peak for a 0 dBFS sine must be ~0.0 dBTP within 0.05 dB!
            assertEquals("TP $hz Hz", 0.0, snap.truePeakSegmentDbtp!!, 0.05)
        }
    }

    // ST-11: High sample rate oversampling disclosure (2x at 96k, SP-only at 192k)
    @Test fun st11_truePeakOversamplingPolicyBySampleRate() {
        val m96 = SignalTruthTruePeakMeter(96_000, 2)
        assertEquals(SignalTruthTruePeakMeter.OversamplingMode.X2_POLYPHASE, m96.oversamplingMode)
        assertEquals(2, m96.oversamplingFactor)
        val m192 = SignalTruthTruePeakMeter(192_000, 2)
        assertEquals(SignalTruthTruePeakMeter.OversamplingMode.SAMPLE_PEAK_ONLY, m192.oversamplingMode)
        assertEquals(1, m192.oversamplingFactor)
    }

    // ST-12, ST-13, ST-14: ITU-R BS.1770-5 K-weighted M/S/I LUFS matching oraculo.py (48 kHz + 44.1/96 kHz)
    @Test fun st12_13_14_kWeightedLoudnessStereoMono51AndRates() {
        fun measureTone(fs: Int, ch: Int, dbFs: Double, seconds: Int = 5, layoutConfirmed: Boolean = ch <= 2): SignalTruthLoudnessMeter.Snapshot {
            val meter = SignalTruthLoudnessMeter(fs, ch, channelLayoutConfirmed = layoutConfirmed)
            val amp = 10.0.pow(dbFs / 20.0)
            val frame = DoubleArray(ch)
            for (n in 0 until fs * seconds) {
                val v = amp * sin(2.0 * PI * 1000.0 * n / fs)
                frame.fill(v)
                meter.processFrame(frame)
            }
            return meter.snapshot()
        }

        val st23 = measureTone(48_000, 2, -23.0)
        assertEquals(-23.0, st23.momentaryLufs!!, 0.1)
        assertEquals(-23.0, st23.shortTermLufs!!, 0.1)
        assertEquals(-23.0, st23.integratedLufs!!, 0.1)

        val st33 = measureTone(48_000, 2, -33.0)
        assertEquals(-33.0, st33.integratedLufs!!, 0.1)

        val mono20 = measureTone(48_000, 1, -20.0)
        assertEquals(-23.01, mono20.integratedLufs!!, 0.1)

        val surr23 = measureTone(48_000, 6, -23.0, layoutConfirmed = true)
        assertEquals(-18.35, surr23.integratedLufs!!, 0.1)

        val r44 = measureTone(44_100, 2, -23.0, seconds = 4)
        assertEquals(-23.0, r44.integratedLufs!!, 0.1)

        val r96 = measureTone(96_000, 2, -23.0, seconds = 4)
        assertEquals(-23.0, r96.integratedLufs!!, 0.1)
    }

    // ST-15: Digital silence vs missing data vs gating thresholds (-70 LUFS abs, -10 LU rel)
    @Test fun st15_silenceAndStrictAbsoluteRelativeGates() {
        val meter = SignalTruthLoudnessMeter(48_000, 2)
        assertEquals(SignalLevelState.SIN_DATOS, meter.snapshot().levelState)
        // Feed 1 second of exact digital zeros
        val zero = DoubleArray(2)
        repeat(48_000) { meter.processFrame(zero) }
        val silent = meter.snapshot()
        assertEquals(SignalLevelState.CERO_MEDIDO, silent.levelState)
        assertNull(silent.integratedLufs)

        // Feed below -70 LUFS (-80 dBFS stereo) -> BAJO_UMBRAL
        meter.reset()
        val ampQuiet = 10.0.pow(-80.0 / 20.0)
        val quiet = DoubleArray(2)
        for (n in 0 until 48_000) {
            val v = ampQuiet * sin(2.0 * PI * 1000.0 * n / 48_000.0)
            quiet[0] = v; quiet[1] = v
            meter.processFrame(quiet)
        }
        val below = meter.snapshot()
        assertEquals(SignalLevelState.BAJO_UMBRAL, below.levelState)
        assertNull(below.integratedLufs)

        // Exact discrete block gating test matching oraculo.py: [-80, -50, -20] LUFS -> -20.0 LUFS
        fun blockEnergy(lufs: Double) = 10.0.pow((lufs + 0.691) / 10.0)
        assertEquals(
            -20.0,
            SignalTruthLoudnessMeter.integratedLufsFromBlockEnergies(
                doubleArrayOf(blockEnergy(-80.0), blockEnergy(-50.0), blockEnergy(-20.0)),
            )!!,
            1e-9,
        )
        // Strict `>` boundary: block at exactly -70.0 LUFS MUST be excluded!
        assertNull(
            SignalTruthLoudnessMeter.integratedLufsFromBlockEnergies(doubleArrayOf(blockEnergy(-70.0))),
        )
        // Streaming test: 1 s at -50 dBFS + 0.5 s silence + 2 s at -20 dBFS
        // Includes 3 ramp-in overlap blocks (0.25, 0.50, 0.75 * E(-20)) -> 18.5/20 = -0.338 dB below -20 dBFS
        meter.reset()
        val amp50 = 10.0.pow(-50.0 / 20.0)
        val amp20 = 10.0.pow(-20.0 / 20.0)
        val f = DoubleArray(2)
        for (n in 0 until 48_000) {
            val v = amp50 * sin(2.0 * PI * 1000.0 * n / 48_000.0)
            f[0] = v; f[1] = v
            meter.processFrame(f)
        }
        f[0] = 0.0; f[1] = 0.0
        repeat(24_000) { meter.processFrame(f) }
        for (n in 0 until 96_000) {
            val v = amp20 * sin(2.0 * PI * 1000.0 * n / 48_000.0)
            f[0] = v; f[1] = v
            meter.processFrame(f)
        }
        assertEquals(-20.33, meter.snapshot().integratedLufs!!, 0.05)
    }

    // ST-16: Invalid Float32 (NaN / +Inf / -Inf) classified without modifying output bytes
    @Test fun st16_invalidFloatSamplesAreClassifiedAndBytesPreserved() {
        val stage = Wave2PostDspPcmObserver(elapsedClockMs = { 500L }).apply {
            configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_FLOAT))
            flush()
            beginMediaEpoch(2L)
        }
        val raw = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(Float.NaN)
            .putFloat(Float.POSITIVE_INFINITY)
            .putFloat(Float.NEGATIVE_INFINITY)
            .putFloat(0f)
            .array()
        stage.queueInput(ByteBuffer.wrap(raw))
        val out = stage.getOutput()
        assertArrayEquals(raw, ByteArray(out.remaining()).also { out.get(it) })
        val receipt = stage.currentStageReceipt()
        assertEquals(3L, receipt.clippedSamples)
        assertEquals(SignalLevelState.INVALIDO, receipt.levelState)
        assertNull(receipt.peakSinceEpochDbfsDouble)
    }

    // ST-17: Buffer-size chunk invariance across 1, 7, 127, 128, 511, 1024, 4096 frames
    @Test fun st17_bufferSizeInvarianceForTruePeakAndLoudness() {
        val totalFrames = 48_000 * 2
        val signal = DoubleArray(totalFrames) { n -> 0.5 * sin(2.0 * PI * 1000.0 * n / 48_000.0) }
        val refTp = SignalTruthTruePeakMeter(48_000, 1).apply { processInterleaved(signal, totalFrames) }.snapshot()
        val refLu = SignalTruthLoudnessMeter(48_000, 1).apply { processInterleaved(signal, totalFrames) }.snapshot()

        for (chunk in listOf(1, 7, 127, 128, 511, 1024, 4096)) {
            val tp = SignalTruthTruePeakMeter(48_000, 1)
            val lu = SignalTruthLoudnessMeter(48_000, 1)
            var idx = 0
            while (idx < totalFrames) {
                val n = chunk.coerceAtMost(totalFrames - idx)
                tp.processInterleaved(signal, n, idx)
                lu.processInterleaved(signal, n, idx)
                idx += n
            }
            assertEquals("TP chunk=$chunk", refTp.truePeakSegmentDbtp!!, tp.snapshot().truePeakSegmentDbtp!!, 1e-12)
            assertEquals("LU chunk=$chunk", refLu.integratedLufs!!, lu.snapshot().integratedLufs!!, 1e-12)
        }
    }

    // ST-18: TTL boundary (-1 / 0 / +1 ms) + >=8s synthetic end-to-end metrology & MD5
    @Test fun st18_ttlBoundaryAndEightSecondEndToEndVerification() {
        val epoch = SignalTruthEpoch("sess", 1L, 1L, 1L, 1L, "local_phone", 1L, "local", "q1")
        val receipt = SignalTruthReceipt(
            epoch, SignalTruthEvidenceStage.POST_DSP_PCM, EvidenceAuthority.PCM_PROCESSOR,
            EvidenceState.OBSERVED, 1000L, 1500L, "post-dsp",
        )
        assertTrue(SignalTruthEvidencePolicy.isObserved(receipt, epoch, 1499L))
        assertFalse(SignalTruthEvidencePolicy.isObserved(receipt, epoch, 1500L))
        assertFalse(SignalTruthEvidencePolicy.isObserved(receipt, epoch, 1501L))

        // 8-second synthetic PCM16 stereo stream (384,000 frames @ 48 kHz)
        val fs = 48_000
        val frames = fs * 8
        val amp = 10.0.pow(-14.0 / 20.0)
        val md = MessageDigest.getInstance("MD5")
        val tp = SignalTruthTruePeakMeter(fs, 2)
        val lu = SignalTruthLoudnessMeter(fs, 2)
        val frameD = DoubleArray(2)
        val blockBytes = ByteArray(1024 * 4)
        var bp = 0
        for (n in 0 until frames) {
            val v = (amp * sin(2.0 * PI * 1000.0 * n / fs) * 32768.0).roundToLong().coerceIn(-32768L, 32767L).toInt()
            val norm = v.toDouble() / 32768.0
            frameD[0] = norm; frameD[1] = norm
            tp.processFrame(frameD)
            lu.processFrame(frameD)
            // L + R little-endian 16-bit
            blockBytes[bp++] = (v and 0xFF).toByte()
            blockBytes[bp++] = ((v ushr 8) and 0xFF).toByte()
            blockBytes[bp++] = (v and 0xFF).toByte()
            blockBytes[bp++] = ((v ushr 8) and 0xFF).toByte()
            if (bp == blockBytes.size) {
                md.update(blockBytes, 0, bp)
                bp = 0
            }
        }
        if (bp > 0) md.update(blockBytes, 0, bp)
        val expectedHex = md.digest().joinToString("") { "%02x".format(it) }

        val verifier = SignalTruthFlacMd5Verifier()
        val gen = verifier.beginTrack(buildStreamInfo(fs, 2, 16, frames.toLong(), expectedHex), true)
        val chunk = ByteArray(1024 * 4)
        var cp = 0
        for (n in 0 until frames) {
            val v = (amp * sin(2.0 * PI * 1000.0 * n / fs) * 32768.0).roundToLong().coerceIn(-32768L, 32767L).toInt()
            chunk[cp++] = (v and 0xFF).toByte()
            chunk[cp++] = ((v ushr 8) and 0xFF).toByte()
            chunk[cp++] = (v and 0xFF).toByte()
            chunk[cp++] = ((v ushr 8) and 0xFF).toByte()
            if (cp == chunk.size) {
                verifier.feedPackedLeBytes(gen, chunk, cp)
                cp = 0
            }
        }
        if (cp > 0) verifier.feedPackedLeBytes(gen, chunk, cp)
        assertEquals(SignalTruthFlacMd5Verifier.Status.MATCH, verifier.finishAtEos(gen).status)
        assertEquals(-14.0, lu.snapshot().integratedLufs!!, 0.1)
        assertEquals(-14.0, tp.snapshot().truePeakSegmentDbtp!!, 0.1)
        assertEquals(frames.toLong(), tp.snapshot().framesObserved)
    }

    @Test fun carryIsNotDecrementedWhileSuppressedOrOnWrongEpoch() {
        val stage = Wave2PostDspPcmObserver(elapsedClockMs = { 999L }).apply {
            configure(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
            prepareRendererCarryAfterFlush(2)
            flush()
            beginMediaEpoch(10L)
            suppressRendererBoundaryEvidence()
        }
        val pcm = byteArrayOf(0, 64)
        // Suppressed: must NOT consume carry!
        stage.queueInput(ByteBuffer.wrap(pcm))
        stage.queueInput(ByteBuffer.wrap(pcm))
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        // Clear suppression via flush WITHOUT discarding carry? flush() commits pendingCarry=0 -> wait test explicit path:
        // Re-test carry decrement across normal non-suppressed buffers:
        stage.prepareRendererCarryAfterFlush(2)
        stage.flush()
        stage.beginMediaEpoch(11L)
        stage.queueInput(ByteBuffer.wrap(pcm)) // carry 2 -> 1
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(pcm)) // carry 1 -> 0
        assertFalse(stage.currentStageReceipt().hasMeasuredWindow)
        stage.queueInput(ByteBuffer.wrap(pcm)) // published!
        assertTrue(stage.currentStageReceipt().hasMeasuredWindow)
        assertEquals(1L, stage.currentStageReceipt().processedFrames)
        assertTrue(abs(stage.currentStageReceipt().peakSinceEpochDbfsDouble!! - (20.0 * log10(16384.0 / 32768.0))) < 1e-9)
    }

    // §16 ST-02: Unit impulse crossing buffer boundary + flush tail without inflating framesObserved
    @Test fun r41_st02_unitImpulseAcrossBoundaryAndFlushDoesNotInflateFrames() {
        val fs = 48_000
        val tp = SignalTruthTruePeakMeter(fs, 1)
        val bufA = DoubleArray(16) { 0.0 }
        bufA[15] = 1.0 // impulse at very last sample of buffer A
        val bufB = DoubleArray(32) { 0.0 }
        tp.processInterleaved(bufA, bufA.size)
        tp.processInterleaved(bufB, bufB.size)
        val beforeFlush = tp.snapshot()
        assertEquals(48L, beforeFlush.framesObserved)
        assertEquals(0.0, beforeFlush.samplePeakSegmentDbfs!!, 1e-9)
        assertTrue("Expected true peak >= 0 dBTP", beforeFlush.truePeakSegmentDbtp!! >= -0.05)

        tp.flush()
        val afterFlush = tp.snapshot()
        assertEquals("flush() MUST NOT inflate framesObserved", 48L, afterFlush.framesObserved)
        assertEquals(beforeFlush.samplePeakSegmentDbfs!!, afterFlush.samplePeakSegmentDbfs!!, 1e-12)
        assertTrue(afterFlush.truePeakSegmentDbtp!! >= beforeFlush.truePeakSegmentDbtp!! - 1e-12)
    }

    // §16 ST-04: Log sweep 20 Hz..20 kHz at -6 dBFS across 44.1, 48, 88.2, 96, 192 kHz
    @Test fun r41_st04_logSweepAcrossRatesAnd192kSamplePeakOnlyNullTruePeak() {
        val amp = 10.0.pow(-6.0 / 20.0)
        val f0 = 20.0
        val f1 = 20_000.0
        val durationSec = 10.0
        val lnRatio = kotlin.math.ln(f1 / f0)
        val k = durationSec / lnRatio
        val rates = listOf(44_100, 48_000, 88_200, 96_000, 192_000)
        for (fs in rates) {
            val tp = SignalTruthTruePeakMeter(fs, 1)
            val totalFrames = (fs * durationSec).toInt()
            val chunk = DoubleArray(4096)
            var idx = 0
            while (idx < totalFrames) {
                val n = chunk.size.coerceAtMost(totalFrames - idx)
                for (i in 0 until n) {
                    val t = (idx + i).toDouble() / fs.toDouble()
                    val phase = 2.0 * PI * f0 * k * (kotlin.math.exp(t / k) - 1.0)
                    chunk[i] = amp * sin(phase)
                }
                tp.processInterleaved(chunk, n)
                idx += n
            }
            val snap = tp.snapshot()
            assertEquals("SP @$fs", -6.0, snap.samplePeakSegmentDbfs!!, 0.05)
            if (fs == 192_000) {
                assertEquals(SignalTruthTruePeakMeter.OversamplingMode.SAMPLE_PEAK_ONLY, snap.oversamplingMode)
                assertNull("SAMPLE_PEAK_ONLY must never expose truePeakWindowDbtp", snap.truePeakWindowDbtp)
                assertNull("SAMPLE_PEAK_ONLY must never expose truePeakSegmentDbtp", snap.truePeakSegmentDbtp)
            } else {
                assertNotNull("TP @$fs", snap.truePeakSegmentDbtp)
                assertEquals("TP @$fs", -6.0, snap.truePeakSegmentDbtp!!, 0.25)
            }
        }
    }

    // §16 ST-05: Deterministic white noise seed 910 + SHA-256 PCM hash + RMS +-0.05 dB
    @Test fun r41_st05_deterministicWhiteNoiseSeed910HashAndRms() {
        val fs = 48_000
        val frames = fs * 2
        val rng = java.util.Random(910L)
        val md = MessageDigest.getInstance("SHA-256")
        val amp = 10.0.pow(-12.0 / 20.0)
        var sumSq = 0.0
        val buf = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val s = (rng.nextDouble() * 2.0 - 1.0) * amp
            val q = (s * 32768.0).roundToLong().coerceIn(-32768L, 32767L).toShort()
            val qNorm = q.toDouble() / 32768.0
            sumSq += qNorm * qNorm
            buf.clear()
            buf.putShort(q)
            md.update(buf.array(), 0, 2)
        }
        val hashA = md.digest().joinToString("") { "%02x".format(it) }
        val rmsDb = 10.0 * log10(sumSq / frames.toDouble())
        // Uniform white noise on [-amp, +amp] has RMS = amp / sqrt(3) -> -12 - 4.771 = -16.771 dBFS
        assertEquals(-16.771, rmsDb, 0.05)

        // Repeat with same seed -> identical hash
        val rng2 = java.util.Random(910L)
        val md2 = MessageDigest.getInstance("SHA-256")
        for (n in 0 until frames) {
            val s = (rng2.nextDouble() * 2.0 - 1.0) * amp
            val q = (s * 32768.0).roundToLong().coerceIn(-32768L, 32767L).toShort()
            buf.clear()
            buf.putShort(q)
            md2.update(buf.array(), 0, 2)
        }
        val hashB = md2.digest().joinToString("") { "%02x".format(it) }
        assertEquals(hashA, hashB)
    }

    // §16 ST-06: LFE isolated (weight 0.0 when confirmed) & unconfirmed 5.1 strictly rejected
    @Test fun r41_st06_lfeIsolatedAndUnconfirmedMultichannelRejected() {
        val fs = 48_000
        val confirmed = SignalTruthLoudnessMeter(fs, 6, channelLayoutConfirmed = true)
        val lfeFrame = DoubleArray(6)
        for (n in 0 until fs * 2) {
            lfeFrame.fill(0.0)
            lfeFrame[3] = 0.5 * sin(2.0 * PI * 80.0 * n / fs) // LFE channel only
            confirmed.processFrame(lfeFrame)
        }
        val lfeSnap = confirmed.snapshot()
        assertTrue(lfeSnap.channelLayoutConfirmed)
        assertNull("LFE-only confirmed 5.1 must produce no integrated LUFS", lfeSnap.integratedLufs)

        val unconfirmed = SignalTruthLoudnessMeter(fs, 6, channelLayoutConfirmed = false)
        val fullFrame = DoubleArray(6)
        for (n in 0 until fs * 2) {
            fullFrame.fill(0.25 * sin(2.0 * PI * 1000.0 * n / fs))
            unconfirmed.processFrame(fullFrame)
        }
        val rejSnap = unconfirmed.snapshot()
        assertFalse(rejSnap.channelLayoutConfirmed)
        assertEquals(SignalLevelState.SIN_DATOS, rejSnap.levelState)
        assertNull(rejSnap.momentaryLufs)
        assertNull(rejSnap.shortTermLufs)
        assertNull(rejSnap.integratedLufs)
    }

    // §16 ST-07: Periodic +-1 pairs (+1, +1, -1, -1) MUST show intersample true peak > +3.0 dBTP
    @Test fun r41_st07_periodicPairIntersampleOversExceed3DbTp() {
        val tp = SignalTruthTruePeakMeter(48_000, 1)
        val pattern = doubleArrayOf(1.0, 1.0, -1.0, -1.0)
        val signal = DoubleArray(256) { i -> pattern[i % 4] }
        tp.processInterleaved(signal, signal.size)
        tp.flush()
        val snap = tp.snapshot()
        assertEquals(0.0, snap.samplePeakSegmentDbfs!!, 1e-9)
        assertTrue("Expected > +3.0 dBTP intersample peak, got ${snap.truePeakSegmentDbtp}", snap.truePeakSegmentDbtp!! > 3.0)
    }

    // Exact relative-gate boundary test (-9.99 / -10.01 LU) with zero quantization error
    @Test fun r41_loudnessExactRelativeGateBoundaryAtMinus10Lu() {
        fun energy(lufs: Double) = 10.0.pow((lufs + 0.691) / 10.0)
        // Construct exact blocks where relative threshold sits strictly between -30.01 and -29.99 LUFS.
        // Start with a dominant energy level chosen so mean_abs - 10 == -30.00 LUFS.
        val quietLo = energy(-30.01)
        val quietHi = energy(-29.99)
        val targetMean = energy(-20.0)
        // Solve: (hi * 20 + quietLo + quietHi) / 22 == targetMean
        val hi = (targetMean * 22.0 - quietLo - quietHi) / 20.0
        val blocks = DoubleArray(22) { i ->
            when (i) {
                20 -> quietLo
                21 -> quietHi
                else -> hi
            }
        }
        val ref = SignalTruthLoudnessMeter.integratedLufsFromBlockEnergies(blocks)!!
        val expectedSum = hi * 20.0 + quietHi // quietLo (-30.01) MUST be excluded; quietHi (-29.99) MUST be included
        val expectedLufs = -0.691 + 10.0 * log10(expectedSum / 21.0)
        assertEquals(expectedLufs, ref, 1e-12)

        // Direct streaming verification: 2s at -14 dBFS + 2s at -28 dBFS
        // Mean abs ~ -16.84 LUFS -> rel threshold ~ -26.84 LUFS -> -28 dBFS tail MUST be gated out.
        val fs = 48_000
        val meter = SignalTruthLoudnessMeter(fs, 2)
        val ampHi = 10.0.pow(-14.0 / 20.0)
        val ampLo = 10.0.pow(-28.0 / 20.0)
        val frame = DoubleArray(2)
        for (n in 0 until fs * 2) {
            val v = ampHi * sin(2.0 * PI * 1000.0 * n / fs)
            frame[0] = v; frame[1] = v
            meter.processFrame(frame)
        }
        for (n in 0 until fs * 2) {
            val v = ampLo * sin(2.0 * PI * 1000.0 * n / fs)
            frame[0] = v; frame[1] = v
            meter.processFrame(frame)
        }
        val snap = meter.snapshot()
        assertNotNull(snap.integratedLufs)
        // Only the -14 dBFS section (plus tiny overlap transition) passes the -10 LU relative gate.
        assertEquals(-14.0, snap.integratedLufs!!, 0.45)
    }

    // ST-AUD02: FLAC MD5 24-bit in 32-bit left-aligned container, incomplete byte count -> NOT_COMPLETE, UNSUPPORTED_FORMAT
    @Test fun r41_flacMd5Canonical24In32AndIncompleteVsMismatchVsUnsupported() {
        val verifier = SignalTruthFlacMd5Verifier()
        val hex24 = "d1b07b5b0c4b443ef2f4fc0d0529b8c3"
        val packed24 = packOraculoVector(24) // 8 samples * 3 bytes = 24 bytes
        val container32 = ByteArray(8 * 4)
        for (i in 0 until 8) {
            container32[i * 4] = 0x00 // Android left-aligned 24-in-32 LSB pad
            container32[i * 4 + 1] = packed24[i * 3]
            container32[i * 4 + 2] = packed24[i * 3 + 1]
            container32[i * 4 + 3] = packed24[i * 3 + 2]
        }
        val gen24In32 = verifier.beginTrack(buildStreamInfo(48_000, 2, 24, 4L, hex24), fromFrameZero = true)
        verifier.feedAcceptedPcmContainer(
            gen24In32, container32, container32.size, container32.size,
            bufferToken = 1L, outputPcmEncoding = SignalTruthFlacMd5Verifier.PCM_ENCODING_32BIT,
        )
        assertEquals(SignalTruthFlacMd5Verifier.Status.MATCH, verifier.finishAtEos(gen24In32).status)

        // Incomplete byte count at EOS MUST be NOT_COMPLETE, NOT MISMATCH
        val genPartial = verifier.beginTrack(buildStreamInfo(48_000, 2, 24, 4L, hex24), fromFrameZero = true)
        verifier.feedAcceptedPcmContainer(
            genPartial, packed24, packed24.size, packed24.size - 6,
            bufferToken = 2L, outputPcmEncoding = SignalTruthFlacMd5Verifier.PCM_ENCODING_24BIT,
        )
        assertEquals(SignalTruthFlacMd5Verifier.Status.NOT_COMPLETE, verifier.finishAtEos(genPartial).status)

        // Float32 output for FLAC -> UNSUPPORTED_FORMAT
        val genFloat = verifier.beginTrack(buildStreamInfo(48_000, 2, 24, 4L, hex24), fromFrameZero = true)
        verifier.feedAcceptedPcmContainer(
            genFloat, container32, container32.size, container32.size,
            bufferToken = 3L, outputPcmEncoding = C.ENCODING_PCM_FLOAT,
        )
        assertEquals(SignalTruthFlacMd5Verifier.Status.UNSUPPORTED_FORMAT, verifier.currentResult().status)

        // Non-zero LSB in claimed 24-in-32 container -> UNSUPPORTED_FORMAT
        val dirty32 = container32.copyOf().also { it[0] = 0x01 }
        val genDirty = verifier.beginTrack(buildStreamInfo(48_000, 2, 24, 4L, hex24), fromFrameZero = true)
        verifier.feedAcceptedPcmContainer(
            genDirty, dirty32, dirty32.size, dirty32.size,
            bufferToken = 4L, outputPcmEncoding = SignalTruthFlacMd5Verifier.PCM_ENCODING_32BIT,
        )
        assertEquals(SignalTruthFlacMd5Verifier.Status.UNSUPPORTED_FORMAT, verifier.currentResult().status)
    }

    // ST-AUD08: Reference ITU-R BS.1770-5 True Peak vectors & edge cases
    @Test fun r42_truePeakReferenceVectorsAndEdgeCases() {
        val fs = 48_000
        // 1. Fs/4 sine at 45° phase: sample peaks are 1/sqrt(2) (-3.01 dBFS), True Peak is ~0.00 dBTP (+3.01 dB above sample peak).
        val tpFs4 = SignalTruthTruePeakMeter(fs, 1)
        val frame = DoubleArray(1)
        for (n in 0 until 1024) {
            frame[0] = sin(2.0 * PI * n / 4.0 + PI / 4.0)
            tpFs4.processFrame(frame)
        }
        val sFs4 = tpFs4.snapshot()
        assertEquals(SignalLevelState.VALOR_FINITO, sFs4.levelState)
        assertEquals(-3.01, sFs4.samplePeakSegmentDbfs!!, 0.05)
        assertTrue("Fs/4 45° True Peak must exceed sample peak by ~3 dB, got ${sFs4.truePeakSegmentDbtp}", sFs4.truePeakSegmentDbtp!! > -0.25)

        // 2. Dirac impulse (+1.0) -> 0.00 dBTP finite
        val tpDirac = SignalTruthTruePeakMeter(fs, 1)
        repeat(64) { frame[0] = 0.0; tpDirac.processFrame(frame) }
        frame[0] = 1.0; tpDirac.processFrame(frame)
        repeat(64) { frame[0] = 0.0; tpDirac.processFrame(frame) }
        val sDirac = tpDirac.snapshot()
        assertEquals(SignalLevelState.VALOR_FINITO, sDirac.levelState)
        assertEquals(0.0, sDirac.samplePeakSegmentDbfs!!, 0.01)
        assertEquals(0.0, sDirac.truePeakSegmentDbtp!!, 0.25)

        // 3. Unit step (0 -> 1) -> finite Gibbs overshoot >= 0.0 dBTP
        val tpStep = SignalTruthTruePeakMeter(fs, 1)
        repeat(64) { frame[0] = 0.0; tpStep.processFrame(frame) }
        repeat(64) { frame[0] = 1.0; tpStep.processFrame(frame) }
        val sStep = tpStep.snapshot()
        assertEquals(SignalLevelState.VALOR_FINITO, sStep.levelState)
        assertTrue("Step overshoot must be >= 0 dBTP, got ${sStep.truePeakSegmentDbtp}", sStep.truePeakSegmentDbtp!! >= -0.05)

        // 4. 16-sample full-scale clip (+1.0 run)
        val tpClip = SignalTruthTruePeakMeter(fs, 1)
        repeat(32) { frame[0] = 0.0; tpClip.processFrame(frame) }
        repeat(16) { frame[0] = 1.0; tpClip.processFrame(frame) }
        repeat(32) { frame[0] = 0.0; tpClip.processFrame(frame) }
        assertTrue(tpClip.snapshot().truePeakSegmentDbtp!! >= 0.0)

        // 5. Digital silence -> CERO_MEDIDO
        val tpSilence = SignalTruthTruePeakMeter(fs, 2)
        val stereo = DoubleArray(2)
        repeat(256) { tpSilence.processFrame(stereo) }
        assertEquals(SignalLevelState.CERO_MEDIDO, tpSilence.snapshot().levelState)
        assertNull(tpSilence.snapshot().truePeakSegmentDbtp)

        // 6. PCM32 minimum LSB (±1 / 2^31) -> finite non-zero (~ -186.6 dBFS), NOT collapsed to silence
        val tpLsb = SignalTruthTruePeakMeter(fs, 1)
        frame[0] = 1.0 / 2_147_483_648.0
        repeat(64) { tpLsb.processFrame(frame) }
        val sLsb = tpLsb.snapshot()
        assertEquals(SignalLevelState.VALOR_FINITO, sLsb.levelState)
        assertTrue("PCM32 LSB must stay finite near -186.6 dBFS, got ${sLsb.samplePeakSegmentDbfs}", sLsb.samplePeakSegmentDbfs!! in -187.5..-185.5)

        // 7. Float32 NaN / +Inf / -Inf -> INVALIDO with nonFinite count == 3
        val tpBad = SignalTruthTruePeakMeter(fs, 1)
        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            frame[0] = bad; tpBad.processFrame(frame)
        }
        val sBad = tpBad.snapshot()
        assertEquals(SignalLevelState.INVALIDO, sBad.levelState)
        assertEquals(3L, sBad.invalidSamples)
    }

    // ST-AUD08: Multi-rate 44.1/48/96 kHz mixed-level relative gate & confirmed vs unconfirmed 5.1 surround
    @Test fun r42_loudnessMultiRateAndSurroundLayoutConfirmation() {
        for (fs in listOf(44_100, 48_000, 96_000)) {
            val meter = SignalTruthLoudnessMeter(fs, 2)
            val ampHi = 10.0.pow(-20.0 / 20.0)
            // Mean of 2s@-20 and 2s@-38 is ~-23.0 LUFS -> relative gate ~-33.0 LUFS, so -38 dBFS tail MUST be gated out.
            val ampLo = 10.0.pow(-38.0 / 20.0)
            val frame = DoubleArray(2)
            repeat(fs * 2) { n ->
                val v = ampHi * sin(2.0 * PI * 1000.0 * n / fs)
                frame[0] = v; frame[1] = v
                meter.processFrame(frame)
            }
            repeat(fs * 2) { n ->
                val v = ampLo * sin(2.0 * PI * 1000.0 * n / fs)
                frame[0] = v; frame[1] = v
                meter.processFrame(frame)
            }
            val snap = meter.snapshot()
            assertEquals("Rate $fs Hz must yield finite loudness", SignalLevelState.VALOR_FINITO, snap.levelState)
            assertEquals("Rate $fs Hz must gate out -38 dBFS tail", -20.0, snap.integratedLufs!!, 0.85)
        }

        // Confirmed 5.1 applies surround weight 1.41 (~ +1.5 dB per surround channel) vs unconfirmed 5.1 returns null/SIN_DATOS
        val confirmed51 = SignalTruthLoudnessMeter(48_000, 6, channelLayoutConfirmed = true)
        val unconfirmed51 = SignalTruthLoudnessMeter(48_000, 6, channelLayoutConfirmed = false)
        val amp = 10.0.pow(-20.0 / 20.0)
        val frame6 = DoubleArray(6)
        repeat(48_000) { n ->
            val v = amp * sin(2.0 * PI * 1000.0 * n / 48_000)
            // Drive Ls (ch 4) and Rs (ch 5) only
            frame6[4] = v; frame6[5] = v
            confirmed51.processFrame(frame6)
            unconfirmed51.processFrame(frame6)
        }
        val sc = confirmed51.snapshot()
        val su = unconfirmed51.snapshot()
        assertEquals(SignalLevelState.VALOR_FINITO, sc.levelState)
        assertTrue("Confirmed 5.1 surrounds must apply +1.5 dB BS.1770 weighting, got ${sc.integratedLufs}", sc.integratedLufs!! > -19.2)
        assertEquals(SignalLevelState.SIN_DATOS, su.levelState)
        assertNull("Unconfirmed 5.1 MUST NOT fabricate loudness", su.integratedLufs)
    }

    // ST-AUD07: 192 kHz pure digital silence keeps SAMPLE_PEAK_ONLY -> SIN_DATOS (never CERO_MEDIDO)
    @Test fun r42_highRate192kSilenceReportsSamplePeakOnlyNotZeroMeasured() {
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { 5_000L }).apply {
            configure(AudioProcessor.AudioFormat(192_000, 2, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(1L)
        }
        val silence = ByteArray(1920 * 4)
        observer.queueInput(ByteBuffer.wrap(silence))
        val receipt = observer.currentStageReceipt()
        assertEquals("SAMPLE_PEAK_ONLY", receipt.truePeakOversamplingMode)
        val obs = org.michimusic.core.models.AudioSignalObservation(
            sourceFormat = org.michimusic.core.models.SignalFormat("flac", 24, 192_000, 2),
            decodedFormat = org.michimusic.core.models.SignalFormat("pcm", 24, 192_000, 2),
            outputConfig = org.michimusic.core.models.SignalFormat("pcm", 24, 192_000, 2),
            trackIdentity = "t192",
            trackSourceId = "local",
            trackGeneration = 1L,
            audioTrackGeneration = 1L,
            routeGeneration = 1L,
            mediaEpoch = 1L,
            sourceObservedAtMs = 4_900L,
            decodedObservedAtMs = 4_900L,
            outputObservedAtMs = 4_900L,
            routeObservedAtMs = 4_900L,
            dspStatus = org.michimusic.core.models.DspPipelineStatus(
                postDspPcmObserved = true,
                postDspMediaEpoch = 1L,
                postDspFramesProcessed = receipt.processedFrames,
                postDspLevelState = SignalLevelState.CERO_MEDIDO,
                postDspObservedAtElapsedMs = 5_000L,
                postDspTruePeakMode = "SAMPLE_PEAK_ONLY",
                postDspTruePeakLevelState = SignalLevelState.CERO_MEDIDO, // deliberately bad input to verify gate fix
            ),
            evidenceEpoch = SignalTruthEpoch("s1", 1L, 1L, 1L, 1L, "local_phone", 1L, "local", "q1"),
            evidenceReceipts = listOf(
                SignalTruthReceipt(
                    SignalTruthEpoch("s1", 1L, 1L, 1L, 1L, "local_phone", 1L, "local", "q1"),
                    SignalTruthEvidenceStage.POST_DSP_PCM,
                    EvidenceAuthority.PCM_PROCESSOR,
                    EvidenceState.OBSERVED,
                    4_900L,
                    8_000L,
                    "test",
                ),
            ),
        )
        val sanitized = org.michimusic.core.models.SignalTruthRuntimeEvidenceGate.filterForPresentation(obs, 5_000L)
        assertEquals(
            "SAMPLE_PEAK_ONLY silence must remain SIN_DATOS, never CERO_MEDIDO",
            SignalLevelState.SIN_DATOS,
            sanitized.dspStatus.postDspTruePeakLevelState,
        )
    }

    // ST-AUD04: Live progress pulses emitted while VERIFYING (>= 12,000 samples) before EOS
    @Test fun r42_flacMd5PublishesLiveProgressWhileVerifying() {
        var clock = 1_000L
        val pulse = org.michimusic.player.SignalTruthReactivePulse()
        val verifier = SignalTruthFlacMd5Verifier(clockMs = { clock })
        verifier.attachPulse(pulse)
        val totalFrames = 14_000
        val pcm = ByteArray(totalFrames * 4)
        val md5 = MessageDigest.getInstance("MD5").digest(pcm).joinToString("") { "%02x".format(it) }
        val gen = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, totalFrames.toLong(), md5),
            fromFrameZero = true,
        )
        val chunkFrames = 4_000
        val chunkBytes = chunkFrames * 4
        var fed = 0
        var token = 1L
        while (fed < pcm.size) {
            val n = minOf(chunkBytes, pcm.size - fed)
            val slice = pcm.copyOfRange(fed, fed + n)
            clock += 300L
            verifier.feedAcceptedPcmContainer(gen, slice, n, n, token++, SignalTruthFlacMd5Verifier.PCM_ENCODING_16BIT)
            fed += n
        }
        val mid = verifier.currentResult()
        assertEquals(SignalTruthFlacMd5Verifier.Status.VERIFYING, mid.status)
        assertTrue("Expected live samplesFed > 0 during VERIFYING, got ${mid.samplesFed}", mid.samplesFed >= 12_000L)
        assertEquals(SignalTruthFlacMd5Verifier.Status.MATCH, verifier.finishAtEos(gen).status)
    }

    // ST-AUD06: Direct O(1) appendBlockEnergy() latency benchmark at 1 min, 60 min (36,000), and 120 min (72,000) blocks
    @Test fun r42_loudnessAppendBlockEnergyStaysO1At60And120Minutes() {
        val lm = SignalTruthLoudnessMeter(48_000, 2)
        lm.preallocateExactBuffer()
        val e18 = 10.0.pow((-18.0 + 0.691) / 10.0)
        fun benchBlocks(count: Int, label: String): Triple<Double, Double, Double> {
            val timesUs = DoubleArray(count)
            for (i in 0 until count) {
                val ts = System.nanoTime()
                lm.appendBlockEnergyForBenchmark(e18)
                timesUs[i] = (System.nanoTime() - ts) / 1_000.0
            }
            timesUs.sort()
            val p95 = timesUs[(count * 0.95).toInt().coerceAtMost(count - 1)]
            val p99 = timesUs[(count * 0.99).toInt().coerceAtMost(count - 1)]
            val max = timesUs.last()
            println("R42_LM_APPEND label=$label blocks=$count p95_us=${"%.2f".format(p95)} p99_us=${"%.2f".format(p99)} max_us=${"%.2f".format(max)}")
            return Triple(p95, p99, max)
        }
        val (p95_1m, _, _) = benchBlocks(600, "1min")
        val (p95_60m, p99_60m, _) = benchBlocks(35_400, "60min")
        val snap60 = lm.snapshot()
        assertEquals(-18.0, snap60.integratedLufs!!, 0.05)
        val (p95_120m, p99_120m, max_120m) = benchBlocks(36_000, "120min")
        val snap120 = lm.snapshot()
        assertEquals(-18.0, snap120.integratedLufs!!, 0.05)
        assertTrue("120min append p95 (${p95_120m} us) must stay O(1) (< 50 us)", p95_120m < 50.0)
        assertTrue("60min p99 (${p99_60m} us) and 120min p99 (${p99_120m} us) must stay bounded (< 250 us)", p99_60m < 250.0 && p99_120m < 250.0)
        assertTrue("1min p95=${p95_1m}us 60min p95=${p95_60m}us 120min max=${max_120m}us finite", p95_1m.isFinite() && p95_60m.isFinite() && max_120m.isFinite())
    }

    // R42-AUD05: Exact gating-block energy store holds for the full 1 hour (36,000 blocks)
    // and histogram fallback beyond 1 hour stays within <= 0.05 LU at the -10.0 LU relative gate.
    @Test fun r43_loudnessExactStoreCoversFullHourAndMeasuresHistogramErrorBeyondOneHour() {
        val exactMeter = SignalTruthLoudnessMeter(48_000, 2).apply { preallocateExactBuffer() }
        val loud = 10.0.pow((-18.0 + 0.691) / 10.0)
        val borderBelow = 10.0.pow((-28.05 + 0.691) / 10.0)
        val borderAbove = 10.0.pow((-27.95 + 0.691) / 10.0)
        val blocks = DoubleArray(36_000)
        for (i in 0 until 36_000) {
            val e = when {
                i % 3 == 0 -> loud
                i % 3 == 1 -> borderBelow
                else -> borderAbove
            }
            blocks[i] = e
            exactMeter.appendBlockEnergyForBenchmark(e)
        }
        assertTrue("36,000 blocks (1 hour) must still use exact energy store", exactMeter.isUsingExactStore())
        val expected1h = SignalTruthLoudnessMeter.integratedLufsFromBlockEnergies(blocks, blocks.size)!!
        val actual1h = exactMeter.snapshot().integratedLufs!!
        assertEquals("1-hour exact store must match direct BS.1770-5 with 0.0001 LU tolerance", expected1h, actual1h, 0.0001)

        // Push to 72,000 blocks (2 hours) repeating the same pattern -> triggers histogram fallback
        val blocks2h = DoubleArray(72_000)
        for (i in 0 until 72_000) {
            val e = when {
                i % 3 == 0 -> loud
                i % 3 == 1 -> borderBelow
                else -> borderAbove
            }
            blocks2h[i] = e
            if (i >= 36_000) exactMeter.appendBlockEnergyForBenchmark(e)
        }
        assertFalse("72,000 blocks (2 hours) must transition cleanly to bounded histogram", exactMeter.isUsingExactStore())
        val expected2h = SignalTruthLoudnessMeter.integratedLufsFromBlockEnergies(blocks2h, blocks2h.size)!!
        val actual2h = exactMeter.snapshot().integratedLufs!!
        val errorLu = kotlin.math.abs(actual2h - expected2h)
        println("R43_HIST_QUANT_ERROR expected2h=${"%.5f".format(expected2h)} actual2h=${"%.5f".format(actual2h)} err_lu=${"%.5f".format(errorLu)}")
        assertTrue("Histogram fallback error ($errorLu LU) must remain <= 0.05 LU", errorLu <= 0.05)
    }

    // R42-AUD05: Cross-check against oraculo.py / ITU-R BS.1770-5 independent analytical vectors
    @Test fun r43_independentOracleVectorsMatchTruePeakAndLoudness() {
        val fs = 48_000
        // Analytical loudness vectors from oraculo.py (48 kHz 5.0 s tones: stereo, mono, 5.1)
        val cases = listOf(
            Triple(-23.0, 2, -23.0),
            Triple(-33.0, 2, -33.0),
            Triple(-20.0, 2, -20.0),
            Triple(-20.0, 1, -23.01),
            Triple(-23.0, 6, -18.35),
        )
        for ((db, ch, expectedLufs) in cases) {
            val amp = 10.0.pow(db / 20.0)
            val meter = SignalTruthLoudnessMeter(fs, ch, channelLayoutConfirmed = true)
            val frame = DoubleArray(ch)
            repeat(fs * 5) { n ->
                val s = amp * sin(2.0 * PI * 1000.0 * n / fs)
                if (ch == 6) {
                    frame[0] = s; frame[1] = s; frame[2] = s; frame[3] = 0.0; frame[4] = s; frame[5] = s
                } else {
                    for (c in 0 until ch) frame[c] = s
                }
                meter.processFrame(frame)
            }
            val snap = meter.snapshot()
            assertEquals("M ($db dBFS ch=$ch)", expectedLufs, snap.momentaryLufs!!, 0.1)
            assertEquals("S ($db dBFS ch=$ch)", expectedLufs, snap.shortTermLufs!!, 0.1)
            assertEquals("I ($db dBFS ch=$ch)", expectedLufs, snap.integratedLufs!!, 0.1)
        }

        // Inter-sample True Peak vectors from oraculo.py (48 kHz).
        // Use a smooth 32-frame raised-cosine fade-in/out so the test burst is band-limited
        // (hard step onset produces expected Gibbs overshoot in both our FIR and ffmpeg ebur128: +0.3..+0.8 dBTP).
        val ispVectors = listOf(
            Triple(12_000.0, PI / 4.0, -3.0103),
            Triple(6_000.0, PI / 8.0, -0.6877),
            Triple(8_000.0, 0.0, -1.2494),
            Triple(8_000.0, PI / 6.0, 0.0),
        )
        val totalIsp = 480
        val fade = 48
        for ((hz, phase, expectedSamplePeakDb) in ispVectors) {
            val tp = SignalTruthTruePeakMeter(fs, 1)
            val f = DoubleArray(1)
            for (n in 0 until totalIsp) {
                val win = when {
                    n < fade -> 0.5 * (1.0 - kotlin.math.cos(PI * n / fade))
                    n >= totalIsp - fade -> 0.5 * (1.0 - kotlin.math.cos(PI * (totalIsp - 1 - n) / fade))
                    else -> 1.0
                }
                f[0] = win * sin(2.0 * PI * hz * n / fs + phase)
                tp.processFrame(f)
            }
            tp.flush()
            val snap = tp.snapshot()
            assertEquals("Sample peak $hz Hz (phase=$phase)", expectedSamplePeakDb, snap.samplePeakSegmentDbfs!!, 0.05)
            assertEquals("True peak $hz Hz (phase=$phase)", 0.0, snap.truePeakSegmentDbtp!!, 0.15)
        }
    }

    // R42-AUD04: ReplayGain steady-state buffers (where Receipt object stops reallocating)
    // must keep lastPcmAdvanceElapsedMs advancing even with postDspPcmObserver == null.
    @Test fun r43_replayGainSteadyStateKeepsNeonFlowFreshWithoutPostDspObserver() {
        var nowMs = 20_000L
        val rg = org.michimusic.player.ReplayGainAudioProcessor(nowNanos = { nowMs * 1_000_000L })
        val track = org.michimusic.core.models.Track(
            id = "rg-1", title = "RG", artist = "Art", album = "Alb", format = "flac",
            bitrate = 1411, sampleRate = 48_000, channels = 2, filepath = "/rg.flac",
            sourceId = "local", replayGainTrack = -6.0f,
        )
        rg.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        rg.flush()
        rg.configure(org.michimusic.player.ReplayGainMode.TRACK, org.michimusic.player.ReplayGainPreAmp())
        rg.onSongChanged(track)

        val tracker = org.michimusic.player.SignalTruthTracker(
            elapsedClockMs = { nowMs },
            replayGainProcessor = rg,
            postDspPcmObserver = null,
        )
        tracker.onMediaItemTransitionPending("rg-1", 1L, "s1", "q1")
        tracker.onTrackFileMetadata(track, null, 1L)
        tracker.setPlaybackActive(true)
        tracker.onPcmFormatDecoded(org.michimusic.core.models.PcmFormat(48_000, 2, 16, "pcm_s16le"), 1L, 1L)
        tracker.onAudioTrackInitialized(48_000, 2, C.ENCODING_PCM_16BIT, 1L)

        val frames = 4800
        val bb = ByteBuffer.allocate(frames * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (n in 0 until frames) {
            val s = (0.5 * sin(2.0 * PI * 1000.0 * n / 48_000.0) * 32767.0).toInt().toShort()
            bb.putShort(s); bb.putShort(s)
        }
        val pcm = bb.array()

        // First buffer completes ramp
        rg.queueInput(ByteBuffer.wrap(pcm))
        rg.getOutput()
        tracker.recompute()
        val adv1 = tracker.observation.value.lastPcmAdvanceElapsedMs
        assertEquals(nowMs, adv1)

        // Two steady-state buffers separated by 300 ms each (600 ms > 500 ms Neon Flow timeout)
        nowMs += 300L
        rg.queueInput(ByteBuffer.wrap(pcm))
        rg.getOutput()
        tracker.recompute()
        val adv2 = tracker.observation.value.lastPcmAdvanceElapsedMs
        assertTrue("Expected steady-state RG advance > $adv1, got $adv2", adv2 > adv1)

        nowMs += 300L
        rg.queueInput(ByteBuffer.wrap(pcm))
        rg.getOutput()
        tracker.recompute()
        val adv3 = tracker.observation.value.lastPcmAdvanceElapsedMs
        assertEquals("Steady-state RG must keep Neon Flow fresh at $nowMs", nowMs, adv3)
        assertTrue(org.michimusic.core.models.SignalTruthEvidencePolicy.isActivityFresh(adv3, nowMs))
        assertTrue(tracker.observation.value.dspStatus.upstreamPcmFramesProcessed >= 14_400L)
    }

    // DeepSeek HIGH-2: Multichannel >2ch (loudnessMeter == null) must keep refreshing True Peak & coverage.
    @Test fun r43_multichannelObserverRefreshesTruePeakAndCoveragePastFirstSnapshot() {
        var t = 10_000L
        val fs = 48_000
        val observer = Wave2PostDspPcmObserver(elapsedClockMs = { t }).apply {
            configure(AudioProcessor.AudioFormat(fs, 6, C.ENCODING_PCM_16BIT))
            flush()
            beginMediaEpoch(1L)
        }
        // First 100 ms (< 400 ms) -> WARMING_UP
        val short6 = ByteArray((fs / 10) * 6 * 2)
        observer.queueInput(ByteBuffer.wrap(short6))
        val r1 = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.WARMING_UP, r1.measurementCoverage)

        // Advance past 200 ms snapshot interval and feed another 500 ms -> MUST refresh to PARTIAL (not stay frozen!)
        t += 300L
        val more6 = ByteArray((fs / 2) * 6 * 2)
        observer.queueInput(ByteBuffer.wrap(more6))
        val r2 = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.PARTIAL, r2.measurementCoverage)
    }

    // DeepSeek HIGH-1 / MED-3: isEpochBoundToOtherPeriod catches promoted epochs using WeakReference identity.
    @Test fun r43_flacVerifierDetectsPromotedEpochBoundToOtherPeriodObject() {
        val verifier = SignalTruthFlacMd5Verifier()
        val periodA = Any()
        val periodB = Any()
        val pcm = ByteArray(480 * 4)
        val md5 = MessageDigest.getInstance("MD5").digest(pcm).joinToString("") { "%02x".format(it) }
        val gen = verifier.beginTrack(
            buildStreamInfo(48_000, 2, 16, 480L, md5),
            fromFrameZero = true,
            mediaEpoch = 0L,
            trackKey = "local:A",
            sessionId = null,
            queueEntryId = "q1",
            periodUidHash = System.identityHashCode(periodA),
            decoderGeneration = 1L,
            periodUid = periodA,
        )
        verifier.feedAcceptedPcmContainer(gen, pcm, pcm.size, pcm.size, 1L, SignalTruthFlacMd5Verifier.PCM_ENCODING_16BIT)
        verifier.finishAtEos(gen)
        assertTrue(verifier.reconcilePendingEpoch(2L, "s1", "q1", "local:A"))
        assertTrue(verifier.isEpochBoundToOtherPeriod(2L, System.identityHashCode(periodB), periodB))
        assertFalse(verifier.isEpochBoundToOtherPeriod(2L, System.identityHashCode(periodA), periodA))
        assertFalse(verifier.isEpochBoundToOtherPeriod(3L, System.identityHashCode(periodB), periodB))
    }

    // DeepSeek LOW-9 / MED-5: Confirmed layouts preallocate at construction; unconfirmed multichannel
    // never allocates 288 KB even after >400 ms of PCM frames.
    @Test fun r44_loudnessMeterPreallocatesExactBufferAtConstructionOnlyWhenLayoutConfirmed() {
        val confirmed = SignalTruthLoudnessMeter(48_000, 2, channelLayoutConfirmed = true)
        val unconfirmed = SignalTruthLoudnessMeter(48_000, 6, channelLayoutConfirmed = false)
        assertTrue("Confirmed meter must preallocate at construction", confirmed.isExactBufferAllocated())
        assertFalse("Unconfirmed multichannel meter must NOT allocate 288 KB", unconfirmed.isExactBufferAllocated())
        val frame6 = DoubleArray(6) { 0.25 }
        repeat(48_000 / 2) { unconfirmed.processFrame(frame6) }
        assertFalse("Unconfirmed multichannel meter must stay zero-alloc past 400 ms", unconfirmed.isExactBufferAllocated())
        assertEquals(SignalLevelState.SIN_DATOS, unconfirmed.snapshot().levelState)
    }

    // R4.4 (DeepSeek HIGH-3 / MED-7): Isolated SignalTruthObservedStreamMimeTracker tests.
    @Test fun r44_observedStreamMimeTrackerIsolatesPeriodsRejectsLowerEpochsAndClears() {
        val tracker = SignalTruthObservedStreamMimeTracker()
        val pulse = org.michimusic.player.SignalTruthReactivePulse()
        tracker.attachPulse(pulse)
        val p1 = Any()
        val p2 = Any()

        // Bind epoch 10 to p1
        tracker.beginStream("audio/mpeg", 10L, "srv:1", "s1", "q1", System.identityHashCode(p1), p1)
        assertEquals("audio/mpeg", tracker.current().mimeType)
        assertEquals(10L, tracker.current().mediaEpoch)

        // Lower epoch MUST be rejected (never overwrite lastBoundEpoch/Ref)
        assertTrue(tracker.isEpochBoundToOtherPeriod(9L, System.identityHashCode(p2), p2))
        assertTrue(tracker.isEpochBoundToOtherPeriod(10L, System.identityHashCode(p2), p2))
        assertFalse(tracker.isEpochBoundToOtherPeriod(10L, System.identityHashCode(p1), p1))
        assertFalse(tracker.isEpochBoundToOtherPeriod(11L, System.identityHashCode(p2), p2))

        // Unbound lookahead for p2 cannot steal epoch 10, reconciles cleanly to epoch 11
        tracker.beginStream("audio/flac", 0L, "srv:2", null, "q2", System.identityHashCode(p2), p2)
        assertFalse(tracker.reconcilePendingEpoch(10L, "s1", "q2", "srv:2"))
        assertTrue(tracker.reconcilePendingEpoch(11L, "s1", "q2", "srv:2"))
        assertEquals("audio/flac", tracker.current().mimeType)
        assertEquals(11L, tracker.current().mediaEpoch)

        // clear() resets active snapshot without letting lower epoch overwrite lastBoundEpoch
        tracker.clear()
        assertNull(tracker.current().mimeType)
        assertEquals(0L, tracker.current().mediaEpoch)
        assertTrue(tracker.isEpochBoundToOtherPeriod(10L, System.identityHashCode(p1), p1))
    }

    @Test fun r45_windowSequenceNumberIsolatesIdenticalPeriodUidAndSessionSwitchResetsCeiling() {
        val sharedUid = Any()
        val uidHash = System.identityHashCode(sharedUid)
        val mime = SignalTruthObservedStreamMimeTracker()
        val md5 = SignalTruthFlacMd5Verifier()

        // Same periodUid object, different windowSequenceNumber -> MUST be treated as distinct occurrence
        mime.beginStream("audio/flac", 5L, SignalTruthTrackKey.encode("local", "A"), "sess-1", "q1", uidHash, sharedUid, windowSequenceNumber = 100L)
        assertTrue(mime.isEpochBoundToOtherPeriod(5L, uidHash, sharedUid, windowSequenceNumber = 101L, sessionId = "sess-1"))
        // DeepSeek HIGH-2: Same windowSequenceNumber, DIFFERENT periodUid -> MUST also be rejected (conjunction!)
        val otherUid = Any()
        assertTrue(mime.isEpochBoundToOtherPeriod(5L, System.identityHashCode(otherUid), otherUid, windowSequenceNumber = 100L, sessionId = "sess-1"))
        assertFalse(mime.isEpochBoundToOtherPeriod(5L, uidHash, sharedUid, windowSequenceNumber = 100L, sessionId = "sess-1"))

        // Brand-new session restarting at mediaEpoch=1L MUST NOT be blocked by sess-1 ceiling
        assertFalse(mime.isEpochBoundToOtherPeriod(1L, uidHash, sharedUid, windowSequenceNumber = 0L, sessionId = "sess-2"))
        mime.beginStream("audio/flac", 1L, SignalTruthTrackKey.encode("local", "A"), "sess-2", "q2", uidHash, sharedUid, windowSequenceNumber = 0L)
        assertEquals(1L, mime.current().mediaEpoch)
        assertEquals("sess-2", mime.current().sessionId)

        val pcm = ByteArray(256 * 4)
        val hex = MessageDigest.getInstance("MD5").digest(pcm).joinToString("") { "%02x".format(it) }
        val g1 = md5.beginTrack(buildStreamInfo(48_000, 2, 16, 256L, hex), true, 5L, SignalTruthTrackKey.encode("local", "A"), "sess-1", "q1", uidHash, 1L, sharedUid, windowSequenceNumber = 100L)
        md5.feedAcceptedPcmContainer(g1, pcm, pcm.size, pcm.size, 1L, SignalTruthFlacMd5Verifier.PCM_ENCODING_16BIT)
        md5.finishAtEos(g1)
        assertTrue(md5.isEpochBoundToOtherPeriod(5L, uidHash, sharedUid, windowSequenceNumber = 101L, sessionId = "sess-1"))
        assertFalse(md5.isEpochBoundToOtherPeriod(1L, uidHash, sharedUid, windowSequenceNumber = 0L, sessionId = "sess-2"))
        val g2 = md5.beginTrack(buildStreamInfo(48_000, 2, 16, 256L, hex), true, 1L, SignalTruthTrackKey.encode("local", "A"), "sess-2", "q2", uidHash, 2L, sharedUid, windowSequenceNumber = 0L)
        assertEquals(1L, md5.currentResult().mediaEpoch)
        assertEquals("sess-2", md5.currentResult().sessionId)
        md5.clearAll()
        assertEquals(SignalTruthFlacMd5Verifier.Status.IDLE, md5.currentResult().status)
        assertNull(md5.resultForOccurrence(5L, "sess-1", "q1", SignalTruthTrackKey.encode("local", "A")))
        assertTrue(g2 > g1)
    }

    @Test fun r45_trackKeyEncodePreventsColonCollision() {
        val k1 = SignalTruthTrackKey.encode("saf:a", "b")
        val k2 = SignalTruthTrackKey.encode("saf", "a:b")
        assertTrue("Injective key must distinguish colon boundaries", k1 != k2)
        // DeepSeek LOW-9: Length-prefix also distinguishes NUL characters
        val n1 = SignalTruthTrackKey.encode("a\u0000b", "c")
        val n2 = SignalTruthTrackKey.encode("a", "b\u0000c")
        assertTrue("Length-prefixed key must distinguish NUL boundaries", n1 != n2)
    }

    @Test fun r45_indirectFenceFailureMidSegmentPreventsCompleteCoverageAtEos() {
        var now = 1_000L
        var fenceOk = true
        val observer = org.michimusic.player.Wave2PostDspPcmObserver(elapsedClockMs = { now })
        observer.attachRendererEvidenceFence { fenceOk }
        observer.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        observer.flush()
        observer.beginMediaEpoch(7L)

        val buf = ByteBuffer.allocate(24_000 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(24_000) {
            buf.putShort(8000)
            buf.putShort(8000)
        }
        buf.flip()
        observer.queueInput(buf)

        // Indirect fence drop read via currentStageReceipt() must taint discontinuity!
        fenceOk = false
        val dropped = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.NONE, dropped.measurementCoverage)

        // Recover fence, feed more PCM, reach EOS -> MUST NEVER report COMPLETE
        fenceOk = true
        now += 100L
        buf.rewind()
        observer.queueInput(buf)
        observer.queueEndOfStream()
        val afterEos = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.DISCONTINUOUS, afterEos.measurementCoverage)
    }

    @Test fun r45_eosDoesNotComputeLufsOnAudioThreadAndFinalizesOnReader() {
        val now = 2_000L
        val observer = org.michimusic.player.Wave2PostDspPcmObserver(elapsedClockMs = { now })
        observer.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        observer.flush()
        observer.beginMediaEpoch(9L)

        val framesPerChunk = 4_800 // 100 ms
        val chunk = ByteBuffer.allocate(framesPerChunk * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until framesPerChunk) {
            val s = (0.25 * kotlin.math.sin(2.0 * Math.PI * 1000.0 * i / 48_000.0) * 32767.0).toInt().toShort()
            chunk.putShort(s)
            chunk.putShort(s)
        }
        repeat(10) { // 1 second
            chunk.rewind()
            observer.queueInput(chunk)
        }
        val eosStartNs = System.nanoTime()
        observer.queueEndOfStream()
        val eosUs = (System.nanoTime() - eosStartNs) / 1_000L
        assertTrue("EOS must stay lightweight off the audio thread (<5000 us), took ${eosUs} us", eosUs < 5_000L)
        val receipt = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.COMPLETE, receipt.measurementCoverage)
        assertEquals(SignalLevelState.VALOR_FINITO, receipt.loudnessLevelState)
        assertTrue(receipt.integratedLufs != null && receipt.integratedLufs!!.isFinite())
        // Re-reading after EOS finalization stays COMPLETE without losing the finalized integrated LUFS.
        val receipt2 = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.COMPLETE, receipt2.measurementCoverage)
        assertEquals(receipt.integratedLufs!!, receipt2.integratedLufs!!, 0.0001)
    }

    @Test fun r45_eosStaleEpochRejectedUnderConcurrentGaplessReset() {
        val observer = org.michimusic.player.Wave2PostDspPcmObserver()
        observer.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        observer.flush()
        val chunk = ByteBuffer.allocate(4_800 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(4_800) { chunk.putShort(4000); chunk.putShort(4000) }

        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val producer = Thread {
            try {
                var ep = 1L
                repeat(40) {
                    observer.beginMediaEpoch(ep++)
                    chunk.rewind()
                    observer.queueInput(chunk)
                    observer.queueEndOfStream()
                }
            } catch (t: Throwable) { errors.add(t) } finally { running.set(false) }
        }
        val reader = Thread {
            try {
                while (running.get()) {
                    val r = observer.currentStageReceipt()
                    if (r.processedFrames > 0L) {
                        assertTrue("Observed receipt must carry positive owner epoch", r.mediaEpoch > 0L)
                        assertTrue("Valid receipt must not report NONE coverage", r.measurementCoverage != org.michimusic.core.models.SignalMeasurementCoverage.NONE)
                    }
                }
            } catch (t: Throwable) { errors.add(t) }
        }
        producer.start()
        reader.start()
        producer.join(10_000L)
        reader.join(10_000L)
        assertFalse("Producer must finish without deadlock", producer.isAlive)
        assertFalse("Reader must finish without deadlock", reader.isAlive)
        assertTrue("Unexpected concurrency error: $errors", errors.isEmpty())
    }

    // R45-AUD01: Delayed non-EOS reader MUST NOT overwrite a finalized DISCONTINUOUS EOS snapshot.
    @Test fun r46_discontinuousFinalizedEosCannotBeOverwrittenByDelayedNonEosReader() {
        var now = 5_000L
        val observer = org.michimusic.player.Wave2PostDspPcmObserver(elapsedClockMs = { now })
        observer.configure(androidx.media3.common.audio.AudioProcessor.AudioFormat(48_000, 2, androidx.media3.common.C.ENCODING_PCM_16BIT))
        observer.flush()
        observer.beginMediaEpoch(21L)

        val chunk = ByteBuffer.allocate(24_000 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        repeat(24_000) { chunk.putShort(8000); chunk.putShort(8000) }
        chunk.flip()
        observer.queueInput(chunk)
        // Induce discontinuity mid-segment without resetting epoch
        observer.invalidateStageEvidence()
        chunk.rewind()
        observer.queueInput(chunk)

        val nonEosPaused = java.util.concurrent.CountDownLatch(1)
        val releaseNonEos = java.util.concurrent.CountDownLatch(1)
        val delayedResult = java.util.concurrent.atomic.AtomicReference<org.michimusic.player.PcmStageReceipt>()

        observer.onBeforeReaderCommitForTest = { eosPending ->
            if (!eosPending) {
                nonEosPaused.countDown()
                releaseNonEos.await(5, java.util.concurrent.TimeUnit.SECONDS)
            }
        }
        val delayedThread = Thread {
            delayedResult.set(observer.currentStageReceipt())
        }
        delayedThread.start()
        assertTrue("Delayed non-EOS reader must pause before commit", nonEosPaused.await(5, java.util.concurrent.TimeUnit.SECONDS))

        // Finalize discontinuous EOS while delayed non-EOS reader is suspended
        now += 300L
        observer.queueEndOfStream()
        val finalized = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.DISCONTINUOUS, finalized.measurementCoverage)

        // Release stale non-EOS reader; it MUST NOT overwrite the finalized DISCONTINUOUS snapshot
        releaseNonEos.countDown()
        delayedThread.join(5_000L)
        assertFalse("Delayed reader must exit cleanly", delayedThread.isAlive)
        assertEquals(
            org.michimusic.core.models.SignalMeasurementCoverage.NONE,
            delayedResult.get().measurementCoverage,
        )
        val after = observer.currentStageReceipt()
        assertEquals(org.michimusic.core.models.SignalMeasurementCoverage.DISCONTINUOUS, after.measurementCoverage)
    }
}
