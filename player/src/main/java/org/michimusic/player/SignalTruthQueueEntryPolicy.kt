package org.michimusic.player

/** No QueueEntry may be inferred by scanning for the same song ID.
 * UI generated metadata is not a hardware attestation; it is a strict row
 * correlation token for the service-owned transition and UI projection.
 */
internal object SignalTruthQueueEntryPolicy {
    fun verifiedEntryId(
        mediaTrackId: String?, metadataTrackId: String?,
        metadataSourceId: String?, entryId: String?,
    ): String? = entryId?.takeIf { token ->
        token.isNotBlank() && token.length <= 160 && token.none { it.isISOControl() } &&
            !mediaTrackId.isNullOrBlank() && mediaTrackId == metadataTrackId &&
            metadataSourceId != null
    }

    /** Deterministic row mapping; never fall back from a provided token to the
     * first same-ID track. This prevents cross-library and repeated-song ABA.
     */
    fun <T> findRow(
        rows: List<T>, mediaTrackId: String, metadataSourceId: String?, token: String?,
        entryId: (T) -> String, trackId: (T) -> String, sourceId: (T) -> String,
    ): Int = rows.indexOfFirst { row ->
        trackId(row) == mediaTrackId &&
            (metadataSourceId == null || sourceId(row) == metadataSourceId) &&
            (token == null || entryId(row) == token)
    }
}
