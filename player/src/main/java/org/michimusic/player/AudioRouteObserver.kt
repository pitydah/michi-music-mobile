package org.michimusic.player

import android.media.AudioDeviceInfo
import android.media.AudioRouting
import android.media.AudioTrack
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AudioRouteObserver"

/**
 * Observa la ruta física efectiva de audio del sistema/reproductor.
 * Evita la asunción de ruta confirmada cuando no hay verificación de bajo nivel.
 */
interface AudioRouteObserver {
    val routeStatus: StateFlow<AudioRouteStatus>
    fun onDeviceRequested(descriptor: OutputDescriptor?)
    fun onDeviceDetected(descriptor: OutputDescriptor?)
    fun onRoutingFailed(deviceId: Int?, failure: RouteFailure)
    // Implementations without an AudioTrack (e.g. fake test sources) may ignore playback transitions.
    fun onPlaybackStateChanged(isPlaying: Boolean) {}
    /** Events from a renderer instance must not mutate its successor. */
    fun onTrackPlaybackStateChanged(audioTrack: AudioTrack, generation: Long, isPlaying: Boolean) {}
    /** Check a collected observation against the currently attached instance, atomically. */
    fun isCurrentRouteObservation(status: AudioRouteStatus, generation: Long): Boolean = false
    data class SoftwarePcm(val trackGeneration: Long, val routeId: Int, val rate: Int, val encoding: Int,
        val channels: Int, val mask: Int, val indexMask: Int, val bufferFrames: Int, val capacityFrames: Int,
        val underruns: Int, val observedAtNanos: Long)
    data class SoftwarePcmInterval(val elapsedMs: Long, val additionalUnderruns: Int) {
        companion object {
            fun between(first: SoftwarePcm, second: SoftwarePcm): SoftwarePcmInterval? {
                if (first.observedAtNanos < 0L || second.observedAtNanos < first.observedAtNanos ||
                    first.underruns < 0 || second.underruns < first.underruns || first.trackGeneration <= 0L ||
                    first.copy(underruns = second.underruns, observedAtNanos = second.observedAtNanos) != second) return null
                val ns = second.observedAtNanos - first.observedAtNanos
                if (ns !in 500_000_000L..3_000_000_000L) return null
                return SoftwarePcmInterval(ns / 1_000_000L, second.underruns - first.underruns)
            }
        }
    }
    /** Blocking public getter reads: invoke only on a worker, never on Main or renderer. */
    fun inspectSoftwarePcm(status: AudioRouteStatus): SoftwarePcm? = null
    fun attachAudioTrack(audioTrack: AudioTrack, generation: Long = 0L)
    fun detachAudioTrack(audioTrack: AudioTrack? = null, generation: Long? = null)
    fun release()
}

// Process-scoped worker: no thread per AudioTrack/observer. Release revokes all
// pending work for that observer; the shared thread lives until process exit.
private object RouteObservationWorker {
    val handler: Handler by lazy {
        val thread = HandlerThread("Michi:AudioRouteObserver").apply { start() }
        Handler(thread.looper)
    }
}

class DefaultAudioRouteObserver : AudioRouteObserver {

    private val _routeStatus = MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice)
    override val routeStatus: StateFlow<AudioRouteStatus> = _routeStatus.asStateFlow()

    private val evidenceGate = PlaybackRouteEvidenceGate()
    private var currentRequestedDescriptor: OutputDescriptor? = null
    @Volatile private var observedAudioTrack: AudioTrack? = null
    internal val activeObservedAudioTrack: AudioTrack? get() = observedAudioTrack
    private var routingListener: AudioRouting.OnRoutingChangedListener? = null
    @Volatile private var currentTrackGeneration: Long = 0L
    /** Route attach/detach must be serialized: AudioTrack provider and renderer can race. */
    private val attachmentLock = Any()
    private var observationRevision = Any()
    private var playbackRequested = false
    private fun revokeObservation() { observationRevision = Any() }
    private fun invalidateCurrentRoute() {
        val prior = _routeStatus.value
        _routeStatus.value = when (prior) {
            is AudioRouteStatus.Confirmed -> AudioRouteStatus.LastObserved(prior.device, prior.observedAtMs)
            is AudioRouteStatus.RoutedElsewhere -> AudioRouteStatus.LastObserved(prior.actual, prior.observedAtMs)
            is AudioRouteStatus.Unknown -> AudioRouteStatus.Unknown("Sin observación de ruta vigente")
            else -> prior
        }
    }

    override fun onDeviceDetected(descriptor: OutputDescriptor?) {
        synchronized(attachmentLock) {
            if (descriptor == null) {
                revokeObservation()
                playbackRequested = false
                evidenceGate.onPlaybackChanged(false)
                _routeStatus.value = AudioRouteStatus.NoDevice
                currentRequestedDescriptor = null
                return
            }
            val current = _routeStatus.value
            // Never downgrade an actual observation or an error to mere detection.
            // A new user selection is handled separately by onDeviceRequested().
            if (current == AudioRouteStatus.NoDevice || current is AudioRouteStatus.Detected) {
                _routeStatus.value = AudioRouteStatus.Detected(descriptor)
            }
        }
    }

    override fun onDeviceRequested(descriptor: OutputDescriptor?) {
        synchronized(attachmentLock) {
            revokeObservation()
            currentRequestedDescriptor = descriptor
            if (descriptor == null) {
                // Releasing a preference does not prove which device is now playing.
                _routeStatus.value = AudioRouteStatus.NoDevice
                verifyRoutingIfPossible()
                return
            }
            _routeStatus.value = AudioRouteStatus.Requested(descriptor)
            verifyRoutingIfPossible()
        }
    }

    override fun onRoutingFailed(deviceId: Int?, failure: RouteFailure) {
        synchronized(attachmentLock) {
            revokeObservation()
            playbackRequested = false
            evidenceGate.onPlaybackChanged(false)
            _routeStatus.value = AudioRouteStatus.Failed(deviceId, failure)
        }
    }

    override fun isCurrentRouteObservation(status: AudioRouteStatus, generation: Long): Boolean =
        synchronized(attachmentLock) {
            observedAudioTrack != null && generation > 0L && generation == currentTrackGeneration &&
                _routeStatus.value === status && playbackRequested &&
                (status is AudioRouteStatus.Confirmed || status is AudioRouteStatus.RoutedElsewhere)
        }

    override fun inspectSoftwarePcm(status: AudioRouteStatus): AudioRouteObserver.SoftwarePcm? {
        val expected = when (status) {
            is AudioRouteStatus.Confirmed -> status.device
            is AudioRouteStatus.RoutedElsewhere -> status.actual
            else -> return null
        }
        val captured = synchronized(attachmentLock) {
            val track = observedAudioTrack ?: return null
            if (!playbackRequested || _routeStatus.value !== status || currentTrackGeneration <= 0L) return null
            Triple(track, currentTrackGeneration, observationRevision)
        }
        val (track, generation, revision) = captured
        fun current() = synchronized(attachmentLock) {
            observationRevision === revision && playbackRequested && _routeStatus.value === status &&
                observedAudioTrack === track && currentTrackGeneration == generation
        }
        fun read(): AudioRouteObserver.SoftwarePcm? {
            if (!current() || track.playState != AudioTrack.PLAYSTATE_PLAYING || track.state != AudioTrack.STATE_INITIALIZED) return null
            val routed = if (Build.VERSION.SDK_INT >= 36) track.routedDevices.singleOrNull() else track.routedDevice
            if (routed == null || routed.id != expected.androidDeviceId || routed.type != expected.androidType) return null
            val f = track.format
            // Compressed AudioTrack buffers use byte counts, not PCM frame counts.
            if (f.encoding !in setOf(2, 3, 4, 21, 22) || f.sampleRate <= 0 || f.channelCount <= 0) return null
            val size = track.bufferSizeInFrames; val capacity = track.bufferCapacityInFrames; val underruns = track.underrunCount
            if (size <= 0 || capacity < size || underruns < 0) return null
            return AudioRouteObserver.SoftwarePcm(generation, expected.androidDeviceId, f.sampleRate, f.encoding,
                f.channelCount, f.channelMask, f.channelIndexMask, size, capacity, underruns, System.nanoTime())
        }
        return try {
            val started = System.nanoTime()
            val first = read() ?: return null
            val second = read() ?: return null
            if (first.copy(underruns = second.underruns, observedAtNanos = second.observedAtNanos) != second ||
                second.underruns < first.underruns || second.observedAtNanos - started !in 0L..2_000_000_000L ||
                !current()) null else second
        } catch (_: RuntimeException) { null }
    }

    override fun onTrackPlaybackStateChanged(audioTrack: AudioTrack, generation: Long, isPlaying: Boolean) {
        synchronized(attachmentLock) {
            if (!SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(
                    currentTrackGeneration, generation, observedAudioTrack === audioTrack)) return
            onPlaybackStateChanged(isPlaying)
        }
    }

    override fun onPlaybackStateChanged(isPlaying: Boolean) {
        synchronized(attachmentLock) {
            revokeObservation()
            playbackRequested = isPlaying
            evidenceGate.onPlaybackChanged(isPlaying)
            if (isPlaying) {
                verifyRoutingIfPossible()
            } else {
                val previous = _routeStatus.value
                when (previous) {
                    is AudioRouteStatus.Confirmed -> _routeStatus.value = AudioRouteStatus.LastObserved(previous.device, previous.observedAtMs)
                    is AudioRouteStatus.RoutedElsewhere -> _routeStatus.value = AudioRouteStatus.LastObserved(previous.actual, previous.observedAtMs)
                    is AudioRouteStatus.Unknown -> _routeStatus.value = AudioRouteStatus.Unknown("Sin observación de ruta vigente")
                    else -> Unit
                }
            }
        }
    }

    override fun attachAudioTrack(audioTrack: AudioTrack, generation: Long) {
        synchronized(attachmentLock) {
            // A positive provider generation must never move backwards, even if an
            // earlier AudioTrackProvider call completes after the newer instance.
            val nextGen = if (generation > 0L) generation else currentTrackGeneration + 1L
            if (!SignalTruthAudioRouteGenerationPolicy.canAttach(
                    currentTrackGeneration, nextGen, observedAudioTrack === audioTrack)) return
            if (nextGen == currentTrackGeneration && observedAudioTrack === audioTrack) return
            currentTrackGeneration = nextGen
            detachInternal()
            val prior = _routeStatus.value
            _routeStatus.value = when (prior) {
                is AudioRouteStatus.Confirmed -> AudioRouteStatus.LastObserved(prior.device, prior.observedAtMs)
                is AudioRouteStatus.RoutedElsewhere -> AudioRouteStatus.LastObserved(prior.actual, prior.observedAtMs)
                is AudioRouteStatus.Unknown -> AudioRouteStatus.Unknown("Sin observación de ruta vigente")
                else -> prior
            }
            observedAudioTrack = audioTrack

            val listener = AudioRouting.OnRoutingChangedListener {
                synchronized(attachmentLock) {
                    if (SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(
                            currentTrackGeneration, nextGen, observedAudioTrack === audioTrack)) {
                        invalidateCurrentRoute() // revoke the old single/multi-route fact before a new Binder read
                        verifyRoutingIfPossible()
                    }
                }
            }
            routingListener = listener
            try {
                audioTrack.addOnRoutingChangedListener(listener, RouteObservationWorker.handler)
                // An initialized AudioTrack is not necessarily playing yet.
                verifyRoutingIfPossible()
            } catch (e: Exception) {
                Log.w(TAG, "Error registering OnRoutingChangedListener on AudioTrack", e)
                verifyRoutingIfPossible()
            }
        }
    }

    override fun detachAudioTrack(audioTrack: AudioTrack?, generation: Long?) {
        synchronized(attachmentLock) {
            // A late or future callback must not detach a different generation.
            if (audioTrack != null && observedAudioTrack !== audioTrack) return
            if (!SignalTruthAudioRouteGenerationPolicy.canDetach(currentTrackGeneration, generation)) return
            detachInternal()
            val prior = _routeStatus.value
            when (prior) {
                is AudioRouteStatus.Confirmed -> _routeStatus.value = AudioRouteStatus.LastObserved(prior.device, prior.observedAtMs)
                is AudioRouteStatus.RoutedElsewhere -> _routeStatus.value = AudioRouteStatus.LastObserved(prior.actual, prior.observedAtMs)
                is AudioRouteStatus.Unknown -> _routeStatus.value = AudioRouteStatus.Unknown("Sin observación de ruta vigente")
                else -> Unit
            }
        }
    }

    private fun detachInternal() {
        revokeObservation()
        val track = observedAudioTrack
        val listener = routingListener
        if (track != null && listener != null) {
            try {
                track.removeOnRoutingChangedListener(listener)
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering OnRoutingChangedListener", e)
            }
        }
        observedAudioTrack = null
        routingListener = null
    }

    private fun handleRoutedDevice(routedDevice: AudioDeviceInfo?) {
        val requested = currentRequestedDescriptor
        if (routedDevice == null) {
            if (requested != null) {
                _routeStatus.value = AudioRouteStatus.Unknown("AudioTrack routedDevice es nulo")
            }
            return
        }

        val observedDescriptor = OutputDescriptor(
            androidDeviceId = routedDevice.id,
            name = routedDevice.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Dispositivo ${routedDevice.id}",
            androidType = routedDevice.type,
            announcedSampleRates = routedDevice.sampleRates.toList(),
            announcedChannelCounts = routedDevice.channelCounts.toList(),
            announcedEncodings = routedDevice.encodings.toList(),
        )

        _routeStatus.value = classifyObservedAudioRoute(
            requested = requested,
            actual = observedDescriptor,
            observedAtMs = System.currentTimeMillis(),
        )
    }

    /** Called with attachmentLock held. Binder reads happen only on the worker;
     * no lock is held during the potentially blocking routedDevice lookup. */
    private fun verifyRoutingIfPossible() {
        val track = observedAudioTrack ?: return
        if (!playbackRequested) return
        val generation = currentTrackGeneration
        val token = Any().also { observationRevision = it }
        RouteObservationWorker.handler.post {
            fun current() = observationRevision === token && playbackRequested &&
                SignalTruthAudioRouteGenerationPolicy.callbackIsCurrent(
                    currentTrackGeneration, generation, observedAudioTrack === track)
            if (!synchronized(attachmentLock) { current() }) return@post
            val routed = runCatching {
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) null
                else if (Build.VERSION.SDK_INT >= 36) track.routedDevices.toList()
                else listOfNotNull(track.routedDevice)
            }.getOrNull()
            synchronized(attachmentLock) {
                if (!current()) return@synchronized
                if (routed != null && evidenceGate.isCurrent(track.playState == AudioTrack.PLAYSTATE_PLAYING)) {
                    when (routed.size) {
                        1 -> handleRoutedDevice(routed.single())
                        0 -> _routeStatus.value = AudioRouteStatus.Unknown("AudioTrack no informa un destino activo")
                        else -> _routeStatus.value = AudioRouteStatus.Unknown(
                            "Multiruta AudioTrack API 36: ${routed.size} destinos activos; no se atribuye una ruta única")
                    }
                } else {
                    val prior = _routeStatus.value
                    _routeStatus.value = when (prior) {
                        is AudioRouteStatus.Confirmed -> AudioRouteStatus.LastObserved(prior.device, prior.observedAtMs)
                        is AudioRouteStatus.RoutedElsewhere -> AudioRouteStatus.LastObserved(prior.actual, prior.observedAtMs)
                        else -> AudioRouteStatus.Unknown("No hay ruta AudioTrack actual confirmada")
                    }
                }
            }
        }
    }

    override fun release() {
        synchronized(attachmentLock) {
            revokeObservation()
            playbackRequested = false
            evidenceGate.reset()
            detachAudioTrack()
            _routeStatus.value = AudioRouteStatus.NoDevice
            currentRequestedDescriptor = null
        }
    }
}
