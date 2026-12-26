package org.michimusic.data.repository

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.LibraryType
import org.michimusic.core.models.LocationAvailability
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.PlayableLocation
import org.michimusic.core.models.ResolvedTrack
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackIdentity
import org.michimusic.core.models.TrackLocation
import org.michimusic.core.models.TrackLocationType
import org.michimusic.core.models.TrackSource
import org.michimusic.data.cache.LibraryDao
import org.michimusic.data.cache.LibraryEntity
import org.michimusic.data.cache.LibraryMembershipDao
import org.michimusic.data.cache.LibraryTrackCrossRef
import org.michimusic.data.cache.MichiDatabase
import org.michimusic.data.cache.TrackIdentityDao
import org.michimusic.data.cache.TrackIdentityEntity
import org.michimusic.data.cache.TrackLocationDao
import org.michimusic.data.cache.TrackLocationEntity
import java.util.UUID

interface MusicLibraryRepository {
    fun observeLibraries(): Flow<List<MusicLibrary>>
    fun observeTracks(scope: LibraryScope): Flow<List<ResolvedTrack>>
    suspend fun createUserLibrary(name: String): MusicLibrary
    suspend fun renameLibrary(id: String, newName: String): Result<Unit>
    suspend fun deleteUserLibrary(id: String): Result<Unit>
    suspend fun addTrackToLibrary(libraryId: String, trackId: String): Result<Unit>
    suspend fun removeMembership(libraryId: String, trackId: String): Result<Unit>
    suspend fun resolvePreferredLocation(trackId: String): PlayableLocation?
    suspend fun getTrackIdentity(trackId: String): TrackIdentity?
    suspend fun getLocationsForTrack(trackId: String): List<TrackLocation> = emptyList()
    suspend fun isLocationRegistered(uri: String): Boolean = false
    suspend fun registerTrackWithLocation(
        identity: TrackIdentity,
        location: TrackLocation,
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        origin: String = "LOCAL",
    ): Result<Unit>

    /**
     * Idempotently registers scanned local (MediaStore/SAF) tracks into the canonical
     * `track_identities`, `track_locations`, and `library_tracks` tables under
     * [libraryId] without modifying audio files, tags, playlists, or synced/remote rows (F01).
     */
    suspend fun reconcileLocalLibraryTracks(
        tracks: List<Track>,
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        origin: String = "LOCAL",
        isFullSnapshot: Boolean = false,
        expectedOrigin: String? = null,
        stillAuthorized: (() -> Boolean)? = null,
    ): Result<Int> = Result.success(0)

    /**
     * Atomically removes `origin = 'SAF'` memberships and matching SAF location rows for an
     * explicitly removed SAF source (R22-AUD-12). Caller does NOT hold [MusicRootCommitGate].
     */
    suspend fun removeSafSourceMemberships(
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        sourceId: String,
        candidateTrackIds: Collection<String>,
        candidateUrisByTrackId: Map<String, String> = emptyMap(),
        activeSourceTrackIds: Set<String> = emptySet(),
        stillAuthorized: () -> Boolean,
    ): Result<Int> = Result.success(0)

    /** Internal variant invoked when the caller already holds [MusicRootCommitGate]. */
    suspend fun removeSafSourceMembershipsLocked(
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        sourceId: String,
        candidateTrackIds: Collection<String>,
        candidateUrisByTrackId: Map<String, String> = emptyMap(),
        activeSourceTrackIds: Set<String> = emptySet(),
        stillAuthorized: () -> Boolean,
    ): Result<Int> = Result.success(0)

    /**
     * Single-transaction cleanup of `origin = 'SAF'` memberships, unreferenced SAF
     * `track_locations`, and `cached_tracks` + tag evidence for an explicitly removed SAF
     * source (R23-AUD-01). Caller MUST already hold [MusicRootCommitGate].
     */
    suspend fun removeSafSourceAndClearIndexLocked(
        trackDao: org.michimusic.data.cache.TrackDao,
        libraryId: String = MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID,
        sourceId: String,
        expectedActiveSourceId: String? = null,
        stillAuthorized: () -> Boolean,
    ): Result<Int> {
        val validSafSource = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        return if (libraryId.isBlank() || sourceId.isBlank() || !validSafSource || sourceId == expectedActiveSourceId) {
            Result.failure(IllegalArgumentException("SAF cleanup requires non-blank libraryId, SAF sourceId, and inactive source"))
        } else {
            Result.failure(UnsupportedOperationException("Atomic SAF cleanup requires DefaultMusicLibraryRepository"))
        }
    }
}

class DefaultMusicLibraryRepository(
    private val libraryDao: LibraryDao,
    private val identityDao: TrackIdentityDao,
    private val locationDao: TrackLocationDao,
    private val membershipDao: LibraryMembershipDao,
    private val uriResolver: ((String) -> Boolean)? = null,
    private val trackCommitListener: TrackCommitListener? = null,
) : MusicLibraryRepository {

    override fun observeLibraries(): Flow<List<MusicLibrary>> {
        return libraryDao.observeAllLibraries().map { entities ->
            entities.map { it.toDomain() }
        }
    }

    override fun observeTracks(scope: LibraryScope): Flow<List<ResolvedTrack>> {
        return combine(
            identityDao.observeAllIdentities(),
            when (scope) {
                is LibraryScope.All -> libraryDao.observeAllLibraries().map { emptyList() }
                is LibraryScope.One -> membershipDao.observeTrackMemberships(scope.libraryId)
            },
        ) { identities, memberships ->
            val allowedTrackIds = when (scope) {
                is LibraryScope.All -> null
                is LibraryScope.One -> memberships.map { it.trackId }.toSet()
            }

            identities
                .filter { allowedTrackIds == null || it.trackId in allowedTrackIds }
                .map { entity ->
                    val identity = entity.toDomain()
                    val locations = locationDao.getLocationsForTrack(entity.trackId).map { it.toDomain() }
                    val preferred = selectPreferredLocation(locations)
                    ResolvedTrack(
                        identity = identity,
                        locations = locations,
                        preferredLocation = preferred,
                    )
                }
        }
    }

    override suspend fun createUserLibrary(name: String): MusicLibrary {
        val id = "lib_custom_${UUID.randomUUID()}"
        val now = System.currentTimeMillis()
        val entity = LibraryEntity(
            libraryId = id,
            name = name,
            type = LibraryType.USER_CUSTOM.name,
            ownerId = null,
            isWritable = true,
            createdAt = now,
            updatedAt = now,
        )
        libraryDao.insertLibrary(entity)
        return entity.toDomain()
    }

    override suspend fun renameLibrary(id: String, newName: String): Result<Unit> = runCatching {
        val lib = libraryDao.getLibraryById(id) ?: error("Biblioteca no encontrada: $id")
        if (!lib.isWritable) error("La biblioteca predeterminada o del sistema no se puede renombrar")
        libraryDao.renameLibrary(id, newName)
    }

    override suspend fun deleteUserLibrary(id: String): Result<Unit> = runCatching {
        val lib = libraryDao.getLibraryById(id) ?: error("Biblioteca no encontrada: $id")
        if (!lib.isWritable || lib.libraryId == MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID) {
            error("No se puede eliminar la biblioteca predeterminada del dispositivo")
        }
        libraryDao.deleteLibrary(id)
    }

    override suspend fun addTrackToLibrary(libraryId: String, trackId: String): Result<Unit> = runCatching {
        membershipDao.addMembership(
            LibraryTrackCrossRef(
                libraryId = libraryId,
                trackId = trackId,
                addedAt = System.currentTimeMillis(),
                origin = "USER",
            )
        )
    }

    override suspend fun removeMembership(libraryId: String, trackId: String): Result<Unit> = runCatching {
        membershipDao.removeMembership(libraryId, trackId)
    }

    override suspend fun resolvePreferredLocation(trackId: String): PlayableLocation? {
        val locations = locationDao.getLocationsForTrack(trackId).map { it.toDomain() }
        return selectPreferredLocation(locations)
    }

    override suspend fun getTrackIdentity(trackId: String): TrackIdentity? {
        return identityDao.getTrackIdentity(trackId)?.toDomain()
    }

    override suspend fun getLocationsForTrack(trackId: String): List<TrackLocation> {
        return locationDao.getLocationsForTrack(trackId).map { it.toDomain() }
    }

    override suspend fun isLocationRegistered(uri: String): Boolean {
        return locationDao.getLocationByUri(uri) != null
    }

    override suspend fun registerTrackWithLocation(
        identity: TrackIdentity,
        location: TrackLocation,
        libraryId: String,
        origin: String,
    ): Result<Unit> {
        val committed = runCatching {
            membershipDao.registerTrackWithLocationAtomic(
                libraryDao = libraryDao,
                identityDao = identityDao,
                locationDao = locationDao,
                library = if (libraryId == MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID) {
                    LibraryEntity(
                        libraryId = libraryId,
                        name = "Este teléfono",
                        type = "DEVICE_LOCAL",
                        ownerId = null,
                        isWritable = false,
                    )
                } else {
                    LibraryEntity(
                        libraryId = libraryId,
                        name = libraryId,
                        type = if (libraryId.startsWith("lib_synced_")) "SYNCED" else "USER_CUSTOM",
                        ownerId = null,
                        isWritable = false,
                    )
                },
                identity = identity.toEntity(),
                location = location.toEntity(),
                crossRef = LibraryTrackCrossRef(
                    libraryId = libraryId,
                    trackId = identity.id,
                    addedAt = System.currentTimeMillis(),
                    origin = origin,
                ),
            )
        }
        // External photo discovery is never part of the library transaction.
        // A scheduling error cannot turn a successful import into a false failure.
        if (committed.isSuccess) {
            try {
                trackCommitListener?.onCommitted(libraryId, identity.artist)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Registered music remains registered even when WorkManager is unavailable.
            }
        }
        return committed
    }

    override suspend fun reconcileLocalLibraryTracks(
        tracks: List<Track>,
        libraryId: String,
        origin: String,
        isFullSnapshot: Boolean,
        expectedOrigin: String?,
        stillAuthorized: (() -> Boolean)?,
    ): Result<Int> = try {
        val eligible = tracks
            .filter { it.id.isNotBlank() && it.filepath.isNotBlank() && it.source == TrackSource.LOCAL }
            .distinctBy { it.id }
        if (libraryId.isBlank()) {
            Result.failure(IllegalArgumentException("libraryId must not be blank"))
        } else if (isFullSnapshot && (origin !in setOf("LOCAL", "SAF") || expectedOrigin != origin)) {
            Result.failure(
                IllegalArgumentException("Full snapshot pruning requires matching scanner origin (LOCAL or SAF)"),
            )
        } else if (isFullSnapshot && tracks.isNotEmpty() && eligible.isEmpty()) {
            Result.failure(
                IllegalArgumentException("Refusing to prune all memberships when non-empty input produced zero eligible local tracks"),
            )
        } else {
            if (eligible.isEmpty() && !isFullSnapshot) {
                Result.success(0)
            } else {
                val library = if (libraryId == MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID) {
                    LibraryEntity(
                        libraryId = libraryId,
                        name = "Este teléfono",
                        type = "DEVICE_LOCAL",
                        ownerId = null,
                        isWritable = false,
                    )
                } else {
                    LibraryEntity(
                        libraryId = libraryId,
                        name = libraryId,
                        type = if (libraryId.startsWith("lib_synced_")) "SYNCED" else "USER_CUSTOM",
                        ownerId = null,
                        isWritable = false,
                    )
                }
                val now = System.currentTimeMillis()
                val identities = eligible.map { t ->
                    TrackIdentityEntity(
                        trackId = t.id,
                        title = t.title,
                        artist = t.artist,
                        album = t.album,
                        durationMs = t.duration.coerceAtLeast(0L),
                        albumTrackNumber = t.trackNumber.takeIf { it > 0 },
                        contentHash = null,
                        identityScheme = "CANONICAL_V1",
                    )
                }
                val locations = eligible.map { t ->
                    val isSaf = t.filepath.startsWith("content://") && (
                        t.sourceId == "saf_root" ||
                            t.sourceId.startsWith("safroot_") ||
                            t.sourceId.startsWith("saf_")
                        )
                    val locKind = if (isSaf || origin == "SAF") "SAF" else "MEDIASTORE"
                    TrackLocationEntity(
                        locationId = "loc_${locKind.lowercase()}_${t.id}",
                        trackId = t.id,
                        kind = locKind,
                        uri = t.filepath.trim(),
                        sourceDeviceId = null,
                        remoteTrackId = null,
                        availability = "AVAILABLE",
                    )
                }
                val crossRefs = eligible.map { t ->
                    LibraryTrackCrossRef(
                        libraryId = libraryId,
                        trackId = t.id,
                        addedAt = now,
                        origin = origin,
                    )
                }
                if (stillAuthorized != null && !stillAuthorized()) {
                    Result.failure(
                        ReconciliationAuthorizationRevokedException("Authority changed before reconciling library tracks"),
                    )
                } else {
                    if (isFullSnapshot) {
                        val guard = stillAuthorized
                        if (guard == null) {
                            Result.failure(
                                ReconciliationAuthorizationRevokedException(
                                    "Full snapshot pruning requires a non-null stillAuthorized guard",
                                ),
                            )
                        } else {
                            // R22-AUD-11: Bind authorization and SQLite pruning commit under
                            // MusicRootCommitGate so saveRoot cannot interleave between the final
                            // stillAuthorized() check and the Room transaction commit.
                            withContext(Dispatchers.IO) {
                                MusicRootCommitGate.withCommitLock {
                                    if (!guard()) {
                                        Result.failure(
                                            ReconciliationAuthorizationRevokedException(
                                                "Authority changed while awaiting commit gate",
                                            ),
                                        )
                                    } else {
                                        membershipDao.reconcileLocalTracksWithPruningAtomic(
                                            libraryDao = libraryDao,
                                            identityDao = identityDao,
                                            locationDao = locationDao,
                                            library = library,
                                            identities = identities,
                                            locations = locations,
                                            crossRefs = crossRefs,
                                            origin = origin,
                                            pruneStale = true,
                                            stillAuthorized = guard,
                                        )
                                        Result.success(eligible.size)
                                    }
                                }
                            }
                        }
                    } else {
                        // R23-AUD-01: Non-destructive batch writes MUST share MusicRootCommitGate
                        // with root commits and SAF cleanup, revalidating authority before the
                        // gate, after acquiring it, at transaction entry, per chunk, and before commit.
                        withContext(Dispatchers.IO) {
                            MusicRootCommitGate.withCommitLock {
                                if (stillAuthorized != null && !stillAuthorized()) {
                                    Result.failure(
                                        ReconciliationAuthorizationRevokedException(
                                            "Authority changed while awaiting commit gate",
                                        ),
                                    )
                                } else {
                                    membershipDao.registerLocalTracksBatchAtomic(
                                        libraryDao = libraryDao,
                                        identityDao = identityDao,
                                        locationDao = locationDao,
                                        library = library,
                                        identities = identities,
                                        locations = locations,
                                        crossRefs = crossRefs,
                                        stillAuthorized = stillAuthorized,
                                    )
                                    Result.success(eligible.size)
                                }
                            }
                        }
                    }
                }
            }
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    override suspend fun removeSafSourceMemberships(
        libraryId: String,
        sourceId: String,
        candidateTrackIds: Collection<String>,
        candidateUrisByTrackId: Map<String, String>,
        activeSourceTrackIds: Set<String>,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = withContext(Dispatchers.IO) {
        MusicRootCommitGate.withCommitLock {
            removeSafSourceMembershipsLocked(
                libraryId = libraryId,
                sourceId = sourceId,
                candidateTrackIds = candidateTrackIds,
                candidateUrisByTrackId = candidateUrisByTrackId,
                activeSourceTrackIds = activeSourceTrackIds,
                stillAuthorized = stillAuthorized,
            )
        }
    }

    override suspend fun removeSafSourceMembershipsLocked(
        libraryId: String,
        sourceId: String,
        candidateTrackIds: Collection<String>,
        candidateUrisByTrackId: Map<String, String>,
        activeSourceTrackIds: Set<String>,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = try {
        val validSafSource = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        if (libraryId.isBlank() || sourceId.isBlank() || !validSafSource) {
            Result.failure(IllegalArgumentException("SAF membership cleanup requires non-blank libraryId and SAF sourceId"))
        } else if (candidateTrackIds.isEmpty()) {
            Result.success(0)
        } else if (!stillAuthorized()) {
            Result.failure(
                ReconciliationAuthorizationRevokedException(
                    "SAF source removal authority revoked before commit",
                ),
            )
        } else {
            val removed = membershipDao.removeSafMembershipsVerifiedAtomic(
                locationDao = locationDao,
                libraryId = libraryId,
                candidateTrackIds = candidateTrackIds.toList(),
                candidateUrisByTrackId = candidateUrisByTrackId,
                activeSourceTrackIds = activeSourceTrackIds,
                stillAuthorized = stillAuthorized,
            )
            Result.success(removed)
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    override suspend fun removeSafSourceAndClearIndexLocked(
        trackDao: org.michimusic.data.cache.TrackDao,
        libraryId: String,
        sourceId: String,
        expectedActiveSourceId: String?,
        stillAuthorized: () -> Boolean,
    ): Result<Int> = try {
        val validSafSource = sourceId == CUSTOM_ROOT_SOURCE_ID ||
            sourceId.startsWith("safroot_") ||
            sourceId.startsWith("saf_")
        if (libraryId.isBlank() || sourceId.isBlank() || !validSafSource || sourceId == expectedActiveSourceId) {
            Result.failure(IllegalArgumentException("SAF cleanup requires non-blank libraryId, SAF sourceId, and inactive source"))
        } else if (!stillAuthorized()) {
            Result.failure(
                ReconciliationAuthorizationRevokedException(
                    "SAF source removal authority revoked before commit",
                ),
            )
        } else {
            val removed = membershipDao.removeSafMembershipsAndClearSourceAtomic(
                trackDao = trackDao,
                locationDao = locationDao,
                libraryId = libraryId,
                sourceId = sourceId,
                expectedActiveSourceId = expectedActiveSourceId,
                stillAuthorized = stillAuthorized,
            )
            Result.success(removed)
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        Result.failure(error)
    }

    private fun selectPreferredLocation(locations: List<TrackLocation>): PlayableLocation? {
        val availableLocations = locations.filter { loc ->
            val u = loc.uri
            if (loc.availability != LocationAvailability.AVAILABLE || u.isNullOrBlank()) return@filter false
            uriResolver?.let { resolver ->
                return@filter resolver(u)
            }
            // Verify physical existence if it points to a local filesystem path
            if (u.startsWith("/") || u.startsWith("file://")) {
                val path = if (u.startsWith("file://")) u.removePrefix("file://") else u
                java.io.File(path).exists()
            } else {
                // Non-file URIs (content://, saf://, https://) are considered available if availability flag says so
                true
            }
        }
        // Preference policy: SAF/MediaStore -> SYNCED_MANAGED -> REMOTE_URL
        val sorted = availableLocations.sortedBy { loc ->
            when (loc.type) {
                TrackLocationType.SAF -> 0
                TrackLocationType.MEDIASTORE -> 1
                TrackLocationType.SYNCED_MANAGED -> 2
                TrackLocationType.REMOTE_URL -> 3
            }
        }
        val top = sorted.firstOrNull() ?: return null
        return PlayableLocation(
            locationId = top.id,
            uri = top.uri ?: return null,
            type = top.type,
        )
    }

    private fun LibraryEntity.toDomain() = MusicLibrary(
        id = libraryId,
        name = name,
        type = runCatching { LibraryType.valueOf(type) }.getOrDefault(LibraryType.USER_CUSTOM),
        ownerId = ownerId,
        isWritable = isWritable,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    private fun TrackIdentityEntity.toDomain() = TrackIdentity(
        id = trackId,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        albumTrackNumber = albumTrackNumber,
        contentHash = contentHash,
        identityScheme = identityScheme,
    )

    private fun TrackIdentity.toEntity() = TrackIdentityEntity(
        trackId = id,
        title = title,
        artist = artist,
        album = album,
        durationMs = durationMs,
        albumTrackNumber = albumTrackNumber,
        contentHash = contentHash,
        identityScheme = identityScheme,
    )

    private fun TrackLocationEntity.toDomain() = TrackLocation(
        id = locationId,
        trackId = trackId,
        type = runCatching { TrackLocationType.valueOf(kind) }.getOrDefault(TrackLocationType.MEDIASTORE),
        uri = uri,
        sourceDeviceId = sourceDeviceId,
        remoteTrackId = remoteTrackId,
        availability = runCatching { LocationAvailability.valueOf(availability) }.getOrDefault(LocationAvailability.AVAILABLE),
    )

    private fun TrackLocation.toEntity() = TrackLocationEntity(
        locationId = id,
        trackId = trackId,
        kind = type.name,
        uri = uri,
        sourceDeviceId = sourceDeviceId,
        remoteTrackId = remoteTrackId,
        availability = availability.name,
    )
}

object LegacyTrackMapper {
    fun toLegacyTrack(resolved: ResolvedTrack): Track {
        val prefLoc = resolved.preferredLocation
        val source = when (prefLoc?.type) {
            TrackLocationType.REMOTE_URL -> TrackSource.STREAMING
            TrackLocationType.SYNCED_MANAGED -> TrackSource.SYNCED
            else -> TrackSource.LOCAL
        }
        return Track(
            id = resolved.identity.id,
            title = resolved.identity.title,
            artist = resolved.identity.artist,
            album = resolved.identity.album,
            duration = resolved.identity.durationMs,
            filepath = prefLoc?.uri ?: "",
            source = source,
            contentHash = resolved.identity.contentHash ?: "",
        )
    }

    fun fromLegacyTrack(track: Track): Pair<TrackIdentity, TrackLocation> {
        val identity = TrackIdentity(
            id = track.id,
            title = track.title,
            artist = track.artist,
            album = track.album,
            durationMs = track.duration,
            contentHash = track.contentHash.ifEmpty { null },
        )
        val locationType = when {
            track.source == TrackSource.STREAMING || track.filepath.startsWith("http://") || track.filepath.startsWith("https://") -> TrackLocationType.REMOTE_URL
            track.source == TrackSource.SYNCED -> TrackLocationType.SYNCED_MANAGED
            track.filepath.startsWith("content://") -> TrackLocationType.MEDIASTORE
            else -> TrackLocationType.SAF
        }
        val location = TrackLocation(
            id = "loc_${track.id}",
            trackId = track.id,
            type = locationType,
            uri = track.filepath,
            remoteTrackId = if (locationType == TrackLocationType.REMOTE_URL) track.id else null,
            availability = LocationAvailability.AVAILABLE,
        )
        return identity to location
    }
}
