package org.michimusic.mobile.ui.components

internal fun ui9AdjacentPageKey(keys: List<String>, page: Int, delta: Int): String? {
    if (page !in keys.indices || delta !in listOf(-1, 1) || keys[page].isBlank() || keys.count { it == keys[page] } != 1) return null
    val next = page + delta
    val key = keys.getOrNull(next)?.takeIf { it.isNotBlank() } ?: return null
    return key.takeIf { keys.count { candidate -> candidate == key } == 1 }
}

/** Bound the visual indicator independently of collection size; no loss of navigation. */
internal fun ui9PageIndicatorWindow(count: Int, page: Int): IntRange {
    if (count <= 0) return IntRange.EMPTY
    val length = minOf(count, 7)
    val start = (page.coerceIn(0, count - 1) - length / 2).coerceIn(0, count - length)
    return start until start + length
}
