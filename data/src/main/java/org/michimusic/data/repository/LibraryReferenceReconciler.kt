package org.michimusic.data.repository

import kotlinx.coroutines.flow.first
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.data.cache.MichiDatabase
import java.security.MessageDigest

/**
 * Non-destructive library integrity & stale-reference auditor/reconciler (OMEGA R2.2 LIB-04 / R2.3 R22-04).
 *
 * Guarantees:
 * - Never deletes user audio files, covers, or legitimate CUE/playlist occurrences.
 * - Typed 6-state certainty ([ReferenceAuditStatus]); absence is never inferred from partial,
 *   index-only, empty, hidden, or out-of-scope snapshots.
 * - [ReferenceAuditAuthority] has a private constructor (no public instantiation, no `.copy()`)
 *   and can only be minted via [mintScopedAuthority] from a live MediaStore snapshot carrying a
 *   non-copyable [DiagnosticProvenanceProof] bound to a canonical SHA-256 evidence digest.
 * - A single-origin snapshot NEVER proves global multi-library coverage.
 * - Unknown-owner / bare / non-numeric IDs are ALWAYS classified [ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA].
 * - Legacy boolean `isFullCatalog = true` overload is unconditionally denied.
 * - Reuses `GhostTrackProvenanceDiagnostics` as the single duplicate/staging classifier.
 */
object LibraryReferenceReconciler {

    private val ISSUER_TOKEN = Any()
    private val MEDIASTORE_OWNED_ID_REGEX = Regex("^local_[0-9]+$")

    /** Typed certainty state for each audited favorite or playlist occurrence. */
    enum class ReferenceAuditStatus {
        PRESENTE,
        OCULTA_EXCLUIDA_USUARIO,
        FUERA_DEL_ALCANCE,
        INACCESIBLE_FUENTE_DESCONECTADA,
        NO_VERIFICABLE_AMBIGUA,
        AUSENCIA_VERIFICADA,
    }

    /**
     * Verified, non-forgable provenance/coverage attestation minted exclusively by
     * [mintScopedAuthority] for a single live MediaStore snapshot.
     *
     * Not a `data class`: has a private constructor and no `.copy()`, preventing callers
     * from forging `coversAllFavoriteSources = true` or mutating bound fields.
     */
    class ReferenceAuditAuthority private constructor(
        val ownerLibraryId: String,
        val sourceId: String,
        val origin: DiagnosticOrigin,
        val rootStamp: MusicRootStamp,
        val coverage: DiagnosticCoverage,
        val includesHiddenRows: Boolean,
        val coversAllFavoriteSources: Boolean,
        val capturedAtMs: Long,
        val evidenceDigest: String,
        private val issuerToken: Any,
    ) {
        fun allowsDestructiveFavoritePruning(
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = 30_000L,
        ): Boolean =
            issuerToken === ISSUER_TOKEN &&
                ownerLibraryId == MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID &&
                sourceId.isNotBlank() &&
                origin == DiagnosticOrigin.MEDIASTORE_PRIMARY &&
                coverage == DiagnosticCoverage.COMPLETE &&
                includesHiddenRows &&
                evidenceDigest.length == 64 &&
                capturedAtMs > 0L &&
                (nowMs - capturedAtMs) in 0L..maxAgeMs

        internal fun matchesSnapshotAndValid(
            snapshot: LibraryDiagnosticSnapshot,
            nowMs: Long,
            maxAgeMs: Long = 30_000L,
        ): Boolean {
            if (!allowsDestructiveFavoritePruning(nowMs = nowMs, maxAgeMs = maxAgeMs)) return false
            val proof = snapshot.provenanceProof ?: return false
            if (proof.capturedAtMs != capturedAtMs || proof.evidenceDigest != evidenceDigest) return false
            if (ownerLibraryId != snapshot.ownerLibraryId ||
                sourceId != snapshot.sourceId ||
                origin != snapshot.origin ||
                rootStamp != snapshot.rootStamp ||
                coverage != snapshot.coverage ||
                includesHiddenRows != snapshot.includesHiddenRows ||
                capturedAtMs != snapshot.capturedAtMs ||
                !snapshot.isDefaultRoot ||
                snapshot.rawRows.isEmpty()
            ) {
                return false
            }
            if (snapshot.rawRows.any {
                    it.origin != origin ||
                        it.ownerLibraryId != ownerLibraryId ||
                        it.sourceId != sourceId ||
                        it.accessState != DiagnosticAccessState.OBSERVED
                }
            ) {
                return false
            }
            return computeSnapshotEvidenceDigest(snapshot) == evidenceDigest
        }

        internal companion object {
            fun issue(
                snapshot: LibraryDiagnosticSnapshot,
                proof: DiagnosticProvenanceProof,
            ): ReferenceAuditAuthority = ReferenceAuditAuthority(
                ownerLibraryId = snapshot.ownerLibraryId,
                sourceId = snapshot.sourceId,
                origin = snapshot.origin,
                rootStamp = snapshot.rootStamp,
                coverage = snapshot.coverage,
                includesHiddenRows = snapshot.includesHiddenRows,
                // Single-origin snapshot NEVER proves global multi-library coverage (R22-04).
                coversAllFavoriteSources = false,
                capturedAtMs = snapshot.capturedAtMs,
                evidenceDigest = proof.evidenceDigest,
                issuerToken = ISSUER_TOKEN,
            )
        }
    }

    /** True only when [trackId] unambiguously belongs to the audited origin's owned ID namespace. */
    fun isOwnedByAuditedOrigin(trackId: String, origin: DiagnosticOrigin): Boolean = when (origin) {
        DiagnosticOrigin.MEDIASTORE_PRIMARY -> MEDIASTORE_OWNED_ID_REGEX.matches(trackId.trim())
        DiagnosticOrigin.SAF_INDEX_CACHE, DiagnosticOrigin.UNKNOWN -> false
    }

    /** Canonical SHA-256 digest binding snapshot metadata and every raw row (R22-04). */
    internal fun computeSnapshotEvidenceDigest(snapshot: LibraryDiagnosticSnapshot): String {
        val md = MessageDigest.getInstance("SHA-256")
        fun add(value: String?) {
            val v = value ?: "\u0000NULL\u0000"
            val bytes = v.toByteArray(Charsets.UTF_8)
            val len = bytes.size
            md.update(
                byteArrayOf(
                    (len ushr 24).toByte(),
                    (len ushr 16).toByte(),
                    (len ushr 8).toByte(),
                    len.toByte(),
                ),
            )
            md.update(bytes)
        }
        add(snapshot.origin.name)
        add(snapshot.ownerLibraryId)
        add(snapshot.sourceId)
        add(snapshot.rootStamp.sourceId)
        add(snapshot.rootStamp.epoch.toString())
        add(snapshot.isDefaultRoot.toString())
        add(snapshot.coverage.name)
        add(snapshot.includesHiddenRows.toString())
        add(snapshot.capturedAtMs.toString())
        add(snapshot.visibleTrackCount.toString())
        add(snapshot.stagingVerifiable.toString())
        add(snapshot.observedCursorRowCount.toString())
        add(snapshot.errorSimpleName)
        add(snapshot.rawRows.size.toString())
        for (row in snapshot.rawRows) {
            add(row.rowIndex.toString())
            add(row.origin.name)
            add(row.ownerLibraryId)
            add(row.sourceId)
            add(row.trackId)
            add(row.uri)
            add(row.title)
            add(row.artist)
            add(row.album)
            add(row.durationMs.toString())
            add(row.cueSegmentId)
            add(row.playlistOccurrenceId)
            add(row.discardReason.name)
            add(row.visibleInCatalog.toString())
            add(row.accessState.name)
            add(row.relativePath)
            add(row.bucketDisplayName)
            add(row.track.id)
            add(row.track.filepath)
            add(row.track.title)
            add(row.track.artist)
            add(row.track.source.name)
            add(row.track.sourceId)
        }
        return md.digest().joinToString(separator = "") { "%02x".format(it) }
    }

    /**
     * Mints a verified single-origin [ReferenceAuditAuthority] from a live MediaStore snapshot.
     * Returns `null` if the snapshot lacks genuine live provenance, is partial/empty/error,
     * has foreign/unverified rows, or is stale.
     */
    fun mintScopedAuthority(
        snapshot: LibraryDiagnosticSnapshot,
        nowMs: Long = System.currentTimeMillis(),
        maxAgeMs: Long = 30_000L,
    ): ReferenceAuditAuthority? {
        val proof = snapshot.provenanceProof ?: return null
        if (snapshot.origin != DiagnosticOrigin.MEDIASTORE_PRIMARY ||
            snapshot.ownerLibraryId != MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID ||
            snapshot.sourceId.isBlank() ||
            !snapshot.isDefaultRoot ||
            snapshot.coverage != DiagnosticCoverage.COMPLETE ||
            !snapshot.includesHiddenRows ||
            snapshot.capturedAtMs <= 0L ||
            proof.capturedAtMs != snapshot.capturedAtMs ||
            (nowMs - snapshot.capturedAtMs) !in 0L..maxAgeMs ||
            snapshot.rawRows.isEmpty()
        ) {
            return null
        }
        if (snapshot.rawRows.any {
                it.origin != snapshot.origin ||
                    it.ownerLibraryId != snapshot.ownerLibraryId ||
                    it.sourceId != snapshot.sourceId ||
                    it.accessState != DiagnosticAccessState.OBSERVED
            }
        ) {
            return null
        }
        if (computeSnapshotEvidenceDigest(snapshot) != proof.evidenceDigest) return null
        return ReferenceAuditAuthority.issue(snapshot, proof)
    }

    data class AuditedReferenceEntry(
        val trackId: String,
        val occurrenceIndex: Int,
        val status: ReferenceAuditStatus,
        val reasonEs: String,
    )

    data class StalePlaylistEntry(
        val playlistId: String,
        val playlistName: String,
        val totalReferences: Int,
        val staleTrackIds: List<String>,
        val staleOccurrenceCount: Int = staleTrackIds.size,
        val distinctReferenceCount: Int = staleTrackIds.distinct().size,
        val unverifiableOccurrenceCount: Int = 0,
        val presentOccurrenceCount: Int = 0,
        val entries: List<AuditedReferenceEntry> = emptyList(),
    )

    data class FavoriteReconciliationOutcome(
        val keptCount: Int,
        val staleRemovedCount: Int,
        val skippedReason: String? = null,
    )

    data class LibraryIntegrityReport(
        val totalTracks: Int,
        val ghostReport: GhostTrackProvenanceDiagnostics.Report,
        val staleFavoriteIds: List<String>,
        val stalePlaylists: List<StalePlaylistEntry>,
        val reconciliationWarning: String? = null,
        val origin: DiagnosticOrigin = DiagnosticOrigin.UNKNOWN,
        val coverage: DiagnosticCoverage = DiagnosticCoverage.UNKNOWN,
        val rootStamp: MusicRootStamp? = null,
        val capturedAtMs: Long = 0L,
        val hiddenTrackCount: Int = 0,
        val visibleTrackCount: Int = totalTracks,
        val nonMusicOrOutsideCount: Int = 0,
        val unverifiedAccessCount: Int = 0,
        val favoriteStatuses: List<AuditedReferenceEntry> = emptyList(),
        val isCompleteCoverage: Boolean = coverage == DiagnosticCoverage.COMPLETE,
        val stagingVerifiable: Boolean = false,
        val observedLiveRowCount: Int = 0,
        val indexOnlyUnverifiedRowCount: Int = 0,
        val includesHiddenRows: Boolean = false,
    ) {
        val exactDuplicateCount: Int get() = ghostReport.exactDuplicateCount
        val legitimateVariantCount: Int get() = ghostReport.legitimateVariantCount
        val stagingArtifactCount: Int get() = ghostReport.stagingArtifactCount
        val stalePlaylistRefCount: Int get() = stalePlaylists.sumOf { it.staleOccurrenceCount }
        val unverifiablePlaylistRefCount: Int get() = stalePlaylists.sumOf { it.unverifiableOccurrenceCount }
        val verifiedAbsentFavoriteCount: Int
            get() = favoriteStatuses.count { it.status == ReferenceAuditStatus.AUSENCIA_VERIFICADA }
        val unverifiableFavoriteCount: Int
            get() = favoriteStatuses.count { it.status == ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA }
        val hiddenFavoriteCount: Int
            get() = favoriteStatuses.count { it.status == ReferenceAuditStatus.OCULTA_EXCLUIDA_USUARIO }
        val outOfScopeFavoriteCount: Int
            get() = favoriteStatuses.count { it.status == ReferenceAuditStatus.FUERA_DEL_ALCANCE }
        val inaccessibleFavoriteCount: Int
            get() = favoriteStatuses.count { it.status == ReferenceAuditStatus.INACCESIBLE_FUENTE_DESCONECTADA }
    }

    /**
     * Audits a pre-filter [LibraryDiagnosticSnapshot] strictly read-only, classifying every
     * favorite and playlist occurrence into [ReferenceAuditStatus]. Preserves A,B,A occurrences.
     *
     * Note (R22-04): [coversAllFavoriteSources] is retained only for source compatibility and
     * is ignored for absence verification — only a verified [authority] bound to a live
     * MediaStore snapshot with matching digest can certify [ReferenceAuditStatus.AUSENCIA_VERIFICADA]
     * for IDs unambiguously owned by that origin (`^local_[0-9]+$`).
     */
    suspend fun auditSnapshot(
        snapshot: LibraryDiagnosticSnapshot,
        favoritesRepository: FavoritesRepository? = null,
        playlistRepository: PlaylistRepository? = null,
        @Suppress("UNUSED_PARAMETER") coversAllFavoriteSources: Boolean = false,
        reconciliationWarning: String? = null,
        isStillCurrent: (() -> Boolean)? = null,
        authority: ReferenceAuditAuthority? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): LibraryIntegrityReport {
        fun safeStillCurrent(): Boolean = try {
            isStillCurrent?.invoke() != false
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        val initialStillCurrent = safeStillCurrent()
        val ghostReport = GhostTrackProvenanceDiagnostics.diagnoseRawRows(snapshot.rawRows)

        val rowsById = snapshot.rawRows.groupBy { it.trackId.trim() }
        fun classifyReference(rawId: String, currentOk: Boolean): Pair<ReferenceAuditStatus, String> {
            val id = rawId.trim()
            if (id.isEmpty()) {
                return ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Identificador vacío o corrupto."
            }
            val matches = rowsById[id].orEmpty()
            if (matches.isNotEmpty()) {
                val distinctOwners = matches.map { it.ownerLibraryId to it.sourceId }.toSet()
                if (distinctOwners.size > 1) {
                    return ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Colisión de ID entre múltiples propietarios o fuentes."
                }
                val ownerMismatch = matches.any {
                    it.ownerLibraryId != snapshot.ownerLibraryId || it.sourceId != snapshot.sourceId
                }
                if (ownerMismatch) {
                    return ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "La fila no coincide con el propietario o fuente auditados."
                }
                val hasVisible = matches.any { it.visibleInCatalog && it.accessState == DiagnosticAccessState.OBSERVED }
                val hasHidden = matches.any { it.discardReason == DiagnosticDiscardReason.USER_EXCLUDED }
                val hasUnverified = matches.any {
                    it.accessState == DiagnosticAccessState.INDEX_ONLY_UNVERIFIED ||
                        it.accessState == DiagnosticAccessState.INACCESSIBLE ||
                        it.accessState == DiagnosticAccessState.PERMISSION_DENIED ||
                        it.accessState == DiagnosticAccessState.UNKNOWN
                }
                return when {
                    hasVisible -> ReferenceAuditStatus.PRESENTE to "Identidad y origen observados en la raíz activa."
                    hasHidden -> ReferenceAuditStatus.OCULTA_EXCLUIDA_USUARIO to "Pista existente pero excluida por el usuario."
                    hasUnverified -> ReferenceAuditStatus.INACCESIBLE_FUENTE_DESCONECTADA to "Solo en índice o fuente sin verificación viva."
                    else -> ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Fila descartada por filtro no concluyente."
                }
            }
            // Absent from rows in this snapshot — determine honest certainty.
            val effectiveCoverageHere = if (currentOk) snapshot.coverage else DiagnosticCoverage.PARTIAL
            if (effectiveCoverageHere == DiagnosticCoverage.PERMISSION_DENIED ||
                effectiveCoverageHere == DiagnosticCoverage.ERROR
            ) {
                return ReferenceAuditStatus.INACCESIBLE_FUENTE_DESCONECTADA to "Permiso revocado o proveedor inaccesible."
            }
            // A single-origin snapshot never proves absence of foreign-origin IDs regardless of flag.
            val clearlyForeignSource = when {
                snapshot.origin == DiagnosticOrigin.MEDIASTORE_PRIMARY ->
                    id.startsWith("saf_") || id.startsWith("safroot_") || id.startsWith("synced_")
                snapshot.origin == DiagnosticOrigin.SAF_INDEX_CACHE ->
                    id.startsWith("local_") || id.startsWith("synced_")
                else -> false
            }
            if (clearlyForeignSource) {
                return ReferenceAuditStatus.FUERA_DEL_ALCANCE to "La referencia pertenece a otra fuente fuera de la raíz auditada."
            }
            if (!isOwnedByAuditedOrigin(id, snapshot.origin)) {
                return ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Propietario del identificador no acreditado para el origen auditado."
            }
            val canVerifyAbsence = currentOk &&
                authority != null &&
                authority.matchesSnapshotAndValid(snapshot, nowMs = nowMs)
            return if (canVerifyAbsence) {
                ReferenceAuditStatus.AUSENCIA_VERIFICADA to "Ausencia confirmada en snapshot completo y fresco."
            } else {
                ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Autoridad o cobertura insuficiente para afirmar ausencia."
            }
        }

        val favoriteStatuses = if (favoritesRepository != null) {
            val rawFavs = favoritesRepository.observeFavoriteTrackIds().first().sorted()
            val afterFavReadCurrent = initialStillCurrent && safeStillCurrent()
            rawFavs.mapIndexed { idx, favId ->
                val (status, reason) = classifyReference(favId, afterFavReadCurrent)
                AuditedReferenceEntry(
                    trackId = favId,
                    occurrenceIndex = idx,
                    status = status,
                    reasonEs = reason,
                )
            }
        } else {
            emptyList()
        }
        val verifiedAbsentFavs = favoriteStatuses
            .filter { it.status == ReferenceAuditStatus.AUSENCIA_VERIFICADA }
            .map { it.trackId }

        val stalePlaylists = if (playlistRepository != null) {
            val rawPlaylists = playlistRepository.getAllPlaylists()
            val afterPlaylistReadCurrent = initialStillCurrent && safeStillCurrent()
            rawPlaylists.mapNotNull { playlist ->
                val entries = playlist.trackIds.mapIndexed { idx, trackId ->
                    val (status, reason) = classifyReference(trackId, afterPlaylistReadCurrent)
                    AuditedReferenceEntry(
                        trackId = trackId,
                        occurrenceIndex = idx,
                        status = status,
                        reasonEs = reason,
                    )
                }
                val absentEntries = entries.filter { it.status == ReferenceAuditStatus.AUSENCIA_VERIFICADA }
                val unverifiableEntries = entries.filter {
                    it.status == ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA ||
                        it.status == ReferenceAuditStatus.INACCESIBLE_FUENTE_DESCONECTADA
                }
                val presentCount = entries.count { it.status == ReferenceAuditStatus.PRESENTE }
                if (absentEntries.isEmpty() && unverifiableEntries.isEmpty()) {
                    null
                } else {
                    StalePlaylistEntry(
                        playlistId = playlist.id,
                        playlistName = playlist.name,
                        totalReferences = playlist.trackIds.size,
                        staleTrackIds = absentEntries.map { it.trackId }.distinct(),
                        staleOccurrenceCount = absentEntries.size,
                        distinctReferenceCount = playlist.trackIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().size,
                        unverifiableOccurrenceCount = unverifiableEntries.size,
                        presentOccurrenceCount = presentCount,
                        entries = entries,
                    )
                }
            }
        } else {
            emptyList()
        }

        val finalStillCurrent = initialStillCurrent && safeStillCurrent()
        val effectiveCoverage = if (finalStillCurrent) snapshot.coverage else DiagnosticCoverage.PARTIAL
        val effectiveWarning = when {
            !finalStillCurrent -> "La biblioteca cambió durante el análisis"
            !reconciliationWarning.isNullOrBlank() -> reconciliationWarning
            else -> snapshot.reconciliationWarning
        }

        return LibraryIntegrityReport(
            totalTracks = snapshot.rawRows.size,
            ghostReport = ghostReport,
            staleFavoriteIds = verifiedAbsentFavs,
            stalePlaylists = stalePlaylists,
            reconciliationWarning = effectiveWarning,
            origin = snapshot.origin,
            coverage = effectiveCoverage,
            rootStamp = snapshot.rootStamp,
            capturedAtMs = snapshot.capturedAtMs,
            hiddenTrackCount = snapshot.userExcludedCount,
            visibleTrackCount = snapshot.visibleTrackCount,
            nonMusicOrOutsideCount = snapshot.nonMusicOrOutsideCount,
            unverifiedAccessCount = snapshot.unverifiedAccessCount,
            favoriteStatuses = favoriteStatuses,
            isCompleteCoverage = effectiveCoverage == DiagnosticCoverage.COMPLETE,
            stagingVerifiable = snapshot.stagingVerifiable,
            observedLiveRowCount = snapshot.observedLiveRowCount,
            indexOnlyUnverifiedRowCount = snapshot.indexOnlyUnverifiedRowCount,
            includesHiddenRows = snapshot.includesHiddenRows,
        )
    }

    /**
     * Backwards-compatible list-only audit. Never treats a raw filtered list as complete
     * catalog authority; references absent from the list are classified honestly as
     * [ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA] (not verified absent).
     */
    suspend fun audit(
        tracks: List<Track>,
        favoritesRepository: FavoritesRepository? = null,
        playlistRepository: PlaylistRepository? = null,
        reconciliationWarning: String? = null,
    ): LibraryIntegrityReport {
        val rawRows = tracks.mapIndexed { idx, track ->
            DiagnosticRawRow(
                rowIndex = idx,
                origin = DiagnosticOrigin.UNKNOWN,
                ownerLibraryId = "",
                sourceId = track.sourceId,
                trackId = track.id,
                uri = track.filepath,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = track.duration,
                relativePath = null,
                bucketDisplayName = null,
                discardReason = DiagnosticDiscardReason.NONE,
                visibleInCatalog = true,
                accessState = DiagnosticAccessState.UNKNOWN,
                track = track,
            )
        }
        val syntheticSnapshot = LibraryDiagnosticSnapshot(
            origin = DiagnosticOrigin.UNKNOWN,
            ownerLibraryId = "",
            sourceId = "",
            rootStamp = MusicRootStamp("legacy_list", 0L),
            isDefaultRoot = false,
            coverage = DiagnosticCoverage.PARTIAL,
            includesHiddenRows = false,
            capturedAtMs = System.currentTimeMillis(),
            rawRows = rawRows,
            visibleTrackCount = tracks.size,
            reconciliationWarning = reconciliationWarning,
        )
        return auditSnapshot(
            snapshot = syntheticSnapshot,
            favoritesRepository = favoritesRepository,
            playlistRepository = playlistRepository,
            coversAllFavoriteSources = false,
            reconciliationWarning = reconciliationWarning,
        )
    }

    fun auditStalePlaylistReferences(
        playlists: List<Playlist>,
        liveTrackIds: Set<String>,
    ): List<StalePlaylistEntry> {
        val validLiveIds = liveTrackIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (validLiveIds.isEmpty()) return emptyList()
        return playlists.mapNotNull { playlist ->
            val staleOccurrences = playlist.trackIds.map { it.trim() }.filter { it.isNotEmpty() && it !in validLiveIds }
            if (staleOccurrences.isEmpty()) null
            else StalePlaylistEntry(
                playlistId = playlist.id,
                playlistName = playlist.name,
                totalReferences = playlist.trackIds.size,
                staleTrackIds = staleOccurrences.distinct(),
                staleOccurrenceCount = staleOccurrences.size,
                distinctReferenceCount = playlist.trackIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().size,
            )
        }
    }

    /**
     * Legacy boolean overload — intentionally DENIES destructive favorite removal (OMEGA R2.2 LIB-04).
     * A raw `isFullCatalog = true` flag without a verified [ReferenceAuditAuthority] never proves
     * ownership, hidden-row inclusion, or multi-source coverage.
     */
    suspend fun reconcileStaleFavorites(
        favoritesRepository: FavoritesRepository,
        liveCatalogTracks: List<Track>,
        isFullCatalog: Boolean,
    ): FavoriteReconciliationOutcome {
        val current = favoritesRepository.observeFavoriteTrackIds().first()
        return FavoriteReconciliationOutcome(
            keptCount = current.size,
            staleRemovedCount = 0,
            skippedReason = if (isFullCatalog) {
                "Se requiere ReferenceAuditAuthority verificada; la bandera isFullCatalog no autoriza borrado."
            } else {
                "Snapshot parcial; favoritos intactos."
            },
        )
    }

    /**
     * Authorized single-origin favorite reconciliation — removes ONLY IDs unambiguously owned
     * by the verified origin (`^local_[0-9]+$` on `MEDIASTORE_PRIMARY`) and proven
     * [ReferenceAuditStatus.AUSENCIA_VERIFICADA] by a fresh, digest-matched [ReferenceAuditAuthority].
     * Never invoked from DiagnosticsScreen and never claims global multi-library coverage.
     */
    suspend fun reconcileStaleFavoritesWithAuthority(
        favoritesRepository: FavoritesRepository,
        snapshot: LibraryDiagnosticSnapshot,
        authority: ReferenceAuditAuthority,
        nowMs: Long? = null,
        stillCurrent: () -> Boolean,
        clock: () -> Long = { nowMs ?: System.currentTimeMillis() },
    ): FavoriteReconciliationOutcome {
        fun safeStillCurrent(): Boolean = try { stillCurrent() } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled } catch (_: Exception) { false }
        val current = favoritesRepository.observeFavoriteTrackIds().first()
        if (!safeStillCurrent()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "La autoridad de biblioteca cambió; favoritos intactos.",
            )
        }
        val entryNow = clock()
        if (!authority.matchesSnapshotAndValid(snapshot, nowMs = entryNow)) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Autoridad insuficiente, alterada o vencida; favoritos intactos.",
            )
        }
        val validLiveIds = snapshot.rawRows.map { it.trackId.trim() }.filter { it.isNotEmpty() }.toSet()
        if (validLiveIds.isEmpty()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Catálogo sin IDs válidos; favoritos protegidos.",
            )
        }
        val report = auditSnapshot(
            snapshot = snapshot,
            favoritesRepository = favoritesRepository,
            authority = authority,
            nowMs = entryNow,
            isStillCurrent = ::safeStillCurrent,
        )
        val removable = report.favoriteStatuses
            .filter { it.status == ReferenceAuditStatus.AUSENCIA_VERIFICADA }
            .map { it.trackId }
        var removedCount = 0
        for (id in removable) {
            val checkNow = clock()
            if (!safeStillCurrent() ||
                !authority.matchesSnapshotAndValid(snapshot, nowMs = checkNow) ||
                !isOwnedByAuditedOrigin(id, authority.origin) ||
                id.trim() in validLiveIds
            ) {
                break
            }
            favoritesRepository.removeFavorite(id)
            removedCount++
        }
        return FavoriteReconciliationOutcome(
            keptCount = current.size - removedCount,
            staleRemovedCount = removedCount,
        )
    }

    /**
     * Strictly redacted summary suitable for clipboard export (LIB-01/LIB-04/R22-03).
     * Never emits paths, URIs, folder names, usernames, tokens, or raw exception messages.
     */
    fun formatRedactedSummary(report: LibraryIntegrityReport): String = buildString {
        appendLine("Michi Library Integrity Report")
        appendLine("origin=${report.origin.name}")
        appendLine("coverage=${report.coverage.name}")
        appendLine("captured_at_ms=${report.capturedAtMs}")
        appendLine("includes_hidden_rows=${report.includesHiddenRows}")
        appendLine("observed_live_rows=${report.observedLiveRowCount}")
        appendLine("index_only_unverified_rows=${report.indexOnlyUnverifiedRowCount}")
        appendLine("tracks_total=${report.totalTracks}")
        appendLine("tracks_visible=${report.visibleTrackCount}")
        appendLine("exact_duplicates=${report.exactDuplicateCount}")
        appendLine("legitimate_variants=${report.legitimateVariantCount}")
        appendLine("test_staging_artifacts=${if (report.stagingVerifiable) report.stagingArtifactCount.toString() else "UNVERIFIABLE"}")
        appendLine("user_excluded=${report.hiddenTrackCount}")
        appendLine("non_music_or_outside=${report.nonMusicOrOutsideCount}")
        appendLine("unverified_access=${report.unverifiedAccessCount}")
        appendLine("favorites_verified_absent=${report.verifiedAbsentFavoriteCount}")
        appendLine("favorites_unverifiable=${report.unverifiableFavoriteCount}")
        appendLine("favorites_hidden=${report.hiddenFavoriteCount}")
        appendLine("favorites_out_of_scope=${report.outOfScopeFavoriteCount}")
        appendLine("favorites_inaccessible=${report.inaccessibleFavoriteCount}")
        appendLine("stale_favorites=${report.staleFavoriteIds.size}")
        appendLine("stale_playlist_refs=${report.stalePlaylistRefCount}")
        appendLine("unverifiable_playlist_refs=${report.unverifiablePlaylistRefCount}")
        report.reconciliationWarning?.takeIf { it.isNotBlank() }?.let { raw ->
            val sanitized = sanitizeDiagnosticWarning(raw)
            if (sanitized.isNotEmpty()) appendLine("reconciliation_warning=$sanitized")
        }
    }.trimEnd()

    /** Strict allowlist encoder: never exports arbitrary free-text warnings, paths, URIs, PII, or secrets. */
    private fun sanitizeDiagnosticWarning(raw: String): String {
        val normalized = raw.replace(Regex("[\\r\\n\\t]+"), " ").trim()
        if (normalized.isEmpty()) return ""
        val parts = normalized.split(" · ").map { it.trim() }.filter { it.isNotEmpty() }
        val classToken = Regex("^\\s*(?:Reconciliación local incompleta|Reconciliación SAF incompleta)\\s*\\(([A-Za-z0-9_$.]{1,64})\\)\\s*$")
        return parts.joinToString(" · ") { part ->
            classToken.matchEntire(part)?.let { match ->
                val kind = if (part.startsWith("Reconciliación SAF")) "SAF_RECONCILIATION_INCOMPLETE" else "LOCAL_RECONCILIATION_INCOMPLETE"
                "$kind(${match.groupValues[1]})"
            } ?: when (part) {
                "La biblioteca cambió durante el análisis" -> "ROOT_CHANGED_DURING_AUDIT"
                "La biblioteca cambió durante la lectura diagnóstica" -> "ROOT_CHANGED_DURING_DIAGNOSTIC_READ"
                else -> "[redacted-warning]"
            }
        }
    }
}
