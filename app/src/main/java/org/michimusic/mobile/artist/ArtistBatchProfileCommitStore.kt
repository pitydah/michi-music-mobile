package org.michimusic.mobile.artist

/** Dedicated fail-closed persistence contract for bulk refresh, never identity creation.
 * Implementations must verify direct album bindings and expected profile in ONE transaction.
 * Scope/catalogue changes outside the artist database still require a separate authority gate. */
interface ArtistBatchProfileCommitStore {
    suspend fun refreshConfirmedBatchProfile(
        libraryId: String, credit: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long,
        expected: PersistedArtistProfile, replacement: ArtistExternalProfile,
    )
}

/** No inference from exact-view choices or from a display name. */
internal fun artistBatchProfileCommitAllowed(
    libraryId: String, credit: String, albumIds: List<String>, expected: PersistedArtistProfile,
    replacement: ArtistExternalProfile,
): Boolean = libraryId.isNotBlank() && libraryId.trim() != "SCOPE_ALL" && credit.isNotBlank() &&
    albumIds.size in 1..512 && albumIds.none { it.isBlank() || '\u0000' in it } && albumIds.distinct().size == albumIds.size &&
    !expected.associationGroupKey.isNullOrBlank() && !expected.needsConfirmation && expected.unboundAlbumIds.isEmpty() &&
    canonicalArtistMbid(expected.profile.mbid) == expected.profile.mbid && replacement.mbid == expected.profile.mbid

/** Exact direct binding projection, not the combined-view choice table. */
internal fun artistBatchDirectBindingsMatch(
    requested: List<String>, bindings: List<Pair<String, String>>, associationId: String,
): Boolean = associationId.isNotBlank() && requested.isNotEmpty() &&
    requested.none { it.isBlank() || '\u0000' in it } &&
    requested.distinct().size == requested.size && bindings.size == requested.size &&
    bindings.map { it.first }.toSet() == requested.toSet() && bindings.all { it.second == associationId }
