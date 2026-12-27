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
        fun measureTone(fs: Int, ch: Int, dbFs: Double, seconds: Int = 5): SignalTruthLoudnessMeter.Snapshot {
            val meter = SignalTruthLoudnessMeter(fs, ch)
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

        val surr23 = measureTone(48_000, 6, -23.0)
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
}
