package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.core.models.PcmFormat
import java.nio.ByteBuffer

/** PCM format seen by the tap after flush and a buffer; never proof of AudioTrack or DAC. */
data class PcmFormatReceipt(val mediaEpoch: Long, val format: PcmFormat?, val sequence: Long = 0L)

/**
 * Audio-only PCM tap between decoder and AudioTrack. Never let a downstream
 * network sender exception unwind into Media3's real-time audio renderer.
 * On send failure pause the sender; keep a requested local mute (fail-closed)
 * to avoid unexpectedly transferring remote audio to the handset speaker.
 * The sender must explicitly start again to recover.
 */
@OptIn(UnstableApi::class)
class RtpPcmAudioTap(
    private val nanoClock: () -> Long = System::nanoTime,
) : BaseAudioProcessor() {

    @Volatile var pcmChunkListener: ((ByteArray) -> Unit)? = null
    @Volatile var isEnabled: Boolean = false
    @Volatile var isPaused: Boolean = false
    @Volatile var isRenegotiating: Boolean = false
    @Volatile var muteLocalOutput: Boolean = false

    @Volatile var activeSessionToken: String? = null
        private set

    @Volatile var hasDeliveryFault: Boolean = false
        private set

    private val senderLock = Any()
    private var senderGeneration = 0L

    fun startSender(listener: (ByteArray) -> Unit) {
        startSender(listener, null)
    }

    /** Start a distinct remote sender. Late exceptions from the preceding
     * callback must never suspend the replacement stream. */
    fun startSender(listener: (ByteArray) -> Unit, sessionToken: String?) {
        synchronized(senderLock) {
            senderGeneration++
            activeSessionToken = sessionToken
            pcmChunkListener = listener
            hasDeliveryFault = false
            isPaused = false
            isEnabled = true
            muteLocalOutput = true
        }
    }

    /**
     * Called by the isolated network worker on a failed send or queue overflow.
     * Listener identity protects a replacement sender from a late worker error.
     */
    fun reportSenderFailureIfCurrent(expectedListener: (ByteArray) -> Unit) {
        synchronized(senderLock) {
            if (isEnabled && pcmChunkListener === expectedListener) {
                hasDeliveryFault = true
                isPaused = true
            }
        }
    }

    /** Drop pre-transition network buffers whenever Media3 changes PCM format. */
    @Volatile var onFormatDiscontinuity: (() -> Unit)? = null

    /** Detach the sender and invalidate callbacks already executing on the
     * audio thread. This is an explicit user/transport stop, not a fallback. */
    fun stopSender() {
        synchronized(senderLock) {
            senderGeneration++
            activeSessionToken = null
            isEnabled = false
            isPaused = false
            isRenegotiating = false
            muteLocalOutput = false
            pcmChunkListener = null
        }
    }

    private val _currentFormat = MutableStateFlow<PcmFormat?>(null)
    val currentFormat: StateFlow<PcmFormat?> = _currentFormat.asStateFlow()
    val activeFormat: PcmFormat? get() = _currentFormat.value

    @Volatile private var mediaEpoch = 0L
    @Volatile private var renderPreparedEpoch = -1L
    private val _formatReceipts = MutableStateFlow(PcmFormatReceipt(0L, null))
    val formatReceipts: StateFlow<PcmFormatReceipt> = _formatReceipts.asStateFlow()
    // Every publication has a monotonically increasing receipt sequence. Even if
    // a StateFlow collector is delayed, older flush/null events cannot erase a
    // newer post-buffer observation for the same track epoch.
    private val receiptLock = Any()
    private var receiptSequence: Long = 0L
    @Volatile private var lastPositivePcmReceiptNs: Long = 0L
    private fun publishReceipt(epoch: Long, format: PcmFormat?) {
        synchronized(receiptLock) {
            if (epoch != mediaEpoch) return
            receiptSequence++
            if (format != null) lastPositivePcmReceiptNs = nanoClock()
            else lastPositivePcmReceiptNs = 0L
            _formatReceipts.value = PcmFormatReceipt(epoch, format, receiptSequence)
        }
    }

    /** Called on each Media3 item transition. A reused format is not new PCM evidence.
     * Do not reset currentFormat here: the network sender may still need its format. */
    fun beginMediaEpoch(epoch: Long) {
        // A new song is not proof that the renderer has accepted its PCM.
        renderPreparedEpoch = -1L
        mediaEpoch = epoch
        publishReceipt(epoch, null)
    }

    /** Explicit recovery for a newly established sender connection. */
    fun resetDeliveryFault() {
        hasDeliveryFault = false
    }

    /**
     * Explicitly completes a format renegotiation window once the sender has
     * established or confirmed downstream receiver compatibility matching the active format.
     * Mismatched format, absent active format, or stale session token is strictly rejected.
     * Returns true if renegotiation succeeded and unblocked, false otherwise.
     */
    fun completeRenegotiation(format: PcmFormat, sessionToken: String? = null): Boolean {
        synchronized(senderLock) {
            val current = _currentFormat.value ?: return false
            if (current != format) {
                return false
            }
            val activeToken = activeSessionToken
            if (activeToken != null && sessionToken != null && activeToken != sessionToken) {
                return false
            }
            if (activeToken != null && sessionToken == null) {
                return false
            }
            isRenegotiating = false
            return true
        }
    }

    public override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val (depth, codec) = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 16 to "pcm_s16le"
            C.ENCODING_PCM_24BIT -> 24 to "pcm_s24le"
            C.ENCODING_PCM_32BIT -> 32 to "pcm_s32le"
            C.ENCODING_PCM_FLOAT -> 32 to "pcm_f32le"
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        val newFormat = PcmFormat(
            sampleRate = inputAudioFormat.sampleRate,
            channels = inputAudioFormat.channelCount,
            bitDepth = depth,
            codec = codec,
        )
        val old = _currentFormat.value
        if ((old == null && isEnabled) || (old != null && old != newFormat)) {
            // Must be explicitly renegotiated by sender: never transmit new PCM
            // with the previous network framing configuration.
            isRenegotiating = true
            try { onFormatDiscontinuity?.invoke() } catch (_: Exception) { /* keep renderer safe */ }
        }
        renderPreparedEpoch = -1L // pending configuration, not active PCM evidence
        _currentFormat.value = newFormat
        publishReceipt(mediaEpoch, null)
        return inputAudioFormat
    }

    public override fun onFlush() {
        // Media3 made the pending format active: wait for a real PCM buffer.
        val epoch = mediaEpoch
        renderPreparedEpoch = epoch
        if (mediaEpoch == epoch) {
            publishReceipt(epoch, null)
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val captured = synchronized(senderLock) {
            val listener = pcmChunkListener
            if (isEnabled && !isPaused && !isRenegotiating && !hasDeliveryFault && listener != null) {
                senderGeneration to listener
            } else null
        }
        if (captured != null) {
            val data = ByteArray(remaining)
            val origin = inputBuffer.position()
            inputBuffer.get(data)
            inputBuffer.position(origin)
            try {
                captured.second.invoke(data)
            } catch (_: Exception) {
                synchronized(senderLock) {
                    if (senderGeneration == captured.first) {
                        // Network faults cannot unwind into Media3. The mute
                        // policy remains intact until explicit sender recovery.
                        hasDeliveryFault = true
                        isPaused = true
                    }
                }
            }
        }
        val output = replaceOutputBuffer(remaining)
        if (muteLocalOutput && isEnabled) {
            // Preserve the user's remote-only destination if sender failed:
            // no audible fallback on the handset without explicit user action.
            repeat(remaining) { output.put(0.toByte()) }
            inputBuffer.position(inputBuffer.limit())
        } else {
            output.put(inputBuffer)
        }
        output.flip()
        observeLocalPcmWithoutDelivery(remaining)
    }

    /** Actual decoder input observed by the local unified bus. Never dispatches
     * sender callbacks or changes local mute. The bus fences remote activation. */
    internal fun observeLocalPcmWithoutDelivery(bytes: Int) {
        if (bytes <= 0) return
        // A configured format is not evidence. Publish once per post-flush
        // positive-size buffer. No per-buffer allocation after first receipt.
        val epoch = mediaEpoch
        val active = _currentFormat.value
        if (active != null && renderPreparedEpoch == epoch && mediaEpoch == epoch) {
            val prior = _formatReceipts.value
            if (prior.mediaEpoch != epoch || prior.format != active ||
                lastPositivePcmReceiptNs == 0L ||
                nanoClock() - lastPositivePcmReceiptNs >= 2_000_000_000L) {
                // Renewal is backed by fresh positive-size PCM input, not a timer or saved setting.
                publishReceipt(epoch, active)
            }
        }
    }

    public override fun onReset() {
        super.onReset()
        // Reset while streaming must force a new format handshake.
        isRenegotiating = isEnabled
        try { onFormatDiscontinuity?.invoke() } catch (_: Exception) { /* keep renderer safe */ }
        renderPreparedEpoch = -1L
        _currentFormat.value = null
        publishReceipt(mediaEpoch, null)
    }

    fun setFormatForTesting(format: PcmFormat?) {
        _currentFormat.value = format
        publishReceipt(mediaEpoch, format)
    }
}
