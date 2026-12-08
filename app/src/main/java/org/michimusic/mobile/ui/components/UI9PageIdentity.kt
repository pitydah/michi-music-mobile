package org.michimusic.mobile.ui.components

/** A page number is presentation, never an identity or action permission. */
internal fun ui9UniquePageIndex(keys: List<String>, key: String?): Int? {
    if (key.isNullOrBlank()) return null
    val index = keys.indexOf(key)
    return index.takeIf { it >= 0 && keys.lastIndexOf(key) == it }
}

internal fun ui9RestoredPage(keys: List<String>, preferred: String?, fallback: Int): Int? =
    if (keys.isEmpty()) null else ui9UniquePageIndex(keys, preferred) ?: fallback.coerceIn(0, keys.lastIndex)

internal fun <T> ui9CurrentPageItem(items: List<T>, expected: T, settled: Int,
                                    key: (T) -> String): T? {
    val index = ui9UniquePageIndex(items.map(key), key(expected)) ?: return null
    return items[index].takeIf { index == settled && it == expected }
}
