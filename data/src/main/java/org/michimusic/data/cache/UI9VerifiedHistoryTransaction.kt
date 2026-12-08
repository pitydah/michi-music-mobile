package org.michimusic.data.cache

import androidx.room.withTransaction

/** Verify current owner/file and privacy setting in the same transaction as all writes.
 * Only one exact owner/file match can create a scoped record.
 */
suspend fun MichiDatabase.recordVerifiedPlayback(
    trackId: String,
    playedAt: Long,
    matches: (CachedTrack) -> Boolean,
): Boolean = withTransaction {
    val app = appDao()
    if (trackId.isBlank() || app.getSetting("listening_history_enabled") == "false") return@withTransaction false
    val row = trackDao().getTracksById(trackId).filter(matches).singleOrNull() ?: return@withTransaction false
    val ownerKey = ui9HistoryOwnerKey(row.toTrack()) ?: return@withTransaction false
    app.insertHistory(HistoryEntity(trackId = trackId, playedAt = playedAt, ownerKey = ownerKey))
    app.incrementVerifiedPlayCount(trackId, ownerKey, playedAt)
    app.trimHistory()
    true
}
