package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException

/** Evidence only: even a unique candidate does not grant an identity or a write. */
internal data class ArtistBatchCandidateFinding(val candidates: List<ArtistLookupCandidate>)

internal const val ARTIST_RESEARCH_PAGE = 32

/** A capable Room store proves absence in one transaction. False is negative
 * evidence, never permission to fall back to per-album reads. */
interface ArtistResearchAbsenceStore {
    suspend fun isResearchCreditUnconfirmed(libraryId: String, credit: String, albumIds: List<String>): Boolean
}

/** Duplicate provider IDs must agree before truncating display strings. Never
 * turn conflicting facts about one identity into a single reassuring candidate. */
internal fun validatedArtistResearchCandidates(rows: List<ArtistLookupCandidate>): List<ArtistLookupCandidate>? {
    if (rows.size > 5 || rows.any { canonicalArtistMbid(it.mbid) != it.mbid || it.name.isBlank() }) return null
    if (rows.groupBy { it.mbid }.values.any { it.distinct().size != 1 }) return null
    return rows.distinctBy { it.mbid }.map { it.copy(name = it.name.take(180),
        disambiguation = it.disambiguation.take(240), type = it.type.take(60), area = it.area.take(120)) }
}

/** A lost connection revokes external admissions for this page permanently.
 * It does not erase results already published or grant an automatic resume. */
internal class ArtistResearchNetworkGuard(private val permitted: () -> Boolean) {
    private var revoked = false
    fun current(): Boolean {
        if (revoked) return false
        if (!try { permitted() } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { false }) revoked = true
        return !revoked
    }
}

/** Live findings must carry exactly the declared evidence. Legacy display-only REVIEW
 * rows without candidates remain visible but never become candidate-selection input. */
internal fun artistResearchRowValid(row: ArtistBatchRow, terminal: Boolean): Boolean {
    if (row.coverage != null) return false
    val finding = row.candidates
    if (finding != null) return row.status == ArtistBatchRowStatus.REVIEW &&
        validatedArtistResearchCandidates(finding.candidates) == finding.candidates &&
        row.reason == if (finding.candidates.isEmpty()) "RESEARCH_NO_CANDIDATES" else "RESEARCH_CANDIDATES"
    return when (row.status) {
        ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED -> true
        ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE -> !terminal
        else -> false
    }
}

/** A separate network purpose. Never interpret local audit/NO_IO consent as a grant. */
internal data class ArtistBatchResearchPage(val plan: ArtistBatchPlan, val remaining: Int,
    val onlyRetry: ArtistBatchKey? = null, val retryBasis: List<ArtistBatchRow> = emptyList()) {
    fun validRetryBasis(): Boolean = if (retryBasis.isEmpty()) onlyRetry == null else
        retryBasis.map { it.key } == plan.tasks.map { it.key } &&
            retryBasis.all { it.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) &&
                it.candidates == null && artistResearchRowValid(it, terminal = true) } &&
            (onlyRetry == null || (plan.tasks.size == 1 && plan.tasks.single().key == onlyRetry))
}

internal fun artistResearchPage(
    full: ArtistBatchPlan, audit: ArtistBatchState, previous: ArtistBatchState,
): ArtistBatchResearchPage? {
    if (!full.valid() || audit.phase != ArtistBatchPhase.FINISHED ||
        audit.rows.map { it.key } != full.tasks.map { it.key }) return null
    val eligible = full.tasks.zip(audit.rows).filter { (task, row) ->
        task.receipt != null && row.status == ArtistBatchRowStatus.REVIEW &&
            row.reason == "IDENTITY_NOT_CONFIRMED" && row.coverage == null && row.candidates == null
    }.map { it.first }
    val eligibleKeys = eligible.map { it.key }.toSet()
    if (previous.phase !in setOf(ArtistBatchPhase.IDLE, ArtistBatchPhase.FINISHED,
            ArtistBatchPhase.CANCELLED, ArtistBatchPhase.FAILED) ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size ||
        (previous.phase == ArtistBatchPhase.IDLE && previous.rows.isNotEmpty()) ||
        previous.rows.any { it.key !in eligibleKeys || !artistResearchRowValid(it, terminal = true) }) return null
    val attempted = previous.rows.map { it.key }.toSet()
    val pending = eligible.filter { it.key !in attempted }
    if (pending.isEmpty()) return null
    return ArtistBatchResearchPage(full.copy(tasks = pending.take(ARTIST_RESEARCH_PAGE)).frozen(),
        pending.size.coerceAtLeast(0))
}

/** Retries are explicit, bounded and do not replace successful candidate findings. */
internal fun artistResearchRetry(full: ArtistBatchPlan, audit: ArtistBatchState, previous: ArtistBatchState,
    onlyRetry: ArtistBatchKey? = null): ArtistBatchResearchPage? {
    val eligibility = artistResearchPage(full, audit, ArtistBatchState()) ?: return null
    if (previous.phase !in setOf(ArtistBatchPhase.FINISHED, ArtistBatchPhase.CANCELLED, ArtistBatchPhase.FAILED) ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size) return null
    val eligibleKeys = full.tasks.zip(audit.rows).filter { (task, row) -> task.receipt != null &&
        row.status == ArtistBatchRowStatus.REVIEW && row.reason == "IDENTITY_NOT_CONFIRMED" &&
        row.coverage == null && row.candidates == null }.map { it.first.key }.toSet()
    if (previous.rows.any { it.key !in eligibleKeys || !artistResearchRowValid(it, terminal = true) }) return null
    val retry = previous.rows.filter { it.status in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) }.map { it.key }.toSet()
    val tasks = full.tasks.filter { it.key in retry && (onlyRetry == null || it.key == onlyRetry) }
    if (tasks.isEmpty()) return null
    val selected = tasks.take(ARTIST_RESEARCH_PAGE)
    val byKey = previous.rows.associateBy { it.key }
    return ArtistBatchResearchPage(eligibility.plan.copy(tasks = selected).frozen(), tasks.size, onlyRetry,
        selected.map { checkNotNull(byKey[it.key]).copy() }).takeIf { it.validRetryBasis() }
}

internal fun mergeArtistResearch(full: ArtistBatchPlan, previous: ArtistBatchState,
    admitted: ArtistBatchResearchPage, latest: ArtistBatchState): ArtistBatchState? {
    val page = admitted.plan
    if (!admitted.validRetryBasis() || admitted.remaining < page.tasks.size) return null
    val fullKeys = full.tasks.map { it.key }.toSet()
    if (!full.valid() || page.stamp != full.stamp || !page.valid() || page.tasks.size !in 1..ARTIST_RESEARCH_PAGE ||
        page.tasks.any { it.receipt == null || it !in full.tasks } ||
        latest.phase == ArtistBatchPhase.IDLE || latest.rows.map { it.key } != page.tasks.map { it.key } ||
        previous.phase == ArtistBatchPhase.RUNNING || previous.phase == ArtistBatchPhase.CONTEXT_CHANGED ||
        (previous.phase == ArtistBatchPhase.IDLE && previous.rows.isNotEmpty()) ||
        previous.rows.map { it.key }.distinct().size != previous.rows.size ||
        previous.rows.any { it.key !in fullKeys || !artistResearchRowValid(it, terminal = true) } ||
        latest.rows.any { !artistResearchRowValid(it, terminal = latest.phase != ArtistBatchPhase.RUNNING) }) return null
    val newKeys = latest.rows.map { it.key }.toSet()
    val priorByKey = previous.rows.associateBy { it.key }
    if (page.tasks.mapNotNull { priorByKey[it.key] } != admitted.retryBasis) return null
    if (previous.rows.any { it.key in newKeys && it.status !in setOf(ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.NOT_EXECUTED) }) return null
    val merged = (previous.rows + latest.rows).associateBy { it.key }
    return ArtistBatchState(latest.phase, full.tasks.mapNotNull { merged[it.key] })
}

internal class ArtistBatchResearchConsent private constructor(private val page: ArtistBatchResearchPage, private val issued: Long) {
    private val used = AtomicBoolean(false)
    fun consume(expected: ArtistBatchResearchPage, now: Long): Boolean = page == expected && now >= issued &&
        now - issued < 60_000L && used.compareAndSet(false, true)
    companion object {
        fun explicit(page: ArtistBatchResearchPage, confirmed: Boolean, now: Long): ArtistBatchResearchConsent? =
            if (confirmed && now in 0..(Long.MAX_VALUE - 60_000L) && page.plan.valid() && page.plan.tasks.size in 1..ARTIST_RESEARCH_PAGE &&
                page.plan.tasks.all { it.receipt != null } && page.remaining >= page.plan.tasks.size && page.validRetryBasis())
                ArtistBatchResearchConsent(page.copy(plan = page.plan.frozen(), retryBasis = page.retryBasis.toList()), now) else null
    }
}

/** Use existing foreground admission and checkpoints. Only this purpose-specific entry
 * point can instantiate the worker. A local audit receipt is not a network permission.
 * Names only are sent to the shared MusicBrainz gateway; no album titles/paths/IDs are sent.
 */
internal suspend fun runArtistBatchResearch(
    coordinator: ArtistForegroundBatch, page: ArtistBatchResearchPage, consent: ArtistBatchResearchConsent,
    clock: () -> Long, foreground: () -> Boolean, currentStamp: suspend () -> ArtistBatchStamp?,
    currentDestination: suspend (ArtistDestinationReceipt) -> Boolean,
    store: ArtistEnrichmentSelectionStore, search: suspend (String) -> List<ArtistLookupCandidate>,
    revalidateDestination: suspend (ArtistDestinationReceipt) -> Boolean,
    networkPermitted: () -> Boolean,
): ArtistBatchAdmission {
    val frozenPage = page.copy(plan = page.plan.frozen(), retryBasis = page.retryBasis.toList())
    val plan = frozenPage.plan
    val network = ArtistResearchNetworkGuard(networkPermitted)
    if (!foreground() || currentStamp() != plan.stamp || !network.current() || !consent.consume(frozenPage, clock())) return ArtistBatchAdmission.REJECTED
    val localConsent = ArtistBatchConsent.explicit(plan, ArtistBatchMode.INTELLIGENT, true, clock()) ?: return ArtistBatchAdmission.REJECTED
    // Success AND failure are shared only within this explicit session. No hidden retries.
    val cache = mutableMapOf<String, List<ArtistLookupCandidate>?>()
    val worker = ArtistBatchWorker { receipt, _, checkpoint ->
        val library = receipt.destination.libraryId
        val credit = receipt.credit
        val albums = receipt.destination.albumIds
        suspend fun stillUnconfirmed(): Boolean {
            if (albums.size !in 1..512 || !receipt.permits(library, credit, albums)) return false
            checkpoint()
            if (store is ArtistResearchAbsenceStore) {
                val absent = store.isResearchCreditUnconfirmed(library, credit, albums)
                checkpoint()
                return absent
            }
            if (store.load(library, credit, albums) != null) return false
            for (album in albums) {
                checkpoint()
                if (store.load(library, credit, listOf(album)) != null) return false
            }
            checkpoint()
            return store.load(library, credit, albums) == null
        }
        fun review(reason: String) = ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = reason)
        try {
            if (!stillUnconfirmed()) review("RESEARCH_IDENTITY_CHANGED")
            else if (!revalidateDestination(receipt)) review("RESEARCH_MEMBERSHIP_CHANGED")
            else {
                checkpoint()
                if (!network.current()) return@ArtistBatchWorker ArtistBatchOutcome(
                    ArtistBatchRowStatus.FAILED, reason = "RESEARCH_NETWORK_UNAVAILABLE")
                if (!cache.containsKey(credit)) {
                    cache[credit] = try {
                        val rows = search(credit)
                        checkpoint()
                        if (!network.current()) null else validatedArtistResearchCandidates(rows)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { null }
                }
                val candidates = cache[credit]
                if (!network.current()) ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "RESEARCH_NETWORK_UNAVAILABLE")
                else if (!stillUnconfirmed()) review("RESEARCH_IDENTITY_CHANGED")
                else if (!revalidateDestination(receipt)) review("RESEARCH_MEMBERSHIP_CHANGED")
                else if (!network.current()) ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "RESEARCH_NETWORK_UNAVAILABLE")
                else if (candidates == null) ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "RESEARCH_PROVIDER_ERROR")
                else ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW,
                    reason = if (candidates.isEmpty()) "RESEARCH_NO_CANDIDATES" else "RESEARCH_CANDIDATES",
                    candidates = ArtistBatchCandidateFinding(candidates))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: ArtistAssociationAmbiguousException) { review("AMBIGUOUS_ASSOCIATION") }
        catch (_: Exception) { ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "LOCAL_READ_ERROR") }
    }
    return coordinator.run(plan, localConsent, foreground, currentStamp, currentDestination, worker)
}
