package org.michimusic.mobile.artist

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistEnrichmentDao
import org.michimusic.data.artist.ArtistEnrichmentRecord
import org.michimusic.data.artist.ArtistIdentityDao
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.artist.ArtistIdentityMergeJournalRecord
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

@Serializable
data class ArtistIdentityGroupSnapshot(
    val identityId: String,
    val preferredName: String,
    val externalMbid: String? = null,
    val origin: String,
    val provenance: String,
    val evidenceLevel: String,
    val userLocked: Boolean,
    val revision: Long,
    val updatedAtMs: Long,
)

@Serializable
data class ArtistIdentityBindingSnapshot(
    val creditKey: String,
    val literalCredit: String,
    val previousIdentityId: String?,
    val occurrenceCount: Int,
    val previousRevision: Long?,
    val newRevision: Long,
    /** Snapshot of the prior group so undo can recreate it if deleted since the merge (stays inside v20 JSON column). */
    val previousGroupSnapshot: ArtistIdentityGroupSnapshot? = null,
)

enum class ArtistExternalMbidProvenance {
    MUSICBRAINZ_ARTIST_PROFILE,
    MUSICBRAINZ_TRACK_CORROBORATED,
    EMBEDDED_TAG_VERIFIED,
}

/** Verifiable receipt binding one canonical external MBID to its library and provenance. */
data class ArtistExternalMbidReceipt(
    val receiptId: String,
    val libraryId: String,
    val mbid: String,
    val provenance: ArtistExternalMbidProvenance,
    val issuedAtMs: Long,
)

/**
 * Replaces bare UUID validation: external MBID assignment requires canonical syntax,
 * library match, closed verified provenance, non-empty matching receipt, and evidence
 * level strictly in {ARTIST_PROFILE_RESOLVED, TRACK_CORROBORATED}.
 */
data class ArtistExternalMbidAccreditation(
    val libraryId: String,
    val mbid: String,
    val provenance: ArtistExternalMbidProvenance,
    val receipt: ArtistExternalMbidReceipt,
    val evidenceLevel: ArtistIdentityEvidenceLevel,
)

data class ArtistMergeCreditInput(
    val literalCredit: String,
    val occurrenceCount: Int,
) {
    /** Case-preserving exact literal credit key so "a-ha" (3) and "A-ha" (1) remain
     *  distinct aliases mapped onto one unified identity (never collapsed!). */
    val creditKey: String get() = literalCredit.trim()
}

@Serializable
data class ArtistAlbumBindingUndoSnapshot(
    val albumKey: String,
    val creditKey: String,
    val literalCredit: String,
    val previousIdentityId: String?,
    val previousEvidenceLevel: String?,
    val previousRevision: Long?,
    val newRevision: Long,
)

data class ArtistMergePreview(
    val libraryId: String,
    val targetIdentityId: String,
    val preferredName: String,
    val externalMbid: String?,
    val isLocalOnly: Boolean,
    val credits: List<ArtistMergeCreditInput>,
    val totalOccurrences: Int,
    val explanationEs: String,
    /** Preview-bound CAS expectations captured at buildPreview() time; commitMerge() enforces them verbatim. */
    val expectedGroupRevision: Long? = null,
    val expectedAliasRevisions: Map<String, Long?> = emptyMap(),
    val catalogueEpoch: Long = 0L,
    val accreditation: ArtistExternalMbidAccreditation? = null,
    val beforeAliasSnapshots: Map<String, ArtistIdentityBindingSnapshot> = emptyMap(),
    val creditAlbums: Map<String, List<String>> = emptyMap(),
    val beforeAlbumBindingSnapshots: List<ArtistAlbumBindingUndoSnapshot> = emptyList(),
)

sealed interface ArtistMergeCommitResult {
    data class Applied(
        val journalId: String,
        val targetIdentityId: String,
        val mergedCredits: Int,
        val preservedOccurrences: Int,
    ) : ArtistMergeCommitResult

    data class Rejected(val reasonEs: String) : ArtistMergeCommitResult
}

@Serializable
data class ArtistArtworkLinkSnapshot(
    val libraryId: String,
    val normalizedCreditKey: String,
    val albumGroupKey: String,
    val slot: String,
    val confirmedMbid: String,
    val assetId: String,
    val verifiedQid: String? = null,
    val source: String,
    val sourcePageUrl: String,
    val imageUrl: String,
    val licenseId: String,
    val licenseUrl: String,
    val attribution: String,
    val evidence: String,
    val linkedAtMs: Long,
)

@Serializable
data class ArtistManualSlotSnapshot(
    val libraryId: String,
    val normalizedCreditKey: String,
    val albumGroupKey: String,
    val slot: String,
    val mutatedByMerge: Boolean = false,
    val manuallyChosen: Boolean = false,
    val assetId: String? = null,
    val confirmedMbid: String? = null,
    val focusX: Float = 0.5f,
    val focusY: Float = 0.5f,
    val selectionRevision: Long = 0L,
    val selectionUpdatedAtMs: Long = 0L,
    val linkCount: Int = 0,
    val latestLinkAtMs: Long = 0L,
    val enrichmentSavedAtMs: Long? = null,
    val libraryArtworkRevision: Long = 0L,
    val selectionPresent: Boolean = (assetId != null),
    val links: List<ArtistArtworkLinkSnapshot> = emptyList(),
    val profileDigestSha256: String? = null,
)

/**
 * Versioned journal envelope persisted inside Room v20's existing `affectedManualSlotsJson`
 * TEXT column (zero schema change). Distinguishes an audited empty V2 snapshot from legacy
 * `"[]"` or unaudited fallbacks.
 */
@Serializable
data class ArtistManualSlotsJournalV2(
    val schemaVersion: Int,
    val libraryId: String,
    val auditedWithEnrichmentStore: Boolean,
    val slots: List<ArtistManualSlotSnapshot>,
    val albumBindings: List<ArtistAlbumBindingUndoSnapshot> = emptyList(),
    val localMergeOperationId: String? = null,
) {
    companion object {
        const val CURRENT_MANUAL_SLOTS_SCHEMA_VERSION = 2
    }
}

sealed interface ArtistUndoResult {
    data class Undone(
        val journalId: String,
        val restoredCredits: Int,
        val preservedManualEdits: Int = 0,
        val manualSlotAuditLimited: Boolean = false,
    ) : ArtistUndoResult
    data class Conflict(val reasonEs: String) : ArtistUndoResult
}

/**
 * Reversible, CAS-guarded Artist Identity Merge & Undo coordinator (Annex C R4.2 / F03).
 *
 * Strictly preserves:
 * - TrackIdentity, audio files, tags, albums, playlists, ratings, queue & playback.
 * - Homonym separation (never auto-merges by normalized name).
 * - Local-only offline merges (never fabricates an external MBID).
 * - Preview-bound CAS expectations and Delta Undo without clobbering newer edits.
 */
class ArtistIdentityMergeCoordinator(
    private val dao: ArtistIdentityDao,
    private val enrichmentDao: ArtistEnrichmentDao? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun validateAccreditation(
        libraryId: String,
        accreditation: ArtistExternalMbidAccreditation,
    ): String? {
        if (libraryId.isBlank() || accreditation.libraryId != libraryId) return null
        val canonical = canonicalArtistMbid(accreditation.mbid) ?: return null
        val receipt = accreditation.receipt
        if (receipt.receiptId.isBlank() ||
            receipt.libraryId != libraryId ||
            canonicalArtistMbid(receipt.mbid) != canonical ||
            receipt.provenance != accreditation.provenance ||
            receipt.issuedAtMs <= 0L ||
            receipt.issuedAtMs > clock() + 60_000L
        ) return null
        val allowedLevels = when (accreditation.provenance) {
            ArtistExternalMbidProvenance.MUSICBRAINZ_ARTIST_PROFILE ->
                setOf(ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED)
            ArtistExternalMbidProvenance.MUSICBRAINZ_TRACK_CORROBORATED,
            ArtistExternalMbidProvenance.EMBEDDED_TAG_VERIFIED,
            -> setOf(
                ArtistIdentityEvidenceLevel.TRACK_CORROBORATED,
                ArtistIdentityEvidenceLevel.ARTIST_PROFILE_RESOLVED,
            )
        }
        if (accreditation.evidenceLevel !in allowedLevels) return null
        return canonical
    }

    suspend fun buildPreview(
        libraryId: String,
        preferredName: String,
        credits: List<ArtistMergeCreditInput>,
        accreditation: ArtistExternalMbidAccreditation? = null,
        existingTargetIdentityId: String? = null,
        catalogueEpoch: Long = 0L,
        creditAlbums: Map<String, List<String>> = emptyMap(),
    ): ArtistMergePreview? {
        val cleanName = preferredName.trim()
        val distinctCredits = credits.filter { it.literalCredit.isNotBlank() && it.occurrenceCount >= 0 }
            .distinctBy { it.creditKey }
        if (libraryId.isBlank() || cleanName.isBlank() || distinctCredits.isEmpty() || catalogueEpoch < 0L) return null
        val verifiedMbid = if (accreditation != null) {
            validateAccreditation(libraryId, accreditation) ?: return null
        } else null
        val localOnly = verifiedMbid == null
        val targetId = existingTargetIdentityId?.takeIf { it.isNotBlank() }
            ?: "aid_${UUID.randomUUID()}"

        val existingGroup = dao.getGroup(libraryId, targetId)
        if (existingGroup?.externalMbid != null && existingGroup.externalMbid != verifiedMbid) {
            return null
        }
        val existingAliases = dao.getAliasesByCreditKeysChunked(
            libraryId,
            distinctCredits.map { it.creditKey },
            CREDIT_QUERY_CHUNK_SIZE,
        ).associateBy { it.creditKey }
        val priorGroupCache = mutableMapOf<String, ArtistIdentityGroupSnapshot?>()
        val beforeByKey = mutableMapOf<String, ArtistIdentityBindingSnapshot>()
        val expectedAliasRevs = LinkedHashMap<String, Long?>(distinctCredits.size)
        for (credit in distinctCredits) {
            val prev = existingAliases[credit.creditKey]
            expectedAliasRevs[credit.creditKey] = prev?.revision
            val prevGroupSnap = prev?.identityId?.let { prevId ->
                priorGroupCache.getOrPut(prevId) {
                    dao.getGroup(libraryId, prevId)?.let { g ->
                        ArtistIdentityGroupSnapshot(
                            identityId = g.identityId,
                            preferredName = g.preferredName,
                            externalMbid = g.externalMbid,
                            origin = g.origin,
                            provenance = g.provenance,
                            evidenceLevel = g.evidenceLevel,
                            userLocked = g.userLocked,
                            revision = g.revision,
                            updatedAtMs = g.updatedAtMs,
                        )
                    }
                }
            }
            val nextRev = (prev?.revision ?: 0L) + 1L
            beforeByKey[credit.creditKey] = ArtistIdentityBindingSnapshot(
                creditKey = credit.creditKey,
                literalCredit = prev?.literalCredit ?: credit.literalCredit,
                previousIdentityId = prev?.identityId,
                occurrenceCount = prev?.occurrenceCount ?: credit.occurrenceCount,
                previousRevision = prev?.revision,
                newRevision = nextRev,
                previousGroupSnapshot = prevGroupSnap,
            )
        }
        val allAlbumKeys = creditAlbums.values.flatten().filter { it.isNotBlank() }.distinct().sorted()
        val existingAlbumBindingsByPair = if (allAlbumKeys.isNotEmpty()) {
            allAlbumKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
                .flatMap { chunk -> dao.getAlbumBindingsByAlbums(libraryId, chunk) }
                .associateBy { it.albumKey to it.creditKey }
        } else emptyMap()
        val albumBindingSnapshots = mutableListOf<ArtistAlbumBindingUndoSnapshot>()
        for (credit in distinctCredits) {
            val assignedAlbums = creditAlbums[credit.creditKey]
                ?: creditAlbums[credit.literalCredit]
                ?: emptyList()
            for (albumKey in assignedAlbums.filter { it.isNotBlank() }.distinct().sorted()) {
                val prev = existingAlbumBindingsByPair[albumKey to credit.creditKey]
                val nextRev = (prev?.revision ?: 0L) + 1L
                albumBindingSnapshots += ArtistAlbumBindingUndoSnapshot(
                    albumKey = albumKey,
                    creditKey = credit.creditKey,
                    literalCredit = prev?.literalCredit ?: credit.literalCredit,
                    previousIdentityId = prev?.identityId,
                    previousEvidenceLevel = prev?.evidenceLevel,
                    previousRevision = prev?.revision,
                    newRevision = nextRev,
                )
            }
        }
        val total = distinctCredits.sumOf { it.occurrenceCount }
        val explanation = if (localOnly) {
            "Unificación solo local de ${distinctCredits.size} crédito(s) ($total pistas conservadas). Sin MBID externo."
        } else {
            "Unificación acreditada de ${distinctCredits.size} crédito(s) ($total pistas conservadas) hacia identidad externa."
        }
        return ArtistMergePreview(
            libraryId = libraryId,
            targetIdentityId = targetId,
            preferredName = cleanName,
            externalMbid = verifiedMbid,
            isLocalOnly = localOnly,
            credits = distinctCredits,
            totalOccurrences = total,
            explanationEs = explanation,
            expectedGroupRevision = existingGroup?.revision,
            expectedAliasRevisions = expectedAliasRevs,
            catalogueEpoch = catalogueEpoch,
            accreditation = accreditation,
            beforeAliasSnapshots = beforeByKey,
            creditAlbums = creditAlbums,
            beforeAlbumBindingSnapshots = albumBindingSnapshots,
        )
    }

    suspend fun commitMerge(
        preview: ArtistMergePreview,
        catalogueEpoch: Long,
        userLocked: Boolean = true,
        allowUnauditedWithoutEnrichmentStore: Boolean = false,
        localMergeOperationId: String? = null,
    ): ArtistMergeCommitResult {
        if (preview.credits.isEmpty() || preview.libraryId.isBlank() ||
            preview.preferredName.isBlank() || preview.targetIdentityId.isBlank() ||
            preview.credits.any { it.literalCredit.isBlank() || it.occurrenceCount < 0 }
        ) {
            return ArtistMergeCommitResult.Rejected("Vista previa inválida o sin créditos.")
        }
        if (catalogueEpoch < 0L || preview.catalogueEpoch != catalogueEpoch) {
            return ArtistMergeCommitResult.Rejected("La época del catálogo cambió; vuelve a generar la vista previa.")
        }
        val expectedKeys = preview.credits.map { it.creditKey }.toSet()
        if (expectedKeys.size != preview.credits.size ||
            preview.expectedAliasRevisions.keys != expectedKeys ||
            preview.beforeAliasSnapshots.keys != expectedKeys
        ) {
            return ArtistMergeCommitResult.Rejected("Vista previa incompleta o manipulada; vuelve a generarla.")
        }
        val verifiedMbid: String?
        val groupOrigin: String
        val groupProvenance: String
        val groupEvidence: String
        if (preview.externalMbid != null || preview.accreditation != null) {
            val acc = preview.accreditation
                ?: return ArtistMergeCommitResult.Rejected("Un MBID externo exige acreditación verificable.")
            val canonical = validateAccreditation(preview.libraryId, acc)
                ?: return ArtistMergeCommitResult.Rejected("Acreditación MBID inválida, incompleta o de otra biblioteca.")
            if (preview.externalMbid != canonical || preview.isLocalOnly) {
                return ArtistMergeCommitResult.Rejected("La vista previa no coincide con la acreditación MBID.")
            }
            verifiedMbid = canonical
            groupOrigin = "EXTERNAL_VERIFIED"
            groupProvenance = acc.provenance.name
            groupEvidence = acc.evidenceLevel.name
        } else {
            if (!preview.isLocalOnly) {
                return ArtistMergeCommitResult.Rejected("Vista previa inconsistente sin acreditación externa.")
            }
            verifiedMbid = null
            groupOrigin = "LOCAL_USER_MERGED"
            groupProvenance = "user_manual_local"
            groupEvidence = "LOCAL_ONLY"
        }

        val now = clock()
        val group = ArtistIdentityGroupRecord(
            libraryId = preview.libraryId,
            identityId = preview.targetIdentityId,
            preferredName = preview.preferredName,
            externalMbid = verifiedMbid,
            origin = groupOrigin,
            provenance = groupProvenance,
            evidenceLevel = groupEvidence,
            userLocked = userLocked,
            revision = preview.expectedGroupRevision ?: 1L,
            updatedAtMs = now,
        )

        val beforeSnapshots = mutableListOf<ArtistIdentityBindingSnapshot>()
        val afterSnapshots = mutableListOf<ArtistIdentityBindingSnapshot>()
        val newAliases = mutableListOf<ArtistIdentityAliasRecord>()

        for (credit in preview.credits) {
            val beforeSnap = preview.beforeAliasSnapshots[credit.creditKey]
                ?: return ArtistMergeCommitResult.Rejected("Falta snapshot previo para ${credit.creditKey}.")
            val expectedAliasRev = preview.expectedAliasRevisions[credit.creditKey]
            val nextRev = (expectedAliasRev ?: 0L) + 1L
            if (beforeSnap.newRevision != nextRev || beforeSnap.previousRevision != expectedAliasRev) {
                return ArtistMergeCommitResult.Rejected("Revisión esperada inconsistente para ${credit.creditKey}.")
            }
            beforeSnapshots += beforeSnap
            afterSnapshots += ArtistIdentityBindingSnapshot(
                creditKey = credit.creditKey,
                literalCredit = credit.literalCredit,
                previousIdentityId = preview.targetIdentityId,
                occurrenceCount = credit.occurrenceCount,
                previousRevision = nextRev,
                newRevision = nextRev,
            )
            newAliases += ArtistIdentityAliasRecord(
                libraryId = preview.libraryId,
                creditKey = credit.creditKey,
                literalCredit = credit.literalCredit,
                identityId = preview.targetIdentityId,
                occurrenceCount = credit.occurrenceCount,
                revision = nextRev,
            )
        }

        if (enrichmentDao == null && !allowUnauditedWithoutEnrichmentStore) {
            return ArtistMergeCommitResult.Rejected(
                "No se puede unificar de forma segura sin acceso al almacén de enriquecimiento.",
            )
        }
        val newAlbumBindings = preview.beforeAlbumBindingSnapshots.map { snap ->
            org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord(
                libraryId = preview.libraryId,
                albumKey = snap.albumKey,
                creditKey = snap.creditKey,
                literalCredit = snap.literalCredit,
                identityId = preview.targetIdentityId,
                evidenceLevel = groupEvidence,
                revision = snap.newRevision,
                updatedAtMs = now,
            )
        }
        val manualSlotsEnvelope = if (enrichmentDao != null) {
            val captured = captureManualSlotSnapshots(
                libraryId = preview.libraryId,
                credits = preview.credits,
            )
            ArtistManualSlotsJournalV2(
                schemaVersion = ArtistManualSlotsJournalV2.CURRENT_MANUAL_SLOTS_SCHEMA_VERSION,
                libraryId = preview.libraryId,
                auditedWithEnrichmentStore = true,
                slots = captured,
                albumBindings = preview.beforeAlbumBindingSnapshots,
                localMergeOperationId = localMergeOperationId,
            )
        } else {
            ArtistManualSlotsJournalV2(
                schemaVersion = ArtistManualSlotsJournalV2.CURRENT_MANUAL_SLOTS_SCHEMA_VERSION,
                libraryId = preview.libraryId,
                auditedWithEnrichmentStore = false,
                slots = emptyList(),
                albumBindings = preview.beforeAlbumBindingSnapshots,
                localMergeOperationId = localMergeOperationId,
            )
        }
        val journalId = "amj_${UUID.randomUUID()}"
        val journal = ArtistIdentityMergeJournalRecord(
            journalId = journalId,
            libraryId = preview.libraryId,
            targetIdentityId = preview.targetIdentityId,
            beforeBindingsJson = json.encodeToString(beforeSnapshots),
            afterBindingsJson = json.encodeToString(afterSnapshots),
            // Versioned V2 structural snapshot inside Room v20's TEXT column: stores exact
            // selection presence, full canonical artwork links, and independent biography SHA-256
            // digests across all merged normalized credit keys without touching schema v20.
            affectedManualSlotsJson = json.encodeToString(manualSlotsEnvelope),
            catalogueEpoch = preview.catalogueEpoch,
            status = "APPLIED",
            createdAtMs = now,
        )

        // Enforce preview-captured CAS expectations directly — never re-read live revisions here.
        val expectedAlbumBindingRevs = preview.beforeAlbumBindingSnapshots
            .associate { (it.albumKey to it.creditKey) to it.previousRevision }
        val ok = dao.commitMergeAtomic(
            group = group,
            expectedGroupRevision = preview.expectedGroupRevision,
            expectedAliasRevisions = preview.expectedAliasRevisions,
            aliases = newAliases,
            journal = journal,
            albumBindings = newAlbumBindings,
            expectedAlbumBindingRevisions = expectedAlbumBindingRevs,
        )
        return if (ok) {
            ArtistMergeCommitResult.Applied(
                journalId = journalId,
                targetIdentityId = preview.targetIdentityId,
                mergedCredits = newAliases.size,
                preservedOccurrences = preview.totalOccurrences,
            )
        } else {
            ArtistMergeCommitResult.Rejected("La identidad cambió concurrentemente; vuelve a revisar la vista previa.")
        }
    }

    suspend fun undoMerge(journalId: String): ArtistUndoResult {
        val entry = dao.getJournalEntry(journalId)
            ?: return ArtistUndoResult.Conflict("No se encontró el registro de unificación.")
        if (entry.status != "APPLIED") {
            return ArtistUndoResult.Conflict("Esta unificación ya fue deshecha.")
        }
        val before = runCatching {
            json.decodeFromString<List<ArtistIdentityBindingSnapshot>>(entry.beforeBindingsJson)
        }.getOrNull() ?: return ArtistUndoResult.Conflict("Registro de rollback ilegible.")
        if (before.isEmpty()) {
            return ArtistUndoResult.Conflict("Registro de rollback vacío o corrupto.")
        }
        val decodedJournal = decodeManualSlotsJournal(entry.libraryId, entry.affectedManualSlotsJson)
            ?: return ArtistUndoResult.Conflict("Registro de slots manuales ilegible o versión no soportada.")

        val mergedNormalizedCredits = before
            .map { it.literalCredit.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
        val manualAudit = auditManualSlotsBeforeUndo(
            libraryId = entry.libraryId,
            decoded = decodedJournal,
            mergedNormalizedCredits = mergedNormalizedCredits,
        )
        if (manualAudit.conflictReason != null) {
            return ArtistUndoResult.Conflict(manualAudit.conflictReason)
        }

        val expectedAfterRevs = before.associate { it.creditKey to it.newRevision }
        val toRestore = before.mapNotNull { snap ->
            snap.previousIdentityId?.let { prevId ->
                ArtistIdentityAliasRecord(
                    libraryId = entry.libraryId,
                    creditKey = snap.creditKey,
                    literalCredit = snap.literalCredit,
                    identityId = prevId,
                    occurrenceCount = snap.occurrenceCount,
                    revision = snap.newRevision + 1L,
                )
            }
        }
        val toRecreateGroups = before.mapNotNull { snap ->
            snap.previousGroupSnapshot?.let { g ->
                ArtistIdentityGroupRecord(
                    libraryId = entry.libraryId,
                    identityId = g.identityId,
                    preferredName = g.preferredName,
                    externalMbid = g.externalMbid,
                    origin = g.origin,
                    provenance = g.provenance,
                    evidenceLevel = g.evidenceLevel,
                    userLocked = g.userLocked,
                    revision = g.revision,
                    updatedAtMs = g.updatedAtMs,
                )
            }
        }.distinctBy { it.identityId }
        val toDelete = before.filter { it.previousIdentityId == null }.map { it.creditKey }
        val undoNow = clock()

        // R513-04: True Delta Undo for album bindings — revert ONLY untouched bindings from this merge,
        // restore prior owner/evidenceLevel when one existed, and preserve any later manual edits!
        val restoreAlbumBindings = mutableListOf<org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord>()
        val deleteAlbumBindingKeys = mutableListOf<Pair<String, String>>()
        var preservedAlbumEdits = 0
        if (decodedJournal.albumBindings.isNotEmpty()) {
            val liveBindingsByPair = decodedJournal.albumBindings.map { it.albumKey }.distinct()
                .chunked(CREDIT_QUERY_CHUNK_SIZE)
                .flatMap { chunk -> dao.getAlbumBindingsByAlbums(entry.libraryId, chunk) }
                .associateBy { it.albumKey to it.creditKey }
            for (snap in decodedJournal.albumBindings) {
                val live = liveBindingsByPair[snap.albumKey to snap.creditKey]
                val untouched = live != null &&
                    live.identityId == entry.targetIdentityId &&
                    live.revision == snap.newRevision
                if (!untouched) {
                    preservedAlbumEdits++
                    continue
                }
                if (snap.previousIdentityId != null) {
                    restoreAlbumBindings += org.michimusic.data.artist.ArtistIdentityAlbumBindingRecord(
                        libraryId = entry.libraryId,
                        albumKey = snap.albumKey,
                        creditKey = snap.creditKey,
                        literalCredit = snap.literalCredit,
                        identityId = snap.previousIdentityId,
                        evidenceLevel = snap.previousEvidenceLevel ?: ArtistIdentityEvidenceLevel.LOCAL_ONLY.name,
                        revision = snap.newRevision + 1L,
                        updatedAtMs = undoNow,
                    )
                } else {
                    deleteAlbumBindingKeys += snap.albumKey to snap.creditKey
                }
            }
        }

        val ok = dao.undoMergeAtomic(
            journalId = entry.journalId,
            libraryId = entry.libraryId,
            targetIdentityId = entry.targetIdentityId,
            expectedAfterKeysAndRevs = expectedAfterRevs,
            restoreAliases = toRestore,
            deleteCreditKeys = toDelete,
            undoneAtMs = undoNow,
            recreateGroups = toRecreateGroups,
            restoreAlbumBindings = restoreAlbumBindings,
            deleteAlbumBindingKeys = deleteAlbumBindingKeys,
        )
        return if (ok) {
            ArtistUndoResult.Undone(
                journalId = entry.journalId,
                restoredCredits = before.size,
                preservedManualEdits = manualAudit.preservedLaterEdits + preservedAlbumEdits,
                manualSlotAuditLimited = manualAudit.auditLimited,
            )
        } else {
            ArtistUndoResult.Conflict(
                "No se puede deshacer automáticamente: uno o más créditos fueron modificados después de la unificación.",
            )
        }
    }

    /** R514-AUD02: Extracts the optional stable localMergeOperationId stored inside a journal entry. */
    fun readOperationId(journal: ArtistIdentityMergeJournalRecord): String? =
        decodeManualSlotsJournal(journal.libraryId, journal.affectedManualSlotsJson)?.localMergeOperationId

    private data class DecodedManualSlotsJournal(
        val slots: List<ArtistManualSlotSnapshot>,
        val albumBindings: List<ArtistAlbumBindingUndoSnapshot>,
        val isLegacyV1: Boolean,
        val auditedWithEnrichmentStore: Boolean,
        val localMergeOperationId: String? = null,
    )

    private data class ManualSlotAuditOutcome(
        val preservedLaterEdits: Int = 0,
        val auditLimited: Boolean = false,
        val conflictReason: String? = null,
    )

    private fun decodeManualSlotsJournal(
        expectedLibraryId: String,
        rawJson: String,
    ): DecodedManualSlotsJournal? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return if (trimmed.startsWith("{")) {
            val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return null
            val version = obj["schemaVersion"]?.jsonPrimitive?.intOrNull ?: return null
            if (version != ArtistManualSlotsJournalV2.CURRENT_MANUAL_SLOTS_SCHEMA_VERSION) return null
            if ("slots" !in obj || "libraryId" !in obj || "auditedWithEnrichmentStore" !in obj) return null
            val env = runCatching {
                json.decodeFromString<ArtistManualSlotsJournalV2>(trimmed)
            }.getOrNull() ?: return null
            if (env.libraryId != expectedLibraryId) return null
            if (!env.auditedWithEnrichmentStore && env.slots.isNotEmpty()) return null
            DecodedManualSlotsJournal(
                slots = env.slots,
                albumBindings = env.albumBindings,
                isLegacyV1 = false,
                auditedWithEnrichmentStore = env.auditedWithEnrichmentStore,
                localMergeOperationId = env.localMergeOperationId,
            )
        } else if (trimmed.startsWith("[")) {
            val legacy = runCatching {
                json.decodeFromString<List<ArtistManualSlotSnapshot>>(trimmed)
            }.getOrNull() ?: return null
            DecodedManualSlotsJournal(
                slots = legacy,
                albumBindings = emptyList(),
                isLegacyV1 = true,
                auditedWithEnrichmentStore = false,
            )
        } else {
            null
        }
    }

    private fun ArtistArtworkLinkRecord.toCanonicalSnapshot(): ArtistArtworkLinkSnapshot =
        ArtistArtworkLinkSnapshot(
            libraryId = libraryId,
            normalizedCreditKey = creditKey,
            albumGroupKey = albumGroupKey,
            slot = slot,
            confirmedMbid = confirmedMbid,
            assetId = assetId,
            verifiedQid = verifiedQid,
            source = source,
            sourcePageUrl = sourcePageUrl,
            imageUrl = imageUrl,
            licenseId = licenseId,
            licenseUrl = licenseUrl,
            attribution = attribution,
            evidence = evidence,
            linkedAtMs = linkedAtMs,
        )

    private fun canonicalLinks(rows: List<ArtistArtworkLinkRecord>): List<ArtistArtworkLinkSnapshot> =
        rows.map { it.toCanonicalSnapshot() }.sortedWith(
            compareBy<ArtistArtworkLinkSnapshot> { it.confirmedMbid }
                .thenBy { it.assetId }
                .thenBy { it.linkedAtMs }
                .thenBy { it.verifiedQid.orEmpty() }
                .thenBy { it.source }
                .thenBy { it.sourcePageUrl }
                .thenBy { it.imageUrl }
                .thenBy { it.licenseId }
                .thenBy { it.licenseUrl }
                .thenBy { it.attribution }
                .thenBy { it.evidence },
        )

    private fun enrichmentDigestSha256(record: ArtistEnrichmentRecord): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val fields = listOf(
            record.libraryId,
            record.creditKey,
            record.albumGroupKey,
            record.confirmedMbid,
            record.profileJson,
            record.savedAtMs.toString(),
            record.staleAfterMs.toString(),
            record.source,
            record.biographySourceUrl.orEmpty(),
            record.portraitSourceUrl.orEmpty(),
            record.portraitLicense.orEmpty(),
            record.portraitLicenseUrl.orEmpty(),
            record.portraitAttribution.orEmpty(),
            record.albumIdsJson.orEmpty(),
            record.membershipFingerprint.orEmpty(),
        )
        fields.forEach { field ->
            val bytes = field.toByteArray(Charsets.UTF_8)
            digest.update(bytes.size.toString().toByteArray(Charsets.UTF_8))
            digest.update(':'.code.toByte())
            digest.update(bytes)
            digest.update('\u0000'.code.toByte())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private suspend fun captureManualSlotSnapshots(
        libraryId: String,
        credits: List<ArtistMergeCreditInput>,
    ): List<ArtistManualSlotSnapshot> {
        val store = enrichmentDao ?: return emptyList()
        val normalizedKeys = credits
            .map { it.literalCredit.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()
        if (normalizedKeys.isEmpty()) return emptyList()

        val roomSnap = store.captureManualSlotsSnapshot(libraryId, normalizedKeys, CREDIT_QUERY_CHUNK_SIZE)
        val selections = roomSnap.selections
        val links = roomSnap.links
        val enrichments = roomSnap.enrichments
        val libraryArtworkRev = roomSnap.libraryArtworkRevision

        val linksByKey = links.groupBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
        val snapshots = mutableListOf<ArtistManualSlotSnapshot>()
        val recordedSelectionKeys = mutableSetOf<Triple<String, String, String>>()

        selections.forEach { sel ->
            val key = Triple(sel.creditKey, sel.albumGroupKey, sel.slot)
            recordedSelectionKeys += key
            val slotLinks = canonicalLinks(linksByKey[key].orEmpty())
            snapshots += ArtistManualSlotSnapshot(
                libraryId = libraryId,
                normalizedCreditKey = sel.creditKey,
                albumGroupKey = sel.albumGroupKey,
                slot = sel.slot,
                mutatedByMerge = false,
                manuallyChosen = sel.manuallyChosen,
                assetId = sel.assetId,
                confirmedMbid = sel.confirmedMbid,
                focusX = sel.focusX.takeIf { it.isFinite() } ?: 0.5f,
                focusY = sel.focusY.takeIf { it.isFinite() } ?: 0.5f,
                selectionRevision = sel.revision,
                selectionUpdatedAtMs = sel.updatedAtMs,
                linkCount = slotLinks.size,
                latestLinkAtMs = slotLinks.maxOfOrNull { it.linkedAtMs } ?: 0L,
                enrichmentSavedAtMs = null,
                libraryArtworkRevision = libraryArtworkRev,
                selectionPresent = true,
                links = slotLinks,
            )
        }
        // Record orphan artwork link rows that lack a selection row.
        linksByKey.forEach { (key, rawSlotLinks) ->
            if (key !in recordedSelectionKeys) {
                val slotLinks = canonicalLinks(rawSlotLinks)
                snapshots += ArtistManualSlotSnapshot(
                    libraryId = libraryId,
                    normalizedCreditKey = key.first,
                    albumGroupKey = key.second,
                    slot = key.third,
                    mutatedByMerge = false,
                    manuallyChosen = false,
                    assetId = null,
                    confirmedMbid = slotLinks.firstOrNull()?.confirmedMbid,
                    linkCount = slotLinks.size,
                    latestLinkAtMs = slotLinks.maxOfOrNull { it.linkedAtMs } ?: 0L,
                    libraryArtworkRevision = libraryArtworkRev,
                    selectionPresent = false,
                    links = slotLinks,
                )
            }
        }
        // Always record biography/profile rows independently of artwork selections so
        // concurrent biography updates/deletions are never masked or double-counted.
        enrichments.forEach { enr ->
            snapshots += ArtistManualSlotSnapshot(
                libraryId = libraryId,
                normalizedCreditKey = enr.creditKey,
                albumGroupKey = enr.albumGroupKey,
                slot = BIOGRAPHY_PROFILE_SLOT,
                mutatedByMerge = false,
                manuallyChosen = false,
                confirmedMbid = enr.confirmedMbid,
                enrichmentSavedAtMs = enr.savedAtMs,
                libraryArtworkRevision = libraryArtworkRev,
                selectionPresent = false,
                profileDigestSha256 = enrichmentDigestSha256(enr),
            )
        }
        return snapshots.sortedWith(
            compareBy<ArtistManualSlotSnapshot> { it.normalizedCreditKey }
                .thenBy { it.albumGroupKey }
                .thenBy { it.slot },
        )
    }

    private suspend fun auditManualSlotsBeforeUndo(
        libraryId: String,
        decoded: DecodedManualSlotsJournal,
        mergedNormalizedCredits: List<String>,
    ): ManualSlotAuditOutcome {
        val snapshots = decoded.slots
        val store = enrichmentDao
        if (store == null) {
            return if (snapshots.isNotEmpty() || decoded.auditedWithEnrichmentStore) {
                ManualSlotAuditOutcome(
                    auditLimited = true,
                    conflictReason = "No se puede verificar la protección de slots manuales sin acceso al almacén de enriquecimiento.",
                )
            } else {
                ManualSlotAuditOutcome(auditLimited = true)
            }
        }
        val auditLimited = decoded.isLegacyV1 || !decoded.auditedWithEnrichmentStore
        // Validate snapshot integrity (library match, lowercase normalization, membership, uniqueness, nested links).
        val mergedSet = mergedNormalizedCredits.toSet()
        val seenKeys = mutableSetOf<Triple<String, String, String>>()
        for (snap in snapshots) {
            if (snap.libraryId != libraryId ||
                snap.normalizedCreditKey.isBlank() ||
                snap.normalizedCreditKey != snap.normalizedCreditKey.trim().lowercase(Locale.ROOT) ||
                snap.normalizedCreditKey !in mergedSet ||
                snap.slot.isBlank() ||
                !seenKeys.add(Triple(snap.normalizedCreditKey, snap.albumGroupKey, snap.slot)) ||
                snap.links.any {
                    it.libraryId != snap.libraryId ||
                        it.normalizedCreditKey != snap.normalizedCreditKey ||
                        it.albumGroupKey != snap.albumGroupKey ||
                        it.slot != snap.slot
                }
            ) {
                return ManualSlotAuditOutcome(
                    conflictReason = "Registro de slots manuales inválido o inconsistente; rollback cancelado.",
                )
            }
        }

        val normalizedKeys = (snapshots.map { it.normalizedCreditKey } + mergedNormalizedCredits)
            .filter { it.isNotBlank() }
            .distinct()
        if (normalizedKeys.isEmpty()) return ManualSlotAuditOutcome(auditLimited = auditLimited)

        val roomSnap = store.captureManualSlotsSnapshot(libraryId, normalizedKeys, CREDIT_QUERY_CHUNK_SIZE)
        val liveSelections = roomSnap.selections
            .associateBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
        val liveLinksByKey = roomSnap.links
            .groupBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
            .mapValues { (_, list) -> canonicalLinks(list) }
        val liveEnrichments = roomSnap.enrichments
            .associateBy { it.creditKey to it.albumGroupKey }

        var preservedLaterEdits = 0
        for (snap in snapshots) {
            if (snap.slot == BIOGRAPHY_PROFILE_SLOT) {
                val liveEnr = liveEnrichments[snap.normalizedCreditKey to snap.albumGroupKey]
                val changedLater = when {
                    liveEnr == null && snap.enrichmentSavedAtMs != null -> true
                    liveEnr != null -> {
                        val missingV2Digest = !decoded.isLegacyV1 && decoded.auditedWithEnrichmentStore &&
                            snap.enrichmentSavedAtMs != null &&
                            (snap.profileDigestSha256 == null || !SHA256_HEX_REGEX.matches(snap.profileDigestSha256))
                        if (missingV2Digest) {
                            return ManualSlotAuditOutcome(
                                conflictReason = "Digest de biografía/perfil ausente o inválido en journal V2; rollback cancelado.",
                            )
                        }
                        snap.enrichmentSavedAtMs == null ||
                            liveEnr.savedAtMs != snap.enrichmentSavedAtMs ||
                            liveEnr.confirmedMbid != snap.confirmedMbid ||
                            (snap.profileDigestSha256 != null && enrichmentDigestSha256(liveEnr) != snap.profileDigestSha256)
                    }
                    else -> false
                }
                if (changedLater) {
                    if (snap.mutatedByMerge) {
                        return ManualSlotAuditOutcome(
                            conflictReason = "Se detectó una edición posterior de biografía/perfil; rollback cancelado para protegerla.",
                        )
                    }
                    preservedLaterEdits++
                }
                continue
            }
            val key = Triple(snap.normalizedCreditKey, snap.albumGroupKey, snap.slot)
            val liveSel = liveSelections[key]
            val liveLinks = liveLinksByKey[key].orEmpty()
            val selChanged = when {
                snap.selectionPresent && liveSel == null -> true
                !snap.selectionPresent && liveSel != null -> true
                liveSel != null -> liveSel.revision != snap.selectionRevision ||
                    liveSel.updatedAtMs != snap.selectionUpdatedAtMs ||
                    liveSel.assetId != snap.assetId ||
                    liveSel.confirmedMbid != snap.confirmedMbid ||
                    liveSel.manuallyChosen != snap.manuallyChosen ||
                    liveSel.focusX != snap.focusX ||
                    liveSel.focusY != snap.focusY
                else -> false
            }
            val linksChanged = if (snap.links.isNotEmpty() || !decoded.isLegacyV1) {
                liveLinks != snap.links
            } else {
                val liveLatestLinkAtMs = liveLinks.maxOfOrNull { it.linkedAtMs } ?: 0L
                liveLinks.size != snap.linkCount || liveLatestLinkAtMs != snap.latestLinkAtMs
            }
            val changedLater = selChanged || linksChanged
            if (changedLater) {
                if (snap.mutatedByMerge) {
                    return ManualSlotAuditOutcome(
                        conflictReason = "Se detectó una edición manual posterior en retrato/arte; rollback cancelado para protegerla.",
                    )
                }
                preservedLaterEdits++
            }
        }
        // Detect post-merge newly created artwork selections, orphan links, or biography rows without double-counting.
        val newArtworkKeys = (liveSelections.keys + liveLinksByKey.keys) - seenKeys
        preservedLaterEdits += newArtworkKeys.size
        preservedLaterEdits += liveEnrichments.keys.count { (creditKey, groupKey) ->
            Triple(creditKey, groupKey, BIOGRAPHY_PROFILE_SLOT) !in seenKeys
        }
        return ManualSlotAuditOutcome(
            preservedLaterEdits = preservedLaterEdits,
            auditLimited = auditLimited,
        )
    }

    companion object {
        const val BIOGRAPHY_PROFILE_SLOT = "BIOGRAPHY_PROFILE"
        private const val CREDIT_QUERY_CHUNK_SIZE = 400
        private val SHA256_HEX_REGEX = Regex("^[0-9a-f]{64}$")
    }

    /** Matches a search query against canonical preferred names AND all unified aliases. */
    suspend fun searchIdentityIds(libraryId: String, query: String): Set<String> {
        val needle = ArtistIdentityResolutionEngine.discoveryKey(query)
        if (needle.isEmpty()) return emptySet()
        val matchingGroups = dao.getGroups(libraryId)
            .filter { ArtistIdentityResolutionEngine.discoveryKey(it.preferredName).contains(needle) }
            .map { it.identityId }
        val matchingAliases = dao.getAliases(libraryId)
            .filter { ArtistIdentityResolutionEngine.discoveryKey(it.literalCredit).contains(needle) }
            .map { it.identityId }
        return (matchingGroups + matchingAliases).toSet()
    }
}
