package org.michimusic.player

/**
 * R17: Saved library queues are LOW-PRIORITY startup suggestions.
 * No suspended DB/SAF result may displace a queue or Play intent created
 * after recovery began. This is intentionally independent of Media3/Android.
 */
internal object Wave2StartupRestoreFence {
    data class Snapshot(
        val timelineEpoch: Long,
        val mediaItemCount: Int,
        val hasCurrentMediaItem: Boolean,
        val playWhenReady: Boolean,
        val playbackIdle: Boolean,
        val repeatMode: Int,
        val shuffleMode: Boolean,
        val ownerLocalPhone: Boolean,
        val ownerRevision: Long,
        val intentLocalAllowed: Boolean,
        val intentPending: Boolean,
        val intentGeneration: Long,
        val serviceAlive: Boolean,
    )

    /** Before any asynchronous library read AND again immediately on the player thread. */
    fun mayCommit(before: Snapshot, now: Snapshot): Boolean =
        before.timelineEpoch >= 0 && before.ownerRevision >= 0 && before.intentGeneration >= 0 &&
            before == now && now.mediaItemCount == 0 && !now.hasCurrentMediaItem &&
            !now.playWhenReady && now.playbackIdle && now.ownerLocalPhone &&
            now.intentLocalAllowed && !now.intentPending && now.serviceAlive

    /**
     * The real PlayerController writes raw Track.id values, while browsing and
     * MediaSession persist song/ID or contextual album/.../song/ID. Resolve all
     * of them through the actual library without trusting saved URIs or paths.
     */
    fun canonicalSongId(savedMediaId: String): String? {
        if (savedMediaId.isBlank() || savedMediaId.length > 512 ||
            savedMediaId.contains("cue-v1-") || savedMediaId.contains('\\') ||
            savedMediaId.any { it.isISOControl() }) return null
        val parts = savedMediaId.split('/')
        val songId = when {
            parts.size == 1 -> parts[0] // raw physical PlayerController Track.id
            parts.size == 2 && parts[0] == "song" -> parts[1]
            parts.size == 3 && parts[0] in setOf("smart_last_added", "smart_top_tracks") &&
                parts[1] == "song" -> parts[2]
            parts.size == 4 && parts[0] in setOf("album", "playlist") &&
                parts[2] == "song" -> parts[3]
            parts.size == 6 && parts[0] == "artist" && parts[2] == "album" &&
                parts[4] == "song" -> parts[5]
            else -> return null
        }
        return if (songId.isBlank() || songId.contains("cue-v1-") ||
            songId == "." || songId == "..") null else "song/$songId"
    }

    /** Never silently drop/reorder a stale, missing, transient, or malformed saved row. */
    fun completePhysicalQueue(
        savedIds: List<String>, fetchedIds: List<String>, resolvedIds: List<String>,
        startIndex: Int, positionMs: Long,
    ): Boolean =
        savedIds.isNotEmpty() && savedIds.size <= 10_000 &&
            savedIds.map(::canonicalSongId).all { it != null } &&
            savedIds.map(::canonicalSongId) == fetchedIds &&
            fetchedIds == resolvedIds &&
            startIndex in savedIds.indices && positionMs >= 0L
}
