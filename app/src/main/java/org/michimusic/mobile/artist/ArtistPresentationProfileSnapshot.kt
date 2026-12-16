package org.michimusic.mobile.artist

/** Optional capability. Production Room supplies a single coherent read transaction;
 * null/malformed evidence never licenses the legacy projection fallback. */
interface ArtistPresentationProfileSnapshotStore {
    suspend fun loadPresentationProfileSnapshot(scopes: List<ArtistProfileScope>): List<Pair<ArtistProfileScope, PersistedArtistProfile?>>?
}
internal fun artistPresentationProfileScopesValid(scopes: List<ArtistProfileScope>): Boolean =
    scopes.size in 1..32 && scopes.map { it.libraryId }.distinct().size == scopes.size &&
        scopes.map { it.credit }.distinct().size == 1 && scopes.sumOf { it.albumIds.size.toLong() } <= 8192L &&
        scopes.all { s -> s.libraryId.isNotBlank() && s.libraryId.trim() != "SCOPE_ALL" && s.credit.isNotBlank() &&
            s.albumIds.size in 1..512 && s.albumIds.none { it.isBlank() || '\u0000' in it } && s.albumIds.distinct().size == s.albumIds.size &&
            (s.expectedMbid == null || canonicalArtistMbid(s.expectedMbid) == s.expectedMbid) }

internal fun artistPresentationProfileSnapshotMatches(scopes: List<ArtistProfileScope>,
    rows: List<Pair<ArtistProfileScope, PersistedArtistProfile?>>): Boolean =
    artistPresentationProfileScopesValid(scopes) && rows.map { it.first } == scopes &&
        rows.all { (scope, saved) -> saved == null || (!saved.associationGroupKey.isNullOrBlank() &&
            canonicalArtistMbid(saved.profile.mbid) == saved.profile.mbid &&
            (scope.expectedMbid == null || scope.expectedMbid == saved.profile.mbid)) }
