package org.michimusic.mobile.ui.components

internal data class UI9DeckNavigationGeometry(val stacked: Boolean, val heightDp: Int)

/** A horizontal row reserves 48dp for each of the two targets AND the position label.
 * Below that width use independent rows instead of overlapping expanded touch bounds. */
internal fun ui9DeckNavigationGeometry(widthDp: Float): UI9DeckNavigationGeometry =
    if (!widthDp.isFinite() || widthDp < 144f) UI9DeckNavigationGeometry(true, 144)
    else UI9DeckNavigationGeometry(false, 48)

internal fun <K> ui9DeckNavigationCurrent(
    expectedFront: K, currentFront: K?, expectedKeys: List<K>, currentKeys: List<K>,
    enabled: Boolean, busy: Boolean,
): Boolean = enabled && !busy && expectedKeys.size > 1 && expectedKeys == currentKeys &&
    expectedFront == currentFront && expectedKeys.count { it == expectedFront } == 1
