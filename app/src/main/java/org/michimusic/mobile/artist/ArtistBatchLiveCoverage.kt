package org.michimusic.mobile.artist

/** Observations only. Each page keeps its own initial audit, attempts and readback.
 * A download flag is never proof of coverage. A failed/missing readback supersedes
 * older audit evidence for the affected context. */
internal data class ArtistLivePageEvidence(val audit: ArtistBatchState, val download: ArtistBatchState,
    val post: ArtistPostDownloadCoverage?)
internal data class ArtistLiveCatalogueCoverage(val total: Int, val observed: Int,
    val unknown: Int, val identities: Int, val biographies: Int, val portraits: Int, val covers: Int,
    val complete: Int, val review: Int, val failed: Int)

internal fun artistLivePageRows(plan: ArtistBatchPlan, evidence: ArtistLivePageEvidence): List<ArtistBatchRow>? {
    if (!plan.valid()) return null
    val keys = plan.tasks.map { it.key }
    val keySet = keys.toSet()
    val audit = evidence.audit
    val download = evidence.download
    val post = evidence.post?.rows.orEmpty()
    if ((audit.rows.isNotEmpty() && audit.rows.map { it.key } != keys) ||
        (audit.phase == ArtistBatchPhase.IDLE && audit.rows.isNotEmpty()) ||
        audit.rows.any { it.candidates != null } ||
        download.rows.map { it.key }.distinct().size != download.rows.size ||
        download.rows.any { it.key !in keySet || it.candidates != null } ||
        post.map { it.key }.distinct().size != post.size || post.any { it.key !in keySet || it.candidates != null ||
            !artistObservedCoverageValid(it.status, it.coverage) }) return null
    val old = audit.rows.associateBy { it.key }
    val attempted = download.rows.map { it.key }.toSet()
    if (post.any { it.key !in attempted }) return null
    val fresh = post.associateBy { it.key }
    return keys.map { key ->
        val checked = fresh[key]
        if (checked != null) checked
        else if (key in attempted) ArtistBatchRow(key, ArtistBatchRowStatus.NOT_EXECUTED,
            reason = "POST_DOWNLOAD_READ_REQUIRED")
        else old[key]?.takeIf { artistObservedCoverageValid(it.status, it.coverage) }
            ?: ArtistBatchRow(key, ArtistBatchRowStatus.NOT_EXECUTED, reason = "NOT_STARTED")
    }
}

/** Catalogue totals are lower bounds from explicit observations, not a simultaneous
 * snapshot, not an admission input. Missing pages remain unknown. */
internal fun artistLiveCatalogueCoverage(pages: List<ArtistBatchPlan>, observed: Map<Int, ArtistLivePageEvidence>): ArtistLiveCatalogueCoverage? {
    if (pages.isEmpty() || pages.size > 256 || pages.any { !it.valid() || it.stamp != pages.first().stamp } ||
        observed.keys.any { it !in pages.indices }) return null
    val allKeys = pages.flatMap { it.tasks.map { t -> t.key } }
    if (allKeys.size > ArtistBatchPlanner.MAX_CATALOGUE_CONTEXTS || allKeys.distinct().size != allKeys.size) return null
    val rows = pages.flatMapIndexed { index, plan ->
        val page = observed[index]
        if (page == null) emptyList() else artistLivePageRows(plan, page) ?: return null
    }
    val known = rows.filter { it.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.REVIEW) }
    return ArtistLiveCatalogueCoverage(allKeys.size, known.size, allKeys.size-known.size,
        known.count { it.coverage?.identity == true }, known.count { it.coverage?.biography == true },
        known.count { it.coverage?.thumb == true }, known.count { it.coverage?.hero == true },
        known.count { it.coverage?.complete == true }, known.count { it.status == ArtistBatchRowStatus.REVIEW },
        rows.count { it.status == ArtistBatchRowStatus.FAILED })
}
