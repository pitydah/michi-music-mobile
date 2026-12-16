package org.michimusic.mobile.artist

import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord

enum class ArtistContextAssociationMode { REPLACE, RESOLVE_VIEW }
data class ArtistContextAssociationRequest(
    val libraryId: String, val credit: String, val visibleAlbums: List<String>,
    val selectedAlbums: List<String>, val sourceId: String?, val targetId: String,
    val targetMbid: String, val mode: ArtistContextAssociationMode,
)
data class ArtistContextAssociationRows(val association: DurableArtistAssociationRecord, val identity: ArtistEnrichmentRecord)
data class ArtistContextExactDecision(val row: ArtistAssociationResolutionRecord, val albums: List<String>)
data class ArtistContextAssociationSnapshot(
    val identities: Map<String, ArtistContextAssociationRows>,
    val bindings: List<ArtistAlbumCreditBindingRecord>,
    val decisions: List<ArtistContextExactDecision>,
)
data class ArtistContextAssociationResult(val snapshot: ArtistContextAssociationSnapshot, val saved: PersistedArtistProfile)
interface ArtistContextAssociationCommitStore {
    suspend fun readContextAssociation(request: ArtistContextAssociationRequest): ArtistContextAssociationSnapshot?
    suspend fun commitContextAssociation(request: ArtistContextAssociationRequest, root: String, epoch: Long,
        expected: ArtistContextAssociationSnapshot): ArtistContextAssociationResult
}
internal object ArtistContextAssociationRelease { const val certified = false }
internal const val ARTIST_CONTEXT_DECISION_LIMIT = 512
private fun validAlbums(ids: List<String>) = ids.size in 1..512 && ids.none { it.isBlank() || '\u0000' in it } && ids.distinct().size == ids.size
internal fun artistContextAssociationFingerprint(ids: List<String>): String =
    MessageDigest.getInstance("SHA-256").digest(ids.sorted().joinToString("\u0000").toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
internal fun artistContextAssociationRequestValid(r: ArtistContextAssociationRequest): Boolean =
    r.libraryId.isNotBlank() && r.libraryId.trim() != "SCOPE_ALL" && r.credit.isNotBlank() && r.targetId.isNotBlank() &&
        canonicalArtistMbid(r.targetMbid) == r.targetMbid && validAlbums(r.visibleAlbums) && validAlbums(r.selectedAlbums) &&
        r.visibleAlbums.containsAll(r.selectedAlbums) && when (r.mode) {
            ArtistContextAssociationMode.REPLACE -> !r.sourceId.isNullOrBlank() && r.sourceId != r.targetId
            ArtistContextAssociationMode.RESOLVE_VIEW -> r.sourceId == null && r.selectedAlbums.toSet() == r.visibleAlbums.toSet()
        }
internal fun artistContextAssociationSnapshotValid(r: ArtistContextAssociationRequest, s: ArtistContextAssociationSnapshot): Boolean {
    if (!artistContextAssociationRequestValid(r)) return false
    val key = r.credit.trim().lowercase(Locale.ROOT)
    val ids = s.bindings.map { it.associationId }.toSet() + listOfNotNull(r.sourceId, r.targetId)
    if (ids.size !in 1..32 || ids != s.identities.keys || s.bindings.size != r.visibleAlbums.size ||
        s.bindings.map { it.albumKey }.toSet() != r.visibleAlbums.toSet()) return false
    if (!s.bindings.all { it.libraryId == r.libraryId && it.creditKey == key && it.confirmedAtMs >= 0 }) return false
    if (!s.identities.all { (id, pair) ->
        val a = pair.association; val i = pair.identity
        id.isNotBlank() && a.libraryId == r.libraryId && a.creditKey == key && a.associationId == id &&
            // Legacy aliases between durable and identity ids are excluded from this candidate.
            a.identityAssociationId == id && i.albumGroupKey == id && i.libraryId == r.libraryId && i.creditKey == key &&
            canonicalArtistMbid(i.confirmedMbid) == i.confirmedMbid && i.savedAtMs >= 0 && a.createdAtMs >= 0 && a.updatedAtMs >= a.createdAtMs
    } || s.identities[r.targetId]?.identity?.confirmedMbid != r.targetMbid) return false
    return s.decisions.size <= ARTIST_CONTEXT_DECISION_LIMIT && s.decisions.map { it.row.membershipFingerprint }.distinct().size == s.decisions.size &&
        s.decisions.all { d ->
            val row = d.row
            row.libraryId == r.libraryId && row.creditKey == key && row.contextAlbumKeysJson != null &&
                row.chosenAlbumGroupKey.isNotBlank() && canonicalArtistMbid(row.chosenMbid) == row.chosenMbid && row.confirmedAtMs >= 0 &&
                validAlbums(d.albums) && row.membershipFingerprint == artistContextAssociationFingerprint(d.albums)
        }
}
internal fun artistContextAssociationBeforeAllowed(r: ArtistContextAssociationRequest, s: ArtistContextAssociationSnapshot): Boolean {
    if (!artistContextAssociationSnapshotValid(r, s)) return false
    val visible = s.bindings.map { it.associationId }.toSet()
    return when (r.mode) {
        ArtistContextAssociationMode.REPLACE -> r.sourceId in visible &&
            s.identities[r.sourceId]?.identity?.confirmedMbid != r.targetMbid &&
            s.bindings.filter { it.albumKey in r.selectedAlbums }.all { it.associationId == r.sourceId }
        ArtistContextAssociationMode.RESOLVE_VIEW -> visible.size > 1 && r.targetId in visible &&
            visible.map { s.identities.getValue(it).identity.confirmedMbid }.distinct().size > 1 &&
            s.decisions.filter { it.row.membershipFingerprint == artistContextAssociationFingerprint(r.visibleAlbums) }.all {
                it.row.chosenAlbumGroupKey in visible && s.identities[it.row.chosenAlbumGroupKey]?.identity?.confirmedMbid == it.row.chosenMbid
            }
    }
}
internal fun artistContextAssociationAfterAllowed(r: ArtistContextAssociationRequest, before: ArtistContextAssociationSnapshot, after: ArtistContextAssociationSnapshot): Boolean {
    if (!artistContextAssociationBeforeAllowed(r, before) || !artistContextAssociationSnapshotValid(r, after) || before.identities != after.identities) return false
    return when (r.mode) {
        ArtistContextAssociationMode.REPLACE -> {
            val prior = before.bindings.associateBy { it.albumKey }; val actual = after.bindings.associateBy { it.albumKey }
            val selected = r.selectedAlbums.toSet()
            actual.filterKeys { it !in selected } == prior.filterKeys { it !in selected } && selected.all { a ->
                val row = actual.getValue(a)
                row.associationId == r.targetId && row.evidenceType == ArtistMembershipEvidenceType.USER_EXPLICIT_REPLACEMENT.name &&
                    row.confirmedAtMs > prior.getValue(a).confirmedAtMs
            } && after.decisions == before.decisions.filterNot { d -> d.albums.any { it in selected } }
        }
        ArtistContextAssociationMode.RESOLVE_VIEW -> {
            val fingerprint = artistContextAssociationFingerprint(r.visibleAlbums)
            val prior = before.decisions.singleOrNull { it.row.membershipFingerprint == fingerprint }
            val actual = after.decisions.singleOrNull { it.row.membershipFingerprint == fingerprint } ?: return false
            before.bindings == after.bindings && before.decisions.filterNot { it.row.membershipFingerprint == fingerprint } ==
                after.decisions.filterNot { it.row.membershipFingerprint == fingerprint } && actual.albums.toSet() == r.visibleAlbums.toSet() &&
                actual.row.chosenAlbumGroupKey == r.targetId && actual.row.chosenMbid == r.targetMbid && actual.row.evidence == "USER_EXPLICIT_CHOICE" &&
                (prior == null || actual.row.confirmedAtMs > prior.row.confirmedAtMs)
        }
    }
}
internal fun ArtistContextAssociationRequest.purpose() = when (mode) {
    ArtistContextAssociationMode.REPLACE -> ArtistBatchCommitPurpose.CONTEXT_REPLACE
    ArtistContextAssociationMode.RESOLVE_VIEW -> ArtistBatchCommitPurpose.CONTEXT_RESOLUTION
}
internal class ArtistContextAssociationMutator(
    private val receipt: ArtistDestinationReceipt, private val store: ArtistContextAssociationCommitStore,
    private val factory: ArtistBatchLeaseFactory, private val current: () -> Boolean,
    private val validate: suspend () -> Unit, private val certified: Boolean = ArtistContextAssociationRelease.certified,
) {
    private suspend fun checkpoint() { validate(); currentCoroutineContext().ensureActive(); check(current()) }
    /** A historical exact-view choice can be loaded as a complete profile, even
     * though it does not own all visible bindings. Never promote that view on reload. */
    suspend fun reviewLoaded(libraryId: String, credit: String, albums: List<String>, loaded: PersistedArtistProfile): PersistedArtistProfile {
        if (loaded.needsConfirmation || loaded.unboundAlbumIds.isNotEmpty()) return loaded
        check(certified && receipt.permits(libraryId, credit, albums))
        val target = requireNotNull(loaded.associationGroupKey)
        val r = ArtistContextAssociationRequest(libraryId, credit, albums.toList(), albums.toList(), null,
            target, loaded.profile.mbid, ArtistContextAssociationMode.RESOLVE_VIEW)
        checkpoint()
        val snapshot = store.readContextAssociation(r) ?: error("La vista guardada no tiene evidencia verificable.")
        checkpoint()
        check(artistContextAssociationSnapshotValid(r, snapshot) && snapshot.bindings.any { it.associationId == target })
        if (snapshot.bindings.any { it.associationId != target }) {
            val exact = snapshot.decisions.singleOrNull { it.row.membershipFingerprint == artistContextAssociationFingerprint(albums) }
            check(exact?.row?.chosenAlbumGroupKey == target && exact.row.chosenMbid == loaded.profile.mbid) {
                "La decisión de la vista cambió durante la lectura."
            }
            return loaded.copy(needsConfirmation = true)
        }
        return loaded
    }

    suspend fun prepare(libraryId: String, credit: String, selected: List<String>, source: String?, target: String,
        mbid: String, mode: ArtistContextAssociationMode): ArtistContextAssociationTicket {
        check(certified && current()) { "Gestión de asociaciones no certificada o revocada." }
        val r = ArtistContextAssociationRequest(libraryId, credit, receipt.destination.albumIds.toList(), selected.toList(), source, target, mbid, mode)
        check(receipt.permits(libraryId, credit, r.selectedAlbums, allowSubset = mode == ArtistContextAssociationMode.REPLACE) && artistContextAssociationRequestValid(r))
        checkpoint()
        val before = store.readContextAssociation(r) ?: error("Asociación no verificable.")
        check(artistContextAssociationBeforeAllowed(r, before)) { "La asociación cambió. Vuelve a revisar." }
        checkpoint()
        val lease = factory.capture(receipt) ?: error("Catálogo no verificable.")
        checkpoint()
        val root = receipt.plan.snapshot.rootSourceId; val epoch = receipt.plan.snapshot.rootEpoch
        return ArtistContextAssociationTicket {
            checkpoint()
            val committed = lease.restricted(r.purpose(), current).commit {
                requireArtistBatchCommitTarget(r.purpose(), r.libraryId, r.credit, r.visibleAlbums, root, epoch)
                store.commitContextAssociation(r, root, epoch, before)
            }
            checkpoint()
            val actual = store.readContextAssociation(r)
            checkpoint()
            val mixed = committed.snapshot.bindings.any { it.associationId != r.targetId }
            check(actual == committed.snapshot && artistContextAssociationAfterAllowed(r, before, committed.snapshot) &&
                committed.saved.profile.mbid == r.targetMbid && committed.saved.associationGroupKey == r.targetId &&
                committed.saved.unboundAlbumIds.isEmpty() && committed.saved.needsConfirmation == mixed) {
                "No se pudo verificar el resultado. Revisa las asociaciones antes de continuar."
            }
            committed.saved
        }
    }
}
internal class ArtistContextAssociationTicket(private val write: suspend () -> PersistedArtistProfile) {
    private val used = AtomicBoolean(false)
    suspend fun commit(): PersistedArtistProfile {
        check(used.compareAndSet(false, true)) { "Autorización consumida. Vuelve a revisar." }
        currentCoroutineContext().ensureActive()
        return write()
    }
}
