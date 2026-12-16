package org.michimusic.mobile.artist

/** Read-only projection. A spelling match is never evidence of identity. */
internal fun confirmedVariantPresentationScope(
    snapshot: ArtistExactMembershipSnapshot,
    owner: String,
    completeMembers: Map<String, List<ArtistExactTrackMember>>,
): ArtistProfileScope? {
    if (owner.isBlank() || owner == "SCOPE_ALL" || owner != owner.trim() || snapshot.libraryId != owner) return null
    val mbid = snapshot.verifiedMbid ?: return null
    if (canonicalArtistMbid(mbid) != mbid) return null
    val credits = snapshot.mergedCredits
    if (credits.size !in 2..4 || credits.distinct().size != credits.size || snapshot.displayCredit !in credits ||
        credits.any { it.isBlank() || it != it.trim() || it.any { c -> c.code !in 32..126 } }) return null
    val key = variantCreditKey(credits.first())
    if (credits.any { variantCreditKey(it) != key }) return null
    // Only complete literal albums can contribute. A partial/guest projection cannot
    // use an association anchored to the union of complete case-variant albums.
    val expected = credits.flatMap { credit ->
        val rows = completeMembers[credit] ?: return null
        if (rows.isEmpty() || rows.any { it.literalCredit != credit }) return null
        rows
    }
    if (expected.size !in 2..2048 || expected.any { it.albumId.isBlank() || it.trackIdentity.isBlank() } ||
        expected.map { it.trackIdentity }.distinct().size != expected.size ||
        expected.groupBy { it.albumId }.values.any { rows -> rows.map { it.literalCredit }.distinct().size != 1 } ||
        snapshot.members.size != expected.size || snapshot.members.toSet() != expected.toSet()) return null
    val albums = expected.map { it.albumId }.distinct().sorted()
    if (albums.size !in 2..512) return null
    return ArtistProfileScope(owner, key, albums, expectedMbid = mbid)
}

/** A durable association may have changed after the catalogue proof was issued. */
internal fun expectedPresentationIdentityMatches(expected: String?, actual: String): Boolean =
    expected == null || (canonicalArtistMbid(expected) == expected && expected == actual)
