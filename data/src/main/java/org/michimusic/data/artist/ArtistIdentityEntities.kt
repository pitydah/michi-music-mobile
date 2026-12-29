package org.michimusic.data.artist

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Durable Artist Identity group scoped to one authorized library (Annex C R4.2 / F02–F03).
 *
 * Intentionally has NO global UNIQUE constraint on `preferredName` or any normalized text:
 * homonyms remain distinct identities even when sharing identical display names.
 */
@Entity(
    tableName = "artist_identity_group",
    primaryKeys = ["libraryId", "identityId"],
    indices = [
        Index(value = ["libraryId", "externalMbid"]),
    ],
)
data class ArtistIdentityGroupRecord(
    val libraryId: String,
    val identityId: String,
    val preferredName: String,
    val externalMbid: String? = null,
    /** EXTERNAL_VERIFIED, LOCAL_USER_MERGED, VARIANT_CONFIRMED */
    val origin: String,
    val provenance: String,
    /** ARTIST_PROFILE_RESOLVED, TRACK_CORROBORATED, LOCAL_ONLY */
    val evidenceLevel: String,
    val userLocked: Boolean = false,
    val revision: Long = 1L,
    val updatedAtMs: Long,
)

/** Maps one exact literal credit key inside one library to a unified identity group. */
@Entity(
    tableName = "artist_identity_alias",
    primaryKeys = ["libraryId", "creditKey"],
    indices = [
        Index(value = ["libraryId", "identityId"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ArtistIdentityGroupRecord::class,
            parentColumns = ["libraryId", "identityId"],
            childColumns = ["libraryId", "identityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArtistIdentityAliasRecord(
    val libraryId: String,
    val creditKey: String,
    val literalCredit: String,
    val identityId: String,
    val occurrenceCount: Int,
    val revision: Long = 1L,
)

/**
 * Exact delta journal enabling reversible CAS-checked Undo of artist unifications.
 * Never mutates audio files, tags, TrackIdentity, playlists, or unrelated later edits.
 */
@Entity(
    tableName = "artist_identity_merge_journal",
    primaryKeys = ["journalId"],
    indices = [
        Index(value = ["libraryId", "targetIdentityId"]),
        Index(value = ["libraryId", "status"]),
    ],
)
data class ArtistIdentityMergeJournalRecord(
    val journalId: String,
    val libraryId: String,
    val targetIdentityId: String,
    val beforeBindingsJson: String,
    val afterBindingsJson: String,
    val affectedManualSlotsJson: String,
    val catalogueEpoch: Long,
    /** APPLIED or UNDONE */
    val status: String,
    val createdAtMs: Long,
    val undoneAtMs: Long? = null,
)

@Dao
interface ArtistIdentityDao {
    @Query("SELECT * FROM artist_identity_group WHERE libraryId = :libraryId ORDER BY preferredName COLLATE NOCASE ASC")
    fun observeGroups(libraryId: String): Flow<List<ArtistIdentityGroupRecord>>

    @Query("SELECT * FROM artist_identity_group WHERE libraryId = :libraryId ORDER BY preferredName COLLATE NOCASE ASC")
    suspend fun getGroups(libraryId: String): List<ArtistIdentityGroupRecord>

    @Query("SELECT * FROM artist_identity_group WHERE libraryId = :libraryId AND identityId = :identityId")
    suspend fun getGroup(libraryId: String, identityId: String): ArtistIdentityGroupRecord?

    @Query("SELECT * FROM artist_identity_alias WHERE libraryId = :libraryId ORDER BY creditKey ASC")
    fun observeAliases(libraryId: String): Flow<List<ArtistIdentityAliasRecord>>

    @Query("SELECT * FROM artist_identity_alias WHERE libraryId = :libraryId ORDER BY creditKey ASC")
    suspend fun getAliases(libraryId: String): List<ArtistIdentityAliasRecord>

    @Query("SELECT * FROM artist_identity_album_binding WHERE libraryId = :libraryId ORDER BY albumKey ASC, creditKey ASC")
    fun observeAlbumBindings(libraryId: String): Flow<List<ArtistIdentityAlbumBindingRecord>>

    @Query("SELECT * FROM artist_identity_album_binding WHERE libraryId = :libraryId ORDER BY albumKey ASC, creditKey ASC")
    suspend fun getAlbumBindings(libraryId: String): List<ArtistIdentityAlbumBindingRecord>

    @Query("SELECT * FROM artist_identity_album_binding WHERE libraryId = :libraryId AND identityId = :identityId")
    suspend fun getAlbumBindingsForIdentity(libraryId: String, identityId: String): List<ArtistIdentityAlbumBindingRecord>

    @Query("SELECT * FROM artist_identity_album_binding WHERE libraryId = :libraryId AND creditKey = :creditKey")
    suspend fun getAlbumBindingsForCredit(libraryId: String, creditKey: String): List<ArtistIdentityAlbumBindingRecord>

    @Query("SELECT * FROM artist_identity_album_binding WHERE libraryId = :libraryId AND albumKey IN (:albumKeys)")
    suspend fun getAlbumBindingsByAlbums(libraryId: String, albumKeys: List<String>): List<ArtistIdentityAlbumBindingRecord>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAlbumBindings(bindings: List<ArtistIdentityAlbumBindingRecord>)

    @Query("DELETE FROM artist_identity_album_binding WHERE libraryId = :libraryId AND albumKey = :albumKey AND creditKey = :creditKey")
    suspend fun deleteAlbumBinding(libraryId: String, albumKey: String, creditKey: String): Int

    @Query("DELETE FROM artist_identity_album_binding WHERE libraryId = :libraryId AND identityId = :identityId")
    suspend fun deleteAlbumBindingsForIdentity(libraryId: String, identityId: String): Int

    @Query("SELECT * FROM artist_identity_veto WHERE libraryId = :libraryId AND active = 1 ORDER BY createdAtMs DESC")
    suspend fun getActiveVetoes(libraryId: String): List<ArtistIdentityVetoRecord>

    @Query("SELECT * FROM artist_identity_veto WHERE libraryId = :libraryId AND active = 1 ORDER BY createdAtMs DESC")
    fun observeActiveVetoes(libraryId: String): Flow<List<ArtistIdentityVetoRecord>>

    @Query("SELECT * FROM artist_identity_veto WHERE libraryId = :libraryId AND vetoPairKey = :vetoPairKey LIMIT 1")
    suspend fun getVeto(libraryId: String, vetoPairKey: String): ArtistIdentityVetoRecord?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVeto(veto: ArtistIdentityVetoRecord)

    @Query("UPDATE artist_identity_veto SET active = 0 WHERE libraryId = :libraryId AND vetoPairKey = :vetoPairKey")
    suspend fun deactivateVeto(libraryId: String, vetoPairKey: String): Int

    /** Coherent transactional snapshot of groups + aliases (read-only; Room v20+ compatible). */
    @Transaction
    suspend fun getGroupsAndAliasesSnapshot(
        libraryId: String,
    ): Pair<List<ArtistIdentityGroupRecord>, List<ArtistIdentityAliasRecord>> =
        getGroups(libraryId) to getAliases(libraryId)

    /** Coherent transactional snapshot of groups, aliases, album bindings, and active vetoes (v21). */
    @Transaction
    suspend fun getFullIdentitySnapshot(
        libraryId: String,
    ): Triple<List<ArtistIdentityGroupRecord>, List<ArtistIdentityAliasRecord>, List<ArtistIdentityAlbumBindingRecord>> =
        Triple(getGroups(libraryId), getAliases(libraryId), getAlbumBindings(libraryId))

    @Query("SELECT * FROM artist_identity_alias WHERE libraryId = :libraryId AND identityId = :identityId")
    suspend fun getAliasesForIdentity(libraryId: String, identityId: String): List<ArtistIdentityAliasRecord>

    @Query("SELECT * FROM artist_identity_alias WHERE libraryId = :libraryId AND creditKey IN (:creditKeys)")
    suspend fun getAliasesByCreditKeys(libraryId: String, creditKeys: List<String>): List<ArtistIdentityAliasRecord>

    suspend fun getAliasesByCreditKeysChunked(
        libraryId: String,
        creditKeys: List<String>,
        chunkSize: Int = 400,
    ): List<ArtistIdentityAliasRecord> =
        creditKeys.distinct().chunked(chunkSize).flatMap { chunk ->
            getAliasesByCreditKeys(libraryId, chunk)
        }

    suspend fun deleteAliasesChunked(
        libraryId: String,
        creditKeys: List<String>,
        chunkSize: Int = 400,
    ) {
        creditKeys.distinct().chunked(chunkSize).forEach { chunk ->
            deleteAliases(libraryId, chunk)
        }
    }

    @Query("SELECT * FROM artist_identity_merge_journal WHERE libraryId = :libraryId ORDER BY createdAtMs DESC")
    suspend fun getJournalForLibrary(libraryId: String): List<ArtistIdentityMergeJournalRecord>

    @Query("SELECT * FROM artist_identity_merge_journal WHERE journalId = :journalId")
    suspend fun getJournalEntry(journalId: String): ArtistIdentityMergeJournalRecord?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertGroupIfAbsent(group: ArtistIdentityGroupRecord): Long

    @Update
    suspend fun updateGroup(group: ArtistIdentityGroupRecord): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAliases(aliases: List<ArtistIdentityAliasRecord>)

    @Query("DELETE FROM artist_identity_alias WHERE libraryId = :libraryId AND creditKey IN (:creditKeys)")
    suspend fun deleteAliases(libraryId: String, creditKeys: List<String>)

    @Query("DELETE FROM artist_identity_group WHERE libraryId = :libraryId AND identityId = :identityId")
    suspend fun deleteGroup(libraryId: String, identityId: String): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertJournal(entry: ArtistIdentityMergeJournalRecord)

    @Query("UPDATE artist_identity_merge_journal SET status = 'UNDONE', undoneAtMs = :undoneAtMs WHERE journalId = :journalId AND status = 'APPLIED'")
    suspend fun markJournalUndone(journalId: String, undoneAtMs: Long): Int

    @Transaction
    suspend fun commitMergeAtomic(
        group: ArtistIdentityGroupRecord,
        expectedGroupRevision: Long?,
        expectedAliasRevisions: Map<String, Long?>,
        aliases: List<ArtistIdentityAliasRecord>,
        journal: ArtistIdentityMergeJournalRecord,
        albumBindings: List<ArtistIdentityAlbumBindingRecord> = emptyList(),
        expectedAlbumBindingRevisions: Map<Pair<String, String>, Long?> = emptyMap(),
    ): Boolean {
        val existing = getGroup(group.libraryId, group.identityId)
        if (expectedGroupRevision == null) {
            if (existing != null) return false
        } else {
            if (existing?.revision != expectedGroupRevision) return false
        }
        if (existing?.externalMbid != null && existing.externalMbid != group.externalMbid) {
            return false
        }
        // Full CAS check on every alias row inside the transaction (chunked to stay below SQLite bind limits).
        val currentAliases = getAliasesByCreditKeysChunked(group.libraryId, aliases.map { it.creditKey })
            .associateBy { it.creditKey }
        for (alias in aliases) {
            val expectedRev = expectedAliasRevisions[alias.creditKey]
            val actualRev = currentAliases[alias.creditKey]?.revision
            if (expectedRev != actualRev) return false
        }
        // R513-04: Full CAS check on every album binding row inside the transaction.
        if (albumBindings.isNotEmpty() && expectedAlbumBindingRevisions.isNotEmpty()) {
            val currentBindings = albumBindings.map { it.albumKey }.distinct()
                .chunked(200)
                .flatMap { chunk -> getAlbumBindingsByAlbums(group.libraryId, chunk) }
                .associateBy { it.albumKey to it.creditKey }
            for (binding in albumBindings) {
                val key = binding.albumKey to binding.creditKey
                if (key in expectedAlbumBindingRevisions) {
                    val expectedRev = expectedAlbumBindingRevisions[key]
                    val actualRev = currentBindings[key]?.revision
                    if (expectedRev != actualRev) return false
                }
            }
        }
        if (existing == null) {
            if (insertGroupIfAbsent(group) == -1L) return false
        } else {
            if (updateGroup(group.copy(revision = existing.revision + 1L)) != 1) return false
        }
        if (aliases.isNotEmpty()) {
            upsertAliases(aliases)
        }
        if (albumBindings.isNotEmpty()) {
            albumBindings.chunked(200).forEach { upsertAlbumBindings(it) }
        }
        insertJournal(journal)
        return true
    }

    @Query("SELECT COUNT(*) FROM artist_identity_merge_journal WHERE libraryId = :libraryId AND targetIdentityId = :identityId AND status = 'APPLIED'")
    suspend fun countAppliedJournalsForGroup(libraryId: String, identityId: String): Int

    @Transaction
    suspend fun deleteGroupIfUnreferenced(libraryId: String, identityId: String): Boolean {
        if (getAliasesForIdentity(libraryId, identityId).isNotEmpty()) return false
        if (getAlbumBindingsForIdentity(libraryId, identityId).isNotEmpty()) return false
        if (countAppliedJournalsForGroup(libraryId, identityId) > 0) return false
        return deleteGroup(libraryId, identityId) == 1
    }

    @Transaction
    suspend fun undoMergeAtomic(
        journalId: String,
        libraryId: String,
        targetIdentityId: String,
        expectedAfterKeysAndRevs: Map<String, Long>,
        restoreAliases: List<ArtistIdentityAliasRecord>,
        deleteCreditKeys: List<String>,
        undoneAtMs: Long,
        recreateGroups: List<ArtistIdentityGroupRecord> = emptyList(),
        restoreAlbumBindings: List<ArtistIdentityAlbumBindingRecord> = emptyList(),
        deleteAlbumBindingKeys: List<Pair<String, String>> = emptyList(),
    ): Boolean {
        if (expectedAfterKeysAndRevs.isEmpty() && deleteAlbumBindingKeys.isEmpty() && restoreAlbumBindings.isEmpty()) {
            return false
        }
        val entry = getJournalEntry(journalId) ?: return false
        if (entry.status != "APPLIED" || entry.libraryId != libraryId || entry.targetIdentityId != targetIdentityId) {
            return false
        }
        // CAS verification: if any alias was modified independently since the merge, refuse blind undo.
        if (expectedAfterKeysAndRevs.isNotEmpty()) {
            val currentAliases = getAliasesByCreditKeysChunked(libraryId, expectedAfterKeysAndRevs.keys.toList())
            if (currentAliases.size != expectedAfterKeysAndRevs.size) return false
            for (alias in currentAliases) {
                val expectedRev = expectedAfterKeysAndRevs[alias.creditKey] ?: return false
                if (alias.identityId != targetIdentityId || alias.revision != expectedRev) {
                    return false
                }
            }
        }
        // Recreate any prior group that was removed since the merge so restoring aliases never fails FK constraints.
        for (group in recreateGroups) {
            if (group.libraryId == libraryId && getGroup(libraryId, group.identityId) == null) {
                insertGroupIfAbsent(group)
            }
        }
        if (deleteCreditKeys.isNotEmpty()) {
            deleteAliasesChunked(libraryId, deleteCreditKeys)
        }
        if (restoreAliases.isNotEmpty()) {
            upsertAliases(restoreAliases)
        }
        for ((albumKey, creditKey) in deleteAlbumBindingKeys) {
            deleteAlbumBinding(libraryId, albumKey, creditKey)
        }
        if (restoreAlbumBindings.isNotEmpty()) {
            restoreAlbumBindings.chunked(200).forEach { upsertAlbumBindings(it) }
        }
        if (markJournalUndone(journalId, undoneAtMs) != 1) return false
        // Only clean up the target group if zero aliases, zero album bindings, and zero active journals still reference it.
        if (getAliasesForIdentity(libraryId, targetIdentityId).isEmpty() &&
            getAlbumBindingsForIdentity(libraryId, targetIdentityId).isEmpty() &&
            countAppliedJournalsForGroup(libraryId, targetIdentityId) == 0
        ) {
            deleteGroup(libraryId, targetIdentityId)
        }
        return true
    }
}
