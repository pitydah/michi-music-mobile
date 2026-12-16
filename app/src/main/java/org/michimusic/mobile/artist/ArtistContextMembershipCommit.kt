package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord

/** Separate from profile/identity authority. Only explicit pending-album binding and
 * explicit reconfirmation are admitted. Replacement and mixed views need another contract. */
enum class ArtistContextMembershipMode { BIND_PENDING, RECONFIRM_ONE }

data class ArtistContextMembershipRequest(
    val libraryId: String, val credit: String, val visibleAlbums: List<String>,
    val selectedAlbums: List<String>, val associationId: String, val mbid: String,
    val mode: ArtistContextMembershipMode,
)

data class ArtistContextMembershipSnapshot(
    val identity: ArtistEnrichmentRecord,
    val association: DurableArtistAssociationRecord,
    val bindings: List<ArtistAlbumCreditBindingRecord>,
    val resolutions: List<ArtistAssociationResolutionRecord>,
)

data class ArtistContextMembershipResult(
    val snapshot: ArtistContextMembershipSnapshot,
    val saved: PersistedArtistProfile,
)

interface ArtistContextMembershipCommitStore {
    suspend fun readContextMembership(request: ArtistContextMembershipRequest): ArtistContextMembershipSnapshot?
    suspend fun commitContextMembership(request: ArtistContextMembershipRequest, root: String, epoch: Long,
        expected: ArtistContextMembershipSnapshot): ArtistContextMembershipResult
}

internal object ArtistContextMembershipRelease { const val certified = false }

internal fun artistContextMembershipRequestValid(r: ArtistContextMembershipRequest): Boolean =
    r.libraryId.isNotBlank() && r.libraryId != "SCOPE_ALL" && r.credit.isNotBlank() &&
        r.associationId.isNotBlank() && canonicalArtistMbid(r.mbid) == r.mbid &&
        r.visibleAlbums.size in 1..512 && r.visibleAlbums.none(String::isBlank) &&
        r.visibleAlbums.distinct().size == r.visibleAlbums.size &&
        r.selectedAlbums.isNotEmpty() && r.selectedAlbums.distinct().size == r.selectedAlbums.size &&
        r.visibleAlbums.containsAll(r.selectedAlbums) &&
        (r.mode != ArtistContextMembershipMode.RECONFIRM_ONE || r.selectedAlbums.size == 1)

/** Deliberately excludes mixed-association and exact-decision views. A pending album
 * cannot be silently reconfirmed if another operation bound it before this gesture. */
internal fun artistContextMembershipSnapshotValid(r: ArtistContextMembershipRequest, s: ArtistContextMembershipSnapshot): Boolean {
    if (!artistContextMembershipRequestValid(r)) return false
    val key = r.credit.trim().lowercase(Locale.ROOT)
    return s.identity.libraryId == r.libraryId && s.identity.creditKey == key && s.identity.confirmedMbid == r.mbid &&
        s.association.libraryId == r.libraryId && s.association.creditKey == key &&
        s.association.associationId == r.associationId && s.identity.albumGroupKey.isNotBlank() &&
        s.association.identityAssociationId == s.identity.albumGroupKey &&
        s.resolutions.isEmpty() && s.bindings.map { it.albumKey }.distinct().size == s.bindings.size &&
        s.bindings.all { it.libraryId == r.libraryId && it.creditKey == key && it.albumKey in r.visibleAlbums &&
            it.associationId == r.associationId && it.confirmedAtMs >= 0 }
}

internal fun artistContextMembershipBeforeAllowed(r: ArtistContextMembershipRequest, s: ArtistContextMembershipSnapshot): Boolean {
    if (!artistContextMembershipSnapshotValid(r, s)) return false
    val bound = s.bindings.map { it.albumKey }.toSet()
    return when (r.mode) {
        ArtistContextMembershipMode.BIND_PENDING -> bound.isNotEmpty() && r.selectedAlbums.none { it in bound }
        ArtistContextMembershipMode.RECONFIRM_ONE -> r.selectedAlbums.single() in bound
    }
}

/** Require exact selected rows, preserved siblings, stable identity and exact decisions.
 * Do not turn a successful transaction into a successful readback by MBID alone. */
internal fun artistContextMembershipAfterAllowed(r: ArtistContextMembershipRequest, before: ArtistContextMembershipSnapshot,
    after: ArtistContextMembershipSnapshot): Boolean {
    if (!artistContextMembershipBeforeAllowed(r, before) || !artistContextMembershipSnapshotValid(r, after) ||
        before.identity != after.identity || before.association != after.association || before.resolutions != after.resolutions) return false
    val prior = before.bindings.associateBy { it.albumKey }
    val actual = after.bindings.associateBy { it.albumKey }
    val selected = r.selectedAlbums.toSet()
    if (actual.keys != prior.keys + selected || actual.filterKeys { it !in selected } != prior.filterKeys { it !in selected }) return false
    return selected.all { album ->
        val row = actual[album] ?: return@all false
        row.evidenceType == ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING.name && row.confirmedAtMs >= 0 &&
            (prior[album]?.let { row.confirmedAtMs > it.confirmedAtMs } ?: true)
    }
}

internal class ArtistContextMembershipMutator(
    private val receipt: ArtistDestinationReceipt,
    private val store: ArtistContextMembershipCommitStore,
    private val factory: ArtistBatchLeaseFactory,
    private val current: () -> Boolean,
    private val validate: suspend () -> Unit,
    private val certified: Boolean = ArtistContextMembershipRelease.certified,
) {
    private suspend fun checkpoint() { validate(); currentCoroutineContext().ensureActive(); check(current()) }

    /** The caller is the explicit binding gesture. No passive read can prepare a ticket. */
    suspend fun prepare(libraryId: String, credit: String, selected: List<String>, associationId: String,
        mbid: String, mode: ArtistContextMembershipMode): ArtistContextMembershipTicket {
        check(certified && current()) { "Vinculación contextual no certificada o revocada." }
        val r = ArtistContextMembershipRequest(libraryId, credit, receipt.destination.albumIds.toList(), selected.toList(), associationId, mbid, mode)
        check(receipt.permits(libraryId, credit, r.selectedAlbums, allowSubset = true) && artistContextMembershipRequestValid(r))
        checkpoint()
        val before = store.readContextMembership(r) ?: error("No hay una asociación verificable.")
        check(artistContextMembershipBeforeAllowed(r, before)) { "La vinculación cambió. Vuelve a verificar el álbum." }
        checkpoint()
        val lease = factory.capture(receipt) ?: error("No se pudo verificar el catálogo.")
        checkpoint()
        val root = receipt.plan.snapshot.rootSourceId
        val epoch = receipt.plan.snapshot.rootEpoch
        return ArtistContextMembershipTicket {
            checkpoint()
            val committed = lease.restricted(ArtistBatchCommitPurpose.CONTEXT_MEMBERSHIP, current).commit {
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_MEMBERSHIP, r.libraryId, r.credit, r.visibleAlbums, root, epoch)
                store.commitContextMembership(r, root, epoch, before)
            }
            // Commit may already be durable. Never retry automatically or report rollback here.
            checkpoint()
            val actual = store.readContextMembership(r)
            checkpoint()
            val remaining = r.visibleAlbums.filterNot { album -> committed.snapshot.bindings.any { it.albumKey == album } }.sorted()
            check(actual == committed.snapshot && artistContextMembershipAfterAllowed(r, before, committed.snapshot) &&
                committed.saved.profile.mbid == r.mbid && committed.saved.associationGroupKey == before.identity.albumGroupKey &&
                committed.saved.unboundAlbumIds.sorted() == remaining && committed.saved.needsConfirmation == remaining.isNotEmpty()) {
                "No se pudo verificar la vinculación guardada. Comprueba el estado antes de continuar."
            }
            committed.saved
        }
    }
}

internal class ArtistContextMembershipTicket(private val write: suspend () -> PersistedArtistProfile) {
    private val used = AtomicBoolean(false)
    suspend fun commit(): PersistedArtistProfile {
        check(used.compareAndSet(false, true)) { "La vinculación ya fue utilizada. Vuelve a verificar." }
        currentCoroutineContext().ensureActive()
        return write()
    }
}
