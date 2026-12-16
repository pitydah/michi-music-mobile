package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A bounded observation of the last finished download page, never an audit/consent input. */
internal data class ArtistPostDownloadCoverage(val rows: List<ArtistBatchRow>) {
    val totals: ArtistAuditTotals get() = ArtistBatchState(ArtistBatchPhase.FINISHED, rows).auditTotals()
    val requiresNewAudit: Boolean get() = rows.any { it.status !in setOf(ArtistBatchRowStatus.COMPLETE,
        ArtistBatchRowStatus.PARTIAL) || it.coverage?.identity != true }
}

private class ArtistPostDownloadRevoked : CancellationException("Contexto de comprobación revocado")

/** No provider or write API here. Only the exact page that finished can be inspected.
 * Each destination must be revalidated independently before and after the local read.
 * Do not turn the observation into a full-catalogue audit or a write grant. */
internal suspend fun readArtistPostDownloadCoverage(
    full: ArtistBatchPlan, page: ArtistBatchDownloadPage, terminal: ArtistBatchState,
    current: suspend () -> Boolean,
    revalidate: suspend (ArtistDestinationReceipt) -> Boolean,
    read: suspend (ArtistDestinationReceipt, suspend () -> Unit) -> ArtistBatchOutcome,
    perContextTimeoutMs: Long = 30_000L, totalTimeoutMs: Long = 90_000L,
): ArtistPostDownloadCoverage? {
    if (!full.valid() || !page.plan.valid() || page.plan.stamp != full.stamp ||
        page.plan.tasks.size !in 1..ARTIST_DOWNLOAD_PAGE || page.remaining < page.plan.tasks.size ||
        page.plan.tasks.any { it.receipt == null || it !in full.tasks } ||
        terminal.phase != ArtistBatchPhase.FINISHED || terminal.rows.map { it.key } != page.plan.tasks.map { it.key } ||
        terminal.rows.any { it.candidates != null || it.status in setOf(ArtistBatchRowStatus.QUEUED,
            ArtistBatchRowStatus.ACTIVE, ArtistBatchRowStatus.NOT_EXECUTED) ||
            (it.status == ArtistBatchRowStatus.COMPLETE && it.coverage?.complete != true) } ||
        perContextTimeoutMs <= 0 || totalTimeoutMs <= 0) return null
    // Freeze receipts before suspending; no retaining all prior pages or artwork payloads.
    val selected = page.plan.frozen()
    suspend fun checkpoint() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw ArtistPostDownloadRevoked()
        currentCoroutineContext().ensureActive()
    }
    fun unknown(key: ArtistBatchKey, reason: String) = ArtistBatchRow(key, ArtistBatchRowStatus.FAILED, reason = reason)
    return try {
        withTimeoutOrNull(totalTimeoutMs) {
            checkpoint()
            val rows = selected.tasks.map { task ->
                val receipt = checkNotNull(task.receipt)
                val observed = withTimeoutOrNull(perContextTimeoutMs) readContext@{
                    try {
                        checkpoint()
                        if (!revalidate(receipt)) return@readContext unknown(task.key, "POST_DOWNLOAD_DESTINATION_CHANGED")
                        checkpoint()
                        val outcome = read(receipt, ::checkpoint)
                        checkpoint()
                        if (!revalidate(receipt)) return@readContext unknown(task.key, "POST_DOWNLOAD_DESTINATION_CHANGED")
                        checkpoint()
                        // Only actual local audit evidence, never candidates or download outcome flags.
                        if (outcome.candidates != null || !artistObservedCoverageValid(outcome.status, outcome.coverage))
                            unknown(task.key, "POST_DOWNLOAD_INVALID_OBSERVATION")
                        else ArtistBatchRow(task.key, outcome.status, outcome.coverage, outcome.reason)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { unknown(task.key, "LOCAL_READ_ERROR") }
                } ?: unknown(task.key, "POST_DOWNLOAD_READ_TIMEOUT")
                checkpoint()
                observed
            }
            checkpoint()
            ArtistPostDownloadCoverage(rows)
        }
    } catch (_: ArtistPostDownloadRevoked) { null }
}

/** Latest independent readbacks within ONE live audit page. No history or admission
 * authority. Invalidate rows before retry so old success cannot mask unknown mutation. */
internal fun artistObservedCoverageValid(status: ArtistBatchRowStatus, coverage: ArtistBatchCoverage?): Boolean = when (status) {
    ArtistBatchRowStatus.COMPLETE -> coverage?.complete == true
    ArtistBatchRowStatus.PARTIAL -> coverage?.identity == true && !coverage.complete
    ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED -> coverage == null
    else -> false
}
internal fun mergeArtistPostDownloadObservations(full: ArtistBatchPlan,
    previous: ArtistPostDownloadCoverage?, page: ArtistBatchDownloadPage,
    observed: ArtistPostDownloadCoverage?): ArtistPostDownloadCoverage? {
    if (!full.valid() || !page.plan.valid() || page.plan.stamp != full.stamp ||
        page.plan.tasks.size !in 1..ARTIST_DOWNLOAD_PAGE || page.plan.tasks.any { it !in full.tasks || it.receipt == null }) return null
    val keys = full.tasks.map { it.key }
    val selected = page.plan.tasks.map { it.key }
    val old = previous?.rows.orEmpty()
    if (old.map { it.key }.distinct().size != old.size || old.any { it.key !in keys || it.candidates != null ||
        !artistObservedCoverageValid(it.status, it.coverage) }) return null
    // Missing post-read means invalidate only the attempted contexts, not unrelated observations.
    val next = observed?.rows ?: emptyList()
    if (observed != null && (next.map { it.key } != selected || next.any { it.candidates != null ||
        !artistObservedCoverageValid(it.status, it.coverage) })) return null
    val byKey = (old.filterNot { it.key in selected } + next).associateBy { it.key }
    return ArtistPostDownloadCoverage(keys.mapNotNull(byKey::get)).takeIf { it.rows.isNotEmpty() }
}
