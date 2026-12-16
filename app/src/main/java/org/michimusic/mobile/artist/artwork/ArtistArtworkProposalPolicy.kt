package org.michimusic.mobile.artist.artwork

/** A repeated Commons ID may come from different discovery stages. Only reuse
 * the first accepted proposal if the identity, canonical page, URL and rights
 * remain identical. Source/evidence can differ (P18 versus gallery); the
 * original validated provenance is retained, never silently overwritten. */
internal fun artistArtworkSameProposal(a: ArtistArtworkCandidate, b: ArtistArtworkCandidate): Boolean =
    a.stableAssetId == b.stableAssetId && a.confirmedMbid == b.confirmedMbid && a.verifiedQid == b.verifiedQid &&
        a.canonicalSourcePage == b.canonicalSourcePage && a.imageUrl == b.imageUrl &&
        a.licenseId == b.licenseId && a.licenseUrl == b.licenseUrl && a.attribution == b.attribution &&
        a.author == b.author && a.rights == b.rights

internal data class ArtistArtworkProposalAdmission(val accepted: List<ArtistArtworkCandidate>, val rejected: Int)
internal fun admitArtistArtworkProposals(existing: Map<String, ArtistArtworkCandidate>,
    proposals: List<ArtistArtworkCandidate>, maxDistinct: Int = 128): ArtistArtworkProposalAdmission {
    require(maxDistinct in 1..512)
    // The existing providers are bounded. Reject an oversized response, not an arbitrary
    // truncated prefix that would hide contradictory IDs later in the response.
    if (proposals.size > 256 || existing.size > maxDistinct) return ArtistArtworkProposalAdmission(emptyList(), proposals.size)
    var capacity = maxDistinct - existing.size
    var rejected = 0
    val accepted = mutableListOf<ArtistArtworkCandidate>()
    for ((id, group) in proposals.groupBy { it.stableAssetId }) {
        val first = group.first()
        val previous = existing[id]
        if (id.isBlank() || group.any { !artistArtworkSameProposal(first, it) } ||
            (previous != null && !artistArtworkSameProposal(previous, first)) || (previous == null && capacity == 0)) {
            rejected += group.size
            continue
        }
        if (previous == null) capacity--
        accepted += previous ?: first
    }
    return ArtistArtworkProposalAdmission(accepted, rejected)
}
