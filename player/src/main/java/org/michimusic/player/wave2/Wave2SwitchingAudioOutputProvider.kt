package org.michimusic.player.wave2

import android.content.Context
import android.media.AudioTrack
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.PlaybackParameters
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioTrackAudioOutput
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import org.michimusic.player.AudioRouteObserver
import org.michimusic.player.SignalTruthAudioRouteGenerationPolicy
import org.michimusic.player.SignalTruthTracker
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.ByteBuffer

private const val TAG = "Wave2OutputProvider"

@OptIn(UnstableApi::class)
class Wave2SwitchingAudioOutputProvider(
    context: Context,
    private val routeObserver: AudioRouteObserver?,
    private val signalTruthTracker: SignalTruthTracker?,
    private val defaultProvider: AudioTrackAudioOutputProvider =
        AudioTrackAudioOutputProvider.Builder(context.applicationContext)
            // PCM 500ms minimum, 750ms maximum: mitigation for small OEM buffers.
            // This does not assert hardware playout or alter the selected DAC clock.
            .setAudioTrackBufferSizeProvider(
                DefaultAudioTrackBufferSizeProvider.Builder()
                    .setMinPcmBufferDurationUs(500_000)
                    .setMaxPcmBufferDurationUs(750_000)
                    .build(),
            ).build(),
    private val usbExclusiveDelegate: AudioOutputProvider? = null,
    private val isUsbExclusiveAuthorized: () -> Boolean = { false },
    private val onGenerationCreated: (Long) -> Unit = {},
    private val onAndroidTrackCreated: (AudioTrack, Long) -> Unit = { _, _ -> },
    private val onAndroidTrackReleased: (Long) -> Unit = {},
    private val captureTier2Guard: (Long) -> Wave2Tier2RendererGuard? = { null },
    private val requiresTier2Admission: () -> Boolean = { false },
) : ForwardingAudioOutputProvider(defaultProvider) {

    /** A renderer may not change backend after negotiation. A revoked USB attempt
     * must never be interpreted as permission to instantiate a speaker AudioTrack. */
    private enum class Backend { UNDECIDED, ANDROID, USB, REVOKED }
    @Volatile private var backend = Backend.UNDECIDED
    private var usbConfig: AudioOutputProvider.OutputConfig? = null
    private var usbOutputIssued = false
    private var usbOutput: AudioOutput? = null
    @Volatile private var closed = false
    private val nativeOutputFence = Wave2NativeOutputReleaseFence(Wave2ProcessHalQualificationFence.shared)
    internal fun freezeStoppedAndroidOutput(): Wave2NativeOutputReleaseFence.Reservation? =
        if (backend == Backend.USB || backend == Backend.REVOKED || closed) null
        else nativeOutputFence.freezeIfQuiescent()
    internal fun freezeForHalQualification(): Wave2NativeOutputReleaseFence.Reservation? =
        if (backend == Backend.USB || backend == Backend.REVOKED || closed) null
        else nativeOutputFence.freezeForHalQualification()
    internal fun stoppedReservationCurrent(token: Wave2NativeOutputReleaseFence.Reservation): Boolean =
        !closed && nativeOutputFence.isCurrent(token)
    internal fun resumeAndroidAllocation(token: Wave2NativeOutputReleaseFence.Reservation): Boolean =
        nativeOutputFence.thaw(token)
    internal fun qualificationCleanupHandle(token: Wave2NativeOutputReleaseFence.Reservation) =
        nativeOutputFence.cleanupHandle(token)

    /** Called only by the precision sink. A failed query is a restriction, never a fallback. */
    fun tier2NativePcmRequired(): Boolean = runCatching { requiresTier2Admission() }.getOrDefault(true)

    private fun usbAuthorized(): Boolean? = runCatching { isUsbExclusiveAuthorized() }.getOrNull()

    // Media3 serializes provider calls on the playback thread. The authority callback
    // may change on another thread: check again after every external delegate call.
    private fun chooseBackend(commitAndroid: Boolean): Backend {
        if (closed || backend == Backend.REVOKED) return Backend.REVOKED
        val authorized = usbAuthorized()
        if (backend == Backend.UNDECIDED) {
            when {
                authorized == null -> backend = Backend.REVOKED
                authorized -> backend = if (usbExclusiveDelegate != null) Backend.USB else Backend.REVOKED
                commitAndroid -> backend = Backend.ANDROID
            }
        }
        if (backend == Backend.USB && authorized != true) {
            backend = Backend.REVOKED
            usbConfig = null
            runCatching { usbOutput?.release() }.onFailure { Log.w(TAG, "USB revocation cleanup uncertain", it) }
            usbOutput = null
        }
        // An Android renderer must be explicitly replaced for a new USB lease.
        if (backend == Backend.ANDROID && authorized != false) backend = Backend.REVOKED
        return backend
    }

    override fun getFormatSupport(
        formatConfig: AudioOutputProvider.FormatConfig,
    ): AudioOutputProvider.FormatSupport = when (chooseBackend(false)) {
        Backend.USB -> {
            val support = requireNotNull(usbExclusiveDelegate).getFormatSupport(formatConfig)
            if (chooseBackend(false) == Backend.USB) support else AudioOutputProvider.FormatSupport.UNSUPPORTED
        }
        Backend.REVOKED -> AudioOutputProvider.FormatSupport.UNSUPPORTED
        else -> {
            val support = super.getFormatSupport(formatConfig)
            when (chooseBackend(false)) {
                Backend.UNDECIDED, Backend.ANDROID -> support
                else -> AudioOutputProvider.FormatSupport.UNSUPPORTED
            }
        }
    }

    override fun getOutputConfig(
        formatConfig: AudioOutputProvider.FormatConfig,
    ): AudioOutputProvider.OutputConfig = when (chooseBackend(true)) {
        Backend.USB -> {
            val config = requireNotNull(usbExclusiveDelegate).getOutputConfig(formatConfig)
            if (chooseBackend(false) != Backend.USB) throw AudioOutputProvider.ConfigurationException("USB authority changed during negotiation")
            usbConfig = config
            config
        }
        Backend.ANDROID -> {
            val config = super.getOutputConfig(formatConfig)
            if (chooseBackend(false) != Backend.ANDROID)
                throw AudioOutputProvider.ConfigurationException("Android authority changed during negotiation")
            config
        }
        else -> throw AudioOutputProvider.ConfigurationException("Renderer backend unavailable; explicit rebuild required")
    }

    override fun getAudioOutput(config: AudioOutputProvider.OutputConfig): AudioOutput {
        val selected = chooseBackend(true)
        if (selected == Backend.REVOKED || selected == Backend.UNDECIDED) {
            throw AudioOutputProvider.InitializationException(IllegalStateException("Renderer backend unavailable"))
        }
        val generation = SignalTruthAudioRouteGenerationPolicy.nextProviderGeneration()
        onGenerationCreated(generation)
        if (chooseBackend(false) != selected) {
            throw AudioOutputProvider.InitializationException(IllegalStateException("Renderer authority changed"))
        }
        if (selected == Backend.USB) {
            if (usbOutputIssued || usbConfig !== config) throw AudioOutputProvider.InitializationException(
                IllegalStateException("Stale or duplicate USB configuration"))
            usbOutputIssued = true
            usbConfig = null
            val delegate = requireNotNull(usbExclusiveDelegate).getAudioOutput(config)
            // No fallback on callback revocation during native construction.
            if (chooseBackend(false) != Backend.USB) {
                delegate.release()
                throw AudioOutputProvider.InitializationException(IllegalStateException("USB authority revoked during creation"))
            }
            val observed = AuthorizedUsbOutput(delegate) { usbAuthorized() == true && !closed && backend == Backend.USB }
            usbOutput = observed
            return observed
        }

        if (!nativeOutputFence.begin(generation)) throw AudioOutputProvider.InitializationException(
            IllegalStateException("Native output frozen for an exclusive transition"))
        val guard = captureTier2Guard(generation)
        if ((guard == null && runCatching { requiresTier2Admission() }.getOrDefault(true)) ||
            guard?.canInitialize() == false) {
            guard?.fail()
            guard?.release() // delegate was never created
            nativeOutputFence.retire(generation)
            throw AudioOutputProvider.InitializationException(IllegalStateException("Tier2 output admission unavailable"))
        }
        // Reject the negotiated shape BEFORE opening native hardware, not just after.
        if (guard != null && !guard.permitsOutputConfig(config.sampleRate, config.encoding, config.channelMask,
                config.isOffload, config.isTunneling, config.usePlaybackParameters)) {
            guard.fail(); guard.release()
            nativeOutputFence.retire(generation)
            throw AudioOutputProvider.InitializationException(IllegalStateException("Tier2 output configuration incompatible"))
        }
        val delegateOutput = try { super.getAudioOutput(config) } catch (e: Exception) {
            guard?.fail()
            if (e is AudioOutputProvider.InitializationException) throw e
            throw AudioOutputProvider.InitializationException(e)
        }
        val platformTrack: AudioTrack? = (delegateOutput as? AudioTrackAudioOutput)?.audioTrack
        // Register before format validation: rejected outputs also release asynchronously.
        val observed = ObservedAndroidAudioOutput(
            delegateOutput, platformTrack, generation, routeObserver,
            signalTruthTracker, onAndroidTrackReleased, guard,
            backendCurrent = {
                chooseBackend(false) == Backend.ANDROID &&
                    (guard != null || !runCatching { requiresTier2Admission() }.getOrDefault(true))
            },
            onNativeClosed = { if (platformTrack != null) nativeOutputFence.retire(generation) },
        )
        try { observed.installReleaseObserver() } catch (e: Exception) {
            guard?.fail()
            runCatching { observed.release() }
            throw AudioOutputProvider.InitializationException(e)
        }
        if (chooseBackend(false) != Backend.ANDROID) {
            guard?.fail()
            observed.release()
            throw AudioOutputProvider.InitializationException(IllegalStateException("Android authority changed during creation"))
        }
        if (guard != null) {
            val accepted = runCatching {
                val f = platformTrack?.format ?: return@runCatching false
                guard.acceptFormat(platformTrack.state == AudioTrack.STATE_INITIALIZED,
                    platformTrack.sampleRate, f.encoding, f.channelMask, f.channelIndexMask)
            }.getOrDefault(false)
            if (!accepted) {
                guard.fail()
                runCatching { observed.release() }
                throw AudioOutputProvider.InitializationException(IllegalStateException("Tier2 AudioTrack rejected before playback"))
            }
        }
        // Authority may have changed while the native constructor was running.
        if (guard == null && runCatching { requiresTier2Admission() }.getOrDefault(true)) {
            observed.release()
            throw AudioOutputProvider.InitializationException(IllegalStateException("Tier2 admission required during creation"))
        }
        try {
            if (platformTrack != null) {
                onAndroidTrackCreated(platformTrack, generation)
                routeObserver?.attachAudioTrack(platformTrack, generation)
                signalTruthTracker?.onAudioTrackInitialized(
                    sampleRate = platformTrack.sampleRate,
                    channelCount = platformTrack.channelCount,
                    encoding = platformTrack.format.encoding,
                    generation = generation,
                )
            } else {
                Log.w(TAG, "AudioOutput no expuso AudioTrack nativo (gen=$generation); salida no verificada")
                signalTruthTracker?.onAudioTrackReleased(generation)
            }
        } catch (e: Exception) {
            guard?.fail()
            runCatching { observed.release() }
            throw AudioOutputProvider.InitializationException(e)
        }
        if (!observed.isCurrent()) {
            guard?.fail()
            observed.release()
            throw AudioOutputProvider.InitializationException(IllegalStateException("Android authority changed during registration"))
        }
        return observed
    }

    override fun addListener(listener: AudioOutputProvider.Listener) {
        super.addListener(listener)
        usbExclusiveDelegate?.takeUnless { it === defaultProvider }?.addListener(listener)
    }
    override fun removeListener(listener: AudioOutputProvider.Listener) {
        super.removeListener(listener)
        usbExclusiveDelegate?.takeUnless { it === defaultProvider }?.removeListener(listener)
    }
    override fun setClock(clock: androidx.media3.common.util.Clock) {
        super.setClock(clock)
        usbExclusiveDelegate?.takeUnless { it === defaultProvider }?.setClock(clock)
    }
    override fun release() {
        if (closed) return
        closed = true
        nativeOutputFence.dispose()
        backend = Backend.REVOKED
        usbConfig = null
        try { usbOutput?.release() } finally {
            usbOutput = null
            try { usbExclusiveDelegate?.takeUnless { it === defaultProvider }?.release() }
            finally { super.release() }
        }
    }

    /** Re-check the outer authority on the actual PCM consumer, not just at negotiation. */
    private class AuthorizedUsbOutput(delegate: AudioOutput, private val authorized: () -> Boolean) :
        ForwardingAudioOutput(delegate) {
        private val released = AtomicBoolean(false)
        private fun current(): Boolean = !released.get() && runCatching { authorized() }.getOrDefault(false)
        private fun requireCurrent() {
            if (!current()) {
                runCatching { release() }.onFailure { Log.w(TAG, "USB output cleanup uncertain", it) }
                throw AudioOutput.WriteException(-1, false)
            }
        }
        override fun play() {
            if (!current()) { release(); return }
            super.play()
            if (!current()) release()
        }
        override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
            requireCurrent()
            val accepted = super.write(buffer, encodedAccessUnitCount, presentationTimeUs)
            requireCurrent() // cannot undo already accepted bytes; report failure, never success
            return accepted
        }
        override fun release() {
            if (released.compareAndSet(false, true)) super.release()
        }
    }

    private class ObservedAndroidAudioOutput(
        private val delegate: AudioOutput,
        private val platformTrack: AudioTrack?,
        private val generation: Long,
        private val routeObserver: AudioRouteObserver?,
        private val signalTruthTracker: SignalTruthTracker?,
        private val onAndroidTrackReleased: (Long) -> Unit,
        private val tier2Guard: Wave2Tier2RendererGuard?,
        private val backendCurrent: () -> Boolean,
        private val onNativeClosed: () -> Unit,
    ) : ForwardingAudioOutput(delegate) {

        private val released = AtomicBoolean(false)
        private val releasing = AtomicBoolean(false)
        private val faulted = AtomicBoolean(false)
        private val nativeReleaseObserver = object : AudioOutput.Listener {
            override fun onPositionAdvancing(playoutStartSystemTimeMs: Long) = Unit
            override fun onOffloadDataRequest() = Unit
            override fun onOffloadPresentationEnded() = Unit
            override fun onUnderrun() = Unit
            override fun onReleased() {
                if (!releasing.get() || released.get()) return
                // Media3 sends this callback in finally, even if flush/release threw.
                val nativeClosed = platformTrack != null && runCatching {
                    platformTrack.state == AudioTrack.STATE_UNINITIALIZED
                }.getOrDefault(false)
                if ((platformTrack != null || tier2Guard != null) && !nativeClosed) {
                    tier2Guard?.fail()
                    return
                }
                if (!released.compareAndSet(false, true)) return
                tier2Guard?.release()
                if (nativeClosed) onNativeClosed()
                runCatching { onAndroidTrackReleased(generation) }
                runCatching { signalTruthTracker?.onAudioTrackReleased(generation) }
                runCatching { routeObserver?.detachAudioTrack(audioTrack = platformTrack, generation = generation) }
                runCatching { delegate.removeListener(this) }
            }
        }

        fun installReleaseObserver() { delegate.addListener(nativeReleaseObserver) }

        fun isCurrent(): Boolean = !faulted.get() && !releasing.get() && !released.get() &&
            runCatching { backendCurrent() && (tier2Guard?.isCurrent() != false) }.getOrDefault(false)

        private fun failCurrentOutput() {
            if (!faulted.compareAndSet(false, true)) return
            // Best effort stop queued PCM before scheduling HAL cleanup. A platform
            // failure here is not evidence that the hardware has become silent.
            tier2Guard?.fail()
            if (!released.get() && !releasing.get()) {
                runCatching { super.pause() }
                runCatching { super.flush() }
            }
        }

        override fun play() {
            if (!isCurrent()) {
                failCurrentOutput()
                return // write() reports the typed renderer failure; no unauthorized PCM
            }
            try { super.play() } catch (e: Exception) { if (tier2Guard != null) failCurrentOutput(); throw e }
            if (!isCurrent()) {
                failCurrentOutput()
                return // fail closed; Media3's next write observes the revoked gate
            }
            // Android only reports actual routing while playing. An initialized
            // track or preferred device is not proof. No additional AudioTrack
            // and no per-write Binder query. Null/ambiguous route fails closed.
            if (tier2Guard != null) {
                val routed = runCatching {
                    platformTrack?.let { track ->
                        if (android.os.Build.VERSION.SDK_INT >= 36) track.routedDevices.singleOrNull()
                        else track.routedDevice
                    }
                }.getOrNull()
                if (routed == null || !tier2Guard.acceptPlaybackRoute(routed.id, routed.address,
                        routed.type == android.media.AudioDeviceInfo.TYPE_USB_DEVICE ||
                            routed.type == android.media.AudioDeviceInfo.TYPE_USB_HEADSET)) {
                    failCurrentOutput()
                    return
                }
            }
            if (!released.get() && platformTrack != null) routeObserver?.onTrackPlaybackStateChanged(platformTrack, generation, true)
        }

        override fun write(buffer: ByteBuffer, encodedAccessUnitCount: Int, presentationTimeUs: Long): Boolean {
            if (!isCurrent()) {
                failCurrentOutput()
                throw AudioOutput.WriteException(-1, false)
            }
            val result = try { super.write(buffer, encodedAccessUnitCount, presentationTimeUs) }
            catch (e: Exception) { if (tier2Guard != null) failCurrentOutput(); throw e }
            if (!isCurrent()) {
                failCurrentOutput()
                // Bytes may already have been accepted; never claim that they were undone.
                throw AudioOutput.WriteException(-1, false)
            }
            return result
        }

        // HAL bit-perfect is not authorization to change amplitude, speed or effects.
        // Reject before forwarding; a later write cannot revive the same admission.
        private fun permitsUnmodifiedExclusive(allowed: Boolean): Boolean {
            if (!isCurrent() || (tier2Guard != null && !allowed)) {
                failCurrentOutput()
                return false // void Media3 control callbacks cannot report WriteException
            }
            return true
        }
        override fun setVolume(volume: Float) {
            if (!permitsUnmodifiedExclusive(volume == 1f)) return
            super.setVolume(volume)
        }
        override fun setPlaybackParameters(playbackParams: PlaybackParameters) {
            if (!permitsUnmodifiedExclusive(playbackParams == PlaybackParameters.DEFAULT)) return
            super.setPlaybackParameters(playbackParams)
        }
        override fun attachAuxEffect(effectId: Int) {
            if (!permitsUnmodifiedExclusive(effectId == 0)) return
            super.attachAuxEffect(effectId)
        }
        override fun setAuxEffectSendLevel(level: Float) {
            if (!permitsUnmodifiedExclusive(level == 0f)) return
            super.setAuxEffectSendLevel(level)
        }
        override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {
            if (!permitsUnmodifiedExclusive(delayInFrames == 0 && paddingInFrames == 0)) return
            super.setOffloadDelayPadding(delayInFrames, paddingInFrames)
        }

        override fun pause() {
            super.pause()
            if (!released.get() && platformTrack != null) routeObserver?.onTrackPlaybackStateChanged(platformTrack, generation, false)
        }

        override fun release() {
            if (released.get() || !releasing.compareAndSet(false, true)) return
            tier2Guard?.beginRelease()
            platformTrack?.let { track -> runCatching {
                routeObserver?.onTrackPlaybackStateChanged(track, generation, false)
            } }
            try {
                super.release()
            } catch (e: Exception) {
                // Unknown outcome: no second release attempt or lease cleanup on return.
                tier2Guard?.fail()
                throw e
            }
        }
    }
}
