package org.michimusic.player

/** Media IDs are selectors, never paths or permissions. Parse only the grammar
 * emitted by LibraryProvider, not any string containing a segment named song. */
internal fun ui9SongMediaId(value: String): String? {
    val parts = value.split('/')
    if (parts.any { it.isBlank() }) return null
    val valid = when (parts.size) {
        2 -> parts[0] == "song"
        4 -> parts[0] in setOf("album", "playlist", "artist") && parts[2] == "song"
        6 -> parts[0] == "artist" && parts[2] == "album" && parts[4] == "song"
        else -> false
    }
    return parts.last().takeIf { valid }
}

/** A malformed song request must not be reinterpreted as a whole album. */
internal fun ui9CollectionMediaId(value: String): Boolean {
    if (value in setOf("__ROOT__", "albums", "artists", "songs", "playlists", "smart_last_added", "smart_top_tracks", "queue")) return true
    val parts = value.split('/')
    if (parts.any { it.isBlank() }) return false
    return when (parts.size) {
        2 -> parts[0] in setOf("album", "artist", "playlist")
        4 -> parts[0] == "artist" && parts[2] == "album"
        else -> false
    }
}
