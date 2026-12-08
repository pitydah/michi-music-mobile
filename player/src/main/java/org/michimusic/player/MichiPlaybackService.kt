package org.michimusic.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.michimusic.data.cache.ReplayGainDao

@OptIn(UnstableApi::class)
class MichiPlaybackService : MediaLibraryService() {

    private var mediaLibrarySession: MediaLibrarySession? = null
    private var player: ExoPlayer? = null
    private var playerController: PlayerController? = null
    private lateinit var replayGainProcessor: ReplayGainAudioProcessor
    private lateinit var stateStore: PlaybackStateStore
    private val saveScopeJob = Job()
    private val saveScope = CoroutineScope(Dispatchers.IO + saveScopeJob)
    private var saveJob: Job? = null
    private val transitionEpoch = PlaybackTransitionEpoch()
    private val serviceScopeJob = Job()
    private val serviceScope = CoroutineScope(Dispatchers.Main.immediate + serviceScopeJob)

    override fun onCreate() {
        super.onCreate()
        try {
            // Resolve the very same Koin singleton observed by the Compose UI, or initialize fallback for tests
            replayGainProcessor = PlayerDependencies.replayGainProcessor ?: ReplayGainAudioProcessor().also {
                PlayerDependencies.replayGainProcessor = it
            }
            stateStore = PlaybackStateStore(applicationContext)

            val mode = ReplayGainConfig.getMode()
            val preAmp = ReplayGainConfig.getPreAmp()
            replayGainProcessor.configure(mode, preAmp)

            // Explicit source peak-independent ceiling: never boost pre-RTP/PEQ above unity.
            replayGainProcessor.setUpstreamUnityProtection(true)
            val replayGainDao = PlayerDependencies.replayGainDao
            val headphoneStore = PlayerDependencies.headphoneProfileStore ?: HeadphoneProfileStore(this).also {
                PlayerDependencies.headphoneProfileStore = it
            }
            val headphonePeq = PlayerDependencies.headphonePeqProcessor ?: HeadphonePeqAudioProcessor().also {
                PlayerDependencies.headphonePeqProcessor = it
            }
            val audioEffects = PlayerDependencies.audioEffects
            val usbDacManager = PlayerDependencies.usbDacManager
            val rtpTap = RtpPcmAudioTap()
            PlayerDependencies.rtpPcmAudioTap = rtpTap

            val modeManager = PlayerDependencies.audioModeManager ?: AudioModeManager(
                context = this,
                audioEffects = audioEffects,
                replayGainProcessor = replayGainProcessor,
                usbDacManager = usbDacManager,
            ).also { PlayerDependencies.audioModeManager = it }

            val truthTracker = PlayerDependencies.signalTruthTracker ?: SignalTruthTracker(
                audioModeManager = modeManager,
                audioEffects = audioEffects,
                replayGainProcessor = replayGainProcessor,
                usbDacManager = usbDacManager,
                headphonePeq = headphonePeq,
                headphoneProfileStore = headphoneStore,
            ).also { PlayerDependencies.signalTruthTracker = it }

            truthTracker.clearPlayback(resetInstrumentation = true)
            modeManager.applyMode(modeManager.currentMode.value)
            // The route guard executes at every PCM buffer and revokes processing even if a
            // StateFlow collector has not yet processed a hotplug or controller handoff.
            val routeGate = HeadphonePeqAudioProcessor.RouteGate {
                val authority = PlayerDependencies.outputAuthority.value
                val state = headphoneStore.state.value
                authority.isLocal && authority.endpointId == "local_phone" &&
                    !rtpTap.isEnabled && headphonePeqEligible(
                        state, usbDacManager?.routeStatus?.value, modeManager.currentMode.value,
                    )
            }
            fun reconcileHeadphones() {
                val config = headphoneStore.state.value
                val allowed = routeGate.isAllowed()
                // Never stack the Android session EQ/BassBoost with the personal PCM PEQ.
                // The user preference survives; only the effective Android session is bypassed.
                audioEffects?.isBypassedByHeadphoneProfile = allowed
                headphonePeq.setProfile(if (allowed) config.bands else emptyList(), allowed, routeGate)
                truthTracker.recompute()
            }
            reconcileHeadphones()
            serviceScope.launch { headphoneStore.state.collect { reconcileHeadphones() } }
            serviceScope.launch { PlayerDependencies.outputAuthority.collect { reconcileHeadphones() } }

            // These collectors belong to the service lifetime, not a UI screen.
            serviceScope.launch {
                usbDacManager?.routeStatus?.collect {
                    modeManager.applyMode(modeManager.currentMode.value)
                    reconcileHeadphones()
                }
            }
            serviceScope.launch {
                modeManager.currentMode.collect { reconcileHeadphones() }
            }
            serviceScope.launch {
                audioEffects?.effectsState?.collect { state ->
                    // The DSP Studio preamp must affect the actual PCM path (also RTP),
                    // not merely its saved slider value. Transparent/AUTO bypass wins.
                    replayGainProcessor.setDspPreampDb(if (state.isEnabled) state.preampGainDb else 0f)
                    truthTracker.recompute()
                }
            }

            serviceScope.launch {
                rtpTap.currentFormat.collect { pcm ->
                    truthTracker.onPcmFormatDecoded(pcm)
                }
            }

            val controller = PlayerController(
                this,
                // ReplayGain -> RTP capture -> headphone PEQ local only -> AudioTrack.
                listOf(replayGainProcessor, rtpTap, headphonePeq),
                replayGainDao,
                audioEffects,
                usbDacManager,
                truthTracker,
            )
            val exoPlayer = controller.getExoPlayer()
            playerController = controller
            player = exoPlayer
            serviceScope.launch {
                while (serviceScopeJob.isActive) {
                    delay(1200L)
                    if (exoPlayer.isPlaying) truthTracker.recompute()
                }
            }

            val sharedCatalog = PlayerDependencies.localMediaRepository
            val libraryProvider = LibraryProvider(this, sharedCatalog ?: controller.getRepository(),
                currentLocalCatalog = { sharedCatalog?.playbackCatalogSnapshot() },
                requireIndexedAuthority = true,
                localReferenceCurrent = { snapshot -> sharedCatalog?.playbackCatalogReferenceCurrent(snapshot) == true },
                selectedFileReadable = { track -> ui9SelectedFileReadable(this, track) })
            val callback = MichiMediaLibrarySessionCallback(libraryProvider, stateStore, saveScope)

            setMediaNotificationProvider(DefaultMediaNotificationProvider(this))

            mediaLibrarySession = MediaLibrarySession.Builder(this, UI9SessionPlayer(exoPlayer, callback.externalQueueAuthority), callback)
                .setSessionActivity(
                    PendingIntent.getActivity(
                        this,
                        0,
                        packageManager?.getLaunchIntentForPackage(packageName),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                )
                .build()

            val localCommit = UI9LocalQueueCommit(exoPlayer, libraryProvider, callback.queueRequestEpoch)
            UI9LocalQueueTransport.attach(this, localCommit)
            val history = UI9ServiceHistory(serviceScope)
            val startupEpoch = callback.queueRequestEpoch.current()
            saveScope.launch {
                restorePlaybackState(libraryProvider, callback.queueRequestEpoch, startupEpoch)
            }

            exoPlayer.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) ||
                        events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) ||
                        events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED)) history.observe(player)
                }
                override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                    localCommit.observeTransition(mediaItem, reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                    val generation = transitionEpoch.advance()
                    val songId = mediaItem?.mediaId?.let { LibraryProvider.extractSongId(it) }
                    val expectedIdentity = mediaItem?.let(::savedTrackIdentity)
                    val expectedIndex = exoPlayer.currentMediaItemIndex
                    val expectedOccurrence = mediaItem?.let(::ui9Occurrence)
                    val expectedRevision = mediaItem?.let(::ui9ItemCatalogRevision)
                    val expectedIndexRevision = mediaItem?.let(::ui9ItemIndexRevision)
                    // A gapless transition may retain the same AudioTrack. Never carry
                    // previous source/decoder evidence, but preserve a still-active sink.
                    if (mediaItem != null) truthTracker.onMediaItemTransitionPending(songId?.toString())
                    else truthTracker.onTrackChanged(null)
                    truthTracker.setPlaybackActive(exoPlayer.isPlaying)
                    replayGainProcessor.onSongChanged(null)
                    truthTracker.recompute()
                    if (mediaItem != null && expectedIdentity != null && expectedOccurrence != null &&
                        expectedRevision != null && expectedIndexRevision != null) {
                        saveScope.launch {
                            val track = try {
                                libraryProvider.resolveVerifiedTrack(mediaItem)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                            // Apply track gain as soon as the lightweight DAO lookup finishes.
                            // Never wait for MediaMetadataRetriever to open/read the media file.
                            withContext(Dispatchers.Main) {
                                if (transitionEpoch.isCurrent(generation) &&
                                    exoPlayer.currentMediaItemIndex == expectedIndex &&
                                    exoPlayer.currentMediaItem?.mediaId == mediaItem.mediaId &&
                                    exoPlayer.currentMediaItem?.let(::savedTrackIdentity) == expectedIdentity &&
                                    exoPlayer.currentMediaItem?.let(::ui9Occurrence) == expectedOccurrence &&
                                    exoPlayer.currentMediaItem?.let(::ui9ItemCatalogRevision) == expectedRevision &&
                                    exoPlayer.currentMediaItem?.let(::ui9ItemIndexRevision) == expectedIndexRevision) {
                                    replayGainProcessor.onSongChanged(track)
                                    if (track != null) {
                                        truthTracker.onTrackFileMetadata(track, null)
                                        controller.refreshArtwork(track, exoPlayer.currentMediaItemIndex)
                                    }
                                    truthTracker.recompute()
                                }
                            }
                            // Only technical file metadata belongs to the slower IO pass.
                            // Capturing the resolved track keeps both facts and identity non-null
                            // without a redundant second null check on the same value.
                            val resolvedTrack = track
                            if (resolvedTrack != null) {
                                val fileFacts = CurrentSourceMetadata.read(this@MichiPlaybackService, resolvedTrack)
                                if (fileFacts != null) withContext(Dispatchers.Main) {
                                    if (transitionEpoch.isCurrent(generation) &&
                                        exoPlayer.currentMediaItemIndex == expectedIndex &&
                                        exoPlayer.currentMediaItem?.mediaId == mediaItem.mediaId &&
                                        exoPlayer.currentMediaItem?.let(::savedTrackIdentity) == expectedIdentity &&
                                        exoPlayer.currentMediaItem?.let(::ui9Occurrence) == expectedOccurrence &&
                                        exoPlayer.currentMediaItem?.let(::ui9ItemCatalogRevision) == expectedRevision &&
                                        exoPlayer.currentMediaItem?.let(::ui9ItemIndexRevision) == expectedIndexRevision) {
                                        truthTracker.onTrackFileMetadata(resolvedTrack, fileFacts)
                                        truthTracker.recompute()
                                    }
                                }
                            }
                        }
                    }
                    deferSave()
                }

                override fun onPlaybackStateChanged(state: Int) {
                    if (state == Player.STATE_READY) deferSave()
                    if (state == Player.STATE_ENDED || state == Player.STATE_IDLE) {
                        // Reject metadata loaded after the queue has stopped/ended.
                        transitionEpoch.advance()
                        replayGainProcessor.onSongChanged(null)
                        truthTracker.onPlaybackStopped()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    truthTracker.setPlaybackActive(isPlaying)
                    if (!isPlaying) deferSave()
                }

                override fun onPlayerError(error: PlaybackException) {
                    // Error is not a successful end of song. Preserve the selected
                    // occurrence and require an explicit retry or Next, including DAC errors.
                    // Run on the Player callback thread; never enqueue a later seek/play.
                    if (pauseOnCurrentPlaybackError(exoPlayer, error)) {
                        android.util.Log.w("MichiPlaybackService",
                            "Playback failed; awaiting explicit action, code=${error.errorCode}")
                    }
                }
            })
        } catch (e: Exception) {
            UI9LocalQueueTransport.detach(this)
            android.util.Log.e("MichiPlaybackService", "No se pudo iniciar servicio de audio", e)
            mediaLibrarySession?.release()
            mediaLibrarySession = null
            playerController?.release()
            playerController = null
            player = null
            stopSelf() // fail closed instead of keeping a broken service visible
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? {
        return mediaLibrarySession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveNow()
        val shouldStop = mediaLibrarySession?.player?.playWhenReady != true
        if (shouldStop) stopSelf()
    }

    override fun onDestroy() {
        UI9LocalQueueTransport.detach(this)
        transitionEpoch.advance() // invalidate in-flight metadata lookups
        saveNow()
        saveJob?.cancel()
        saveScopeJob.cancel()
        serviceScopeJob.cancel()
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        playerController?.release()
        playerController = null
        player = null
        PlayerDependencies.audioEffects?.isBypassedByHeadphoneProfile = false
        PlayerDependencies.stopPcmStreaming()
        PlayerDependencies.rtpPcmAudioTap = null
        PlayerDependencies.signalTruthTracker?.clearPlayback(resetInstrumentation = true)
        PlayerDependencies.replayGainProcessor?.onSongChanged(null)
        super.onDestroy()
    }

    private suspend fun restorePlaybackState(
        provider: LibraryProvider,
        requestEpoch: UI9QueueRequestEpoch,
        startupEpoch: Long,
    ) {
        if (!requestEpoch.isCurrent(startupEpoch)) return
        val saved = stateStore.restore()
        if (saved.mediaIds.isEmpty()) return
        val p = player ?: return
        val receipt = try {
            val resolved = provider.resolveSavedQueue(saved) ?: return
            provider.revalidateForCommit(resolved, saved.startIndex)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            android.util.Log.w("MichiPlaybackService", "Saved queue could not be verified")
            null
        } ?: return
        withContext(Dispatchers.Main) {
            // Never overwrite an already installed queue or active playback request.
            if (player !== p || p.mediaItemCount != 0 || p.playWhenReady) return@withContext
            requestEpoch.publishIfCurrent(startupEpoch) {
                if (!receipt.isCurrent()) return@publishIfCurrent
                p.setMediaItems(receipt.items, saved.startIndex, saved.positionMs)
                if (!requestEpoch.isCurrent(startupEpoch) || !receipt.isCurrent()) return@publishIfCurrent
                p.repeatMode = saved.repeatMode
                if (!requestEpoch.isCurrent(startupEpoch) || !receipt.isCurrent()) return@publishIfCurrent
                p.shuffleModeEnabled = saved.shuffleMode
                if (requestEpoch.isCurrent(startupEpoch) && receipt.isCurrent()) p.prepare()
            }
        }
    }

    private fun deferSave() {
        saveJob?.cancel()
        saveJob = saveScope.launch {
            delay(3000)
            // saveScope runs on Dispatchers.IO, but ExoPlayer/Player must only be touched from
            // its application thread (main). Reading the snapshot has to happen on Main; only
            // the actual persistence (SharedPreferences write) is left on this IO-scoped
            // coroutine. See snapshotState()/saveNow() below.
            val state = withContext(Dispatchers.Main) { snapshotState() } ?: return@launch
            stateStore.save(state)
        }
    }

    // Called directly from onTaskRemoved()/onDestroy(), both of which the Android framework
    // already invokes on the main thread - so this stays a plain synchronous read+persist
    // for them, with no dispatcher hop needed.
    private fun saveNow() {
        val state = snapshotState() ?: return
        stateStore.save(state)
    }

    // The only part of saving that touches the Player. Must always be called from the
    // player's application thread (main) - see the callers above for how each one guarantees
    // that.
    private fun snapshotState(): PlaybackStateStore.SavedState? {
        val p = player ?: return null
        val count = p.mediaItemCount
        if (count == 0) return null
        val items = (0 until count).map { p.getMediaItemAt(it) }
        val identities = items.mapNotNull(::savedTrackIdentity)
        val committed = ui9CommitIdentities(items)
        return PlaybackStateStore.SavedState(
            mediaIds = items.map { it.mediaId },
            startIndex = p.currentMediaItemIndex,
            positionMs = p.currentPosition,
            repeatMode = p.repeatMode,
            shuffleMode = p.shuffleModeEnabled,
            // Never persist a compressed identity vector: it would shift occurrences.
            identities = identities.takeIf { it.size == items.size }.orEmpty(),
            catalogRevisionKey = committed?.let { UI9CatalogRevision.process.privateStateKey() },
            catalogRevisions = committed?.map { it.catalogRevision }.orEmpty(),
            indexRevisions = committed?.map { it.indexRevision }.orEmpty(),
        )
    }
}
