package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Media3 adapter for the optional sinc SRC. R27.31 consumes this stage inside
 * the local DSP bus only after explicit negotiated rate selection.
 * Accepts signed 16/24/32-bit integer and PCM_FLOAT as an explicit SRC input.
 * When enabled, its output is PCM_FLOAT at the chosen sample rate (a declared
 * format conversion, never bit-perfect). The local bus owns the negotiated
 * output format and publishes its final PCM receipt.
 */
@OptIn(UnstableApi::class)
class Wave2OptionalPcmSrcAudioProcessor(private val requestedOutputRateHz: Int,
    private val preserveInt32: Boolean = false) : BaseAudioProcessor() {
    init { require(requestedOutputRateHz in 8_000..192_000) }
    private var converter: Wave2SincPcmResampler? = null
    /** Snapshot only; the converter must NOT receive EOS or flush during a
     * qualified timing-only content handoff. The enclosing bus owns that decision. */
    internal fun continuityWindow(): Pair<Long, Long>? = converter?.takeUnless { it.isFinished }?.let {
        if (it.inputFrames == 0L) null else it.deferredOutputFrames() to it.oldHistoryOutputFrames()
    }
    private var inputScratch = FloatArray(0)
    private var outputScratch = FloatArray(0)
    private var doubleInput = DoubleArray(0)
    private var doubleOutput = DoubleArray(0)
    /** Last completed PCM32 buffer only; consumed by the enclosing bus on the audio thread. */
    var lastOutputSaturatedSamples: Long = 0L
        private set
    private val maxScratchSamples = 4 * 1024 * 1024 // 16 MiB per float array

    private fun ensureCapacity(previous: FloatArray, count: Int): FloatArray {
        require(count in 0..maxScratchSamples) { "SRC scratch budget exceeded" }
        if (count <= previous.size) return previous
        var capacity = maxOf(previous.size, 256)
        while (capacity < count) capacity = (capacity * 2).coerceAtMost(maxScratchSamples)
        return FloatArray(capacity)
    }

    private fun ensureDoubleCapacity(previous: DoubleArray, count: Int): DoubleArray {
        val maxSamples = maxScratchSamples / 2 // same byte budget as Float32
        require(count in 0..maxSamples) { "SRC PCM32 scratch budget exceeded" }
        if (count <= previous.size) return previous
        var capacity = maxOf(previous.size, 256)
        while (capacity < count) capacity = (capacity * 2).coerceAtMost(maxSamples)
        return DoubleArray(capacity)
    }
    private fun preserves32(encoding: Int) = preserveInt32 && encoding == C.ENCODING_PCM_32BIT

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount !in 1..8 ||
            inputAudioFormat.sampleRate !in 8_000..192_000 ||
            inputAudioFormat.encoding !in listOf(C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT,
                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        // Disabled output: the AudioSink does not route buffers through this
        // processor and no conversion is reported when rates are identical.
        return if (inputAudioFormat.sampleRate == requestedOutputRateHz)
            AudioProcessor.AudioFormat.NOT_SET
        else AudioProcessor.AudioFormat(
            requestedOutputRateHz, inputAudioFormat.channelCount,
            if (preserves32(inputAudioFormat.encoding)) C.ENCODING_PCM_32BIT else C.ENCODING_PCM_FLOAT)
    }

    override fun onFlush() {
        lastOutputSaturatedSamples = 0L
        val source = inputAudioFormat
        val previous = converter
        converter = if (source.sampleRate <= 0 || source.channelCount <= 0 || source.sampleRate == requestedOutputRateHz) null
            else if (previous != null && previous.inputRateHz == source.sampleRate && previous.channels == source.channelCount) {
                previous.reset(); previous // reuse 128-tap coefficient bank on same-format seek
            } else Wave2SincPcmResampler(source.sampleRate, requestedOutputRateHz, source.channelCount)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        lastOutputSaturatedSamples = 0L
        val src = converter ?: return
        val encoding = inputAudioFormat.encoding
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> throw IllegalStateException("unsupported PCM input")
        }
        val bytesPerFrame = src.channels * bytesPerSample
        val bytes = inputBuffer.remaining()
        check(bytes % bytesPerFrame == 0) { "partial source PCM frame" }
        // Media3 normal buffers are bounded; reject pathological allocations
        // before reading, without moving the caller's ByteBuffer position.
        check(bytes <= 16 * 1024 * 1024) { "unbounded decoded PCM buffer" }
        val sampleCount = bytes / bytesPerSample
        val outputCount = src.requiredOutputSamples(sampleCount)
        if (preserves32(encoding)) {
            doubleInput = ensureDoubleCapacity(doubleInput, sampleCount)
            doubleOutput = ensureDoubleCapacity(doubleOutput, outputCount)
            val view = inputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until sampleCount) doubleInput[i] = view.int.toDouble() / 2_147_483_648.0
            writeInt32(src.processDoubleInto(doubleInput, sampleCount, doubleOutput))
            inputBuffer.position(inputBuffer.limit())
            return
        }
        inputScratch = ensureCapacity(inputScratch, sampleCount)
        outputScratch = ensureCapacity(outputScratch, outputCount)
        val view = inputBuffer.slice().order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) inputScratch[i] = when (encoding) {
            C.ENCODING_PCM_FLOAT -> view.float
            C.ENCODING_PCM_16BIT -> view.short.toInt() / 32768f
            C.ENCODING_PCM_24BIT -> {
                val b0 = view.get().toInt() and 0xff
                val b1 = view.get().toInt() and 0xff
                val b2 = view.get().toInt() // signed high byte for 24-bit sign extension
                ((b2 shl 16) or (b1 shl 8) or b0) / 8_388_608f
            }
            C.ENCODING_PCM_32BIT -> (view.int.toDouble() / 2_147_483_648.0).toFloat()
            else -> error("unsupported encoding")
        }
        val count = src.processInto(inputScratch, sampleCount, outputScratch)
        writeOutput(count)
        inputBuffer.position(inputBuffer.limit())
    }

    /** Double scratch from the local PCM32 bus. The negotiated output remains PCM32. */
    internal fun queueLocalDouble(input: ByteBuffer) {
        check(preserves32(inputAudioFormat.encoding))
        val src = checkNotNull(converter)
        val bytes = input.remaining()
        check(bytes % (8 * src.channels) == 0 && bytes <= 16 * 1024 * 1024)
        val samples = bytes / 8
        lastOutputSaturatedSamples = 0L
        doubleInput = ensureDoubleCapacity(doubleInput, samples)
        doubleOutput = ensureDoubleCapacity(doubleOutput, src.requiredOutputSamples(samples))
        val view = input.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val value = view.double
            check(value.isFinite()) { "non-finite Double PCM at SRC input" }
            doubleInput[i] = value
        }
        writeInt32(src.processDoubleInto(doubleInput, samples, doubleOutput))
        input.position(input.limit())
    }

    override fun onQueueEndOfStream() {
        lastOutputSaturatedSamples = 0L
        val src = converter ?: return
        if (preserves32(inputAudioFormat.encoding)) {
            doubleOutput = ensureDoubleCapacity(doubleOutput, src.requiredOutputSamples(0, true))
            writeInt32(src.processDoubleInto(doubleInput, 0, doubleOutput, true))
            return
        }
        outputScratch = ensureCapacity(outputScratch, src.requiredOutputSamples(0, true))
        writeOutput(src.processInto(inputScratch, 0, outputScratch, true))
    }

    private fun writeOutput(count: Int) {
        if (count == 0) return
        for (i in 0 until count) check(outputScratch[i].isFinite()) { "non-finite Float32 at SRC output" }
        val out = replaceOutputBuffer(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until count) out.putFloat(outputScratch[i])
        out.flip()
    }

    private fun writeInt32(count: Int) {
        if (count == 0) return
        for (i in 0 until count) check(doubleOutput[i].isFinite()) { "non-finite PCM32 at SRC output" }
        val out = replaceOutputBuffer(count * 4).order(ByteOrder.LITTLE_ENDIAN)
        var saturated = 0L
        for (i in 0 until count) {
            val sample = doubleOutput[i]
            // PCM32 output rounded once, without fake 32-bit TPDF from Float32.
            val rounded = Math.round(sample * 2_147_483_648.0)
            val clamped = rounded.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
            if (rounded != clamped) saturated++
            out.putInt(clamped.toInt())
        }
        out.flip()
        lastOutputSaturatedSamples = saturated
    }
    override fun onReset() {
        converter = null
        lastOutputSaturatedSamples = 0L
        inputScratch = FloatArray(0); outputScratch = FloatArray(0)
        doubleInput = DoubleArray(0); doubleOutput = DoubleArray(0)
    }
}
