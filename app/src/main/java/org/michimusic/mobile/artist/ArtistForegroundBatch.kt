package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

internal enum class ArtistBatchMode { INTELLIGENT, COMPLETE, REPAIR }
internal data class ArtistBatchStamp(val root: String, val epoch: Long, val revision: Long, val selection: Long, val scope: String) {
    fun matches(snapshot: ArtistContextSnapshot) = root == snapshot.rootSourceId && epoch == snapshot.rootEpoch &&
        revision == snapshot.catalogueRevision && selection == snapshot.scopeGeneration
    fun valid() = root.isNotBlank() && epoch >= 0 && revision >= 0 && selection >= 0 && scope.isNotBlank()
}
internal data class ArtistBatchCredit(val credit: String, val plan: ArtistDestinationPlan)
internal data class ArtistBatchKey(val credit: String, val libraryId: String?)
internal data class ArtistBatchTask(val key: ArtistBatchKey, val receipt: ArtistDestinationReceipt?, val reviewReason: ArtistDestinationBlock? = null)
internal data class ArtistBatchPlan(val stamp: ArtistBatchStamp, val tasks: List<ArtistBatchTask>) {
    fun frozen(): ArtistBatchPlan {
        // Sibling owners share the same frozen plan; don't copy the entire owner graph
        // for every task in a large multi-library catalogue.
        val copied = java.util.IdentityHashMap<ArtistDestinationPlan.Ready, ArtistDestinationPlan.Ready>()
        return copy(tasks = tasks.map { task ->
            val receipt = task.receipt ?: return@map task
            val plan = copied.getOrPut(receipt.plan) {
                receipt.plan.copy(destinations = receipt.plan.destinations.map { it.copy(occurrences = it.occurrences.toSet()) })
            }
            val destination = plan.destinations.singleOrNull { it == receipt.destination }
                ?: receipt.destination.copy(occurrences = receipt.destination.occurrences.toSet())
            task.copy(receipt = receipt.copy(plan = plan, destination = destination))
        })
    }
    fun valid(): Boolean {
        val validPlans = java.util.IdentityHashMap<ArtistDestinationPlan.Ready, Boolean>()
        return stamp.valid() && tasks.size <= ArtistBatchPlanner.MAX_CONTEXTS &&
        tasks.map { it.key }.distinct().size == tasks.size && tasks.all { task ->
            val receipt = task.receipt
            task.key.credit.isNotBlank() && if (receipt == null) {
                task.key.libraryId == null && task.reviewReason in setOf(ArtistDestinationBlock.NO_MEMBERSHIP,
                    ArtistDestinationBlock.PARTIAL_ALBUM, ArtistDestinationBlock.PARTIAL_CREDIT)
            } else {
                val destination = receipt.destination
                task.reviewReason == null && receipt.credit == task.key.credit && task.key.libraryId == destination.libraryId &&
                    validPlans.getOrPut(receipt.plan) { receipt.plan.structurallyValid() } &&
                    stamp.matches(receipt.plan.snapshot) && receipt.plan.select(destination) == destination &&
                    (stamp.scope == "all" || (stamp.scope == "one:${destination.libraryId}" && receipt.plan.destinations.size == 1))
            }
        }
    }
}
internal sealed interface ArtistBatchPlanning {
    data class Ready(val plan: ArtistBatchPlan) : ArtistBatchPlanning
    /** A catalogue, not a consent. Every page requires a separate foreground admission. */
    data class Paged(val pages: List<ArtistBatchPlan>, val contexts: Int) : ArtistBatchPlanning
    data object NotReady : ArtistBatchPlanning
    data class Limit(val contexts: Int) : ArtistBatchPlanning
}

/** Local planning: never truncates an admitted universe, never invents an aggregate owner.
 * A caller enumerates the whole visible credit catalogue; incomplete reads block admission.
 * Distinct verified owners are separate tasks, even if they contain copies of the same tracks.
 */
internal object ArtistBatchPlanner {
    const val MAX_CONTEXTS = 512
    const val MAX_CATALOGUE_CONTEXTS = 8192
    fun prepare(stamp: ArtistBatchStamp, credits: List<ArtistBatchCredit>, paged: Boolean = false): ArtistBatchPlanning {
        if (!stamp.valid() || credits.any { it.credit.isBlank() } || credits.map { it.credit }.distinct().size != credits.size)
            return ArtistBatchPlanning.NotReady
        val tasks = mutableListOf<ArtistBatchTask>()
        for (item in credits.sortedBy { it.credit }) when (val plan = item.plan) {
            is ArtistDestinationPlan.Blocked -> {
                if (plan.reason in setOf(ArtistDestinationBlock.LOADING, ArtistDestinationBlock.READ_FAILED, ArtistDestinationBlock.STALE))
                    return ArtistBatchPlanning.NotReady
                tasks += ArtistBatchTask(ArtistBatchKey(item.credit, null), null, plan.reason)
            }
            is ArtistDestinationPlan.Ready -> {
                if (!stamp.matches(plan.snapshot) || !plan.structurallyValid()) return ArtistBatchPlanning.NotReady
                val frozen = plan.copy(destinations = plan.destinations.sortedBy { it.libraryId }.map { it.copy(occurrences = it.occurrences.toSet()) })
                for (destination in frozen.destinations) tasks += ArtistBatchTask(
                    ArtistBatchKey(item.credit, destination.libraryId), ArtistDestinationReceipt(frozen, destination, item.credit))
            }
        }
        if (tasks.size > (if (paged) MAX_CATALOGUE_CONTEXTS else MAX_CONTEXTS)) return ArtistBatchPlanning.Limit(tasks.size)
        if (tasks.map { it.key }.distinct().size != tasks.size) return ArtistBatchPlanning.NotReady
        val pages = tasks.chunked(MAX_CONTEXTS).map { ArtistBatchPlan(stamp, it.toList()).frozen() }
        if (pages.any { !it.valid() }) return ArtistBatchPlanning.NotReady
        return if (pages.size > 1) ArtistBatchPlanning.Paged(pages, tasks.size)
        else ArtistBatchPlanning.Ready(pages.singleOrNull() ?: ArtistBatchPlan(stamp, emptyList()))
    }
}

/** A new explicit foreground consent, unrelated to the legacy NO_IO reservation. */
internal class ArtistBatchConsent private constructor(val plan: ArtistBatchPlan, val mode: ArtistBatchMode, private val expiresAt: Long, private val sessionDeadline: Long) {
    private val used = AtomicBoolean(false)
    fun consume(now: Long) = now >= expiresAt - 60_000L && now < expiresAt && used.compareAndSet(false, true)
    fun sessionCurrent(now: Long) = now >= expiresAt - 60_000L && now < sessionDeadline
    companion object {
        fun explicit(plan: ArtistBatchPlan, mode: ArtistBatchMode, confirmed: Boolean, now: Long): ArtistBatchConsent? =
            if (confirmed && plan.tasks.isNotEmpty() && plan.valid() && now in 0..(Long.MAX_VALUE - 1_800_000L))
                ArtistBatchConsent(plan.frozen(), mode, now + 60_000L, now + 1_800_000L) else null
    }
}

internal enum class ArtistBatchPhase { IDLE, RUNNING, FINISHED, CANCELLED, CONTEXT_CHANGED, FAILED }
internal enum class ArtistBatchRowStatus { QUEUED, ACTIVE, COMPLETE, PARTIAL, REVIEW, FAILED, SKIPPED, NOT_EXECUTED }
internal data class ArtistBatchCoverage(val identity: Boolean, val biography: Boolean, val thumb: Boolean, val hero: Boolean) {
    val complete get() = identity && biography && thumb && hero
}
internal data class ArtistBatchOutcome(val status: ArtistBatchRowStatus, val coverage: ArtistBatchCoverage? = null, val reason: String? = null, val candidates: ArtistBatchCandidateFinding? = null) {
    init {
        require(status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.SKIPPED))
        require(status != ArtistBatchRowStatus.COMPLETE || coverage?.complete == true)
        require(status == ArtistBatchRowStatus.COMPLETE || !reason.isNullOrBlank())
        require(candidates == null || (status == ArtistBatchRowStatus.REVIEW && coverage == null))
    }
}
internal data class ArtistBatchRow(val key: ArtistBatchKey, val status: ArtistBatchRowStatus, val coverage: ArtistBatchCoverage? = null, val reason: String? = null, val candidates: ArtistBatchCandidateFinding? = null)
internal data class ArtistBatchState(val phase: ArtistBatchPhase = ArtistBatchPhase.IDLE, val rows: List<ArtistBatchRow> = emptyList()) {
    val total get() = rows.size
    val processed get() = rows.count { it.status in setOf(ArtistBatchRowStatus.COMPLETE, ArtistBatchRowStatus.PARTIAL, ArtistBatchRowStatus.REVIEW, ArtistBatchRowStatus.FAILED, ArtistBatchRowStatus.SKIPPED) }
}
internal enum class ArtistBatchAdmission { STARTED, BUSY, REJECTED }
internal fun interface ArtistBatchWorker {
    /** The worker must checkpoint before every provider admission and every mutation.
     * Return only persisted coverage, never optimistic results. No detached jobs. */
    suspend fun execute(receipt: ArtistDestinationReceipt, mode: ArtistBatchMode, checkpoint: suspend () -> Unit): ArtistBatchOutcome
}

/** Single session instance owned by the foreground host, sequential backpressure, no WorkManager.
 * The host must cancel its calling coroutine when leaving foreground, and share this instance.
 * A checkpoint is not a cross-database atomic commit; existing persistence guards remain required.
 */
internal class ArtistForegroundBatch(private val clock: () -> Long) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(ArtistBatchState())
    val state: StateFlow<ArtistBatchState> = mutable.asStateFlow()
    private class Revoked : CancellationException("Contexto de lote revocado")

    suspend fun run(
        plan: ArtistBatchPlan,
        consent: ArtistBatchConsent,
        foreground: () -> Boolean,
        currentStamp: suspend () -> ArtistBatchStamp?,
        currentDestination: suspend (ArtistDestinationReceipt) -> Boolean,
        worker: ArtistBatchWorker,
    ): ArtistBatchAdmission {
        if (!mutex.tryLock()) return ArtistBatchAdmission.BUSY
        try {
            currentCoroutineContext().ensureActive()
            if (consent.plan != plan || !plan.valid() || plan.tasks.isEmpty() ||
                !foreground() || currentStamp() != plan.stamp || !consent.consume(clock())) return ArtistBatchAdmission.REJECTED
            val admitted = consent.plan
            val rows = admitted.tasks.map { ArtistBatchRow(it.key, ArtistBatchRowStatus.QUEUED) }.toMutableList()
            fun publish(phase: ArtistBatchPhase) { mutable.value = ArtistBatchState(phase, rows.toList()) }
            suspend fun checkpoint(receipt: ArtistDestinationReceipt? = null) {
                currentCoroutineContext().ensureActive()
                if (!foreground() || !consent.sessionCurrent(clock()) || currentStamp() != admitted.stamp ||
                    (receipt != null && !currentDestination(receipt))) throw Revoked()
                currentCoroutineContext().ensureActive()
            }
            var phase = ArtistBatchPhase.FINISHED
            publish(ArtistBatchPhase.RUNNING)
            try {
                for ((i, task) in admitted.tasks.withIndex()) {
                    checkpoint()
                    val receipt = task.receipt
                    if (receipt == null) {
                        rows[i] = rows[i].copy(status = ArtistBatchRowStatus.REVIEW, reason = task.reviewReason?.name ?: "NO_DESTINATION")
                        publish(ArtistBatchPhase.RUNNING)
                        continue
                    }
                    checkpoint(receipt)
                    rows[i] = rows[i].copy(status = ArtistBatchRowStatus.ACTIVE)
                    publish(ArtistBatchPhase.RUNNING)
                    val outcome = try {
                        worker.execute(receipt, consent.mode) { checkpoint(receipt) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "RECHECK_PERSISTED_STATE") }
                    checkpoint(receipt)
                    rows[i] = rows[i].copy(status = outcome.status, coverage = outcome.coverage, reason = outcome.reason, candidates = outcome.candidates)
                    publish(ArtistBatchPhase.RUNNING)
                }
            } catch (_: Revoked) { phase = ArtistBatchPhase.CONTEXT_CHANGED }
            catch (_: ArtistBatchLeaseRevoked) { phase = ArtistBatchPhase.CONTEXT_CHANGED }
            catch (cancelled: CancellationException) { phase = ArtistBatchPhase.CANCELLED; throw cancelled }
            catch (_: Exception) { phase = ArtistBatchPhase.FAILED }
            finally {
                for (i in rows.indices) if (rows[i].status in setOf(ArtistBatchRowStatus.QUEUED, ArtistBatchRowStatus.ACTIVE)) {
                    val reason = if (rows[i].status == ArtistBatchRowStatus.ACTIVE) "INTERRUPTED_RECHECK_PERSISTENCE" else "NOT_STARTED"
                    rows[i] = rows[i].copy(status = ArtistBatchRowStatus.NOT_EXECUTED, reason = reason)
                }
                publish(phase)
            }
            return ArtistBatchAdmission.STARTED
        } finally { mutex.unlock() }
    }
}
