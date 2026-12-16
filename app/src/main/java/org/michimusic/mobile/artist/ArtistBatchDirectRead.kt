package org.michimusic.mobile.artist

/** Opt-in to one transactional proof of all direct album bindings. A null result
 * from a capable store is negative evidence, not permission to fall back. */
interface ArtistBatchDirectReadStore {
    suspend fun loadDirectBatchProfile(scope: ArtistProfileScope): PersistedArtistProfile?
}

/** Never memoizes a grant or an identity; each call obtains fresh evidence. */
internal suspend fun artistBatchAlbumsMatch(
    store: ArtistEnrichmentSelectionStore, library: String, credit: String,
    albums: List<String>, saved: PersistedArtistProfile, checkpoint: suspend () -> Unit,
): Boolean {
    if (library.isBlank() || library.trim() == "SCOPE_ALL" || credit.isBlank() ||
        albums.size !in 1..512 || albums.any { it.isBlank() || '\u0000' in it } || albums.distinct().size != albums.size ||
        saved.associationGroupKey.isNullOrBlank() || saved.needsConfirmation || saved.unboundAlbumIds.isNotEmpty() ||
        canonicalArtistMbid(saved.profile.mbid) != saved.profile.mbid) return false
    if (store is ArtistBatchDirectReadStore) {
        checkpoint()
        val direct = store.loadDirectBatchProfile(ArtistProfileScope(library, credit, albums.toList(), saved.profile.mbid))
        checkpoint()
        // Include freshness, full profile and association; no partial match or legacy retry.
        return direct == saved
    }
    for (id in albums) {
        checkpoint()
        val single = store.load(library, credit, listOf(id))
        checkpoint()
        if (single == null || single.associationGroupKey != saved.associationGroupKey ||
            single.profile.mbid != saved.profile.mbid || single.needsConfirmation || single.unboundAlbumIds.isNotEmpty()) return false
    }
    return true
}

/** Last read of a confirmed association must use direct evidence when supported.
 * A legacy combined-view projection may still return the same profile after a
 * direct album binding changed. A capable store never falls back to that view. */
internal suspend fun artistBatchFinalAssociationMatches(
    store: ArtistEnrichmentSelectionStore, library: String, credit: String,
    albums: List<String>, saved: PersistedArtistProfile, checkpoint: suspend () -> Unit,
): Boolean {
    if (store is ArtistBatchDirectReadStore)
        return artistBatchAlbumsMatch(store, library, credit, albums, saved, checkpoint)
    checkpoint()
    val actual = store.load(library, credit, albums)
    checkpoint()
    return actual == saved
}

/** A direct binding is not a license to ignore a conflicting exact-view decision.
 * Fingerprints are scoped by the DAO, and no unrelated row may be returned. */
internal fun artistBatchExactResolutionsMatch(
    fingerprints: List<String>, resolutions: List<Triple<String, String, String>>,
    associationId: String, recordGroupKey: String, expectedMbid: String,
): Boolean = fingerprints.isNotEmpty() && fingerprints.size <= 513 &&
    fingerprints.distinct().size == fingerprints.size && fingerprints.none(String::isBlank) &&
    associationId.isNotBlank() && recordGroupKey.isNotBlank() && canonicalArtistMbid(expectedMbid) == expectedMbid &&
    resolutions.map { it.first }.distinct().size == resolutions.size &&
    resolutions.all { (fingerprint, chosen, mbid) ->
        fingerprint in fingerprints && chosen == associationId && chosen == recordGroupKey && mbid == expectedMbid
    }
