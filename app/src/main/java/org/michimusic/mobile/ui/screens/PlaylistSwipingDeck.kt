package org.michimusic.mobile.ui.screens

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import org.michimusic.mobile.ui.components.UI9DeckAxis
import org.michimusic.mobile.ui.components.ui9DetectDeckDrag
import org.michimusic.mobile.ui.components.ui9DeckActivationGuard
import org.michimusic.mobile.ui.components.UI9DeckContentAdmission
import org.michimusic.mobile.ui.components.LocalUI9TouchScope
import org.michimusic.mobile.ui.components.ui9PlaylistSwipeAccepted
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.michimusic.mobile.ui.theme.LocalVisualPreferences
import org.michimusic.mobile.ui.theme.UI8VisualSpec
import kotlin.math.abs

/**
 * UI8 minimal MIT SwipingCards-compatible behavior for the app's Kotlin 2.1 toolchain.
 * Upstream: https://github.com/makzimi/SwipingCards (v0.3.0).
 * Keep caller data immutable. A swipe only rotates the local, keyed visual order.
 * Copyright attribution and license: assets/third_party/swipingcards_LICENSE.txt.
 */
@Composable
internal fun <T> PlaylistSwipingDeck(
    cards: List<T>,
    key: (T) -> Any,
    modifier: Modifier = Modifier,
    maxVisibleCards: Int = 3,
    isSwipeEnabled: Boolean = true,
    cardContent: @Composable (T) -> Unit,
) {
    require(maxVisibleCards >= 1)
    // The caller owns immutable playlist identities and their chosen sort order.
    val ids = remember(cards) { cards.map(key).distinct() }
    val byKey = remember(cards) { cards.associateBy(key) }
    val indexById = remember(ids) { ids.withIndex().associate { (i, id) -> id to (i + 1) } }
    val order = remember { mutableStateListOf<Any>().also { it.addAll(ids) } }
    var lastExternalIds by remember { mutableStateOf(ids) }
    var activeSettleJob by remember { mutableStateOf<Job?>(null) }
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var settling by remember { mutableStateOf(false) }
    val latestSwipeEnabled by rememberUpdatedState(isSwipeEnabled)
    var dragging by remember { mutableStateOf(false) }
    var navigationRevision by remember { mutableStateOf(Any()) }
    val latestIds by rememberUpdatedState(ids)
    val latestMotion by rememberUpdatedState(LocalVisualPreferences.current.reducedMotion)

    LaunchedEffect(ids) {
        if (lastExternalIds != ids) {
            // A new playlist, deletion or external sort revokes in-flight gestures.
            // An obsolete animation must never rotate the new deck or leave it offset.
            activeSettleJob?.cancel()
            activeSettleJob = null
            dragging = false
            navigationRevision = Any()
            settling = false
            offsetX = 0f
            offsetY = 0f
            order.clear()
            order.addAll(ids)
            lastExternalIds = ids
        }
    }

    val visualPreferences = LocalVisualPreferences.current
    val reducedMotion = visualPreferences.reducedMotion
    val latestHapticsEnabled by rememberUpdatedState(visualPreferences.hapticsEnabled)
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    // UI8-KILLCRITIC: the front card defines the deck size. It is laid out in the
    // normal flow, so the container measures exactly the hero card — the same
    // contract Lista uses — and the back cards are drawn with matchParentSize
    // behind it. The size is read through onSizeChanged because a caller that
    // wraps the deck in a vertical scroll hands down an infinite maxHeight.
    var deckSize by remember { mutableStateOf(IntSize.Zero) }
    BoxWithConstraints(modifier = modifier) {
    val boundedHeight = constraints.hasBoundedHeight
    Column(Modifier.fillMaxWidth(), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        val density = LocalDensity.current.density
        val widthPx = deckSize.width.toFloat().coerceAtLeast(1f)
        val heightPx = deckSize.height.toFloat().coerceAtLeast(1f)
        val visible = order.take(maxVisibleCards).filter { it in byKey }

        fun settle(frontId: Any, commit: Boolean, backward: Boolean = false, current: () -> Boolean = { true }) {
            if (settling || latestIds != ids) return
            settling = true
            val vx = offsetX
            val vy = offsetY
            val acceptedCommit = commit && lastExternalIds == ids &&
                PlaylistDeckPolicy.canAdvance(order, frontId, latestSwipeEnabled)
            // Assign the Job before it can run: reduced-motion completion can be immediate.
            val job = scope.launch(start = CoroutineStart.LAZY) {
                try {
                    if (!reducedMotion) {
                        val finalX = if (acceptedCommit) {
                            if (abs(vx) >= abs(vy))
                                (if (vx == 0f && backward) -1.25f else if (vx >= 0f) 1.25f else -1.25f) * widthPx
                            else vx
                        } else 0f
                        val finalY = if (acceptedCommit && abs(vy) > abs(vx))
                            (if (vy >= 0f) 1.25f else -1.25f) * heightPx
                            else if (acceptedCommit) vy else 0f
                        coroutineScope {
                            launch {
                                val anim = Animatable(vx)
                                if (acceptedCommit) anim.animateTo(finalX, tween(UI8VisualSpec.deckExitMillis)) { offsetX = value }
                                else anim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) { offsetX = value }
                            }
                            launch {
                                val anim = Animatable(vy)
                                if (acceptedCommit) anim.animateTo(finalY, tween(UI8VisualSpec.deckExitMillis)) { offsetY = value }
                                else anim.animateTo(0f, spring(stiffness = Spring.StiffnessMedium)) { offsetY = value }
                            }
                        }
                    }
                    // The action can become disabled (e.g. playlist overflow menu opens)
                    // while the outgoing card is still animating. Recheck before commit.
                    if (acceptedCommit && current() && latestSwipeEnabled && latestIds == ids && lastExternalIds == ids &&
                        latestMotion == reducedMotion && activeSettleJob === coroutineContext[Job] &&
                        PlaylistDeckPolicy.canAdvance(order, frontId, true)
                    ) {
                        val next = if (backward) PlaylistDeckPolicy.retreat(order, frontId, true)
                            else PlaylistDeckPolicy.advance(order, frontId, true)
                        navigationRevision = Any()
                        order.clear()
                        order.addAll(next)
                        if (latestHapticsEnabled) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    }
                } finally {
                    // A cancelled old job must not overwrite the offsets of a new one.
                    if (activeSettleJob === coroutineContext[Job]) {
                        offsetX = 0f
                        offsetY = 0f
                        settling = false
                        activeSettleJob = null
                    }
                }
            }
            activeSettleJob = job
            job.start()
        }

        Box(Modifier.fillMaxWidth().then(if (boundedHeight) Modifier.weight(1f, fill = false) else Modifier)
            .onSizeChanged { deckSize = it }) {
        visible.asReversed().forEachIndexed { reverseIndex, id ->
            val position = visible.size - 1 - reverseIndex
            val item = byKey[id] ?: return@forEachIndexed
            androidx.compose.runtime.key(id) {
                val isFront = position == 0
                val cardNavigationRevision = navigationRevision
                val touchScope = LocalUI9TouchScope.current
                val gestureAuthority = org.michimusic.mobile.ui.components.rememberUI9GestureAuthority()
                fun cardAllowed() = cardNavigationRevision === navigationRevision && isFront && !settling && !dragging && latestIds == ids &&
                    lastExternalIds == ids && order.firstOrNull() == id
                fun blockContact() = cardNavigationRevision !== navigationRevision || !isFront || settling || latestIds != ids ||
                    lastExternalIds != ids || order.firstOrNull() != id
                fun currentDrag() = cardNavigationRevision === navigationRevision && isFront && !settling && deckSize.width > 0 && deckSize.height > 0 &&
                    latestIds == ids && lastExternalIds == ids && latestMotion == reducedMotion && PlaylistDeckPolicy.canAdvance(order, id, latestSwipeEnabled)
                val canDrag = currentDrag()
                val pull = (abs(offsetX) / widthPx).coerceIn(0f, 1f)
                // Only the front card takes part in measurement; the cards behind it
                // mirror the measured size instead of imposing one of their own.
                val layer = Modifier
                    .then(if (isFront) Modifier.fillMaxWidth() else Modifier.matchParentSize())
                    .zIndex((maxVisibleCards - position).toFloat())
                    .then(if (isFront) Modifier.pointerInput(id, ids, widthPx, heightPx, reducedMotion, gestureAuthority) {
                        ui9DetectDeckDrag(UI9DeckAxis.HORIZONTAL, { currentDrag() && touchScope?.blocked != true }, gestureAuthority,
                            onDragStart = { dragging = true },
                            onDrag = { amount ->
                                offsetX = (offsetX + amount).coerceIn(-widthPx * 1.4f, widthPx * 1.4f)
                            },
                            onDragEnd = { release ->
                                dragging = false
                                settle(id, ui9PlaylistSwipeAccepted(release, widthPx, heightPx, density), current = release::lifetimeCurrent)
                            },
                            onDragCancel = {
                                dragging = false
                                // A cancelled composition/list must not animate the new front.
                                if (latestIds == ids && lastExternalIds == ids && !settling && order.firstOrNull() == id) settle(id, false)
                                else if (!settling && latestIds == ids && order.firstOrNull() == id) { offsetX = 0f; offsetY = 0f }
                            },
                        )
                    } else Modifier)
                    .graphicsLayer {
                        val depth = position.toFloat()
                        scaleX = 1f - depth * 0.055f + if (!isFront) pull * 0.01f else 0f
                        scaleY = 1f - depth * 0.055f + if (!isFront) pull * 0.01f else 0f
                        translationY = if (isFront) offsetY else depth * 15.dp.toPx()
                        translationX = if (isFront) offsetX else depth * 5.dp.toPx()
                        rotationY = if (isFront && !reducedMotion)
                            -(offsetX / widthPx).coerceIn(-1f, 1f) * 24f else 0f
                        rotationZ = if (isFront && !reducedMotion)
                            (offsetX / widthPx).coerceIn(-1f, 1f) * 7f else 0f
                        cameraDistance = 12f * density
                    }
                    .ui9DeckActivationGuard(blocked = ::blockContact, dragOwned = { isFront && dragging })
                    .then(if (cardAllowed()) Modifier
                        .testTag("playlist_swiping_front")
                        .semantics {
                            stateDescription = "Playlist ${indexById[id] ?: 1} de ${ids.size}"
                            if (latestSwipeEnabled) customActions = listOf(
                                CustomAccessibilityAction("Siguiente playlist") {
                                    val current = gestureAuthority.captureLifetime()
                                    if (dragging || order.firstOrNull() != id || !gestureAuthority.semantic() || current == null) false
                                    else { settle(id, true, current = current); true }
                                },
                                CustomAccessibilityAction("Playlist anterior") {
                                    val current = gestureAuthority.captureLifetime()
                                    if (dragging || order.firstOrNull() != id || !gestureAuthority.semantic() || current == null) false
                                    else { settle(id, true, backward = true, current = current); true }
                                },
                            )
                        }
                        // Rear and in-flight cards are not accessibility targets.
                        else Modifier.clearAndSetSemantics { })
                Box(modifier = layer) { UI9DeckContentAdmission(::cardAllowed) { cardContent(item) } }
            }
        }
        }
        // The extra drawing clearance separates the rear-card graphics from native hitboxes.
        if (ids.size > 1) {
            Spacer(Modifier.height(26.dp))
            val front = order.firstOrNull()
            val revision = navigationRevision
            val authority = org.michimusic.mobile.ui.components.rememberUI9GestureAuthority()
            if (front != null && front in ids) {
                fun allowed() = revision === navigationRevision && lastExternalIds == ids &&
                    latestMotion == reducedMotion && deckSize.width > 0 && deckSize.height > 0 &&
                    org.michimusic.mobile.ui.components.ui9DeckNavigationCurrent(
                        front, order.firstOrNull(), ids, latestIds, latestSwipeEnabled, dragging || settling)
                fun navigate(backward: Boolean) {
                    val live = authority.captureLifetime() ?: return
                    if (allowed()) settle(front, true, backward = backward, current = live)
                }
                org.michimusic.mobile.ui.components.UI9DeckNavigationControls(
                    identity = revision, position = indexById[front] ?: 1, count = ids.size,
                    label = "Playlist", previousLabel = "Playlist anterior", nextLabel = "Siguiente playlist",
                    enabled = allowed(), tag = "ui9_playlist_deck_nav",
                    onPrevious = { navigate(true) }, onNext = { navigate(false) },
                )
            }
        }
    }
    }
}
