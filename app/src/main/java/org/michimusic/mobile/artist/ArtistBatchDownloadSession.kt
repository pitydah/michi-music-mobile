package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.artistRetryableDownloadReason

internal const val ARTIST_DOWNLOAD_PAGE = 16

/** Revocation of an observed permission lasts for this explicit session. No automatic
 * resume after a network/foreground/permission change; a new session needs new consent. */
internal class ArtistDownloadPermissionGuard(private val permitted: () -> Boolean) {
    private val revoked = AtomicBoolean(false)
    fun current(): Boolean {
        if (revoked.get()) return false
        val allowed = try { permitted() }
            catch (cancelled: kotlinx.coroutines.CancellationException) { revoked.set(true); throw cancelled }
            catch (_: Exception) { false }
        if (!allowed) revoked.set(true)
        return !revoked.get()
    }
}

/** Complete flags are only meaningful with identity. Partial results may retain
 * complete stored coverage after a failed refresh, but never invent identity. */
internal fun artistDownloadRowValid(row: ArtistBatchRow, terminal: Boolean): Boolean {
    if (row.candidates != null || (row.coverage != null && !row.coverage.identity)) return false
    return when (row.status) {
        ArtistBatchRowStatus.COMPLETE -> row.coverage?.complete == true
        ArtistBatchRowStatus.PARTIAL -> row.coverage?.identity == true
        ArtistBatchRowStatus.SKIPPED -> true
        ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED -> row.coverage == null
        ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE -> !terminal && row.coverage == null
    }
}
internal data class ArtistBatchDownloadPage(val plan: ArtistBatchPlan, val remaining: Int,
    val onlyRetry: ArtistBatchKey? = null, val retryBasis: List<ArtistBatchRow> = emptyList()) {
    /** Snapshot of the exact causes that justified this retry. No history is a grant. */
    fun validRetryBasis(): Boolean = if (retryBasis.isEmpty()) onlyRetry == null else
        retryBasis.map { it.key } == plan.tasks.map { it.key } &&
            retryBasis.all { it.retryableDownload() && artistDownloadRowValid(it, terminal = true) } &&
            (onlyRetry == null || (plan.tasks.size == 1 && plan.tasks.single().key == onlyRetry))
}
internal data class ArtistBatchDownloadGrants(val profile: Boolean, val artwork: Boolean, val forceProfile: Boolean = false) {
    fun valid(mode: ArtistBatchMode) = (profile || artwork) && (!forceProfile || (profile && mode == ArtistBatchMode.COMPLETE))
}

/** Only a live result of a failed provider/persistence attempt is retryable.
 * Missing data, revoked identity and manual protection are not retry signals. */
internal fun ArtistBatchRow.retryableDownload(): Boolean = candidates == null && (
    (status == ArtistBatchRowStatus.FAILED && artistRetryableDownloadReason(reason)) ||
        (status == ArtistBatchRowStatus.NOT_EXECUTED && reason == "NOT_STARTED") ||
        (status == ArtistBatchRowStatus.PARTIAL && artistRetryableDownloadReason(reason) && coverage?.identity == true)
)

/** Only freshly audited, confirmed contexts enter this queue. Complete coverage can still
 * be stale, so the worker must decide the actual field operations from fresh readback. */
internal fun artistDownloadPage(full: ArtistBatchPlan, audit: ArtistBatchState, previous: ArtistBatchState,
    retry: Boolean = false, mode: ArtistBatchMode = ArtistBatchMode.INTELLIGENT,
    grants: ArtistBatchDownloadGrants = ArtistBatchDownloadGrants(true, true),
    onlyRetry: ArtistBatchKey? = null): ArtistBatchDownloadPage? {
    if (onlyRetry != null && !retry) return null
    if (artistDownloadRequiresAudit(previous) || !grants.valid(mode) || !full.valid() || audit.phase != ArtistBatchPhase.FINISHED || audit.rows.map { it.key } != full.tasks.map { it.key }) return null
    val eligible = full.tasks.zip(audit.rows).filter { (task, row) ->
        task.receipt != null && row.coverage?.identity == true && artistDownloadRowValid(row, terminal = true) &&
            row.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.SKIPPED)
    }.map { it.first }
    val keys = eligible.map { it.key }.toSet()
    if (previous.phase !in setOf(ArtistBatchPhase.IDLE, ArtistBatchPhase.FINISHED) ||
        (previous.phase == ArtistBatchPhase.IDLE && previous.rows.isNotEmpty()) ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size || previous.rows.any { it.key !in keys ||
            it.candidates != null || it.status in setOf(ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE) }) return null
    val previousByKey = previous.rows.associateBy { it.key }
    val selected = eligible.filter { task ->
        val row = previousByKey[task.key]
        if (retry) (onlyRetry == null || task.key == onlyRetry) && row?.retryableDownload() == true &&
            artistBatchRetryFields(row.reason).permitted(grants) else row == null
    }
    // A current audit can prioritize missing requested fields, never prove that the
    // remainder is up to date. The worker must still recheck every admitted context.
    val ordered = if (!retry && mode == ArtistBatchMode.INTELLIGENT) {
        val coverageByKey = audit.rows.associate { it.key to it.coverage }
        val (missing, other) = selected.partition { task ->
            val c = coverageByKey[task.key] ?: return@partition false
            (grants.profile && !c.biography) || (grants.artwork && (!c.thumb || !c.hero))
        }
        missing + other
    } else selected
    if (ordered.isEmpty()) return null
    val tasks = ordered.take(ARTIST_DOWNLOAD_PAGE)
    val basis = if (retry) tasks.map { checkNotNull(previousByKey[it.key]).copy() } else emptyList()
    return ArtistBatchDownloadPage(full.copy(tasks = tasks).frozen(), ordered.size, onlyRetry, basis)
        .takeIf { it.validRetryBasis() }
}

/** Merge only the exact admitted page; preserve completed observations from other pages.
 * Interrupted/failed rows can be retried explicitly; never treat candidates as coverage. */
internal fun mergeArtistDownload(full: ArtistBatchPlan, previous: ArtistBatchState,
    page: ArtistBatchDownloadPage, latest: ArtistBatchState): ArtistBatchState? {
    if (!full.valid() || !page.plan.valid() || page.plan.stamp != full.stamp ||
        page.plan.tasks.any { it !in full.tasks } || latest.phase == ArtistBatchPhase.IDLE ||
        latest.rows.map { it.key } != page.plan.tasks.map { it.key } ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size ||
        previous.rows.any { old -> full.tasks.none { it.key == old.key } || old.candidates != null ||
            old.status in setOf(ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE) } ||
        latest.rows.any { !artistDownloadRowValid(it, terminal = latest.phase != ArtistBatchPhase.RUNNING) }) return null
    val newKeys = latest.rows.map { it.key }.toSet()
    val previousByKey = previous.rows.associateBy { it.key }
    if (!page.validRetryBasis() || page.plan.tasks.size !in 1..ARTIST_DOWNLOAD_PAGE ||
        page.remaining < page.plan.tasks.size ||
        page.plan.tasks.mapNotNull { previousByKey[it.key] } != page.retryBasis ||
        previous.rows.any { it.key in newKeys && !it.retryableDownload() }) return null
    val merged = (previous.rows + latest.rows).associateBy { it.key }
    return ArtistBatchState(latest.phase, full.tasks.mapNotNull { merged[it.key] })
}

/** One-use consent explicitly distinct from local audit and candidate research. */
internal class ArtistBatchDownloadConsent private constructor(private val page: ArtistBatchDownloadPage,
    val mode: ArtistBatchMode, val grants: ArtistBatchDownloadGrants, private val issued: Long) {
    private val used = AtomicBoolean(false)
    fun consume(expected: ArtistBatchDownloadPage, now: Long) = page == expected && now >= issued &&
        now - issued < 60_000L && used.compareAndSet(false, true)
    fun sessionCurrent(now: Long) = now >= issued && now - issued < 1_800_000L
    companion object {
        fun explicit(page: ArtistBatchDownloadPage, mode: ArtistBatchMode, grants: ArtistBatchDownloadGrants,
            confirmed: Boolean, now: Long): ArtistBatchDownloadConsent? =
            if (confirmed && now in 0..(Long.MAX_VALUE - 1_800_000L) && grants.valid(mode) &&
                page.plan.valid() && page.plan.tasks.size in 1..ARTIST_DOWNLOAD_PAGE &&
                page.remaining >= page.plan.tasks.size && page.plan.tasks.all { it.receipt != null } &&
                page.validRetryBasis() && page.retryBasis.all { artistBatchRetryFields(it.reason).permitted(grants) })
                ArtistBatchDownloadConsent(page.copy(plan = page.plan.frozen(), retryBasis = page.retryBasis.toList()), mode, grants, now) else null
    }
}

/** Ready for integration tests, NOT an enabled release path. Real host admission stays
 * closed until the two-DB Room tests, provider permissions and lifecycle are certified.
 * Do not turn releaseGate on from a UI checkbox or a historic receipt. */
internal suspend fun runArtistBatchDownload(
    coordinator: ArtistForegroundBatch, full: ArtistBatchPlan, audit: ArtistBatchState,
    previous: ArtistBatchState, page: ArtistBatchDownloadPage, retry: Boolean,
    consent: ArtistBatchDownloadConsent, clock: () -> Long, foreground: () -> Boolean,
    currentStamp: suspend () -> ArtistBatchStamp?, currentDestination: suspend (ArtistDestinationReceipt) -> Boolean,
    store: ArtistEnrichmentSelectionStore, gateway: ArtistEnrichmentGateway,
    artwork: ArtistBatchArtworkResolver, artworkStore: ArtistArtworkStore,
    verifySelection: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection,
    leaseFactory: ArtistBatchLeaseFactory,
    profilePermitted: () -> Boolean, artworkPermitted: () -> Boolean,
    releaseGate: () -> Boolean = { false },
): ArtistBatchAdmission {
    val admittedPage = page.copy(plan = page.plan.frozen(), retryBasis = page.retryBasis.toList())
    if (!releaseGate() || !foreground() || artistDownloadPage(full, audit, previous, retry, consent.mode, consent.grants, admittedPage.onlyRetry) != admittedPage ||
        currentStamp() != admittedPage.plan.stamp) return ArtistBatchAdmission.REJECTED
    val session = ArtistDownloadPermissionGuard { releaseGate() && foreground() && consent.sessionCurrent(clock()) }
    val profile = ArtistDownloadPermissionGuard { session.current() && consent.grants.profile && profilePermitted() }
    val photos = ArtistDownloadPermissionGuard { session.current() && consent.grants.artwork && artworkPermitted() }
    fun profileAllowed() = profile.current()
    fun artworkAllowed() = photos.current()
    val admittedFields = admittedPage.retryBasis.map { artistBatchRetryFields(it.reason) }
    val canPerform = if (admittedFields.isEmpty()) profileAllowed() || artworkAllowed()
        else admittedFields.any { (it.profile && profileAllowed()) || (it.artwork && artworkAllowed()) }
    if (!canPerform || !consent.consume(admittedPage, clock())) return ArtistBatchAdmission.REJECTED
    val localConsent = ArtistBatchConsent.explicit(admittedPage.plan, consent.mode, true, clock()) ?: return ArtistBatchAdmission.REJECTED
    val retryByKey = admittedPage.retryBasis.associateBy { it.key }
    val worker = ArtistBatchConfirmedWorker(store, gateway, artwork, artworkStore, verifySelection,
        ::profileAllowed, ::artworkAllowed, { consent.grants.forceProfile && profileAllowed() }, leaseFactory,
        profileMemo = ArtistBatchProfileMemo(),
        retryFields = { key -> retryByKey[key]?.let { artistBatchRetryFields(it.reason) } })
    return coordinator.run(admittedPage.plan, localConsent, { session.current() }, currentStamp, currentDestination, worker)
}
