package org.michimusic.mobile.ui.screens

import java.util.Collections
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Internal Mobile boundary, NOT a Kitty SDK API. The trusted composition root
 * must provide verified model pins and a monotonic access generation (including
 * consent revocation, navigation and scope changes). No persistence or model load.
 */
internal const val ATLAS_KITTY_EVIDENCE_DOMAIN = "atlas-approved-evidence-v1"
internal const val ATLAS_KITTY_BUDGET_MS = 50L

internal data class AtlasKittyModelPin(val domain: String, val version: String, val sha256: String) {
    fun validFor(expectedDomain: String): Boolean = domain == expectedDomain &&
        version.isNotBlank() && version.length <= 128 && atlasRegistryWellFormedUtf16(version) &&
        version.none { it.isISOControl() } &&
        sha256.matches(Regex("[0-9a-f]{64}")) && sha256.any { it != '0' }
}

internal data class AtlasKittyAccess(
    val generation: Long,
    val scopeIdentity: String,
    val genreId: String,
    val evidenceEpoch: AtlasEvidenceEpoch,
    val genrePresent: Boolean = false,
    val optedIn: Boolean = false,
    val relationPin: AtlasKittyModelPin? = null,
    val evidencePin: AtlasKittyModelPin? = null,
) {
    fun permits(domain: String): Boolean = optedIn && genrePresent && generation >= 0 &&
        scopeIdentity.isNotBlank() && atlasCanonicalIdShape(genreId) && !genreIsUnclassified(genreId) &&
        evidenceEpoch.number >= 0 && !evidenceEpoch.updating &&
        when (domain) {
            ATLAS_KITTY_RELATION_DOMAIN -> relationPin?.validFor(domain) == true
            ATLAS_KITTY_EVIDENCE_DOMAIN -> evidencePin?.validFor(domain) == true
            else -> false
        }
}

/** Only approved, unique fact handles, not texts, URLs or library metadata. */
internal data class AtlasKittyEvidenceRequest(
    val genreId: String,
    val revision: String,
    val approvalIds: List<String>,
)
internal data class AtlasKittyEvidenceRanking(
    val model: AtlasKittyModelPin,
    val approvalIds: List<String>,
)
internal fun interface AtlasKittyEvidenceRanker {
    suspend fun rankApprovedEvidence(request: AtlasKittyEvidenceRequest): AtlasKittyEvidenceRanking?
}

internal fun atlasKittyEvidenceRequest(evidence: AtlasKnowledgeEvidence): AtlasKittyEvidenceRequest? {
    if (!atlasApprovedRecordIsValid(evidence)) return null
    val ids = evidence.reviews.map { it.approvalId }
    if (ids.size != ids.distinct().size || ids.size !in 1..7) return null
    return AtlasKittyEvidenceRequest(evidence.genreId, evidence.revision, Collections.unmodifiableList(ids))
}

/** An ordered suggestion of handles only. The caller must resolve them against
 * the original evidence and preserve every factual statement/source. Never write
 * to the evidence store, change the composed card or approve a new assertion.
 */
internal fun atlasKittyEvidenceOrder(
    request: AtlasKittyEvidenceRequest,
    ranking: AtlasKittyEvidenceRanking,
    approvedPin: AtlasKittyModelPin,
): List<String>? {
    if (!approvedPin.validFor(ATLAS_KITTY_EVIDENCE_DOMAIN) || ranking.model != approvedPin ||
        !atlasCanonicalIdShape(request.genreId) || genreIsUnclassified(request.genreId) ||
        request.revision.isBlank() || request.revision.length > 128 ||
        !atlasRegistryWellFormedUtf16(request.revision) ||
        request.revision.any { it.isISOControl() && it != '\n' && it != '\t' } ||
        request.approvalIds.size !in 1..7 || ranking.approvalIds.size !in 1..7) return null
    val approved = request.approvalIds.toList()
    val ids = ranking.approvalIds.toList()
    if (approved.size !in 1..7 || approved.distinct().size != approved.size ||
        approved.any { !it.matches(Regex("[A-Za-z0-9._:-]{1,96}")) } ||
        ids.isEmpty() || ids.size > approved.size || ids.distinct().size != ids.size ||
        ids.any { it !in approved }) return null
    return Collections.unmodifiableList(ids + approved.filterNot { it in ids })
}

/** Snapshot the authority before invoking a future ranker. Preserve the exact
 * seed edges, not equal caller-owned mutable objects. */
internal fun atlasKittyAdmittedSeedRelations(genreId: String,
    editorial: List<AtlasVerifiedRelation>): List<AtlasVerifiedRelation>? {
    val approved = atlasAcceptedRelations(genreId,
        MichiAtlasEditorialCatalog.find(genreId)?.relations.orEmpty())
    val supplied = atlasAcceptedRelations(genreId, editorial)
    if (supplied.isEmpty()) return null
    return Collections.unmodifiableList(supplied.map { edge ->
        approved.singleOrNull { it == edge } ?: return null
    })
}

internal data class AtlasKittySuggestion<T>(
    val access: AtlasKittyAccess,
    val value: T,
    val evidenceAuthority: AtlasKnowledgeEvidenceProvider? = null,
)

/** Construct exactly one gateway in the Mobile composition root if the final
 * runtime is approved. Invoke only from a new explicit user action. No queue,
 * automatic retry, network, jobs surviving the caller, or default active adapter.
 * A blocking/non-cooperative adapter may exceed the deadline; the mutex remains
 * held until it actually returns. Integration must certify cooperative behavior.
 */
internal class MichiAtlasKittyGateway(
    private val access: StateFlow<AtlasKittyAccess>,
    private val relationRanker: AtlasKittyRelationRanker = DisabledAtlasKittyRelationRanker,
    private val evidenceRanker: AtlasKittyEvidenceRanker? = null,
) {
    private val singleFlight = Mutex()

    fun isCurrent(suggestion: AtlasKittySuggestion<*>): Boolean = access.value == suggestion.access

    fun isCurrentEvidence(suggestion: AtlasKittySuggestion<*>, provider: AtlasKnowledgeEvidenceProvider): Boolean =
        isCurrent(suggestion) && suggestion.evidenceAuthority === provider &&
            provider.changes.value == suggestion.access.evidenceEpoch

    private suspend fun <T : Any> guarded(
        expected: AtlasKittyAccess,
        domain: String,
        evidenceChanges: StateFlow<AtlasEvidenceEpoch>? = null,
        block: suspend () -> T?,
    ): AtlasKittySuggestion<T>? = withContext(Dispatchers.Default) {
        fun current() = access.value == expected && expected.permits(domain) &&
            (evidenceChanges == null || evidenceChanges.value == expected.evidenceEpoch)
        if (!current() || !singleFlight.tryLock()) return@withContext null
        try {
            coroutineScope {
                val work = async(start = CoroutineStart.LAZY) {
                    try {
                        withTimeoutOrNull(ATLAS_KITTY_BUDGET_MS) {
                            if (current()) block() else null
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                }
                val revoke = launch(start = CoroutineStart.UNDISPATCHED) {
                    access.first { it != expected }
                    work.cancel()
                }
                val changed = evidenceChanges?.let { epochs ->
                    launch(start = CoroutineStart.UNDISPATCHED) {
                        epochs.first { it != expected.evidenceEpoch }
                        work.cancel()
                    }
                }
                try {
                    val result = work.await()
                    currentCoroutineContext().ensureActive()
                    if (result != null && current()) AtlasKittySuggestion(expected, result) else null
                } catch (_: CancellationException) {
                    // Revocation cancels the child only. Caller cancellation must propagate.
                    currentCoroutineContext().ensureActive()
                    null
                } finally {
                    revoke.cancel()
                    changed?.cancel()
                    work.cancel()
                }
            }
        } finally {
            singleFlight.unlock()
        }
    }

    /** Null => the caller keeps the current canonical editorial order. */
    suspend fun rankRelationsOnUserAction(
        expected: AtlasKittyAccess,
        editorial: List<AtlasVerifiedRelation>,
    ): AtlasKittySuggestion<List<AtlasVerifiedRelation>>? =
        guarded(expected, ATLAS_KITTY_RELATION_DOMAIN) {
            // K20 has one relation authority: the existing reviewed seed catalogue.
            // Future expandable relations need their own approved store contract.
            val candidates = atlasKittyAdmittedSeedRelations(expected.genreId, editorial)
                ?: return@guarded null
            val request = atlasKittyRequestForDocumentedRelations(expected.genreId, candidates)
                ?: return@guarded null
            val response = relationRanker.rankDocumentedRelations(request) as? AtlasKittyResponse.Ranked
                ?: return@guarded null
            val pin = expected.relationPin ?: return@guarded null
            if (response.domain != pin.domain || response.modelVersion != pin.version ||
                response.modelSha256 != pin.sha256) return@guarded null
            atlasKittyAcceptedOrder(request, response, candidates)
        }

    /** The trusted provider, not the model, resolves evidence for the current genre.
     * Seed pages without explicit review handles retain editorial order. No automatic
     * corpus writes. Caller rechecks isCurrent AND provider epoch at publication.
     */
    suspend fun rankEvidenceOnUserAction(
        expected: AtlasKittyAccess,
        provider: AtlasKnowledgeEvidenceProvider,
    ): AtlasKittySuggestion<List<String>>? =
        guarded(expected, ATLAS_KITTY_EVIDENCE_DOMAIN, provider.changes) {
            val ranker = evidenceRanker ?: return@guarded null
            val evidence = provider.findApprovedEvidence(expected.genreId) ?: return@guarded null
            currentCoroutineContext().ensureActive()
            if (access.value != expected || provider.changes.value != expected.evidenceEpoch ||
                evidence.genreId != expected.genreId) return@guarded null
            val request = atlasKittyEvidenceRequest(evidence) ?: return@guarded null
            val ranking = ranker.rankApprovedEvidence(request) ?: return@guarded null
            val pin = expected.evidencePin ?: return@guarded null
            atlasKittyEvidenceOrder(request, ranking, pin)
        }?.copy(evidenceAuthority = provider)
}
