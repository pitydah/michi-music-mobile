package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Headphones
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.michimusic.data.repository.FavoritesRepository
import org.michimusic.mobile.ui.components.AddToPlaylistDialog
import org.michimusic.mobile.ui.components.TrackActionBottomSheet
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.koin.compose.koinInject
import org.michimusic.mobile.playback.EndpointType
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.SignalTruthReturnLease
import org.michimusic.mobile.playback.SignalTruthUiSnapshot
import org.michimusic.mobile.ui.components.AlbumArtView
import org.michimusic.mobile.ui.components.AeroArtworkEmphasis
import org.michimusic.mobile.ui.components.AeroArtworkMat
import org.michimusic.mobile.ui.components.AeroSignalRouteStrip
import org.michimusic.mobile.ui.motion.AeroTrackArtworkMotion
import org.michimusic.mobile.ui.motion.AeroTrackTitleMotion
import org.michimusic.mobile.ui.motion.aeroNowPlayingHeroEnter
import org.michimusic.mobile.ui.components.EqualizerDialog
import org.michimusic.mobile.ui.components.wave2.Wave2CueImportAction
import org.michimusic.mobile.ui.components.SignalTruthMobileSheet
import org.michimusic.mobile.ui.components.GradientProgressBar
import org.michimusic.mobile.ui.components.ProgressAppearance
import org.michimusic.mobile.ui.components.MichiControlBadge
import org.michimusic.mobile.ui.components.decodedPcmLabel
import org.michimusic.mobile.ui.components.QueueDialog
import org.michimusic.mobile.ui.components.rememberIndexedNowPlayingPeople
import org.michimusic.mobile.ui.components.coverStyleFor
import org.michimusic.mobile.ui.components.formatTimeSeconds
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.SurfaceObsidian
import org.michimusic.mobile.ui.theme.SurfaceContainerLowest
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.components.aeroFinishDrawing
import org.michimusic.mobile.ui.theme.aeroResolveMaterial
import org.michimusic.mobile.ui.theme.aeroMaterialStyle
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.SecondaryPurple
import org.michimusic.mobile.playback.SignalTruthResolver
import org.michimusic.mobile.playback.SignalTruthEvidencePolicy
import org.michimusic.mobile.playback.SignalTruthOwnerPolicy
import org.michimusic.player.AudioController
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import org.michimusic.mobile.ui.seeker.LocalWaveformDecoder
import org.michimusic.mobile.ui.seeker.waveformBarsPreviewVisible
import org.michimusic.mobile.ui.seeker.waveformLoadingDescription
import androidx.compose.runtime.rememberUpdatedState
import org.michimusic.mobile.ui.seeker.WaveformMeasuredPreview
import org.michimusic.mobile.ui.seeker.eligibleWaveformPath
import org.michimusic.mobile.ui.theme.AeroSeekerStyle
import org.michimusic.mobile.ui.theme.aeroSeekerVisibleFallback

/** Never let a previous track's frame or an in-flight decode masquerade as "unavailable". */
private data class SeekerWaveformState(
    val key: String,
    val amplitudes: List<Float>?,
    val settled: Boolean,
    val measuredBars: WaveformMeasuredPreview? = null,
)

/** Tracks discrete transport binding changes without snapshot writes on ticks. */
private class DiscreteTransportRevision(var key: Any? = null, var rev: Long = 0L)

private fun cycleSleepTimer(current: Long): Long = when {
    current <= 0L -> 15 * 60_000L
    current <= 15 * 60_000L -> 30 * 60_000L
    current <= 30 * 60_000L -> 60 * 60_000L
    else -> 0L
}


@Composable
fun NowPlayingScreen(
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val sessionManager: PlaybackSessionManager = koinInject()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val controlPreviews by sessionManager.controlPreviews.collectAsStateWithLifecycle()
    val audioController: AudioController = koinInject()
    val favoritesRepo: FavoritesRepository = koinInject()
    val rootAuthority: org.michimusic.mobile.library.MusicRootAuthority = koinInject()
    val coroutineScope = rememberCoroutineScope()
    val favoriteIds by favoritesRepo.observeFavoriteTrackIds().collectAsStateWithLifecycle(initialValue = emptySet())
    val playerState by audioController.state.collectAsStateWithLifecycle()

    val nowPlayingLifecycle = LocalLifecycleOwner.current.lifecycle
    val nowPlayingView = LocalView.current
    fun mayInteract(): Boolean =
        nowPlayingLifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
            nowPlayingView.isAttachedToWindow &&
            nowPlayingView.hasWindowFocus()

    // One coherent owner capture supplies metadata, capabilities, binding and
    // musical time. The other flows remain auxiliary UI data only.
    val captureState = remember(sessionManager) {
        mutableStateOf(sessionManager.ui9CapturePlaybackPresentation())
    }
    val capture = captureState.value
    LaunchedEffect(sessionManager, audioController, nowPlayingLifecycle) {
        nowPlayingLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            captureState.value = sessionManager.ui9CapturePlaybackPresentation()
            coroutineScope {
                launch {
                    sessionManager.sessionState.collect {
                        captureState.value = sessionManager.ui9CapturePlaybackPresentation()
                    }
                }
                launch {
                    audioController.state.collect {
                        captureState.value = sessionManager.ui9CapturePlaybackPresentation()
                    }
                }
                launch {
                    audioController.selectionPending.collect {
                        captureState.value = sessionManager.ui9CapturePlaybackPresentation()
                    }
                }
                launch {
                    sessionManager.presentationInvalidation.collect {
                        captureState.value = sessionManager.ui9CapturePlaybackPresentation()
                    }
                }
            }
        }
    }
    val presentation = capture.presentation
    val transportTarget = if (capture.coherent) {
        org.michimusic.mobile.playback.ui9TransportTarget(capture.epoch, presentation)
    } else null
    val currentTrack = presentation.currentTrack
    val indexedNowPlayingPeople = rememberIndexedNowPlayingPeople(currentTrack, presentation.isRemoteActive)
    val activeEndpoint = presentation.endpoint
    val isPlaying = presentation.isPlaying
    var lastAccreditedTemporal by remember(sessionManager) {
        mutableStateOf<Pair<String, Pair<Long, Long>>?>(null)
    }
    LaunchedEffect(capture) {
        if (lastAccreditedTemporal != null && lastAccreditedTemporal?.first != capture.identityKey) {
            // Clear immediately on identity change so A -> B -> A never resurrects old A.
            lastAccreditedTemporal = null
        }
        if (capture.coherent && capture.temporalValid) {
            val pair = org.michimusic.mobile.playback.ui9AccreditedTemporalPair(
                capture.positionMs, capture.durationMs,
            )
            if (pair != null) lastAccreditedTemporal = capture.identityKey to pair
        }
    }
    val temporalReading = org.michimusic.mobile.playback.ui9TemporalReading(
        capture,
        lastAccreditedTemporal?.takeIf { it.first == capture.identityKey },
    )
    val timelineValid = temporalReading.positionKnown && temporalReading.durationKnown &&
        temporalReading.fraction != null && currentTrack != null
    val seekableDuration = timelineValid
    val safeDurationSeconds = if (timelineValid) {
        (temporalReading.durationMs ?: 0L) / 1000f
    } else 0f
    val safePositionSeconds = if (timelineValid) {
        (temporalReading.positionMs ?: 0L) / 1000f
    } else 0f
    val durationLabelSeconds = if (temporalReading.durationKnown) {
        (temporalReading.durationMs ?: 0L) / 1000f
    } else null
    val positionLabelSeconds = if (temporalReading.positionKnown) {
        (temporalReading.positionMs ?: 0L) / 1000f
    } else null
    val seekTarget = capture.seekTarget?.takeIf {
        capture.coherent && !capture.stale && temporalReading.durationKnown &&
            temporalReading.positionKnown && currentTrack != null
    }

    // UI5.11 visual data is neither a decoder in the playback chain nor Signal Truth.
    // A change of track/source/authority/style invalidates the previous visual frame
    // synchronously, avoiding a waveform from the preceding track during recomposition.
    val visualPrefs = LocalVisualPreferences.current
    val seekerStyle = visualPrefs.seekerStyle
    // Bars/Continuous share one PCM decode; switching the renderer never restarts analysis.
    val wantsWaveform = seekerStyle == AeroSeekerStyle.WAVEFORM_BARS ||
        seekerStyle == AeroSeekerStyle.WAVEFORM_CONTINUOUS
    val remoteHost = presentation.isRemoteActive && !presentation.isStreamReceiver
    val waveformKey = listOf(
        currentTrack?.id.orEmpty(), currentTrack?.sourceId.orEmpty(),
        currentTrack?.filepath.orEmpty(),
        currentTrack?.size.toString(), currentTrack?.duration.toString(),
        (temporalReading.durationMs ?: 0L).toString(),
        currentTrack?.source.toString(), remoteHost.toString(),
        wantsWaveform.toString(), visualPrefs.highContrast.toString(),
    ).joinToString(separator = "\u001f")
    val currentSeekerStyle by rememberUpdatedState(seekerStyle)
    val contextForWaveform = LocalContext.current.applicationContext
    val waveformSnapshot by produceState(
        initialValue = SeekerWaveformState("", null, settled = false),
        key1 = waveformKey,
    ) {
        value = SeekerWaveformState(waveformKey, null, settled = false)
        val track = currentTrack
        val amplitudes = if (track != null && seekableDuration && !visualPrefs.highContrast && wantsWaveform) {
            val path = eligibleWaveformPath(
                track.filepath,
                streamingSource = track.source == org.michimusic.core.models.TrackSource.STREAMING,
                remoteHost = remoteHost,
            )
            val durationMs = (track.duration.takeIf { it > 0 }
                ?: temporalReading.durationMs ?: 0L).takeIf { it > 0 } ?: 0L
            path?.takeIf { durationMs > 0 }?.let {
                // Keep one decode for both visual styles. The latest style changes
                // the presentation, not whether decoder emits real PCM receipts.
                LocalWaveformDecoder.load(contextForWaveform, it, durationMs,
                    onMeasured = { measured ->
                        if (currentSeekerStyle == AeroSeekerStyle.WAVEFORM_BARS &&
                            value.key == waveformKey && !value.settled) {
                            value = SeekerWaveformState(waveformKey, null,
                                settled = false, measuredBars = measured)
                        }
                    },
                )
            }
        } else null
        value = SeekerWaveformState(waveformKey, amplitudes, settled = true)
    }
    val waveformFresh = waveformSnapshot.key == waveformKey
    val seekerSamples = waveformSnapshot.amplitudes.takeIf { waveformFresh }
    val seekerMeasuredBars = waveformSnapshot.measuredBars.takeIf {
        waveformBarsPreviewVisible(
            seekerStyle, waveformFresh, waveformSnapshot.settled,
        )
    }
    val seekerFallbackNotice = if (wantsWaveform && seekableDuration &&
        !visualPrefs.highContrast && (!waveformFresh || !waveformSnapshot.settled)
    ) waveformLoadingDescription(seekerMeasuredBars != null) else aeroSeekerVisibleFallback(
        requested = seekerStyle,
        amplitudes = seekerSamples,
        highContrast = visualPrefs.highContrast,
        waveformSettled = waveformFresh && waveformSnapshot.settled,
    ).takeIf { seekableDuration }

    val isShuffle = presentation.shuffleMode == 1
    val repeatMode = presentation.repeatMode
    // This singleton is the same instance fed by the Media3 service.
    val signalTracker: org.michimusic.player.SignalTruthTracker = koinInject()
    val signalObservation by signalTracker.observation.collectAsStateWithLifecycle()
    val liveSignalOccurrence by org.michimusic.player.PlayerDependencies
        .playbackEvidenceOccurrence.collectAsStateWithLifecycle()
    var signalEvidenceNowMs by remember {
        mutableStateOf(android.os.SystemClock.elapsedRealtime())
    }
    // Expire receipts even when no new observation event arrives, without refreshing
    // any producer timestamp; the sheet receives this exact instant below.
    LaunchedEffect(nowPlayingLifecycle) {
        nowPlayingLifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                signalEvidenceNowMs = android.os.SystemClock.elapsedRealtime()
                delay(1000L)
            }
        }
    }

    var showQueueDialog by remember { mutableStateOf(false) }
    var showEqualizerDialog by remember { mutableStateOf(false) }
    var showAudioRouteDialog by remember { mutableStateOf(false) }
    var showSignalTruthDialog by remember { mutableStateOf(false) }
    var latestStSnapshot by remember { mutableStateOf(SignalTruthUiSnapshot()) }
    var signalTruthReturnLease by remember { mutableStateOf<SignalTruthReturnLease?>(null) }
    var pendingRestoreSnapshot by remember { mutableStateOf<SignalTruthUiSnapshot?>(null) }
    var showMichiControlMenu by remember { mutableStateOf(false) }
    var michiControlError by remember { mutableStateOf<String?>(null) }
    var trackMenu by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<UI9NowPlayingMenuIdentity>?>(null) }
    var playlistPicker by remember { mutableStateOf<org.michimusic.mobile.ui.components.UI9MenuLease<org.michimusic.core.models.Track>?>(null) }
    val menuIdentity = currentTrack?.let { track -> transportTarget?.let { UI9NowPlayingMenuIdentity(it, ui9RenderedTrackEvidence(track)) } }
    fun liveMenuIdentity(): UI9NowPlayingMenuIdentity? {
        val live = sessionManager.ui9CapturePlaybackPresentation()
        if (!live.coherent) return null
        val track = live.presentation.currentTrack ?: return null
        val target = org.michimusic.mobile.playback.ui9TransportTarget(live.epoch, live.presentation) ?: return null
        return UI9NowPlayingMenuIdentity(target, ui9RenderedTrackEvidence(track))
    }
    LaunchedEffect(capture.coherent, capture.epoch, activeEndpoint.id, currentTrack?.id, presentation.occurrenceId) {
        val lease = signalTruthReturnLease
        if (lease != null && !lease.isCompatibleWith(
                capture.coherent, capture.epoch, activeEndpoint.id, currentTrack?.id, presentation.occurrenceId,
            )) {
            signalTruthReturnLease = null
        }
    }
    androidx.compose.runtime.LaunchedEffect(menuIdentity, trackMenu) {
        val owner = trackMenu
        if (owner != null && owner.identity != liveMenuIdentity() && trackMenu === owner) trackMenu = null
    }
    val configuration = LocalConfiguration.current
    val meshEnabled = org.michimusic.mobile.ui.motion.aeroNowPlayingBackgroundMounted(
        visualPrefs,
    )
    val artworkSnapshot = org.michimusic.mobile.ui.motion.aeroTrackArtSnapshot(currentTrack)
    val visibleArtwork = remember(artworkSnapshot, meshEnabled, activeEndpoint.id, visualPrefs.highContrast) {
        artworkSnapshot?.takeIf { meshEnabled && !visualPrefs.highContrast &&
            org.michimusic.mobile.ui.motion.aeroVisiblePaletteSource(it.source, it.sourceId, it.coverId)
        }?.let { org.michimusic.mobile.ui.motion.AeroVisibleArtwork(it) }
    }
    // One shared policy for the capsule and technical inspector. Stream still
    // decodes locally; only a real remote host has no local decoder occurrence.
    val streamReceiver = SignalTruthEvidencePolicy.isMichiStream(
        presentation.isRemoteActive, activeEndpoint, presentation.isStreamReceiver)
    val signalRemoteHost = presentation.isRemoteActive && !streamReceiver
    val signalQueueEntryId = if (capture.coherent) capture.signalQueueEntryId else null
    // A receipt can be emitted between one-second clock ticks. Evaluation must
    // never run behind the producer clock and reject fresh evidence as INVALID_TIME.
    val signalEvaluationNowMs = org.michimusic.mobile.playback.SignalTruthSurfaceReader.evaluationNow(
        signalEvidenceNowMs, android.os.SystemClock.elapsedRealtime(),
    )
    val safeSignalObservation = org.michimusic.mobile.playback.SignalTruthSurfaceReader.read(
        observation = signalObservation,
        visibleTrackId = if (capture.coherent) currentTrack?.id?.toString() else null,
        visibleSourceId = if (capture.coherent) currentTrack?.sourceId else null,
        usesLocalDecoder = !signalRemoteHost,
        queueEntryId = signalQueueEntryId,
        liveOccurrence = liveSignalOccurrence,
        nowElapsedMs = signalEvaluationNowMs,
    )
    val decoded = safeSignalObservation.decodedFormat
    val pcmLabel = if (decoded != null && SignalTruthEvidencePolicy.hasTimedTechnicalFormat(
            decoded, safeSignalObservation.decodedObservedAtMs)) {
        decodedPcmLabel(decoded.sampleRate, decoded.bitDepth)
    } else null
    val fileSummary = org.michimusic.mobile.playback.SignalSourcePresentation.describe(
        if (signalRemoteHost) null else safeSignalObservation.sourceFormat,
        currentTrack,
    )
    val nextTrack = nextQueueTrack(
        queue = presentation.queue,
        queueIndex = presentation.queueIndex,
        repeatMode = presentation.repeatMode,
        shuffleEnabled = presentation.shuffleMode != 0,
    )
    val metadataTitle = currentTrack?.title ?: "Sin reproducción activa"
    val metadataArtist = indexedNowPlayingPeople?.artistsText
        ?: currentTrack?.artist ?: "Selecciona una canción"
    val showIndexedNotice = indexedNowPlayingPeople != null
    var favoritePending by remember(currentTrack?.id) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (visualPrefs.highContrast) Modifier.background(
                    Brush.verticalGradient(
                        org.michimusic.mobile.ui.theme.aeroGradientStops(
                            org.michimusic.mobile.ui.theme.AeroGradientRole.HeroToCanvas,
                            highContrast = true,
                        ),
                    ),
                ) else Modifier.background(SurfaceObsidian),
            )
            .testTag("now_playing_screen"),
    ) {
        // UI4.7: one ambient canvas driven by the current actual artwork.
        // Rendering lives behind album art and controls. No GL surface, blur,
        // continuous motion while paused, or fabricated Signal Truth evidence.
        // Obsidian mode and a disabled build flag never mount this sampler/receipt.
        if (meshEnabled) {
            org.michimusic.mobile.ui.motion.AeroDynamicMeshBackground(
                track = currentTrack,
                playing = isPlaying,
                visibleArtwork = visibleArtwork,
                modifier = Modifier.fillMaxSize(),
            )
        }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            val safeHeight = if (maxHeight.value.isFinite()) maxHeight
            else configuration.screenHeightDp.dp
            org.michimusic.mobile.ui.components.UI9NowPlayingAdaptiveLayout(
                safeHeight = safeHeight,
                trackId = currentTrack?.id,
                title = metadataTitle,
                artist = metadataArtist,
                showIndexedNotice = showIndexedNotice,
                scrollState = androidx.compose.foundation.rememberScrollState(),
                header = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MichiIconAction(
                            icon = Icons.Filled.ExpandMore,
                            contentDescription = "Colapsar reproductor",
                            onClick = onBack,
                            tint = PureWhite,
                            iconSize = 24.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "now_playing_close_button",
                        )

                        MichiControlBadge(
                            activeEndpoint = presentation.endpoint,
                            endpoints = sessionState.availableEndpoints,
                            currentTrackTitle = currentTrack?.title,
                            isPlaying = isPlaying,
                            expanded = showMichiControlMenu,
                            errorMessage = michiControlError,
                            previews = controlPreviews,
                            onToggle = {
                                michiControlError = null
                                showMichiControlMenu = !showMichiControlMenu
                                if (showMichiControlMenu) sessionManager.refreshControlPreviews()
                            },
                            onDismiss = { showMichiControlMenu = false },
                            onSelect = { endpoint ->
                                michiControlError = null
                                if (endpoint.isLocal) {
                                    // Control selection, NOT an implicit transfer of the remote queue.
                                    sessionManager.attachLocalControl()
                                    showMichiControlMenu = false
                                } else {
                                    // attachRemote does not send a handoff/play command.
                                    sessionManager.attachRemote(endpoint) { success, message ->
                                        if (success) showMichiControlMenu = false
                                        else michiControlError = message
                                    }
                                }
                            },
                        )
                    }
                },
                artwork = { side ->
                    org.michimusic.mobile.ui.components.UI9NowPlayingArtworkSlot(side) { frame ->
                        // Reuse the existing Aero frame: one shadow, one opaque metal lip,
                        // one inset. Never tint or obscure the original album-art bitmap.
                        AeroArtworkMat(
                            modifier = frame.aeroNowPlayingHeroEnter(currentTrack != null),
                            cornerRadius = 18.dp,
                            inset = 3.dp,
                            emphasis = AeroArtworkEmphasis.Hero,
                            showInnerBorder = false,
                        ) {
                            AeroTrackArtworkMotion(
                                track = currentTrack,
                                modifier = Modifier.fillMaxSize()
                                    .testTag("now_playing_album_art"),
                                cornerRadius = 18.dp,
                                borderWidth = 0.dp,
                                captureVisibleArtwork = meshEnabled && !visualPrefs.highContrast,
                                visibleArtwork = visibleArtwork,
                            )
                        }
                    }
                },
                favorite = {
                    val isFav = currentTrack?.let { favoriteIds.contains(it.id) } == true
                    MichiIconAction(
                        icon = if (isFav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = if (isFav) "Quitar de favoritos" else "Añadir a favoritos",
                        onClick = {
                            currentTrack?.let { track ->
                                if (!favoritePending) {
                                    favoritePending = true
                                    coroutineScope.launch {
                                        try {
                                            favoritesRepo.toggleFavorite(track.id)
                                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                            throw cancelled
                                        } catch (error: Exception) {
                                            android.util.Log.w("NowPlayingScreen", "Favorite update failed", error)
                                        } finally {
                                            favoritePending = false
                                        }
                                    }
                                }
                            }
                        },
                        enabled = currentTrack != null && !favoritePending,
                        tint = if (isFav) PrimaryPinkContainer else PureWhite.copy(alpha = 0.82f),
                        iconSize = 22.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                        testTag = "now_playing_favorite_button",
                    )
                },
                seeker = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        GradientProgressBar(
                            currentValue = safePositionSeconds,
                            maxValue = safeDurationSeconds,
                            gestureIdentity = seekTarget,
                            seekEnabled = seekTarget != null,
                            onSeek = { seekSec ->
                                if (mayInteract()) {
                                    seekTarget?.positionForSeconds(seekSec)?.let {
                                        sessionManager.seekToIfCurrent(seekTarget, it)
                                    }
                                }
                            },
                            trackHeight = 4.dp,
                            showThumb = true,
                            testTag = "now_playing_seeker",
                            appearance = ProgressAppearance.MICHI_AURORA,
                            aeroStyle = seekerStyle,
                            playing = isPlaying,
                            buffering = presentation.operationalState.kind == org.michimusic.mobile.playback.UI9OperationalKind.BUFFERING,
                            waveformAmplitudes = seekerSamples,
                            waveformBarsPreview = seekerMeasuredBars,
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        val timeLabelColor = if (temporalReading.stale) Color(0x80FFFFFF) else Color(0xCCFFFFFF)
                        val elapsedStateDesc = when {
                            temporalReading.stale && temporalReading.positionKnown ->
                                "Última posición conocida (desconectado)"
                            !temporalReading.positionKnown -> "Tiempo no disponible"
                            else -> "Posición actual"
                        }
                        val durationStateDesc = when {
                            temporalReading.stale && temporalReading.durationKnown ->
                                "Última duración conocida (desconectado)"
                            !temporalReading.durationKnown -> "Duración no disponible"
                            else -> "Duración total"
                        }
                        androidx.compose.runtime.CompositionLocalProvider(
                            androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().heightIn(min = 16.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = positionLabelSeconds?.let(::formatTimeSeconds) ?: "—:—",
                                    style = MichiTypography.microLabel,
                                    color = timeLabelColor,
                                    modifier = Modifier
                                        .semantics { stateDescription = elapsedStateDesc }
                                        .testTag("now_playing_elapsed"),
                                )
                                Text(
                                    text = durationLabelSeconds?.let(::formatTimeSeconds) ?: "—:—",
                                    style = MichiTypography.microLabel,
                                    color = timeLabelColor,
                                    modifier = Modifier
                                        .semantics { stateDescription = durationStateDesc }
                                        .testTag("now_playing_duration"),
                                )
                            }
                        }

                        seekerFallbackNotice?.let { notice ->
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = notice,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("now_playing_seeker_fallback"),
                                style = MichiTypography.microLabel,
                                color = Color(0x99FFFFFF),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                },
                transport = {
                    val revHolder = remember(sessionManager) { DiscreteTransportRevision() }
                    val transportCapabilities = org.michimusic.mobile.playback.ui9TransportCapabilities(
                        presentation, transportTarget,
                    )
                    val canPrevious = org.michimusic.mobile.playback.ui9TransportActionAuthorized(
                        presentation, transportTarget,
                        org.michimusic.mobile.playback.UI9TransportAction.PREVIOUS,
                    )
                    val canModes = org.michimusic.mobile.playback.ui9TransportActionAuthorized(
                        presentation, transportTarget,
                        org.michimusic.mobile.playback.UI9TransportAction.SHUFFLE,
                    )
                    val transportDiscreteKey = listOf(
                        transportTarget,
                        capture.identityKey,
                        isPlaying,
                        transportCapabilities.canPlayPause,
                        transportCapabilities.canNext,
                        canPrevious,
                        canModes,
                    )
                    if (revHolder.key != transportDiscreteKey) {
                        revHolder.key = transportDiscreteKey
                        revHolder.rev += 1L
                    }
                    val transportRevision = revHolder.rev
                    val boundTarget = transportTarget
                    val boundPlaying = isPlaying
                    val boundIdentityKey = capture.identityKey
                    fun mayDispatchTransport(): Boolean {
                        if (!mayInteract()) return false
                        val live = sessionManager.ui9CapturePlaybackPresentation()
                        if (!live.coherent) return false
                        val liveTarget = org.michimusic.mobile.playback.ui9TransportTarget(live.epoch, live.presentation)
                        return liveTarget == boundTarget &&
                            live.identityKey == boundIdentityKey &&
                            live.presentation.isPlaying == boundPlaying
                    }
                    androidx.compose.runtime.key(transportTarget) {
                        org.michimusic.mobile.ui.components.premium.MichiPlaybackControls(
                            state = org.michimusic.mobile.ui.components.premium.PlaybackControlUiState(
                                isPlaying = isPlaying,
                                canSkipPrevious = canPrevious,
                                canSkipNext = transportCapabilities.canNext,
                                canPlayPause = transportCapabilities.canPlayPause,
                                isShuffleEnabled = isShuffle,
                                repeatMode = repeatMode,
                                isLoading = presentation.transportLoading,
                            ),
                            onPlayPause = {
                                if (mayDispatchTransport()) {
                                    sessionManager.dispatchTransportIfCurrent(boundTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.PLAY_PAUSE, boundPlaying)
                                }
                            },
                            onSkipPrevious = {
                                if (mayDispatchTransport()) {
                                    sessionManager.dispatchTransportIfCurrent(boundTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.PREVIOUS)
                                }
                            },
                            onSkipNext = {
                                if (mayDispatchTransport()) {
                                    sessionManager.dispatchTransportIfCurrent(boundTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.NEXT)
                                }
                            },
                            onToggleShuffle = {
                                if (mayDispatchTransport()) {
                                    sessionManager.dispatchTransportIfCurrent(boundTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.SHUFFLE)
                                }
                            },
                            onCycleRepeat = {
                                if (mayDispatchTransport()) {
                                    sessionManager.dispatchTransportIfCurrent(boundTarget,
                                        org.michimusic.mobile.playback.UI9TransportAction.REPEAT)
                                }
                            },
                            playPauseTestTag = "now_playing_play_pause",
                            prevTestTag = "now_playing_prev",
                            nextTestTag = "now_playing_next",
                            shuffleTestTag = "now_playing_shuffle",
                            repeatTestTag = "now_playing_repeat",
                            modifier = Modifier.fillMaxWidth(),
                            modesEnabled = canModes,
                            gestureIdentity = boundTarget to transportRevision,
                        )
                    }
                },
                actions = {
                    org.michimusic.mobile.ui.components.UI9ReachActions(
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MichiIconAction(
                            icon = Icons.AutoMirrored.Filled.QueueMusic,
                            contentDescription = "Abrir cola",
                            onClick = { showQueueDialog = true },
                            tint = PureWhite.copy(alpha = 0.82f),
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "now_playing_queue_button",
                        )
                        MichiIconAction(
                            icon = Icons.Filled.Timer,
                            contentDescription = when {
                                // The sleep timer lives in the local player. Offering it while a remote
                                // host is playing would promise a stop that never reaches that device.
                                presentation.isRemoteActive -> "Temporizador no disponible con reproducción remota"
                                playerState.sleepTimerRemainingMs > 0L -> "Temporizador activo. Cambiar duración"
                                else -> "Activar temporizador"
                            },
                            onClick = {
                                val next = cycleSleepTimer(playerState.sleepTimerRemainingMs)
                                if (next <= 0L) audioController.cancelSleepTimer()
                                else audioController.setSleepTimer(next)
                            },
                            enabled = !presentation.isRemoteActive,
                            tint = when {
                                presentation.isRemoteActive -> OnSurfaceVariant
                                playerState.sleepTimerRemainingMs > 0L -> TertiaryCyan
                                else -> PureWhite.copy(alpha = .82f)
                            },
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "sleep_timer_button",
                        )
                        MichiIconAction(
                            icon = Icons.Filled.Equalizer,
                            contentDescription = "Abrir ecualizador",
                            onClick = { showEqualizerDialog = true },
                            tint = PureWhite.copy(alpha = 0.82f),
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "equalizer_button",
                        )
                        MichiIconAction(
                            icon = Icons.Filled.MoreVert,
                            contentDescription = if (currentTrack != null) "Más opciones de la canción" else "Sin canción seleccionada",
                            onClick = {
                                if (menuIdentity != null && liveMenuIdentity() == menuIdentity) {
                                    trackMenu = org.michimusic.mobile.ui.components.ui9OpenMenu(trackMenu, menuIdentity)
                                }
                            },
                            gestureIdentity = menuIdentity,
                            metadataFocusKey = if (currentTrack != null && menuIdentity != null)
                                org.michimusic.mobile.navigation.ui9MetadataFocusKey(currentTrack, menuIdentity) else null,
                            enabled = menuIdentity != null && playlistPicker == null,
                            tint = if (currentTrack != null) PureWhite.copy(alpha = 0.82f) else OnSurfaceVariant,
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "now_playing_more_button",
                        )
                        // Equivalent exit action within thumb reach; same guarded onBack.
                        MichiIconAction(
                            icon = Icons.Filled.ExpandMore,
                            contentDescription = "Colapsar reproductor desde los controles",
                            onClick = onBack,
                            tint = PureWhite.copy(alpha = 0.82f),
                            iconSize = 22.dp,
                            minTargetSize = MichiSpacing.minTouchTarget,
                            testTag = "now_playing_reach_close",
                        )
                    }
                },
                footer = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // The position comes from the player, so a song that appears twice in the queue keeps
                        // its own entry. Searching the queue by track id always finds the first one.
                        nextTrack?.let {
                            Text(
                                text = "Siguiente: ${it.title}",
                                style = MichiTypography.metadata,
                                color = Color(0xB3FFFFFF),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(0.9f),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                        }

                        val liveUsbManager = org.michimusic.player.PlayerDependencies.usbDacManager
                        val liveRouteStatus by (liveUsbManager?.routeStatus?.collectAsStateWithLifecycle()
                            ?: remember { mutableStateOf(org.michimusic.player.AudioRouteStatus.NoDevice) })
                        val liveOutputs by (liveUsbManager?.outputDevices?.collectAsStateWithLifecycle()
                            ?: remember { mutableStateOf(emptyList()) })
                        val liveSelectedId by (liveUsbManager?.selectedDeviceId?.collectAsStateWithLifecycle()
                            ?: remember { mutableStateOf(null) })
                        val liveDacInfo by (liveUsbManager?.dacState?.collectAsStateWithLifecycle()
                            ?: remember { mutableStateOf(org.michimusic.player.UsbDacInfo()) })
                        val liveRecovery by (liveUsbManager?.recoveryStateFlow?.collectAsStateWithLifecycle()
                            ?: remember { mutableStateOf(org.michimusic.player.UsbDacManager.UsbRecoveryUiState()) })
                        val sessionEpoch = sessionManager.currentSessionEpoch
                        val outputUiState = remember(
                            activeEndpoint.id, activeEndpoint.name, activeEndpoint.isLocal, sessionEpoch,
                            liveOutputs, liveSelectedId, liveRouteStatus, liveDacInfo, isPlaying,
                            liveRecovery,
                        ) {
                            org.michimusic.mobile.playback.AeroAudioOutputPresentation.build(
                                host = org.michimusic.mobile.playback.AeroHostIdentity(
                                    id = activeEndpoint.id,
                                    name = activeEndpoint.name,
                                    isLocal = activeEndpoint.isLocal,
                                    ownerEpoch = sessionEpoch,
                                ),
                                rawDevices = liveOutputs,
                                selectedDeviceId = liveSelectedId,
                                stagedRecoveryDeviceId = liveRecovery.stagedTarget?.id,
                                routeStatus = liveRouteStatus,
                                dacInfo = liveDacInfo,
                                mixerState = null,
                                isPlaying = isPlaying,
                                isRecoveryRequired = liveRecovery.isRecoveryRequired,
                                attachGeneration = liveRecovery.attachGeneration,
                                recoveryDestinationRemoved = liveRecovery.recoveryDestinationRemoved,
                            )
                        }
                        if (activeEndpoint.isLocal && liveRecovery.isRecoveryRequired) {
                            val recovery = outputUiState.recovery
                            org.michimusic.mobile.ui.components.AeroUsbRecoveryNoticeCard(
                                targetDisplayName = recovery?.targetDisplayName,
                                headline = recovery?.headline ?: "DAC USB desconectado",
                                detail = recovery?.detail ?: "Tu reproducción está en pausa.",
                                continueLabel = recovery?.continueLabel,
                                canContinue = recovery?.canContinue == true,
                                onContinue = {
                                    sessionManager.resumeAfterUsbRecovery(transportTarget)
                                },
                                modifier = Modifier.fillMaxWidth(0.95f).padding(bottom = 8.dp),
                            )
                        }
                        AeroSignalRouteStrip(
                            signalLabel = fileSummary ?: "Formato original no verificado",
                            signalDescription = if (pcmLabel != null)
                                "Decodificación interna: PCM $pcmLabel. No determina la calidad del archivo ni del DAC."
                            else "PCM interno no observado; la salida física no está verificada.",
                            destination = if (activeEndpoint.isLocal) outputUiState.compactPillLabel else presentation.endpointDescription,
                            onSignalClick = { showSignalTruthDialog = true },
                            onDestinationClick = { showAudioRouteDialog = true },
                            modifier = Modifier.testTag("m60_now_playing_signal_footer"),
                        )

                        presentation.transportNotice?.let { status ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = status,
                                style = MichiTypography.microLabel,
                                color = if (sessionState.lastSessionError != null) PrimaryPinkContainer else Color(0xB3FFFFFF),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth(0.9f).then(org.michimusic.mobile.ui.components.ui9LiveStatusModifier()),
                            )
                        }
                    }
                },
            )
        }

        // Dialogs
        fun restoreSignalTruthIfCompatible() {
            val lease = signalTruthReturnLease
            signalTruthReturnLease = null
            if (lease == null) return
            val live = sessionManager.ui9CapturePlaybackPresentation()
            if (lease.isCompatibleWith(
                    live.coherent,
                    live.epoch,
                    live.presentation.endpoint.id,
                    live.presentation.currentTrack?.id,
                    live.presentation.occurrenceId,
                )) {
                pendingRestoreSnapshot = lease.snapshot
                showSignalTruthDialog = true
            } else {
                pendingRestoreSnapshot = null
            }
        }
        if (showAudioRouteDialog) {
            org.michimusic.mobile.ui.components.AudioRouteDialog(
                onDismiss = {
                    showAudioRouteDialog = false
                    restoreSignalTruthIfCompatible()
                },
                onOpenSignalTruth = {
                    signalTruthReturnLease = null
                    showAudioRouteDialog = false
                    showSignalTruthDialog = true
                },
            )
        }

        if (showQueueDialog) {
            val remoteHost = presentation.isRemoteActive && !presentation.isStreamReceiver
            val stamp = remember(presentation.queue, presentation.endpoint.id, remoteHost,
                playerState.queueEntries, sessionState.ui9QueueRevision, sessionManager.currentSessionEpoch) {
                org.michimusic.mobile.playback.ui9QueueActionStamp(sessionManager.currentSessionEpoch,
                    presentation.endpoint.id, remoteHost, presentation.queue,
                    if (remoteHost) emptyList() else org.michimusic.mobile.playback.ui9LocalEntryIds(
                        presentation.queue, playerState.queueEntries), sessionState.ui9QueueRevision)
            }
            // Recreate the contact scope when its queue owner changes, not for position ticks.
            androidx.compose.runtime.key(stamp) {
                QueueDialog(
                    queue = presentation.queue,
                    currentTrack = currentTrack,
                    currentIndex = presentation.queueIndex,
                    onTrackSelect = { index -> sessionManager.skipToQueueIndexIfCurrent(index, stamp) },
                    onDismiss = { showQueueDialog = false },
                )
            }
        }

        if (showEqualizerDialog) {
            EqualizerDialog(onDismiss = {
                showEqualizerDialog = false
                restoreSignalTruthIfCompatible()
            })
        }

        if (showSignalTruthDialog) {
            SignalTruthMobileSheet(
                observation = signalObservation,
                activeEndpoint = activeEndpoint,
                currentTrack = currentTrack,
                isRemote = presentation.isRemoteActive,
                streamSelectedBySession = presentation.isStreamReceiver,
                queueEntryId = signalQueueEntryId,
                evidenceNowMsOverride = signalEvaluationNowMs,
                playbackActive = presentation.isPlaying && capture.coherent && !capture.stale &&
                    !presentation.transportLoading,
                initialSnapshot = pendingRestoreSnapshot,
                onUiSnapshotChanged = { latestStSnapshot = it },
                // Only one sheet/dialog at a time. Reuse canonical editors rather than
                // displaying a second modal over the live Signal Truth inspector.
                onOpenEqualizer = {
                    signalTruthReturnLease = if (capture.coherent) {
                        SignalTruthReturnLease(
                            epoch = capture.epoch,
                            endpointId = activeEndpoint.id,
                            trackId = currentTrack?.id,
                            occurrenceId = presentation.occurrenceId,
                            snapshot = latestStSnapshot,
                        )
                    } else null
                    showSignalTruthDialog = false
                    showEqualizerDialog = true
                },
                onOpenOutputRoutes = {
                    signalTruthReturnLease = if (capture.coherent) {
                        SignalTruthReturnLease(
                            epoch = capture.epoch,
                            endpointId = activeEndpoint.id,
                            trackId = currentTrack?.id,
                            occurrenceId = presentation.occurrenceId,
                            snapshot = latestStSnapshot,
                        )
                    } else null
                    showSignalTruthDialog = false
                    showAudioRouteDialog = true
                },
                onDismiss = {
                    pendingRestoreSnapshot = null
                    signalTruthReturnLease = null
                    showSignalTruthDialog = false
                },
            )
        }

        // Keep one CUE picker host even after the track action sheet closes.
        var cueImportRequestSerial by remember { mutableStateOf(0L) }
        trackMenu?.takeIf { it.identity == menuIdentity }?.let { owner ->
            val track = currentTrack ?: return@let
            fun current() = trackMenu === owner && liveMenuIdentity() == owner.identity
            androidx.compose.runtime.key(owner) {
                TrackActionBottomSheet(
                    track = track,
                    isFavorite = favoriteIds.contains(track.id),
                    owner = owner,
                    isCurrentOwner = ::current,
                    onDismiss = { if (trackMenu === owner) trackMenu = null },
                    onPlayNow = { if (current()) sessionManager.playNow(track) },
                    onPlayNext = { if (current()) sessionManager.playNext(track) },
                    onAddToQueue = { if (current()) sessionManager.addToQueue(track) },
                    onAddToPlaylist = {
                        if (current() && playlistPicker == null) {
                            playlistPicker = org.michimusic.mobile.ui.components.UI9MenuLease(track)
                        }
                    },
                    // The existing hide repository verifies exact URI/fingerprint; the
                    // modal owner must also remain current until the call is admitted.
                    onHideFromLibrary = if (!presentation.isRemoteActive &&
                        (track.id.startsWith("local_") || track.id.startsWith("safroot_"))) ({
                        if (!current()) org.michimusic.data.repository.LocalVisibilityResult.Rejected("La canción actual cambió; abre nuevamente el menú.")
                        else rootAuthority.hideLocalTrack(track.id, track.filepath,
                            org.michimusic.data.repository.libraryVisibilityFingerprint(track))
                    }) else null,
                    onToggleFavorite = {
                        if (current()) coroutineScope.launch { favoritesRepo.toggleFavorite(track.id) }
                    },
                    onViewSignalTruth = { if (current()) showSignalTruthDialog = true },
                    onImportCue = if (current() && !presentation.isRemoteActive &&
                        !presentation.isStreamReceiver && presentation.endpoint.isLocal &&
                        track.source == org.michimusic.core.models.TrackSource.LOCAL &&
                        !track.id.startsWith("cue-v1-") &&
                        track.duration in 1L..86_400_000L &&
                        org.michimusic.player.wave2.Wave2CueSessionReceipt.allowedLocalPath(track.filepath)) ({
                        cueImportRequestSerial += 1L
                    }) else null,
                )
            }
        }

        // CUE picker/preview is independent of the contextual sheet, which
        // closes before opening SAF. No two visible Michi modals are stacked.
        Wave2CueImportAction(
            currentTrack = currentTrack,
            localPlaybackEligible = !presentation.isRemoteActive &&
                !sessionManager.isStreamReceiver && presentation.endpoint.isLocal,
            manager = sessionManager,
            queueTracks = presentation.queue,
            launchRequestId = cueImportRequestSerial,
            showLaunchButton = false,
        )

        playlistPicker?.let { owner ->
            androidx.compose.runtime.key(owner) {
                AddToPlaylistDialog(tracks = listOf(owner.identity), owner = owner,
                    isCurrentOwner = { playlistPicker === owner },
                    onDismiss = { if (playlistPicker === owner) playlistPicker = null })
            }
        }
    }
}

@Composable
private fun SignalTruthRow(
    label: String,
    tag: String,
    tagColor: Color,
    value: String,
    note: String?,
    modifier: Modifier = Modifier,
) {
    // No per-layer surface: the row lives on the sheet itself and a hairline
    // separates one layer from the next, per the Signal Truth contract.
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = OnSurfaceVariant,
                style = MichiTypography.metadata,
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = tagColor.copy(alpha = 0.10f),
                border = androidx.compose.foundation.BorderStroke(
                    0.65.dp, tagColor.copy(alpha = 0.42f)),
            ) {
                Text(
                    text = tag,
                    color = tagColor,
                    style = MichiTypography.microLabel,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
        Text(
            text = value,
            color = PureWhite,
            style = MichiTypography.sectionTitle.copy(fontSize = 17.sp),
            fontWeight = FontWeight.Bold,
        )
        note?.let {
            Text(
                text = it,
                color = OnSurfaceVariant,
                style = MichiTypography.microLabel,
            )
        }
    }
}

@Composable
private fun SignalTruthDialog(
    observation: org.michimusic.core.models.AudioSignalObservation,
    activeEndpoint: org.michimusic.mobile.playback.PlaybackEndpoint,
    currentTrack: org.michimusic.core.models.Track?,
    isRemote: Boolean,
    onDismiss: () -> Unit,
) {
    val visual = LocalVisualPreferences.current
    val floating = aeroMaterialStyle(AeroSurfaceRole.Floating, visual.highContrast)
    val smokedMaterial = aeroResolveMaterial(
        role = AeroSurfaceRole.Floating,
        requestedFinish = AeroFinish.Smoked,
        profile = visual.appearanceProfile,
        highContrast = visual.highContrast,
        microtexturesEnabled = visual.microtexturesEnabled,
    )
    val provenanceItems = remember(observation, activeEndpoint, currentTrack, isRemote) {
        SignalTruthResolver.resolveProvenance(
            observation = observation,
            activeEndpoint = activeEndpoint,
            currentTrack = currentTrack,
            isRemote = isRemote,
        )
    }

    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
        // Floating + Smoked, as the plan requires: one static top light, hairline edge,
        // no blur and no per-frame work behind the text.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .clip(RoundedCornerShape(26.dp))
                .background(floating.fill)
                .aeroFinishDrawing(
                    smokedMaterial.finish,
                    smokedMaterial.spec.copy(grainAlpha = 0f),
                    null,
                    RoundedCornerShape(26.dp),
                )
                .border(floating.borderWidth, floating.outline, RoundedCornerShape(26.dp)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 580.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Signal Truth",
                            color = PureWhite,
                            style = MichiTypography.sectionTitle,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Procedencia de la señal",
                            color = OnSurfaceVariant,
                            style = MichiTypography.metadata,
                        )
                    }
                    MichiIconAction(
                        icon = Icons.Filled.Close,
                        contentDescription = "Cerrar detalles de señal",
                        onClick = onDismiss,
                        tint = OnSurfaceVariant,
                        iconSize = 20.dp,
                        minTargetSize = MichiSpacing.minTouchTarget,
                    )
                }

                HorizontalDivider(color = GlassBorderLow)

                // The plan asks for a technical list, not a stack of cards: every layer
                // shares the sheet surface and a hairline separates them. Evidence stays
                // a chip, and CONFIGURED reads neutral-violet instead of plain grey.
                provenanceItems.forEachIndexed { index, item ->
                    val (tagText, tagColor) = when (item.evidenceType) {
                        org.michimusic.core.models.SignalEvidenceType.OBSERVED -> "Observado" to TertiaryCyan
                        org.michimusic.core.models.SignalEvidenceType.DECLARED -> "Declarado" to OnSurfaceVariant
                        org.michimusic.core.models.SignalEvidenceType.CONFIGURED -> "Configurado" to SecondaryPurple
                        org.michimusic.core.models.SignalEvidenceType.UNKNOWN -> "Desconocido" to Color(0xFFE5A93C)
                    }
                    if (index > 0) {
                        HorizontalDivider(
                            color = GlassBorderLow.copy(alpha = 0.55f),
                            thickness = 0.5.dp,
                        )
                    }
                    SignalTruthRow(
                        label = item.label,
                        tag = tagText,
                        tagColor = tagColor,
                        value = item.value,
                        // Provenance notes are part of Signal Truth, not hidden model data.
                        note = item.confidenceNote?.takeIf { it.isNotBlank() },
                    )
                }

                Spacer(Modifier.height(4.dp))

                // The physical-device card already carries this note as its confidenceNote.
                // Printing it a second time here duplicated the same sentence in the sheet.
                if (provenanceItems.none { it.layer == org.michimusic.core.models.SignalLayer.PHYSICAL_DEVICE }) {
                    Text(
                        text = "Los metadatos no certifican la salida física.",
                        color = OnSurfaceVariant,
                        style = MichiTypography.microLabel,
                    )
                }

                if (isRemote) {
                    val isStream = !activeEndpoint.isLocal &&
                        (activeEndpoint.type == EndpointType.STREAM_RECEIVER || activeEndpoint.capabilities.contains("AUDIO_OUTPUT"))
                    val remoteNote = if (isStream) {
                        "Michi Stream activo: decodificación PCM local transmitida por red; salida física en receptor externo."
                    } else {
                        "Reproducción remota activa: las medidas locales no describen la señal recibida por el receptor externo."
                    }
                    Text(
                        text = remoteNote,
                        color = OnSurfaceVariant.copy(alpha = 0.8f),
                        style = MichiTypography.microLabel,
                    )
                }
            }
        }
    }
}
