package org.michimusic.mobile.ui.coverflow

import org.michimusic.mobile.ui.components.ui9UniquePageIndex
import kotlin.math.abs

internal data class UI9CoverFlowIntent(val revision: Any, val albumId: String, val index: Int) {
    fun matches(currentRevision: Any, keys: List<String>): Boolean =
        revision === currentRevision && ui9UniquePageIndex(keys, albumId) == index
}

/** A centered observation requires the measured page key as well as a settled index. */
internal fun ui9CoverFlowCenteredIndex(current: Int, settled: Int, offset: Float,
    scrolling: Boolean, measuredKeyMatches: Boolean, count: Int): Int? =
    current.takeIf { it in 0 until count && it == settled && !scrolling &&
        measuredKeyMatches && offset.isFinite() && abs(offset) <= 0.001f }

internal sealed interface UI9CoverFlowEvent {
    data class Centered(val index: Int) : UI9CoverFlowEvent
    data class Select(val intent: UI9CoverFlowIntent) : UI9CoverFlowEvent
}

internal fun ui9CoverFlowEvent(request: UI9CoverFlowIntent?, centered: Int?): UI9CoverFlowEvent? =
    if (request != null) UI9CoverFlowEvent.Select(request) else centered?.let { UI9CoverFlowEvent.Centered(it) }

/** A keyboard/button step cannot select a page from a different catalog or unsettled frame. */
internal fun ui9CoverFlowStepIntent(revision: Any, expectedKeys: List<String>, liveKeys: List<String>,
    expectedIndex: Int, centered: Int?, step: Int): UI9CoverFlowIntent? {
    if (expectedKeys != liveKeys || expectedIndex != centered || expectedIndex !in liveKeys.indices ||
        (step != -1 && step != 1) || ui9UniquePageIndex(liveKeys, liveKeys[expectedIndex]) != expectedIndex) return null
    val target = expectedIndex + step
    val id = liveKeys.getOrNull(target) ?: return null
    return UI9CoverFlowIntent(revision, id, target).takeIf { it.matches(revision, liveKeys) }
}
