package org.michimusic.player

/**
 * Identifies one playable Media3 item without assuming every mediaId follows
 * MediaLibraryService's `song/...` namespace. PlayerController currently emits
 * raw Track.id values while AudioController emits `song/<id>`.
 *
 * This policy only recovers a candidate *ID*; actual source ownership remains
 * conditioned on the playback URI in SignalTruthTrackCandidatePolicy.
 */
internal object SignalTruthPlayableMediaIdPolicy {
    // These are navigation IDs, never proof of a playable track.
    private val reserved = setOf(
        "__ROOT__", "albums", "album", "artists", "artist", "songs",
        "playlists", "playlist", "queue", "smart_last_added",
        "smart_top_tracks", "song",
    )

    fun resolve(mediaId: String?, hasPlayableUri: Boolean, encodedSongId: String?): String? {
        if (!hasPlayableUri || mediaId.isNullOrBlank()) return null
        if (!encodedSongId.isNullOrBlank()) return encodedSongId
        // A structured but unrecognized ID is not a raw track ID. In particular,
        // `album/xyz` must not be treated as a playable song accidentally.
        if ('/' in mediaId || mediaId in reserved) return null
        return mediaId
    }
}
