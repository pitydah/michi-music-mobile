package org.michimusic.player.wave2

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import org.michimusic.core.models.AudioProcessingMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Optional final quantizer. Caller must own the sole float->integer conversion,
 * rebuild on generation changes and stop safely on revocation. Not installed by default.
 * A receipt describes this processor only, never physical output. */
@OptIn(UnstableApi::class)
class Wave2TpdfAudioProcessor(private val currentLease: () -> Lease?, seed: Long) : BaseAudioProcessor() {
    data class Lease(val generation: Long, val targetEncoding: Int,
        val optIn: Boolean, val upstreamModified: Boolean, val mode: AudioProcessingMode,
        val exclusive: Boolean, val localAuthority: Boolean, val soleQuantizer: Boolean)
    data class Receipt(val generation: Long, val targetBits: Int, val frames: Long)
    private val quantizer = Wave2TpdfQuantizer(seed)
    private var pending: Lease? = null
    @Volatile private var active: Lease? = null
    @Volatile private var receipt: Receipt? = null
    fun currentReceipt(): Receipt? = receipt?.takeIf { currentLease() == active && active != null }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val lease = currentLease()
        pending = null
        if (lease == null || lease.generation < 0 || !lease.localAuthority || !lease.soleQuantizer)
            return AudioProcessor.AudioFormat.NOT_SET
        val decision = Wave2SrcAndTpdfPolicy.evaluateTpdf(lease.optIn, inputAudioFormat.encoding,
            lease.targetEncoding, lease.upstreamModified, lease.mode, lease.exclusive)
        if (!decision.active) return AudioProcessor.AudioFormat.NOT_SET
        if (inputAudioFormat.channelCount !in 1..8 || inputAudioFormat.sampleRate !in 8000..384000)
            throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        pending = lease
        return AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, lease.targetEncoding)
    }
    override fun onFlush() { receipt = null; active = pending }
    override fun onReset() { receipt = null; active = null; pending = null }
    override fun queueInput(inputBuffer: ByteBuffer) {
        val lease = active ?: error("TPDF inactive; sink must bypass")
        if (currentLease() != lease) { receipt = null; error("TPDF authorization revoked; rebuild sink") }
        val channels = inputAudioFormat.channelCount
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        check(channels in 1..8 && bytes % (4 * channels) == 0 && bytes <= 1024 * 1024) { "Invalid PCM frame/buffer" }
        val view = inputBuffer.slice().order(ByteOrder.nativeOrder())
        while (view.hasRemaining()) check(view.float.isFinite()) { "Non-finite TPDF input" }
        view.rewind()
        val bits = if (lease.targetEncoding == C.ENCODING_PCM_24BIT) 24 else 16
        val out = replaceOutputBuffer(bytes / 4 * (bits / 8)).order(ByteOrder.nativeOrder())
        while (view.hasRemaining()) {
            val q = quantizer.quantize(view.float.toDouble(), bits)
            if (bits == 16) out.putShort(q.toShort()) else {
                out.put(q.toByte()); out.put((q shr 8).toByte()); out.put((q shr 16).toByte())
            }
        }
        if (currentLease() != lease) { receipt = null; out.clear(); out.limit(0); error("TPDF authorization revoked during buffer") }
        out.flip()
        inputBuffer.position(inputBuffer.limit())
        val previous = receipt?.frames ?: 0L
        val frames = (bytes / (4 * channels)).toLong()
        receipt = Receipt(lease.generation, bits, previous.coerceAtMost(Long.MAX_VALUE - frames) + frames)
    }
}
