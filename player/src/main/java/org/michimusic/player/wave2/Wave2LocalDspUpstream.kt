package org.michimusic.player.wave2

import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer

/** One render-thread-owned upstream, shared by legacy and single-quantization local paths.
 * The local branch never calls the RTP sender. A gain receipt is provisional until
 * the enclosing bus accepts the complete final buffer. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
interface Wave2LocalDspUpstream {
    fun selectRendererGain(periodId: Any?, sourceKey: Any?) {}
    fun configure(format: AudioProcessor.AudioFormat)
    fun flush()
    fun reset()
    fun endOfInput()
    fun legacy(input: ByteBuffer): ByteBuffer
    fun localFloat(input: ByteBuffer, sampleRate: Int, channels: Int): FloatGain
    fun localDouble(input: ByteBuffer, sampleRate: Int, channels: Int): FloatGain
    fun observeLocalInput(bytes: Int)
    fun invalidate()
    interface FloatGain {
        val changed: Boolean
        fun isCurrent(): Boolean
        fun commit(): Boolean
    }
}

/** Private Float64 scratch contract; never passed to Media3 as a public encoding. */
interface Wave2DoublePcmStage {
    fun queueLocalDouble(input: ByteBuffer)
}
