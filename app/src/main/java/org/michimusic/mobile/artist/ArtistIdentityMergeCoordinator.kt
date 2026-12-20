package org.michimusic.mobile.artist

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

sealed interface ArtistUndoResult {
    data class Undone(val journalId: String, val restoredCredits: Int) : ArtistUndoResult
    data class Conflict(val reasonEs: String) : ArtistUndoResult
}

/**
 * Reversible, CAS-guarded Artist Identity Merge & Undo coordinator (Annex C R4.2 / F03).
 *
 * Strictly preserves:
 * - TrackIdentity, audio files, tags, albums, playlists, ratings, queue & playback.
 * - Homonym separation (never auto-merges by normalized name).
 * - Local-only offline merges (never fabricates an external MBID).
 * - Delta Undo with CAS revision checks (never clobbers newer tracks or independent edits).
 */
class ArtistIdentityMergeCoordinator(
    private val dao: ArtistIdentityDao,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    private val mbidUuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    fun buildPreview(
        libraryId: String,
        preferredName: String,
        credits: List<ArtistMergeCreditInput>,
        externalMbid: String? = null,
        existingTargetIdentityId: String? = null,
    ): ArtistMergePreview? {
        val cleanName = preferredName.trim()
        val distinctCredits = credits.filter { it.literalCredit.isNotBlank() && it.occurrenceCount >= 0 }
            .distinctBy { it.creditKey }
        if (libraryId.isBlank() || cleanName.isBlank() || distinctCredits.isEmpty()) return null
        val cleanMbid = externalMbid?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanMbid != null && !mbidUuidRegex.matches(cleanMbid)) return null
        val localOnly = cleanMbid == null
        val targetId = existingTargetIdentityId?.takeIf { it.isNotBlank() }
            ?: "aid_${UUID.randomUUID()}"
        val total = distinctCredits.sumOf { it.occurrenceCount }
        val explanation = if (localOnly) {
            "Unificación solo local de ${distinctCredits.size} crédito(s) ($total pistas conservadas). Sin MBID externo."
        } else {
            "Unificación verificada de ${distinctCredits.size} crédito(s) ($total pistas conservadas) hacia identidad externa."
        }
        return ArtistMergePreview(
            libraryId = libraryId,
            targetIdentityId = targetId,
            preferredName = cleanName,
            externalMbid = cleanMbid,
            isLocalOnly = localOnly,
            credits = distinctCredits,
            totalOccurrences = total,
            explanationEs = explanation,
        )
    }

    suspend fun commitMerge(
        preview: ArtistMergePreview,
        catalogueEpoch: Long,
        userLocked: Boolean = true,
    ): ArtistMergeCommitResult {
        if (preview.credits.isEmpty() || preview.libraryId.isBlank()) {
            return ArtistMergeCommitResult.Rejected("Vista previa inválida o sin créditos.")
        }
        val existingGroup = dao.getGroup(preview.libraryId, preview.targetIdentityId)
        val existingAliases = dao.getAliasesByCreditKeys(
            preview.libraryId,
            preview.credits.map { it.creditKey },
        ).associateBy { it.creditKey }

        val now = clock()
        val group = ArtistIdentityGroupRecord(
            libraryId = preview.libraryId,
            identityId = preview.targetIdentityId,
            preferredName = preview.preferredName,
            externalMbid = preview.externalMbid,
            origin = if (preview.isLocalOnly) "LOCAL_USER_MERGED" else "EXTERNAL_VERIFIED",
            provenance = if (preview.isLocalOnly) "user_manual_local" else "user_confirmed_mbid",
            evidenceLevel = if (preview.isLocalOnly) "LOCAL_ONLY" else "ARTIST_PROFILE_RESOLVED",
            userLocked = userLocked,
            revision = existingGroup?.revision ?: 1L,
            updatedAtMs = now,
        )

        val beforeSnapshots = mutableListOf<ArtistIdentityBindingSnapshot>()
        val afterSnapshots = mutableListOf<ArtistIdentityBindingSnapshot>()
        val newAliases = mutableListOf<ArtistIdentityAliasRecord>()
        val priorGroupCache = mutableMapOf<String, ArtistIdentityGroupSnapshot?>()

        for (credit in preview.credits) {
            val prev = existingAliases[credit.creditKey]
            val prevGroupSnap = prev?.identityId?.let { prevId ->
                priorGroupCache.getOrPut(prevId) {
                    dao.getGroup(preview.libraryId, prevId)?.let { g ->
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
            beforeSnapshots += ArtistIdentityBindingSnapshot(
                creditKey = credit.creditKey,
                literalCredit = prev?.literalCredit ?: credit.literalCredit,
                previousIdentityId = prev?.identityId,
                occurrenceCount = prev?.occurrenceCount ?: credit.occurrenceCount,
                previousRevision = prev?.revision,
                newRevision = nextRev,
                previousGroupSnapshot = prevGroupSnap,
            )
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

        val journalId = "amj_${UUID.randomUUID()}"
        val journal = ArtistIdentityMergeJournalRecord(
            journalId = journalId,
            libraryId = preview.libraryId,
            targetIdentityId = preview.targetIdentityId,
            beforeBindingsJson = json.encodeToString(beforeSnapshots),
            afterBindingsJson = json.encodeToString(afterSnapshots),
            // Manual photo/bio slot bindings are outside merge scope until manual-slot journal wiring is enabled.
            affectedManualSlotsJson = "[]",
            catalogueEpoch = catalogueEpoch,
            status = "APPLIED",
            createdAtMs = now,
        )

        val expectedAliasRevs = preview.credits.associate { it.creditKey to existingAliases[it.creditKey]?.revision }
        val ok = dao.commitMergeAtomic(
            group = group,
            expectedGroupRevision = existingGroup?.revision,
            expectedAliasRevisions = expectedAliasRevs,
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
            ArtistUndoResult.Undone(journalId = entry.journalId, restoredCredits = before.size)
        } else {
            ArtistUndoResult.Conflict(
                "No se puede deshacer automáticamente: uno o más créditos fueron modificados después de la unificación.",
            )
        }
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
