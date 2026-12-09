package org.michimusic.mobile.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.util.VelocityTracker

/** Attach outside graphicsLayer so animation does not move the coordinate space under the finger. */
internal suspend fun PointerInputScope.ui9DetectDeckDrag(
    axis: UI9DeckAxis,
    canStart: () -> Boolean,
    authority: UI9GestureAuthority,
    onDragStart: () -> Unit = {},
    onDrag: (Float) -> Unit,
    onDragEnd: (UI9DeckRelease) -> Unit,
    onDragCancel: () -> Unit,
    permissiveRelease: Boolean = false,
) = awaitEachGesture {
    // Child clickable can consume down; do not steal taps before directional slop.
    val down = awaitFirstDown(requireUnconsumed = false)
    if (!canStart()) return@awaitEachGesture
    val permit = authority.capture() ?: return@awaitEachGesture
    val geometry = size
    if (geometry.width <= 0 || geometry.height <= 0) return@awaitEachGesture
    val tracker = VelocityTracker()
    tracker.addPosition(down.uptimeMillis, down.position)
    var owned = false
    var completed = false
    var previous = 0f
    var lastEventUptime = down.uptimeMillis
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            val previousUptime = lastEventUptime
            lastEventUptime = change.uptimeMillis
            if (!permit.current() || !canStart() || size != geometry ||
                (!permissiveRelease && change.isConsumed) ||
                event.changes.count { it.pressed || it.previousPressed } != 1) break
            val delta = change.position - down.position
            if (!delta.x.isFinite() || !delta.y.isFinite()) break
            tracker.addPosition(change.uptimeMillis, change.position)
            val along = if (axis == UI9DeckAxis.HORIZONTAL) delta.x else delta.y
            if (!change.pressed) {
                val v = runCatching { tracker.calculateVelocity() }.getOrNull()
                // A consumed release with no time delta and no fling is the
                // platform's cancellation path. A clickable child may also
                // consume a real swipe release, but that release carries fling.
                val cancelSpeed = kotlin.math.abs(v?.x ?: 0f) + kotlin.math.abs(v?.y ?: 0f)
                if (permissiveRelease && owned && change.isConsumed &&
                    change.uptimeMillis == previousUptime && cancelSpeed < 100f) break
                if (owned && permit.finish()) {
                    change.consume()
                    onDrag(along - previous)
                    // A clickable child may consume movement and snap the final
                    // position back to touch slop. The peak travel already applied
                    // to the deck is the authoritative displacement.
                    val peak = kotlin.math.abs(previous)
                    val release = UI9DeckRelease(
                        if (axis == UI9DeckAxis.HORIZONTAL && peak > kotlin.math.abs(delta.x)) previous else delta.x,
                        if (axis == UI9DeckAxis.VERTICAL && peak > kotlin.math.abs(delta.y)) previous else delta.y,
                        v?.x ?: 0f,
                        v?.y ?: 0f,
                        permit,
                    )
                    completed = true
                    onDragEnd(release)
                }
                break
            }
            if (!owned) {
                val claim = ui9DeckClaim(axis, delta.x, delta.y, viewConfiguration.touchSlop)
                when (claim) {
                    UI9DeckClaim.REJECT -> break
                    UI9DeckClaim.WAIT -> {
                        if (!permissiveRelease) {
                            val final = awaitPointerEvent(PointerEventPass.Final)
                            if (final.changes.any { it.isConsumed }) break
                        }
                        continue
                    }
                    UI9DeckClaim.OWN -> {
                        if (!permit.reserve()) break
                        owned = true
                        onDragStart()
                    }
                }
            }
            change.consume()
            onDrag(along - previous)
            previous = along
        }
    } finally {
        if (!completed) permit.abandon()
        if (owned && !completed) onDragCancel()
    }
}

/** Window-scoped sibling contact authority and live card eligibility. The
 * observer survives a role change of the same keyed card; no stale down can
 * become an open when that card becomes front. */
internal fun androidx.compose.ui.Modifier.ui9DeckActivationGuard(
    blocked: () -> Boolean,
    dragOwned: () -> Boolean = { false },
    suppressGuardedRelease: Boolean = true,
): androidx.compose.ui.Modifier = composed {
    val latestBlocked = rememberUpdatedState(blocked)
    val latestDragOwned = rememberUpdatedState(dragOwned)
    val touch = LocalUI9TouchScope.current
    val gate = remember(touch) { UI9DeckContactGate() }
    SideEffect { if (latestBlocked.value()) gate.revoke() }
    pointerInput(gate) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            gate.begin(latestBlocked.value() || touch?.blocked == true,
                currentEvent.changes.count { it.pressed || it.previousPressed })
            try {
                // Native click and parent scroll receive the original down and all movement.
                awaitPointerEvent(PointerEventPass.Final)
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val primary = event.changes.firstOrNull { it.id == down.id }
                    gate.observe(latestBlocked.value() || touch?.blocked == true,
                        event.changes.count { it.pressed || it.previousPressed },
                        primary?.let { (it.position - down.position).getDistance() } ?: Float.NaN,
                        viewConfiguration.touchSlop)
                    if (suppressGuardedRelease && gate.suppressRelease(latestDragOwned.value())) {
                        event.changes.filter { !it.pressed && it.previousPressed }.forEach { it.consume() }
                    }
                    awaitPointerEvent(PointerEventPass.Final)
                } while (event.changes.any { it.pressed })
            } finally { gate.reset() }
        }
    }
}

/** Child callbacks must use live eligibility, including semantic activation.
 * Rear cards remain visual; the provider never changes the card's artwork. */
internal val LocalUI9DeckAdmission = staticCompositionLocalOf<(() -> Boolean)?> { null }

@Composable
internal fun UI9DeckContentAdmission(allowed: () -> Boolean, content: @Composable () -> Unit) {
    val latest = rememberUpdatedState(allowed)
    val admission = remember { { latest.value() } }
    CompositionLocalProvider(LocalUI9DeckAdmission provides admission, content = content)
}
