package org.michimusic.mobile.artist.artwork

/** Shared automatic selection bounds. Do not silently stretch a square image
 * into a hero. Existing/manual selections are not invalidated by this policy. */
internal fun artistArtworkFitsSlot(slot: ArtworkSlot, width: Int, height: Int): Boolean {
    if (width < 320 || height < 320 || width.toLong() * height > 20_000_000L) return false
    return slot != ArtworkSlot.ARTIST_HERO ||
        (width >= 800 && height >= 450 && width.toLong() * 4 >= height.toLong() * 5)
}
