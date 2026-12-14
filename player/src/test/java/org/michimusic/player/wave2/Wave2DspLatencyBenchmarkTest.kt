package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Contract assertions for the Mega Wave DSP latency benchmark.
 *
 * The historical adaptation had a host harness
 * (`scripts/mega_wave_r2712_benchmark`) as its only consumer and no assertion
 * inside the module suite.  These tests pin the same contract: a real
 * measurement over an active processor, and a rejection for every shape that
 * cannot be measured.  They do not certify any performance number.
 */
class Wave2DspLatencyBenchmarkTest {

    private val format = AudioProcessor.AudioFormat(192_000, 2, C.ENCODING_PCM_FLOAT)

    private class FakeProcessor(
        private val active: Boolean = true,
        private val behavior: Int = 0,
    ) : AudioProcessor {
        private var out: ByteBuffer = ByteBuffer.allocate(0)
        private var ended = false
        var sawNonZero = false

        override fun isActive(): Boolean = active

        override fun configure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat

        override fun queueInput(inputBuffer: ByteBuffer) {
            val count = inputBuffer.remaining()
            if (behavior == 1) {
                out = ByteBuffer.allocate(count)
                return
            }
            while (inputBuffer.hasRemaining()) {
                if (inputBuffer.get().toInt() != 0) sawNonZero = true
            }
            out = ByteBuffer.allocate(if (behavior == 2) 0 else count)
        }

        override fun queueEndOfStream() {
            ended = true
        }

        override fun getOutput(): ByteBuffer = out

        override fun isEnded(): Boolean = ended

        override fun flush() = Unit

        override fun reset() = Unit
    }

    private fun measure(
        processor: AudioProcessor,
        target: AudioProcessor.AudioFormat = format,
        frames: Int = 64,
    ) = Wave2DspLatencyBenchmark.measureProcessor("test", processor, target, frames, 1, 2)

    @Test
    fun activeProcessorProducesFiniteBoundedMetrics() {
        val processor = FakeProcessor()
        val result = measure(processor)
        assertTrue("the processor must consume non-zero input", processor.sawNonZero)
        assertTrue("mean latency is finite", result.meanUs.isFinite())
        assertTrue("the budget is positive", result.budgetUs > 0.0)
        assertTrue("the stage name is reported", result.stageName.isNotBlank())
    }

    @Test
    fun bypassedProcessorIsRejected() {
        val failure = runCatching { measure(FakeProcessor(active = false)) }.exceptionOrNull()
        assertTrue("a bypassed processor cannot be benchmarked",
            failure is IllegalArgumentException)
    }

    @Test
    fun partialInputIsRejected() {
        val failure = runCatching { measure(FakeProcessor(behavior = 1)) }.exceptionOrNull()
        assertTrue("uneaten input must fail the measurement",
            failure is IllegalStateException)
    }

    @Test
    fun emptyOutputIsRejected() {
        val failure = runCatching { measure(FakeProcessor(behavior = 2)) }.exceptionOrNull()
        assertTrue("empty output must fail the measurement",
            failure is IllegalStateException)
    }

    @Test
    fun unsupportedEncodingIsRejected() {
        val unknown = AudioProcessor.AudioFormat(192_000, 2, -1)
        val failure = runCatching { measure(FakeProcessor(), unknown) }.exceptionOrNull()
        assertTrue("an unknown PCM encoding must be rejected",
            failure is IllegalStateException)
    }

    @Test
    fun invalidBufferSizeIsRejected() {
        val failure = runCatching { measure(FakeProcessor(), frames = 0) }.exceptionOrNull()
        assertTrue("a zero-frame buffer must be rejected",
            failure is IllegalArgumentException)
    }
}
