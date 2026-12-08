package org.michimusic.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import org.michimusic.core.models.QueueEntry
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import java.util.UUID

private const val OCCURRENCE = "michi_queue_occurrence"

internal fun ui9CanonicalUri(path: String): String =
    if (path.startsWith("/")) Uri.fromFile(java.io.File(path)).toString() else path

internal fun ui9RequestMetadata(path: String, entryId: String? = null): MediaItem.RequestMetadata =
    MediaItem.RequestMetadata.Builder()
        .setMediaUri(Uri.parse(ui9CanonicalUri(path)))
        .setExtras(Bundle().apply { if (entryId != null) putString(OCCURRENCE, entryId) })
        .build()

/** An occurrence is an opaque correlation token, not authorization to access a file. */
internal fun ui9Occurrence(item: MediaItem): String? {
    val raw = item.requestMetadata.extras?.getString(OCCURRENCE) ?: return null
    return raw.takeIf { runCatching { UUID.fromString(it).toString() == it }.getOrDefault(false) }
}

internal fun ui9TrackIdentity(track: Track): PlaybackStateStore.SavedTrackIdentity? =
    track.filepath.takeIf { track.id.isNotBlank() && it.isNotBlank() }?.let {
        PlaybackStateStore.SavedTrackIdentity(track.id, track.sourceId, track.source.name, ui9CanonicalUri(it))
    }

/** Controller IPC can remove LocalConfiguration; the resolver supplies a canonical URI hint. */
internal fun ui9ObservedIdentity(item: MediaItem): PlaybackStateStore.SavedTrackIdentity? {
    val id = LibraryProvider.extractSongId(item.mediaId) ?: return null
    val extras = item.mediaMetadata.extras ?: return null
    if (id.isBlank() || extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID) != id) return null
    val sourceId = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ?: return null
    val origin = extras.getString(PlaybackMediaMetadata.EXTRA_ORIGIN) ?: return null
    if (TrackSource.values().none { it.name == origin }) return null
    val actual = item.localConfiguration?.uri?.toString()?.let(::ui9CanonicalUri)
    val hint = item.requestMetadata.mediaUri?.toString()?.let(::ui9CanonicalUri)
    if (actual != null && hint != null && actual != hint) return null
    val uri = (actual ?: hint)?.takeIf { it.isNotBlank() } ?: return null
    return PlaybackStateStore.SavedTrackIdentity(id, sourceId, origin, uri)
}

internal fun ui9ItemCatalogRevision(item: MediaItem): String? =
    item.mediaMetadata.extras?.getString(PlaybackMediaMetadata.EXTRA_CATALOG_REVISION)
        ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }

/** Distinguish missing legacy evidence from a malformed typed extra. */
internal fun ui9ItemIndexRevision(item: MediaItem): Long? {
    val extras = item.mediaMetadata.extras ?: return null
    @Suppress("DEPRECATION")
    val value = extras.get(PlaybackMediaMetadata.EXTRA_INDEX_REVISION) as? Long ?: return null
    return value.takeIf(::ui9ValidIndexRevision)
}

/** Use only for an explicitly selected Track; reconstructed presentation rows may not
 * carry the original catalog's size/hash and cannot claim this stronger evidence. */
internal fun ui9CatalogRevisionMatches(track: Track, item: MediaItem): Boolean =
    ui9ItemCatalogRevision(item) == UI9CatalogRevision.process.token(track.size, track.contentHash)

/** Explicit requests without an observation use the original catalog facts.
 * Reconstructed rows carry the engine's process-local revision instead. */
internal fun ui9EntryRevision(entry: QueueEntry): String? {
    val observed = entry.catalogRevision
    if (observed == null) return UI9CatalogRevision.process.token(entry.track.size, entry.track.contentHash)
    if (!ui9ValidCatalogToken(observed)) return null
    // Compare the captured facts without recalculating a HMAC for every row on
    // every timeline callback. Legacy in-memory entries without a receipt still
    // require corroboration if they carry catalog facts.
    val facts = entry.catalogRevisionFacts
    if (facts != null) {
        if (facts.first != entry.track.size || facts.second != entry.track.contentHash) return null
    } else if ((entry.track.size != 0L || entry.track.contentHash.isNotBlank()) &&
        UI9CatalogRevision.process.token(entry.track.size, entry.track.contentHash) != observed) return null
    return observed
}

internal fun ui9ResolvedOccurrence(item: MediaItem): String? {
    val extras = item.requestMetadata.extras
    return if (extras?.containsKey(OCCURRENCE) == true) ui9Occurrence(item)
    else UUID.randomUUID().toString()
}

internal fun ui9EntryMatches(entry: QueueEntry, item: MediaItem): Boolean {
    val identity = ui9ObservedIdentity(item) ?: return false
    val revision = ui9ItemCatalogRevision(item) ?: return false
    return ui9Occurrence(item) == entry.entryId && entry.canonicalTrackId == identity.trackId &&
        ui9TrackIdentity(entry.track) == identity && ui9EntryRevision(entry) == revision &&
        ui9ItemIndexRevision(item)?.let { observed ->
            if (entry.catalogRevision != null) observed == entry.catalogIndexRevision &&
                entry.catalogIndexRevision == ui9IndexRevisionValue(entry.track.playbackCatalogRevision)
            else ui9IndexRevisionMatches(entry.track.playbackCatalogRevision, observed.takeIf { it >= 0L })
        } == true
}

/** Keep an earlier binding even after the visible snapshot was cleared on rejection. */
internal fun ui9ReconcileObservedEntries(items: List<MediaItem>, previous: List<QueueEntry>,
    ledger: UI9OccurrenceLedger<UI9CommitIdentity>?): List<QueueEntry>? {
    val vector = if (items.isEmpty()) emptyList() else ui9CommitIdentities(items) ?: return null
    val bindings = vector.map { it.occurrence to it }
    if (ledger?.accepts(bindings) == false) return null
    val priorByOccurrence = previous.groupBy { it.entryId }
    val conflicts = items.mapNotNull { item ->
        val token = ui9Occurrence(item) ?: return@mapNotNull null
        val candidates = priorByOccurrence[token].orEmpty()
        token.takeIf { candidates.any { !ui9EntryMatches(it, item) } ||
            candidates.mapNotNull { it.locationId }.distinct().size > 1 }
    }.toSet()
    if (conflicts.isNotEmpty()) {
        ledger?.reject(conflicts)
        return null
    }
    val result = ui9ReconcileEntries(items, previous) ?: return null
    if (ledger?.observe(bindings) == false) return null
    return result
}

/** Rebuild by occurrence token AND file identity; never consume the first matching song ID. */
internal fun ui9ReconcileEntries(items: List<MediaItem>, previous: List<QueueEntry>): List<QueueEntry>? {
    val byEntry = previous.groupBy { it.entryId }
    val seen = HashSet<String>(items.size)
    return items.mapIndexed { index, item ->
        val identity = ui9ObservedIdentity(item) ?: return null
        val token = ui9Occurrence(item) ?: return null
        if (!seen.add(token)) return null
        val revision = ui9ItemCatalogRevision(item) ?: return null
        val indexRevision = ui9ItemIndexRevision(item) ?: return null
        val candidates = byEntry[token].orEmpty()
        // Multiple observations of the same occurrence are allowed only if all agree.
        // A stale candidate cannot be hidden behind distinctBy(entryId).
        if (candidates.any { !ui9EntryMatches(it, item) } ||
            candidates.mapNotNull { it.locationId }.distinct().size > 1) return null
        val prior = candidates.firstOrNull()
        val metadata = item.mediaMetadata
        val track = (prior?.track ?: Track(
            id = identity.trackId, title = "", sourceId = identity.sourceId,
            source = TrackSource.valueOf(identity.origin), filepath = identity.uri,
        )).let { existing ->
            existing.copy(
                playbackCatalogRevision = indexRevision.takeIf { it >= 0L },
                title = metadata.title?.toString().orEmpty(),
                artist = metadata.artist?.toString().orEmpty(),
                album = metadata.albumTitle?.toString().orEmpty(),
                albumArtist = metadata.albumArtist?.toString().orEmpty(),
                duration = metadata.durationMs?.coerceAtLeast(0L) ?: 0L,
                // A former queue candidate may have an obsolete cover. Media3's
                // observed URI wins; embedded/absent artwork uses the exact file fallback.
                coverId = metadata.artworkUri?.toString()
                    ?: metadata.extras?.getString(PlaybackMediaMetadata.EXTRA_COVER_MODEL).orEmpty(),
            )
        }
        val facts = prior?.catalogRevisionFacts ?: (track.size to track.contentHash)
        prior?.copy(track = track, position = index, catalogRevision = revision, catalogRevisionFacts = facts,
            catalogIndexRevision = indexRevision) ?: QueueEntry(
            entryId = token, canonicalTrackId = identity.trackId, track = track, position = index,
            catalogRevision = revision, catalogRevisionFacts = facts, catalogIndexRevision = indexRevision,
        )
    }
}
