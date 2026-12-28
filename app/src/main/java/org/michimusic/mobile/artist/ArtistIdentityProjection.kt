package org.michimusic.mobile.artist

import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.mobile.screens.SearchArtistResult
import org.michimusic.mobile.screens.normalizedSearchText
import org.michimusic.mobile.screens.searchMatchRank
import org.michimusic.mobile.screens.searchTextMatches

/**
 * Pure, case-sensitive alias projection built from Room v20 `artist_identity_group` and
 * `artist_identity_alias` rows for a single proven library owner (OMEGA R2.2 ART-01).
 *
 * Invariants:
 * - Lookup key is `literalCredit.trim()` (case-sensitive: `"a-ha"` != `"A-ha"`).
 * - Conflicting trimmed alias keys pointing at distinct identities are dropped from lookup
 *   and recorded in [ambiguousCreditKeys] (never deterministic first-wins guesswork).
 * - Foreign `libraryId` rows are ignored when [ownerLibraryId] is set.
 * - Grouping key is `identityId` (never `preferredName`), so homonyms never merge.
 * - Never rewrites `Track.artist` or mixes `TrackSource.SYNCED` into local device aliases.
 */
data class ArtistIdentityProjectionMap(
    val groupsById: Map<String, ArtistIdentityGroupRecord> = emptyMap(),
    val aliasToIdentityId: Map<String, String> = emptyMap(),
    val aliasesByIdentityId: Map<String, List<String>> = emptyMap(),
    val albumCreditToIdentityId: Map<Pair<String, String>, String> = emptyMap(),
    val ownerLibraryId: String? = null,
    val scopeEpoch: Long = 0L,
    val projectionRevision: Long = 0L,
    val ambiguousCreditKeys: Set<String> = emptySet(),
) {
    fun resolveGroup(literalCredit: String): ArtistIdentityGroupRecord? {
        val key = literalCredit.trim()
        if (key.isEmpty() || key in ambiguousCreditKeys) return null
        val identityId = aliasToIdentityId[key] ?: return null
        return groupsById[identityId]
    }

    /** Homonym-safe resolution preferring exact `(albumId, literalCredit)` binding (E17, E46). */
    fun resolveGroupForAlbum(literalCredit: String, albumId: String?): ArtistIdentityGroupRecord? {
        val key = literalCredit.trim()
        if (key.isEmpty()) return null
        if (!albumId.isNullOrBlank()) {
            val boundId = albumCreditToIdentityId[albumId to key]
            if (boundId != null) return groupsById[boundId]
        }
        return resolveGroup(key)
    }

    fun aliasCreditsFor(identityId: String): List<String> =
        aliasesByIdentityId[identityId].orEmpty()

    companion object {
        val EMPTY = ArtistIdentityProjectionMap()

        fun from(
            groups: List<ArtistIdentityGroupRecord>,
            aliases: List<ArtistIdentityAliasRecord>,
            ownerLibraryId: String? = null,
            scopeEpoch: Long = 0L,
            projectionRevision: Long = 0L,
            albumBindings: List<ArtistIdentityAlbumBindingRecord> = emptyList(),
        ): ArtistIdentityProjectionMap {
            val cleanOwner = ownerLibraryId?.takeIf { it.isNotBlank() }
            if (groups.isEmpty() || (aliases.isEmpty() && albumBindings.isEmpty())) {
                return ArtistIdentityProjectionMap(
                    ownerLibraryId = cleanOwner,
                    scopeEpoch = scopeEpoch,
                    projectionRevision = projectionRevision,
                )
            }
            val distinctLibraries = (groups.map { it.libraryId } + aliases.map { it.libraryId } + albumBindings.map { it.libraryId }).toSet()
            if (cleanOwner == null && distinctLibraries.size > 1) {
                return ArtistIdentityProjectionMap(
                    ownerLibraryId = null,
                    scopeEpoch = scopeEpoch,
                    projectionRevision = projectionRevision,
                )
            }
            val scopedGroups = if (cleanOwner != null) {
                groups.filter { it.libraryId == cleanOwner }
            } else {
                groups
            }
            val scopedAliases = if (cleanOwner != null) {
                aliases.filter { it.libraryId == cleanOwner }
            } else {
                aliases
            }
            val scopedAlbumBindings = if (cleanOwner != null) {
                albumBindings.filter { it.libraryId == cleanOwner }
            } else {
                albumBindings
            }
            if (scopedGroups.isEmpty() || (scopedAliases.isEmpty() && scopedAlbumBindings.isEmpty())) {
                return ArtistIdentityProjectionMap(
                    ownerLibraryId = cleanOwner,
                    scopeEpoch = scopeEpoch,
                    projectionRevision = projectionRevision,
                )
            }
            val byId = scopedGroups.associateBy { it.identityId }
            val ownersByKey = LinkedHashMap<String, MutableSet<String>>()
            scopedAliases.forEach { alias ->
                if (alias.identityId in byId) {
                    val key = alias.creditKey.trim()
                    if (key.isNotEmpty()) {
                        ownersByKey.getOrPut(key) { linkedSetOf() }.add(alias.identityId)
                    }
                }
            }
            // If album bindings assign the same literal credit to distinct identities, treat global flat lookup as ambiguous!
            val albumCreditMap = LinkedHashMap<Pair<String, String>, String>()
            scopedAlbumBindings.forEach { binding ->
                if (binding.identityId in byId) {
                    val key = binding.creditKey.trim()
                    if (binding.albumKey.isNotBlank() && key.isNotEmpty()) {
                        albumCreditMap[binding.albumKey to key] = binding.identityId
                        ownersByKey.getOrPut(key) { linkedSetOf() }.add(binding.identityId)
                    }
                }
            }
            val ambiguous = ownersByKey.filterValues { it.size > 1 }.keys.toSet()
            val aliasMap = LinkedHashMap<String, String>()
            val creditsByIdentity = LinkedHashMap<String, MutableList<String>>()
            scopedAliases
                .sortedWith(compareBy<ArtistIdentityAliasRecord> { it.creditKey }.thenBy { it.identityId })
                .forEach { alias ->
                    if (alias.identityId in byId) {
                        val key = alias.creditKey.trim()
                        if (key.isNotEmpty() && key !in ambiguous) {
                            aliasMap[key] = alias.identityId
                            creditsByIdentity.getOrPut(alias.identityId) { mutableListOf() }.add(alias.literalCredit.trim())
                        }
                    }
                }
            return ArtistIdentityProjectionMap(
                groupsById = byId,
                aliasToIdentityId = aliasMap,
                aliasesByIdentityId = creditsByIdentity.mapValues { (_, list) -> list.filter { it.isNotEmpty() }.distinct() },
                albumCreditToIdentityId = albumCreditMap,
                ownerLibraryId = cleanOwner,
                scopeEpoch = scopeEpoch,
                projectionRevision = projectionRevision,
                ambiguousCreditKeys = ambiguous,
            )
        }
    }
}

data class UnifiedArtistDetailProjection(
    val identityId: String,
    val preferredName: String,
    val aliasCredits: List<String>,
    val ownerLibraryId: String? = null,
    val scopeEpoch: Long = 0L,
    val projectionRevision: Long = 0L,
    val externalMbid: String? = null,
    val boundAlbumIds: Set<String> = emptySet(),
)

/**
 * Resolves a unified identity group for `ArtistDetailScreen` strictly from a proven single-library
 * owner's Room v20/v21 tables. Supports optional [albumId] for homonym disambiguation (E17).
 */
fun resolveUnifiedArtistDetailProjection(
    artistCredit: String,
    projection: ArtistIdentityProjectionMap,
    albumId: String? = null,
): UnifiedArtistDetailProjection? {
    val group = projection.resolveGroupForAlbum(artistCredit, albumId) ?: return null
    val boundAlbums = projection.albumCreditToIdentityId
        .filterValues { it == group.identityId }
        .keys
        .map { it.first }
        .toSet()
    val boundCredits = projection.albumCreditToIdentityId
        .filterValues { it == group.identityId }
        .keys
        .map { it.second }
    val aliases = (projection.aliasCreditsFor(group.identityId) + boundCredits + artistCredit)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    if (aliases.isEmpty()) return null
    return UnifiedArtistDetailProjection(
        identityId = group.identityId,
        preferredName = group.preferredName.ifBlank { artistCredit },
        aliasCredits = aliases,
        ownerLibraryId = projection.ownerLibraryId,
        scopeEpoch = projection.scopeEpoch,
        projectionRevision = projection.projectionRevision,
        externalMbid = group.externalMbid,
        boundAlbumIds = boundAlbums,
    )
}

/**
 * Projects search artist results while respecting owner-scoped Room v20 unified identities.
 * - When [projection.ownerLibraryId] is set, a `TrackSource.LOCAL` track may ONLY resolve into
 *   a unified group if its `id` is proven in [ownedLocalTrackIds]. Missing ownership proof fails
 *   closed to literal credit (never merges across owners).
 * - Synced tracks (`TrackSource.SYNCED`) never inherit local device aliases by text coincidence.
 * - Matching checks `preferredName` OR any literal alias credit.
 */
fun projectSearchArtistResults(
    tracks: List<Track>,
    normalizedQuery: String,
    projection: ArtistIdentityProjectionMap,
    limit: Int = 10,
    ownedLocalTrackIds: Set<String>? = null,
    albumIdByTrackId: Map<String, String> = emptyMap(),
): List<SearchArtistResult> {
    if (tracks.isEmpty()) return emptyList()

    data class Bucket(
        val identityKey: String,
        val identityId: String?,
        val displayName: String,
        val ownerLibraryId: String?,
        val aliasCredits: LinkedHashSet<String> = linkedSetOf(),
        val tracks: MutableList<Track> = mutableListOf(),
    )

    val buckets = LinkedHashMap<String, Bucket>()
    val projOwner = projection.ownerLibraryId
    for (track in tracks) {
        val literal = track.artist
        val ownershipProven = if (projOwner != null) {
            ownedLocalTrackIds != null && track.id in ownedLocalTrackIds
        } else {
            true
        }
        val group = if (track.source == TrackSource.LOCAL && ownershipProven) {
            projection.resolveGroupForAlbum(literal, albumIdByTrackId[track.id])
        } else {
            null
        }
        val key = when {
            group != null && projOwner != null -> "unified:$projOwner:${group.identityId}"
            group != null -> "unified:${group.identityId}"
            else -> "literal:${literal.trim()}"
        }
        val bucketOwner = if (group != null) projOwner else null
        val bucket = buckets.getOrPut(key) {
            val knownAliases = if (group != null) projection.aliasCreditsFor(group.identityId) else emptyList()
            Bucket(
                identityKey = key,
                identityId = group?.identityId,
                displayName = group?.preferredName?.ifBlank { literal } ?: literal,
                ownerLibraryId = bucketOwner,
            ).also { b ->
                knownAliases.forEach { a -> if (a.isNotBlank()) b.aliasCredits.add(a) }
            }
        }
        if (literal.isNotBlank()) bucket.aliasCredits.add(literal)
        bucket.tracks.add(track)
    }

    return buckets.values
        .filter { bucket ->
            searchTextMatches(bucket.displayName, normalizedQuery) ||
                bucket.aliasCredits.any { searchTextMatches(it, normalizedQuery) }
        }
        .map { bucket ->
            val bestRank = minOf(
                searchMatchRank(bucket.displayName, normalizedQuery),
                bucket.aliasCredits.minOfOrNull { searchMatchRank(it, normalizedQuery) } ?: Int.MAX_VALUE,
            )
            bestRank to SearchArtistResult(
                artist = bucket.displayName,
                trackCount = bucket.tracks.size,
                sampleTrack = bucket.tracks.firstOrNull(),
                tracks = bucket.tracks.toList(),
                identityKey = bucket.identityKey,
                identityId = bucket.identityId,
                aliasCredits = bucket.aliasCredits.toList(),
                ownerLibraryId = bucket.ownerLibraryId,
                scopeEpoch = projection.scopeEpoch,
                projectionRevision = projection.projectionRevision,
            )
        }
        .sortedWith(
            compareBy<Pair<Int, SearchArtistResult>> { it.first }
                .thenBy { normalizedSearchText(it.second.artist) }
                .thenBy { it.second.identityKey },
        )
        .take(limit)
        .map { it.second }
}
