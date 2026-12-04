package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import org.michimusic.player.wave2.Wave2LocalDspUpstream
import java.nio.ByteBuffer

/** Existing service-owned gain and tap; no additional preferences or sender. */
@OptIn(UnstableApi::class)
internal class Wave2PlaybackDspUpstream(
    private val gain: ReplayGainAudioProcessor,
    private val tap: RtpPcmAudioTap,
    private val periodGain: (Any?, Any?) -> ReplayGainAudioProcessor.PeriodGain? = { _, _ -> null },
) : Wave2LocalDspUpstream {
    private var periodId: Any? = null
    private var sourceKey: Any? = null
    override fun selectRendererGain(periodId: Any?, sourceKey: Any?) {
        this.periodId = periodId; this.sourceKey = sourceKey
    }
    private fun selectGain(): ReplayGainAudioProcessor.PeriodGain? =
        if (tap.isEnabled) null else periodGain(periodId, sourceKey)
    override fun configure(format: AudioProcessor.AudioFormat) {
        check(gain.configure(format) == format && tap.configure(format) == format)
    }
    override fun flush() { gain.flush(); tap.flush() }
    override fun reset() { periodId = null; sourceKey = null; gain.reset(); tap.reset() }
    override fun endOfInput() { gain.queueEndOfStream(); tap.queueEndOfStream() }
    override fun legacy(input: ByteBuffer): ByteBuffer {
        val bytes = input.remaining()
        val selected = selectGain()
        gain.queuePeriodInput(input, selected)
        if (selected?.isCurrent?.invoke() == false) throw IllegalStateException("PCM gain source revoked")
        val adjusted = gain.getOutput()
        check(!input.hasRemaining() && adjusted.remaining() == bytes)
        tap.queueInput(adjusted)
        val output = tap.getOutput()
        check(!adjusted.hasRemaining() && output.remaining() == bytes)
        return output
    }
    override fun localFloat(input: ByteBuffer, sampleRate: Int, channels: Int) =
        gain.renderLocalFloat(input, sampleRate, channels, periodGain = selectGain())
    override fun localDouble(input: ByteBuffer, sampleRate: Int, channels: Int) =
        gain.renderLocalFloat(input, sampleRate, channels, wide = true, periodGain = selectGain())
    override fun observeLocalInput(bytes: Int) { tap.observeLocalPcmWithoutDelivery(bytes) }
    override fun invalidate() { gain.invalidateRenderEvidence() }
}
