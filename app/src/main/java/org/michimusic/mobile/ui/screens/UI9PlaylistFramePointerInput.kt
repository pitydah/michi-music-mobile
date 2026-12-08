package org.michimusic.mobile.ui.screens

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope

/** Adjustment mode owns a two-axis drag inside the preview only, after touch slop. */
internal suspend fun PointerInputScope.ui9DetectPlaylistFrameDrag(
    current: () -> Boolean,
    authority: org.michimusic.mobile.ui.components.UI9GestureAuthority,
    scale: () -> Float,
    onDelta: (Float, Float) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = true)
    if (!current()) return@awaitEachGesture
    val permit = authority.capture() ?: return@awaitEachGesture
    val geometry = size
    val gesture = UI9PlaylistFrameGesture(geometry.width, geometry.height, viewConfiguration.touchSlop)
    try { while (!gesture.finished) {
        val event = awaitPointerEvent(PointerEventPass.Main)
        val change = event.changes.firstOrNull { it.id == down.id } ?: break
        val total = change.position - down.position
        val update = gesture.update(total.x, total.y, scale(),
            permit.current() && current() && size == geometry && !change.isConsumed &&
                event.changes.count { it.pressed || it.previousPressed } == 1,
            released = !change.pressed)
        if (update.consume) {
            if (!(if (change.pressed) permit.reserve() else permit.finish())) break
            change.consume()
            update.delta?.let { onDelta(it.x, it.y) }
        } else if (!gesture.finished) {
            // The parent can own the gesture before the preview reaches slop.
            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
        }
    } } finally { permit.abandon() }
}
