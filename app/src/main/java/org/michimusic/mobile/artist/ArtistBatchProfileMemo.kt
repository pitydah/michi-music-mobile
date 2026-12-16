package org.michimusic.mobile.artist

/** Foreground page-local response reuse only. The sequential worker still checks
 * each owner's live permission, association, lease, commit and readback separately.
 * No negative caching, durable storage, or reuse in explicitly forced refresh. */
internal class ArtistBatchProfileMemo {
    private val verified = mutableMapOf<String, ArtistExternalProfile>()
    fun get(mbid: String): ArtistExternalProfile? =
        if (canonicalArtistMbid(mbid) == mbid) verified[mbid] else null

    fun remember(mbid: String, fetched: ArtistExternalProfile, saved: PersistedArtistProfile) {
        if (canonicalArtistMbid(mbid) != mbid || fetched.mbid != mbid || saved.profile != fetched ||
            !saved.profilePersisted || saved.stale || saved.needsConfirmation || saved.unboundAlbumIds.isNotEmpty() ||
            saved.associationGroupKey.isNullOrBlank() || fetched.biography.isNullOrBlank() ||
            artistProfileRefreshIssue(fetched, fetched) != null) return
        if (verified.size < ARTIST_DOWNLOAD_PAGE || mbid in verified) verified[mbid] = fetched
    }
}
