package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/**
 * Optional *local-only* stereo headphone crossfeed on the Media3 PCM chain.
 * The service installs this AFTER RtpPcmAudioTap and local HeadphonePeqAudioProcessor.
 * All authority/route checks are passed explicitly by the playback service.
 *
 * No USB exclusive, Bluetooth codec control, SRC, or bit-perfect claim is implied.
 * No per-frame allocations, coroutines, I/O or locks; evidence publication uses a short lock per buffer.
 */
@OptIn(UnstableApi::class)
class Wave2CrossfeedAudioProcessor : BaseAudioProcessor(), Wave2DoublePcmStage {
    fun interface RouteGate { fun isAllowed(): Boolean }
    private data class Request(val enabled: Boolean, val gate: RouteGate, val amount: Double = 0.15)
    @Volatile private var request = Request(false, RouteGate { false })
    private var kernel = Wave2CrossfeedKernel(48_000)
    private var lastApplied = false
    private val evidenceLock = Any()
    @Volatile private var evidenceEpoch = 0L
    @Volatile private var resetEpoch = 0L
    private var kernelEpoch = -1L
    internal data class BufferMix(val targetAmount: Double, val endAmount: Double, val sampleRateHz: Int)
    // Read only by the enclosing local bus after queueInput on the renderer thread.
    @Volatile internal var lastBufferMix: BufferMix? = null
        private set

    @Volatile var isApplied: Boolean = false
        private set
    @Volatile var framesProcessed: Long = 0L
        private set
    @Volatile var lastAppliedSampleRateHz: Int = 0
        private set

    /** Safe for the main thread. The renderer reads one immutable request per buffer. */
    fun setEnabled(enabled: Boolean, amount: Double = 0.15, gate: RouteGate) {
        require(amount.isFinite() && amount in 0.0..0.30)
        synchronized(evidenceLock) {
            val next = Request(enabled, gate, amount)
            if (request == next) return
            val resetFilter = request.gate !== gate || request.enabled != enabled || amount == 0.0 || request.amount == 0.0
            request = next
            invalidateLocked(resetFilter)
        }
    }

    /** Reset UI-facing evidence at a track/pause ownership boundary without
     * mutating the active audio-thread filter state. A stale buffer cannot publish
     * evidence after this boundary; the next buffer resets the filter.
     */
    fun invalidateRenderEvidence() = synchronized(evidenceLock) { invalidateLocked() }
    fun invalidateOccurrenceEvidence() = synchronized(evidenceLock) { invalidateLocked(resetFilter = false) }

    private fun invalidateLocked(resetFilter: Boolean = true) {
        evidenceEpoch++
        if (resetFilter) resetEpoch++
        isApplied = false
        framesProcessed = 0L
        lastAppliedSampleRateHz = 0
        lastBufferMix = null
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding !in setOf(
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_24BIT,
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT,
            ) || inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate !in 8_000..384_000
        ) {
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        kernel.configure(inputAudioFormat.sampleRate)
        invalidateRenderEvidence()
        lastApplied = false
        return inputAudioFormat
    }

    // Render-thread only: no Media3 pending-format promotion on route revocation.
    var lastBufferProcessed = false
        private set
    fun resetForLocalBusBypass() { onFlush() }

    override fun onFlush() {
        lastBufferProcessed = false
        kernel.reset()
        lastApplied = false
        invalidateRenderEvidence()
    }

    override fun queueInput(inputBuffer: ByteBuffer) = process(inputBuffer, false)
    override fun queueLocalDouble(input: ByteBuffer) {
        check(inputAudioFormat.encoding == C.ENCODING_PCM_32BIT)
        process(input, true)
    }
    private fun process(inputBuffer: ByteBuffer, wide: Boolean) {
        lastBufferProcessed = false
        lastBufferMix = null
        if (!inputBuffer.hasRemaining()) return
        val format = inputAudioFormat
        val encoding = format.encoding
        val bytesPerSample = if (wide) 8 else if (encoding == C.ENCODING_PCM_16BIT) 2
            else if (encoding == C.ENCODING_PCM_24BIT) 3 else 4
        val frameBytes = bytesPerSample * format.channelCount
        check(frameBytes > 0 && inputBuffer.remaining() % frameBytes == 0) {
            "Crossfeed received an incomplete PCM frame"
        }
        val output = replaceOutputBuffer(inputBuffer.remaining()).order(ByteOrder.LITTLE_ENDIAN)
        val epoch = evidenceEpoch
        val resetAtStart = resetEpoch
        val gate = request
        fun current() = resetEpoch == resetAtStart && request === gate && gate.gate.isAllowed() &&
            resetEpoch == resetAtStart && request === gate
        val eligible = gate.enabled && gate.amount > 0.0 && format.channelCount == 2 && current()
        if (!eligible) {
            output.put(inputBuffer) // EXACT bypass: no DSP and no PCM re-quantization.
            output.flip()
            if (lastApplied) kernel.reset() // No stale IIR memory after route/authority loss.
            lastApplied = false
            synchronized(evidenceLock) {
                if (evidenceEpoch == epoch && request === gate) {
                    isApplied = false
                    lastAppliedSampleRateHz = 0
                }
            }
            return
        }
        if (!lastApplied || kernelEpoch != resetAtStart) kernel.reset()
        kernelEpoch = resetAtStart
        kernel.setAmount(gate.amount) // no allocation; per-sample glide in the DSP kernel
        val input = inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        var processed = 0L
        var revoked = false
        while (input.hasRemaining()) {
            // Periodic revocation check, at most 64 frames (~1.5ms at 44.1kHz).
            // Checking the complete route snapshot on EVERY frame would allocate in the DSP callback.
            if ((processed and 63L) == 0L && !current()) {
                output.put(input) // Preserve exact remaining PCM when the route is revoked.
                kernel.reset()
                lastApplied = false
                revoked = true
                break
            }
            val left = if (wide) input.double else readPcm(input, encoding)
            val right = if (wide) input.double else readPcm(input, encoding)
            kernel.processStereoFrame(left, right)
            if (wide) {
                output.putDouble(kernel.frameLeft); output.putDouble(kernel.frameRight)
            } else {
                writePcm(output, encoding, kernel.frameLeft)
                writePcm(output, encoding, kernel.frameRight)
            }
            processed++
        }
        output.flip()
        lastBufferProcessed = processed > 0L
        val allowedAtEnd = !revoked && current()
        synchronized(evidenceLock) {
            val same = evidenceEpoch == epoch && request === gate
            lastApplied = allowedAtEnd && request === gate && resetEpoch == resetAtStart
            if (same) {
                isApplied = lastApplied && processed > 0
                if (isApplied) framesProcessed += processed
                lastAppliedSampleRateHz = if (isApplied) format.sampleRate else 0
                if (isApplied) lastBufferMix = BufferMix(gate.amount, kernel.currentAmount, format.sampleRate)
            }
        }
    }

    private fun readPcm(input: ByteBuffer, encoding: Int): Double = when (encoding) {
        C.ENCODING_PCM_16BIT -> input.short / 32768.0
        C.ENCODING_PCM_24BIT -> {
            val b0 = input.get().toInt() and 0xff
            val b1 = input.get().toInt() and 0xff
            val b2 = input.get().toInt() and 0xff
            (((b0 or (b1 shl 8) or (b2 shl 16)) shl 8) shr 8) / 8_388_608.0
        }
        C.ENCODING_PCM_32BIT -> input.int / 2_147_483_648.0
        else -> input.float.toDouble()
    }

    private fun writePcm(output: ByteBuffer, encoding: Int, value: Double) {
        val finite = if (value.isFinite()) value else 0.0
        // Float PCM can carry over-range to the downstream observer/quantizer.
        if (encoding == C.ENCODING_PCM_FLOAT) {
            output.putFloat(finite.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat())
            return
        }
        val limited = finite.coerceIn(-1.0, 1.0)
        when (encoding) {
            C.ENCODING_PCM_16BIT -> output.putShort((limited * 32768.0).roundToInt().coerceIn(-32768, 32767).toShort())
            C.ENCODING_PCM_24BIT -> {
                val sample = (limited * 8_388_608.0).roundToInt().coerceIn(-8_388_608, 8_388_607)
                output.put(sample.toByte())
                output.put((sample shr 8).toByte())
                output.put((sample shr 16).toByte())
            }
            C.ENCODING_PCM_32BIT -> output.putInt((limited * 2_147_483_648.0).toLong()
                .coerceIn(-2_147_483_648L, 2_147_483_647L).toInt())
            else -> output.putFloat(limited.toFloat())
        }
    }
}
