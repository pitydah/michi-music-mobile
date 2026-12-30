package org.michimusic.data.artist

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Album-scoped artist identity binding (Artist Enrichment R5.1, Room v20 -> v21).
 *
 * Resolves homonyms sharing the exact same literal `creditKey` inside one library (E17):
 * two distinct `identityId` groups may bind the same `creditKey` to different `albumKey`s
 * without colliding on `(libraryId, creditKey)`.
 */
@Entity(
    tableName = "artist_identity_album_binding",
    primaryKeys = ["libraryId", "albumKey", "creditKey"],
    indices = [
        Index(value = ["libraryId", "identityId"]),
        Index(value = ["libraryId", "creditKey"]),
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
data class ArtistIdentityAlbumBindingRecord(
    val libraryId: String,
    val albumKey: String,
    val creditKey: String,
    val literalCredit: String,
    val identityId: String,
    /** LOCAL_ONLY, ARTIST_PROFILE_RESOLVED, TRACK_CORROBORATED */
    val evidenceLevel: String,
    val revision: Long = 1L,
    val updatedAtMs: Long,
)

/**
 * Persistent "Keep Separate" veto between two artist contexts (E21, E53).
 * Survives rescans, new evidence, and cold restarts until voluntarily revoked by the user.
 */
@Entity(
    tableName = "artist_identity_veto",
    primaryKeys = ["libraryId", "vetoPairKey"],
    indices = [
        Index(value = ["libraryId", "active"]),
    ],
)
data class ArtistIdentityVetoRecord(
    val libraryId: String,
    /** Canonical sorted pair key `"$leftContextKey\u0000$rightContextKey"` with `left < right`. */
    val vetoPairKey: String,
    val leftCreditKey: String,
    val rightCreditKey: String,
    val leftAlbumScope: String,
    val rightAlbumScope: String,
    val reason: String,
    val createdAtMs: Long,
    val active: Boolean = true,
)

/**
 * Durable batch enrichment session record (R5.1 §10.1, E27–E34, E51, E60, E62–E63).
 * Persisted in Room so progress, approvals, quota timers, and field permissions survive
 * rotation, navigation, cancellation, and process death.
 */
@Entity(
    tableName = "artist_enrichment_session",
    primaryKeys = ["sessionId"],
    indices = [
        Index(value = ["libraryScopeKey", "updatedAtMs"]),
        Index(value = ["status"]),
    ],
)
data class ArtistEnrichmentSessionRecord(
    val sessionId: String,
    /** `"all"` or `"one:<libraryId>"` or `"selection:<hash>"`. */
    val libraryScopeKey: String,
    /** INTELLIGENT, IDENTIFY, UNIFY, DOWNLOAD, UPDATE, REPAIR, COMPLETE_NEW */
    val mode: String,
    val allowIdentifyPending: Boolean,
    val allowSendTitlesForDisambiguation: Boolean,
    val allowBiography: Boolean,
    val allowPortrait: Boolean,
    val allowHero: Boolean,
    val rootSourceId: String,
    val rootEpoch: Long,
    val catalogRevision: Long,
    val selectionEpoch: Long,
    /**
     * PLANNING, AWAITING_APPROVAL, RUNNING, PAUSED_NETWORK, PAUSED_QUOTA,
     * PAUSED_STORAGE, CANCELLED, COMPLETED, CONTEXT_INVALIDATED
     */
    val status: String,
    val approvalCount: Int = 0,
    val consentIssuedAtMs: Long,
    val consentExpiresAtMs: Long,
    val quotaRetryAtMs: Long = 0L,
    val workerGeneration: Long = 1L,
    val createdAtMs: Long,
    val updatedAtMs: Long,
)

/**
 * Durable per-unit state inside an enrichment session (R5.1 E26–E28, E38–E40, E60, E65).
 * Tracks classification, approval, independent field statuses, and generation fencing.
 */
@Entity(
    tableName = "artist_enrichment_unit",
    primaryKeys = ["sessionId", "unitId"],
    indices = [
        Index(value = ["sessionId", "classification"]),
        Index(value = ["sessionId", "approvalState"]),
        Index(value = ["libraryId", "identityId"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = ArtistEnrichmentSessionRecord::class,
            parentColumns = ["sessionId"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ArtistEnrichmentUnitRecord(
    val sessionId: String,
    val unitId: String,
    val libraryId: String?,
    /** GROUP_PROPOSAL, SINGLE_CREDIT, CONFIRMED_IDENTITY, EXCEPTION */
    val unitKind: String,
    val displayName: String,
    val creditsJson: String,
    val albumIdsJson: String,
    val trackIdsJson: String,
    /**
     * RESUELTA, ALTA_CONFIANZA, PROBABLE, AMBIGUA_CONFLICTO,
     * SOLO_LOCAL, SIN_FUENTE, BLOQUEADA, ERROR_TEMPORAL
     */
    val classification: String,
    /** TRACK_CORROBORATED, ARTIST_PROFILE_RESOLVED, LOCAL_ONLY, NONE */
    val evidenceLevel: String,
    val proposedMbid: String? = null,
    val proposedPreferredName: String? = null,
    val candidatesJson: String = "[]",
    /**
     * PENDING, APPROVED, EXCLUDED, DEFERRED, DISMISSED,
     * KEPT_SEPARATE, APPLIED, NOT_APPLICABLE
     */
    val approvalState: String,
    val identityId: String? = null,
    val associationId: String? = null,
    /** PENDING, READY, ABSENT, ERROR, PROTECTED_MANUAL, EXCLUDED, SKIPPED_CURRENT, NOT_REQUESTED */
    val bioStatus: String = "NOT_REQUESTED",
    val portraitStatus: String = "NOT_REQUESTED",
    val heroStatus: String = "NOT_REQUESTED",
    val bioReason: String? = null,
    val portraitReason: String? = null,
    val heroReason: String? = null,
    val bioExcludedByUser: Boolean = false,
    val portraitExcludedByUser: Boolean = false,
    val heroExcludedByUser: Boolean = false,
    val explanationEs: String = "",
    /** Serialized local evidence (`albumTitles`, `trackTitles`, embedded MBIDs, `creditAlbums`) for cold resume. */
    val localEvidenceJson: String = "{}",
    val workerGeneration: Long = 1L,
    val updatedAtMs: Long,
)

/**
 * Durable per-library, per-identity/credit field exclusion (AE-AUD07 / E65).
 * Survives session completion, cancellation, and cold restarts so a new
 * enrichment session never resurrects a user-excluded bio, portrait, or hero.
 *
 * `targetKey` uses canonical prefixes:
 * - `"id:<identityId>"`
 * - `"mbid:<canonicalMbid>"`
 * - `"credit:<normalizedCreditKey>"`
 */
@Entity(
    tableName = "artist_enrichment_field_exclusion",
    primaryKeys = ["libraryId", "targetKey", "field"],
    indices = [
        Index(value = ["libraryId", "active"]),
    ],
)
data class ArtistEnrichmentFieldExclusionRecord(
    val libraryId: String,
    val targetKey: String,
    /** BIOGRAPHY, PORTRAIT, HERO */
    val field: String,
    val excluded: Boolean,
    val updatedAtMs: Long,
    val active: Boolean = true,
)

@Dao
interface ArtistEnrichmentSessionDao {
    @Upsert
    suspend fun upsertSession(session: ArtistEnrichmentSessionRecord)

    @Query("SELECT * FROM artist_enrichment_session WHERE sessionId = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: String): ArtistEnrichmentSessionRecord?

    @Query("SELECT * FROM artist_enrichment_session WHERE libraryScopeKey = :scopeKey ORDER BY updatedAtMs DESC LIMIT 1")
    suspend fun latestSessionForScope(scopeKey: String): ArtistEnrichmentSessionRecord?

    @Query("SELECT * FROM artist_enrichment_session WHERE libraryScopeKey = :scopeKey ORDER BY updatedAtMs DESC LIMIT 1")
    fun observeLatestSessionForScope(scopeKey: String): Flow<ArtistEnrichmentSessionRecord?>

    @Query("SELECT * FROM artist_enrichment_session ORDER BY updatedAtMs DESC LIMIT :limit")
    suspend fun recentSessions(limit: Int = 20): List<ArtistEnrichmentSessionRecord>

    @Query("""
        SELECT * FROM artist_enrichment_session
        WHERE status NOT IN (:terminalStatuses)
        ORDER BY updatedAtMs DESC
    """)
    suspend fun activeOrRecoverableSessions(terminalStatuses: List<String>): List<ArtistEnrichmentSessionRecord>

    @Query("""
        UPDATE artist_enrichment_session
        SET status = :status, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun updateSessionStatus(
        sessionId: String,
        status: String,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_session
        SET status = :status, quotaRetryAtMs = :quotaRetryAtMs, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun updateSessionQuotaPause(
        sessionId: String,
        status: String,
        quotaRetryAtMs: Long,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_session
        SET workerGeneration = workerGeneration + 1, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun bumpWorkerGeneration(
        sessionId: String,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_session
        SET consentIssuedAtMs = :issuedAtMs, consentExpiresAtMs = :expiresAtMs,
            workerGeneration = workerGeneration + 1, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun renewConsentAndBumpGeneration(
        sessionId: String,
        issuedAtMs: Long,
        expiresAtMs: Long,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_session
        SET approvalCount = approvalCount + 1, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId
    """)
    suspend fun incrementApprovalCount(sessionId: String, updatedAtMs: Long): Int

    @Query("DELETE FROM artist_enrichment_session WHERE sessionId = :sessionId")
    suspend fun deleteSession(sessionId: String): Int

    @Upsert
    suspend fun upsertUnits(units: List<ArtistEnrichmentUnitRecord>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replaceUnit(unit: ArtistEnrichmentUnitRecord)

    @Query("SELECT * FROM artist_enrichment_unit WHERE sessionId = :sessionId ORDER BY unitId ASC")
    suspend fun getUnits(sessionId: String): List<ArtistEnrichmentUnitRecord>

    @Query("SELECT * FROM artist_enrichment_unit WHERE sessionId = :sessionId ORDER BY unitId ASC")
    fun observeUnits(sessionId: String): Flow<List<ArtistEnrichmentUnitRecord>>

    @Query("SELECT * FROM artist_enrichment_unit WHERE sessionId = :sessionId AND unitId = :unitId LIMIT 1")
    suspend fun getUnit(sessionId: String, unitId: String): ArtistEnrichmentUnitRecord?

    @Query("""
        UPDATE artist_enrichment_unit
        SET approvalState = :approvalState,
            proposedPreferredName = COALESCE(:preferredName, proposedPreferredName),
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
    """)
    suspend fun updateUnitApproval(
        sessionId: String,
        unitId: String,
        approvalState: String,
        preferredName: String?,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET approvalState = :approvalState,
            identityId = :identityId,
            associationId = :associationId,
            classification = :classification,
            evidenceLevel = :evidenceLevel,
            bioStatus = :bioStatus,
            portraitStatus = :portraitStatus,
            heroStatus = :heroStatus,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
          AND workerGeneration <= :expectedGeneration
          AND EXISTS (
              SELECT 1 FROM artist_enrichment_session s
              WHERE s.sessionId = :sessionId AND s.workerGeneration = :expectedGeneration
          )
    """)
    suspend fun applyUnitIdentityGuarded(
        sessionId: String,
        unitId: String,
        approvalState: String,
        identityId: String,
        associationId: String?,
        classification: String,
        evidenceLevel: String,
        bioStatus: String,
        portraitStatus: String,
        heroStatus: String,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET bioStatus = :status, bioReason = :reason, workerGeneration = :expectedGeneration, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId AND bioExcludedByUser = 0
          AND EXISTS (
              SELECT 1 FROM artist_enrichment_session s
              WHERE s.sessionId = :sessionId AND s.workerGeneration = :expectedGeneration
          )
    """)
    suspend fun updateBioStatusGuarded(
        sessionId: String,
        unitId: String,
        status: String,
        reason: String?,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET portraitStatus = :status, portraitReason = :reason, workerGeneration = :expectedGeneration, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId AND portraitExcludedByUser = 0
          AND EXISTS (
              SELECT 1 FROM artist_enrichment_session s
              WHERE s.sessionId = :sessionId AND s.workerGeneration = :expectedGeneration
          )
    """)
    suspend fun updatePortraitStatusGuarded(
        sessionId: String,
        unitId: String,
        status: String,
        reason: String?,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET heroStatus = :status, heroReason = :reason, workerGeneration = :expectedGeneration, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId AND heroExcludedByUser = 0
          AND EXISTS (
              SELECT 1 FROM artist_enrichment_session s
              WHERE s.sessionId = :sessionId AND s.workerGeneration = :expectedGeneration
          )
    """)
    suspend fun updateHeroStatusGuarded(
        sessionId: String,
        unitId: String,
        status: String,
        reason: String?,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET bioExcludedByUser = :excluded, bioStatus = CASE WHEN :excluded = 1 THEN 'EXCLUDED' ELSE 'PENDING' END,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
    """)
    suspend fun setBioExcluded(sessionId: String, unitId: String, excluded: Boolean, updatedAtMs: Long): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET portraitExcludedByUser = :excluded, portraitStatus = CASE WHEN :excluded = 1 THEN 'EXCLUDED' ELSE 'PENDING' END,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
    """)
    suspend fun setPortraitExcluded(sessionId: String, unitId: String, excluded: Boolean, updatedAtMs: Long): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET heroExcludedByUser = :excluded, heroStatus = CASE WHEN :excluded = 1 THEN 'EXCLUDED' ELSE 'PENDING' END,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
    """)
    suspend fun setHeroExcluded(sessionId: String, unitId: String, excluded: Boolean, updatedAtMs: Long): Int

    @Transaction
    suspend fun replaceSessionAndUnits(
        session: ArtistEnrichmentSessionRecord,
        units: List<ArtistEnrichmentUnitRecord>,
        chunkSize: Int = 200,
    ) {
        upsertSession(session)
        units.chunked(chunkSize).forEach { chunk ->
            upsertUnits(chunk)
        }
    }

    @Query("DELETE FROM artist_enrichment_unit WHERE sessionId = :sessionId AND unitId IN (:unitIds)")
    suspend fun deleteUnitsByIds(sessionId: String, unitIds: List<String>)

    @Transaction
    suspend fun replaceGroupedUnits(
        sessionId: String,
        deleteIds: List<String>,
        upsertUnitsList: List<ArtistEnrichmentUnitRecord>,
        chunkSize: Int = 200,
    ) {
        deleteIds.chunked(chunkSize).forEach { chunk ->
            deleteUnitsByIds(sessionId, chunk)
        }
        upsertUnitsList.chunked(chunkSize).forEach { chunk ->
            upsertUnits(chunk)
        }
    }

    @Query("""
        UPDATE artist_enrichment_session
        SET consentIssuedAtMs = :issuedAtMs, consentExpiresAtMs = :expiresAtMs,
            catalogRevision = :catalogRevision, selectionEpoch = :selectionEpoch,
            workerGeneration = workerGeneration + 1, updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun renewConsentAndUpdateContext(
        sessionId: String,
        issuedAtMs: Long,
        expiresAtMs: Long,
        catalogRevision: Long,
        selectionEpoch: Long,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_session
        SET allowIdentifyPending = :allowIdentifyPending,
            allowSendTitlesForDisambiguation = :allowSendTitlesForDisambiguation,
            allowBiography = :allowBiography,
            allowPortrait = :allowPortrait,
            allowHero = :allowHero,
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND workerGeneration = :expectedGeneration
    """)
    suspend fun updateSessionPermissions(
        sessionId: String,
        allowIdentifyPending: Boolean,
        allowSendTitlesForDisambiguation: Boolean,
        allowBiography: Boolean,
        allowPortrait: Boolean,
        allowHero: Boolean,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Query("""
        UPDATE artist_enrichment_unit
        SET approvalState = :approvalState,
            proposedPreferredName = COALESCE(:preferredName, proposedPreferredName),
            updatedAtMs = :updatedAtMs
        WHERE sessionId = :sessionId AND unitId = :unitId
          AND EXISTS (
              SELECT 1 FROM artist_enrichment_session s
              WHERE s.sessionId = :sessionId AND s.workerGeneration = :expectedGeneration
          )
    """)
    suspend fun updateUnitApprovalGuarded(
        sessionId: String,
        unitId: String,
        approvalState: String,
        preferredName: String?,
        expectedGeneration: Long,
        updatedAtMs: Long,
    ): Int

    @Transaction
    suspend fun replaceUnitIfGenerationMatches(
        sessionId: String,
        expectedGeneration: Long,
        unit: ArtistEnrichmentUnitRecord,
    ): Boolean {
        val current = getSession(sessionId) ?: return false
        if (current.workerGeneration != expectedGeneration) return false
        replaceUnit(unit.copy(workerGeneration = expectedGeneration))
        return true
    }

    @Transaction
    suspend fun replaceGroupedUnitsIfGenerationMatches(
        sessionId: String,
        expectedGeneration: Long,
        deleteIds: List<String>,
        upsertUnitsList: List<ArtistEnrichmentUnitRecord>,
        chunkSize: Int = 200,
    ): Boolean {
        val current = getSession(sessionId) ?: return false
        if (current.workerGeneration != expectedGeneration) return false
        deleteIds.chunked(chunkSize).forEach { chunk ->
            deleteUnitsByIds(sessionId, chunk)
        }
        val fenced = upsertUnitsList.map { it.copy(workerGeneration = expectedGeneration) }
        fenced.chunked(chunkSize).forEach { chunk ->
            upsertUnits(chunk)
        }
        return true
    }

    @Upsert
    suspend fun upsertFieldExclusions(records: List<ArtistEnrichmentFieldExclusionRecord>)

    @Query("""
        SELECT * FROM artist_enrichment_field_exclusion
        WHERE libraryId = :libraryId AND active = 1 AND excluded = 1
    """)
    suspend fun getActiveFieldExclusions(libraryId: String): List<ArtistEnrichmentFieldExclusionRecord>

    @Query("""
        SELECT * FROM artist_enrichment_field_exclusion
        WHERE libraryId = :libraryId AND targetKey IN (:targetKeys) AND active = 1 AND excluded = 1
    """)
    suspend fun getFieldExclusionsForTargets(
        libraryId: String,
        targetKeys: List<String>,
    ): List<ArtistEnrichmentFieldExclusionRecord>

    /** R514-AUD03: Returns active exclusion records including explicit re-enables (active=1, excluded=0). */
    @Query("""
        SELECT * FROM artist_enrichment_field_exclusion
        WHERE libraryId = :libraryId AND targetKey IN (:targetKeys) AND active = 1
    """)
    suspend fun getFieldExclusionStatesForTargets(
        libraryId: String,
        targetKeys: List<String>,
    ): List<ArtistEnrichmentFieldExclusionRecord>

    /** R514-AUD03: Unresolved historical bare `credit:` exclusions awaiting reconciliation or review. */
    @Query("""
        SELECT * FROM artist_enrichment_field_exclusion
        WHERE libraryId = :libraryId AND targetKey LIKE 'credit:%' AND active = 1 AND excluded = 1
    """)
    suspend fun getActiveLegacyCreditExclusions(
        libraryId: String,
    ): List<ArtistEnrichmentFieldExclusionRecord>

    @Query("SELECT * FROM artist_enrichment_field_exclusion WHERE libraryId = :libraryId")
    suspend fun getAllFieldExclusionsForLibrary(
        libraryId: String,
    ): List<ArtistEnrichmentFieldExclusionRecord>

    @Query("SELECT * FROM artist_enrichment_unit WHERE libraryId = :libraryId ORDER BY updatedAtMs DESC")
    suspend fun getUnitsForLibrary(
        libraryId: String,
    ): List<ArtistEnrichmentUnitRecord>

    @Query("SELECT * FROM artist_enrichment_unit WHERE sessionId = :sessionId ORDER BY unitId ASC")
    suspend fun getUnitsForSessionTx(sessionId: String): List<ArtistEnrichmentUnitRecord>

    @Transaction
    suspend fun persistCollectiveApprovalIntent(
        sessionId: String,
        expectedGeneration: Long,
        approvedPreferredNames: Map<String, String?>,
        excludedUnitIds: List<String>,
        updatedAtMs: Long,
    ): Boolean {
        val current = getSession(sessionId) ?: return false
        if (current.workerGeneration != expectedGeneration) return false
        if (approvedPreferredNames.isNotEmpty()) {
            incrementApprovalCount(sessionId, updatedAtMs)
        }
        for ((unitId, preferredName) in approvedPreferredNames) {
            updateUnitApprovalGuarded(
                sessionId = sessionId,
                unitId = unitId,
                approvalState = "APPROVED",
                preferredName = preferredName,
                expectedGeneration = expectedGeneration,
                updatedAtMs = updatedAtMs,
            )
        }
        for (unitId in excludedUnitIds) {
            updateUnitApprovalGuarded(
                sessionId = sessionId,
                unitId = unitId,
                approvalState = "EXCLUDED",
                preferredName = null,
                expectedGeneration = expectedGeneration,
                updatedAtMs = updatedAtMs,
            )
        }
        return true
    }

    @Transaction
    suspend fun updateUnitsChunked(units: List<ArtistEnrichmentUnitRecord>, chunkSize: Int = 200) {
        units.chunked(chunkSize).forEach { chunk ->
            upsertUnits(chunk)
        }
    }
}
