package org.michimusic.mobile.artist

import android.content.Context
import androidx.room.Room
import androidx.room.withTransaction
import kotlinx.coroutines.CancellationException
import androidx.room.InvalidationTracker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.michimusic.data.artist.ArtistEnrichmentCacheDatabase
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.ArtistArtworkCleanupRecord
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.mobile.artist.artwork.ArtistArtworkCleanupWorker
import org.michimusic.data.artist.ArtistAlbumCreditBindingRecord
import org.michimusic.data.artist.ArtistAssociationResolutionRecord
import org.michimusic.data.artist.ArtistMembershipEvidenceRecord
import org.michimusic.data.artist.ArtistTrackEvidenceRecord
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.artist.DurableArtistAssociationRecord
import java.security.MessageDigest
import java.util.Locale

/**
 * The fingerprint names one exact visible album context for a credit inside one named library.
 * It can seed a new immutable association ID and key an exact-context decision, but it is never
 * membership authority. [RoomArtistEnrichmentSelectionStore.load] resolves identity only through
 * durable album-credit bindings or an exact explicit resolution.
 * It does NOT claim that equal names identify one musician.
 * ALL-libraries scope is intentionally not persisted: it may combine two unrelated homonyms.
 */
fun scopedArtistCreditKey(libraryId: String?, credit: String, albumIds: List<String>): Pair<String, String>? {
    if (libraryId.isNullOrBlank() || libraryId.trim() == "SCOPE_ALL") return null
    val text = credit.trim().lowercase(Locale.ROOT).takeIf(String::isNotBlank) ?: return null
    if (albumIds.isEmpty() || albumIds.any { it.isBlank() || '\u0000' in it }) return null
    val fingerprint = albumMembershipFingerprint(albumIds) ?: return null
    return text to fingerprint
}

private fun albumMembershipFingerprint(albumIds: Collection<String>): String? {
    if (albumIds.isEmpty() || albumIds.any { it.isBlank() || '\u0000' in it }) return null
    val group = albumIds.toSortedSet().joinToString("\u0000")
    return MessageDigest.getInstance("SHA-256")
        .digest(group.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}

data class PersistedArtistProfile(
    val profile: ArtistExternalProfile,
    val stale: Boolean,
    /**
     * Legacy API name for the stable durable association ID. It can differ from the current
     * context fingerprint after add/remove/rescan; artwork must use this ID rather than the view.
     */
    val associationGroupKey: String? = null,
    /** True when some visible album-credit rows are not yet bound to the recovered association. */
    val needsConfirmation: Boolean = false,
    /** False only for an identity-first row whose external metadata was never committed. */
    val profilePersisted: Boolean = true,
    /** Album-credit rows without binding, never inferred from a name or an exact resolution. */
    val unboundAlbumIds: List<String> = emptyList(),
)

/** Visible album-credit bindings point to multiple associations; none may win by row order. */
class ArtistAssociationAmbiguousException : IllegalStateException(
    "Asociación artística ambigua; se requiere resolución explícita.",
)

data class ArtistAssociationCandidate(
    val associationGroupKey: String,
    val confirmedMbid: String,
    val displayName: String,
    val albumIds: List<String>,
    val source: String,
    val savedAtMs: Long,
)

enum class ArtistMembershipEvidenceType {
    USER_EXPLICIT_IDENTITY_CONFIRMATION,
    USER_EXPLICIT_BINDING,
    EMBEDDED_ARTIST_MBID,
    EMBEDDED_ALBUM_ARTIST_MBID,
    STABLE_TRACK_IDENTITY,
    USER_EXPLICIT_REPLACEMENT,
    LEGACY_EXPLICIT_CONTEXT,
}

/** Explicit ambiguity resolution is optional for simple fakes and mandatory for Room. */
interface ArtistAssociationResolutionStore {
    suspend fun ambiguousAssociations(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
    ): List<ArtistAssociationCandidate>

    suspend fun resolveAssociation(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        chosenAssociationGroupKey: String,
        chosenMbid: String,
    ): PersistedArtistProfile
}

/** Small seam for independently testable UI, with no lifecycle-independent coroutine owner. */
interface ArtistEnrichmentSelectionStore {
    /** Local invalidation, including identity-only writes and removals. Never fetches providers. */
    fun observePresentationInvalidations(): Flow<Unit> = flowOf(Unit)
    /** Variant union reads must prove direct bindings; test/legacy stores fail closed by default. */
    suspend fun loadConfirmedVariantPresentation(scope: ArtistProfileScope): PersistedArtistProfile? = null
    suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile?
    suspend fun save(libraryId: String, credit: String, albumIds: List<String>, profile: ArtistExternalProfile)

    /** Compatibility seam for simple stores. Production profile writes use [ArtistProfileRefreshStore]. */
    suspend fun save(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        profile: ArtistExternalProfile,
        associationGroupKey: String?,
    ) = save(libraryId, credit, albumIds, profile)

    suspend fun clear(libraryId: String, credit: String, albumIds: List<String>)

    /** Clears the exact association, including when the current album fingerprint changed. */
    suspend fun clear(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationGroupKey: String?,
    ) = clear(libraryId, credit, albumIds)

    /** A fake store may omit evidence recording; the production Room store overrides this. */
    suspend fun saveLocalTagEvidence(libraryId: String, trackId: String, tags: EmbeddedArtistTags) {}
}

/** Result of atomically committing a batch-confirmed external identity across both stores (R5.1). */
sealed interface BatchIdentityConfirmationResult {
    data class Confirmed(
        val identityId: String,
        val associationId: String,
        val confirmedMbid: String,
    ) : BatchIdentityConfirmationResult

    data class Rejected(val reasonEs: String) : BatchIdentityConfirmationResult
}

/** The logical Room commit succeeded, but file cleanup is a separate durable stage. */
enum class ArtistDeletionCleanupStatus { COMPLETE, CLEANUP_PENDING }

/** A single Room transaction for identity, bindings, artwork slots and automatic work. */
interface ArtistAtomicEnrichmentRemovalStore {
    suspend fun clearWithArtwork(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationGroupKey: String?,
        expectedMbid: String,
    ): ArtistDeletionCleanupStatus
}

/** Optional production seam for an atomic identity-first Room commit. */
interface ArtistIdentitySelectionStore {
    suspend fun saveIdentity(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        mbid: String,
        associationGroupKey: String? = null,
    ): PersistedArtistProfile
}

/** Semantic authority for explicitly attaching observed album-credit rows to a known identity. */
interface ArtistMembershipBindingStore {
    suspend fun bindAlbumsToAssociation(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationId: String,
        expectedMbid: String,
        evidenceType: ArtistMembershipEvidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING,
    ): PersistedArtistProfile

    /** Explicitly re-confirm an album that is ALREADY bound to this association. */
    suspend fun reconfirmExistingAlbumBinding(
        libraryId: String, credit: String, albumId: String,
        associationId: String, expectedMbid: String,
    ): PersistedArtistProfile = error("This store cannot reconfirm an album binding")

    /** Explicitly claim only unbound rows in a mixed resolved view; never steal other artists. */
    suspend fun bindUnboundAlbumsToAssociation(
        libraryId: String,
        credit: String,
        visibleAlbumIds: List<String>,
        associationId: String,
        expectedMbid: String,
    ): PersistedArtistProfile
}

/** Explicitly replaces a known wrong album-credit binding without replacing either identity. */
interface ArtistMembershipReplacementStore {
    suspend fun replaceAlbumBindings(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        expectedCurrentAssociationId: String,
        replacementAssociationId: String,
        replacementMbid: String,
    ): PersistedArtistProfile
}

/** Semantic authority for changing provider facts without changing identity or membership. */
interface ArtistProfileRefreshStore {
    suspend fun refreshProfile(
        libraryId: String,
        credit: String,
        associationId: String,
        profile: ArtistExternalProfile,
    )
}

suspend fun ArtistEnrichmentSelectionStore.refreshPersistedProfile(
    libraryId: String,
    credit: String,
    albumIds: List<String>,
    associationId: String,
    profile: ArtistExternalProfile,
) {
    if (this is ArtistProfileRefreshStore) {
        refreshProfile(libraryId, credit, associationId, profile)
    } else {
        save(libraryId, credit, albumIds, profile, associationId)
    }
}

/**
 * Commits an explicit MBID before optional provider work. Simple test stores keep using
 * their existing save contract; Room implements [ArtistIdentitySelectionStore] atomically.
 */
suspend fun ArtistEnrichmentSelectionStore.saveIdentityFirst(
    libraryId: String,
    credit: String,
    albumIds: List<String>,
    mbid: String,
    associationGroupKey: String? = null,
): PersistedArtistProfile {
    if (this is ArtistIdentitySelectionStore) {
        return saveIdentity(libraryId, credit, albumIds, mbid, associationGroupKey)
    }
    val profile = ArtistExternalProfile(mbid = mbid, name = credit.trim())
    save(libraryId, credit, albumIds, profile, associationGroupKey)
    return PersistedArtistProfile(
        profile = profile,
        stale = false,
        associationGroupKey = associationGroupKey
            ?: scopedArtistCreditKey(libraryId, credit, albumIds)?.second,
    )
}

class RoomArtistEnrichmentSelectionStore(
    private val database: ArtistEnrichmentCacheDatabase,
    private val afterVerifiedCommit: suspend (
        String, String, String, org.michimusic.data.repository.MusicRootStamp?, Boolean,
    ) -> Unit = { _, _, _, _, _ -> },
    private val rootStampProvider: () -> org.michimusic.data.repository.MusicRootStamp? = { null },
    // Keep the clock last: many callers pass it as a trailing lambda, and inserting a
    // new last parameter would silently rebind that lambda to the cleanup hook.
    private val afterDeletionCommitted: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) : ArtistEnrichmentSelectionStore,
    ArtistIdentitySelectionStore,
    ArtistMembershipBindingStore,
    ArtistMembershipReplacementStore,
    ArtistProfileRefreshStore,
    ArtistAssociationResolutionStore,
    ArtistBatchProfileCommitStore,
    ArtistContextProfileCommitStore,
    ArtistContextMembershipCommitStore,
    ArtistContextAssociationCommitStore,
    ArtistContextDeleteCommitStore,
    ArtistBatchDirectReadStore,
    ArtistResearchAbsenceStore,
    ArtistPresentationProfileSnapshotStore,
    ArtistVariantIdentityCommitStore,
    ArtistIndividualIdentityCommitStore,
    ArtistAtomicEnrichmentRemovalStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val dao get() = database.artistEnrichmentDao()

    override suspend fun isResearchCreditUnconfirmed(libraryId: String, credit: String, albumIds: List<String>): Boolean {
        if (albumIds.size !in 1..512 || albumIds.distinct().size != albumIds.size) return false
        val (creditKey, _) = scopedArtistCreditKey(libraryId, credit, albumIds) ?: return false
        // Credit-wide absence also excludes orphan, invisible and legacy rows. A
        // single bounded EXISTS statement reads one SQLite snapshot, no JSON or file IO.
        return !dao.hasArtistResearchCreditEvidence(libraryId, creditKey)
    }

    override suspend fun loadPresentationProfileSnapshot(scopes: List<ArtistProfileScope>): List<Pair<ArtistProfileScope, PersistedArtistProfile?>>? {
        if (!artistPresentationProfileScopesValid(scopes)) return null
        return database.withTransaction {
            scopes.map { scope ->
                val saved = if (scope.expectedMbid != null) {
                    if (scope.albumIds.isEmpty()) null else loadConfirmedDirectPresentation(scope, checkExactResolutions = true)
                } else {
                    val loaded = load(scope.libraryId, scope.credit, scope.albumIds)
                    if (loaded == null || loaded.needsConfirmation || loaded.unboundAlbumIds.isNotEmpty()) loaded
                    else {
                        // A legacy mixed-view display decision cannot authorize a whole-card portrait.
                        val direct = loadConfirmedDirectPresentation(scope.copy(expectedMbid = loaded.profile.mbid), checkExactResolutions = true)
                        if (direct != loaded) throw ArtistAssociationAmbiguousException()
                        direct
                    }
                }
                scope to saved
            }
        }
    }

    override suspend fun loadConfirmedVariantPresentation(scope: ArtistProfileScope): PersistedArtistProfile? =
        loadConfirmedDirectPresentation(scope, checkExactResolutions = false)

    override suspend fun loadDirectBatchProfile(scope: ArtistProfileScope): PersistedArtistProfile? =
        loadConfirmedDirectPresentation(scope, checkExactResolutions = true)

    private suspend fun loadConfirmedDirectPresentation(scope: ArtistProfileScope,
        checkExactResolutions: Boolean): PersistedArtistProfile? {
        val expected = scope.expectedMbid ?: return null
        if (scope.libraryId == "SCOPE_ALL" || canonicalArtistMbid(expected) != expected ||
            scope.albumIds.size !in (if (checkExactResolutions) 1 else 2)..512 || scope.albumIds.distinct().size != scope.albumIds.size) return null
        val (creditKey, _) = scopedArtistCreditKey(scope.libraryId, scope.credit, scope.albumIds) ?: return null
        // Read all direct bindings and identity in the same Room snapshot. A mixed-view
        // resolution must never substitute an identity for a conflicting album binding.
        return database.withTransaction {
            val bindings = dao.getAlbumCreditBindings(scope.libraryId, creditKey, scope.albumIds)
            if (bindings.isEmpty()) return@withTransaction null
            val associationId = bindings.map { it.associationId }.distinct().singleOrNull()
                ?: throw ArtistAssociationAmbiguousException()
            if (!artistBatchDirectBindingsMatch(scope.albumIds, bindings.map { it.albumKey to it.associationId }, associationId))
                return@withTransaction null
            val association = dao.getDurableAssociation(scope.libraryId, creditKey, associationId)
                ?: throw ArtistAssociationAmbiguousException()
            val record = dao.get(scope.libraryId, creditKey, association.identityAssociationId)
                ?: throw ArtistAssociationAmbiguousException()
            if (record.confirmedMbid != expected) throw ArtistAssociationAmbiguousException()
            if (checkExactResolutions) {
                // Preserve the aggregate and singleton exact-view conflict checks of the
                // old batch reader, but fetch their bounded fingerprints in one query.
                val fingerprints = (scope.albumIds.map { albumMembershipFingerprint(listOf(it)) }
                    + albumMembershipFingerprint(scope.albumIds)).filterNotNull().distinct()
                if (fingerprints.isEmpty() || fingerprints.size > 513) return@withTransaction null
                val resolutions = dao.getAssociationResolutionsForMemberships(scope.libraryId, creditKey, fingerprints)
                if (!artistBatchExactResolutionsMatch(fingerprints, resolutions.map {
                        Triple(it.membershipFingerprint, it.chosenAlbumGroupKey, it.chosenMbid)
                    }, associationId, record.albumGroupKey, expected)) throw ArtistAssociationAmbiguousException()
            }
            decodePersisted(record, recovered = false)
        }
    }

    override fun observePresentationInvalidations(): Flow<Unit> = callbackFlow {
        val tracker = database.invalidationTracker
        val observer = object : InvalidationTracker.Observer(
            "artist_enrichment", "durable_artist_association", "artist_album_credit_binding",
            "artist_association_resolution", "artist_identity_group",
            "artist_identity_alias", "artist_identity_album_binding",
        ) {
            override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
        }
        tracker.addObserver(observer)
        trySend(Unit) // Register first; no initial-read/observer race.
        awaitClose { tracker.removeObserver(observer) }
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    /**
     * R5.1 atomic bridge between Identity Groups (UI mosaic/detail/search/Atlas) and
     * Durable Artist Associations (profile/artwork/worker download pipeline).
     *
     * Supports:
     * - Multiple literal credits unified to one confirmed MBID -> 1 logical `associationId`.
     * - Homonyms with identical literal credit on different albums -> isolated by `(libraryId, albumKey, creditKey)`.
     * - Reusing a compatible prior local-only `identityId` when accredited later (E20).
     * - Full readback verification inside the transaction and root stamp check under `ArtistArtworkWriteGate`.
     */
    suspend fun confirmBatchArtistProfileIdentity(
        libraryId: String,
        preferredName: String,
        literalCredits: List<String>,
        albumIds: List<String>,
        creditAlbums: Map<String, List<String>>,
        mbid: String,
        evidenceLevel: ArtistIdentityEvidenceLevel,
        existingIdentityId: String? = null,
        expectedRootSource: String? = null,
        expectedRootEpoch: Long? = null,
        userManualUnverified: Boolean = false,
    ): BatchIdentityConfirmationResult {
        val cleanName = preferredName.trim()
        val canonicalMbid = canonicalArtistMbid(mbid)
            ?: return BatchIdentityConfirmationResult.Rejected("MBID inválido.")
        if (libraryId.isBlank() || libraryId == "SCOPE_ALL" || cleanName.isBlank() ||
            literalCredits.isEmpty() || albumIds.isEmpty()
        ) {
            return BatchIdentityConfirmationResult.Rejected("Contexto local incompleto.")
        }
        val cleanCredits = literalCredits.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val cleanAlbums = albumIds.filter { it.isNotBlank() && '\u0000' !in it }.distinct().sorted()
        if (cleanCredits.isEmpty() || cleanAlbums.isEmpty()) {
            return BatchIdentityConfirmationResult.Rejected("Sin créditos o álbumes válidos.")
        }
        if (!userManualUnverified &&
            evidenceLevel != ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED &&
            evidenceLevel != ArtistIdentityEvidenceLevel.TRACK_CORROBORATED
        ) {
            return BatchIdentityConfirmationResult.Rejected("Nivel de evidencia insuficiente para MBID externo.")
        }
        val enteredRoot = rootStampProvider()
        if (expectedRootSource != null && expectedRootEpoch != null &&
            (enteredRoot == null || enteredRoot.sourceId != expectedRootSource || enteredRoot.epoch != expectedRootEpoch)
        ) {
            return BatchIdentityConfirmationResult.Rejected("La raíz musical cambió antes de confirmar.")
        }
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            try {
                database.withTransaction {
                    fun abort(reason: String): Nothing =
                        throw BatchConfirmationAbort(BatchIdentityConfirmationResult.Rejected(reason))
                    val liveRoot = rootStampProvider()
                    if (expectedRootSource != null && expectedRootEpoch != null &&
                        (liveRoot == null || liveRoot.sourceId != expectedRootSource || liveRoot.epoch != expectedRootEpoch)
                    ) {
                        abort("La raíz musical cambió.")
                    }
                    val identityDao = database.artistIdentityDao()
                    val now = clock()
                    // Audit #5 (E20) + R513-02: reuse compatible prior local-only group ID OR an already-confirmed
                    // group with the exact same canonicalMbid (from flat alias OR album bindings) so crash recovery
                    // between confirmBatchArtistProfileIdentity and applyUnitIdentityGuarded is strictly idempotent.
                    val reusableLocalId = if (existingIdentityId.isNullOrBlank()) {
                        cleanCredits.mapNotNull { literal ->
                            val assigned = (creditAlbums[literal] ?: cleanAlbums).filter { it.isNotBlank() }
                            val bindingIds = if (assigned.isNotEmpty()) {
                                assigned.chunked(400)
                                    .flatMap { identityDao.getAlbumBindingsByAlbums(libraryId, it) }
                                    .filter { it.creditKey == literal }
                                    .map { it.identityId }
                            } else emptyList()
                            val aliasId = identityDao.getAliasesByCreditKeys(libraryId, listOf(literal))
                                .firstOrNull()?.identityId
                            (bindingIds + listOfNotNull(aliasId)).distinct().mapNotNull { id ->
                                identityDao.getGroup(libraryId, id)
                                    ?.takeIf { it.externalMbid == null || it.externalMbid == canonicalMbid }
                                    ?.identityId
                            }.distinct().singleOrNull()
                        }.distinct().singleOrNull()
                    } else null
                    val resolvedIdentityId = existingIdentityId?.takeIf { it.isNotBlank() }
                        ?: reusableLocalId
                        ?: "aid_${java.util.UUID.randomUUID()}"
                    val existingGroup = identityDao.getGroup(libraryId, resolvedIdentityId)
                    if (existingGroup?.externalMbid != null && existingGroup.externalMbid != canonicalMbid) {
                        abort("La identidad existente ya tiene otro MBID confirmado.")
                    }
                    val effectiveOrigin = if (userManualUnverified) "USER_MANUAL_SELECTION" else "EXTERNAL_VERIFIED"
                    val effectiveProvenance = when {
                        userManualUnverified -> "USER_MANUAL_SELECTION"
                        evidenceLevel == ArtistIdentityEvidenceLevel.TRACK_CORROBORATED ->
                            ArtistExternalMbidProvenance.MUSICBRAINZ_TRACK_CORROBORATED.name
                        else -> ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE.name
                    }
                    val preservedPreferredName = if (existingGroup?.userLocked == true &&
                        existingGroup.preferredName.isNotBlank() &&
                        userManualUnverified &&
                        cleanName in cleanCredits
                    ) {
                        existingGroup.preferredName
                    } else {
                        cleanName
                    }
                    val group = ArtistIdentityGroupRecord(
                        libraryId = libraryId,
                        identityId = resolvedIdentityId,
                        preferredName = preservedPreferredName,
                        externalMbid = canonicalMbid,
                        origin = effectiveOrigin,
                        provenance = effectiveProvenance,
                        evidenceLevel = evidenceLevel.name,
                        userLocked = true,
                        revision = (existingGroup?.revision ?: 0L) + 1L,
                        updatedAtMs = now,
                    )
                    if (existingGroup == null) {
                        if (identityDao.insertGroupIfAbsent(group) == -1L) {
                            abort("Colisión al crear identidad.")
                        }
                    } else {
                        if (identityDao.updateGroup(group) != 1) {
                            abort("Conflicto concurrente de identidad.")
                        }
                    }

                    // Always persist album-scoped bindings (homonym-safe, E17).
                    val albumBindingRecords = mutableListOf<ArtistIdentityAlbumBindingRecord>()
                    val aliasesToUpsert = mutableListOf<ArtistIdentityAliasRecord>()
                    for (literal in cleanCredits) {
                        val assignedAlbums = (if (cleanCredits.size > 1 && creditAlbums.isNotEmpty()) {
                            creditAlbums[literal] ?: abort("Faltan álbumes asignados para '$literal'.")
                        } else {
                            creditAlbums[literal] ?: cleanAlbums
                        }).filter { it.isNotBlank() && it in cleanAlbums }.distinct().sorted()
                        if (assignedAlbums.isEmpty()) {
                            abort("No hay álbumes válidos asignados para '$literal'.")
                        }
                        for (albumId in assignedAlbums) {
                            val existingAlbumBinding = identityDao.getAlbumBindingsByAlbums(libraryId, listOf(albumId))
                                .firstOrNull { it.creditKey == literal }
                            if (existingAlbumBinding != null && existingAlbumBinding.identityId != resolvedIdentityId) {
                                abort("El álbum $albumId ya pertenece a otra identidad para '$literal'.")
                            }
                            albumBindingRecords += ArtistIdentityAlbumBindingRecord(
                                libraryId = libraryId,
                                albumKey = albumId,
                                creditKey = literal,
                                literalCredit = literal,
                                identityId = resolvedIdentityId,
                                evidenceLevel = evidenceLevel.name,
                                revision = (existingAlbumBinding?.revision ?: 0L) + 1L,
                                updatedAtMs = now,
                            )
                        }
                        // Only write flat alias row if no homonym conflict exists for this exact literal credit.
                        val existingBindingsForCredit = identityDao.getAlbumBindingsForCredit(libraryId, literal)
                        val existingAlias = identityDao.getAliasesByCreditKeys(libraryId, listOf(literal)).firstOrNull()
                        val hasHomonymConflict = existingBindingsForCredit.any { it.identityId != resolvedIdentityId } ||
                            (existingAlias != null && existingAlias.identityId != resolvedIdentityId)
                        if (!hasHomonymConflict) {
                            aliasesToUpsert += ArtistIdentityAliasRecord(
                                libraryId = libraryId,
                                creditKey = literal,
                                literalCredit = literal,
                                identityId = resolvedIdentityId,
                                occurrenceCount = assignedAlbums.size,
                                revision = (existingAlias?.revision ?: 0L) + 1L,
                            )
                        } else if (existingAlias != null && existingAlias.identityId != resolvedIdentityId) {
                            // Remove ambiguous flat alias so lookup fails closed to album-scoped binding!
                            identityDao.deleteAliases(libraryId, listOf(literal))
                        }
                    }
                    albumBindingRecords.chunked(200).forEach { identityDao.upsertAlbumBindings(it) }
                    if (aliasesToUpsert.isNotEmpty()) {
                        identityDao.upsertAliases(aliasesToUpsert)
                    }

                    // Bridge into ArtistEnrichmentDao so ArtistBatchConfirmedWorker, Mosaic & Detail see coherent associations.
                    val normalizedCredits = cleanCredits.map { normalizedCreditKey(it) }.distinct()
                    val assocIdByNormalizedCredit = linkedMapOf<String, String>()
                    for (normKey in normalizedCredits) {
                        val existingBindings = cleanAlbums.chunked(400).flatMap { chunk ->
                            dao.getAlbumCreditBindings(libraryId, normKey, chunk)
                        }
                        val conflicting = existingBindings.firstOrNull { binding ->
                            val durable = dao.getDurableAssociation(libraryId, normKey, binding.associationId)
                            val enr = durable?.let { dao.get(libraryId, normKey, it.identityAssociationId) }
                            enr == null || enr.confirmedMbid != canonicalMbid
                        }
                        if (conflicting != null) {
                            abort("Un álbum ya está asociado a otro MBID en el almacén de perfiles.")
                        }
                        val existingAssocIds = existingBindings.map { it.associationId }.distinct()
                        val assocId = when {
                            existingAssocIds.size == 1 -> existingAssocIds.single()
                            existingAssocIds.size > 1 -> abort("Existen múltiples asociaciones previas conflictivas para '$normKey'.")
                            else -> albumMembershipFingerprint(cleanAlbums)
                                ?: abort("No se pudo generar clave de asociación.")
                        }
                        val existingEnr = dao.get(libraryId, normKey, assocId)
                        if (existingEnr != null && existingEnr.confirmedMbid != canonicalMbid) {
                            abort("La asociación existente pertenece a otro MBID.")
                        }
                        val profile = existingEnr?.let(::decodeIdentityProfile)
                            ?: ArtistExternalProfile(mbid = canonicalMbid, name = cleanName)
                        val record = existingEnr ?: ArtistEnrichmentRecord(
                            libraryId = libraryId,
                            creditKey = normKey,
                            albumGroupKey = assocId,
                            confirmedMbid = canonicalMbid,
                            profileJson = json.encodeToString(profile),
                            savedAtMs = now,
                            staleAfterMs = Long.MAX_VALUE,
                            source = if (userManualUnverified) "manual-user-selection-unverified" else "batch-profile-confirmed-pending",
                            biographySourceUrl = null,
                            portraitSourceUrl = null,
                            portraitLicense = null,
                            portraitLicenseUrl = null,
                            portraitAttribution = null,
                            albumIdsJson = json.encodeToString(cleanAlbums),
                            membershipFingerprint = assocId,
                        )
                        dao.put(record)
                        dao.putDurableAssociation(
                            DurableArtistAssociationRecord(
                                libraryId = libraryId,
                                creditKey = normKey,
                                associationId = assocId,
                                identityAssociationId = assocId,
                                createdAtMs = existingEnr?.savedAtMs ?: now,
                                updatedAtMs = now,
                            ),
                        )
                        bindAlbumsLocked(
                            libraryId = libraryId,
                            creditKey = normKey,
                            albumIds = cleanAlbums,
                            associationId = assocId,
                            expectedMbid = canonicalMbid,
                            evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_IDENTITY_CONFIRMATION,
                            now = now,
                        )
                        // Mandatory readback inside the same transaction.
                        val readBack = dao.get(libraryId, normKey, assocId)
                        if (readBack == null || readBack.confirmedMbid != canonicalMbid) {
                            abort("Falló la relectura de la asociación.")
                        }
                        assocIdByNormalizedCredit[normKey] = assocId
                    }

                    val primaryAssocId = assocIdByNormalizedCredit[normalizedCreditKey(cleanCredits.first())]
                        ?: assocIdByNormalizedCredit.values.first()
                    BatchIdentityConfirmationResult.Confirmed(
                        identityId = resolvedIdentityId,
                        associationId = primaryAssocId,
                        confirmedMbid = canonicalMbid,
                    )
                }
            } catch (aborted: BatchConfirmationAbort) {
                aborted.result
            }
        }
    }

    private class BatchConfirmationAbort(
        val result: BatchIdentityConfirmationResult.Rejected,
    ) : RuntimeException()

    /** Best-effort post-COMMIT signal: no provider/network work inside Room transactions. */
    private suspend fun signalVerifiedAssociation(
        libraryId: String, creditKey: String, associationId: String,
        enteredRoot: org.michimusic.data.repository.MusicRootStamp?,
        mayCaptureBindingProof: Boolean,
    ) {
        // A->B->A can have the same sourceId. Never trust a postcommit root lookup
        // alone. Re-reading the persistent generation detects either switch.
        if (enteredRoot != rootStampProvider()) return
        try { afterVerifiedCommit(libraryId, creditKey, associationId, enteredRoot, mayCaptureBindingProof) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { /* semantic Room commit has already succeeded */ }
    }

    suspend fun confirmNewIdentity(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        mbid: String,
    ): PersistedArtistProfile {
        val enteredRoot = rootStampProvider()
        val committed = database.withTransaction {
        val (creditKey, associationId) = requireNotNull(
            scopedArtistCreditKey(libraryId, credit, albumIds),
        ) { "No se puede confirmar una identidad sin biblioteca y álbumes concretos" }
        val canonicalMbid = requireNotNull(canonicalArtistMbid(mbid)) { "MBID inválido" }
        require(canonicalMbid == mbid) { "MBID sin normalizar" }
        val visibleAlbums = albumIds.filter(String::isNotBlank).distinct().sorted()
        val existingBindings = dao.getAlbumCreditBindings(libraryId, creditKey, visibleAlbums)
        val conflicting = existingBindings.firstOrNull { binding ->
            val identity = dao.get(libraryId, creditKey, binding.associationId)
            identity == null || identity.confirmedMbid != canonicalMbid || binding.associationId != associationId
        }
        require(conflicting == null) {
            "Un álbum ya pertenece a otra asociación; usa sustitución explícita."
        }
        val existing = dao.get(libraryId, creditKey, associationId)
        require(existing == null || existing.confirmedMbid == canonicalMbid) {
            "La asociación ya pertenece a otro MBID; usa sustitución explícita."
        }
        val now = clock()
        val profile = existing?.let(::decodeIdentityProfile)
            ?: ArtistExternalProfile(mbid = canonicalMbid, name = credit.trim())
        val identity = existing ?: ArtistEnrichmentRecord(
            libraryId = libraryId,
            creditKey = creditKey,
            albumGroupKey = associationId,
            confirmedMbid = canonicalMbid,
            profileJson = json.encodeToString(profile),
            savedAtMs = now,
            staleAfterMs = Long.MAX_VALUE,
            source = "musicbrainz-manual-selection-pending",
            biographySourceUrl = null,
            portraitSourceUrl = null,
            portraitLicense = null,
            portraitLicenseUrl = null,
            portraitAttribution = null,
            albumIdsJson = json.encodeToString(visibleAlbums),
            membershipFingerprint = associationId,
        )
        dao.put(identity)
        dao.putDurableAssociation(
            DurableArtistAssociationRecord(
                libraryId = libraryId,
                creditKey = creditKey,
                associationId = associationId,
                identityAssociationId = associationId,
                createdAtMs = existing?.savedAtMs ?: now,
                updatedAtMs = now,
            ),
        )
        bindAlbumsLocked(
            libraryId = libraryId,
            creditKey = creditKey,
            albumIds = visibleAlbums,
            associationId = associationId,
            expectedMbid = canonicalMbid,
            evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_IDENTITY_CONFIRMATION,
            now = now,
        )
        decodePersisted(identity, recovered = false)
            ?: error("La identidad confirmada contiene un perfil inválido")
        }
        // This is the first explicit semantic binding; a profile refresh may provide
        // a QID later but cannot create source proof by itself.
        signalVerifiedAssociation(libraryId, normalizedCreditKey(credit),
            requireNotNull(committed.associationGroupKey), enteredRoot,
            mayCaptureBindingProof = true)
        return committed
    }

    override suspend fun bindAlbumsToAssociation(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationId: String,
        expectedMbid: String,
        evidenceType: ArtistMembershipEvidenceType,
    ): PersistedArtistProfile {
        val enteredRoot = rootStampProvider()
        val committed = database.withTransaction {
        val (creditKey, _) = requireNotNull(scopedArtistCreditKey(libraryId, credit, albumIds)) {
            "La vinculación requiere una biblioteca y álbumes concretos"
        }
        val canonicalMbid = requireNotNull(canonicalArtistMbid(expectedMbid)) { "MBID inválido" }
        require(canonicalMbid == expectedMbid)
        val identity = dao.get(libraryId, creditKey, associationId)
            ?: error("La asociación solicitada no existe")
        require(identity.confirmedMbid == canonicalMbid) {
            "La asociación cambió de identidad; vuelve a cargarla."
        }
        require(evidenceType != ArtistMembershipEvidenceType.LEGACY_EXPLICIT_CONTEXT) {
            "La evidencia legacy sólo puede crearla una migración."
        }
        bindAlbumsLocked(
            libraryId = libraryId,
            creditKey = creditKey,
            albumIds = albumIds.filter(String::isNotBlank).distinct().sorted(),
            associationId = associationId,
            expectedMbid = canonicalMbid,
            evidenceType = evidenceType,
            now = clock(),
        )
        requireNotNull(decodePersisted(identity, recovered = false))
        }
        signalVerifiedAssociation(libraryId, normalizedCreditKey(credit), associationId,
            enteredRoot, mayCaptureBindingProof = true)
        return committed
    }

    override suspend fun bindUnboundAlbumsToAssociation(
        libraryId: String,
        credit: String,
        visibleAlbumIds: List<String>,
        associationId: String,
        expectedMbid: String,
    ): PersistedArtistProfile {
        val enteredRoot = rootStampProvider()
        val committed = database.withTransaction {
        val (creditKey, _) = requireNotNull(scopedArtistCreditKey(libraryId, credit, visibleAlbumIds)) {
            "La vinculación requiere una biblioteca y álbumes concretos"
        }
        val mbid = requireNotNull(canonicalArtistMbid(expectedMbid)) { "MBID inválido" }
        require(mbid == expectedMbid) { "MBID sin normalizar" }
        val association = dao.getDurableAssociation(libraryId, creditKey, associationId)
            ?: error("La asociación durable no existe")
        val identity = dao.get(libraryId, creditKey, association.identityAssociationId)
            ?: error("La asociación perdió su identidad")
        require(identity.confirmedMbid == mbid) { "La asociación pertenece a otro MBID" }
        val visible = visibleAlbumIds.filter(String::isNotBlank).distinct().sorted()
        require(visible.isNotEmpty()) { "No hay álbumes locales válidos para confirmar." }
        val alreadyBound = dao.getAlbumCreditBindings(libraryId, creditKey, visible)
            .map { it.albumKey }.toSet()
        val unbound = visible.filterNot(alreadyBound::contains)
        require(unbound.isNotEmpty()) { "No hay álbumes sin vinculación en esta vista." }
        bindAlbumsLocked(
            libraryId = libraryId,
            creditKey = creditKey,
            albumIds = unbound,
            associationId = associationId,
            expectedMbid = mbid,
            evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING,
            now = clock(),
        )
        requireNotNull(decodePersisted(identity, recovered = false))
        }
        signalVerifiedAssociation(libraryId, normalizedCreditKey(credit), associationId,
            enteredRoot, mayCaptureBindingProof = true)
        return committed
    }

    /**
     * Explicitly renew an EXISTING album/credit association for the active root.
     * This is not automatic metadata enrichment and may not claim an unbound album.
     * The version change invalidates prior source receipts until new proof is issued.
     */
    override suspend fun reconfirmExistingAlbumBinding(
        libraryId: String, credit: String, albumId: String,
        associationId: String, expectedMbid: String,
    ): PersistedArtistProfile {
        val enteredRoot = rootStampProvider()
        val committed = database.withTransaction {
            require(albumId.isNotBlank()) { "Elige un álbum local para reconfirmarlo." }
            val (creditKey, _) = requireNotNull(
                scopedArtistCreditKey(libraryId, credit, listOf(albumId)),
            ) { "Se requiere una biblioteca concreta y un álbum visible." }
            val canonicalMbid = requireNotNull(canonicalArtistMbid(expectedMbid)) { "MBID inválido" }
            require(canonicalMbid == expectedMbid)
            val bound = dao.getAlbumCreditBinding(libraryId, albumId, creditKey)
                ?: error("El álbum no está vinculado; usa la confirmación de álbumes pendientes.")
            require(bound.associationId == associationId) {
                "El álbum pertenece a otra asociación. No se cambiará su identidad."
            }
            val association = dao.getDurableAssociation(libraryId, creditKey, associationId)
                ?: error("La asociación durable no existe.")
            val identity = dao.get(libraryId, creditKey, association.identityAssociationId)
                ?: error("La identidad asociada ya no existe.")
            require(identity.confirmedMbid == canonicalMbid) {
                "La identidad cambió. Vuelve a abrir la ficha del artista."
            }
            val now = clock()
            // Never backdate a semantic confirmation or fabricate a future receipt.
            // A same-millisecond second click can simply be repeated.
            require(now > bound.confirmedAtMs) {
                "La confirmación debe ser posterior a la anterior; inténtalo de nuevo."
            }
            bindAlbumsLocked(
                libraryId = libraryId,
                creditKey = creditKey,
                albumIds = listOf(albumId),
                associationId = associationId,
                expectedMbid = canonicalMbid,
                evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING,
                now = now,
            )
            requireNotNull(decodePersisted(identity, recovered = false))
        }
        signalVerifiedAssociation(libraryId, normalizedCreditKey(credit), associationId,
            enteredRoot, mayCaptureBindingProof = true)
        return committed
    }

    private suspend fun bindAlbumsLocked(
        libraryId: String,
        creditKey: String,
        albumIds: List<String>,
        associationId: String,
        expectedMbid: String,
        evidenceType: ArtistMembershipEvidenceType,
        now: Long,
    ) {
        val association = dao.getDurableAssociation(libraryId, creditKey, associationId)
            ?: error("La asociación durable no existe")
        val identity = dao.get(libraryId, creditKey, association.identityAssociationId)
            ?: error("La asociación perdió su identidad")
        require(identity.confirmedMbid == expectedMbid) { "La asociación pertenece a otro MBID" }
        albumIds.forEach { albumId ->
            val current = dao.getAlbumCreditBinding(libraryId, albumId, creditKey)
            require(current == null || current.associationId == associationId) {
                "El álbum ya pertenece a otra asociación; usa sustitución explícita."
            }
            dao.putAlbumCreditBinding(
                ArtistAlbumCreditBindingRecord(
                    libraryId = libraryId,
                    albumKey = albumId,
                    creditKey = creditKey,
                    associationId = associationId,
                    evidenceType = evidenceType.name,
                    // Explicit re-confirmation is a fresh semantic act. Preserving the
                    // original timestamp makes source proof permanently impossible
                    // for legacy bindings after a new root baseline has been observed.
                    confirmedAtMs = now,
                ),
            )
            dao.putMembershipEvidence(
                ArtistMembershipEvidenceRecord(
                    libraryId = libraryId,
                    albumKey = albumId,
                    creditKey = creditKey,
                    associationId = associationId,
                    evidenceType = evidenceType.name,
                    evidenceKey = albumId,
                    status = "CONFIRMED",
                    source = evidenceType.name,
                    observedAtMs = now,
                    confirmedAtMs = now,
                ),
            )
        }
    }

    override suspend fun replaceAlbumBindings(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        expectedCurrentAssociationId: String,
        replacementAssociationId: String,
        replacementMbid: String,
    ): PersistedArtistProfile = database.withTransaction {
        val visibleAlbums = albumIds.filter(String::isNotBlank).distinct().sorted()
        require(visibleAlbums.isNotEmpty()) { "La sustitución requiere álbumes concretos." }
        val creditKey = normalizedCreditKey(credit)
        val canonicalMbid = requireNotNull(canonicalArtistMbid(replacementMbid)) { "MBID inválido" }
        require(canonicalMbid == replacementMbid) { "MBID sin normalizar" }
        val replacement = dao.getDurableAssociation(
            libraryId, creditKey, replacementAssociationId,
        ) ?: error("La asociación de reemplazo no existe.")
        val identity = dao.get(libraryId, creditKey, replacement.identityAssociationId)
            ?: error("La asociación de reemplazo perdió su identidad.")
        require(identity.confirmedMbid == canonicalMbid) {
            "La asociación de reemplazo pertenece a otro MBID."
        }
        visibleAlbums.forEach { albumId ->
            val current = dao.getAlbumCreditBinding(libraryId, albumId, creditKey)
                ?: error("El álbum no tiene una vinculación que sustituir.")
            require(current.associationId == expectedCurrentAssociationId) {
                "La vinculación cambió; vuelve a cargar antes de sustituirla."
            }
        }
        val now = clock()
        visibleAlbums.forEach { albumId ->
            dao.supersedeConfirmedMembershipEvidence(
                libraryId, albumId, creditKey, expectedCurrentAssociationId,
            )
            dao.putAlbumCreditBinding(
                ArtistAlbumCreditBindingRecord(
                    libraryId = libraryId,
                    albumKey = albumId,
                    creditKey = creditKey,
                    associationId = replacementAssociationId,
                    evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_REPLACEMENT.name,
                    confirmedAtMs = now,
                ),
            )
            dao.putMembershipEvidence(
                ArtistMembershipEvidenceRecord(
                    libraryId = libraryId,
                    albumKey = albumId,
                    creditKey = creditKey,
                    associationId = replacementAssociationId,
                    evidenceType = ArtistMembershipEvidenceType.USER_EXPLICIT_REPLACEMENT.name,
                    evidenceKey = albumId,
                    status = "CONFIRMED",
                    source = ArtistMembershipEvidenceType.USER_EXPLICIT_REPLACEMENT.name,
                    observedAtMs = now,
                    confirmedAtMs = now,
                ),
            )
        }
        dao.getAssociationResolutionsForCredit(libraryId, creditKey).forEach { resolution ->
            val contextAlbums = decodeAlbumIds(resolution.contextAlbumKeysJson)
            val affected = contextAlbums.any(visibleAlbums::contains) ||
                (resolution.contextAlbumKeysJson == null &&
                    resolution.chosenAlbumGroupKey == expectedCurrentAssociationId)
            if (affected) {
                dao.deleteAssociationResolution(
                    libraryId, creditKey, resolution.membershipFingerprint,
                )
            }
        }
        requireNotNull(decodePersisted(identity, recovered = false))
    }

    override suspend fun confirmReviewedVariantIdentity(
        libraryId: String, creditKey: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long, mbid: String,
    ): PersistedArtistProfile = confirmReviewedIdentityLocked(libraryId, creditKey, albumIds,
        expectedRootSource, expectedRootEpoch, mbid, individual = false)

    override suspend fun confirmReviewedIndividualIdentity(
        libraryId: String, creditKey: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long, mbid: String,
    ): PersistedArtistProfile = confirmReviewedIdentityLocked(libraryId, creditKey, albumIds,
        expectedRootSource, expectedRootEpoch, mbid, individual = true)

    override suspend fun confirmContextIdentity(scope: ArtistProfileScope, root: String, epoch: Long): PersistedArtistProfile =
        confirmReviewedIdentityLocked(scope.libraryId, normalizedCreditKey(scope.credit), scope.albumIds,
            root, epoch, requireNotNull(scope.expectedMbid), individual = true, contextual = true)

    private suspend fun confirmReviewedIdentityLocked(
        libraryId: String, creditKey: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long, mbid: String, individual: Boolean, contextual: Boolean = false,
    ): PersistedArtistProfile {
        require(creditKey == normalizedCreditKey(creditKey) && (contextual || creditKey.all { it.code in 32..126 }))
        // Different coroutine authority for a new single-credit identity and a variant union.
        suspend fun checkTarget() {
            if (contextual) requireArtistContextIdentityCommitTarget(libraryId, creditKey, albumIds, expectedRootSource, expectedRootEpoch, mbid)
            else if (individual) requireArtistIndividualCommitTarget(libraryId, creditKey, albumIds, expectedRootSource, expectedRootEpoch, mbid)
            else requireArtistVariantCommitTarget(libraryId, creditKey, albumIds, expectedRootSource, expectedRootEpoch, mbid)
        }
        checkTarget()
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            suspend fun checkRoot() {
                checkTarget()
                val root = rootStampProvider()
                check(root != null && root.sourceId == expectedRootSource && root.epoch == expectedRootEpoch)
            }
            checkRoot()
            database.withTransaction {
                checkRoot()
                val (_, groupKey) = requireNotNull(scopedArtistCreditKey(libraryId, creditKey, albumIds))
                val identities = dao.getAllForCredit(libraryId, creditKey)
                val associations = dao.getDurableAssociationsForCredit(libraryId, creditKey)
                val snapshots = associations.map { a ->
                    val identity = identities.singleOrNull { it.albumGroupKey == a.identityAssociationId }
                        ?: error("Asociación sin identidad")
                    ArtistVariantBindingSnapshot(identity.albumGroupKey, a.associationId, identity.confirmedMbid,
                        dao.bindingsForAssociation(libraryId, creditKey, a.associationId).map { it.albumKey })
                }
                val direct = dao.getAlbumCreditBindings(libraryId, creditKey, albumIds).map { it.albumKey to it.associationId }
                val hasResolution = dao.getAssociationResolutionsForCredit(libraryId, creditKey).isNotEmpty()
                val decision = if (contextual) {
                    if (artistContextIdentityCreationAllowed(albumIds, mbid, identities.isNotEmpty(), associations.isNotEmpty(),
                            dao.hasAlbumCreditBindingsForCredit(libraryId, creditKey), hasResolution)) ArtistVariantBindingDecision.Create
                    else ArtistVariantBindingDecision.Blocked
                } else if (individual) artistIndividualBindingDecision(albumIds, mbid,
                    identities.map { it.albumGroupKey }, snapshots,
                    dao.hasAlbumCreditBindingsForCredit(libraryId, creditKey), hasResolution)
                else artistVariantBindingDecision(albumIds, mbid, identities.map { it.albumGroupKey }, snapshots,
                    direct, hasResolution)
                val now = clock()
                checkRoot()
                val identity = when (decision) {
                    ArtistVariantBindingDecision.Blocked -> error("La clave artística tiene asociaciones incompatibles; revisa las fichas")
                    ArtistVariantBindingDecision.Create -> {
                        val created = ArtistEnrichmentRecord(
                            libraryId = libraryId, creditKey = creditKey, albumGroupKey = groupKey,
                            confirmedMbid = mbid,
                            profileJson = json.encodeToString(ArtistExternalProfile(mbid = mbid, name = creditKey)),
                            savedAtMs = now, staleAfterMs = Long.MAX_VALUE, source = "musicbrainz-manual-selection-pending",
                            biographySourceUrl = null, portraitSourceUrl = null, portraitLicense = null,
                            portraitLicenseUrl = null, portraitAttribution = null,
                            albumIdsJson = json.encodeToString(albumIds.sorted()), membershipFingerprint = groupKey,
                        )
                        dao.put(created)
                        dao.putDurableAssociation(DurableArtistAssociationRecord(libraryId, creditKey, groupKey, groupKey, now, now))
                        bindAlbumsLocked(libraryId, creditKey, albumIds.sorted(), groupKey, mbid,
                            ArtistMembershipEvidenceType.USER_EXPLICIT_IDENTITY_CONFIRMATION, now)
                        created
                    }
                    is ArtistVariantBindingDecision.Attach -> {
                        check(!individual) // A03 may create only; it cannot attach or replace.
                        val association = associations.single { it.associationId == decision.associationId }
                        val existing = identities.single { it.albumGroupKey == association.identityAssociationId }
                        // Never re-confirm or replace already bound albums; keep their evidence and art.
                        if (decision.missing.isNotEmpty()) bindAlbumsLocked(libraryId, creditKey, decision.missing,
                            association.associationId, mbid, ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING, now)
                        existing
                    }
                }
                checkRoot()
                requireNotNull(decodePersisted(identity, recovered = false))
            }
        }
        // No post-commit scheduler signal: consent here is for identity only.
    }

    override suspend fun readContextProfile(scope: ArtistProfileScope): ArtistContextProfileSnapshot? =
        database.withTransaction { readContextProfileLocked(scope) }

    /** Read in the artist DB transaction. Reuse the direct/exact-view checks, then keep
     * the full persisted rows (including timestamps and provenance) for the later CAS. */
    private suspend fun readContextProfileLocked(scope: ArtistProfileScope): ArtistContextProfileSnapshot? {
        val saved = loadConfirmedDirectPresentation(scope, checkExactResolutions = true) ?: return null
        val creditKey = normalizedCreditKey(scope.credit)
        val bindings = dao.getAlbumCreditBindings(scope.libraryId, creditKey, scope.albumIds).sortedBy { it.albumKey }
        val durableId = bindings.map { it.associationId }.distinct().singleOrNull() ?: return null
        if (!artistBatchDirectBindingsMatch(scope.albumIds, bindings.map { it.albumKey to it.associationId }, durableId)) return null
        val association = dao.getDurableAssociation(scope.libraryId, creditKey, durableId) ?: return null
        val identity = dao.get(scope.libraryId, creditKey, association.identityAssociationId) ?: return null
        if (identity.albumGroupKey != saved.associationGroupKey || identity.confirmedMbid != scope.expectedMbid) return null
        val fingerprints = (scope.albumIds.map { albumMembershipFingerprint(listOf(it)) } +
            albumMembershipFingerprint(scope.albumIds)).filterNotNull().distinct()
        if (fingerprints.isEmpty() || fingerprints.size > 513) return null
        val resolutions = dao.getAssociationResolutionsForMemberships(scope.libraryId, creditKey, fingerprints)
            .sortedBy { it.membershipFingerprint }
        if (!artistBatchExactResolutionsMatch(fingerprints, resolutions.map {
                Triple(it.membershipFingerprint, it.chosenAlbumGroupKey, it.chosenMbid)
            }, durableId, identity.albumGroupKey, identity.confirmedMbid)) return null
        return ArtistContextProfileSnapshot(saved, identity, association, bindings, resolutions)
    }

    override suspend fun commitContextProfile(scope: ArtistProfileScope, root: String, epoch: Long,
        expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot =
        commitExactProfileSnapshot(scope, root, epoch, expected, replacement, ArtistBatchCommitPurpose.CONTEXT_PROFILE)

    override suspend fun commitBatchProfileSnapshot(scope: ArtistProfileScope, root: String, epoch: Long,
        expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile): ArtistContextProfileSnapshot =
        commitExactProfileSnapshot(scope, root, epoch, expected, replacement, ArtistBatchCommitPurpose.PROFILE)

    private suspend fun commitExactProfileSnapshot(scope: ArtistProfileScope, root: String, epoch: Long,
        expected: ArtistContextProfileSnapshot, replacement: ArtistExternalProfile,
        purpose: ArtistBatchCommitPurpose): ArtistContextProfileSnapshot {
        suspend fun checkRoot() {
            requireArtistBatchCommitTarget(purpose,
                scope.libraryId, scope.credit, scope.albumIds, root, epoch)
            val stamp = rootStampProvider()
            check(stamp != null && stamp.sourceId == root && stamp.epoch == epoch) {
                "La raíz musical cambió antes de guardar el perfil"
            }
        }
        checkRoot()
        require(scope.expectedMbid == replacement.mbid && artistBatchProfileCommitAllowed(
            scope.libraryId, scope.credit, scope.albumIds, expected.saved, replacement))
        require(artistExactProfileReplacementAllowed(expected.saved.profile, replacement)) {
            "El proveedor no entregó un perfil concluyente. Se conserva el perfil anterior."
        }
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            checkRoot()
            database.withTransaction {
                checkRoot()
                val before = readContextProfileLocked(scope) ?: error("La asociación dejó de ser verificable")
                check(before == expected) { "La asociación o el perfil cambió durante la consulta." }
                checkRoot()
                persistProfile(before.identity, replacement)
                if (artistProfileReplacementPartial(replacement)) {
                    // Same transaction: preserve the prior expiry or make it stale now.
                    // The newly written successful field is durable, not a fully fresh profile.
                    val written = dao.get(scope.libraryId, before.identity.creditKey, before.identity.albumGroupKey)
                        ?: error("No se pudo releer el perfil parcial")
                    dao.put(written.copy(staleAfterMs = minOf(before.identity.staleAfterMs, written.savedAtMs)))
                }
                val committed = readContextProfileLocked(scope) ?: error("No se pudo leer el perfil guardado")
                check(artistContextProfileReadbackMatches(before, committed, committed, replacement))
                checkRoot()
                committed
            }
        }
        // No scheduling, file operations or provider callbacks under the catalogue lease.
    }

    override suspend fun readContextMembership(request: ArtistContextMembershipRequest): ArtistContextMembershipSnapshot? =
        database.withTransaction { readContextMembershipLocked(request) }

    private suspend fun readContextMembershipLocked(r: ArtistContextMembershipRequest): ArtistContextMembershipSnapshot? {
        if (!artistContextMembershipRequestValid(r)) return null
        val key = normalizedCreditKey(r.credit)
        val association = dao.getDurableAssociation(r.libraryId, key, r.associationId) ?: return null
        val identity = dao.get(r.libraryId, key, association.identityAssociationId) ?: return null
        if (decodePersisted(identity, recovered = false) == null) return null
        val bindings = dao.getAlbumCreditBindings(r.libraryId, key, r.visibleAlbums).sortedBy { it.albumKey }
        val fingerprints = (r.visibleAlbums.map { albumMembershipFingerprint(listOf(it)) } +
            albumMembershipFingerprint(r.visibleAlbums) + albumMembershipFingerprint(r.selectedAlbums)).filterNotNull().distinct()
        if (fingerprints.isEmpty() || fingerprints.size > 514) return null
        val resolutions = dao.getAssociationResolutionsForMemberships(r.libraryId, key, fingerprints).sortedBy { it.membershipFingerprint }
        return ArtistContextMembershipSnapshot(identity, association, bindings, resolutions)
            .takeIf { artistContextMembershipSnapshotValid(r, it) }
    }

    override suspend fun commitContextMembership(request: ArtistContextMembershipRequest, root: String, epoch: Long,
        expected: ArtistContextMembershipSnapshot): ArtistContextMembershipResult {
        val r = request
        suspend fun checkRoot() {
            requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_MEMBERSHIP, r.libraryId, r.credit, r.visibleAlbums, root, epoch)
            val stamp = rootStampProvider()
            check(stamp != null && stamp.sourceId == root && stamp.epoch == epoch) { "La raíz musical cambió." }
        }
        checkRoot()
        check(artistContextMembershipBeforeAllowed(r, expected))
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            checkRoot()
            database.withTransaction {
                checkRoot()
                val before = readContextMembershipLocked(r) ?: error("La asociación dejó de ser verificable.")
                check(before == expected) { "Las pertenencias cambiaron antes del commit." }
                val now = clock()
                check(now >= 0 && before.bindings.filter { it.albumKey in r.selectedAlbums }.all { now > it.confirmedAtMs })
                checkRoot()
                bindAlbumsLocked(r.libraryId, normalizedCreditKey(r.credit), r.selectedAlbums.sorted(), r.associationId,
                    r.mbid, ArtistMembershipEvidenceType.USER_EXPLICIT_BINDING, now)
                val after = readContextMembershipLocked(r) ?: error("No se pudo leer la vinculación guardada.")
                check(artistContextMembershipAfterAllowed(r, before, after))
                val remaining = r.visibleAlbums.filterNot { album -> after.bindings.any { it.albumKey == album } }.sorted()
                val saved = requireNotNull(decodePersisted(after.identity, recovered = remaining.isNotEmpty(), unboundAlbumIds = remaining))
                checkRoot()
                ArtistContextMembershipResult(after, saved)
            }
        }
        // No scheduling, source-proof capture, provider calls or file operations under the lease.
    }

    override suspend fun readContextAssociation(request: ArtistContextAssociationRequest): ArtistContextAssociationSnapshot? =
        database.withTransaction { readContextAssociationLocked(request) }

    private suspend fun readContextAssociationLocked(r: ArtistContextAssociationRequest): ArtistContextAssociationSnapshot? {
        if (!artistContextAssociationRequestValid(r)) return null
        val key = normalizedCreditKey(r.credit)
        val bindings = dao.getAlbumCreditBindings(r.libraryId, key, r.visibleAlbums).sortedBy { it.albumKey }
        val ids = (bindings.map { it.associationId } + listOfNotNull(r.sourceId, r.targetId)).distinct().sorted()
        if (ids.size !in 1..32) return null
        val identities = linkedMapOf<String, ArtistContextAssociationRows>()
        for (id in ids) {
            val association = dao.getDurableAssociation(r.libraryId, key, id) ?: return null
            val identity = dao.get(r.libraryId, key, association.identityAssociationId) ?: return null
            if (decodePersisted(identity, recovered = false) == null) return null
            identities[id] = ArtistContextAssociationRows(association, identity)
        }
        // Read a sentinel extra row, never truncate and treat the prefix as full evidence.
        val rows = dao.getBoundedAssociationResolutionsForCredit(r.libraryId, key, ARTIST_CONTEXT_DECISION_LIMIT + 1)
        if (rows.size > ARTIST_CONTEXT_DECISION_LIMIT) return null
        val decisions = rows.map { row ->
            // Legacy or malformed scope is negative evidence; do not silently delete it.
            val raw = row.contextAlbumKeysJson ?: return null
            if (raw.length > 262144) return null
            val albums = decodeAlbumIds(raw)
            ArtistContextExactDecision(row, albums)
        }
        return ArtistContextAssociationSnapshot(identities, bindings, decisions)
            .takeIf { artistContextAssociationSnapshotValid(r, it) }
    }

    override suspend fun commitContextAssociation(request: ArtistContextAssociationRequest, root: String, epoch: Long,
        expected: ArtistContextAssociationSnapshot): ArtistContextAssociationResult {
        val r = request
        suspend fun checkRoot() {
            requireArtistBatchCommitTarget(r.purpose(), r.libraryId, r.credit, r.visibleAlbums, root, epoch)
            val stamp = rootStampProvider()
            check(stamp != null && stamp.sourceId == root && stamp.epoch == epoch) { "La raíz musical cambió." }
        }
        checkRoot()
        check(artistContextAssociationBeforeAllowed(r, expected))
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            checkRoot()
            database.withTransaction {
                checkRoot()
                val before = readContextAssociationLocked(r) ?: error("Asociación no verificable.")
                check(before == expected) { "La evidencia de asociaciones cambió antes del commit." }
                val key = normalizedCreditKey(r.credit)
                val now = clock()
                check(now >= 0)
                when (r.mode) {
                    ArtistContextAssociationMode.REPLACE -> {
                        val source = requireNotNull(r.sourceId)
                        check(before.bindings.filter { it.albumKey in r.selectedAlbums }.all { now > it.confirmedAtMs })
                        checkRoot()
                        for (album in r.selectedAlbums.sorted()) {
                            dao.supersedeConfirmedMembershipEvidence(r.libraryId, album, key, source)
                            val evidence = ArtistMembershipEvidenceType.USER_EXPLICIT_REPLACEMENT.name
                            dao.putAlbumCreditBinding(ArtistAlbumCreditBindingRecord(
                                libraryId = r.libraryId, albumKey = album, creditKey = key, associationId = r.targetId,
                                evidenceType = evidence, confirmedAtMs = now))
                            dao.putMembershipEvidence(ArtistMembershipEvidenceRecord(
                                libraryId = r.libraryId, albumKey = album, creditKey = key, associationId = r.targetId,
                                evidenceType = evidence, evidenceKey = album, status = "CONFIRMED", source = evidence,
                                observedAtMs = now, confirmedAtMs = now))
                        }
                        val selected = r.selectedAlbums.toSet()
                        before.decisions.filter { d -> d.albums.any { it in selected } }.forEach { d ->
                            dao.deleteAssociationResolution(r.libraryId, key, d.row.membershipFingerprint)
                        }
                    }
                    ArtistContextAssociationMode.RESOLVE_VIEW -> {
                        val fingerprint = requireNotNull(albumMembershipFingerprint(r.visibleAlbums))
                        check(fingerprint == artistContextAssociationFingerprint(r.visibleAlbums))
                        check(before.decisions.filter { it.row.membershipFingerprint == fingerprint }.all { now > it.row.confirmedAtMs })
                        checkRoot()
                        dao.putAssociationResolution(ArtistAssociationResolutionRecord(
                            libraryId = r.libraryId, creditKey = key, membershipFingerprint = fingerprint,
                            chosenAlbumGroupKey = r.targetId, chosenMbid = r.targetMbid, evidence = "USER_EXPLICIT_CHOICE",
                            confirmedAtMs = now, contextAlbumKeysJson = json.encodeToString(r.visibleAlbums.sorted())))
                    }
                }
                val after = readContextAssociationLocked(r) ?: error("No se pudo leer el resultado.")
                check(artistContextAssociationAfterAllowed(r, before, after))
                // A view choice does not bind foreign albums or grant profile/artwork permission.
                val mixed = after.bindings.any { it.associationId != r.targetId }
                val saved = requireNotNull(decodePersisted(after.identities.getValue(r.targetId).identity, recovered = mixed))
                checkRoot()
                ArtistContextAssociationResult(after, saved)
            }
        }
        // No scheduling, source proof, provider calls, artwork or file deletion under this lease.
    }

    override suspend fun readContextDeletion(request: ArtistContextDeleteRequest): ArtistContextDeleteSnapshot? =
        database.withTransaction { readContextDeletionLocked(request) }

    private suspend fun readContextDeletionLocked(r: ArtistContextDeleteRequest): ArtistContextDeleteSnapshot? {
        if (!artistContextDeleteRequestValid(r)) return null
        val key = normalizedCreditKey(r.credit)
        val associations = dao.getContextDeleteAssociations(r.libraryId, key, ARTIST_CONTEXT_DELETE_ASSOCIATION_LIMIT + 1)
        if (associations.size > ARTIST_CONTEXT_DELETE_ASSOCIATION_LIMIT) return null
        val identity = dao.get(r.libraryId, key, r.associationId)
        if (identity != null && decodePersisted(identity, recovered = false) == null) return null
        val owned = dao.getContextDeleteBindings(r.libraryId, key, r.associationId, 513)
        if (owned.size > 512) return null
        val visible = dao.getAlbumCreditBindings(r.libraryId, key, r.albums).sortedBy { it.albumKey }
        val rows = dao.getBoundedAssociationResolutionsForCredit(r.libraryId, key, ARTIST_CONTEXT_DECISION_LIMIT + 1)
        if (rows.size > ARTIST_CONTEXT_DECISION_LIMIT) return null
        val decisions = rows.map { row ->
            val raw = row.contextAlbumKeysJson ?: return null
            if (raw.length > 262144) return null
            ArtistContextExactDecision(row, decodeAlbumIds(raw))
        }
        // Include foreign MBIDs and orphan links; the policy rejects inconsistent evidence.
        val selections = dao.getContextDeleteSelections(r.libraryId, key, r.associationId)
        val links = dao.getContextDeleteLinks(r.libraryId, key, r.associationId)
        if (selections.size > 2 || links.size > 2) return null
        val assets = (selections.map { it.assetId } + links.map { it.assetId }).distinct().sorted().map { id ->
            dao.getArtworkAsset(id) ?: return null
        }
        return ArtistContextDeleteSnapshot(identity, associations, visible, owned, decisions, selections, links, assets)
    }

    override suspend fun readContextDeletionResult(request: ArtistContextDeleteRequest, cleanupId: String): ArtistContextDeleteResult? =
        database.withTransaction {
            val snapshot = readContextDeletionLocked(request) ?: return@withTransaction null
            ArtistContextDeleteResult(snapshot, cleanupId, dao.getContextDeleteJournal(cleanupId))
        }

    override suspend fun requestContextDeletionCleanup() {
        // Scheduling is expressly outside the catalogue transaction and the artwork gate.
        check(kotlinx.coroutines.currentCoroutineContext()[ArtistBatchCommitAuthority] == null)
        afterDeletionCommitted()
    }

    override suspend fun commitContextDeletion(request: ArtistContextDeleteRequest, root: String, epoch: Long,
        expected: ArtistContextDeleteSnapshot): ArtistContextDeleteResult {
        val r = request
        suspend fun checkRoot() {
            requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.CONTEXT_DELETE, r.libraryId, r.credit, r.albums, root, epoch)
            val stamp = rootStampProvider()
            check(stamp != null && stamp.sourceId == root && stamp.epoch == epoch) { "La raíz musical cambió." }
        }
        checkRoot()
        check(artistContextDeleteBeforeAllowed(r, expected))
        return org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            checkRoot()
            database.withTransaction {
                checkRoot()
                val before = readContextDeletionLocked(r) ?: error("La asociación dejó de ser verificable.")
                check(before == expected) { "Cambió el alcance del borrado. Vuelve a confirmar." }
                val key = normalizedCreditKey(r.credit)
                val cleanupId = java.util.UUID.randomUUID().toString()
                val now = clock()
                check(now >= 0)
                checkRoot()
                // The exact asset set is journalled before removing any reference.
                // Never delete physical bytes or shared global assets in this transaction.
                for (asset in before.assets) {
                    check(dao.insertArtworkCleanup(ArtistArtworkCleanupRecord(
                        cleanupId = cleanupId, libraryId = r.libraryId, creditKey = key,
                        associationId = r.associationId, assetId = asset.assetId,
                        localRelativePath = asset.localRelativePath, sha256 = asset.sha256,
                        createdAtMs = now, state = "PENDING")) != -1L)
                }
                dao.clearArtworkSelections(r.libraryId, key, r.associationId, r.mbid)
                dao.clearArtworkLinks(r.libraryId, key, r.associationId, r.mbid)
                dao.deleteAutoArtworkForAssociation(r.libraryId, key, r.associationId)
                dao.deleteSourceBindingProofsForAssociation(r.libraryId, key, r.associationId)
                before.decisions.filter { artistContextDeleteAffected(r, it) }.forEach { decision ->
                    dao.deleteAssociationResolution(r.libraryId, key, decision.row.membershipFingerprint)
                }
                check(dao.deleteDurableAssociation(r.libraryId, key, r.associationId) == 1)
                val sharedIdentity = before.associations.any { it.associationId != r.associationId && it.identityAssociationId == r.associationId }
                if (!sharedIdentity) check(dao.delete(r.libraryId, key, r.associationId) == 1)
                dao.bumpArtworkRevision(r.libraryId, now)
                val after = readContextDeletionLocked(r) ?: error("No se pudo verificar el borrado.")
                val result = ArtistContextDeleteResult(after, cleanupId, dao.getContextDeleteJournal(cleanupId))
                check(artistContextDeleteAfterAllowed(r, before, result, requirePending = true))
                // No change to global asset rows, even if a sibling library uses the same bytes.
                check(before.assets.all { dao.getArtworkAsset(it.assetId) == it })
                checkRoot()
                result
            }
        }
    }

    override suspend fun refreshConfirmedBatchProfile(
        libraryId: String, credit: String, albumIds: List<String>,
        expectedRootSource: String, expectedRootEpoch: Long,
        expected: PersistedArtistProfile, replacement: ArtistExternalProfile,
    ) {
        requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.PROFILE, libraryId, credit, albumIds, expectedRootSource, expectedRootEpoch)
        require(artistBatchProfileCommitAllowed(libraryId, credit, albumIds, expected, replacement))
        val associationId = requireNotNull(expected.associationGroupKey)
        // Serialize confirmed SAF root changes with the short Room commit. No HTTP or
        // callbacks under the gate. This is not a transaction over the separate music DB.
        org.michimusic.mobile.artist.artwork.ArtistArtworkWriteGate.guarding {
            suspend fun checkRoot() {
                requireArtistBatchCommitTarget(ArtistBatchCommitPurpose.PROFILE, libraryId, credit, albumIds, expectedRootSource, expectedRootEpoch)
                val root = rootStampProvider()
                check(root != null && root.sourceId == expectedRootSource && root.epoch == expectedRootEpoch) {
                    "La raíz musical cambió antes de guardar el perfil"
                }
            }
            checkRoot()
            database.withTransaction {
                checkRoot()
                val creditKey = normalizedCreditKey(credit)
                val bindings = dao.getAlbumCreditBindings(libraryId, creditKey, albumIds)
                // Direct binding authority: exact-view resolution cannot override this check.
                val durableId = bindings.map { it.associationId }.distinct().singleOrNull()
                    ?: error("Los álbumes ya no comparten una asociación")
                check(artistBatchDirectBindingsMatch(albumIds, bindings.map { it.albumKey to it.associationId }, durableId))
                val association = dao.getDurableAssociation(libraryId, creditKey, durableId)
                    ?: error("La asociación dejó de existir")
                check(association.identityAssociationId == associationId)
                val existing = dao.get(libraryId, creditKey, associationId)
                    ?: error("El perfil dejó de existir")
                check(decodePersisted(existing, recovered = false) == expected) {
                    "El perfil cambió durante la consulta; vuelve a comprobarlo"
                }
                checkRoot()
                persistProfile(existing, replacement)
                checkRoot()
            }
        }
        // Deliberately no auto-backfill signal: the foreground session owns provider consent.
    }

    override suspend fun refreshProfile(
        libraryId: String,
        credit: String,
        associationId: String,
        profile: ArtistExternalProfile,
    ) {
        val enteredRoot = rootStampProvider()
        database.withTransaction {
            val creditKey = normalizedCreditKey(credit)
            val existing = dao.get(libraryId, creditKey, associationId)
                ?: error("La asociación solicitada no existe")
            persistProfile(existing, profile)
        }
        // A profile may acquire its verified QID after the identity was saved. Notify
        // every CONFIRMED association for this identity, never an unbound credit/name.
        if (!profile.wikidataQid.isNullOrBlank()) {
            val creditKey = normalizedCreditKey(credit)
            dao.getDurableAssociationsForCredit(libraryId, creditKey)
                .filter { it.identityAssociationId == associationId }
                .take(32)
                .forEach { signalVerifiedAssociation(libraryId, creditKey, it.associationId,
                    enteredRoot, mayCaptureBindingProof = false) }
        }
    }

    override suspend fun saveIdentity(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        mbid: String,
        associationGroupKey: String?,
    ): PersistedArtistProfile {
        if (associationGroupKey == null) {
            return confirmNewIdentity(libraryId, credit, albumIds, mbid)
        }
        return database.withTransaction {
            require(scopedArtistCreditKey(libraryId, credit, albumIds) != null) {
                "No se puede reutilizar una asociación sin contexto local concreto"
            }
            val creditKey = normalizedCreditKey(credit)
            val canonicalMbid = requireNotNull(canonicalArtistMbid(mbid)) { "MBID inválido" }
            require(canonicalMbid == mbid) { "MBID sin normalizar" }
            val association = dao.getDurableAssociation(libraryId, creditKey, associationGroupKey)
                ?: error("La asociación histórica solicitada no existe.")
            val identity = dao.get(libraryId, creditKey, association.identityAssociationId)
                ?: error("La asociación perdió su identidad.")
            require(identity.confirmedMbid == canonicalMbid) {
                "La asociación ya pertenece a otro MBID; usa sustitución explícita."
            }
            requireNotNull(decodePersisted(identity, recovered = false))
        }
    }

    override suspend fun load(libraryId: String, credit: String, albumIds: List<String>): PersistedArtistProfile? {
        val (creditKey, groupKey) = scopedArtistCreditKey(libraryId, credit, albumIds) ?: return null
        val visibleAlbums = albumIds.filter(String::isNotBlank).distinct()
        val bindings = dao.getAlbumCreditBindings(libraryId, creditKey, visibleAlbums)
        val associationIds = bindings.map { it.associationId }.distinct()
        val boundAlbums = bindings.map { it.albumKey }.toSet()
        val pendingAlbums = visibleAlbums.filterNot(boundAlbums::contains).sorted()
        val explicit = resolvedAssociationForMembership(
            libraryId, creditKey, groupKey, associationIds.toSet(),
        )
        // Choosing a profile for this exact mixed view does not assign every
        // unbound album-credit component to that artist.
        val allVisibleBound = pendingAlbums.isEmpty()
        if (explicit != null) return decodePersisted(
            explicit, recovered = !allVisibleBound, unboundAlbumIds = pendingAlbums,
        )
        if (associationIds.size > 1) throw ArtistAssociationAmbiguousException()
        val associationId = associationIds.singleOrNull() ?: return null
        val association = dao.getDurableAssociation(libraryId, creditKey, associationId)
            ?: throw ArtistAssociationAmbiguousException()
        val record = dao.get(libraryId, creditKey, association.identityAssociationId)
            ?: throw ArtistAssociationAmbiguousException()
        if (canonicalArtistMbid(record.confirmedMbid) != record.confirmedMbid) return null
        return decodePersisted(
            record, recovered = !allVisibleBound, unboundAlbumIds = pendingAlbums,
        )
    }

    private fun normalizedCreditKey(credit: String): String = credit.trim().lowercase(Locale.ROOT)
        .takeIf(String::isNotBlank)
        ?: throw IllegalArgumentException("Crédito artístico vacío")

    private fun decodeIdentityProfile(record: ArtistEnrichmentRecord): ArtistExternalProfile? = try {
        json.decodeFromString<ArtistExternalProfile>(record.profileJson)
            .takeIf { canonicalArtistMbid(it.mbid) == record.confirmedMbid }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun decodePersisted(
        record: ArtistEnrichmentRecord,
        recovered: Boolean,
        unboundAlbumIds: List<String> = emptyList(),
    ): PersistedArtistProfile? = try {
        val profile = json.decodeFromString<ArtistExternalProfile>(record.profileJson)
        if (canonicalArtistMbid(profile.mbid) != record.confirmedMbid ||
            (profile.portrait != null && !allowedCommonsPortrait(profile.portrait)) ||
            !allowedArtistBiography(profile.biography, profile.biographySourceUrl)) null
        else PersistedArtistProfile(
            profile = profile,
            stale = clock() >= record.staleAfterMs,
            associationGroupKey = record.albumGroupKey,
            needsConfirmation = recovered,
            unboundAlbumIds = unboundAlbumIds,
            profilePersisted = record.source != "musicbrainz-manual-selection-pending",
        )
    } catch (cancelled: CancellationException) {
            throw cancelled
    } catch (e: Exception) {
        // Corrupt or legacy profile data must never be displayed as verified,
        // but it is a cache failure rather than "this artist has no profile".
        throw IllegalStateException("Perfil de artista corrupto o ilegible", e)
    }

    /**
     * An explicit choice belongs only to the exact visible membership where the user made it.
     * It must never be propagated by overlap: that would turn a temporary combined view into
     * canonical ownership of another homonym's albums.
     */
    private suspend fun resolvedAssociationForMembership(
        libraryId: String,
        creditKey: String,
        membershipFingerprint: String,
        allowedAssociationIds: Set<String>,
    ): ArtistEnrichmentRecord? {
        val exact = dao.getAssociationResolution(libraryId, creditKey, membershipFingerprint)
            ?: return null
        if (exact.chosenAlbumGroupKey !in allowedAssociationIds) {
            throw ArtistAssociationAmbiguousException()
        }
        return dao.get(libraryId, creditKey, exact.chosenAlbumGroupKey)
            ?.takeIf { it.confirmedMbid == exact.chosenMbid }
            ?: throw ArtistAssociationAmbiguousException()
    }

    override suspend fun ambiguousAssociations(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
    ): List<ArtistAssociationCandidate> {
        val (creditKey, groupKey) = scopedArtistCreditKey(libraryId, credit, albumIds) ?: return emptyList()
        val associationIds = dao.getAlbumCreditBindings(
            libraryId, creditKey, albumIds.filter(String::isNotBlank).distinct(),
        ).map { it.associationId }.distinct()
        return associationIds.mapNotNull { associationId ->
            dao.get(libraryId, creditKey, associationId)
        }
            .takeIf { it.size > 1 }
            .orEmpty()
            .mapNotNull { record ->
                val profile = decodePersisted(record, recovered = false)?.profile ?: return@mapNotNull null
                ArtistAssociationCandidate(
                    associationGroupKey = record.albumGroupKey,
                    confirmedMbid = record.confirmedMbid,
                    displayName = profile.name,
                    albumIds = decodeAlbumIds(record.albumIdsJson),
                    source = record.source,
                    savedAtMs = record.savedAtMs,
                )
            }
    }

    override suspend fun resolveAssociation(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        chosenAssociationGroupKey: String,
        chosenMbid: String,
    ): PersistedArtistProfile = database.withTransaction {
        val (creditKey, groupKey) = requireNotNull(scopedArtistCreditKey(libraryId, credit, albumIds)) {
            "La resolución requiere una biblioteca y crédito locales concretos"
        }
        val canonical = requireNotNull(canonicalArtistMbid(chosenMbid)) { "MBID inválido" }
        require(canonical == chosenMbid) { "MBID sin normalizar" }
        val candidates = dao.getAlbumCreditBindings(
            libraryId, creditKey, albumIds.filter(String::isNotBlank).distinct(),
        ).map { it.associationId }.distinct().mapNotNull { associationId ->
            dao.get(libraryId, creditKey, associationId)
        }
        require(candidates.size > 1) { "La ambigüedad ya no existe; vuelve a cargar las alternativas." }
        val selected = candidates.singleOrNull {
            it.albumGroupKey == chosenAssociationGroupKey && it.confirmedMbid == canonical
        } ?: throw IllegalStateException("La asociación elegida ya no existe o cambió de identidad.")
        dao.putAssociationResolution(
            ArtistAssociationResolutionRecord(
                libraryId = libraryId,
                creditKey = creditKey,
                membershipFingerprint = groupKey,
                chosenAlbumGroupKey = selected.albumGroupKey,
                chosenMbid = selected.confirmedMbid,
                evidence = "USER_EXPLICIT_CHOICE",
                confirmedAtMs = clock(),
                contextAlbumKeysJson = json.encodeToString(
                    albumIds.filter(String::isNotBlank).distinct().sorted(),
                ),
            ),
        )
        requireNotNull(decodePersisted(selected, recovered = false)) {
            "La asociación elegida contiene un perfil inválido"
        }
    }

    private fun decodeAlbumIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            json.decodeFromString<List<String>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    override suspend fun save(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        profile: ArtistExternalProfile,
    ) = save(libraryId, credit, albumIds, profile, associationGroupKey = null)

    override suspend fun save(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        profile: ArtistExternalProfile,
        associationGroupKey: String?,
    ) {
        if (associationGroupKey == null) {
            val confirmed = confirmNewIdentity(libraryId, credit, albumIds, profile.mbid)
            refreshProfile(
                libraryId, credit, requireNotNull(confirmed.associationGroupKey), profile,
            )
            return
        }
        refreshProfile(libraryId, credit, associationGroupKey, profile)
    }

    private suspend fun persistProfile(
        existing: ArtistEnrichmentRecord,
        profile: ArtistExternalProfile,
    ) {
        val id = requireNotNull(canonicalArtistMbid(profile.mbid)) { "MBID inválido" }
        require(id == profile.mbid) { "MBID sin normalizar" }
        require(existing.confirmedMbid == id) {
            "La asociación ya pertenece a otro MBID; usa sustitución explícita."
        }
        require(profile.portrait == null || allowedCommonsPortrait(profile.portrait)) { "Retrato no autorizado" }
        require(allowedArtistBiography(profile.biography, profile.biographySourceUrl)) { "Biografía sin fuente verificable" }
        val now = clock()
        dao.put(
            existing.copy(
                profileJson = json.encodeToString(profile),
                savedAtMs = now,
                staleAfterMs = now + 7L * 24 * 60 * 60 * 1000,
                source = "musicbrainz-manual-selection",
                biographySourceUrl = profile.biographySourceUrl,
                portraitSourceUrl = profile.portrait?.commonsPageUrl,
                portraitLicense = profile.portrait?.license,
                portraitLicenseUrl = profile.portrait?.licenseUrl,
                portraitAttribution = profile.portrait?.attribution,
            ),
        )
    }

    override suspend fun saveLocalTagEvidence(libraryId: String, trackId: String, tags: EmbeddedArtistTags) {
        require(libraryId.isNotBlank() && libraryId != "SCOPE_ALL")
        require(trackId.startsWith("local_") && trackId.length <= 100) { "Identidad de pista local requerida" }
        val now = clock()
        val observations = listOf(
            "ARTIST_MBID" to tags.artistMbids.sorted(),
            "ALBUM_ARTIST_MBID" to tags.albumArtistMbids.sorted(),
            "ARTISTS" to tags.creditedNames.distinct(),
            "ALBUM_ARTIST" to tags.albumArtists.distinct(),
        ).flatMap { (field, values) ->
            values.take(32).mapIndexed { ordinal, value ->
                ArtistTrackEvidenceRecord(libraryId, trackId, field, ordinal, value.take(180), now)
            }
        }
        // Atomic replacement. Empty scan removes stale evidence for this track ONLY.
        dao.replaceTrackEvidence(libraryId, trackId, observations)
    }

    /**
     * S1-B2. The exact selection asset list is journalled in the SAME Room
     * transaction that removes the association. Private bytes are collected
     * separately by a bounded, reference-checking, restartable worker.
     */
    override suspend fun clearWithArtwork(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationGroupKey: String?,
        expectedMbid: String,
    ): ArtistDeletionCleanupStatus {
        val enteredRoot = rootStampProvider()
        val cleanupNeeded = database.withTransaction {
            val (creditKey, _) = requireNotNull(
                scopedArtistCreditKey(libraryId, credit, albumIds),
            ) { "La eliminación exige una biblioteca y álbumes exactos." }
            require(expectedMbid == canonicalArtistMbid(expectedMbid)) {
                "La identidad confirmada es inválida."
            }
            require(enteredRoot == rootStampProvider()) { "La raíz musical cambió." }
            val visibleAlbums = albumIds.distinct().sorted()
            val visibleBindings = dao.getAlbumCreditBindings(libraryId, creditKey, visibleAlbums)
            val availableAssociationIds = visibleBindings.map { it.associationId }.toSet()
            val target = associationGroupKey?.takeIf(String::isNotBlank)
                ?: when (availableAssociationIds.size) {
                    1 -> availableAssociationIds.single()
                    else -> throw ArtistAssociationAmbiguousException()
                }
            val association = dao.getDurableAssociation(libraryId, creditKey, target)
                ?: error("La asociación ya no existe; vuelve a cargar la ficha.")
            val identity = dao.get(libraryId, creditKey, association.identityAssociationId)
                ?: error("La identidad asociada ya no existe.")
            require(identity.confirmedMbid == expectedMbid) {
                "La asociación cambió de identidad; vuelve a cargar la ficha."
            }
            // A resolution does not authorize removal of OTHER associations in a mixed view.
            require(availableAssociationIds == setOf(target) &&
                visibleBindings.size == visibleAlbums.size
            ) { "El contexto contiene álbumes ajenos o sin vincular." }
            val ownedBindings = dao.bindingsForAssociation(libraryId, creditKey, target)
            require(ownedBindings.isNotEmpty() &&
                ownedBindings.map { it.albumKey }.toSet() == visibleAlbums.toSet()
            ) { "La asociación tiene otros álbumes: confirma el alcance antes de borrarla." }
            require(dao.countForeignArtworkSelections(
                libraryId, creditKey, target, expectedMbid,
            ) == 0 && dao.countForeignArtworkLinks(
                libraryId, creditKey, target, expectedMbid,
            ) == 0) { "Existen fotografías con una identidad distinta; no se borró nada." }
            val assetIds = (
                dao.getArtworkSelections(libraryId, creditKey, target, expectedMbid)
                    .map { it.assetId } +
                    dao.artworkLinkAssetsForAssociation(libraryId, creditKey, target, expectedMbid)
            ).distinct()
            val cleanupId = java.util.UUID.randomUUID().toString()
            val now = clock()
            // No name-only deletion: all assets are captured BEFORE removing links.
            val cleanupAssets = mutableListOf<ArtistArtworkAssetRecord>()
            for (assetId in assetIds) {
                dao.getArtworkAsset(assetId)?.let { cleanupAssets.add(it) }
            }
            cleanupAssets.forEach { asset ->
                dao.insertArtworkCleanup(
                    ArtistArtworkCleanupRecord(
                        cleanupId = cleanupId,
                        libraryId = libraryId,
                        creditKey = creditKey,
                        associationId = target,
                        assetId = asset.assetId,
                        localRelativePath = asset.localRelativePath,
                        sha256 = asset.sha256,
                        createdAtMs = now,
                        state = "PENDING",
                    ),
                )
            }
            dao.clearArtworkSelections(libraryId, creditKey, target, expectedMbid)
            dao.clearArtworkLinks(libraryId, creditKey, target, expectedMbid)
            dao.deleteAutoArtworkForAssociation(libraryId, creditKey, target)
            dao.deleteSourceBindingProofsForAssociation(libraryId, creditKey, target)
            check(dao.deleteDurableAssociation(libraryId, creditKey, target) == 1)
            dao.deleteAssociationResolutionsForGroup(libraryId, creditKey, target)
            val stillReferenced = dao.getDurableAssociationsForCredit(libraryId, creditKey)
                .any { it.identityAssociationId == association.identityAssociationId }
            if (!stillReferenced) {
                check(dao.delete(libraryId, creditKey, association.identityAssociationId) == 1)
            }
            dao.bumpArtworkRevision(libraryId, clock())
            // A -> B -> A is not equivalent to keeping the same root generation.
            require(enteredRoot == rootStampProvider()) { "La raíz musical cambió durante el borrado." }
            cleanupAssets.isNotEmpty()
        }
        if (cleanupNeeded) {
            // The semantic commit is already durable. Scheduling failures must NOT
            // turn success into an apparent rolled-back operation.
            runCatching { afterDeletionCommitted() }
        }
        return if (cleanupNeeded) ArtistDeletionCleanupStatus.CLEANUP_PENDING
        else ArtistDeletionCleanupStatus.COMPLETE
    }

    override suspend fun clear(libraryId: String, credit: String, albumIds: List<String>) =
        clear(libraryId, credit, albumIds, associationGroupKey = null)

    override suspend fun clear(
        libraryId: String,
        credit: String,
        albumIds: List<String>,
        associationGroupKey: String?,
    ) = database.withTransaction {
        val (creditKey, currentGroupKey) = scopedArtistCreditKey(libraryId, credit, albumIds)
            ?: return@withTransaction
        val preferredGroup = associationGroupKey?.takeIf(String::isNotBlank)
        val target = when {
            preferredGroup != null -> preferredGroup
            else -> {
                val associationIds = dao.getAlbumCreditBindings(
                    libraryId,
                    creditKey,
                    albumIds.filter(String::isNotBlank).distinct(),
                ).map { it.associationId }.distinct()
                val resolution = resolvedAssociationForMembership(
                    libraryId, creditKey, currentGroupKey, associationIds.toSet(),
                )
                if (resolution != null) {
                    resolution.albumGroupKey
                } else {
                    if (associationIds.size > 1) throw ArtistAssociationAmbiguousException()
                    associationIds.singleOrNull() ?: return@withTransaction
                }
            }
        }
        dao.delete(libraryId, creditKey, target)
        // Invalidate only exact-context choices that depended on the deleted canonical
        // group. Independent choices for the same normalized credit remain authoritative.
        dao.deleteAssociationResolutionsForGroup(libraryId, creditKey, target)
    }
}

/** Application-context Room owner, intentionally separate from the playback/playlist database. */
object ArtistEnrichmentPersistence {
    @Volatile private var instance: ArtistEnrichmentSelectionStore? = null
    @Volatile private var databaseInstance: ArtistEnrichmentCacheDatabase? = null

    fun database(context: Context): ArtistEnrichmentCacheDatabase =
        databaseInstance ?: synchronized(this) {
            databaseInstance ?: Room.databaseBuilder(
                context.applicationContext,
                ArtistEnrichmentCacheDatabase::class.java,
                "michi-artist-enrichment.db",
            )
                .addMigrations(
                    ArtistEnrichmentCacheDatabase.MIGRATION_1_2,
                    ArtistEnrichmentCacheDatabase.MIGRATION_2_3,
                    ArtistEnrichmentCacheDatabase.MIGRATION_3_4,
                    ArtistEnrichmentCacheDatabase.MIGRATION_4_5,
                    ArtistEnrichmentCacheDatabase.MIGRATION_5_6,
                    ArtistEnrichmentCacheDatabase.MIGRATION_6_7,
                    ArtistEnrichmentCacheDatabase.MIGRATION_7_8,
                    ArtistEnrichmentCacheDatabase.MIGRATION_8_9,
                    ArtistEnrichmentCacheDatabase.MIGRATION_9_10,
                    ArtistEnrichmentCacheDatabase.MIGRATION_10_11,
                    ArtistEnrichmentCacheDatabase.MIGRATION_11_12,
                    ArtistEnrichmentCacheDatabase.MIGRATION_12_13,
                    ArtistEnrichmentCacheDatabase.MIGRATION_13_14,
                    ArtistEnrichmentCacheDatabase.MIGRATION_14_15,
                    ArtistEnrichmentCacheDatabase.MIGRATION_15_16,
                    ArtistEnrichmentCacheDatabase.MIGRATION_16_17,
                    ArtistEnrichmentCacheDatabase.MIGRATION_17_18,
                    ArtistEnrichmentCacheDatabase.MIGRATION_18_19,
                    ArtistEnrichmentCacheDatabase.MIGRATION_19_20,
                    ArtistEnrichmentCacheDatabase.MIGRATION_20_21,
                    ArtistEnrichmentCacheDatabase.MIGRATION_21_22,
                )
                .build().also { databaseInstance = it }
        }

    fun from(context: Context): ArtistEnrichmentSelectionStore = instance ?: synchronized(this) {
        val app = context.applicationContext // singleton must never capture an Activity
        instance ?: RoomArtistEnrichmentSelectionStore(
            database(app),
            rootStampProvider = { org.michimusic.data.repository.MusicRootPreferences(app).currentRootStamp() },
            afterVerifiedCommit = { libraryId, creditKey, associationId, stamp, mayCapture ->
                if (stamp != null) org.michimusic.mobile.artist.artwork.ArtistArtworkAutoScheduler(app)
                    .onVerifiedAssociationCommitted(libraryId, creditKey, associationId, stamp, mayCapture)
            },
            afterDeletionCommitted = { ArtistArtworkCleanupWorker.schedule(app) },
        ).also {
            instance = it
            // Crash after Room commit but before scheduling must be recoverable.
            runCatching { ArtistArtworkCleanupWorker.schedule(app) }
        }
    }
}
