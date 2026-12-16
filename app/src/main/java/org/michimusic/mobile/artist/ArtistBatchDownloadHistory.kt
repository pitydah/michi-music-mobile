package org.michimusic.mobile.artist

import java.security.MessageDigest

/** Historical download observations never become ArtistBatchState or a new grant.
 * Separate domain and file from audit/research. Missing rows mean not observed,
 * not "failed" or "complete". The last terminal series in a block is replaced. */
internal object ArtistBatchDownloadHistoryPolicy {
    private val terminal = setOf(ArtistBatchPhase.FINISHED, ArtistBatchPhase.CANCELLED, ArtistBatchPhase.FAILED)
    private val finalStatuses = setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL,
        ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.SKIPPED, ArtistBatchRowStatus.NOT_EXECUTED)

    fun key(plan: ArtistBatchPlan): String = MessageDigest.getInstance("SHA-256")
        .digest(("artist-download-history-v1:" + ArtistBatchHistoryPolicy.key(plan)).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }

    fun capture(plan: ArtistBatchPlan, audit: ArtistBatchState, download: ArtistBatchState, now: Long): ArtistBatchHistory? {
        if (!plan.valid() || plan.tasks.isEmpty() || now <= 0 || download.phase !in terminal ||
            audit.phase != ArtistBatchPhase.FINISHED || audit.rows.map { it.key } != plan.tasks.map { it.key } ||
            download.rows.isEmpty() || download.rows.map { it.key }.distinct().size != download.rows.size) return null
        val eligible = plan.tasks.zip(audit.rows).filter { (task, row) ->
            task.receipt != null && row.coverage?.identity == true && row.candidates == null &&
                row.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.SKIPPED)
        }.map { it.first.key }.toSet()
        if (download.rows.any { row -> row.key !in eligible || row.candidates != null || row.status !in finalStatuses ||
                (row.status == ArtistBatchRowStatus.COMPLETE && row.coverage?.complete != true) ||
                (row.coverage != null && !row.coverage.identity) ||
                (row.status in setOf(ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) && row.coverage != null) }) return null
        val indexed = download.rows.associateBy { it.key }
        // Reject out-of-order state rather than accidentally relabel an observation.
        if (download.rows.map { it.key } != plan.tasks.map { it.key }.filter(indexed::containsKey)) return null
        val record = ArtistBatchHistory(key(plan), now, download.phase, plan.tasks.map { task ->
            val row = indexed[task.key]
            ArtistHistoryRow(row?.status ?: ArtistBatchRowStatus.NOT_EXECUTED, row?.coverage, null)
        })
        return record
    }

    fun matches(plan: ArtistBatchPlan, saved: ArtistBatchHistory): Boolean = plan.valid() && plan.tasks.isNotEmpty() &&
        saved.key == key(plan) && saved.rows.size == plan.tasks.size && saved.phase in terminal &&
        saved.rows.all { it.candidateCount == null }
}
