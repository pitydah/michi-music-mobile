package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Explicit final software quantization; never install in a transparent path. */
@OptIn(UnstableApi::class)
class Wave2FinalPcmQuantizer(private val targetBits: Int, seed: Long,
    private val ditherEnabled: () -> Boolean = { true }) : BaseAudioProcessor() {
    init { require(targetBits == 16 || targetBits == 24) }
    private val quantizer = Wave2TpdfQuantizer(seed)
    private val targetEncoding = if (targetBits == 16) C.ENCODING_PCM_16BIT else C.ENCODING_PCM_24BIT
    private var epoch = 0L
    data class Evidence(val epoch: Long, val targetBits: Int, val frames: Long, val overRangeSamples: Long)
    @Volatile private var receipt: Evidence? = null
    fun currentEvidence(): Evidence? = receipt

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate !in 8_000..384_000 ||
            inputAudioFormat.encoding !in listOf(C.ENCODING_PCM_FLOAT, C.ENCODING_PCM_16BIT,
                C.ENCODING_PCM_24BIT, C.ENCODING_PCM_32BIT)) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        // Already integer: do not perform a second quantization.
        return if (inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) AudioProcessor.AudioFormat.NOT_SET
        else AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, targetEncoding)
    }
    override fun onFlush() {
        receipt = null
        check(epoch != Long.MAX_VALUE)
        epoch++ // preserve PRNG continuity across flush/seek
    }
    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        val previous = receipt
        receipt = null
        check(inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        val channels = inputAudioFormat.channelCount
        val bytes = inputBuffer.remaining()
        check(channels in 1..8 && bytes % (4 * channels) == 0 && bytes <= 16 * 1024 * 1024)
        val view = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val start = view.position()
        var over = 0L
        // Validate entire buffer before advancing the input or PRNG.
        while (view.hasRemaining()) {
            val value = view.float
            check(value.isFinite()) { "non-finite PCM at final quantizer" }
            if (value < -1f || value > 1f) over++
        }
        val frames = Math.addExact(previous?.frames ?: 0L, (bytes / (4 * channels)).toLong())
        val overs = Math.addExact(previous?.overRangeSamples ?: 0L, over)
        view.position(start)
        val output = replaceOutputBuffer(bytes / 4 * (targetBits / 8)).order(ByteOrder.LITTLE_ENDIAN)
        val dither = ditherEnabled()
        while (view.hasRemaining()) {
            val sample = view.float.toDouble()
            val value = if (dither) quantizer.quantize(sample, targetBits)
                else Wave2TpdfQuantizer.roundWithoutDither(sample, targetBits)
            if (targetBits == 16) output.putShort(value.toShort()) else {
                output.put(value.toByte()); output.put((value shr 8).toByte()); output.put((value shr 16).toByte())
            }
        }
        output.flip()
        inputBuffer.position(inputBuffer.limit())
        receipt = Evidence(epoch, targetBits, frames, overs)
    }
    override fun onReset() { receipt = null }
}
