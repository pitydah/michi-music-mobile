package org.michimusic.data.cache


import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow


@Dao
interface LibraryDao {
    @Query("SELECT * FROM libraries ORDER BY createdAt ASC")
    fun observeAllLibraries(): Flow<List<LibraryEntity>>


    @Query("SELECT * FROM libraries WHERE libraryId = :libraryId")
    suspend fun getLibraryById(libraryId: String): LibraryEntity?


    // REPLACE deletes the parent row first and fires ON DELETE CASCADE on library_tracks.
    // Preserve its primary key in place whenever the library already exists.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLibraryIfAbsent(library: LibraryEntity): Long


    @Update
    suspend fun updateLibrary(library: LibraryEntity): Int


    @Transaction
    suspend fun insertLibrary(library: LibraryEntity) {
        if (insertLibraryIfAbsent(library) == -1L) {
            check(updateLibrary(library) == 1) { "Library disappeared during upsert" }
        }
    }


    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLibraries(libraries: List<LibraryEntity>)


    @Query("UPDATE libraries SET name = :newName, updatedAt = :updatedAt WHERE libraryId = :libraryId")
    suspend fun renameLibrary(libraryId: String, newName: String, updatedAt: Long = System.currentTimeMillis())


    @Query("DELETE FROM libraries WHERE libraryId = :libraryId")
    suspend fun deleteLibrary(libraryId: String)
}


@Dao
interface TrackIdentityDao {
    @Query("SELECT * FROM track_identities WHERE trackId = :trackId")
    suspend fun getTrackIdentity(trackId: String): TrackIdentityEntity?


    @Query("SELECT * FROM track_identities")
    fun observeAllIdentities(): Flow<List<TrackIdentityEntity>>


    // Never REPLACE identities: SQLite deletes the old parent and cascades all
    // track_locations and library_tracks before inserting the new row.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIdentityIfAbsent(identity: TrackIdentityEntity): Long


    @Update
    suspend fun updateIdentity(identity: TrackIdentityEntity): Int


    @Transaction
    suspend fun insertIdentity(identity: TrackIdentityEntity) {
        if (insertIdentityIfAbsent(identity) == -1L) {
            check(updateIdentity(identity) == 1) { "Track identity disappeared during upsert" }
        }
    }


    @Transaction
    suspend fun insertIdentities(identities: List<TrackIdentityEntity>) {
        identities.forEach { insertIdentity(it) }
    }


    @Query("DELETE FROM track_identities WHERE trackId = :trackId")
    suspend fun deleteIdentity(trackId: String)
}


@Dao
interface TrackLocationDao {
    @Query("SELECT * FROM track_locations WHERE trackId = :trackId")
    suspend fun getLocationsForTrack(trackId: String): List<TrackLocationEntity>


    @Query("SELECT * FROM track_locations WHERE trackId = :trackId")
    fun observeLocationsForTrack(trackId: String): Flow<List<TrackLocationEntity>>


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLocation(location: TrackLocationEntity)


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLocations(locations: List<TrackLocationEntity>)


    @Query("SELECT * FROM track_locations WHERE uri = :uri LIMIT 1")
    suspend fun getLocationByUri(uri: String): TrackLocationEntity?


    @Query("DELETE FROM track_locations WHERE locationId = :locationId")
    suspend fun deleteLocation(locationId: String)


    @Query("DELETE FROM track_locations WHERE trackId = :trackId")
    suspend fun deleteLocationsForTrack(trackId: String)

    @Query(
        "DELETE FROM track_locations WHERE trackId = :trackId AND kind = 'SAF' AND uri = :uri " +
            "AND NOT EXISTS (SELECT 1 FROM library_tracks WHERE trackId = :trackId AND origin = 'SAF')",
    )
    suspend fun deleteUnreferencedSafLocation(trackId: String, uri: String)
    @Query(
        "DELETE FROM track_locations WHERE trackId IN (:trackIds) AND kind = 'SAF' " +
            "AND NOT EXISTS (SELECT 1 FROM library_tracks WHERE library_tracks.trackId = track_locations.trackId AND origin = 'SAF')",
    )
    suspend fun deleteUnreferencedSafLocationsForTracks(trackIds: List<String>)
}


@Dao
interface LibraryMembershipDao {
    // ARTFIX3 D11: direct bounded reads under the catalogue transaction; never collect a Flow here.
    @Query("""SELECT i.* FROM track_identities i INNER JOIN library_tracks l ON i.trackId = l.trackId
        WHERE l.libraryId = :libraryId AND (i.artist = :credit COLLATE NOCASE OR i.album COLLATE NOCASE IN (:albumTitles))
        ORDER BY i.trackId LIMIT 8193""")
    suspend fun artistLeaseIdentityRows(libraryId: String, credit: String, albumTitles: List<String>): List<TrackIdentityEntity>

    @Query("SELECT * FROM track_locations WHERE trackId IN (:trackIds) ORDER BY locationId LIMIT 8193")
    suspend fun artistLeaseLocations(trackIds: List<String>): List<TrackLocationEntity>

    // MI-17: bounded, on-demand proof of membership; no catalog Flow, scan or worker.
    @Query("SELECT trackId FROM library_tracks WHERE libraryId = :libraryId ORDER BY trackId LIMIT 256")
    suspend fun sampleIntelligenceMemberIds(libraryId: String): List<String>

    @Query("SELECT trackId FROM library_tracks WHERE libraryId = :libraryId AND trackId IN (:trackIds)")
    suspend fun intelligenceMemberIdsPresent(libraryId: String, trackIds: List<String>): List<String>

    @Query("SELECT * FROM library_tracks WHERE libraryId = :libraryId")
    fun observeTrackMemberships(libraryId: String): Flow<List<LibraryTrackCrossRef>>


    @Query("SELECT libraryId FROM library_tracks WHERE trackId = :trackId")
    suspend fun getLibrariesForTrack(trackId: String): List<String>


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addMembership(crossRef: LibraryTrackCrossRef)


    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addMemberships(crossRefs: List<LibraryTrackCrossRef>)


    @Query("DELETE FROM library_tracks WHERE libraryId = :libraryId AND trackId = :trackId")
    suspend fun removeMembership(libraryId: String, trackId: String)

    @Query("SELECT trackId FROM library_tracks WHERE libraryId = :libraryId AND origin = :origin")
    suspend fun getTrackIdsForLibraryAndOrigin(libraryId: String, origin: String): List<String>

    @Query("DELETE FROM library_tracks WHERE libraryId = :libraryId AND origin = :origin AND trackId IN (:trackIds)")
    suspend fun removeMembershipsForOrigin(libraryId: String, origin: String, trackIds: List<String>)

    @Transaction
    suspend fun reconcileLocalTracksWithPruningAtomic(
        libraryDao: LibraryDao,
        identityDao: TrackIdentityDao,
        locationDao: TrackLocationDao,
        library: LibraryEntity,
        identities: List<TrackIdentityEntity>,
        locations: List<TrackLocationEntity>,
        crossRefs: List<LibraryTrackCrossRef>,
        origin: String,
        pruneStale: Boolean,
        stillAuthorized: (() -> Boolean)? = null,
    ) {
        if (pruneStale && stillAuthorized == null) {
            throw org.michimusic.data.repository.ReconciliationAuthorizationRevokedException(
                "Destructive pruning requires non-null stillAuthorized guard",
            )
        }
        fun assertAuthorized(phase: String) {
            if (stillAuthorized != null && !stillAuthorized()) {
                throw org.michimusic.data.repository.ReconciliationAuthorizationRevokedException(
                    "Authorization revoked during $phase",
                )
            }
        }
        assertAuthorized("transaction_start")
        libraryDao.insertLibraryIfAbsent(library)
        identities.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            chunk.forEach { identityDao.insertIdentityIfAbsent(it) }
        }
        locations.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            chunk.forEach { locationDao.insertLocation(it) }
        }
        crossRefs.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            addMemberships(chunk)
        }
        if (pruneStale) {
            require(origin.isNotBlank()) { "Cannot prune blank origin" }
            require(crossRefs.all { it.libraryId == library.libraryId && it.origin == origin }) {
                "Cross-ref ownership mismatch during scoped pruning"
            }
            assertAuthorized("before_prune_diff")
            val keepIds = crossRefs.mapTo(HashSet(crossRefs.size)) { it.trackId }
            val existingForOrigin = getTrackIdsForLibraryAndOrigin(library.libraryId, origin)
            val staleIds = existingForOrigin.filterNot { it in keepIds }
            staleIds.chunked(400).forEach { batch ->
                currentCoroutineContext().ensureActive()
                assertAuthorized("before_prune_batch")
                removeMembershipsForOrigin(library.libraryId, origin, batch)
                if (origin == "SAF") {
                    locationDao.deleteUnreferencedSafLocationsForTracks(batch)
                }
            }
        }
        assertAuthorized("transaction_commit")
    }

    /**
     * Atomically removes ONLY `origin = 'SAF'` memberships belonging to a verified removed
     * SAF source (excluding any [activeSourceTrackIds] still indexed by the current active
     * root) and removes matching SAF `track_locations` rows so stale revoked SAF URIs can
     * never remain preferred over legitimate `LOCAL` locations (R22-AUD-12).
     *
     * Never deletes `LOCAL`/`SYNCED`/other-library memberships, `track_identities`,
     * favorites, playlists, files, or manual artist decisions.
     */
    @Transaction
    suspend fun removeSafMembershipsVerifiedAtomic(
        locationDao: TrackLocationDao,
        libraryId: String,
        candidateTrackIds: List<String>,
        candidateUrisByTrackId: Map<String, String>,
        activeSourceTrackIds: Set<String>,
        stillAuthorized: () -> Boolean,
    ): Int {
        fun assertAuthorized(phase: String) {
            if (!stillAuthorized()) {
                throw org.michimusic.data.repository.ReconciliationAuthorizationRevokedException(
                    "SAF removal authority revoked during $phase",
                )
            }
        }
        require(libraryId.isNotBlank()) { "libraryId must not be blank" }
        assertAuthorized("saf_cleanup_start")
        val targetIds = candidateTrackIds
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in activeSourceTrackIds }
            .distinct()
            .toList()
        if (targetIds.isEmpty()) return 0
        val existingSaf = getTrackIdsForLibraryAndOrigin(libraryId, "SAF").toHashSet()
        val removable = targetIds.filter { it in existingSaf }
        if (removable.isEmpty()) return 0
        var removed = 0
        removable.chunked(400).forEach { batch ->
            currentCoroutineContext().ensureActive()
            assertAuthorized("saf_cleanup_batch")
            removeMembershipsForOrigin(libraryId, "SAF", batch)
            for (trackId in batch) {
                val uri = candidateUrisByTrackId[trackId]?.trim()
                if (!uri.isNullOrEmpty()) {
                    locationDao.deleteUnreferencedSafLocation(trackId, uri)
                }
            }
            removed += batch.size
        }
        assertAuthorized("saf_cleanup_commit")
        return removed
    }

    /**
     * R23-AUD-01: Single SQLite transaction removing verified `origin = 'SAF'` memberships,
     * unreferenced SAF `track_locations`, and `cached_tracks` + tag evidence for an explicitly
     * removed SAF source. Rollback on cancellation or authority revocation preserves all
     * `cached_tracks` evidence so cleanup can be retried idempotently.
     */
    @Transaction
    suspend fun removeSafMembershipsAndClearSourceAtomic(
        trackDao: TrackDao,
        locationDao: TrackLocationDao,
        libraryId: String,
        sourceId: String,
        expectedActiveSourceId: String?,
        stillAuthorized: () -> Boolean,
    ): Int {
        fun assertAuthorized(phase: String) {
            if (!stillAuthorized()) {
                throw org.michimusic.data.repository.ReconciliationAuthorizationRevokedException(
                    "SAF source cleanup authority revoked during $phase",
                )
            }
        }
        require(libraryId.isNotBlank()) { "libraryId must not be blank" }
        require(sourceId.isNotBlank()) { "sourceId must not be blank" }
        require(expectedActiveSourceId != sourceId) { "Cannot clean the currently active SAF source" }
        assertAuthorized("saf_atomic_cleanup_start")
        val sourceRows = trackDao.getTracksForSourceNow(sourceId)
        val activeIds = if (!expectedActiveSourceId.isNullOrBlank() && expectedActiveSourceId != sourceId) {
            trackDao.getTrackIdsForSourceNow(expectedActiveSourceId).mapTo(HashSet()) { it.trim() }
        } else {
            emptySet()
        }
        val uris = LinkedHashMap<String, String>(sourceRows.size)
        val targetIds = sourceRows
            .asSequence()
            .mapNotNull { row ->
                val cleanId = row.id.trim()
                if (cleanId.isEmpty()) return@mapNotNull null
                val cleanUri = row.filepath.trim()
                if (cleanUri.isNotEmpty()) uris[cleanId] = cleanUri
                cleanId.takeIf { it !in activeIds }
            }
            .distinct()
            .toList()
        var removed = 0
        if (targetIds.isNotEmpty()) {
            val existingSaf = getTrackIdsForLibraryAndOrigin(libraryId, "SAF").toHashSet()
            val removable = targetIds.filter { it in existingSaf }
            removable.chunked(400).forEach { batch ->
                currentCoroutineContext().ensureActive()
                assertAuthorized("saf_atomic_cleanup_batch")
                removeMembershipsForOrigin(libraryId, "SAF", batch)
                for (trackId in batch) {
                    val uri = uris[trackId]
                    if (!uri.isNullOrEmpty()) {
                        locationDao.deleteUnreferencedSafLocation(trackId, uri)
                    }
                }
                removed += batch.size
            }
        }
        assertAuthorized("saf_atomic_clear_source")
        trackDao.clearSourceWithEvidence(sourceId)
        assertAuthorized("saf_atomic_cleanup_commit")
        return removed
    }


    @Transaction
    suspend fun registerTrackWithLocationAtomic(
        libraryDao: LibraryDao,
        identityDao: TrackIdentityDao,
        locationDao: TrackLocationDao,
        library: LibraryEntity,
        identity: TrackIdentityEntity,
        location: TrackLocationEntity,
        crossRef: LibraryTrackCrossRef,
    ) {
        // A managed import can target a library this device has not materialized
        // yet (a fresh AirCat receiver). Create the destination inside the same
        // transaction so the membership FK cannot fail after bytes were written.
        // IGNORE keeps any friendlier row a sync worker already created.
        libraryDao.insertLibraryIfAbsent(library)
        identityDao.insertIdentity(identity)
        locationDao.insertLocation(location)
        addMembership(crossRef)
    }

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIdentitiesIfAbsent(identities: List<TrackIdentityEntity>)

    @Transaction
    suspend fun registerLocalTracksBatchAtomic(
        libraryDao: LibraryDao,
        identityDao: TrackIdentityDao,
        locationDao: TrackLocationDao,
        library: LibraryEntity,
        identities: List<TrackIdentityEntity>,
        locations: List<TrackLocationEntity>,
        crossRefs: List<LibraryTrackCrossRef>,
        stillAuthorized: (() -> Boolean)? = null,
    ) {
        if (identities.isEmpty()) return
        fun assertAuthorized(phase: String) {
            if (stillAuthorized != null && !stillAuthorized()) {
                throw org.michimusic.data.repository.ReconciliationAuthorizationRevokedException(
                    "Batch reconciliation authority revoked during $phase",
                )
            }
        }
        assertAuthorized("batch_transaction_start")
        libraryDao.insertLibraryIfAbsent(library)
        // Preserve existing TrackIdentity rows (never overwrite non-null contentHash or identityScheme).
        identities.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            assertAuthorized("batch_write_identities")
            chunk.forEach { identityDao.insertIdentityIfAbsent(it) }
        }
        locations.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            assertAuthorized("batch_write_locations")
            chunk.forEach { locationDao.insertLocation(it) }
        }
        crossRefs.chunked(200).forEach { chunk ->
            currentCoroutineContext().ensureActive()
            assertAuthorized("batch_write_memberships")
            addMemberships(chunk)
        }
        assertAuthorized("batch_transaction_commit")
    }
}


@Dao
interface NormalizedPlaylistDao {
    @Query("SELECT * FROM playlist_headers ORDER BY createdAt ASC")
    fun observePlaylistHeaders(): Flow<List<PlaylistHeaderEntity>>


    @Query("SELECT * FROM playlist_headers WHERE playlistId = :id")
    suspend fun getPlaylistHeader(id: String): PlaylistHeaderEntity?


    // REPLACE would cascade-delete every entry in an existing playlist.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertHeaderIfAbsent(header: PlaylistHeaderEntity): Long


    @Update
    suspend fun updateHeader(header: PlaylistHeaderEntity): Int


    @Transaction
    suspend fun insertHeader(header: PlaylistHeaderEntity) {
        if (insertHeaderIfAbsent(header) == -1L) {
            check(updateHeader(header) == 1) { "Playlist header disappeared during upsert" }
        }
    }


    @Query("SELECT * FROM playlist_entries WHERE playlistId = :playlistId ORDER BY position ASC")
    fun observeEntries(playlistId: String): Flow<List<PlaylistEntryEntity>>


    @Query("SELECT * FROM playlist_entries WHERE playlistId = :playlistId ORDER BY position ASC")
    suspend fun getEntries(playlistId: String): List<PlaylistEntryEntity>


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntry(entry: PlaylistEntryEntity)


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEntries(entries: List<PlaylistEntryEntity>)


    @Query("DELETE FROM playlist_entries WHERE playlistId = :playlistId")
    suspend fun clearEntries(playlistId: String)


    @Query("DELETE FROM playlist_headers WHERE playlistId = :playlistId")
    suspend fun deletePlaylist(playlistId: String)


    @Transaction
    suspend fun replacePlaylistEntries(playlistId: String, trackIds: List<String>) {
        clearEntries(playlistId)
        val entries = trackIds.mapIndexed { index, trackId ->
            PlaylistEntryEntity(
                entryId = "${playlistId}_entry_${index}_${System.currentTimeMillis()}",
                playlistId = playlistId,
                trackId = trackId,
                position = index,
            )
        }
        insertEntries(entries)
    }
}


@Dao
interface SyncProfileDao {
    @Query("SELECT * FROM sync_profiles ORDER BY createdAt ASC")
    fun observeProfiles(): Flow<List<SyncProfileEntity>>


    @Query("SELECT * FROM sync_profiles WHERE id = :id")
    suspend fun getProfileById(id: String): SyncProfileEntity?


    @Query("SELECT * FROM sync_profiles WHERE sourceLibraryId = :sourceId AND destinationLibraryId = :destId LIMIT 1")
    suspend fun getProfileForLibraries(sourceId: String, destId: String): SyncProfileEntity?


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfile(profile: SyncProfileEntity)


    @Query("DELETE FROM sync_profiles WHERE id = :id")
    suspend fun deleteProfile(id: String)
}


@Dao
interface SyncManifestDao {
    @Query("SELECT * FROM sync_manifests WHERE profileId = :profileId ORDER BY version DESC LIMIT 1")
    suspend fun getLatestManifest(profileId: String): SyncManifestEntity?


    @Query("SELECT * FROM sync_manifests WHERE jobId = :jobId")
    suspend fun getManifestByJobId(jobId: String): SyncManifestEntity?


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertManifest(manifest: SyncManifestEntity)


    @Query("DELETE FROM sync_manifests WHERE jobId = :jobId")
    suspend fun deleteManifest(jobId: String)
}


@Dao
interface TransferCheckpointDao {
    @Query("SELECT * FROM transfer_checkpoints WHERE transferKey = :key")
    suspend fun getCheckpoint(key: String): TransferCheckpointEntity?


    @Query("SELECT * FROM transfer_checkpoints WHERE trackId = :trackId ORDER BY updatedAt DESC LIMIT 1")
    suspend fun getLatestCheckpointForTrack(trackId: String): TransferCheckpointEntity?


    @Query("SELECT * FROM transfer_checkpoints WHERE remoteDeviceId = :remoteDeviceId ORDER BY updatedAt DESC")
    suspend fun getCheckpointsForDevice(remoteDeviceId: String): List<TransferCheckpointEntity>


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCheckpoint(checkpoint: TransferCheckpointEntity)


    @Query("UPDATE transfer_checkpoints SET receivedBytes = :received, verifiedBytes = :verified, transferState = :state, updatedAt = :updatedAt WHERE transferKey = :key")
    suspend fun updateProgress(key: String, received: Long, verified: Long, state: String, updatedAt: Long): Int


    @Query("DELETE FROM transfer_checkpoints WHERE transferKey = :key")
    suspend fun deleteCheckpoint(key: String)


    @Query("DELETE FROM transfer_checkpoints WHERE remoteDeviceId = :remoteDeviceId AND transferState = 'COMPLETED'")
    suspend fun clearCompletedCheckpoints(remoteDeviceId: String)
}


@Dao
interface ApprovedSyncPlanDao {
    @Query("SELECT * FROM approved_sync_plans WHERE planId = :planId")
    suspend fun getPlan(planId: String): ApprovedSyncPlanEntity?


    @Query("SELECT * FROM approved_sync_plans WHERE endpointId = :endpointId ORDER BY createdAt DESC LIMIT 1")
    suspend fun getLatestPlanForEndpoint(endpointId: String): ApprovedSyncPlanEntity?


    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlan(plan: ApprovedSyncPlanEntity)


    @Query("UPDATE approved_sync_plans SET executionState = :state, executedAt = COALESCE(:executedAt, executedAt), completedAt = COALESCE(:completedAt, completedAt), errorMessage = :errorMessage WHERE planId = :planId")
    suspend fun updateExecutionState(
        planId: String,
        state: String,
        executedAt: Long? = null,
        completedAt: Long? = null,
        errorMessage: String? = null,
    ): Int


    @Query("UPDATE approved_sync_plans SET executionState = :nextState, executedAt = COALESCE(:executedAt, executedAt), completedAt = COALESCE(:completedAt, completedAt), errorMessage = :errorMessage WHERE planId = :planId AND executionState = :expectedState")
    suspend fun transitionState(
        planId: String,
        expectedState: String,
        nextState: String,
        executedAt: Long? = null,
        completedAt: Long? = null,
        errorMessage: String? = null,
    ): Int


    @Query("DELETE FROM approved_sync_plans WHERE planId = :planId")
    suspend fun deletePlan(planId: String)
}