package org.michimusic.mobile.artist

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Preserve the semantic Room interfaces: a wrapped production store must not degrade
 * to the compatibility save/clear path. A fresh context check precedes each mutation.
 * Existing Room/anchor checks remain the actual persistence authority. */
internal class ArtistContextualSelectionStore(
    private val delegate: ArtistEnrichmentSelectionStore,
    private val receipt: ArtistDestinationReceipt,
    private val contextualRefresh: ArtistContextProfileRefresh? = null,
    private val contextualMembership: ArtistContextMembershipMutator? = null,
    private val contextualAssociation: ArtistContextAssociationMutator? = null,
    private val contextualDeletion: ArtistContextDeleteMutator? = null,
    private val validateContext: suspend () -> Unit,
) : ArtistEnrichmentSelectionStore, ArtistIdentitySelectionStore, ArtistMembershipBindingStore,
    ArtistMembershipReplacementStore, ArtistProfileRefreshStore, ArtistAssociationResolutionStore,
    ArtistAtomicEnrichmentRemovalStore {
    private suspend fun guard(libraryId: String, credit: String, albumIds: List<String>, subset: Boolean = false) {
        check(receipt.permits(libraryId, credit, albumIds, subset)) { "El destino de enriquecimiento no coincide con los álbumes verificados." }
        validateContext()
        currentCoroutineContext().ensureActive()
    }

    private inline fun <reified T> semantic(): T = delegate as? T
        ?: error("El almacenamiento no ofrece la operación segura solicitada.")

    override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? {
        guard(libraryId, credit, albumIds)
        val loaded = delegate.load(libraryId, credit, albumIds)
        // A suspended local read must not publish the profile of a revoked session.
        guard(libraryId, credit, albumIds)
        return if (loaded != null && contextualAssociation != null)
            contextualAssociation.reviewLoaded(libraryId, credit, albumIds, loaded) else loaded
    }
    override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile) =
        save(libraryId, credit, albumIds, profile, null)
    override suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile, associationGroupKey: String?) {
        guard(libraryId, credit, albumIds)
        check(contextualRefresh == null) { "La escritura contextual exige una operación semántica autorizada." }
        // Production controller uses semantic identity/refresh; no fallback to fake compatibility writes.
        delegate.save(libraryId, credit, albumIds, profile, associationGroupKey)
    }
    override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) =
        clear(libraryId, credit, albumIds, null)
    override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>, associationGroupKey: String?) {
        guard(libraryId, credit, albumIds)
        check(contextualDeletion == null) { "El borrado contextual exige una confirmación específica." }
        delegate.clear(libraryId, credit, albumIds, associationGroupKey)
    }
    override suspend fun saveLocalTagEvidence(libraryId: String, trackId: String, tags: EmbeddedArtistTags) {
        check(receipt.permitsTrack(libraryId, trackId)) { "La pista no pertenece al destino verificado." }
        validateContext()
        currentCoroutineContext().ensureActive()
        delegate.saveLocalTagEvidence(libraryId, trackId, tags)
    }
    override suspend fun saveIdentity(libraryId: String, credit: String, albumIds: List<String>, mbid: String, associationGroupKey: String?): PersistedArtistProfile {
        guard(libraryId, credit, albumIds)
        contextualRefresh?.let { return it.resolveIdentity(mbid, associationGroupKey) }
        return semantic<ArtistIdentitySelectionStore>().saveIdentity(libraryId, credit, albumIds, mbid, associationGroupKey)
    }
    override suspend fun bindAlbumsToAssociation(libraryId: String, credit: String, albumIds: List<String>, associationId: String, expectedMbid: String, evidenceType: ArtistMembershipEvidenceType): PersistedArtistProfile {
        guard(libraryId, credit, albumIds, subset = true)
        if (contextualMembership != null) {
            check(evidenceType == ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING)
            return contextualMembership.prepare(libraryId, credit, albumIds, associationId, expectedMbid,
                ArtistContextMembershipMode.BIND_PENDING).commit()
        }
        return semantic<ArtistMembershipBindingStore>().bindAlbumsToAssociation(libraryId, credit, albumIds, associationId, expectedMbid, evidenceType)
    }
    override suspend fun reconfirmExistingAlbumBinding(libraryId: String, credit: String, albumId: String, associationId: String, expectedMbid: String): PersistedArtistProfile {
        guard(libraryId, credit, listOf(albumId), subset = true)
        contextualMembership?.let { return it.prepare(libraryId, credit, listOf(albumId), associationId, expectedMbid,
            ArtistContextMembershipMode.RECONFIRM_ONE).commit() }
        return semantic<ArtistMembershipBindingStore>().reconfirmExistingAlbumBinding(libraryId, credit, albumId, associationId, expectedMbid)
    }
    override suspend fun bindUnboundAlbumsToAssociation(libraryId: String, credit: String, visibleAlbumIds: List<String>, associationId: String, expectedMbid: String): PersistedArtistProfile {
        guard(libraryId, credit, visibleAlbumIds, subset = true)
        contextualMembership?.let { return it.prepare(libraryId, credit, visibleAlbumIds, associationId, expectedMbid,
            ArtistContextMembershipMode.BIND_PENDING).commit() }
        return semantic<ArtistMembershipBindingStore>().bindUnboundAlbumsToAssociation(libraryId, credit, visibleAlbumIds, associationId, expectedMbid)
    }
    override suspend fun replaceAlbumBindings(libraryId: String, credit: String, albumIds: List<String>, expectedCurrentAssociationId: String, replacementAssociationId: String, replacementMbid: String): PersistedArtistProfile {
        guard(libraryId, credit, albumIds, subset = true)
        contextualAssociation?.let { return it.prepare(libraryId, credit, albumIds, expectedCurrentAssociationId, replacementAssociationId, replacementMbid,
            ArtistContextAssociationMode.REPLACE).commit() }
        return semantic<ArtistMembershipReplacementStore>().replaceAlbumBindings(libraryId, credit, albumIds, expectedCurrentAssociationId, replacementAssociationId, replacementMbid)
    }
    /** Only the orchestrator may prepare the candidate before its provider call.
     * A configured candidate never falls back to the legacy refresh after rejection. */
    suspend fun prepareContextProfileRefresh(expected: PersistedArtistProfile): ArtistContextProfileTicket? =
        contextualRefresh?.prepare(expected)

    override suspend fun refreshProfile(libraryId: String, credit: String, associationId: String, profile: ArtistExternalProfile) {
        check(contextualRefresh == null) { "La actualización contextual exige una captura previa." }
        guard(libraryId, credit, receipt.destination.albumIds)
        val existing = if (contextualAssociation == null) delegate.load(libraryId, credit, receipt.destination.albumIds)
            else load(libraryId, credit, receipt.destination.albumIds)
        check(existing != null && existing.associationGroupKey == associationId &&
            !existing.needsConfirmation && existing.unboundAlbumIds.isEmpty() &&
            canonicalArtistMbid(profile.mbid) == profile.mbid && existing.profile.mbid == profile.mbid) {
            "La asociación ya no corresponde al destino verificado."
        }
        validateContext()
        currentCoroutineContext().ensureActive()
        semantic<ArtistProfileRefreshStore>().refreshProfile(libraryId, credit, associationId, profile)
    }
    override suspend fun ambiguousAssociations(libraryId: String, credit: String, albumIds: List<String>): List<ArtistAssociationCandidate> {
        guard(libraryId, credit, albumIds)
        val candidates = semantic<ArtistAssociationResolutionStore>().ambiguousAssociations(libraryId, credit, albumIds)
        guard(libraryId, credit, albumIds)
        return candidates
    }
    override suspend fun resolveAssociation(libraryId: String, credit: String, albumIds: List<String>, chosenAssociationGroupKey: String, chosenMbid: String): PersistedArtistProfile {
        guard(libraryId, credit, albumIds)
        contextualAssociation?.let { return it.prepare(libraryId, credit, albumIds, null, chosenAssociationGroupKey, chosenMbid,
            ArtistContextAssociationMode.RESOLVE_VIEW).commit() }
        return semantic<ArtistAssociationResolutionStore>().resolveAssociation(libraryId, credit, albumIds, chosenAssociationGroupKey, chosenMbid)
    }
    val contextualDeletionEnabled: Boolean get() = contextualDeletion != null

    suspend fun prepareContextDeletion(libraryId: String, credit: String, albumIds: List<String>, associationGroupKey: String?, expectedMbid: String): ArtistContextDeleteTicket {
        guard(libraryId, credit, albumIds)
        return requireNotNull(contextualDeletion).prepare(libraryId, credit, albumIds, associationGroupKey, expectedMbid)
    }
    override suspend fun clearWithArtwork(libraryId: String, credit: String, albumIds: List<String>, associationGroupKey: String?, expectedMbid: String): ArtistDeletionCleanupStatus {
        guard(libraryId, credit, albumIds)
        check(contextualDeletion == null) { "El borrado contextual exige una confirmación específica." }
        return semantic<ArtistAtomicEnrichmentRemovalStore>().clearWithArtwork(libraryId, credit, albumIds, associationGroupKey, expectedMbid)
    }
}
