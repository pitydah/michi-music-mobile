package org.michimusic.mobile.ui.components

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.AccessTime
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import org.koin.compose.koinInject
import org.michimusic.core.models.Track
import org.michimusic.mobile.R
import org.michimusic.mobile.playback.ActivePlaybackPresentation
import org.michimusic.mobile.playback.PlaybackEndpoint
import org.michimusic.mobile.playback.PlaybackSessionManager
import org.michimusic.mobile.playback.UI9OperationalGlyph
import org.michimusic.mobile.playback.UI9OperationalKind
import org.michimusic.mobile.playback.UI9OperationalState
import org.michimusic.mobile.playback.UI9PlaybackCapture
import org.michimusic.mobile.playback.UI9TransportAction
import org.michimusic.mobile.playback.UI9TransportOrigin
import org.michimusic.mobile.playback.UI9TransportTarget
import org.michimusic.mobile.playback.ui9MiniPlayerIdentityKey
import org.michimusic.mobile.playback.ui9TransportCapabilities
import org.michimusic.mobile.playback.ui9TransportTarget
import org.michimusic.mobile.ui.components.premium.MichiIconAction
import org.michimusic.mobile.ui.motion.AeroArtworkPaletteLoader
import org.michimusic.mobile.ui.motion.AeroDynamicPaletteSample
import org.michimusic.mobile.ui.theme.AeroFinish
import org.michimusic.mobile.ui.theme.AeroSurfaceRole
import org.michimusic.mobile.ui.theme.InterFontFamily
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiShapes
import org.michimusic.mobile.ui.theme.aeroMaterialStyle
import org.michimusic.mobile.ui.theme.aeroResolveMaterial
import org.michimusic.player.AudioController
import kotlin.math.ceil

/**
 * Stable MPX projection: visible metadata/flags/endpoint/operational state and
 * the accredited transport target. Position and duration are intentionally
 * absent so a 250 ms tick never recomposes the host, dock, metadata or artwork.
 */
internal data class MiniPlayerStableModel(
    val track: Track?,
    val isPlaying: Boolean,
    val canControlTransport: Boolean,
    val canPlayPause: Boolean = false,
    val canNext: Boolean = false,
    val endpoint: PlaybackEndpoint = PlaybackEndpoint.LocalPhone,
    val endpointDescription: String = "Este teléfono",
    val isRemoteActive: Boolean = false,
    val isStreamReceiver: Boolean = false,
    val operational: UI9OperationalState = UI9OperationalState(),
    val identityKey: String = "",
    /** Target presented with this exact stable snapshot; never refreshed at click time. */
    val transportTarget: UI9TransportTarget? = null,
    /** Increments when the presented transport identity changes across publications. */
    val transportRevision: Long = 0L,
    val emptyNotice: String? = null,
) {
    override fun toString(): String = "MiniPlayerStableModel(redacted)"
}

internal fun miniPlayerStableModel(capture: UI9PlaybackCapture): MiniPlayerStableModel {
    val presentation = capture.presentation
    val target = if (capture.coherent) ui9TransportTarget(capture.epoch, presentation) else null
    val capabilities = ui9TransportCapabilities(presentation, target)
    return MiniPlayerStableModel(
        track = presentation.currentTrack,
        isPlaying = presentation.isPlaying,
        canControlTransport = presentation.canControlTransport,
        canPlayPause = capabilities.canPlayPause,
        canNext = capabilities.canNext,
        endpoint = presentation.endpoint,
        endpointDescription = presentation.endpointDescription,
        isRemoteActive = presentation.isRemoteActive,
        isStreamReceiver = presentation.isStreamReceiver,
        operational = if (!capture.coherent &&
            presentation.operationalState.kind == UI9OperationalKind.NONE) {
            UI9OperationalState(UI9OperationalKind.AUTHORITY_UNAVAILABLE, UI9OperationalGlyph.ALERT)
        } else presentation.operationalState,
        identityKey = capture.identityKey,
        transportTarget = target,
        emptyNotice = capture.emptyNotice,
    )
}

internal fun miniPlayerStableModel(
    presentation: ActivePlaybackPresentation,
    identityKey: String = ui9MiniPlayerIdentityKey(0L, presentation),
): MiniPlayerStableModel {
    val target = ui9TransportTarget(0L, presentation)
    val capabilities = ui9TransportCapabilities(presentation, target)
    return MiniPlayerStableModel(
        track = presentation.currentTrack,
        isPlaying = presentation.isPlaying,
        canControlTransport = presentation.canControlTransport,
        canPlayPause = capabilities.canPlayPause,
        canNext = capabilities.canNext,
        endpoint = presentation.endpoint,
        endpointDescription = presentation.endpointDescription,
        isRemoteActive = presentation.isRemoteActive,
        isStreamReceiver = presentation.isStreamReceiver,
        operational = presentation.operationalState,
        identityKey = identityKey,
        transportTarget = target,
    )
}

/** One chrome-owned state holder; the temporal value is read only in draw/semantics. */
internal class MiniPlayerChromeState {
    val stable = mutableStateOf<MiniPlayerStableModel?>(null)
    val temporal = mutableStateOf(MpxTemporalSample())
    val paletteCache = MpxPaletteCache(32)
    private var lastPublishedTarget: UI9TransportTarget? = null
    private var transportRevision = 0L
    private val projection = MpxTemporalProjection()

    fun publish(capture: UI9PlaybackCapture) {
        val base = miniPlayerStableModel(capture)
        val target = base.transportTarget
        if (target != lastPublishedTarget) {
            transportRevision++
            lastPublishedTarget = target
        }
        val next = base.copy(transportRevision = transportRevision)
        if (stable.value != next) stable.value = next
        val sample = projection.update(capture.identityKey, capture.positionMs, capture.durationMs,
            capture.temporalValid, capture.stale)
        if (temporal.value != sample) temporal.value = sample
    }

    fun deactivate() {
        lastPublishedTarget = null
        transportRevision = 0L
        projection.reset()
        if (stable.value != null) stable.value = null
        if (temporal.value != MpxTemporalSample()) temporal.value = MpxTemporalSample()
    }
}

/**
 * Wiring wrapper with the same adapter/renderer as production chrome. It is not
 * mounted by MichiNavHost; NavHost uses the extracted chrome directly.
 */
@Composable
fun MiniPlayer(
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    visible: Boolean = true,
) {
    val sessionManager: PlaybackSessionManager = koinInject()
    val audioController: AudioController = koinInject()
    val lifecycleOwner = LocalLifecycleOwner.current
    val state = remember(sessionManager, audioController) { MiniPlayerChromeState() }
    LaunchedEffect(sessionManager, audioController, lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            state.publish(sessionManager.ui9CapturePlaybackPresentation())
            try {
                coroutineScope {
                    launch { sessionManager.sessionState.collect { state.publish(sessionManager.ui9CapturePlaybackPresentation()) } }
                    launch { audioController.state.collect { state.publish(sessionManager.ui9CapturePlaybackPresentation()) } }
                    launch { audioController.selectionPending.collect { state.publish(sessionManager.ui9CapturePlaybackPresentation()) } }
                    launch { sessionManager.presentationInvalidation.collect { state.publish(sessionManager.ui9CapturePlaybackPresentation()) } }
                    awaitCancellation()
                }
            } finally {
                // Activation A never lends permission or a snapshot to a later activation B.
                state.deactivate()
            }
        }
    }
    val model = state.stable.value
    val temporal = state.temporal
    MiniPlayerModelContent(
        model = model,
        temporalSample = temporal,
        modifier = modifier,
        visible = visible,
        onClick = onClick,
        onPlayPause = {
            val bound = model
            val target = bound?.transportTarget
            if (bound != null && target != null) {
                sessionManager.dispatchTransportIfCurrent(target, UI9TransportAction.PLAY_PAUSE,
                    bound.isPlaying, UI9TransportOrigin.MINI_PLAYER)
            }
        },
        onNext = {
            val target = model?.transportTarget
            if (target != null) {
                sessionManager.dispatchTransportIfCurrent(target, UI9TransportAction.NEXT,
                    origin = UI9TransportOrigin.MINI_PLAYER)
            }
        },
        openingScope = Unit,
    )
}

/**
 * Plain state-driven content for tests and lightweight callers. Production
 * chrome uses [MiniPlayerModelContent] with a coherent capture state holder.
 */
@Composable
fun MiniPlayerContent(
    presentation: ActivePlaybackPresentation,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onClick: () -> Unit,
    onPlayPause: () -> Unit = {},
    onNext: () -> Unit = {},
    gestureIdentity: Any? = null,
    openingScope: Any? = null,
    temporalSample: State<MpxTemporalSample>? = null,
) {
    val model = miniPlayerStableModel(presentation)
    val defaultSample = remember(presentation.position, presentation.duration, model.identityKey,
        presentation.operationalState.kind) {
        val stale = presentation.operationalState.kind == UI9OperationalKind.DISCONNECTED
        mutableStateOf(mpxTemporalSample(model.identityKey, presentation.position, presentation.duration, stale))
    }
    MiniPlayerModelContent(
        model = model,
        temporalSample = temporalSample ?: defaultSample,
        modifier = modifier,
        visible = visible,
        onClick = onClick,
        onPlayPause = onPlayPause,
        onNext = onNext,
        gestureIdentity = gestureIdentity,
        openingScope = openingScope,
    )
}

@Composable
internal fun MiniPlayerModelContent(
    model: MiniPlayerStableModel?,
    temporalSample: State<MpxTemporalSample>,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onClick: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    gestureIdentity: Any? = null,
    openingScope: Any? = null,
) {
    if (!visible || model?.track == null) return
    val paletteCache = remember { MpxPaletteCache(32) }
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val density = LocalDensity.current
        val available = if (maxWidth.value.isFinite()) maxWidth.value else 360f
        val width = mpxSurfaceWidthDp(available, null, dockVisible = false)
        val layout = ui9MiniPlayerLayout(width, density.fontScale)
        if (!layout.viable) return@BoxWithConstraints
        Box(
            modifier = Modifier.width(width.dp).testTag("mini_player_occupancy"),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                MiniPlayerCard(
                    model = model,
                    layout = layout,
                    temporalSample = temporalSample,
                    paletteCache = paletteCache,
                    modifier = Modifier.fillMaxWidth(),
                    visible = visible,
                    onClick = onClick,
                    onPlayPause = onPlayPause,
                    onNext = onNext,
                    gestureIdentity = gestureIdentity,
                    openingScope = openingScope,
                )
            }
        }
    }
}

/**
 * Palette evidence for the one mounted card. It keeps only keys/colors (never
 * bitmaps), survives song changes sharing the same effective resource, and
 * invalidates whenever the effective resource or surface changes.
 */
internal class MpxArtworkPaletteState {
    var acceptedKey by mutableStateOf<String?>(null)
        private set
    var acceptedEvidence by mutableStateOf(MpxColorEvidence.Neutral)
        private set
    var failedPrincipalKey by mutableStateOf<String?>(null)
        private set
    var pendingReceipt by mutableStateOf<MpxArtworkReceipt?>(null)
        internal set
    private var presentedKey: String? = null

    fun effectiveKey(keys: MpxArtworkKeys?): MpxArtworkResourceKey? {
        val principal = keys?.principal
        val failed = principal != null && failedPrincipalKey == principal.cacheKey
        return if (!failed) principal else keys?.embedded
    }

    fun evidenceFor(keys: MpxArtworkKeys?): MpxColorEvidence {
        val active = effectiveKey(keys)?.cacheKey ?: return MpxColorEvidence.Neutral
        return if (acceptedKey == active) acceptedEvidence else MpxColorEvidence.Neutral
    }

    fun onEffectiveKeyPresented(key: MpxArtworkResourceKey?) {
        val next = key?.cacheKey
        if (presentedKey != next) {
            if (presentedKey != null || acceptedKey != null) clearAccepted()
            presentedKey = next
        }
    }

    fun principalFailed(key: String) {
        failedPrincipalKey = key
        pendingReceipt = null
        clearAccepted()
    }

    fun accept(key: String, evidence: MpxColorEvidence) {
        if (failedPrincipalKey == key) failedPrincipalKey = null
        acceptedKey = key
        acceptedEvidence = evidence
    }

    fun reject(key: String) {
        if (acceptedKey == key) clearAccepted()
    }

    fun clearAccepted() {
        if (acceptedKey != null) acceptedKey = null
        if (acceptedEvidence != MpxColorEvidence.Neutral) acceptedEvidence = MpxColorEvidence.Neutral
    }

    fun clearEvidence() {
        clearAccepted()
    }

    fun hasValidEvidence(key: String): Boolean =
        acceptedKey == key && (acceptedEvidence.status == MpxPaletteStatus.VALID_CHROMATIC ||
            acceptedEvidence.status == MpxPaletteStatus.VALID_ACHROMATIC)

    /** Borrowed surface gone: evidence is not a permanent cache hit across a new request. */
    fun onSurfaceRemoved() {
        pendingReceipt = null
        failedPrincipalKey = null
        presentedKey = null
        clearAccepted()
    }

    fun consumePending(owner: Any) {
        if (pendingReceipt?.owner === owner) pendingReceipt = null
    }
}

internal data class MpxMiniPlayerTexts(
    val title: String,
    val artist: String,
    val destination: String,
)

@Composable
internal fun mpxMiniPlayerTexts(model: MiniPlayerStableModel): MpxMiniPlayerTexts {
    val track = model.track
    val destinationSpec = remember(model.endpoint, model.isStreamReceiver) {
        mpxDestinationSpec(model.endpoint, model.isStreamReceiver)
    }
    val localPhoneLabel = androidx.compose.ui.res.stringResource(R.string.mpx_local_phone)
    val unknownTitle = androidx.compose.ui.res.stringResource(R.string.mpx_unknown_title)
    val unknownArtist = androidx.compose.ui.res.stringResource(R.string.mpx_unknown_artist)
    val unknownDestination = androidx.compose.ui.res.stringResource(R.string.mpx_unknown_destination)
    val title = track?.title?.trim()?.takeIf { it.isNotEmpty() } ?: unknownTitle
    val artist = track?.artist?.trim()?.takeIf { it.isNotEmpty() } ?: unknownArtist
    val destination = when (destinationSpec.role) {
        MpxDestinationRole.LOCAL_PHONE -> localPhoneLabel
        else -> sequenceOf(model.endpoint.name, model.endpointDescription)
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() } ?: unknownDestination
    }
    return MpxMiniPlayerTexts(title, artist, destination)
}

@Composable
internal fun MiniPlayerCard(
    model: MiniPlayerStableModel,
    layout: UI9MiniPlayerLayout,
    temporalSample: State<MpxTemporalSample>,
    paletteCache: MpxPaletteCache,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
    onClick: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    gestureIdentity: Any? = null,
    openingScope: Any? = null,
) {
    val track = model.track ?: return
    val recompositionProbe = LocalMpxRecompositionProbe.current
    SideEffect { recompositionProbe?.invoke("card") }
    val visualPreferences = LocalVisualPreferences.current
    val highContrast = visualPreferences.highContrast
    val material = aeroMaterialStyle(AeroSurfaceRole.Floating, highContrast)
    val finishSpec = aeroResolveMaterial(
        role = AeroSurfaceRole.Floating,
        requestedFinish = AeroFinish.Smoked,
        profile = visualPreferences.appearanceProfile,
        highContrast = highContrast,
        microtexturesEnabled = visualPreferences.microtexturesEnabled,
        interactionActive = false,
    ).spec
    val artworkKeys = remember(track, model.transportTarget?.occurrence) {
        mpxArtworkKeys(track, model.transportTarget?.occurrence)
    }
    val artworkPaletteState = remember(paletteCache) { MpxArtworkPaletteState() }
    val activeArtworkKey = artworkPaletteState.effectiveKey(artworkKeys)
    SideEffect { artworkPaletteState.onEffectiveKeyPresented(activeArtworkKey) }
    val paletteEvidence = artworkPaletteState.evidenceFor(artworkKeys)
    val resolvedPalette = remember(
        paletteEvidence, material.fill, finishSpec.topLightAlpha, finishSpec.grainAlpha,
        highContrast, visualPreferences.appearanceProfile,
    ) {
        mpxResolvePalette(
            evidence = paletteEvidence,
            fill = material.fill,
            topLightAlpha = finishSpec.topLightAlpha,
            grainAlpha = finishSpec.grainAlpha,
            highContrast = highContrast,
        )
    }
    val destinationSpec = remember(model.endpoint, model.isStreamReceiver) {
        mpxDestinationSpec(model.endpoint, model.isStreamReceiver)
    }
    val destinationLabelInk = mpxDestinationLabelInk(destinationSpec, resolvedPalette)
    val destinationIconInk = mpxDestinationIconInk(destinationSpec, resolvedPalette)
    val destinationIcon = destinationIcon(destinationSpec.role)
    val texts = mpxMiniPlayerTexts(model)
    val titleText = texts.title
    val artistText = texts.artist
    val destinationLabel = texts.destination
    val operationalDescription = mpxOperationalDescription(model.operational)
    val openDescription = androidx.compose.ui.res.stringResource(
        R.string.mpx_open_description, titleText, artistText, destinationLabel,
    )
    val playLabel = androidx.compose.ui.res.stringResource(R.string.mpx_play)
    val pauseLabel = androidx.compose.ui.res.stringResource(R.string.mpx_pause)
    val nextLabel = androidx.compose.ui.res.stringResource(R.string.mpx_next)

    val interactive = visible
    val openingIdentity = remember(openingScope) { Any() }
    val openGuard = rememberUI9RowGuard(openingIdentity, interactive)
    val latestOpen = rememberUpdatedState(onClick)
    val latestInteractive = rememberUpdatedState(interactive)
    // Action binding identity is derived from the immutable model (target,
    // displayed playing, action availability and publication revision). A
    // recomposition with any change cancels an in-flight contact; an ordinary
    // position tick leaves this token untouched.
    val actionIdentity = remember(
        gestureIdentity, model.transportTarget, model.transportRevision,
        model.isPlaying, model.canPlayPause, model.canNext, interactive,
    ) { Any() }
    val targetDp = mpxMinimumTargetDp()
    val titleStyle = MpxTitleStyle
    val artistStyle = MpxArtistStyle
    val destinationStyle = MpxDestinationStyle

    AeroSurface(
        role = AeroSurfaceRole.Floating,
        finish = AeroFinish.Smoked,
        shape = MichiShapes.md,
        modifier = modifier
            .testTag("mini_player_bar")
            .mpxPulseOverlay(
                paddingDp = layout.rowPaddingDp.toFloat(),
                palette = resolvedPalette,
                sampleState = temporalSample,
                identityKey = model.identityKey,
                shape = MichiShapes.md,
                densityScale = LocalDensity.current.density,
            ),
    ) {
        if (resolvedPalette.tintEnabled && resolvedPalette.ambientStart != null && resolvedPalette.ambientEnd != null) {
            Box(
                modifier = Modifier.matchParentSize().drawBehind {
                    drawRect(
                        brush = Brush.linearGradient(
                            colors = listOf(resolvedPalette.ambientStart, resolvedPalette.ambientEnd),
                            start = Offset.Zero,
                            end = Offset(size.width, size.height),
                        ),
                    )
                },
            )
        }
        Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
            UI9MiniPlayerSlots(
                layout = layout,
                opening = { openingModifier ->
                    Row(
                        modifier = openingModifier
                            .heightIn(min = 48.dp)
                            .clip(MichiShapes.xs)
                            .testTag("mini_player_open")
                            .then(openGuard.modifier)
                            .clickable(
                                enabled = openGuard.enabled,
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(color = org.michimusic.mobile.ui.theme.PrimaryPinkContainer),
                                role = Role.Button,
                                onClick = {
                                    openGuard.dispatch {
                                        if (latestInteractive.value) latestOpen.value()
                                    }
                                },
                            )
                            .semantics(mergeDescendants = true) {
                                contentDescription = openDescription
                                if (operationalDescription != null) stateDescription = operationalDescription
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (layout.artDp > 0) {
                            MpxMiniArtwork(
                                track = track,
                                keys = artworkKeys,
                                sizeDp = layout.artDp,
                                highContrast = highContrast,
                                paletteState = artworkPaletteState,
                                paletteCache = paletteCache,
                            )
                            Spacer(modifier = Modifier.width(layout.gapDp.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = titleText,
                                color = resolvedPalette.titleInk,
                                style = titleStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().testTag("mini_player_title"),
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                text = artistText,
                                color = resolvedPalette.artistInk,
                                style = artistStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth().testTag("mini_player_artist"),
                            )
                            Spacer(Modifier.height(1.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = destinationIcon,
                                    contentDescription = null,
                                    tint = destinationIconInk,
                                    modifier = Modifier.size(12.dp).testTag("mini_player_endpoint_status"),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = destinationLabel,
                                    color = destinationLabelInk,
                                    style = destinationStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).testTag("mini_player_endpoint"),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Box(
                                    modifier = Modifier.size(12.dp).testTag("mini_player_operational_status"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    val glyph = mpxOperationalGlyphIcon(model.operational.glyph)
                                    if (glyph != null) {
                                        Icon(
                                            imageVector = glyph,
                                            contentDescription = null,
                                            tint = resolvedPalette.iconInk,
                                            modifier = Modifier.size(12.dp).testTag("mini_player_transport_notice"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                transport = {
                    key(actionIdentity) {
                        MichiIconAction(
                            icon = if (model.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (model.isPlaying) pauseLabel else playLabel,
                            onClick = {
                                if (interactive && model.canPlayPause) onPlayPause()
                            },
                            enabled = interactive && model.canPlayPause,
                            isLoading = false,
                            tint = resolvedPalette.iconInk,
                            iconSize = 28.dp,
                            minTargetSize = targetDp,
                            enableHaptic = true,
                            gestureIdentity = actionIdentity,
                            testTag = "mini_player_play_pause",
                            directGlyph = true,
                        )
                        MichiIconAction(
                            icon = Icons.Filled.SkipNext,
                            contentDescription = nextLabel,
                            onClick = {
                                if (interactive && model.canNext) onNext()
                            },
                            enabled = interactive && model.canNext,
                            isLoading = false,
                            tint = resolvedPalette.iconInk,
                            iconSize = 24.dp,
                            minTargetSize = targetDp,
                            enableHaptic = true,
                            gestureIdentity = actionIdentity,
                            testTag = "mini_player_next",
                            directGlyph = true,
                        )
                    }
                },
            )
            MpxPulseBand(
                sampleState = temporalSample,
                identityKey = model.identityKey,
                paddingDp = layout.rowPaddingDp,
            )
        }
    }
}

internal val MpxTitleStyle = TextStyle(
    fontFamily = InterFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 20.sp,
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
internal val MpxArtistStyle = TextStyle(
    fontFamily = InterFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 12.sp,
    lineHeight = 16.sp,
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)
internal val MpxDestinationStyle = TextStyle(
    fontFamily = InterFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
)

@Composable
private fun mpxMinimumTargetDp(): Dp {
    val density = LocalDensity.current
    val scale = density.density
    if (!scale.isFinite() || scale <= 0f) return 48.dp
    val targetPx = ceil(48.0 * scale.toDouble()).toFloat()
    return (targetPx / scale).dp
}

private fun destinationIcon(role: MpxDestinationRole): ImageVector = when (role) {
    MpxDestinationRole.LOCAL_PHONE -> Icons.Filled.PhoneAndroid
    MpxDestinationRole.RECEIVER -> Icons.Filled.Speaker
    MpxDestinationRole.SERVER -> Icons.Filled.Dns
    MpxDestinationRole.DESKTOP -> Icons.Filled.Computer
    MpxDestinationRole.ROOM, MpxDestinationRole.UNKNOWN -> Icons.AutoMirrored.Filled.HelpOutline
}

private fun mpxOperationalGlyphIcon(glyph: UI9OperationalGlyph): ImageVector? = when (glyph) {
    UI9OperationalGlyph.NONE -> null
    UI9OperationalGlyph.CLOCK -> Icons.Filled.AccessTime
    UI9OperationalGlyph.ALERT -> Icons.Filled.Warning
    UI9OperationalGlyph.DISCONNECTED -> Icons.Filled.CloudOff
}

@Composable
private fun mpxOperationalDescription(state: UI9OperationalState): String? = when (state.kind) {
    UI9OperationalKind.NONE -> null
    UI9OperationalKind.DISCONNECTED -> androidx.compose.ui.res.stringResource(R.string.mpx_disconnected)
    UI9OperationalKind.AUTHORITY_UNAVAILABLE -> androidx.compose.ui.res.stringResource(R.string.mpx_authority_unavailable)
    UI9OperationalKind.HANDOFF_PREPARING -> androidx.compose.ui.res.stringResource(R.string.mpx_wait_handoff)
    UI9OperationalKind.SELECTION_PREPARING -> androidx.compose.ui.res.stringResource(R.string.mpx_wait_selection)
    UI9OperationalKind.COMMAND_PENDING -> androidx.compose.ui.res.stringResource(R.string.mpx_wait_command)
    UI9OperationalKind.BUFFERING -> androidx.compose.ui.res.stringResource(R.string.mpx_wait_buffering)
    UI9OperationalKind.COMMAND_UNKNOWN -> when (state.action) {
        UI9TransportAction.NEXT -> androidx.compose.ui.res.stringResource(R.string.mpx_unverified_next)
        UI9TransportAction.PLAY_PAUSE -> androidx.compose.ui.res.stringResource(R.string.mpx_unverified_toggle)
        else -> androidx.compose.ui.res.stringResource(R.string.mpx_unverified_remote)
    }
    UI9OperationalKind.COMMAND_REJECTED -> when (state.action) {
        UI9TransportAction.NEXT -> androidx.compose.ui.res.stringResource(R.string.mpx_rejected_next)
        UI9TransportAction.PLAY_PAUSE -> androidx.compose.ui.res.stringResource(R.string.mpx_rejected_toggle)
        else -> androidx.compose.ui.res.stringResource(R.string.mpx_rejected_remote)
    }
}

@Composable
private fun MpxMiniArtwork(
    track: Track,
    keys: MpxArtworkKeys?,
    sizeDp: Int,
    highContrast: Boolean,
    paletteState: MpxArtworkPaletteState,
    paletteCache: MpxPaletteCache,
) {
    val gate = remember { MpxArtworkReceiptGate() }
    LocalMpxRecompositionProbe.current?.let { probe -> SideEffect { probe("artwork") } }
    val latestKeys = rememberUpdatedState(keys)
    val latestHighContrast = rememberUpdatedState(highContrast)
    DisposableEffect(gate) {
        onDispose {
            gate.retire()
            paletteState.onSurfaceRemoved()
        }
    }
    val pendingReceipt = paletteState.pendingReceipt
    LaunchedEffect(pendingReceipt) {
        val receipt = pendingReceipt ?: return@LaunchedEffect
        try {
            if (!gate.isCurrent(receipt.owner)) return@LaunchedEffect
            val currentKeys = latestKeys.value
            val expectedKey = when (receipt.branch) {
                MpxArtworkBranch.PRINCIPAL -> currentKeys?.principal
                MpxArtworkBranch.EMBEDDED -> currentKeys?.embedded
            }
            val key = receipt.resourceKey ?: expectedKey
            if (receipt.resourceKey != null && expectedKey != null && receipt.resourceKey != expectedKey) {
                return@LaunchedEffect
            }
            when (receipt.resultKind) {
                MpxArtworkResultKind.ERROR, MpxArtworkResultKind.ABSENT -> {
                    if (receipt.branch == MpxArtworkBranch.PRINCIPAL && receipt.resourceKey != null) {
                        paletteState.principalFailed(receipt.resourceKey.cacheKey)
                    } else if (key != null) {
                        paletteState.reject(key.cacheKey)
                    } else {
                        paletteState.clearEvidence()
                    }
                }
                MpxArtworkResultKind.UNUSABLE -> {
                    if (key != null) paletteState.accept(key.cacheKey, MpxColorEvidence(MpxPaletteStatus.UNUSABLE))
                    else paletteState.clearEvidence()
                }
                MpxArtworkResultKind.SUCCESS -> {
                    if (key == null) {
                        paletteState.clearEvidence()
                        return@LaunchedEffect
                    }
                    if (receipt.resourceKey != null && receipt.resourceKey != key) return@LaunchedEffect
                    if (paletteState.hasValidEvidence(key.cacheKey)) return@LaunchedEffect
                    val cached = if (key.versioned) paletteCache.get(key) else null
                    if (cached != null) {
                        if (gate.isCurrent(receipt.owner)) paletteState.accept(key.cacheKey, cached)
                        return@LaunchedEffect
                    }
                    if (latestHighContrast.value) return@LaunchedEffect
                    val bitmap = receipt.bitmap
                    if (bitmap == null) {
                        if (gate.isCurrent(receipt.owner)) {
                            paletteState.accept(key.cacheKey, MpxColorEvidence(MpxPaletteStatus.UNUSABLE))
                        }
                        return@LaunchedEffect
                    }
                    val sample: AeroDynamicPaletteSample? = MpxPaletteWorkGate.mutex.withLock {
                        currentCoroutineContext().ensureActive()
                        AeroArtworkPaletteLoader.resolveVisibleBitmapSample(bitmap)
                    }
                    if (!gate.isCurrent(receipt.owner)) return@LaunchedEffect
                    val nowKey = latestKeys.value?.let { current ->
                        if (receipt.branch == MpxArtworkBranch.PRINCIPAL) current.principal else current.embedded
                    }
                    if (nowKey != key) return@LaunchedEffect
                    val evidence = mpxEvidenceFromSample(sample)
                    if (key.versioned) paletteCache.put(key, evidence)
                    paletteState.accept(key.cacheKey, evidence)
                }
            }
        } finally {
            paletteState.consumePending(receipt.owner)
        }
    }
    AlbumArtView(
        coverStyle = coverStyleFor(track.coverId.ifBlank { track.title }),
        imageModel = org.michimusic.mobile.ui.motion.aeroTrackArtworkCoverModel(
            track.source, track.coverId, track.sourceId,
        ),
        fallbackMediaUri = org.michimusic.mobile.ui.motion.aeroTrackArtworkFallbackUri(
            track.source, track.filepath,
        ),
        modifier = Modifier.size(sizeDp.dp).testTag("mini_player_artwork"),
        cornerRadius = 8.dp,
        borderWidth = 0.dp,
        contentDescription = null,
        mpxReceiptGate = gate,
        mpxPrincipalResourceKey = keys?.principal,
        mpxEmbeddedResourceKey = keys?.embedded,
        mpxReceiptReemitToken = highContrast,
        onMpxArtworkReceipt = { receipt ->
            if (gate.isCurrent(receipt.owner)) {
                if (receipt.resultKind == MpxArtworkResultKind.ERROR &&
                    receipt.branch == MpxArtworkBranch.PRINCIPAL) {
                    val key = receipt.resourceKey
                    val principal = latestKeys.value?.principal
                    if (key != null && principal != null && key == principal) {
                        paletteState.principalFailed(key.cacheKey)
                    }
                } else {
                    paletteState.pendingReceipt = receipt
                }
            }
        },
    )
}
