package org.michimusic.player.wave2

import android.media.AudioDeviceInfo
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import java.nio.ByteBuffer

/**
 * Media3 1.9 AudioOutput for the opt-in laboratory composition.
 * USBFS completion is only a HOST receipt; the operational estimate is NOT physical playout.
 * Supports independent observations or an explicit host-estimate lab lease; no AudioTrack receives
 * PCM from this class. No production enablement or physical proof is implied.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Wave2UsbMedia3AudioOutput(
    private val bridge: Wave2UsbDecodedPcmBridge,
    private val sampleRateHz: Int,
    private val bytesPerFrame: Int,
    private val verifiedPlayoutPositionUs: () -> Long?,
    private val operationalClockAuthority: (() -> Boolean)? = null,
    private val onOperationalReceipt: ((Wave2UsbHostClockReceipt, Long, Long) -> Unit)? = null,
    private val onTerminal: () -> Unit = {},
    private val bufferSizeBytes: Int = Wave2UsbExclusiveEnginePcmPort.STAGING_BYTES,
    private val onTerminalPcmReceipt: ((Wave2UsbTerminalPcmReceipt) -> Unit)? = null,
    private val pcmWriteAuthority: () -> Boolean = { true },
    private val independentClockAuthority: (() -> Boolean)? = null,
    // Only an exact CUE window started at its beginning. A supplied
    // callback returning null is missing/revoked proof, not an unknown length.
    private val exactSourceFrames: (() -> Long?)? = null,
    // Native qualification only: authentic integer count, not a time estimate.
    private val verifiedPlayoutFrames: (() -> Long?)? = null,
    private val onCorroboratedPlayout: ((Long) -> Unit)? = null,
) : AudioOutput {
    init {
        require(sampleRateHz in 8_000..384_000 && bytesPerFrame in 2..32)
        require(bufferSizeBytes >= bytesPerFrame && bufferSizeBytes % bytesPerFrame == 0)
        require(exactSourceFrames == null || operationalClockAuthority != null)
        require(verifiedPlayoutFrames == null || (operationalClockAuthority == null && independentClockAuthority != null))
    }

    private val listeners = mutableSetOf<AudioOutput.Listener>()
    private val clockFence = Wave2UsbPlayoutClockFence(verifiedPlayoutFrames ?: verifiedPlayoutPositionUs)
    // Reuse the host receipt validator for ordered prefix/health validation only.
    // Its operational timestamp is deliberately NOT used as independent evidence.
    private val signedHostHealth = if (verifiedPlayoutFrames != null) Wave2UsbOperationalClock(sampleRateHz, bytesPerFrame) else null
    private var corroboratedFrames = 0L
    private var aheadSinceNs = 0L
    private val operationalClock = if (operationalClockAuthority != null) Wave2UsbOperationalClock(sampleRateHz, bytesPerFrame) else null
    private var playing = false
    private var everStarted = false
    private var closed = false
    private var released = false
    private var draining = false
    private var readingClock = false
    private var exactBytes: Long? = null
    private var sourceSealed = false

    private fun readExactBytes(): Long? = runCatching { exactSourceFrames?.invoke() }
        .getOrNull()?.takeIf { it in 1..(sampleRateHz.toLong() * 86_400L) }
        ?.times(bytesPerFrame.toLong())

    private fun exactProofCurrent(): Boolean = exactBytes?.let { readExactBytes() == it } ?: true

    /** Lock the frame budget at the first write, only after the actual source
     * has confirmed its configuration. Reject an oversized buffer
     * before passing even a prefix to the transport. */
    private fun permitsExactWrite(buffer: ByteBuffer): Boolean {
        if (exactSourceFrames == null) return true
        val budget = readExactBytes() ?: return false
        if (exactBytes != null && exactBytes != budget) return false
        exactBytes = budget
        val accepted = bridge.acceptedBytesByHost
        return accepted in 0..budget && buffer.remaining().toLong() <= budget - accepted &&
            (!sourceSealed || !buffer.hasRemaining())
    }

    /** Stream-relative clock: the selected authority cannot outrun admitted PCM. */
    private fun readBoundedClock(): Long? {
        if (closed) return null
        if (readingClock) { invalidate(); return null }
        readingClock = true
        return try {
            if (!exactProofCurrent() || closed) { invalidate(); null } else readClockOnce()
        } finally { readingClock = false }
    }

    private fun readClockOnce(): Long? {
        operationalClock?.let { clock ->
            fun live() = runCatching { operationalClockAuthority?.invoke() == true }.getOrDefault(false)
            if (!live()) { invalidate(); return null }
            val receipt = bridge.clockReceipt()
            val accepted = bridge.acceptedBytesByHost
            val position = clock.read(receipt, accepted)
            if (position == null || receipt == null || bridge.isRevoked || !live()) { invalidate(); return null }
            bridge.recordValidatedClock(receipt)
            // Diagnostic consumer cannot authorize a write, or change the clock.
            runCatching { onOperationalReceipt?.invoke(receipt, accepted, position) }
            if (closed || bridge.isRevoked || !live() || !exactProofCurrent()) { invalidate(); return null }
            return position
        }
        fun liveIndependent() = runCatching { independentClockAuthority?.invoke() != false }.getOrDefault(false) && !closed
        if (!liveIndependent()) { invalidate(); return null }
        val observed = clockFence.read()
        if (observed == null || !liveIndependent()) { invalidate(); return null }
        signedHostHealth?.let { health ->
            // Physical consumption can precede userspace REAPURB. Never grant
            // speculative completion credit, or close on a single late harvest.
            // Require a coherent submitted prefix, and only publish an exact
            // signed observation after its entire prefix is also reaped.
            val receipt = bridge.clockReceipt()
            val accepted = bridge.acceptedBytesByHost
            if (health.read(receipt, accepted) == null || receipt == null || bridge.isRevoked || !liveIndependent() ||
                observed > receipt.submittedBytes / bytesPerFrame) { invalidate(); return null }
            bridge.recordValidatedClock(receipt)
            if (observed <= receipt.completedBytes / bytesPerFrame) {
                corroboratedFrames = observed
                aheadSinceNs = 0L
                runCatching { onCorroboratedPlayout?.invoke(observed) }
                if (closed || bridge.isRevoked || !liveIndependent()) { invalidate(); return null }
            } else {
                if (aheadSinceNs == 0L) aheadSinceNs = receipt.observedNs
                if (receipt.observedNs - aheadSinceNs >= 500_000_000L) { invalidate(); return null }
            }
            val position = Wave2UsbOperationalClock.framePositionUs(corroboratedFrames, sampleRateHz) ?: run { invalidate(); return null }
            if (closed || bridge.isRevoked || !liveIndependent()) { invalidate(); return null }
            return position
        }
        val us = observed
        val completed = bridge.completedFrames()
        val frames = completed ?: run { invalidate(); return null }
        // Split quotient/remainder; avoid overflowing frames * 1_000_000.
        val maxUs = framesToUs(frames)
        if (closed || us > maxUs || bridge.isRevoked || !liveIndependent()) {
            invalidate()
            return null
        }
        return us
    }

    private fun framesToUs(frames: Long): Long {
        val seconds = frames / sampleRateHz
        val remainderUs = (frames % sampleRateHz) * 1_000_000L / sampleRateHz
        return if (seconds > (Long.MAX_VALUE - remainderUs) / 1_000_000L)
            Long.MAX_VALUE else seconds * 1_000_000L + remainderUs
    }

    override fun play() {
        if (closed || draining) return
        // Never infer a DAC's audible playout from USBFS accepted/reaped URBs.
        if (readBoundedClock() == null || closed) return
        everStarted = true
        playing = true
    }

    override fun pause() {
        // Media3 may initialize the output in paused state, before the first
        // authorized Play. No PCM has entered the transport; preserve this
        // initial state. Explicit user Pause revokes at the controller gate.
        if (!everStarted && !draining && !closed && bridge.acceptedBytesByHost == 0L) {
            if (!bridge.hasLiveAuthority()) invalidate()
            return
        }
        // After any Play, USB ISO cannot continue behind a paused session.
        playing = false
        invalidate()
    }

    /** Precision Sink drains with TIME_END_OF_SOURCE and may clear the original
     * access-unit count before its processed PCM is fully written. USB consumes
     * frames, not encoded access units or AV-sync timestamps. The bridge still
     * checks buffer identity, position and limit on every partial retry. */
    @Throws(AudioOutput.WriteException::class)
    fun writePcmFromPrecisionSink(buffer: ByteBuffer): Boolean = write(buffer, 1, 0L)

    override fun write(
        buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long,
    ): Boolean {
        if (closed || draining) throw AudioOutput.WriteException(-1, false)
        if (sourceSealed && buffer.hasRemaining()) { invalidate(); throw AudioOutput.WriteException(-1, false) }
        if (!playing) return false
        // Configuration and the operational clock are not evidence of the
        // renderer occurrence. Check at the actual PCM write boundary too.
        fun admitted() = runCatching { pcmWriteAuthority() }.getOrDefault(false) && !closed
        if (!admitted() || !permitsExactWrite(buffer) || readBoundedClock() == null || !admitted() ||
            !exactProofCurrent()) {
            invalidate(); throw AudioOutput.WriteException(-1, false)
        }
        if (sourceSealed && !buffer.hasRemaining()) return true
        return when (bridge.write(buffer, encodedAccessUnitCount, presentationTimeUs).status) {
            Wave2UsbDecodedPcmBridge.Status.COMPLETE -> {
                if (!admitted() || !exactProofCurrent() || closed) { invalidate(); throw AudioOutput.WriteException(-1, false) }
                if (exactBytes == bridge.acceptedBytesByHost) {
                    // No extrapolation: the remaining partial interval can now
                    // be submitted and reaped even if a successor fails before
                    // Media3 sends stop(). Keep natural EOS evidence separate.
                    if (!bridge.sealCompleteInput() || !admitted() || !exactProofCurrent()) {
                        invalidate(); throw AudioOutput.WriteException(-1, false)
                    }
                    sourceSealed = true
                }
                true
            }
            Wave2UsbDecodedPcmBridge.Status.PARTIAL,
            Wave2UsbDecodedPcmBridge.Status.BACKPRESSURE -> {
                if (!admitted() || !exactProofCurrent() || closed) { invalidate(); throw AudioOutput.WriteException(-1, false) }
                false
            }
            Wave2UsbDecodedPcmBridge.Status.REVOKED -> {
                invalidate()
                throw AudioOutput.WriteException(-1, false)
            }
        }
    }

    /** Called only by the generated sink after the raw bypass renderer proved
     * exhaustion and every processor/output buffer drained. This is a seal of
     * this lease, not natural Media3 EOS or authorization of another item. */
    fun sealExhaustedRawSource(writtenFrames: Long): Boolean {
        fun current() = !closed && runCatching { pcmWriteAuthority() }.getOrDefault(false) &&
            !closed && exactProofCurrent() && !closed
        if (operationalClock == null || !playing || draining || writtenFrames <= 0L ||
            writtenFrames != bridge.acceptedFramesByHost || !current() ||
            (exactSourceFrames != null && exactBytes != bridge.acceptedBytesByHost)) {
            invalidate(); return false
        }
        if (!sourceSealed && (!bridge.sealCompleteInput() || !current())) {
            invalidate(); return false
        }
        sourceSealed = true
        return current() || run { invalidate(); false }
    }

    override fun flush() = invalidate()
    // Only the generated sink's real EOS branch may request continuation evidence.
    // Media3 also calls AudioOutput.stop() on configuration changes.
    private var naturalEndRequested = false
    fun markNaturalEndFromPrecisionSink() {
        if (!closed && !draining) naturalEndRequested = true
    }
    override fun stop() {
        if (closed || draining) return
        val natural = naturalEndRequested
        naturalEndRequested = false
        playing = false
        draining = true
        val budget = exactBytes
        if (exactSourceFrames != null) {
            fun proof() = !closed && sourceSealed && budget != null && exactProofCurrent() &&
                runCatching { pcmWriteAuthority() }.getOrDefault(false) && !closed
            if (budget == null || !proof() ||
                !(if (natural) bridge.beginDrain(budget / bytesPerFrame, ::proof)
                  else bridge.sealCompleteInput()) || !proof()) invalidate()
        } else {
            fun live() = !closed && runCatching { pcmWriteAuthority() }.getOrDefault(false) && !closed
            if (!live() || !(if (natural) bridge.beginDrain() else bridge.sealCompleteInput()) || !live()) invalidate()
        }
    }
    override fun release() {
        if (!released) {
            released = true
            // A synchronous port callback can release during write/harvest.
            // No release acknowledgement until the outer native operation unwinds.
            bridge.afterCleanup {
                val notify = listeners.toList()
                listeners.clear()
                if (bridge.isClosureConfirmed) notify.forEach { runCatching { it.onReleased() } }
            }
            invalidate()
        }
    }

    internal fun afterTerminalCleanup(action: () -> Unit) = bridge.afterCleanup(action)
    internal fun terminalCleanupConfirmed(): Boolean = bridge.isClosureConfirmed

    override fun setVolume(volume: Float) {
        // Software attenuation cannot be silently reported as direct PCM.
        if (volume != 1f) invalidate()
    }
    override fun isOffloadedPlayback() = false
    override fun getAudioSessionId() = C.AUDIO_SESSION_ID_UNSET
    override fun getSampleRate() = sampleRateHz
    override fun getBufferSizeInFrames(): Long = bufferSizeBytes.toLong() / bytesPerFrame
    override fun getPositionUs(): Long {
        if (closed) return C.TIME_UNSET
        if (!bridge.hasLiveAuthority()) { invalidate(); return C.TIME_UNSET }
        // Even after EOS, an independent source can disappear or regress.
        // Never serve a cached final timestamp after authority was revoked.
        return readBoundedClock() ?: C.TIME_UNSET
    }
    /** Precision Sink pending-data predicate for the ordinary host clock only.
     * Compare the exact sink write ledger with the bridge, then use the validated
     * integer clock. Failure is NOT an EOS: keep pending until the terminal
     * WriteException/owner stop is delivered. Never classify staged PCM as played. */
    fun usesHostOperationalClock(): Boolean = operationalClock != null
    fun hasOperationalPendingFrames(writtenFrames: Long): Boolean {
        val clock = operationalClock ?: return true
        if (closed) return true
        if (writtenFrames < 0L || writtenFrames != bridge.acceptedFramesByHost) {
            invalidate(); return true
        }
        if (getPositionUs() == C.TIME_UNSET || closed) return true
        val reported = clock.reportedFrameCount()
        if (reported == null || reported !in 0L..writtenFrames) {
            invalidate(); return true
        }
        return reported < writtenFrames
    }
    override fun getPlaybackParameters(): PlaybackParameters = PlaybackParameters.DEFAULT
    override fun isStalled() = closed || ((playing || draining) && getPositionUs() == C.TIME_UNSET)
    override fun addListener(listener: AudioOutput.Listener) { if (!closed) listeners.add(listener) }
    override fun removeListener(listener: AudioOutput.Listener) { listeners.remove(listener) }
    override fun setPlaybackParameters(playbackParams: PlaybackParameters) {
        if (playbackParams != PlaybackParameters.DEFAULT) invalidate()
    }
    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {
        if (delayInFrames != 0 || paddingInFrames != 0) invalidate()
    }
    override fun setOffloadEndOfStream() = Unit
    override fun attachAuxEffect(effectId: Int) { if (effectId != 0) invalidate() }
    override fun setAuxEffectSendLevel(level: Float) { if (level != 0f) invalidate() }
    override fun setPreferredDevice(preferredDevice: AudioDeviceInfo?) {
        if (preferredDevice != null) invalidate()
    }

    /** No autoplay, route fallback or falsely successful PCM after revocation. */
    private fun invalidate() {
        if (!closed) {
            closed = true
            playing = false
            clockFence.invalidate()
            operationalClock?.invalidate()
            signedHostHealth?.invalidate()
            // Publish terminal authority immediately, before potentially slow teardown.
            // Do not call the provider recursively from its AudioOutput.
            runCatching { onTerminal() }
            bridge.afterCleanup {
                bridge.terminalPcmReceipt()?.let { receipt -> runCatching { onTerminalPcmReceipt?.invoke(receipt) } }
            }
            bridge.close()
        }
    }
}
