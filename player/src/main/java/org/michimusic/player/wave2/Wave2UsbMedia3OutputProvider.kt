package org.michimusic.player.wave2

import android.media.AudioFormat
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider

/**
 * Media3 1.9.0 AudioOutputProvider for the opt-in laboratory composition.
 * Supports explicit host-estimate lab admission or independent DAC clock;
 * never promotes a USBFS completion counter to physical playout evidence.
 *
 * Fails closed rather than switching to Android AudioTrack midway through an
 * exclusive lease. A provider instance cannot switch after it has ever issued
 * an output: a new renderer/provider must be built under a new user-authorized
 * queue/route epoch. This avoids double PCM fanout and old-output resurrection.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class Wave2UsbMedia3OutputProvider(
    private val androidOutput: AudioOutputProvider,
    private val onExclusiveLeaseClosed: () -> Unit = {},
    private val exclusiveCleanupProof: (() -> Boolean)? = null,
) : AudioOutputProvider {
    data class ExclusiveLease(
        val deviceKey: String,
        val queueEpoch: Long,
        /** Already verified by the owning playback coordinator, not inferred from USB presence. */
        val localPlaybackAuthority: Boolean,
        /** A deliberate user choice, never a hotplug or automatic resume callback. */
        val userConsented: Boolean,
        val sampleRateHz: Int,
        val channels: Int,
        val encoding: Int,
        val bufferBytes: Int,
        /** Trust only an independently measured DAC playout clock. */
        val verifiedPlayoutPositionUs: () -> Long?,
        val pcmPortFactory: () -> Wave2UsbPcmPacketPort,
        val source: Wave2UsbPcmInputContract,
        /** Explicit lab route only, separate from any assertion of physical playout. */
        val operationalClockAuthority: (() -> Boolean)? = null,
        val onOperationalReceipt: ((Wave2UsbHostClockReceipt, Long, Long) -> Unit)? = null,
        val onTerminal: () -> Unit = {},
        val onTerminalPcmReceipt: ((Wave2UsbTerminalPcmReceipt) -> Unit)? = null,
        // Captured on Main before the stopped handoff. No inferred identity from PCM geometry.
        val expectedRendererPeriodUid: Any? = null,
        val expectedSourceSignature: String? = null,
        val independentClockAuthority: (() -> Boolean)? = null,
        val exactSourceFrames: (() -> Long?)? = null,
        val verifiedPlayoutFrames: (() -> Long?)? = null,
        val onCorroboratedPlayout: ((Long) -> Unit)? = null,
        // Independent of the optional full-window frame budget, including partial seek/reentry.
        val rawOccurrenceProofCurrent: (() -> Boolean)? = null,
    )
    private var lease: ExclusiveLease? = null
    private var generation: Long = 0L
    private var androidOutputEverIssued = false
    private var exclusiveOutputIssued = false
    private var exclusiveEverArmed = false
    private var released = false
    private var issued: AudioOutputProvider.OutputConfig? = null
    private var issuedEpoch: Long = -1L
    private var currentOutput: Wave2UsbMedia3AudioOutput? = null
    private var openingExclusive = false
    private var armingExclusive = false
    private var closingExclusive = false
    private var deferredClose = false
    private var checkingClock = false
    private var cleanupFailed = false
    // Playback-thread-only: a revoked lease is not itself a cleanup receipt.
    fun closeForExplicitAndroidRecovery(): Boolean {
        if (!exclusiveEverArmed || openingExclusive || armingExclusive || closingExclusive || checkingClock || cleanupFailed) return false
        try { revoke() } catch (_: Exception) { cleanupFailed = true; return false }
        return lease == null && currentOutput == null && !cleanupFailed &&
            runCatching { exclusiveCleanupProof?.invoke() == true }.getOrDefault(false)
    }
    private val listeners = mutableSetOf<AudioOutputProvider.Listener>()

    /** Sticky for the lifetime of an armed provider, including revocation. The
     * Precision Sink must not reintroduce DSP or a digital ramp on this path. */
    fun requiresNativeIntegerPipeline(): Boolean = exclusiveEverArmed
    private var boundRendererEpoch: Any? = null
    private var rendererOutputProofEpoch: Any? = null
    private var committedTrimConfiguration = false

    /** Called from the precision sink on the playback thread. Lookahead alone
     * preserves the previous processed epoch; a processed transition or reset
     * after the first buffer ends this one-shot lease. */
    fun onProcessedRendererEpoch(epoch: Any?) {
        if (rendererOutputProofEpoch !== epoch) rendererOutputProofEpoch = null
        if (boundRendererEpoch != null && boundRendererEpoch !== epoch) terminateCommittedLease()
    }

    /** Only actual decoder output may confirm a compressed source. An input
     * format notification can belong to a future reading period. A proof is
     * bound to the exact processed epoch, never transferred by equal geometry. */
    fun onRendererOutputSourceSignature(epoch: Any?, signature: String?) {
        val active = lease ?: return
        if (active.expectedRendererPeriodUid == null) return
        if (epoch == null || active.expectedSourceSignature != signature ||
            (boundRendererEpoch != null && boundRendererEpoch !== epoch)) {
            rendererOutputProofEpoch = null
            terminateCommittedLease()
        } else rendererOutputProofEpoch = epoch
    }

    private fun rawProofCurrent(active: ExclusiveLease): Boolean =
        active.rawOccurrenceProofCurrent?.let { runCatching { it() }.getOrDefault(false) } ?: true

    /** Before any non-empty decoded input enters the sink. Bind the first actual
     * processed epoch to the period captured by the controller. Same format,
     * same period UID, and even equal epoch values cannot reuse a new occurrence. */
    fun validateRendererBuffer(epoch: Any?, periodUid: Any?, content: Boolean,
        rate: Int, channels: Int, delay: Int, padding: Int, sourceSignature: String? = null): Boolean {
        val active = lease
        val valid = active != null && !released && active.expectedRendererPeriodUid != null &&
            active.expectedRendererPeriodUid == periodUid && epoch != null && content &&
            active.expectedSourceSignature == sourceSignature && rawProofCurrent(active) &&
            (active.expectedSourceSignature == null || rendererOutputProofEpoch === epoch) &&
            rate == active.sampleRateHz && channels == active.channels &&
            delay == active.source.encoderDelay && padding == active.source.encoderPadding &&
            (!active.source.hasTrim || committedTrimConfiguration) &&
            (boundRendererEpoch == null || boundRendererEpoch === epoch)
        if (!valid) {
            if (exclusiveEverArmed) terminateCommittedLease()
            return false
        }
        boundRendererEpoch = epoch
        return true
    }

    /** Validate decoder input BEFORE trimming, mapping or normalization. A committed
     * mismatch terminates the lease; capability queries remain side-effect free. */
    fun validateCommittedDecoderPcm(encoding: Int, rate: Int, channels: Int,
        delay: Int, padding: Int, channelMap: IntArray?): Boolean {
        val active = lease
        val valid = active != null && !released && delay == active.source.encoderDelay && padding == active.source.encoderPadding &&
            encoding == active.encoding && rate == active.sampleRateHz && channels == active.channels &&
            (channelMap == null || channelMap.size == channels && channelMap.indices.all { channelMap[it] == it })
        if (!valid && exclusiveEverArmed) terminateCommittedLease()
        if (valid) committedTrimConfiguration = true
        return valid
    }

    /** No external events or automatic connection may call this method. */
    fun armFromExplicitPreparedUserLease(candidate: ExclusiveLease): Boolean {
        if (armingExclusive) { revoke(); return false }
        if (released || androidOutputEverIssued || exclusiveOutputIssued ||
            exclusiveEverArmed || lease != null ||
            candidate.deviceKey.isBlank() || candidate.queueEpoch < 0L ||
            (candidate.operationalClockAuthority != null && candidate.independentClockAuthority != null) ||
            (candidate.verifiedPlayoutFrames != null && (candidate.operationalClockAuthority != null || candidate.independentClockAuthority == null)) ||
            (candidate.expectedSourceSignature != null && candidate.expectedRendererPeriodUid == null) ||
            (candidate.exactSourceFrames != null && (candidate.operationalClockAuthority == null ||
                candidate.expectedRendererPeriodUid == null || candidate.source.hasTrim ||
                candidate.expectedSourceSignature?.let { it.startsWith("native:flac:") || it.startsWith("native:alac:") || it.startsWith("rawcue:") } != true)) ||
            (candidate.expectedSourceSignature?.startsWith("rawcue:") == true &&
                (candidate.operationalClockAuthority == null || candidate.source.hasTrim || candidate.rawOccurrenceProofCurrent == null)) ||
            (candidate.rawOccurrenceProofCurrent != null && candidate.expectedSourceSignature?.startsWith("rawcue:") != true) ||
            !Wave2UsbPcmDirectGate.signatureMatchesEncoding(candidate.expectedSourceSignature,candidate.source.encoding) ||
            !candidate.localPlaybackAuthority || !candidate.userConsented ||
            candidate.source.encoding == Wave2UsbPcmInputContract.Encoding.UNKNOWN ||
            candidate.source.encoding == Wave2UsbPcmInputContract.Encoding.FLOAT_32_LE ||
            candidate.sampleRateHz !in 8_000..384_000 || candidate.channels !in 1..2 ||
            candidate.bufferBytes !in 256..262_144 ||
            candidate.bufferBytes % (candidate.channels * candidate.source.encoding.storageBytes
                .coerceAtLeast(1)) != 0 ||
            candidate.encoding != encodingFor(candidate.source.encoding) ||
            candidate.source.sampleRateHz != candidate.sampleRateHz ||
            candidate.source.channelCount != candidate.channels ||
            candidate.source.processorCount != 0 || !candidate.source.validTrim ||
            (candidate.source.hasTrim && (candidate.operationalClockAuthority == null || candidate.expectedRendererPeriodUid == null)) ||
            candidate.source.playbackSpeedNumerator != 1 ||
            candidate.source.playbackSpeedDenominator != 1
        ) return false
        armingExclusive = true
        val before = generation
        try {
            if (!hasVerifiedClock(candidate) || generation != before || released || androidOutputEverIssued) return false
            lease = candidate
            exclusiveEverArmed = true
            generation++
            issued = null
            val armedGeneration = generation
            try { listeners.toList().forEach { it.onFormatSupportChanged() } }
            catch (_: Exception) { terminateCommittedLease(); return false }
            // A listener may synchronously revoke or release during publication.
            return !released && generation == armedGeneration && lease === candidate
        } finally { armingExclusive = false }
    }

    /** Revocation never falls back while an exclusive output might be active. */
    fun revoke() {
        if (armingExclusive && lease == null) generation++
        val active = lease
        if (active != null) {
            lease = null
            generation++
            issued = null
            val output = currentOutput
            currentOutput = null
            closingExclusive = true
            if (output == null) runCatching { active.onTerminal() }
            if (openingExclusive) {
                // The factory may still own a native handle not yet returned.
                // Its failure path closes the handle before this callback runs.
                deferredClose = true
            } else if (output != null) {
                // Do not shut down the engine underneath an in-flight PCM call.
                output.afterTerminalCleanup {
                    if (!output.terminalCleanupConfirmed()) cleanupFailed = true
                    finishExclusiveClose()
                }
                try { output.release() } catch (_: Exception) { cleanupFailed = true }
            } else finishExclusiveClose()
        }
    }

    private fun finishExclusiveClose() {
        try {
            onExclusiveLeaseClosed()
            listeners.toList().forEach { it.onFormatSupportChanged() }
        } catch (_: Exception) { cleanupFailed = true }
        finally { closingExclusive = false }
    }

    private fun closeUnpublishedPort(port: Wave2UsbPcmPacketPort) {
        if (!runCatching { port.close(); port.cleanupConfirmed() }.getOrDefault(false)) cleanupFailed = true
    }

    /** Only committed config/create failures are terminal; support queries are probes.
     * Do not permit a later config retry to resurrect a failed lease. */
    private fun terminateCommittedLease() {
        runCatching { revoke() }.onFailure { cleanupFailed = true }
    }

    /** Never let a clock/authority callback tear through Media3 capability negotiation. */
    private fun hasVerifiedClock(candidate: ExclusiveLease, initial: Boolean = true): Boolean {
        if (checkingClock || released) return false
        checkingClock = true
        val before = generation
        return try {
            if (candidate.independentClockAuthority?.invoke() == false || released || generation != before) return false
            val valid = candidate.operationalClockAuthority?.invoke() ?: (if (candidate.verifiedPlayoutFrames != null)
                candidate.verifiedPlayoutFrames.invoke() else candidate.verifiedPlayoutPositionUs())?.let {
                if (initial) it == 0L else it >= 0L
            } ?: false
            valid && candidate.independentClockAuthority?.invoke() != false && !released && generation == before
        } catch (_: Exception) { false }
        finally { checkingClock = false }
    }

    private fun formatMatches(cfg: AudioOutputProvider.FormatConfig, active: ExclusiveLease,
        requireInitialClock: Boolean = true): Boolean {
        val f = cfg.format
        return f.sampleMimeType == MimeTypes.AUDIO_RAW &&
            f.sampleRate == active.sampleRateHz && f.channelCount == active.channels &&
            f.pcmEncoding == active.encoding &&
            !cfg.enableOffload && !cfg.enableTunneling && !cfg.enablePlaybackParameters &&
            cfg.virtualDeviceId == C.INDEX_UNSET &&
            cfg.preferredDevice == null &&
            hasVerifiedClock(active, requireInitialClock) && lease === active && !released
    }

    override fun getFormatSupport(formatConfig: AudioOutputProvider.FormatConfig):
        AudioOutputProvider.FormatSupport {
        if (released || armingExclusive || closingExclusive || openingExclusive) return AudioOutputProvider.FormatSupport.UNSUPPORTED
        val active = lease ?: return if (exclusiveEverArmed)
            AudioOutputProvider.FormatSupport.UNSUPPORTED else androidOutput.getFormatSupport(formatConfig)
        return if (formatMatches(formatConfig, active, requireInitialClock = !exclusiveOutputIssued))
            AudioOutputProvider.FormatSupport.Builder()
                .setFormatSupportLevel(AudioOutputProvider.FORMAT_SUPPORTED_DIRECTLY).build()
        else AudioOutputProvider.FormatSupport.UNSUPPORTED
    }

    override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig):
        AudioOutputProvider.OutputConfig {
        check(!released) { "Output provider is released" }
        if (armingExclusive || closingExclusive || openingExclusive || checkingClock) {
            revoke()
            throw AudioOutputProvider.ConfigurationException("exclusive transition in flight")
        }
        val active = lease
        val config = if (active == null) {
            if (exclusiveEverArmed) throw AudioOutputProvider.ConfigurationException(
                "exclusive lease revoked; an explicit new Android session is required")
            androidOutput.getOutputConfig(formatConfig)
        } else {
            if (exclusiveOutputIssued) {
                terminateCommittedLease()
                throw AudioOutputProvider.ConfigurationException("exclusive output already created; a new lease is required")
            }
            if (!formatMatches(formatConfig, active)) {
                terminateCommittedLease()
                throw AudioOutputProvider.ConfigurationException("USB exclusive format or clock is unverified")
            }
            AudioOutputProvider.OutputConfig.Builder()
                .setEncoding(active.encoding)
                .setSampleRate(active.sampleRateHz)
                .setChannelMask(if (active.channels == 1) AudioFormat.CHANNEL_OUT_MONO
                    else AudioFormat.CHANNEL_OUT_STEREO)
                .setBufferSize(active.bufferBytes)
                .setAudioAttributes(formatConfig.audioAttributes)
                .build()
        }
        issued = config
        issuedEpoch = generation
        return config
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        if (released) throw AudioOutputProvider.InitializationException(
            IllegalStateException("provider released"))
        if (armingExclusive || closingExclusive || openingExclusive || checkingClock) {
            revoke()
            throw AudioOutputProvider.InitializationException(IllegalStateException("exclusive transition in flight"))
        }
        // Standard Media3 can create *multiple* successive AudioTracks for normal
        // format changes. Never constrain the default provider's lifecycle.
        if (!exclusiveEverArmed) {
            androidOutputEverIssued = true
            return androidOutput.getAudioOutput(config)
        }
        if (exclusiveOutputIssued || config !== issued || generation != issuedEpoch) {
            terminateCommittedLease()
            throw AudioOutputProvider.InitializationException(IllegalStateException("stale or second exclusive output"))
        }
        // An exclusive attempt irrevocably consumes the current provider, even
        // on failure. USB revocation must NOT create a speaker AudioTrack.
        exclusiveOutputIssued = true
        issued = null
        val active = lease ?: throw AudioOutputProvider.InitializationException(
            IllegalStateException("exclusive lease was revoked"))
        val openingGeneration = generation
        openingExclusive = true
        try {
        if (!hasVerifiedClock(active) || lease !== active || generation != openingGeneration) {
            throw AudioOutputProvider.InitializationException(
                IllegalStateException("USB clock authority lost before output creation"))
        }
        val port = try { active.pcmPortFactory() } catch (error: Exception) {
            throw AudioOutputProvider.InitializationException(error)
        }
        if (generation != openingGeneration || lease !== active || released) {
            closeUnpublishedPort(port)
            throw AudioOutputProvider.InitializationException(IllegalStateException("USB lease revoked during port creation"))
        }
        // Both the factory and USBFS prepared() can call app/USB listeners
        // synchronously. Any such revocation must close the newly opened fd,
        // not resurrect an already-invalid exclusive output.
        val prepared = try { port.prepared(active.deviceKey, active.queueEpoch) }
            catch (error: Exception) {
                closeUnpublishedPort(port)
                throw AudioOutputProvider.InitializationException(error)
            }
        val initialReceiptValid = if (!prepared || generation != openingGeneration || lease !== active || released) false
            else if (active.operationalClockAuthority == null && active.verifiedPlayoutFrames == null) true else
            runCatching { port.clockReceipt()?.let { s -> s.submittedBytes == 0L && s.completedBytes == 0L &&
                s.lastReapNs == 0L && s.pendingOut == 0 && s.observedNs > 0 } == true }.getOrDefault(false)
        if (!prepared || !initialReceiptValid || generation != openingGeneration || lease !== active ||
            !hasVerifiedClock(active) || generation != openingGeneration || lease !== active || released
        ) {
            closeUnpublishedPort(port)
            throw AudioOutputProvider.InitializationException(
                IllegalStateException("USB lease or selected clock authority changed during open"))
        }
        val output = try {
            Wave2UsbMedia3AudioOutput(
                Wave2UsbDecodedPcmBridge(port, active.deviceKey, active.queueEpoch, active.source),
                active.sampleRateHz,
                active.channels * active.source.encoding.storageBytes,
                active.verifiedPlayoutPositionUs,
                operationalClockAuthority = active.operationalClockAuthority?.let { authority ->
                    { authority() && (boundRendererEpoch == null || rawProofCurrent(active)) }
                },
                onOperationalReceipt = active.onOperationalReceipt,
                onTerminal = {
                    // Once an issued AudioOutput becomes terminal, the provider
                    // must not advertise any live lease even if a clock callback
                    // still says true. Clear ownership before external callbacks.
                    if (lease === active) revoke()
                    runCatching { active.onTerminal() }
                },
                bufferSizeBytes = active.bufferBytes,
                onTerminalPcmReceipt = active.onTerminalPcmReceipt,
                pcmWriteAuthority = { lease === active && !released &&
                    (active.expectedRendererPeriodUid == null || boundRendererEpoch != null) &&
                    rawProofCurrent(active) && active.independentClockAuthority?.invoke() != false && lease === active && !released },
                independentClockAuthority = active.independentClockAuthority,
                exactSourceFrames = active.exactSourceFrames,
                verifiedPlayoutFrames = active.verifiedPlayoutFrames,
                onCorroboratedPlayout = active.onCorroboratedPlayout,
            )
        } catch (error: Exception) {
            closeUnpublishedPort(port)
            throw AudioOutputProvider.InitializationException(error)
        }
        if (generation != openingGeneration || lease !== active) {
            output.release()
            if (!output.terminalCleanupConfirmed()) cleanupFailed = true
            throw AudioOutputProvider.InitializationException(
                IllegalStateException("exclusive lease revoked during output construction"))
        }
        currentOutput = output
        return output
        } catch (error: Exception) {
            // An initialization failure is terminal even when no AudioOutput
            // instance was returned to Media3. Controller must see revocation.
            terminateCommittedLease()
            throw error
        } finally {
            openingExclusive = false
            if (deferredClose) { deferredClose = false; finishExclusiveClose() }
        }
    }

    override fun addListener(listener: AudioOutputProvider.Listener) {
        listeners.add(listener)
        androidOutput.addListener(listener)
    }
    override fun removeListener(listener: AudioOutputProvider.Listener) {
        listeners.remove(listener)
        androidOutput.removeListener(listener)
    }
    override fun release() {
        if (released) return
        released = true
        try { revoke() } finally {
            try { currentOutput?.release() } finally {
                currentOutput = null
                listeners.clear()
                androidOutput.release()
            }
        }
    }

    companion object {
        private fun encodingFor(encoding: Wave2UsbPcmInputContract.Encoding): Int = when (encoding) {
            Wave2UsbPcmInputContract.Encoding.SIGNED_16_LE -> C.ENCODING_PCM_16BIT
            Wave2UsbPcmInputContract.Encoding.SIGNED_24_LE_PACKED -> C.ENCODING_PCM_24BIT
            Wave2UsbPcmInputContract.Encoding.SIGNED_32_LE,
            Wave2UsbPcmInputContract.Encoding.NATIVE_16_IN_32_LE,
            Wave2UsbPcmInputContract.Encoding.NATIVE_24_IN_32_LE -> C.ENCODING_PCM_32BIT
            else -> C.ENCODING_INVALID
        }
    }
}
