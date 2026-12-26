package org.michimusic.mobile.artist

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.michimusic.data.artist.ArtistEnrichmentDao
import org.michimusic.data.artist.ArtistIdentityAliasRecord
import org.michimusic.data.artist.ArtistIdentityDao
import org.michimusic.data.artist.ArtistIdentityGroupRecord
import org.michimusic.data.artist.ArtistIdentityMergeJournalRecord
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
)

sealed interface ArtistUndoResult {
    data class Undone(
        val journalId: String,
        val restoredCredits: Int,
        val preservedManualEdits: Int = 0,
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
    private val json = Json { ignoreUnknownKeys = true }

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
        val existingAliases = dao.getAliasesByCreditKeys(
            libraryId,
            distinctCredits.map { it.creditKey },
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
        )
    }

    suspend fun commitMerge(
        preview: ArtistMergePreview,
        catalogueEpoch: Long,
        userLocked: Boolean = true,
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

        val manualSlotSnapshots = captureManualSlotSnapshots(
            libraryId = preview.libraryId,
            credits = preview.credits,
        )
        val journalId = "amj_${UUID.randomUUID()}"
        val journal = ArtistIdentityMergeJournalRecord(
            journalId = journalId,
            libraryId = preview.libraryId,
            targetIdentityId = preview.targetIdentityId,
            beforeBindingsJson = json.encodeToString(beforeSnapshots),
            afterBindingsJson = json.encodeToString(afterSnapshots),
            // Durable structural snapshot of manual artwork selections, links, and biography/enrichment
            // slots across merged normalized credit keys. Merge never deletes or rewrites enrichment
            // rows (protecting ON DELETE CASCADE bindings and manual choices), and undo validates this
            // journal so subsequent manual edits are never clobbered.
            affectedManualSlotsJson = json.encodeToString(manualSlotSnapshots),
            catalogueEpoch = preview.catalogueEpoch,
            status = "APPLIED",
            createdAtMs = now,
        )

        // Enforce preview-captured CAS expectations directly — never re-read live revisions here.
        val ok = dao.commitMergeAtomic(
            group = group,
            expectedGroupRevision = preview.expectedGroupRevision,
            expectedAliasRevisions = preview.expectedAliasRevisions,
            aliases = newAliases,
            journal = journal,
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
        val manualSlots = runCatching {
            json.decodeFromString<List<ArtistManualSlotSnapshot>>(entry.affectedManualSlotsJson)
        }.getOrNull() ?: return ArtistUndoResult.Conflict("Registro de slots manuales ilegible.")

        val mergedNormalizedCredits = before
            .map { it.literalCredit.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
        val manualAudit = auditManualSlotsBeforeUndo(
            libraryId = entry.libraryId,
            snapshots = manualSlots,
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

        val ok = dao.undoMergeAtomic(
            journalId = entry.journalId,
            libraryId = entry.libraryId,
            targetIdentityId = entry.targetIdentityId,
            expectedAfterKeysAndRevs = expectedAfterRevs,
            restoreAliases = toRestore,
            deleteCreditKeys = toDelete,
            undoneAtMs = clock(),
            recreateGroups = toRecreateGroups,
        )
        return if (ok) {
            ArtistUndoResult.Undone(
                journalId = entry.journalId,
                restoredCredits = before.size,
                preservedManualEdits = manualAudit.preservedLaterEdits,
            )
        } else {
            ArtistUndoResult.Conflict(
                "No se puede deshacer automáticamente: uno o más créditos fueron modificados después de la unificación.",
            )
        }
    }

    private data class ManualSlotAuditOutcome(
        val preservedLaterEdits: Int = 0,
        val conflictReason: String? = null,
    )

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

        val selections = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllArtworkSelectionsForCredits(libraryId, chunk) }
        val links = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllArtworkLinksForCredits(libraryId, chunk) }
        val enrichments = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllEnrichmentsForCredits(libraryId, chunk) }
        val libraryArtworkRev = store.artworkRevision(libraryId) ?: 0L

        val linksByKey = links.groupBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
        val enrichmentByKey = enrichments.associateBy { it.creditKey to it.albumGroupKey }
        val snapshots = mutableListOf<ArtistManualSlotSnapshot>()
        val recordedSelectionKeys = mutableSetOf<Triple<String, String, String>>()

        selections.forEach { sel ->
            val key = Triple(sel.creditKey, sel.albumGroupKey, sel.slot)
            recordedSelectionKeys += key
            val slotLinks = linksByKey[key].orEmpty()
            val enrichment = enrichmentByKey[sel.creditKey to sel.albumGroupKey]
            snapshots += ArtistManualSlotSnapshot(
                libraryId = libraryId,
                normalizedCreditKey = sel.creditKey,
                albumGroupKey = sel.albumGroupKey,
                slot = sel.slot,
                mutatedByMerge = false,
                manuallyChosen = sel.manuallyChosen,
                assetId = sel.assetId,
                confirmedMbid = sel.confirmedMbid,
                focusX = sel.focusX,
                focusY = sel.focusY,
                selectionRevision = sel.revision,
                selectionUpdatedAtMs = sel.updatedAtMs,
                linkCount = slotLinks.size,
                latestLinkAtMs = slotLinks.maxOfOrNull { it.linkedAtMs } ?: 0L,
                enrichmentSavedAtMs = enrichment?.savedAtMs,
                libraryArtworkRevision = libraryArtworkRev,
            )
        }
        // Record orphan artwork link rows that lack a selection row.
        linksByKey.forEach { (key, slotLinks) ->
            if (key !in recordedSelectionKeys) {
                snapshots += ArtistManualSlotSnapshot(
                    libraryId = libraryId,
                    normalizedCreditKey = key.first,
                    albumGroupKey = key.second,
                    slot = key.third,
                    mutatedByMerge = false,
                    manuallyChosen = false,
                    confirmedMbid = slotLinks.firstOrNull()?.confirmedMbid,
                    linkCount = slotLinks.size,
                    latestLinkAtMs = slotLinks.maxOfOrNull { it.linkedAtMs } ?: 0L,
                    libraryArtworkRevision = libraryArtworkRev,
                )
            }
        }
        // Always record biography/profile rows independently of artwork selections so
        // concurrent biography updates/deletions are never masked by a thumbnail slot.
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
        snapshots: List<ArtistManualSlotSnapshot>,
        mergedNormalizedCredits: List<String>,
    ): ManualSlotAuditOutcome {
        val store = enrichmentDao
        if (store == null) {
            return if (snapshots.isNotEmpty()) {
                ManualSlotAuditOutcome(
                    conflictReason = "No se puede verificar la protección de slots manuales sin acceso al almacén de enriquecimiento.",
                )
            } else ManualSlotAuditOutcome()
        }
        // Validate snapshot integrity (library match, lowercase normalization, uniqueness).
        val seenKeys = mutableSetOf<Triple<String, String, String>>()
        for (snap in snapshots) {
            if (snap.libraryId != libraryId ||
                snap.normalizedCreditKey.isBlank() ||
                snap.normalizedCreditKey != snap.normalizedCreditKey.trim().lowercase(Locale.ROOT) ||
                snap.slot.isBlank() ||
                !seenKeys.add(Triple(snap.normalizedCreditKey, snap.albumGroupKey, snap.slot))
            ) {
                return ManualSlotAuditOutcome(
                    conflictReason = "Registro de slots manuales inválido o inconsistente; rollback cancelado.",
                )
            }
        }

        val normalizedKeys = (snapshots.map { it.normalizedCreditKey } + mergedNormalizedCredits)
            .filter { it.isNotBlank() }
            .distinct()
        if (normalizedKeys.isEmpty()) return ManualSlotAuditOutcome()

        val liveSelections = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllArtworkSelectionsForCredits(libraryId, chunk) }
            .associateBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
        val liveLinksByKey = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllArtworkLinksForCredits(libraryId, chunk) }
            .groupBy { Triple(it.creditKey, it.albumGroupKey, it.slot) }
        val liveEnrichments = normalizedKeys.chunked(CREDIT_QUERY_CHUNK_SIZE)
            .flatMap { chunk -> store.getAllEnrichmentsForCredits(libraryId, chunk) }
            .associateBy { it.creditKey to it.albumGroupKey }

        var preservedLaterEdits = 0
        for (snap in snapshots) {
            if (snap.slot == BIOGRAPHY_PROFILE_SLOT) {
                val liveEnr = liveEnrichments[snap.normalizedCreditKey to snap.albumGroupKey]
                val changedLater = when {
                    liveEnr == null && snap.enrichmentSavedAtMs != null -> true
                    liveEnr != null -> snap.enrichmentSavedAtMs == null ||
                        liveEnr.savedAtMs != snap.enrichmentSavedAtMs ||
                        liveEnr.confirmedMbid != snap.confirmedMbid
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
            val liveLinkCount = liveLinks.size
            val liveLatestLinkAtMs = liveLinks.maxOfOrNull { it.linkedAtMs } ?: 0L
            val changedLater = when {
                liveSel == null && snap.assetId != null -> true
                liveSel != null && snap.assetId == null -> true
                liveSel != null -> liveSel.revision != snap.selectionRevision ||
                    liveSel.updatedAtMs != snap.selectionUpdatedAtMs ||
                    liveSel.assetId != snap.assetId ||
                    liveSel.confirmedMbid != snap.confirmedMbid ||
                    liveSel.manuallyChosen != snap.manuallyChosen ||
                    liveSel.focusX != snap.focusX ||
                    liveSel.focusY != snap.focusY
                else -> false
            } || liveLinkCount != snap.linkCount || liveLatestLinkAtMs != snap.latestLinkAtMs
            if (changedLater) {
                if (snap.mutatedByMerge) {
                    return ManualSlotAuditOutcome(
                        conflictReason = "Se detectó una edición manual posterior en retrato/arte; rollback cancelado para protegerla.",
                    )
                }
                preservedLaterEdits++
            }
        }
        // Also detect post-merge newly created artwork selections or biography rows not present in snapshot.
        preservedLaterEdits += liveSelections.keys.count { it !in seenKeys }
        preservedLaterEdits += liveEnrichments.keys.count { (creditKey, groupKey) ->
            Triple(creditKey, groupKey, BIOGRAPHY_PROFILE_SLOT) !in seenKeys
        }
        return ManualSlotAuditOutcome(preservedLaterEdits = preservedLaterEdits)
    }

    companion object {
        const val BIOGRAPHY_PROFILE_SLOT = "BIOGRAPHY_PROFILE"
        private const val CREDIT_QUERY_CHUNK_SIZE = 400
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
