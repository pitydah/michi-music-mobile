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

class Wave2R4CrossfeedStrengthTest {
    @Test fun zeroStrengthIsByteExactEvenWhenEnabled() {
        val p = Wave2CrossfeedAudioProcessor()
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        p.setEnabled(true, 0.0) { true }
        val source = byteArrayOf(0x12, 0x23, 0x34, 0x45, 0x52, 0x63, 0x74, 0x7f)
        p.queueInput(ByteBuffer.allocateDirect(source.size).put(source).apply { flip() })
        val actual = ByteArray(source.size).also { p.getOutput().get(it) }
        assertTrue(source.contentEquals(actual))
        assertFalse(p.isApplied)
    }

    @Test fun changingStrengthMidStreamDoesNotResetFilterMemory() {
        val kernel = Wave2CrossfeedKernel(48_000, 0.15)
        repeat(480) { kernel.processStereoFrame(0.8, 0.0) }
        val first = kernel.frameRight
        kernel.setAmount(0.30)
        kernel.processStereoFrame(0.8, 0.0)
        val next = kernel.frameRight
        assertTrue(next >= first - 0.000001)
        assertTrue(abs(next - first) < 0.001)
        repeat(2400) { kernel.processStereoFrame(0.8, 0.0) }
        assertTrue(kernel.frameRight > next)
    }

    @Test fun configurationBoundsRejectNonFiniteStrength() {
        val kernel = Wave2CrossfeedKernel(48_000)
        var rejected = 0
        for (bad in doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY, -0.1, 0.31)) {
            try { kernel.setAmount(bad) } catch (_: IllegalArgumentException) { rejected++ }
        }
        assertEquals(4, rejected)
    }

    @Test fun bypassAndReenableNeverLeaksOldIirState() {
        val p = Wave2CrossfeedAudioProcessor()
        p.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT))
        p.flush()
        p.setEnabled(true, 0.3) { true }
        fun process(left: Float): Pair<Float, Float> {
            val buf = ByteBuffer.allocateDirect(8).order(ByteOrder.LITTLE_ENDIAN)
                .putFloat(left).putFloat(0f).apply { flip() }
            p.queueInput(buf)
            val out = p.getOutput().order(ByteOrder.LITTLE_ENDIAN)
            return Pair(out.float, out.float)
        }
        process(1f)
        p.setEnabled(false, 0.3) { true }
        process(0f)
        p.setEnabled(true, 0.3) { true }
        val reenable = process(0f)
        assertEquals(0f, reenable.first, 0f)
        assertEquals(0f, reenable.second, 0f)
    }
}
