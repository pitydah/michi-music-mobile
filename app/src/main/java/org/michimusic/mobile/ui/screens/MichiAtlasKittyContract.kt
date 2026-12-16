package org.michimusic.mobile.ui.screens

import java.util.Collections

/**
 * K11 — future in-app bridge to Kitty AI after the finalized Kitty component
 * is incorporated into Michi Music Mobile. This is NOT a GitHub repository
 * dependency, a network client, a bundled ML model, or an Android adapter.
 *
 * No Kitty runtime is loaded merely by constructing these data types.
 * A future authorized Mobile integrator owns the opt-in flag, model validation,
 * off-main scheduling, cancellation, and lifecycle/scope fencing.
 */
internal const val ATLAS_KITTY_RELATION_DOMAIN = "atlas-curated-relations-v1"
internal const val ATLAS_KITTY_MAX_CANDIDATES = 12
internal const val ATLAS_KITTY_MAX_RANKS = 12

/** Exact pre-approved edge identity; a genre ID alone can be ambiguous. */
internal data class AtlasKittyRelationKey(
    val toGenreId: String,
    val kind: AtlasRelationKind,
)

/** Only document-backed edge IDs cross the future Mobile → Kitty boundary. */
internal data class AtlasKittyRequest(
    val originGenreId: String,
    val candidates: List<AtlasKittyRelationKey>,
)

internal data class AtlasKittyRank(
    val relation: AtlasKittyRelationKey,
    val score: Double,
)

/**
 * A model result is an untrusted suggestion, never a source, a history fact,
 * a track identity, an editorial page, or an instruction to play music.
 */
internal sealed interface AtlasKittyResponse {
    data object Disabled : AtlasKittyResponse
    data object Unavailable : AtlasKittyResponse
    data object Abstained : AtlasKittyResponse
    data class Ranked(
        val domain: String,
        val modelVersion: String,
        val modelSha256: String,
        val ranks: List<AtlasKittyRank>,
    ) : AtlasKittyResponse
}

/**
 * Future implementation lives INSIDE Michi Music Mobile, once Kitty is
 * incorporated and approved. It must be invoked only on an explicit user
 * action and by a consumer-owned, cancellable, bounded off-main job.
 */
internal fun interface AtlasKittyRelationRanker {
    suspend fun rankDocumentedRelations(request: AtlasKittyRequest): AtlasKittyResponse
}

/** Current shipping behavior: zero model loading, zero network, zero work. */
internal object DisabledAtlasKittyRelationRanker : AtlasKittyRelationRanker {
    override suspend fun rankDocumentedRelations(request: AtlasKittyRequest): AtlasKittyResponse =
        AtlasKittyResponse.Disabled
}

/** Fail closed on missing or unverified evidence; send no local library data. */
internal fun atlasKittyRequestForDocumentedRelations(
    originGenreId: String,
    editorialRelations: List<AtlasVerifiedRelation>,
): AtlasKittyRequest? {
    val accepted = atlasAcceptedRelations(originGenreId, editorialRelations)
    if (originGenreId.isBlank() || accepted.isEmpty()) return null
    return AtlasKittyRequest(
        originGenreId = originGenreId,
        candidates = Collections.unmodifiableList(accepted.take(ATLAS_KITTY_MAX_CANDIDATES).map {
            AtlasKittyRelationKey(it.toGenreId, it.kind)
        }),
    )
}

/**
 * Reorder only existing, cited relationships; never add/remove an edge,
 * rewrite its history, invent a new source, change its causal direction,
 * or affect audio authorization. Invalid/ambiguous Kitty output returns null;
 * the caller retains canonical editorial order without claiming an AI result.
 *
 * The returned edges are the original editorial objects with the original
 * citations. The model scores are deliberately not converted into claims.
 */
internal fun atlasKittyAcceptedOrder(
    request: AtlasKittyRequest?,
    response: AtlasKittyResponse,
    editorialRelations: List<AtlasVerifiedRelation>,
): List<AtlasVerifiedRelation>? {
    val origin = request?.originGenreId ?: return null
    val accepted = atlasAcceptedRelations(origin, editorialRelations)
    if (accepted.isEmpty() || response !is AtlasKittyResponse.Ranked) return null

    val candidateKeys = accepted.map {
        AtlasKittyRelationKey(it.toGenreId, it.kind)
    }
    if (request.candidates.size !in 1..ATLAS_KITTY_MAX_CANDIDATES ||
        request.candidates.toList() != candidateKeys.take(ATLAS_KITTY_MAX_CANDIDATES)) return null
    if (response.domain != ATLAS_KITTY_RELATION_DOMAIN ||
        response.modelVersion.isBlank() || response.modelVersion.length > 128 ||
        response.modelVersion.any { it.isISOControl() } || !atlasRegistryWellFormedUtf16(response.modelVersion) ||
        !Regex("[0-9a-fA-F]{64}").matches(response.modelSha256) || response.modelSha256.all { it == '0' } ||
        response.ranks.isEmpty() || response.ranks.size > ATLAS_KITTY_MAX_RANKS
    ) return null

    val ranks = response.ranks.toList()
    if (ranks.size !in 1..ATLAS_KITTY_MAX_RANKS) return null
    val allowed = candidateKeys.take(ATLAS_KITTY_MAX_CANDIDATES).toSet()
    val seen = HashSet<AtlasKittyRelationKey>()
    for (rank in ranks) {
        if (rank.relation !in allowed || !seen.add(rank.relation) ||
            !rank.score.isFinite() || rank.score !in 0.0..1.0
        ) return null
    }
    // For equal scores keep editorial order; keep all unranked documented links.
    val indices = candidateKeys.withIndex().associate { it.value to it.index }
    val rankedKeys = ranks.sortedWith(
        compareByDescending<AtlasKittyRank> { it.score }
            .thenBy { indices[it.relation] ?: Int.MAX_VALUE }
    ).map { it.relation }
    val byKey = accepted.associateBy { AtlasKittyRelationKey(it.toGenreId, it.kind) }
    val rankedEdges = rankedKeys.mapNotNull(byKey::get)
    return Collections.unmodifiableList(rankedEdges + accepted.filter {
        AtlasKittyRelationKey(it.toGenreId, it.kind) !in seen
    })
}

/** Compatibility helper: fallback is presentation only, never an accepted AI result. */
internal fun atlasKittyCuratedOrder(
    request: AtlasKittyRequest?,
    response: AtlasKittyResponse,
    editorialRelations: List<AtlasVerifiedRelation>,
): List<AtlasVerifiedRelation> = atlasKittyAcceptedOrder(request, response, editorialRelations)
    ?: request?.let { atlasAcceptedRelations(it.originGenreId, editorialRelations) }.orEmpty()
