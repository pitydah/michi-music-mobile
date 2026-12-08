package org.michimusic.player

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.core.models.Track

internal data class UI9DeferredSelection<T>(val tracks: List<T>, val index: Int)

/** Resolve only the exact selected file. Cancellation and supersession are checked after IO. */
internal suspend fun <T, K : Any> ui9ResolveDeferredSelection(
    selected: K, current: () -> Boolean, load: suspend () -> List<T>, identity: (T) -> K?,
): UI9DeferredSelection<T>? {
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val tracks = load().toList()
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    var index = -1
    for (i in tracks.indices) {
        if (identity(tracks[i]) != selected) continue
        if (index != -1) return null
        index = i
    }
    currentCoroutineContext().ensureActive()
    return if (index >= 0 && current()) UI9DeferredSelection(tracks, index) else null
}
/** The entire ordered collection is the selection, with the first persisted slot as target. */
internal suspend fun <T> ui9ResolveDeferredQueue(
    current: () -> Boolean, load: suspend () -> List<T>,
): UI9DeferredSelection<T>? {
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val tracks = load().toList()
    currentCoroutineContext().ensureActive()
    return if (tracks.isNotEmpty() && current()) UI9DeferredSelection(tracks, 0) else null
}

/** A revision absent from the UI request is not a claim about a durable row.
 * Known file facts and a known Room revision cannot change during deferred IO. */
internal fun ui9SelectedTrackMatches(selected: Track, observed: Track): Boolean =
    ui9TrackIdentity(selected)?.let { it == ui9TrackIdentity(observed) } == true &&
        selected.size >= 0L && selected.size == observed.size && selected.contentHash == observed.contentHash &&
        ui9IndexRevisionMatches(selected.playbackCatalogRevision, observed.playbackCatalogRevision)

internal suspend fun ui9ResolveDeferredTrackSelection(
    selected: Track, current: () -> Boolean, load: suspend () -> List<Track>,
): UI9DeferredSelection<Track>? {
    val identity = ui9TrackIdentity(selected) ?: return null
    val resolved = ui9ResolveDeferredSelection(identity, current, load, ::ui9TrackIdentity) ?: return null
    // Do not filter by revision before proving uniqueness: a conflicting duplicate
    // of the same file must not disappear behind the matching revision.
    if (!ui9SelectedTrackMatches(selected, resolved.tracks[resolved.index])) return null
    currentCoroutineContext().ensureActive()
    return resolved.takeIf { current() }
}

/** A bare browser ID is allowed only if its published binding remains unique
 * and agrees with the current authorized row. Identical mirrored rows may
 * agree; any conflicting owner, location or known revision rejects the request. */
internal fun ui9LegacyPublishedTrackMatches(published: List<Track>, observed: Track): Boolean =
    published.isNotEmpty() && published.all { ui9SelectedTrackMatches(it, observed) }

/** Missing hints narrow neither the historical binding nor its file evidence.
 * Do not compare only the current candidates: the old visible row could be gone. */
internal fun ui9PartialPublishedBindingMatches(published: List<Track>, observed: Track,
    owner: String?, origin: String?, uri: String?): Boolean {
    val matching = published.filter { row ->
        (owner == null || row.sourceId == owner) && (origin == null || row.source.name == origin) &&
            (uri == null || ui9TrackIdentity(row)?.uri == uri)
    }
    return ui9LegacyPublishedTrackMatches(matching, observed)
}
