package org.michimusic.mobile.artist

import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.mobile.screens.SearchArtistResult
import org.michimusic.mobile.screens.normalizedSearchText
import org.michimusic.mobile.screens.searchMatchRank
import org.michimusic.mobile.screens.searchTextMatches

/**
 * Pure, case-sensitive alias projection built from Room v20 `artist_identity_group` and
 * `artist_identity_alias` rows for a single proven library owner.
 *
 * Invariants:
 * - Lookup key is `literalCredit.trim()` (case-sensitive: `"a-ha"` != `"A-ha"`).
 * - Grouping key is `identityId` (never `preferredName`), so two homonyms sharing a display
 *   name never collide or merge.
 * - Never rewrites `Track.artist` or mixes `TrackSource.SYNCED` into local device aliases.
 */
data class ArtistIdentityProjectionMap(
    val groupsById: Map<String, ArtistIdentityGroupRecord> = emptyMap(),
    val aliasToIdentityId: Map<String, String> = emptyMap(),
    val aliasesByIdentityId: Map<String, List<String>> = emptyMap(),
) {
    fun resolveGroup(literalCredit: String): ArtistIdentityGroupRecord? {
        val key = literalCredit.trim()
        if (key.isEmpty()) return null
        val identityId = aliasToIdentityId[key] ?: return null
        return groupsById[identityId]
    }

    fun aliasCreditsFor(identityId: String): List<String> =
        aliasesByIdentityId[identityId].orEmpty()

    companion object {
        val EMPTY = ArtistIdentityProjectionMap()

        fun from(
            groups: List<ArtistIdentityGroupRecord>,
            aliases: List<ArtistIdentityAliasRecord>,
        ): ArtistIdentityProjectionMap {
            if (groups.isEmpty() || aliases.isEmpty()) return EMPTY
            val byId = groups.associateBy { it.identityId }
            val aliasMap = LinkedHashMap<String, String>(aliases.size)
            val creditsByIdentity = LinkedHashMap<String, MutableList<String>>()
            aliases.forEach { alias ->
                if (alias.identityId in byId) {
                    val key = alias.creditKey.trim()
                    if (key.isNotEmpty()) {
                        val existingOwner = aliasMap[key]
                        if (existingOwner != null && existingOwner != alias.identityId) {
                            // Never silently overwrite conflicting alias ownership.
                            return@forEach
                        }
                        aliasMap[key] = alias.identityId
                        creditsByIdentity.getOrPut(alias.identityId) { mutableListOf() }.add(alias.literalCredit)
                    }
                }
            }
            return ArtistIdentityProjectionMap(
                groupsById = byId,
                aliasToIdentityId = aliasMap,
                aliasesByIdentityId = creditsByIdentity.mapValues { (_, list) -> list.distinct() },
            )
        }
    }
}

data class UnifiedArtistDetailProjection(
    val identityId: String,
    val preferredName: String,
    val aliasCredits: List<String>,
)

/**
 * Resolves a unified identity group for `ArtistDetailScreen` strictly from a proven single-library
 * owner's Room v20 tables. Returns null when `artistCredit` is not mapped to any group.
 */
fun resolveUnifiedArtistDetailProjection(
    artistCredit: String,
    projection: ArtistIdentityProjectionMap,
): UnifiedArtistDetailProjection? {
    val group = projection.resolveGroup(artistCredit) ?: return null
    val aliases = (projection.aliasCreditsFor(group.identityId) + artistCredit)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    if (aliases.isEmpty()) return null
    return UnifiedArtistDetailProjection(
        identityId = group.identityId,
        preferredName = group.preferredName.ifBlank { artistCredit },
        aliasCredits = aliases,
    )
}

/**
 * Projects search artist results while respecting local-only Room v20 unified identities.
 * - Local tracks (`TrackSource.LOCAL`) whose literal credit maps to a group are collapsed into one
 *   result keyed by `unified:<identityId>`, preserving all tracks and exposing all literal aliases.
 * - Synced tracks (`TrackSource.SYNCED`) never inherit local device aliases by text coincidence.
 * - Matching checks `preferredName` OR any literal alias credit.
 */
fun projectSearchArtistResults(
    tracks: List<Track>,
    normalizedQuery: String,
    projection: ArtistIdentityProjectionMap,
    limit: Int = 10,
): List<SearchArtistResult> {
    if (tracks.isEmpty()) return emptyList()

    data class Bucket(
        val identityKey: String,
        val identityId: String?,
        val displayName: String,
        val aliasCredits: LinkedHashSet<String> = linkedSetOf(),
        val tracks: MutableList<Track> = mutableListOf(),
    )

    val buckets = LinkedHashMap<String, Bucket>()
    for (track in tracks) {
        val literal = track.artist
        val group = if (track.source == TrackSource.LOCAL) projection.resolveGroup(literal) else null
        val key = if (group != null) "unified:${group.identityId}" else "literal:${literal.trim()}"
        val bucket = buckets.getOrPut(key) {
            val knownAliases = if (group != null) projection.aliasCreditsFor(group.identityId) else emptyList()
            Bucket(
                identityKey = key,
                identityId = group?.identityId,
                displayName = group?.preferredName?.ifBlank { literal } ?: literal,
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
