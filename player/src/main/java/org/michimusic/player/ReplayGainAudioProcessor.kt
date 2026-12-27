package org.michimusic.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.pow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.core.models.Track

@OptIn(UnstableApi::class)
class ReplayGainAudioProcessor internal constructor(
    nowNanos: () -> Long,
) : BaseAudioProcessor() {

    constructor() : this(android.os.SystemClock::elapsedRealtimeNanos)

    /** Render-thread ramp; shared by 16/24/32-bit and floating PCM. */
    private val liveRamp = ReplayGainGainRamp()
    private val pcmReceipt = ReplayGainRenderEvidence(nowNanos)
    private var modeWriteEpoch = 0L
    private var processingPolicyRevision = 0L
    private val graphFence = org.michimusic.player.wave2.Wave2StageOwnerFence()
    internal fun attachGraphOwnerProvider(provider: (() -> org.michimusic.player.wave2.Wave2StageOwnerFence.Owner?)?) = graphFence.attach(provider)

    @Volatile
    private var volume = 1f

    // Never attribute DSP preamp gain to ReplayGain in Signal Truth.
    @Volatile
    private var replayGainVolume = 1f

    @Volatile
    private var dspPreampDb = 0f

    @Volatile
    private var effectiveDspPreampDb = 0f

    // A pre-PEQ amplifier cannot safely promise boost without verified source peak.
    // This explicit unity ceiling is enabled by the playback service, not by UI state.
    @Volatile private var protectUpstreamUnity = false
    @Volatile var safetyReductionDb: Float = 0f
        private set
    /** Saturation upstream of RTP and local PEQ, not a physical DAC measurement. */
    @Volatile var pcmClipSamples: Long = 0L
        private set
    // Render-thread local until the complete buffer is accepted by its revision.
    private var bufferClipSamples = 0L

    @Volatile
    var isBypassed: Boolean = false
        @Synchronized set(value) {
            if (field == value) return
            field = value
            modeWriteEpoch++
            processingPolicyRevision++
            applyGain(currentSong)
        }

    @Volatile private var mode: ReplayGainMode = ReplayGainMode.OFF
    @Volatile private var preAmp: ReplayGainPreAmp = ReplayGainPreAmp()
    private val effectiveModeState = MutableStateFlow(ReplayGainMode.OFF)
    /** Effective processor configuration, never the saved preference. */
    val modeState: StateFlow<ReplayGainMode> = effectiveModeState.asStateFlow()
    private var currentSong: Track? = null
    private var isInAlbumContext = false
    // Null means OFF, bypass or no identified song; true/false distinguishes the selected tag branch.
    private var selectedTag: Boolean? = null

    val currentMode: ReplayGainMode get() = mode
    val currentPreAmp: ReplayGainPreAmp get() = preAmp
    val currentVolume: Float get() = if (isBypassed) 1f else volume
    val currentReplayGainVolume: Float get() = if (isBypassed) 1f else replayGainVolume
    val currentDspPreampDb: Float get() = if (isBypassed) 0f else effectiveDspPreampDb
    val isGainActive: Boolean get() = !isBypassed && mode != ReplayGainMode.OFF && replayGainVolume != 1f
    internal fun currentRenderReceipt(): ReplayGainRenderEvidence.Receipt? = pcmReceipt.snapshot()
    internal fun currentRenderObservedElapsedMs(): Long =
        if (pcmReceipt.snapshot() != null) pcmReceipt.latestObservedElapsedMs() else 0L
    internal fun currentRenderProcessedFrames(): Long =
        if (pcmReceipt.snapshot() != null) pcmReceipt.latestProcessedFrames() else 0L
    @Synchronized internal fun invalidateRenderEvidence() {
        processingPolicyRevision++
        modeWriteEpoch++
        invalidateGainEvidence()
    }

    @Synchronized internal fun invalidateOccurrenceEvidence() { modeWriteEpoch++; invalidateGainEvidence() }

    private fun invalidateGainEvidence() {
        graphFence.invalidate()
        pcmReceipt.invalidate()
        pcmClipSamples = 0L
    }

    data class CausalReadback(val revision: Long, val frames: Long,
        val rampFramesRemaining: Int, val renderedGain: Float, val bypassed: Boolean,
        val mode: ReplayGainMode, val selectedTag: Boolean?)

    /** Fresh software PCM only; caller must fence owner, occurrence and route. */
    @Synchronized fun currentCausalReadback(expectedRevision: Long): CausalReadback? {
        val receipt = pcmReceipt.freshSnapshot(expectedRevision) ?: return null
        return CausalReadback(receipt.revision, receipt.processedFrames,
            receipt.rampFramesRemaining, receipt.lastFrameGain, isBypassed, mode, selectedTag)
    }

    /** Passive graph readback is tied to the producer's actual owner/route token. */
    @Synchronized fun currentGraphReadback(expected: org.michimusic.player.wave2.Wave2StageOwnerFence.Owner): CausalReadback? {
        val revision = pcmReceipt.captureRevision()
        val proof = graphFence.current(expected, revision) ?: return null
        return CausalReadback(revision, proof.frames, proof.rampFramesRemaining, proof.renderedGain,
            isBypassed, mode, selectedTag)
    }

    /** Explicit mode write must wait for NEW PCM even if AUTO and DSP share a target. */
    @Synchronized internal fun beginModeReadback(): Long {
        invalidateRenderEvidence()
        return modeWriteEpoch
    }

    @Synchronized internal fun currentModePcmReadback(epoch: Long): CausalReadback? {
        if (epoch != modeWriteEpoch) return null
        // Gain changes caused by this mode can occur asynchronously; require a
        // fresh receipt of the newest gain revision, not an older queued buffer.
        return currentCausalReadback(pcmReceipt.captureRevision())?.copy(revision = epoch)
    }

    /** Set by the service from the DSP state, never directly from a Composable. */
    @Synchronized fun setUpstreamUnityProtection(enabled: Boolean) {
        if (protectUpstreamUnity == enabled) return
        processingPolicyRevision++
        protectUpstreamUnity = enabled
        applyGain(currentSong)
    }

    @Synchronized fun setDspPreampDb(db: Float) {
        val next = if (db.isFinite()) db.coerceIn(-12f, 12f) else 0f
        if (dspPreampDb == next) return
        processingPolicyRevision++
        dspPreampDb = next
        applyGain(currentSong)
    }

    fun configure(
        mode: ReplayGainMode,
        preAmp: ReplayGainPreAmp,
        inAlbumContext: Boolean = false,
    ) { configureWithReceiptRevision(mode, preAmp, inAlbumContext) }

    @Synchronized fun configureWithReceiptRevision(
        mode: ReplayGainMode, preAmp: ReplayGainPreAmp, inAlbumContext: Boolean = false,
    ): Long {
        processingPolicyRevision++
        this.mode = mode
        this.preAmp = preAmp
        this.isInAlbumContext = inAlbumContext
        effectiveModeState.value = mode
        applyGain(currentSong)
        return pcmReceipt.captureRevision()
    }

    @Synchronized fun onSongChanged(song: Track?) {
        modeWriteEpoch++
        pcmClipSamples = 0L
        currentSong = song
        applyGain(song)
    }

    private fun applyGain(song: Track?) {
        // Configuration and render-target capture share the same monitor.
        invalidateGainEvidence()
        if (song == null || isBypassed) {
            selectedTag = null
            replayGainVolume = 1f
            effectiveDspPreampDb = 0f
            safetyReductionDb = 0f
            volume = 1f
            return
        }

        val trackGain = song.replayGainTrack
        val albumGain = song.replayGainAlbum

        val resolved = when (mode) {
            ReplayGainMode.OFF -> null
            ReplayGainMode.TRACK -> trackGain.takeIf { it.isFinite() } ?: albumGain.takeIf { it.isFinite() }
            ReplayGainMode.ALBUM -> albumGain.takeIf { it.isFinite() } ?: trackGain.takeIf { it.isFinite() }
            ReplayGainMode.DYNAMIC -> {
                if (isInAlbumContext) {
                    albumGain.takeIf { it.isFinite() } ?: trackGain.takeIf { it.isFinite() }
                } else {
                    trackGain.takeIf { it.isFinite() } ?: albumGain.takeIf { it.isFinite() }
                }
            }
        }

        selectedTag = if (mode == ReplayGainMode.OFF) null else resolved != null
        val replayGainDb = when {
            mode == ReplayGainMode.OFF -> 0f
            resolved != null -> resolved + preAmp.with
            else -> preAmp.without
        }
        val rgCalculated = 10f.pow(replayGainDb / 20f)
        replayGainVolume = if (rgCalculated.isFinite() && rgCalculated >= 0f) rgCalculated else 1f
        effectiveDspPreampDb = dspPreampDb
        val dspCalculated = 10f.pow(effectiveDspPreampDb / 20f)
        val combined = replayGainVolume * dspCalculated
        val nominal = if (combined.isFinite() && combined >= 0f) combined else 1f
        val safe = if (protectUpstreamUnity) nominal.coerceAtMost(1f) else nominal
        safetyReductionDb = if (safe > 0f && nominal > safe)
            (20f * kotlin.math.log10(safe / nominal)) else 0f
        volume = safe
    }

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT,
            C.ENCODING_PCM_24BIT,
            C.ENCODING_PCM_32BIT,
            C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
    }

    override fun onFlush() {
        // Media3 seek/format reconfiguration is a discontinuity: no gain from
        // the prior AudioTrack epoch may be carried into the first new buffer.
        liveRamp.reset()
        invalidateRenderEvidence()
    }

    internal data class PeriodGain(val song: Track?, val publishEvidence: Boolean,
        val evidenceCurrent: () -> Boolean = { true }, val isCurrent: () -> Boolean)
    private data class GainPolicy(val mode: ReplayGainMode, val preAmp: ReplayGainPreAmp,
        val album: Boolean, val dsp: Float, val bypass: Boolean, val ceiling: Boolean, val revision: Long)
    private fun gainPolicy() = GainPolicy(mode, preAmp, isInAlbumContext, dspPreampDb, isBypassed, protectUpstreamUnity, processingPolicyRevision)

    // Same tag-selection and unity-ceiling policy as applyGain, without mutating Main's displayed track.
    private fun periodVolume(song: Track?): Float {
        if (isBypassed) return 1f
        // Missing data cannot select another song or increase a prior attenuation.
        if (song == null) return volume.coerceAtMost(1f)
        val track = song.replayGainTrack.takeIf { it.isFinite() }
        val album = song.replayGainAlbum.takeIf { it.isFinite() }
        val chosen = when (mode) {
            ReplayGainMode.OFF -> null
            ReplayGainMode.TRACK -> track ?: album
            ReplayGainMode.ALBUM -> album ?: track
            ReplayGainMode.DYNAMIC -> if (isInAlbumContext) album ?: track else track ?: album
        }
        val db = if (mode == ReplayGainMode.OFF) 0f else chosen?.let { it + preAmp.with } ?: preAmp.without
        val rg = 10f.pow(db / 20f).let { if (it.isFinite() && it >= 0f) it else 1f }
        val nominal = (rg * 10f.pow(dspPreampDb / 20f)).let { if (it.isFinite() && it >= 0f) it else 1f }
        return if (protectUpstreamUnity) nominal.coerceAtMost(1f) else nominal
    }
    override fun queueInput(inputBuffer: ByteBuffer) = queuePeriodInput(inputBuffer, null)
    internal fun queuePeriodInput(inputBuffer: ByteBuffer, periodGain: PeriodGain?) {
        check(periodGain?.isCurrent?.invoke() != false) { "PCM gain source revoked" }
        val pos = inputBuffer.position()
        val limit = inputBuffer.limit()
        val remaining = limit - pos
        if (remaining == 0) return

        val encoding = inputAudioFormat.encoding
        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> throw IllegalStateException("Unsupported ReplayGain PCM encoding: $encoding")
        }
        val channels = inputAudioFormat.channelCount
        check(channels in 1..8 && remaining % (bytesPerSample * channels) == 0) {
            "Incomplete ReplayGain PCM frame: $remaining bytes, $channels channels"
        }
        val frameBytes = bytesPerSample * channels
        val buffer = replaceOutputBuffer(remaining)
        // Capture the gain and its revision together. A writer cannot expose a
        // new revision with the previous target. No monitor inside the PCM loop.
        val renderRevision = synchronized(this) {
            if (periodGain != null && (!periodGain.publishEvidence || periodGain.song != currentSong)) invalidateGainEvidence()
            liveRamp.prepare(if (periodGain != null) periodVolume(periodGain.song) else if (isBypassed) 1f else volume,
                inputAudioFormat.sampleRate, protectUpstreamUnity)
            pcmReceipt.captureRevision()
        }
        val graphToken = graphFence.capture()
        bufferClipSamples = 0L
        if (liveRamp.isSteadyUnity) {
            // Byte-exact bypass for PCM, including float NaN payloads.
            buffer.put(inputBuffer.slice())
            inputBuffer.position(limit)
            buffer.flip()
            if (periodGain == null || periodGain.publishEvidence && synchronized(this) { periodGain.song == currentSong && periodGain.isCurrent() && periodGain.evidenceCurrent() })
                confirmBuffer(renderRevision, remaining / frameBytes, 0, 1f, graphToken)
            return
        }

        // Advance ONE envelope tick per multichannel PCM frame. Do not reset
        // the ramp on each Media3 buffer or each left/right channel. No PCM
        // coefficients, heap allocations or locks are created in this loop.
        for (frameStart in pos until limit step frameBytes) {
            val frameGain = liveRamp.nextFrameGain()
            val frameEnd = frameStart + frameBytes
            when (encoding) {
                C.ENCODING_PCM_16BIT -> processPcm16(inputBuffer, buffer, frameStart, frameEnd, frameGain)
                C.ENCODING_PCM_24BIT -> processPcm24(inputBuffer, buffer, frameStart, frameEnd, frameGain)
                C.ENCODING_PCM_32BIT -> processPcm32(inputBuffer, buffer, frameStart, frameEnd, frameGain)
                C.ENCODING_PCM_FLOAT -> processPcmFloat(inputBuffer, buffer, frameStart, frameEnd, frameGain)
            }
        }
        inputBuffer.position(limit)
        buffer.flip()
        if (periodGain == null || periodGain.publishEvidence && synchronized(this) { periodGain.song == currentSong && periodGain.isCurrent() && periodGain.evidenceCurrent() })
            confirmBuffer(renderRevision, remaining / frameBytes, liveRamp.framesPending, liveRamp.renderedGain, graphToken)
    }

    /** Local bus only: reuse the same ramp and gain revision without integer rounding.
     * This buffer is private scratch owned by the bus, never the original decoder buffer.
     * Publish receipts only when the bus commits its output. */
    internal fun renderLocalFloat(input: ByteBuffer, sampleRate: Int, channels: Int, wide: Boolean = false,
        periodGain: PeriodGain? = null):
        org.michimusic.player.wave2.Wave2LocalDspUpstream.FloatGain {
        check(periodGain?.isCurrent?.invoke() != false) { "PCM gain source revoked" }
        val sampleBytes = if (wide) 8 else 4
        require(channels in 1..8 && sampleRate > 0 && input.remaining() % (channels * sampleBytes) == 0)
        val frames = input.remaining() / (channels * sampleBytes)
        val (revision, policy) = synchronized(this) {
            if (periodGain != null && (!periodGain.publishEvidence || periodGain.song != currentSong)) invalidateGainEvidence()
            liveRamp.prepare(if (periodGain != null) periodVolume(periodGain.song) else if (isBypassed) 1f else volume, sampleRate, protectUpstreamUnity)
            pcmReceipt.captureRevision() to gainPolicy()
        }
        val graphToken = graphFence.capture()
        val view = input.duplicate().order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var changed = false
        var over = 0L
        var offset = view.position()
        repeat(frames) {
            val factor = liveRamp.nextFrameGain()
            repeat(channels) {
                if (factor != 1f) {
                    changed = true
                    val sample = if (wide) view.getDouble(offset) * factor else (view.getFloat(offset) * factor).toDouble()
                    check(sample.isFinite()) { "Non-finite local gain PCM" }
                    if (sample < -1.0 || sample > 1.0) over++
                    if (wide) view.putDouble(offset, sample) else view.putFloat(offset, sample.toFloat())
                }
                offset += sampleBytes
            }
        }
        val remaining = liveRamp.framesPending
        val rendered = liveRamp.renderedGain
        val applied = changed
        return object : org.michimusic.player.wave2.Wave2LocalDspUpstream.FloatGain {
            override val changed = applied
            private var committed = false
            override fun isCurrent(): Boolean = synchronized(this@ReplayGainAudioProcessor) {
                (pcmReceipt.captureRevision() == revision || periodGain?.song != null && gainPolicy() == policy) &&
                    periodGain?.isCurrent?.invoke() != false
            }
            override fun commit(): Boolean = synchronized(this@ReplayGainAudioProcessor) {
                if (committed || !isCurrent()) return@synchronized false
                committed = true
                bufferClipSamples = over
                if (periodGain == null || periodGain.publishEvidence && periodGain.song == currentSong && periodGain.evidenceCurrent())
                    confirmBuffer(revision, frames, remaining, rendered, graphToken)
                true
            }
        }
    }

    @Synchronized private fun confirmBuffer(revision: Long, frames: Int, remaining: Int, gain: Float,
        graphToken: org.michimusic.player.wave2.Wave2StageOwnerFence.Token?) {
        if (pcmReceipt.captureRevision() != revision) return
        pcmClipSamples += bufferClipSamples
        pcmReceipt.confirm(revision, frames, remaining, gain)
        graphFence.publish(graphToken, revision, frames, remaining, gain)
    }

    private fun processPcm16(
        input: ByteBuffer,
        output: ByteBuffer,
        pos: Int,
        limit: Int,
        vol: Float,
    ) {
        for (i in pos until limit step 2) {
            val sample = getLeShort(input, i)
            val raw = sample.toDouble() * vol
            if (raw < Short.MIN_VALUE.toDouble() || raw > Short.MAX_VALUE.toDouble()) bufferClipSamples++
            val scaled = raw
                .toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                .toShort()
            putLeShort(output, scaled)
        }
    }

    private fun processPcm24(
        input: ByteBuffer,
        output: ByteBuffer,
        pos: Int,
        limit: Int,
        vol: Float,
    ) {
        for (i in pos until limit step 3) {
            val b0 = input.get(i).toInt() and 0xFF
            val b1 = input.get(i + 1).toInt() and 0xFF
            val b2 = input.get(i + 2).toInt() // signed byte
            val sample = (b2 shl 16) or (b1 shl 8) or b0

            val raw = sample.toDouble() * vol
            if (raw < -8388608.0 || raw > 8388607.0) bufferClipSamples++
            val scaled = raw
                .toLong()
                .coerceIn(-8388608L, 8388607L)
                .toInt()

            output.put((scaled and 0xFF).toByte())
            output.put(((scaled shr 8) and 0xFF).toByte())
            output.put(((scaled shr 16) and 0xFF).toByte())
        }
    }

    private fun processPcm32(
        input: ByteBuffer,
        output: ByteBuffer,
        pos: Int,
        limit: Int,
        vol: Float,
    ) {
        for (i in pos until limit step 4) {
            val sample = (input.get(i + 3).toInt() shl 24) or
                ((input.get(i + 2).toInt() and 0xFF) shl 16) or
                ((input.get(i + 1).toInt() and 0xFF) shl 8) or
                (input.get(i).toInt() and 0xFF)

            val raw = sample.toDouble() * vol
            if (raw < Int.MIN_VALUE.toDouble() || raw > Int.MAX_VALUE.toDouble()) bufferClipSamples++
            val scaled = raw
                .toLong()
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                .toInt()

            output.put((scaled and 0xFF).toByte())
            output.put(((scaled shr 8) and 0xFF).toByte())
            output.put(((scaled shr 16) and 0xFF).toByte())
            output.put(((scaled shr 24) and 0xFF).toByte())
        }
    }

    private fun processPcmFloat(
        input: ByteBuffer,
        output: ByteBuffer,
        pos: Int,
        limit: Int,
        vol: Float,
    ) {
        for (i in pos until limit step 4) {
            val bits = (input.get(i + 3).toInt() shl 24) or
                ((input.get(i + 2).toInt() and 0xFF) shl 16) or
                ((input.get(i + 1).toInt() and 0xFF) shl 8) or
                (input.get(i).toInt() and 0xFF)
            val sample = java.lang.Float.intBitsToFloat(bits)
            val scaled = sample * vol
            if (scaled.isFinite() && (scaled < -1f || scaled > 1f)) bufferClipSamples++
            val outBits = java.lang.Float.floatToIntBits(scaled)

            output.put((outBits and 0xFF).toByte())
            output.put(((outBits shr 8) and 0xFF).toByte())
            output.put(((outBits shr 16) and 0xFF).toByte())
            output.put(((outBits shr 24) and 0xFF).toByte())
        }
    }

    private fun getLeShort(buffer: ByteBuffer, at: Int): Short =
        (buffer.get(at + 1).toInt().shl(8) or (buffer.get(at).toInt() and 0xFF)).toShort()

    private fun putLeShort(buffer: ByteBuffer, short: Short) {
        buffer.put(short.toByte())
        buffer.put(short.toInt().shr(8).toByte())
    }
}
