package org.michimusic.mobile.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.koin.compose.koinInject
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.resolvePlaybackPresentation
import org.michimusic.mobile.ui.motion.AeroTrackArtworkMotion
import org.michimusic.mobile.ui.motion.AeroTrackTitleMotion
import org.michimusic.mobile.ui.motion.aeroNowPlayingTransitionPolicy
import org.michimusic.mobile.ui.theme.AeroGraphiteRaised
import org.michimusic.mobile.ui.theme.AeroHairline
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.theme.MichiSpacing
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.OnSurfaceVariant
import androidx.compose.ui.graphics.Brush
import org.michimusic.mobile.ui.theme.PrimaryPinkContainer
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.player.AudioController

/**
 * Wiring owner: resolves the playback authorities and forwards intents.
 * Every visual decision belongs to [MiniPlayerContent], which can be rendered
 * from a fixed state without a dependency-injection graph.
 */
@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    visible: Boolean = true,
) {
    val sessionManager: PlaybackSessionManager = koinInject()
    val sessionState by sessionManager.sessionState.collectAsStateWithLifecycle()
    val audioController: AudioController = koinInject()
    val localState by audioController.state.collectAsStateWithLifecycle()
    val selectionPending by audioController.selectionPending.collectAsStateWithLifecycle()
    val presentation = resolvePlaybackPresentation(sessionState, localState, selectionPending)
    val target = org.michimusic.mobile.playback.ui9TransportTarget(sessionManager.currentSessionEpoch, presentation)

    MiniPlayerContent(
        presentation = presentation,
        modifier = modifier,
        visible = visible,
        onClick = onClick,
        onPlayPause = { sessionManager.dispatchTransportIfCurrent(target,
            org.michimusic.mobile.playback.UI9TransportAction.PLAY_PAUSE, presentation.isPlaying) },
        onNext = { sessionManager.dispatchTransportIfCurrent(target,
            org.michimusic.mobile.playback.UI9TransportAction.NEXT) },
        gestureIdentity = target,
    )
}

/**
 * Plain, caller-drivable mini player: immutable presentation plus intents, so
 * its labels, accessibility descriptions and callbacks are testable without
 * Koin, services or a running playback engine.
 */
@Composable
fun MiniPlayerContent(
    presentation: ActivePlaybackPresentation,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onClick: () -> Unit = {},
    onPlayPause: () -> Unit = {},
    onNext: () -> Unit = {},
    gestureIdentity: Any? = null,
) {
    val currentTrack = presentation.currentTrack
    val activeEndpoint = presentation.endpoint
    val isPlaying = presentation.isPlaying
    val progressFraction = presentation.progressFraction
    val interactive = visible && currentTrack != null
    val canTransport = interactive && presentation.canControlTransport
    val latestInteractive = rememberUpdatedState(interactive)
    val latestTransport = rememberUpdatedState(canTransport)
    val actionRevision = remember(gestureIdentity, interactive) { Any() }
    val latestActionRevision = rememberUpdatedState(actionRevision)
    val latestOpen = rememberUpdatedState(onClick)
    val openGuard = rememberUI9RowGuard(listOf(gestureIdentity, currentTrack?.let { org.michimusic.mobile.playback.ui9ActionIdentity(it) }), interactive)
    val latestToggle = rememberUpdatedState(onPlayPause)
    val latestNext = rememberUpdatedState(onNext)
    val visualPreferences = org.michimusic.mobile.ui.theme.LocalVisualPreferences.current
    val transitionPolicy = aeroNowPlayingTransitionPolicy(
        reducedMotion = visualPreferences.reducedMotion,
        highContrast = visualPreferences.highContrast,
    )

    AnimatedVisibility(
        visible = interactive,
        enter = if (!transitionPolicy.animateMiniPlayerVisibility) EnterTransition.None else slideInVertically(initialOffsetY = { it }) + fadeIn(),
        exit = if (!transitionPolicy.animateMiniPlayerVisibility) ExitTransition.None else slideOutVertically(targetOffsetY = { it }) + fadeOut(),
        modifier = modifier,
    ) {
        if (currentTrack != null) {
            AeroSurface(
                role = AeroSurfaceRole.Floating,
                finish = AeroFinish.Smoked,
                shape = MichiShapes.md,
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .padding(horizontal = MichiSpacing.screenHorizontal, vertical = 4.dp)
                    .testTag("mini_player_bar"),
            ) {
                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val miniLayout = ui9MiniPlayerLayout(maxWidth.value, androidx.compose.ui.platform.LocalDensity.current.fontScale)
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Unknown duration is not 0% completion. Hide the timeline
                    // instead of rendering a misleading empty progress bar.
                    if (presentation.duration > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(Color(0x22FFFFFF)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(fraction = progressFraction)
                                    .height(2.dp)
                                    .background(PrimaryPinkContainer),
                            )
                        }
                    }

                    // Player row content
                    UI9MiniPlayerSlots(layout = miniLayout, opening = { openingModifier ->
                        // One coherent opening target, separate from actual transport buttons.
                        Row(
                            modifier = openingModifier
                                .heightIn(min = MichiSpacing.minTouchTarget)
                                .clip(MichiShapes.sm)
                                .then(openGuard.modifier)
                                .clickable(
                                    enabled = interactive,
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = ripple(color = PrimaryPinkContainer),
                                    role = Role.Button,
                                    onClick = { openGuard.dispatch { if (latestInteractive.value) { latestOpen.value() } } },
                                )
                                .semantics(mergeDescendants = true) {
                                    contentDescription = "Abrir reproductor: ${currentTrack.title}, ${currentTrack.artist}"
                                },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // Album artwork is decorative; preserve the primary targets first.
                            if (miniLayout.artDp > 0) {
                                AeroTrackArtworkMotion(
                                    track = currentTrack,
                                    modifier = Modifier.size(miniLayout.artDp.dp).clip(MichiShapes.xs),
                                    cornerRadius = 8.dp,
                                )
                                Spacer(modifier = Modifier.width(miniLayout.gapDp.dp))
                            }

                            // Title, Artist & Real Active Endpoint
                            Column(modifier = Modifier.weight(1f)) {
                                AeroTrackTitleMotion(
                                    trackId = currentTrack.id,
                                    title = currentTrack.title,
                                    color = PureWhite,
                                    style = MichiTypography.trackTitle,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = currentTrack.artist,
                                        color = OnSurfaceVariant,
                                        style = MichiTypography.metadata,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("mini_player_artist"),
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(if (activeEndpoint.isLocal) TertiaryCyan else PrimaryPinkContainer)
                                            .testTag("mini_player_endpoint_status"),
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = activeEndpoint.name,
                                        color = OnSurfaceVariant,
                                        style = MichiTypography.microLabel,
                                        modifier = Modifier
                                            .widthIn(max = miniLayout.endpointMaxDp.dp)
                                            .testTag("mini_player_endpoint"),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                        }
                    }, transport = {

                        // Recreate only transport nodes when authority/occurrence changes;
                        // artwork/title motion must not be reset by progress updates.
                        key(actionRevision) {
                            MichiIconAction(
                                icon = if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                                contentDescription = if (isPlaying) "Pausar" else "Reproducir",
                                onClick = { if (latestTransport.value && latestActionRevision.value === actionRevision) { latestToggle.value() } },
                                enabled = canTransport,
                                isLoading = interactive && presentation.transportLoading,
                                tint = PureWhite,
                                iconSize = 26.dp,
                                minTargetSize = MichiSpacing.minTouchTarget,
                                enableHaptic = true,
                                testTag = "mini_player_play_pause",
                            )
                            MichiIconAction(
                                icon = Icons.Filled.SkipNext,
                                contentDescription = "Siguiente Canción",
                                onClick = { if (latestTransport.value && latestActionRevision.value === actionRevision) { latestNext.value() } },
                                enabled = canTransport,
                                tint = PureWhite,
                                iconSize = 22.dp,
                                minTargetSize = MichiSpacing.minTouchTarget,
                                enableHaptic = true,
                                testTag = "mini_player_next",
                            )
                        }
                    })
                    presentation.transportNotice?.takeIf { it.isNotBlank() }?.let { notice ->
                        androidx.compose.material3.Text(text = notice,
                            color = OnSurfaceVariant, style = MichiTypography.microLabel,
                            maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = miniLayout.rowPaddingDp.dp, vertical = 2.dp)
                                .then(ui9LiveStatusModifier()).testTag("mini_player_transport_notice"))
                    }
                }
                } // actual available width
            }
        }
    }
}
