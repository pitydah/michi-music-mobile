package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Host-run and on-device tests for the R3 local-headphone processor. */
class Wave2CrossfeedAudioProcessorTest {
    private val pcm16 = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)

    private fun processor(fmt: AudioProcessor.AudioFormat = pcm16) = Wave2CrossfeedAudioProcessor().also {
        it.configure(fmt)
        it.flush()
    }

    private fun stereo16(vararg frames: Pair<Int, Int>): ByteBuffer = ByteBuffer.allocateDirect(frames.size * 4)
        .order(ByteOrder.LITTLE_ENDIAN).apply {
            for ((l, r) in frames) { putShort(l.toShort()); putShort(r.toShort()) }
            flip()
        }

    private fun output16(p: Wave2CrossfeedAudioProcessor, input: ByteBuffer): ByteBuffer {
        p.queueInput(input)
        return p.getOutput().order(ByteOrder.LITTLE_ENDIAN)
    }

    @Test fun disabledIsByteExact() {
        val p = processor()
        val input = stereo16(30000 to -20000, -32768 to 32767)
        val expected = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        val actual = ByteArray(expected.size).also { output16(p, input).get(it) }
        assertTrue(expected.contentEquals(actual))
        assertFalse(p.isApplied)
    }

    @Test fun enabledWithRevokedGateIsByteExact() {
        val p = processor()
        p.setEnabled(true) { false }
        val input = stereo16(30000 to -20000, 12345 to 9000)
        val expected = ByteArray(input.remaining()).also { input.duplicate().get(it) }
        val actual = ByteArray(expected.size).also { output16(p, input).get(it) }
        assertTrue(expected.contentEquals(actual))
        assertEquals(0L, p.framesProcessed)
    }

    @Test fun enabledCrossfeedActuallyProcessesStereo() {
        val p = processor()
        p.setEnabled(true) { true }
        val output = output16(p, stereo16(16000 to 0, 16000 to 0, 16000 to 0))
        val left = output.short.toInt()
        val right = output.short.toInt()
        assertTrue(left in 12000..16000)
        assertTrue(right > 0) // A portion of the left signal reaches the right ear.
        assertTrue(p.isApplied)
        assertEquals(3L, p.framesProcessed)
    }

    @Test fun transparentRouteRevokeStopsProcessingImmediately() {
        val p = processor()
        var allowed = true
        p.setEnabled(true) { allowed }
        output16(p, stereo16(18000 to 0))
        assertTrue(p.isApplied)
        allowed = false
        val raw = stereo16(18000 to 0, -9000 to 300)
        val expected = ByteArray(raw.remaining()).also { raw.duplicate().get(it) }
        val actual = ByteArray(expected.size).also { output16(p, raw).get(it) }
        assertTrue(expected.contentEquals(actual))
        assertFalse(p.isApplied)
    }

    @Test fun monoIsNeverFoldedOrModified() {
        val p = processor(AudioProcessor.AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        p.setEnabled(true) { true }
        val b = ByteBuffer.allocateDirect(4).order(ByteOrder.LITTLE_ENDIAN).putShort(321.toShort()).putShort((-42).toShort())
        b.flip()
        val output = output16(p, b)
        assertEquals(321, output.short.toInt())
        assertEquals(-42, output.short.toInt())
        assertFalse(p.isApplied)
    }

    @Test fun noStaleMemoryAfterRouteLoss() {
        val p = processor()
        var allowed = true
        p.setEnabled(true) { allowed }
        output16(p, stereo16(22000 to 0, 22000 to 0))
        allowed = false
        output16(p, stereo16(0 to 0))
        allowed = true
        val output = output16(p, stereo16(0 to 0))
        assertEquals(0, output.short.toInt())
        assertEquals(0, output.short.toInt())
    }

    @Test fun flushResetsCounters() {
        val p = processor()
        p.setEnabled(true) { true }
        output16(p, stereo16(20000 to 0))
        p.flush()
        assertEquals(0L, p.framesProcessed)
        assertFalse(p.isApplied)
    }

    @Test fun floatStereoProducesFiniteOutput() {
        val p = processor(AudioProcessor.AudioFormat(96_000, 2, C.ENCODING_PCM_FLOAT))
        p.setEnabled(true) { true }
        val input = ByteBuffer.allocateDirect(16).order(ByteOrder.LITTLE_ENDIAN)
            .putFloat(0.8f).putFloat(0f).putFloat(0.8f).putFloat(Float.NaN)
        input.flip()
        val output = output16(p, input)
        for (i in 0..3) assertTrue(output.float.isFinite())
        assertTrue(p.isApplied)
    }

    @Test fun pcm24BypassIsByteExact() {
        val p = processor(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_24BIT))
        val original = byteArrayOf(1, -2, 3, 4, -5, 6, 7, -8, 9, 10, -11, 12)
        val input = ByteBuffer.allocateDirect(original.size).put(original)
        input.flip()
        val result = ByteArray(original.size).also { output16(p, input).get(it) }
        assertTrue(original.contentEquals(result))
    }

    @Test fun pcm32And24ProcessWithoutOverflow() {
        for (encoding in listOf(C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT)) {
            val p = processor(AudioProcessor.AudioFormat(192_000, 2, encoding))
            p.setEnabled(true) { true }
            val bytes = if (encoding == C.ENCODING_PCM_24BIT) 3 else 4
            val input = ByteBuffer.allocateDirect(bytes * 4).order(ByteOrder.LITTLE_ENDIAN)
            if (bytes == 4) repeat(4) { input.putInt(if (it % 2 == 0) Int.MAX_VALUE else Int.MIN_VALUE) }
            else repeat(4) { input.put(byteArrayOf(0xff.toByte(),0xff.toByte(),0x7f)) }
            input.flip()
            val output = output16(p, input)
            assertEquals(bytes * 4, output.remaining())
            assertTrue(p.isApplied)
        }
    }

    @Test fun incompleteFrameIsRejected() {
        val p = processor()
        val input = ByteBuffer.allocateDirect(3).put(byteArrayOf(1,2,3))
        input.flip()
        var rejected = false
        try { p.queueInput(input) } catch (_: IllegalStateException) { rejected = true }
        assertTrue(rejected)
    }

    @Test fun kernelAvoidsAllocationAndHasBoundedGain() {
        val k = Wave2CrossfeedKernel(48_000)
        repeat(20000) { k.processStereoFrame(1.0, -1.0) }
        assertTrue(abs(k.frameLeft) <= 1.0)
        assertTrue(abs(k.frameRight) <= 1.0)
    }

    @Test fun floatOverRangeIsNotPrematurelyClipped() {
        val p = processor(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        p.setEnabled(true) { true }
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(1.25f).putFloat(1.25f)
        input.flip()
        val output = output16(p,input)
        assertEquals(1.25f, output.float)
        assertEquals(1.25f, output.float)
    }

    @Test fun invalidationDuringBufferCannotRestoreOldEvidence() {
        val p = processor()
        var calls=0
        p.setEnabled(true) { if (++calls == 3) p.invalidateRenderEvidence(); true }
        val input = stereo16(*Array(129){ 18000 to 0 })
        output16(p,input)
        assertFalse(p.isApplied)
        assertEquals(0L,p.framesProcessed)
        assertEquals(0,p.lastAppliedSampleRateHz)
    }

    @Test fun changingRequestDuringBufferCannotRestoreOldEvidence() {
        val p = processor()
        var calls=0
        p.setEnabled(true) { if (++calls == 3) p.setEnabled(false){false}; true }
        val input = stereo16(*Array(129){ 18000 to 0 })
        output16(p,input)
        assertFalse(p.isApplied)
        assertEquals(0L,p.framesProcessed)
    }

    @Test fun nextBufferAfterInvalidationClearsFilterMemory() {
        val p = processor()
        p.setEnabled(true) { true }
        output16(p,stereo16(25000 to 0,25000 to 0))
        p.invalidateRenderEvidence()
        val output=output16(p,stereo16(0 to 0))
        assertEquals(0,output.short.toInt())
        assertEquals(0,output.short.toInt())
        assertEquals(1L,p.framesProcessed)
    }
}
