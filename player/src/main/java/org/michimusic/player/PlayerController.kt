package org.michimusic.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.media.AudioDeviceInfo
import org.michimusic.core.models.Track
import org.michimusic.data.cache.ReplayGainDao
import org.michimusic.data.cache.ReplayGainEntity
import org.michimusic.data.repository.LocalMediaRepository
import java.io.File
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "PlayerController"

@OptIn(UnstableApi::class)
class PlayerController(
    private val context: Context,
    audioProcessors: List<AudioProcessor> = emptyList(),
    replayGainDao: ReplayGainDao? = null,
    private val audioEffects: MichiAudioEffects? = null,
    private val usbDacManager: UsbDacManager? = null,
    private val signalTruthTracker: SignalTruthTracker? = null,
) {

    private val controllerJob = SupervisorJob()
    private val controllerScope = CoroutineScope(controllerJob + Dispatchers.Main.immediate)
    private val artworkScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueGeneration = AtomicLong(0L)
    private val observedOccurrences = UI9OccurrenceLedger<UI9CommitIdentity>()
    private var installingEntries = emptyList<org.michimusic.core.models.QueueEntry>()

    private fun nextQueueGeneration(): Long = queueGeneration.incrementAndGet()

    private val repository = replayGainDao?.let { LocalMediaRepository(context, it) }
        ?: LocalMediaRepository(context, createNoopReplayGainDao())

    private val routeObserver = usbDacManager?.getAudioRouteObserver()

    internal data class AudioTrackRecord(
        val track: android.media.AudioTrack,
        val generation: Long,
        val configKey: String,
        val sampleRate: Int,
        val channelCount: Int,
        val encoding: Int,
        var isInitialized: Boolean = false,
        var isReleased: Boolean = false,
    )

    private var activeTrackGeneration: Long = 0L
    private val pendingGenerationsLock = Any()
    private val trackRecords = mutableListOf<AudioTrackRecord>()

    private fun configKey(config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig): String {
        return "${config.encoding}_${config.sampleRate}_${config.channelConfig}_${config.tunneling}_${config.offload}_${config.bufferSize}"
    }

    internal fun registerCreatedAudioTrack(track: android.media.AudioTrack, config: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig): Long {
        val record = synchronized(pendingGenerationsLock) {
            val next = ++activeTrackGeneration
            val rec = AudioTrackRecord(
                track = track,
                generation = next,
                configKey = configKey(config),
                sampleRate = config.sampleRate,
                channelCount = java.lang.Integer.bitCount(config.channelConfig),
                encoding = config.encoding,
            )
            trackRecords.add(rec)
            rec
        }
        routeObserver?.attachAudioTrack(track, record.generation)
        return record.generation
    }

    // media3 1.9 added the Context to this SAM. CameraX's camera-video pulls
    // media3-muxer 1.9+, which raises the whole media3 graph to 1.9 at runtime,
    // so the compiled shape has to match that version or the lambda is missing
    // the abstract method and audio playback dies with AbstractMethodError.
    private val audioTrackProvider = DefaultAudioSink.AudioTrackProvider { config, attr, sessionId, trackContext ->
        val track = DefaultAudioSink.AudioTrackProvider.DEFAULT.getAudioTrack(config, attr, sessionId, trackContext)
        registerCreatedAudioTrack(track, config)
        track
    }

    private val audioSink = try {
        val builder = DefaultAudioSink.Builder(context)
            .setAudioTrackProvider(audioTrackProvider)
        if (audioProcessors.isNotEmpty()) {
            builder.setAudioProcessors(audioProcessors.toTypedArray()).build()
        } else {
            builder.build()
        }
    } catch (e: Exception) {
        Log.w(TAG, "Custom AudioSink unavailable; PCM instrumentation will be degraded", e)
        signalTruthTracker?.markInstrumentationDegraded()
        DefaultAudioSink.Builder(context)
            .setAudioTrackProvider(audioTrackProvider)
            .build()
    }

    internal val audioRendererEventListener = object : androidx.media3.exoplayer.audio.AudioRendererEventListener {
        override fun onAudioInputFormatChanged(
            format: androidx.media3.common.Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            signalTruthTracker?.onDecoderInputFormat(format)
        }

        override fun onAudioTrackInitialized(audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            val key = configKey(audioTrackConfig)
            val record = synchronized(pendingGenerationsLock) {
                val rec = trackRecords.firstOrNull { it.configKey == key && !it.isInitialized && !it.isReleased }
                if (rec == null) {
                    // Cannot definitively correlate initialization callback to an expected instance;
                    // degrade instrumentation rather than adopting an ambiguous instance.
                    signalTruthTracker?.markInstrumentationDegraded()
                }
                rec?.isInitialized = true
                rec
            }
            val gen = record?.generation ?: activeTrackGeneration
            signalTruthTracker?.onAudioTrackInitialized(
                sampleRate = audioTrackConfig.sampleRate,
                channelCount = java.lang.Integer.bitCount(audioTrackConfig.channelConfig),
                encoding = audioTrackConfig.encoding,
                generation = gen,
            )
        }

        override fun onAudioTrackReleased(audioTrackConfig: androidx.media3.exoplayer.audio.AudioSink.AudioTrackConfig) {
            val key = configKey(audioTrackConfig)
            val record = synchronized(pendingGenerationsLock) {
                // Find uninitialized instance first (actual release in platform AudioTrack changes state to STATE_UNINITIALIZED)
                val byState = trackRecords.firstOrNull { rec ->
                    rec.configKey == key && !rec.isReleased &&
                        runCatching { rec.track.state == android.media.AudioTrack.STATE_UNINITIALIZED }.getOrDefault(false)
                }
                val matched = byState
                    ?: trackRecords.firstOrNull { rec -> rec.configKey == key && !rec.isReleased }

                if (matched == null) {
                    // Cannot correlate release callback unambiguously.
                    // Strictly NEVER detach an active AudioTrack based on an ambiguous inference.
                    signalTruthTracker?.markInstrumentationDegraded()
                    return@synchronized null
                }

                matched.isReleased = true
                if (trackRecords.size > 20) {
                    trackRecords.removeAll { it.isReleased }
                }
                matched
            }

            if (record != null) {
                signalTruthTracker?.onAudioTrackReleased(record.generation)
                routeObserver?.detachAudioTrack(audioTrack = record.track, generation = record.generation)
            }
        }
    }

    private val renderersFactory = RenderersFactory { handler, videoListener, audioListener, textOutput, metadataOutput ->
        try {
            arrayOf(
                MediaCodecAudioRenderer(
                    context,
                    MediaCodecSelector.DEFAULT,
                    handler,
                    audioRendererEventListener,
                    audioSink,
                ),
            )
        } catch (e: Exception) {
            Log.e(TAG, "Custom audio renderer unavailable; using the standard Media3 factory", e)
            signalTruthTracker?.markInstrumentationDegraded()
            DefaultRenderersFactory(context).createRenderers(
                handler, videoListener, audioListener, textOutput, metadataOutput,
            ).filter { it.trackType == C.TRACK_TYPE_AUDIO }.toTypedArray().also {
                check(it.isNotEmpty()) { "Media3 fallback did not supply an audio renderer" }
            }
        }
    }

    private val player: ExoPlayer = ExoPlayer.Builder(context, renderersFactory)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(),
            /* handleAudioFocus = */ true,
        )
        .setHandleAudioBecomingNoisy(true)
        .build()

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private var positionJob: Job? = null

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) return
                val manager = usbDacManager
                if (manager?.isRecoveryRequired == true) {
                    // Programmatic play and audio focus callbacks are not explicit consent.
                    Log.w(TAG, "USB desconectado: Play bloqueado hasta acción explícita en Michi")
                    player.pause()
                    return
                }
                val pendingSpeaker = manager?.speakerRecoveryPendingDeviceId
                if (pendingSpeaker != null) {
                    val native = manager.preferredDeviceFlow.value
                    if (!UsbHotplugResumePolicy.nativeSpeakerMatches(pendingSpeaker, native?.id, native?.type)) {
                        manager.failSpeakerRecovery()
                        player.pause()
                        return
                    }
                    try {
                        player.setPreferredAudioDevice(native)
                        manager.markSpeakerPreferenceRequested()
                    } catch (error: Exception) {
                        Log.w(TAG, "Error solicitando altavoz tras desconexión USB", error)
                        manager.failSpeakerRecovery()
                        player.pause()
                        return
                    }
                }
                if (UsbHotplugResumePolicy.needsPrepare(player.playbackState, player.mediaItemCount)) {
                    player.prepare() // preserve the current item and position
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                reconcilePlayerTimeline()
                val actual = player.isPlaying
                routeObserver?.onPlaybackStateChanged(actual)
                signalTruthTracker?.setPlaybackActive(actual)
                if (actual) startPositionUpdates() else stopPositionUpdates()
            }

            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                reconcilePlayerTimeline()
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                reconcilePlayerTimeline()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                reconcilePlayerTimeline()
                if (player.playbackState == Player.STATE_READY) {
                    routeObserver?.onPlaybackStateChanged(player.isPlaying)
                    if (player.audioSessionId != 0) audioEffects?.bindAudioSession(player.audioSessionId)
                } else if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) {
                    signalTruthTracker?.onPlaybackStopped()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                if (player.playerError !== error) return
                reconcilePlayerTimeline()
                stopPositionUpdates()
            }

            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                if (audioSessionId != 0) {
                    audioEffects?.bindAudioSession(audioSessionId)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                _state.value = _state.value.copy(repeatMode = repeatMode)
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                _state.value = _state.value.copy(shuffleMode = shuffleModeEnabled)
            }
        })

        if (player.audioSessionId != 0) {
            audioEffects?.bindAudioSession(player.audioSessionId)
        }

        if (usbDacManager != null) {
            usbDacManager.onUsbDisconnectedListener = {
                // Buffering with playWhenReady=true must also be paused before Android
                // switches the pending audio to the built-in speaker.
                if (player.playWhenReady) {
                    Log.i(TAG, "USB desconectado; pausando reproducción activa/pendiente")
                    pause()
                }
            }
            controllerScope.launch {
                usbDacManager.routeStatus.collect { route ->
                    val usbMismatch = usbRouteMismatchRequiresPause(
                        route,
                        setOf(AudioDeviceInfo.TYPE_USB_DEVICE,
                            AudioDeviceInfo.TYPE_USB_HEADSET,
                            AudioDeviceInfo.TYPE_USB_ACCESSORY),
                    )
                    val speakerMismatch = UsbHotplugResumePolicy.recoveredSpeakerMismatch(
                        route, usbDacManager.recoveredSpeakerDeviceId)
                    if (speakerMismatch) {
                        // Re-arm even while paused: a later Play must not inherit this route.
                        if (player.playWhenReady) player.pause()
                        usbDacManager.failSpeakerRecovery()
                    } else if (player.playWhenReady && usbMismatch) {
                        Log.w(TAG, "Ruta USB solicitada distinta a salida observada; pausando")
                        player.pause()
                    }
                }
            }
            controllerScope.launch {
                usbDacManager.preferredDeviceFlow.collect { preferredDevice ->
                    try {
                        player.setPreferredAudioDevice(preferredDevice)
                    } catch (e: Exception) {
                        Log.w(TAG, "Error aplicando dispositivo de audio en ExoPlayer", e)
                        val requestedId = usbDacManager.selectedDeviceId.value
                            ?: usbDacManager.dacState.value.deviceId.takeIf { it != 0 }
                        routeObserver?.onRoutingFailed(requestedId, RouteFailure.ROUTING_REJECTED)
                        if (requestedId == usbDacManager.recoveredSpeakerDeviceId) usbDacManager.failSpeakerRecovery()
                        if (player.playWhenReady && requestedId != null) player.pause()
                    }
                }
            }
        }
    }

    private fun startPositionUpdates() {
        stopPositionUpdates()
        positionJob = controllerScope.launch {
            while (isActive) {
                val live = _state.value
                val active = live.queueEntries.getOrNull(live.queueIndex)
                if (active != null && ui9EngineOccurrenceMatches(player, active, live.queueIndex, live.queueEntries.size)) {
                    _state.value = live.copy(position = player.currentPosition.coerceAtLeast(0L))
                } else reconcilePlayerTimeline()
                delay(250)
            }
        }
    }

    private fun stopPositionUpdates() {
        positionJob?.cancel()
        positionJob = null
    }

    @Suppress("unused")
    fun getRepository(): LocalMediaRepository = repository

    @Suppress("unused")
    fun getExoPlayer(): ExoPlayer = player

    private fun resolveUri(track: Track): Uri {
        val path = track.filepath
        return when {
            path.startsWith("content://") || path.startsWith("http://") || path.startsWith("https://") ->
                path.toUri()
            path.startsWith("/") -> Uri.fromFile(File(path))
            else -> path.toUri()
        }
    }

    private fun reconcilePlayerTimeline() {
        val snapshot = _state.value
        val observed = ui9EnginePresentation(player, snapshot.queueEntries + installingEntries, observedOccurrences)
        val error = player.playerError?.let { PlaybackErrorMapper.mapPlaybackError(it) }
        _state.value = if (observed == null) snapshot.copy(queue = emptyList(), queueEntries = emptyList(),
            queueIndex = -1, currentTrack = null, position = 0L, duration = 0L, isPlaying = false,
            playbackStatus = error ?: PlaybackStatus.Idle, lastError = error)
        else snapshot.copy(queue = observed.entries.map { it.track }, queueEntries = observed.entries,
            queueIndex = observed.index, currentTrack = observed.entries.getOrNull(observed.index)?.track,
            position = observed.position, duration = observed.duration, isPlaying = observed.playing,
            playbackStatus = observed.status, repeatMode = observed.repeat, shuffleMode = observed.shuffle,
            lastError = error)
    }

    fun playQueue(tracks: List<Track>, startIndex: Int = 0) {
        if (startIndex !in tracks.indices) return
        val generation = nextQueueGeneration()
        val entries = tracks.mapIndexed { idx, t -> org.michimusic.core.models.QueueEntry(track = t, position = idx) }
        val mediaItems = tracks.mapIndexed { index, track ->
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(resolveUri(track))
                .setRequestMetadata(ui9RequestMetadata(resolveUri(track).toString(), entries[index].entryId))
                .setMediaMetadata(PlaybackMediaMetadata.build(track))
                .build()
        }
        installingEntries = entries
        try {
            if (ui9InstallVerifiedQueue(player, entries, mediaItems, startIndex, 0L, true) {
                    queueGeneration.get() == generation
                }) enrichArtworkWindow(tracks, startIndex, generation)
        } finally {
            if (installingEntries === entries) installingEntries = emptyList()
            reconcilePlayerTimeline()
        }
    }

    /**
     * Enriches local/SAF/synced items with embedded artwork off the main thread.
     * The mediaId guard prevents a late cover from being applied to the next
     * song after a fast queue change.
     */
    private fun enrichArtworkWindow(tracks: List<Track>, center: Int, generation: Long) {
        if (tracks.isEmpty()) return
        val from = (center - 1).coerceAtLeast(0)
        val to = (center + 2).coerceAtMost(tracks.lastIndex)
        for (index in from..to) enrichArtworkAt(index, tracks[index], generation)
    }

    /** Refreshing a cover must not invalidate neighbours' in-flight requests.
     * Mutations of the actual queue increment queueGeneration separately. */
    fun refreshArtwork(track: Track, index: Int) {
        enrichArtworkAt(index, track, queueGeneration.get())
    }

    private fun enrichArtworkAt(index: Int, track: Track, generation: Long) {
        if (track.filepath.isBlank() || index !in 0 until player.mediaItemCount || queueGeneration.get() != generation) return
        val initial = player.getMediaItemAt(index)
        val expected = ui9CommitIdentities(listOf(initial))?.singleOrNull() ?: return
        if (ui9ObservedIdentity(initial) != ui9TrackIdentity(track) || !ui9CatalogRevisionMatches(track, initial) ||
            !ui9IndexRevisionMatches(track.playbackCatalogRevision, ui9ItemIndexRevision(initial)?.takeIf { it >= 0L })) return
        artworkScope.launch {
            val bytes = EmbeddedArtwork.load(context, track) ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                if (index !in 0 until player.mediaItemCount || queueGeneration.get() != generation) return@withContext
                val current = player.getMediaItemAt(index)
                if (ui9CommitIdentities(listOf(current))?.singleOrNull() != expected) return@withContext
                player.replaceMediaItem(index, current.buildUpon().setMediaMetadata(
                    current.mediaMetadata.buildUpon().setArtworkData(bytes,
                        androidx.media3.common.MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()).build())
            }
        }
    }

    private fun currentDirectSelection(): Boolean {
        val state = _state.value
        val active = state.queueEntries.getOrNull(state.queueIndex) ?: return false
        return ui9EngineOccurrenceMatches(player, active, state.queueIndex, state.queueEntries.size) &&
            ui9ExpectedEngineVector(player, state.queueEntries) != null
    }

    fun play() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.play()
        reconcilePlayerTimeline()
    }

    fun pause() {
        nextQueueGeneration()
        player.pause()
        reconcilePlayerTimeline()
    }

    fun skipNext() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.seekToNextMediaItem()
        reconcilePlayerTimeline()
    }

    fun skipPrevious() {
        if (!currentDirectSelection()) return
        nextQueueGeneration()
        player.seekToPreviousMediaItem()
        reconcilePlayerTimeline()
    }

    fun seekTo(position: Long) {
        val live = _state.value
        val active = live.queueEntries.getOrNull(live.queueIndex) ?: return
        if (position < 0L || !ui9EngineOccurrenceMatches(player, active, live.queueIndex, live.queueEntries.size)) return
        nextQueueGeneration()
        player.seekTo(position)
        reconcilePlayerTimeline()
    }

    fun addToQueue(track: Track) {
        insertDirect(track, next = false)
    }

    fun playNext(track: Track) {
        insertDirect(track, next = true)
    }

    private fun insertDirect(track: Track, next: Boolean) {
        val snapshot = _state.value
        val entries = snapshot.queueEntries
        if (ui9ExpectedEngineVector(player, entries) == null) return
        if (next && entries.isNotEmpty() && !currentDirectSelection()) return
        val index = if (next) (snapshot.queueIndex + 1).coerceIn(0, entries.size) else entries.size
        val entry = org.michimusic.core.models.QueueEntry(track = track, position = index)
        val item = MediaItem.Builder()
            .setMediaId(LibraryProvider.buildSongId(track.id))
            .setUri(resolveUri(track))
            .setRequestMetadata(ui9RequestMetadata(resolveUri(track).toString(), entry.entryId))
            .setMediaMetadata(PlaybackMediaMetadata.build(track))
            .build()
        if (!ui9EntryMatches(entry, item)) return
        val generation = nextQueueGeneration()
        val pending = listOf(entry)
        installingEntries = pending
        try {
            player.addMediaItem(index, item)
            if (queueGeneration.get() == generation) enrichArtworkAt(index, track, generation)
        } finally {
            if (installingEntries === pending) installingEntries = emptyList()
            reconcilePlayerTimeline()
        }
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val entries = _state.value.queueEntries
        if (fromIndex !in entries.indices || toIndex !in entries.indices || fromIndex == toIndex ||
            ui9ExpectedEngineVector(player, entries) == null) return
        nextQueueGeneration()
        player.moveMediaItem(fromIndex, toIndex)
        reconcilePlayerTimeline()
    }

    fun removeFromQueue(index: Int) {
        val entries = _state.value.queueEntries
        if (index !in entries.indices || ui9ExpectedEngineVector(player, entries) == null) return
        nextQueueGeneration()
        player.removeMediaItem(index)
        reconcilePlayerTimeline()
    }

    fun clearQueue() {
        val generation = nextQueueGeneration()
        installingEntries = emptyList()
        signalTruthTracker?.onPlaybackStopped()
        player.stop()
        if (queueGeneration.get() != generation) return
        player.clearMediaItems()
        reconcilePlayerTimeline()
    }

    fun setRepeatMode(mode: Int) {
        nextQueueGeneration()
        player.repeatMode = mode
        reconcilePlayerTimeline()
    }

    fun toggleShuffle() {
        nextQueueGeneration()
        player.shuffleModeEnabled = !player.shuffleModeEnabled
        reconcilePlayerTimeline()
    }

    fun release() {
        nextQueueGeneration()
        artworkScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        signalTruthTracker?.onPlaybackStopped()
        stopPositionUpdates()
        usbDacManager?.onUsbDisconnectedListener = null
        routeObserver?.detachAudioTrack()
        controllerJob.cancel()
        player.release()
        audioEffects?.release()
    }

    private companion object {
        fun createNoopReplayGainDao(): ReplayGainDao {
            return object : ReplayGainDao {
                override suspend fun getReplayGain(trackId: String) = null
                override suspend fun getAllReplayGains() = emptyList<ReplayGainEntity>()
                override suspend fun upsert(entity: ReplayGainEntity) {}
                override suspend fun upsertAll(entities: List<ReplayGainEntity>) {}
            }
        }
    }
}
