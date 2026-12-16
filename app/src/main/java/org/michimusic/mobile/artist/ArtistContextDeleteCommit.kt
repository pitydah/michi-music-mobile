package org.michimusic.mobile.artist

import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.data.artist.*

/** An explicit destructive gesture; the whole target must be owned by one association. */
data class ArtistContextDeleteRequest(val libraryId: String, val credit: String, val albums: List<String>,
    val associationId: String, val mbid: String)

data class ArtistContextDeleteSnapshot(
    val identity: ArtistEnrichmentRecord?,
    val associations: List<DurableArtistAssociationRecord>,
    val visibleBindings: List<ArtistAlbumCreditBindingRecord>,
    val ownedBindings: List<ArtistAlbumCreditBindingRecord>,
    val decisions: List<ArtistContextExactDecision>,
    val selections: List<ArtistArtworkSelectionRecord>,
    val links: List<ArtistArtworkLinkRecord>,
    val assets: List<ArtistArtworkAssetRecord>,
)

data class ArtistContextDeleteResult(val snapshot: ArtistContextDeleteSnapshot,
    val cleanupId: String, val journal: List<ArtistArtworkCleanupRecord>)

interface ArtistContextDeleteCommitStore {
    suspend fun readContextDeletion(request: ArtistContextDeleteRequest): ArtistContextDeleteSnapshot?
    suspend fun commitContextDeletion(request: ArtistContextDeleteRequest, root: String, epoch: Long,
        expected: ArtistContextDeleteSnapshot): ArtistContextDeleteResult
    suspend fun readContextDeletionResult(request: ArtistContextDeleteRequest, cleanupId: String): ArtistContextDeleteResult?
    /** Existing durable cleanup scheduler only, after release of the catalogue lease. */
    suspend fun requestContextDeletionCleanup()
}
internal object ArtistContextDeleteRelease { const val certified = false }
internal const val ARTIST_CONTEXT_DELETE_ASSOCIATION_LIMIT = 32
private val slots = setOf("ARTIST_THUMB", "ARTIST_HERO")
private val hashPattern = Regex("^[0-9a-f]{64}$")
private val cleanupStates = setOf("PENDING", "REVIEW_REQUIRED", "RETAINED_CHANGED", "RETAINED_SHARED", "REMOVED_OR_ABSENT")
private fun validAlbums(ids: List<String>) = ids.size in 1..512 && ids.none { it.isBlank() || '\u0000' in it } && ids.distinct().size == ids.size
internal fun artistContextDeleteRequestValid(r: ArtistContextDeleteRequest): Boolean =
    r.libraryId.isNotBlank() && r.libraryId.trim() != "SCOPE_ALL" && r.credit.isNotBlank() && r.associationId.isNotBlank() &&
        canonicalArtistMbid(r.mbid) == r.mbid && validAlbums(r.albums)

internal fun artistContextDeleteBeforeAllowed(r: ArtistContextDeleteRequest, s: ArtistContextDeleteSnapshot): Boolean {
    if (!artistContextDeleteRequestValid(r)) return false
    val key = r.credit.trim().lowercase(Locale.ROOT)
    val identity = s.identity ?: return false
    if (identity.libraryId != r.libraryId || identity.creditKey != key || identity.albumGroupKey != r.associationId ||
        identity.confirmedMbid != r.mbid || identity.savedAtMs < 0) return false
    // Alias siblings may share the target identity row; preserve that row if any remain.
    if (s.associations.size !in 1..ARTIST_CONTEXT_DELETE_ASSOCIATION_LIMIT ||
        s.associations.map { it.associationId }.distinct().size != s.associations.size ||
        s.associations.any { it.libraryId != r.libraryId || it.creditKey != key || it.associationId.isBlank() ||
            it.identityAssociationId.isBlank() || it.createdAtMs < 0 || it.updatedAtMs < it.createdAtMs }) return false
    val target = s.associations.singleOrNull { it.associationId == r.associationId } ?: return false
    if (target.identityAssociationId != identity.albumGroupKey) return false
    if (s.visibleBindings != s.ownedBindings || s.ownedBindings.size != r.albums.size ||
        s.ownedBindings.map { it.albumKey }.toSet() != r.albums.toSet() ||
        s.ownedBindings.any { it.libraryId != r.libraryId || it.creditKey != key || it.associationId != r.associationId || it.confirmedAtMs < 0 }) return false
    if (s.decisions.size > ARTIST_CONTEXT_DECISION_LIMIT || s.decisions.map { it.row.membershipFingerprint }.distinct().size != s.decisions.size ||
        s.decisions.any { d -> val row = d.row
            row.libraryId != r.libraryId || row.creditKey != key || row.contextAlbumKeysJson == null ||
                row.chosenAlbumGroupKey.isBlank() || canonicalArtistMbid(row.chosenMbid) != row.chosenMbid ||
                row.confirmedAtMs < 0 || !validAlbums(d.albums) || row.membershipFingerprint != artistContextAssociationFingerprint(d.albums) }) return false
    if (s.selections.size > slots.size || s.links.size > slots.size ||
        s.selections.map { it.slot }.distinct().size != s.selections.size || s.links.map { it.slot }.distinct().size != s.links.size) return false
    if (s.selections.any { it.libraryId != r.libraryId || it.creditKey != key || it.albumGroupKey != r.associationId ||
            it.confirmedMbid != r.mbid || it.slot !in slots || it.revision < 0 || it.updatedAtMs < 0 } ||
        s.links.any { it.libraryId != r.libraryId || it.creditKey != key || it.albumGroupKey != r.associationId ||
            it.confirmedMbid != r.mbid || it.slot !in slots || it.linkedAtMs < 0 }) return false
    // A selected asset must have its exact provenance link. A link without a selection
    // is still included in the journal and never disappears by being omitted from consent.
    if (s.selections.any { selection -> s.links.none { it.slot == selection.slot && it.assetId == selection.assetId } }) return false
    val ids = (s.selections.map { it.assetId } + s.links.map { it.assetId }).toSet()
    return s.assets.size == ids.size && s.assets.map { it.assetId }.toSet() == ids && s.assets.all {
        hashPattern.matches(it.sha256) && it.assetId == "sha256:${it.sha256}" &&
            it.localRelativePath in listOf("artist-artwork/${it.sha256}.jpg", "artist-artwork/${it.sha256}.png", "artist-artwork/${it.sha256}.webp")
    }
}
internal fun artistContextDeleteAffected(r: ArtistContextDeleteRequest, d: ArtistContextExactDecision): Boolean =
    d.row.chosenAlbumGroupKey == r.associationId || d.albums.any { it in r.albums }

internal fun artistContextDeleteAfterAllowed(r: ArtistContextDeleteRequest, before: ArtistContextDeleteSnapshot,
    result: ArtistContextDeleteResult, requirePending: Boolean): Boolean {
    if (!artistContextDeleteBeforeAllowed(r, before) || result.cleanupId.isBlank() || result.cleanupId.length > 128) return false
    val remaining = before.associations.filterNot { it.associationId == r.associationId }
    val sharedIdentity = remaining.any { it.identityAssociationId == before.identity?.albumGroupKey }
    val expected = before.copy(identity = if (sharedIdentity) before.identity else null, associations = remaining,
        visibleBindings = emptyList(), ownedBindings = emptyList(), decisions = before.decisions.filterNot { artistContextDeleteAffected(r, it) },
        selections = emptyList(), links = emptyList(), assets = emptyList())
    if (result.snapshot != expected || result.journal.size != before.assets.size ||
        result.journal.map { it.assetId }.distinct().size != result.journal.size) return false
    val byId = before.assets.associateBy { it.assetId }
    return result.journal.all { row ->
        val asset = byId[row.assetId] ?: return@all false
        row.cleanupId == result.cleanupId && row.libraryId == r.libraryId && row.creditKey == r.credit.trim().lowercase(Locale.ROOT) &&
            row.associationId == r.associationId && row.sha256 == asset.sha256 && row.localRelativePath == asset.localRelativePath &&
            row.createdAtMs >= 0 && row.state in cleanupStates && (!requirePending || row.state == "PENDING")
    }
}

/** Separate prepare (before showing confirmation) from commit (only explicit confirmation).
 * All operations are local. Never replay a destructive ticket after a possibly durable commit. */
internal class ArtistContextDeleteMutator(private val receipt: ArtistDestinationReceipt,
    private val store: ArtistContextDeleteCommitStore, private val factory: ArtistBatchLeaseFactory,
    private val current: () -> Boolean, private val validate: suspend () -> Unit,
    private val certified: Boolean = ArtistContextDeleteRelease.certified,
    private val nowNanos: () -> Long = System::nanoTime) {
    private suspend fun checkpoint() { validate(); currentCoroutineContext().ensureActive(); check(current()) }
    suspend fun prepare(libraryId: String, credit: String, albums: List<String>, associationId: String?, mbid: String): ArtistContextDeleteTicket {
        check(certified && current()) { "El borrado contextual no está certificado o fue revocado." }
        val r = ArtistContextDeleteRequest(libraryId, credit, albums.sorted(), requireNotNull(associationId), mbid)
        check(receipt.permits(libraryId, credit, albums) && artistContextDeleteRequestValid(r))
        checkpoint()
        val before = store.readContextDeletion(r) ?: error("No hay una asociación verificable para eliminar.")
        check(artistContextDeleteBeforeAllowed(r, before)) { "El alcance del borrado cambió. Vuelve a revisar." }
        checkpoint()
        val lease = factory.capture(receipt) ?: error("No se pudo verificar el catálogo.")
        checkpoint()
        val root = receipt.plan.snapshot.rootSourceId; val epoch = receipt.plan.snapshot.rootEpoch
        val issued = nowNanos()
        return ArtistContextDeleteTicket {
            checkpoint()
            check(nowNanos() - issued in 0L..120_000_000_000L) { "La confirmación de borrado caducó." }
            val result = lease.restricted(ArtistBatchCommitPurpose.CONTEXT_DELETE, current).commit {
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_DELETE, r.libraryId, r.credit, r.albums, root, epoch)
                store.commitContextDeletion(r, root, epoch, before)
            }
            // Durable commit may already exist. Scheduling is best effort, after the lease,
            // even if the screen is about to be revoked. No physical cleanup here.
            if (result.journal.isNotEmpty()) try { store.requestContextDeletionCleanup() }
                catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { /* journal remains durable */ }
            checkpoint()
            val actual = store.readContextDeletionResult(r, result.cleanupId)
            checkpoint()
            check(actual != null && artistContextDeleteAfterAllowed(r, before, result, true) &&
                artistContextDeleteAfterAllowed(r, before, actual, false) && actual.snapshot == result.snapshot &&
                actual.journal.map { it.copy(state = "PENDING") } == result.journal) {
                "Resultado de borrado incierto. Vuelve a abrir la ficha; no repitas automáticamente."
            }
            if (result.journal.isEmpty()) ArtistDeletionCleanupStatus.COMPLETE else ArtistDeletionCleanupStatus.CLEANUP_PENDING
        }
    }
}
internal class ArtistContextDeleteTicket(private val write: suspend () -> ArtistDeletionCleanupStatus) {
    private val used = AtomicBoolean(false)
    suspend fun commit(): ArtistDeletionCleanupStatus {
        check(used.compareAndSet(false, true)) { "La confirmación de borrado ya fue utilizada." }
        currentCoroutineContext().ensureActive()
        return write()
    }
}
