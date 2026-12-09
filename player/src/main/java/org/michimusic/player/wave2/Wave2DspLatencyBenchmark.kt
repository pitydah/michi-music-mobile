package org.michimusic.player.wave2

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DspStageBenchmarkResult(
    val stageName: String,
    val sampleRate: Int,
    val framesPerBuffer: Int,
    val meanUs: Double,
    val p95Us: Double,
    val p99Us: Double,
    val budgetUs: Double,
    val processingSpeedRatio: Double,
) {
    val meetsRealTimeBudget: Boolean get() = p99Us < (budgetUs * 0.20)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object Wave2DspLatencyBenchmark {
    fun measureProcessor(
        stageName: String,
        processor: AudioProcessor,
        format: AudioProcessor.AudioFormat,
        framesPerBuffer: Int = 1024,
        warmupIterations: Int = 50,
        measuredIterations: Int = 500,
    ): DspStageBenchmarkResult {
        require(format.sampleRate > 0 && format.channelCount > 0)
        require(framesPerBuffer in 1..65536 && format.channelCount in 1..32)
        require(warmupIterations >= 1 && measuredIterations in 1..100000)
        processor.configure(format)
        processor.flush()
        require(processor.isActive) { "Cannot benchmark bypassed processor" }
        val bytesPerSample = when (format.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> error("Unsupported benchmark PCM encoding")
        }
        val input = ByteBuffer.allocateDirect(framesPerBuffer * format.channelCount * bytesPerSample)
            .order(ByteOrder.LITTLE_ENDIAN)
        // Exercise nonzero, independent channel PCM rather than silence/bypass.
        for (i in 0 until framesPerBuffer * format.channelCount) {
            val v = ((i * 31 % 251) - 125) / 250f
            when (format.encoding) {
                C.ENCODING_PCM_FLOAT -> input.putFloat(v)
                C.ENCODING_PCM_16BIT -> input.putShort((v * 32768).toInt().toShort())
                C.ENCODING_PCM_24BIT -> {
                    val q = (v * 8388608).toInt()
                    repeat(3) { input.put((q shr (8 * it)).toByte()) }
                }
                C.ENCODING_PCM_32BIT -> input.putInt((v * 2147483648.0).toInt())
            }
        }
        val timingsNs = LongArray(measuredIterations)
        // This benchmark is for synchronous same-frame-count DSP, not SRC or a decoder.
        fun process(): Int {
            processor.queueInput(input)
            val output = processor.output
            check(!input.hasRemaining()) { "Partial input consumption" }
            val outputBytes = output.remaining()
            check(outputBytes == input.capacity()) { "Unexpected DSP output size" }
            output.position(output.limit())
            return outputBytes
        }
        repeat(warmupIterations) { input.clear(); process() }
        for (i in 0 until measuredIterations) {
            input.clear()
            val t0 = System.nanoTime()
            process()
            timingsNs[i] = System.nanoTime() - t0
        }
        timingsNs.sort()
        val meanUs = timingsNs.average() / 1_000.0
        val p95Us = timingsNs[((measuredIterations * 95 + 99) / 100 - 1)] / 1_000.0
        val p99Us = timingsNs[((measuredIterations * 99 + 99) / 100 - 1)] / 1_000.0
        val budgetUs = (framesPerBuffer * 1_000_000.0) / format.sampleRate.toDouble()
        return DspStageBenchmarkResult(stageName, format.sampleRate, framesPerBuffer, meanUs, p95Us, p99Us, budgetUs,
            if (meanUs > 0.0) budgetUs / meanUs else Double.POSITIVE_INFINITY)
    }
}
