package org.michimusic.mobile.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.MichiMotion
import org.michimusic.mobile.ui.theme.MichiTypography
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * UI6: bounded, local-first Compose deck. Only the front item is actionable.
 * Cards never mutate library data, trigger discovery, or start playback on swipe.
 */
@Composable
fun <T> MichiCardDeck(
    items: List<T>,
    itemKey: (T) -> String,
    selectedKey: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    circularArtwork: Boolean = false,
    navigationButtons: Boolean = true,
    onOpenSelected: ((T) -> Unit)? = null,
    itemLabel: (T) -> String = itemKey,
    cardContent: @Composable (T, Boolean) -> Unit,
) {
    if (items.isEmpty()) return
    val safeItems = remember(items) { michiCardDistinctItems(items, itemKey) }
    if (safeItems.isEmpty()) return
    val itemKeys = remember(safeItems) { safeItems.map(itemKey) }
    val index = remember(itemKeys, selectedKey) {
        selectedKey?.let { itemKeys.indexOf(it) }?.coerceAtLeast(0) ?: 0
    }
    val frontKey = itemKeys[index]
    val preferences = LocalVisualPreferences.current
    // High contrast must NOT discard depth: it keeps the fan with white outlines,
    // zero rotation, and no motion. Only the user's reduced-motion setting flattens it.
    val motionEnabled = !preferences.reducedMotion && !preferences.highContrast
    val visibleCount = michiCardVisibleCount(safeItems.size, preferences.reducedMotion)
    // Transient state belongs to the exact selected identity and catalog key order.
    // A new scope or external selection cannot inherit an unfinished swipe.
    val swipeAnim = remember(itemKeys, frontKey, motionEnabled) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val hapticsEnabled by rememberUpdatedState(preferences.hapticsEnabled)
    var dragPx by remember(itemKeys, frontKey, motionEnabled) { mutableFloatStateOf(0f) }
    var isDragging by remember(itemKeys, frontKey, motionEnabled) { mutableStateOf(false) }
    var isSettling by remember(itemKeys, frontKey, motionEnabled) { mutableStateOf(false) }
    // The epoch must survive a front replacement: a gesture captured on the
    // previous front has to become stale instead of reusing epoch 0.
    var selectionEpoch by remember { mutableIntStateOf(0) }
    var transitionJob by remember(itemKeys, frontKey, motionEnabled) { mutableStateOf<Job?>(null) }

    val latestItems by rememberUpdatedState(safeItems)
    val latestItemKey by rememberUpdatedState(itemKey)
    val latestKeys by rememberUpdatedState(itemKeys)
    val latestFront by rememberUpdatedState(frontKey)
    val latestSelect by rememberUpdatedState(onSelect)
    val latestOpen by rememberUpdatedState(onOpenSelected)
    val semanticAuthority = rememberUI9GestureAuthority()
    fun openCurrent() {
        if (isDragging || isSettling || latestFront != frontKey || latestKeys != itemKeys) return
        val item = latestItems.singleOrNull { latestItemKey(it) == frontKey } ?: return
        latestOpen?.invoke(item)
    }

    LaunchedEffect(frontKey, itemKeys) {
        // An external selection or catalog replacement invalidates every
        // gesture captured for the previous front, even while the finger is
        // still down or the card is settling.
        selectionEpoch++
        if (isDragging) {
            isDragging = false
            dragPx = 0f
        }
    }

    DisposableEffect(itemKeys, frontKey, motionEnabled) {
        // Effect disposal runs when the keyed selection/catalog is replaced or leaves UI.
        onDispose {
            selectionEpoch++
            transitionJob?.cancel()
            transitionJob = null
            isDragging = false
            isSettling = false
            dragPx = 0f
        }
    }

    // The deck is controlled by the parent. A rejected/no-op selection must not
    // permanently lock the navigation controls awaiting a new frontKey.
    LaunchedEffect(isSettling, frontKey, itemKeys) {
        if (isSettling && transitionJob == null) {
            withFrameNanos { /* Allow the parent one composition frame to acknowledge selection. */ }
            if (isSettling && transitionJob == null && latestFront == frontKey) {
                isSettling = false
            }
        }
    }

    val navigationEpoch = selectionEpoch
    fun advance(step: Int): Boolean {
        if (navigationEpoch != selectionEpoch || semanticAuthority.captureLifetime() == null || safeItems.size < 2 || isSettling || isDragging || latestFront != frontKey || latestKeys != itemKeys) return false
        val target = michiCardStepKey(latestItems, frontKey, latestItemKey, step)?.takeIf { it != frontKey } ?: return false
        selectionEpoch++
        transitionJob?.cancel()
        transitionJob = null
        isSettling = true // Wait for parent acknowledgment; one-frame recovery handles rejected selection.
        latestSelect(target)
        return true
    }

    BoxWithConstraints(modifier = modifier) {
        val accessibilityScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val smallestHeight = (if (maxWidth < 128.dp) 172f else 132f) +
            64f * (accessibilityScale - 1f)
        if (maxHeight < smallestHeight.dp) {
            CompactDeckFallback(
                position = index + 1,
                count = safeItems.size,
                label = itemLabel(safeItems[index]),
                circularArtwork = circularArtwork,
                enabled = safeItems.size > 1 && !isSettling && !isDragging,
                onPrevious = { advance(-1) },
                onNext = { advance(1) },
                onOpen = onOpenSelected?.let { { openCurrent() } },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(
            modifier = Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            val (stageWidth, stageHeight) = michiCardStageSize(
                maxWidth, maxHeight, circularArtwork, LocalDensity.current.fontScale,
            )
            val widthPx = with(LocalDensity.current) { stageWidth.toPx() }
            if (michiCardNeedsCompactFallback(stageWidth, stageHeight)) {
                CompactDeckFallback(
                    position = index + 1,
                    count = safeItems.size,
                    label = itemLabel(safeItems[index]),
                    circularArtwork = circularArtwork,
                    enabled = false,
                    onPrevious = null,
                    onNext = null,
                    onOpen = onOpenSelected?.let { { openCurrent() } },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(Modifier.width(stageWidth).height(stageHeight).clipToBounds()) {
                    Box(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp,
                        top = 8.dp, bottom = 32.dp)) {
                    // UI8/C2: the preview direction is the only thing this composition
                    // needs to know about the live drag, and its value changes exactly
                    // when the sign flips. Measured on device: a drag that keeps the same
                    // sign re-executes no card body today. Deriving the boolean keeps the
                    // live offset out of composition, so that stays true even if the card
                    // content later grows a cheaper-to-read dependency on the drag.
                    val draggingRight by remember(itemKeys, frontKey, motionEnabled) {
                        derivedStateOf { dragPx > 0f }
                    }
                    val previewDirection = if (draggingRight) -1 else 1
                    for (depth in (visibleCount - 1) downTo 0) {
                        val item = safeItems[michiCardPreviewIndex(index, depth, previewDirection, safeItems.size)]
                        val isFront = depth == 0
                        val cardKey = itemKey(item)
                        val style = michiCardDepthStyle(
                            depth, circularArtwork,
                            motionEnabled = !preferences.reducedMotion,
                            highContrast = preferences.highContrast,
                        )
                        key(cardKey) {
                            val touchScope = LocalUI9TouchScope.current
                            val gestureAuthority = rememberUI9GestureAuthority()
                            fun blockContact() = !isFront || isSettling || latestFront != frontKey || latestKeys != itemKeys
                            fun cardAllowed() = !blockContact() && !isDragging
                            Box(
                                modifier = Modifier.fillMaxSize()
                                    .offset(x = style.offsetX, y = style.offsetY)
                                    .zIndex((visibleCount - depth).toFloat())
                                    .then(
                                        if (isFront && safeItems.size > 1 && !isSettling) {
                                            Modifier.pointerInput(frontKey, itemKeys, widthPx, motionEnabled, gestureAuthority) {
                                                var gestureKey = frontKey
                                                var gestureKeys = itemKeys
                                                var gestureEpoch = selectionEpoch
                                                var thresholdNotified = false
                                                ui9DetectDeckDrag(
                                                    axis = UI9DeckAxis.HORIZONTAL,
                                                    authority = gestureAuthority,
                                                    canStart = { touchScope?.blocked != true && !isSettling && latestFront == frontKey && latestKeys == itemKeys && widthPx > 0f },
                                                    onDragStart = {
                                                        gestureKey = frontKey
                                                        gestureKeys = itemKeys
                                                        gestureEpoch = selectionEpoch
                                                        isDragging = true
                                                        dragPx = 0f
                                                        thresholdNotified = false
                                                    },
                                                    permissiveRelease = true,
                                                    onDrag = { delta ->
                                                        if (!isDragging || isSettling || !michiCardGestureIsCurrent(
                                                                MichiCardGestureToken(gestureKey, gestureKeys, gestureEpoch),
                                                                latestFront, latestKeys, selectionEpoch,
                                                            )) return@ui9DetectDeckDrag
                                                        dragPx = (dragPx + delta).coerceIn(-widthPx, widthPx)
                                                        if (!thresholdNotified && abs(dragPx) >= widthPx * 0.20f) {
                                                            if (hapticsEnabled) {
                                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                            }
                                                            thresholdNotified = true
                                                        }
                                                    },
                                                    onDragEnd = { release ->
                                                        if (!isDragging || isSettling) return@ui9DetectDeckDrag
                                                        if (!michiCardGestureIsCurrent(
                                                                MichiCardGestureToken(gestureKey, gestureKeys, gestureEpoch),
                                                                latestFront, latestKeys, selectionEpoch,
                                                            )) {
                                                            isDragging = false
                                                            dragPx = 0f
                                                            return@ui9DetectDeckDrag
                                                        }
                                                        val step = if (release.isDirectional(UI9DeckAxis.HORIZONTAL))
                                                            michiCardSwipeStep(release.dx, release.velocityX, widthPx) else 0
                                                        val released = dragPx
                                                        val token = MichiCardGestureToken(gestureKey, gestureKeys, selectionEpoch)
                                                        val capturedEpoch = token.epoch
                                                        isDragging = false
                                                        isSettling = true
                                                        transitionJob?.cancel()
                                                        transitionJob = scope.launch {
                                                            try {
                                                                if (!release.lifetimeCurrent() || !michiCardGestureIsCurrent(token, latestFront, latestKeys,
                                                                        selectionEpoch)) return@launch
                                                                swipeAnim.snapTo(if (motionEnabled) released else 0f)
                                                                if (step != 0) {
                                                                    if (motionEnabled) swipeAnim.animateTo(
                                                                        -step * widthPx * 1.12f,
                                                                        tween(
                                                                            durationMillis = MichiMotion.durationStandard,
                                                                            easing = MichiMotion.easingDecelerate,
                                                                        ),
                                                                    )
                                                                    if (release.lifetimeCurrent() && michiCardGestureIsCurrent(token, latestFront,
                                                                            latestKeys, selectionEpoch)) {
                                                                        val next = michiCardStepKey(
                                                                            latestItems, gestureKey, latestItemKey, step,
                                                                        )
                                                                        swipeAnim.snapTo(0f)
                                                                        if (next != null && release.lifetimeCurrent() && michiCardGestureIsCurrent(token, latestFront, latestKeys, selectionEpoch)) latestSelect(next)
                                                                    }
                                                                } else if (motionEnabled) {
                                                                    swipeAnim.animateTo(
                                                                        0f, tween(
                                                                            durationMillis = MichiMotion.durationFast,
                                                                            easing = MichiMotion.easingDecelerate,
                                                                        ),
                                                                    )
                                                                } else swipeAnim.snapTo(0f)
                                                                if (!release.lifetimeCurrent() && capturedEpoch == selectionEpoch) swipeAnim.snapTo(0f)
                                                            } catch (cancelled: CancellationException) {
                                                                throw cancelled
                                                            } finally {
                                                                if (capturedEpoch == selectionEpoch) {
                                                                    dragPx = 0f
                                                                    isSettling = false
                                                                }
                                                            }
                                                        }
                                                    },
                                                    onDragCancel = {
                                                        if (!isDragging) return@ui9DetectDeckDrag
                                                        isDragging = false
                                                        if (!michiCardGestureIsCurrent(MichiCardGestureToken(gestureKey, gestureKeys, gestureEpoch),
                                                                latestFront, latestKeys, selectionEpoch)) {
                                                            dragPx = 0f
                                                            return@ui9DetectDeckDrag
                                                        }
                                                        val capturedEpoch = ++selectionEpoch // Cancels any older commit token.
                                                        isSettling = true
                                                        transitionJob?.cancel()
                                                        transitionJob = scope.launch {
                                                            try {
                                                                if (motionEnabled) swipeAnim.animateTo(
                                                                        0f, tween(
                                                                            durationMillis = MichiMotion.durationFast,
                                                                            easing = MichiMotion.easingDecelerate,
                                                                        ),
                                                                    )
                                                                else swipeAnim.snapTo(0f)
                                                            } finally {
                                                                if (capturedEpoch == selectionEpoch) {
                                                                    dragPx = 0f
                                                                    isSettling = false
                                                                }
                                                            }
                                                        }
                                                    },
                                                )
                                            }
                                        } else Modifier,
                                    )
                                    .graphicsLayer {
                                        scaleX = style.scale
                                        scaleY = style.scale
                                        rotationZ = if (isFront && motionEnabled && widthPx > 0f) {
                                            ((if (isDragging) dragPx else swipeAnim.value) / widthPx * 10f)
                                                .coerceIn(-10f, 10f)
                                        } else style.rotation
                                        translationX = if (isFront && motionEnabled)
                                            if (isDragging) dragPx else swipeAnim.value else 0f
                                    }
                                    .ui9DeckActivationGuard(blocked = ::blockContact, dragOwned = { isFront && isDragging }, suppressGuardedRelease = false)
                                    .testTag(if (isFront) "michi_card_front" else "michi_card_back_$depth")
                                    .then(if (cardAllowed()) Modifier else Modifier.clearAndSetSemantics {}),
                            ) { UI9DeckContentAdmission(::cardAllowed) { cardContent(item, isFront) } }
                        }
                    }
                    }
                }
            }
        }
        BoxWithConstraints(modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            val compact = maxWidth < 360.dp || LocalDensity.current.fontScale >= 1.45f
            if (!navigationButtons) {
                Text(
                    "${index + 1} / ${safeItems.size}",
                    style = MichiTypography.metadata,
                    color = TextSecondary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "${index + 1} de ${safeItems.size} artistas"
                        customActions = if (isSettling || isDragging) emptyList() else listOf(
                            CustomAccessibilityAction("Artista siguiente") { semanticAuthority.semantic() && advance(1) },
                            CustomAccessibilityAction("Artista anterior") { semanticAuthority.semantic() && advance(-1) },
                        )
                    }.testTag("michi_card_position"),
                )
            } else if (maxWidth < 128.dp) {
                // Two 48dp touch targets cannot fit beside a counter on tiny windows.
                Column(horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    DeckNavigationButton(previous = true, compact = true,
                        circularArtwork = circularArtwork,
                        enabled = safeItems.size > 1 && !isSettling && !isDragging,
                        onClick = { advance(-1) })
                    DeckNavigationButton(previous = false, compact = true,
                        circularArtwork = circularArtwork,
                        enabled = safeItems.size > 1 && !isSettling && !isDragging,
                        onClick = { advance(1) })
                }
            } else Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
            ) {
                DeckNavigationButton(
                    previous = true,
                    compact = compact,
                    circularArtwork = circularArtwork,
                    enabled = safeItems.size > 1 && !isSettling && !isDragging,
                    onClick = { advance(-1) },
                )
                Text(
                    "${index + 1} / ${safeItems.size}",
                    style = MichiTypography.metadata,
                    color = TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.weight(1f).semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "${index + 1} de ${safeItems.size} ${if (circularArtwork) "artistas" else "álbumes"}"
                    }.testTag("michi_card_position"),
                )
                DeckNavigationButton(
                    previous = false,
                    compact = compact,
                    circularArtwork = circularArtwork,
                    enabled = safeItems.size > 1 && !isSettling && !isDragging,
                    onClick = { advance(1) },
                )
            }
        }
        }
        }
    }
}
