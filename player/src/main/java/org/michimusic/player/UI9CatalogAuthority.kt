package org.michimusic.player

import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource

/** Owner and ID are a unique durable binding. An explicit URI is never permission
 * to choose one of two contradictory rows of the SAME owner. Distinct owners may
 * legitimately share an ID. The visible local snapshot owns local membership. */
internal fun ui9CurrentCatalogCandidates(
    local: List<Track>, indexed: List<Track>?, deviceMirrorOwner: String,
): List<Track> {
    fun key(track: Track) = track.sourceId to track.id
    fun consistent(rows: List<Track>): Boolean {
        val first = rows.firstOrNull() ?: return true
        val identity = ui9TrackIdentity(first) ?: return false
        return rows.all { ui9TrackIdentity(it) == identity && it.size == first.size &&
            it.contentHash == first.contentHash && it.playbackCatalogRevision == first.playbackCatalogRevision &&
            (it.playbackCatalogRevision?.let { v -> v >= 0L } ?: true) }
    }
    val localGroups = local.groupBy(::key)
    val consistentLocal = localGroups.filterValues(::consistent).keys
    if (indexed == null) return local.filter { key(it) in consistentLocal }
    val visible = local.filter { it.source == TrackSource.LOCAL }
    val indexedByOwner = indexed.groupBy(::key)
    val consistentIndexed = indexedByOwner.filterValues(::consistent).keys
    val localIdentities = visible.mapNotNull(::ui9TrackIdentity).toHashSet()
    val visibleKeys = visible.map(::key).toHashSet()
    val verifiedLocal = visible.mapNotNull { track ->
        val identity = ui9TrackIdentity(track) ?: return@mapNotNull null
        if (key(track) !in consistentLocal) return@mapNotNull null
        val durable = indexedByOwner[key(track)].orEmpty()
        if (durable.isEmpty()) return@mapNotNull track.takeIf {
            it.sourceId.isBlank() && it.playbackCatalogRevision == null
        }
        if (key(track) !in consistentIndexed || durable.any { ui9TrackIdentity(it) != identity || it.size != track.size ||
                (it.contentHash.isNotBlank() && it.contentHash != track.contentHash) ||
                !ui9IndexRevisionMatches(track.playbackCatalogRevision, it.playbackCatalogRevision) }) return@mapNotNull null
        // The authorized visible metadata remains the display authority. The
        // durable clock is a separate, local-only observation of the row revision.
        track.copy(playbackCatalogRevision = durable.first().playbackCatalogRevision)
    }
    return verifiedLocal + indexed.filter { track ->
        track.source != TrackSource.LOCAL && track.sourceId.isNotBlank() && track.sourceId != deviceMirrorOwner &&
            ui9TrackIdentity(track) !in localIdentities && key(track) in consistentIndexed &&
            key(track) !in visibleKeys
    }
}
