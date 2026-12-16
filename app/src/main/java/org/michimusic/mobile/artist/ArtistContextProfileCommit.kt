package org.michimusic.mobile.artist

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord

/** In-memory exact Room evidence. Never persist as a consent, export or send to a provider. */
data class ArtistContextProfileSnapshot(
    val saved: PersistedArtistProfile,
    val identity: ArtistEnrichmentRecord,
    val association: DurableArtistAssociationRecord,
    val bindings: List<ArtistAlbumCreditBindingRecord>,
    val resolutions: List<ArtistAssociationResolutionRecord>,
)

interface ArtistContextProfileCommitStore {
    suspend fun readContextProfile(scope: ArtistProfileScope): ArtistContextProfileSnapshot?
    suspend fun confirmContextIdentity(scope: ArtistProfileScope, root: String, epoch: Long): PersistedArtistProfile =
        error("El almacenamiento no ofrece confirmación contextual de identidad")
    suspend fun commitContextProfile(scope: ArtistProfileScope, root: String, epoch: Long,
        expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot
    /** Batch uses the same CAS evidence but never borrows CONTEXT_PROFILE authority. */
    suspend fun commitBatchProfileSnapshot(scope: ArtistProfileScope, root: String, epoch: Long,
        expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot =
        error("El almacenamiento no ofrece CAS de perfil masivo.")
}

/** Separate release gate: not implied by certification of batch or identity confirmation. */
internal object ArtistContextProfileRelease { const val certified = false }

internal fun artistContextProfileSnapshotMatches(scope: ArtistProfileScope, snapshot: ArtistContextProfileSnapshot): Boolean {
    val key = scope.credit.trim().lowercase(java.util.Locale.ROOT)
    val mbid = scope.expectedMbid ?: return false
    val identity = snapshot.identity
    val association = snapshot.association
    return artistBatchProfileCommitAllowed(scope.libraryId, scope.credit, scope.albumIds,
        snapshot.saved, snapshot.saved.profile) && snapshot.saved.profile.mbid == mbid &&
        identity.libraryId == scope.libraryId && identity.creditKey == key && identity.confirmedMbid == mbid &&
        identity.albumGroupKey == snapshot.saved.associationGroupKey && association.libraryId == scope.libraryId &&
        association.creditKey == key && association.identityAssociationId == identity.albumGroupKey &&
        snapshot.bindings.all { it.libraryId == scope.libraryId && it.creditKey == key } &&
        artistBatchDirectBindingsMatch(scope.albumIds, snapshot.bindings.map { it.albumKey to it.associationId }, association.associationId) &&
        snapshot.resolutions.all { it.libraryId == scope.libraryId && it.creditKey == key && it.chosenMbid == mbid &&
            it.chosenAlbumGroupKey in setOf(association.associationId, identity.albumGroupKey) }
}

internal fun artistContextProfileReadbackMatches(before: ArtistContextProfileSnapshot,
    committed: ArtistContextProfileSnapshot, actual: ArtistContextProfileSnapshot?, replacement: ArtistExternalProfile): Boolean =
    actual == committed && committed.saved.profile == replacement && committed.saved.profilePersisted &&
        committed.saved.stale == artistProfileReplacementPartial(replacement) &&
        (!committed.saved.stale || committed.identity.staleAfterMs <= before.identity.staleAfterMs) &&
        !committed.saved.needsConfirmation && committed.saved.unboundAlbumIds.isEmpty() &&
        committed.saved.associationGroupKey == before.saved.associationGroupKey &&
        committed.association == before.association && committed.bindings == before.bindings &&
        committed.resolutions == before.resolutions && committed.identity.copy(
            profileJson = before.identity.profileJson, savedAtMs = before.identity.savedAtMs,
            staleAfterMs = before.identity.staleAfterMs, source = before.identity.source,
            biographySourceUrl = before.identity.biographySourceUrl, portraitSourceUrl = before.identity.portraitSourceUrl,
            portraitLicense = before.identity.portraitLicense, portraitLicenseUrl = before.identity.portraitLicenseUrl,
            portraitAttribution = before.identity.portraitAttribution) == before.identity

/** Capture before external work. A ticket is process-local, one-shot, and scoped to the
 * exact observed identity, membership and root. Failed or uncertain commits require recheck. */
internal class ArtistContextProfileRefresh(
    private val receipt: ArtistDestinationReceipt,
    private val store: ArtistContextProfileCommitStore,
    private val factory: ArtistBatchLeaseFactory,
    private val current: () -> Boolean,
    private val validate: suspend () -> Unit,
    private val certified: Boolean = ArtistContextProfileRelease.certified,
) {
    /** Called only by the explicit confirmation/refresh flow of the bound panel.
     * Existing identities are read, never re-created. New identities have their own
     * purpose, exact catalogue target, and direct readback. */
    suspend fun resolveIdentity(mbid: String, associationId: String?): PersistedArtistProfile {
        check(certified && current() && canonicalArtistMbid(mbid) == mbid)
        val d = receipt.destination
        val albums = d.albumIds.toList()
        check(receipt.permits(d.libraryId, receipt.credit, albums) && albums.size in 1..512)
        suspend fun checkpoint() { validate(); currentCoroutineContext().ensureActive(); check(current()) }
        checkpoint()
        val scope = ArtistProfileScope(d.libraryId, receipt.credit, albums, mbid)
        if (associationId != null) {
            val existing = store.readContextProfile(scope) ?: error("La asociación dejó de ser verificable")
            checkpoint()
            check(existing.saved.associationGroupKey == associationId && artistContextProfileSnapshotMatches(scope, existing))
            return existing.saved
        }
        // Negative reads are not permission. The Room create-only operation checks
        // ALL existing identity/binding/resolution rows atomically under the lease.
        check(store.readContextProfile(scope) == null) { "La identidad ya existe; vuelve a abrir la ficha" }
        checkpoint()
        val lease = factory.capture(receipt) ?: error("No se pudo verificar el catálogo para confirmar la identidad")
        checkpoint()
        val root = receipt.plan.snapshot.rootSourceId
        val epoch = receipt.plan.snapshot.rootEpoch
        val saved = lease.contextualIdentity(mbid, current).commit {
            requireArtistContextIdentityCommitTarget(scope.libraryId, scope.credit, albums, root, epoch, mbid)
            store.confirmContextIdentity(scope, root, epoch)
        }
        checkpoint()
        val actual = store.readContextProfile(scope)
        checkpoint()
        check(actual != null && actual.saved == saved && artistContextProfileSnapshotMatches(scope, actual)) {
            "No se pudo comprobar la identidad guardada; vuelve a revisar antes de continuar"
        }
        return saved
    }

    suspend fun prepare(expected: PersistedArtistProfile): ArtistContextProfileTicket {
        check(certified && current()) { "Actualización contextual no certificada o revocada." }
        val d = receipt.destination
        val albums = d.albumIds.toList()
        check(receipt.permits(d.libraryId, receipt.credit, albums) &&
            artistBatchProfileCommitAllowed(d.libraryId, receipt.credit, albums, expected, expected.profile))
        validate()
        currentCoroutineContext().ensureActive()
        check(current())
        val scope = ArtistProfileScope(d.libraryId, receipt.credit, albums, expected.profile.mbid)
        val before = store.readContextProfile(scope) ?: error("La asociación no tiene pertenencias directas verificables.")
        check(before.saved == expected && artistContextProfileSnapshotMatches(scope, before)) { "El perfil cambió antes de consultar al proveedor." }
        check(current())
        val lease = factory.capture(receipt) ?: error("No se pudo verificar el catálogo para actualizar el perfil.")
        validate()
        currentCoroutineContext().ensureActive()
        check(current())
        val root = receipt.plan.snapshot.rootSourceId
        val epoch = receipt.plan.snapshot.rootEpoch
        return ArtistContextProfileTicket { replacement ->
            check(artistBatchProfileCommitAllowed(scope.libraryId, scope.credit, scope.albumIds, before.saved, replacement) &&
                artistExactProfileReplacementAllowed(before.saved.profile, replacement))
            validate()
            currentCoroutineContext().ensureActive()
            check(current())
            val committed = lease.restricted(ArtistBatchCommitPurpose.CONTEXT_PROFILE, current).commit {
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_PROFILE,
                    scope.libraryId, scope.credit, scope.albumIds, root, epoch)
                store.commitContextProfile(scope, root, epoch, before, replacement)
            }
            // No provider work or catalogue Flow under the catalogue transaction.
            validate()
            currentCoroutineContext().ensureActive()
            check(current())
            val actual = store.readContextProfile(scope)
            validate()
            currentCoroutineContext().ensureActive()
            check(current() && artistContextProfileSnapshotMatches(scope, committed) &&
                artistContextProfileReadbackMatches(before, committed, actual, replacement)) {
                "No se pudo verificar el resultado del commit. Comprueba nuevamente antes de continuar."
            }
        }
    }
}

internal class ArtistContextProfileTicket(private val write: suspend (ArtistExternalProfile) -> Unit) {
    private val used = AtomicBoolean(false)
    suspend fun commit(replacement: ArtistExternalProfile) {
        check(used.compareAndSet(false, true)) { "La actualización ya fue utilizada. Vuelve a verificar." }
        currentCoroutineContext().ensureActive()
        write(replacement)
    }
}

/** Contextual manual confirmation uses complete album membership, not the A03
 * 24-track provider corroboration budget. Existing rows always require review. */
internal fun artistContextIdentityCreationAllowed(albums: List<String>, mbid: String,
    hasIdentity: Boolean, hasAssociation: Boolean, hasBinding: Boolean, hasResolution: Boolean): Boolean =
    albums.size in 1..512 && albums.none { it.isBlank() || '\u0000' in it } && albums.distinct().size == albums.size &&
        canonicalArtistMbid(mbid) == mbid && !hasIdentity && !hasAssociation && !hasBinding && !hasResolution
