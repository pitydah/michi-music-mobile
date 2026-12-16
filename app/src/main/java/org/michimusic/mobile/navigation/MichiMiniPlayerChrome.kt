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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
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
import org.michimusic.mobile.ui.components.MiniPlayerCard
import org.michimusic.mobile.ui.components.MiniPlayerChromeState
import org.michimusic.mobile.ui.components.MpxArtistStyle
import org.michimusic.mobile.ui.components.MpxDestinationStyle
import org.michimusic.mobile.ui.components.MpxTitleStyle
import org.michimusic.mobile.ui.components.UI9MiniPlayerLayout
import org.michimusic.mobile.ui.components.mpxMiniPlayerPlan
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
    availableWidthDp: Float,
    availableHeightDp: Float?,
    dockSurfaceWidthDp: Float?,
    dockVisible: Boolean,
    onOpen: () -> Unit,
    onVisualNotice: (org.michimusic.mobile.playback.UI9VisualNoticeEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val touch = LocalUI9TouchScope.current
    val state = remember(sessionManager, audioController) { MiniPlayerChromeState() }
    val latestLease = rememberUpdatedState(chromeLease)
    val latestOrigin = rememberUpdatedState(originEntry)
    val latestOnNotice = rememberUpdatedState(onVisualNotice)

    LaunchedEffect(sessionManager, audioController, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.publish(sessionManager.ui9CapturePlaybackPresentation())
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
                            val currentLease = latestLease.value
                            if (latestOrigin.value != null && currentLease.current() &&
                                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                                view.isAttachedToWindow && view.hasWindowFocus() &&
                                touch?.isOpen != false &&
                                event.epoch == sessionManager.currentSessionEpoch &&
                                event.endpointId == sessionManager.currentTransportPresentation().endpoint.id) {
                                latestOnNotice.value(event)
                            }
                        }
                    }
                    awaitCancellation()
                }
            } finally {
                state.deactivate()
            }
        }
    }

    val model = state.stable.value
    val temporal = state.temporal
    val density = LocalDensity.current
    val fontScale = density.fontScale
    val textMeasurer = rememberTextMeasurer()
    val textHeightDp = remember(textMeasurer, density.density, density.fontScale) {
        val px = listOf(MpxTitleStyle, MpxArtistStyle, MpxDestinationStyle)
            .sumOf { style -> textMeasurer.measure("Ag", style, maxLines = 1).size.height }
        if (density.density > 0f) px / density.density + 2f else 52f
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
    val emptyNotice = state.emptyNotice.value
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
                Box(
                    modifier = Modifier
                        .width(plan.surfaceWidthDp.dp)
                        .then(if (plan.scrollable) Modifier.height(plan.occupancyHeightDp.dp) else Modifier)
                        .padding(vertical = 4.dp)
                        .testTag("mini_player_host_frame"),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val onPlayPause: () -> Unit = {
                        val target = state.transportTarget
                        val current = state.stable.value
                        if (target != null && current != null && latestLease.value.current()) {
                            sessionManager.dispatchTransportIfCurrent(
                                target, UI9TransportAction.PLAY_PAUSE, current.isPlaying,
                                UI9TransportOrigin.MINI_PLAYER,
                            )
                        }
                    }
                    val onNext: () -> Unit = {
                        val target = state.transportTarget
                        if (target != null && latestLease.value.current()) {
                            sessionManager.dispatchTransportIfCurrent(
                                target, UI9TransportAction.NEXT,
                                origin = UI9TransportOrigin.MINI_PLAYER,
                            )
                        }
                    }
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
                                onClick = onOpen,
                                onPlayPause = onPlayPause,
                                onNext = onNext,
                                gestureIdentity = state.transportTarget,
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
                            onClick = onOpen,
                            onPlayPause = onPlayPause,
                            onNext = onNext,
                            gestureIdentity = state.transportTarget,
                            openingScope = originEntry,
                        )
                    }
                }
            }
        }
    }
}
