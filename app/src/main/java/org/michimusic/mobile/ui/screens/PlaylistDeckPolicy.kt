package org.michimusic.mobile.ui.screens

import org.michimusic.mobile.ui.components.UI9DeckRelease
import org.michimusic.mobile.ui.components.ui9PlaylistSwipeAccepted

/** Pure contracts for the circular playlist deck; no playback or data mutation. */
internal object PlaylistDeckPolicy {
    fun shouldCommit(offsetX: Float, offsetY: Float, widthPx: Float, heightPx: Float): Boolean =
        ui9PlaylistSwipeAccepted(UI9DeckRelease(offsetX, offsetY, 0f, 0f), widthPx, heightPx, 1f)

    fun <K> canAdvance(order: List<K>, expectedFront: K, enabled: Boolean): Boolean =
        enabled && order.size > 1 && order.firstOrNull() == expectedFront

    fun <K> advance(order: List<K>, expectedFront: K, enabled: Boolean): List<K> =
        if (canAdvance(order, expectedFront, enabled)) order.drop(1) + expectedFront else order

    /** Accessibility reverse action; never mutates source or bypasses current-front checks. */
    fun <K> retreat(order: List<K>, expectedFront: K, enabled: Boolean): List<K> =
        if (canAdvance(order, expectedFront, enabled)) listOf(order.last()) + order.dropLast(1) else order
}
