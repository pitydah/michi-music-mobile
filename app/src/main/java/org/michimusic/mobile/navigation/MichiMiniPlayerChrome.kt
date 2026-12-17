package org.michimusic.mobile.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavBackStackEntry
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.UI9TransportAction
import org.michimusic.mobile.playback.UI9TransportOrigin
import org.michimusic.mobile.ui.components.LocalUI9TouchScope
import org.michimusic.mobile.ui.components.LocalMpxRecompositionProbe
import org.michimusic.mobile.ui.components.LocalMpxStableModelProbe
import org.michimusic.mobile.ui.components.MiniPlayerCard
import org.michimusic.mobile.ui.components.MiniPlayerChromeState
import org.michimusic.mobile.ui.components.MpxArtistStyle
import org.michimusic.mobile.ui.components.MpxDestinationStyle
import org.michimusic.mobile.ui.components.MpxTemporalSample
import org.michimusic.mobile.ui.components.MpxTitleStyle
import org.michimusic.mobile.ui.components.miniPlayerStableModel
import org.michimusic.mobile.ui.components.mpxMiniPlayerPlan
import org.michimusic.mobile.ui.components.mpxMiniPlayerTexts
import org.michimusic.mobile.ui.components.mpxTemporalSample
import org.michimusic.mobile.ui.components.ui9LiveStatusModifier
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.TextSecondary
import org.michimusic.player.AudioController

/**
 * One mounted chrome instance for the host. Collectors are lifecycle-aware;
 * stable presentation and temporal samples are derived from the same owner capture.
 */
@Composable
internal fun MichiMiniPlayerChrome(
    originEntry: NavBackStackEntry?,
    chromeLease: UI9NavigationLease,
    sessionManager: PlaybackSessionManager,
    audioController: AudioController,
    state: MiniPlayerChromeState,
    availableWidthDp: Float,
    availableHeightDp: Float?,
    dockSurfaceWidthDp: Float?,
    dockVisible: Boolean,
    onOpen: () -> Unit,
    onVisualNotice: (org.michimusic.mobile.playback.UI9VisualNoticeEvent) -> Unit,
    modifier: Modifier = Modifier,
    onActiveNoticeKey: (String?) -> Unit = {},
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val touch = LocalUI9TouchScope.current
    LocalMpxRecompositionProbe.current?.let { probe -> SideEffect { probe("chrome") } }
    val latestLease = rememberUpdatedState(chromeLease)
    val latestOrigin = rememberUpdatedState(originEntry)
    val latestOnNotice = rememberUpdatedState(onVisualNotice)
    val latestOnActiveNoticeKey = rememberUpdatedState(onActiveNoticeKey)
    // Activation boundary capture: the host retains chrome state across immersive
    // routes, so a remount or START must not paint the retired snapshot while the
    // collector is still starting. This reads the owner once per chrome activation,
    // never subscribes to high-frequency flows and never writes state from composition.
    var lifecycleState by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState)
    }
    val wasStarted = remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    var activationGeneration by remember(lifecycleOwner) { mutableStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            val next = lifecycleOwner.lifecycle.currentState
            lifecycleState = next
            val started = next.isAtLeast(Lifecycle.State.STARTED)
            if (started && !wasStarted.value) activationGeneration += 1
            wasStarted.value = started
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val lifecycleStarted = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val activationCapture = remember(sessionManager, audioController, activationGeneration) {
        if (lifecycleStarted) sessionManager.ui9CapturePlaybackPresentation() else null
    }
    val activationModel = remember(activationCapture) { activationCapture?.let(::miniPlayerStableModel) }
    val activationTemporal = remember(activationCapture) {
        val capture = activationCapture ?: return@remember MpxTemporalSample()
        when {
            capture.stale -> {
                val previous = state.peekTemporalSample()
                if (previous != null && previous.valid && previous.identityKey == capture.identityKey) {
                    previous.copy(stale = true)
                } else {
                    MpxTemporalSample(
                        identityKey = capture.identityKey,
                        positionMs = capture.positionMs,
                        durationMs = capture.durationMs,
                        valid = false,
                        stale = true,
                    )
                }
            }
            capture.temporalValid -> mpxTemporalSample(
                capture.identityKey,
                capture.positionMs,
                capture.durationMs,
                capture.stale,
            )
            else -> MpxTemporalSample(
                identityKey = capture.identityKey,
                positionMs = capture.positionMs,
                durationMs = capture.durationMs,
                valid = false,
                stale = capture.stale,
            )
        }
    }
    val fallbackTemporal = rememberUpdatedState(activationTemporal)
    var activationPublished by remember { mutableStateOf(false) }

    LaunchedEffect(sessionManager, audioController, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.publish(sessionManager.ui9CapturePlaybackPresentation())
            activationPublished = true
            try {
                coroutineScope {
                    launch {
                        sessionManager.sessionState.collect {
                            state.publish(sessionManager.ui9CapturePlaybackPresentation())
                        }
                    }
                    launch {
                        audioController.state.collect {
                            state.publish(sessionManager.ui9CapturePlaybackPresentation())
                        }
                    }
                    launch {
                        audioController.selectionPending.collect {
                            state.publish(sessionManager.ui9CapturePlaybackPresentation())
                        }
                    }
                    launch {
                        sessionManager.presentationInvalidation.collect {
                            state.publish(sessionManager.ui9CapturePlaybackPresentation())
                        }
                    }
                    launch {
                        sessionManager.ui9VisualNotice.collect { event ->
                            // Publish before offering so the stable model already carries
                            // the correlated operational event key.
                            state.publish(sessionManager.ui9CapturePlaybackPresentation())
                            val currentModel = state.stable.value
                            val currentLease = latestLease.value
                            val liveEndpointId = sessionManager.currentTransportPresentation().endpoint.id
                            if (latestOrigin.value != null && currentLease.current() &&
                                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                view.isAttachedToWindow && view.hasWindowFocus() &&
                                touch?.isOpen != false &&
                                event.epoch == sessionManager.currentSessionEpoch &&
                                event.endpointId == liveEndpointId &&
                                event.eventKey == currentModel?.operational?.eventKey) {
                                latestOnNotice.value(event)
                            }
                        }
                    }
                    awaitCancellation()
                }
            } finally {
                // Immersive route changes dispose this chrome while the host stays
                // started; keep the owner state for the next route. A real lifecycle
                // stop/destroy still retires the prior activation snapshot.
                if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                    activationPublished = false
                    state.deactivate()
                }
            }
        }
    }

    val model = when {
        !lifecycleStarted -> null
        activationPublished -> state.stable.value
        else -> activationModel
    }
    val temporal = if (activationPublished) state.temporal else fallbackTemporal
    LocalMpxStableModelProbe.current?.let { probe -> SideEffect { probe(model, temporal.value) } }
    val activeNoticeKey = model?.operational?.eventKey
    LaunchedEffect(activeNoticeKey) {
        latestOnActiveNoticeKey.value(activeNoticeKey)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnActiveNoticeKey.value(null) }
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val fontScale = density.fontScale
    val textMeasurer = rememberTextMeasurer()
    val displayTexts = if (model != null && model.track != null) mpxMiniPlayerTexts(model) else null
    val textHeightDp = remember(textMeasurer, density, layoutDirection, displayTexts) {
        if (displayTexts == null) 52f else {
            val constraints = Constraints(maxWidth = 4096, maxHeight = 4096)
            val px = listOf(
                textMeasurer.measure(displayTexts.title, MpxTitleStyle,
                    overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                    constraints = constraints, layoutDirection = layoutDirection, density = density).size.height,
                textMeasurer.measure(displayTexts.artist, MpxArtistStyle,
                    overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                    constraints = constraints, layoutDirection = layoutDirection, density = density).size.height,
                textMeasurer.measure(displayTexts.destination, MpxDestinationStyle,
                    overflow = TextOverflow.Ellipsis, softWrap = false, maxLines = 1,
                    constraints = constraints, layoutDirection = layoutDirection, density = density).size.height,
            ).sumOf { it }
            if (density.density > 0f) px.toFloat() / density.density + 2f else 52f
        }
    }
    val plan = remember(
        availableWidthDp, availableHeightDp, dockSurfaceWidthDp, dockVisible,
        fontScale, textHeightDp, density.density,
    ) {
        mpxMiniPlayerPlan(
            availableWidthDp = availableWidthDp,
            availableHeightDp = availableHeightDp,
            dockSurfaceWidthDp = dockSurfaceWidthDp,
            dockVisible = dockVisible,
            fontScale = fontScale,
            textHeightDp = textHeightDp,
            density = density.density,
        )
    }
    val emptyNotice = model?.emptyNotice
    Box(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        if (model?.track == null) {
            if (emptyNotice != null && plan.mode != org.michimusic.mobile.ui.components.MpxChromeMode.HIDDEN) {
                Text(
                    text = emptyNotice,
                    color = TextSecondary,
                    style = MichiTypography.microLabel,
                    modifier = Modifier.then(ui9LiveStatusModifier())
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("mini_player_empty_notice"),
                )
            }
        } else if (plan.mode != org.michimusic.mobile.ui.components.MpxChromeMode.HIDDEN) {
            plan.layout?.let { layout ->
                val scrollState = rememberScrollState()
                // Bind transport to the exact immutable model presented in this
                // composition. Never read a fresher target when a gesture releases.
                val boundTarget = model.transportTarget
                val boundPlaying = model.isPlaying
                val boundRevision = model.transportRevision
                val boundFromPublishedState = activationPublished
                fun mayInteract(): Boolean =
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        view.isAttachedToWindow && view.hasWindowFocus()
                fun mayDispatch(): Boolean {
                    if (!mayInteract() || !latestLease.value.current()) return false
                    if (boundFromPublishedState) {
                        val live = state.stable.value ?: return false
                        if (live.transportRevision != boundRevision ||
                            live.transportTarget != boundTarget ||
                            live.isPlaying != boundPlaying) {
                            return false
                        }
                    }
                    return true
                }
                val onOpenGated: () -> Unit = {
                    if (mayInteract()) onOpen()
                }
                val onPlayPause: () -> Unit = {
                    if (boundTarget != null && mayDispatch()) {
                        sessionManager.dispatchTransportIfCurrent(
                            boundTarget, UI9TransportAction.PLAY_PAUSE, boundPlaying,
                            UI9TransportOrigin.MINI_PLAYER,
                        )
                    }
                }
                val onNext: () -> Unit = {
                    if (boundTarget != null && mayDispatch()) {
                        sessionManager.dispatchTransportIfCurrent(
                            boundTarget, UI9TransportAction.NEXT,
                            origin = UI9TransportOrigin.MINI_PLAYER,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .width(plan.surfaceWidthDp.dp)
                        .then(if (plan.scrollable) Modifier.height(plan.occupancyHeightDp.dp) else Modifier)
                        .padding(vertical = 4.dp)
                        .testTag("mini_player_host_frame"),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    if (plan.scrollable) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(plan.viewportHeightDp.dp)
                                .verticalScroll(scrollState)
                                .testTag("mini_player_scroll"),
                        ) {
                            MiniPlayerCard(
                                model = model,
                                layout = layout,
                                temporalSample = temporal,
                                paletteCache = state.paletteCache,
                                modifier = Modifier.fillMaxWidth(),
                                visible = true,
                                onClick = onOpenGated,
                                onPlayPause = onPlayPause,
                                onNext = onNext,
                                openingScope = originEntry,
                            )
                        }
                    } else {
                        MiniPlayerCard(
                            model = model,
                            layout = layout,
                            temporalSample = temporal,
                            paletteCache = state.paletteCache,
                            modifier = Modifier.fillMaxWidth(),
                            visible = true,
                            onClick = onOpenGated,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            openingScope = originEntry,
                        )
                    }
                }
            }
        }
    }
}
