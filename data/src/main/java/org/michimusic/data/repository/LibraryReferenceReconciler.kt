package org.michimusic.data.repository

import kotlinx.coroutines.flow.first
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track

/**
 * Non-destructive library integrity & stale-reference auditor/reconciler (OMEGA R2.2 LIB-04).
 *
 * Guarantees:
 * - Never deletes user audio files, covers, or legitimate CUE/playlist occurrences.
 * - Typed 6-state certainty ([ReferenceAuditStatus]); absence is never inferred from partial,
 *   index-only, empty, hidden, or out-of-scope snapshots.
 * - Destructive favorite pruning requires a fresh, verified [ReferenceAuditAuthority]. The
 *   legacy boolean `isFullCatalog = true` overload is unconditionally denied without authority.
 * - Reuses `GhostTrackProvenanceDiagnostics` as the single duplicate/staging classifier.
 */
object LibraryReferenceReconciler {

    /** Typed certainty state for each audited favorite or playlist occurrence. */
    enum class ReferenceAuditStatus {
        PRESENTE,
        OCULTA_EXCLUIDA_USUARIO,
        FUERA_DEL_ALCANCE,
        INACCESIBLE_FUENTE_DESCONECTADA,
        NO_VERIFICABLE_AMBIGUA,
        AUSENCIA_VERIFICADA,
    }

    /** Explicit provenance/coverage proof required before any destructive favorite pruning. */
    data class ReferenceAuditAuthority(
        val ownerLibraryId: String,
        val sourceId: String,
        val origin: DiagnosticOrigin,
        val rootStamp: MusicRootStamp,
        val coverage: DiagnosticCoverage,
        val includesHiddenRows: Boolean,
        val coversAllFavoriteSources: Boolean,
        val capturedAtMs: Long,
    ) {
        fun allowsDestructiveFavoritePruning(
            nowMs: Long = System.currentTimeMillis(),
            maxAgeMs: Long = 30_000L,
        ): Boolean =
            ownerLibraryId.isNotBlank() &&
                sourceId.isNotBlank() &&
                origin == DiagnosticOrigin.MEDIASTORE_PRIMARY &&
                coverage == DiagnosticCoverage.COMPLETE &&
                includesHiddenRows &&
                coversAllFavoriteSources &&
                capturedAtMs > 0L &&
                (nowMs - capturedAtMs) in 0L..maxAgeMs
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
     */
    suspend fun auditSnapshot(
        snapshot: LibraryDiagnosticSnapshot,
        favoritesRepository: FavoritesRepository? = null,
        playlistRepository: PlaylistRepository? = null,
        coversAllFavoriteSources: Boolean = false,
        reconciliationWarning: String? = null,
        isStillCurrent: (() -> Boolean)? = null,
    ): LibraryIntegrityReport {
        val initialStillCurrent = isStillCurrent?.invoke() != false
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
            val canVerifyAbsence = currentOk &&
                effectiveCoverageHere == DiagnosticCoverage.COMPLETE &&
                snapshot.includesHiddenRows &&
                coversAllFavoriteSources &&
                snapshot.origin == DiagnosticOrigin.MEDIASTORE_PRIMARY &&
                snapshot.isDefaultRoot &&
                snapshot.rawRows.isNotEmpty() &&
                snapshot.rawRows.all { it.ownerLibraryId == snapshot.ownerLibraryId && it.sourceId == snapshot.sourceId }
            return if (canVerifyAbsence) {
                ReferenceAuditStatus.AUSENCIA_VERIFICADA to "Ausencia confirmada en snapshot completo y fresco."
            } else {
                ReferenceAuditStatus.NO_VERIFICABLE_AMBIGUA to "Cobertura insuficiente para afirmar ausencia."
            }
        }

        val favoriteStatuses = if (favoritesRepository != null) {
            val rawFavs = favoritesRepository.observeFavoriteTrackIds().first().sorted()
            val afterFavReadCurrent = initialStillCurrent && (isStillCurrent?.invoke() != false)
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
            val afterPlaylistReadCurrent = initialStillCurrent && (isStillCurrent?.invoke() != false)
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

        val finalStillCurrent = initialStillCurrent && (isStillCurrent?.invoke() != false)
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
     * Authorized destructive favorite reconciliation — removes ONLY IDs proven
     * [ReferenceAuditStatus.AUSENCIA_VERIFICADA] by a fresh, matching [ReferenceAuditAuthority].
     * Never invoked from DiagnosticsScreen.
     */
    suspend fun reconcileStaleFavoritesWithAuthority(
        favoritesRepository: FavoritesRepository,
        snapshot: LibraryDiagnosticSnapshot,
        authority: ReferenceAuditAuthority,
        nowMs: Long = System.currentTimeMillis(),
        stillCurrent: () -> Boolean,
    ): FavoriteReconciliationOutcome {
        val current = favoritesRepository.observeFavoriteTrackIds().first()
        if (!stillCurrent()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "La autoridad de biblioteca cambió; favoritos intactos.",
            )
        }
        if (!authority.allowsDestructiveFavoritePruning(nowMs = nowMs)) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Autoridad insuficiente o vencida; favoritos intactos.",
            )
        }
        if (authority.ownerLibraryId != snapshot.ownerLibraryId ||
            authority.sourceId != snapshot.sourceId ||
            authority.origin != snapshot.origin ||
            authority.rootStamp != snapshot.rootStamp ||
            authority.coverage != snapshot.coverage ||
            authority.includesHiddenRows != snapshot.includesHiddenRows ||
            authority.capturedAtMs != snapshot.capturedAtMs ||
            !snapshot.isDefaultRoot ||
            snapshot.rawRows.any { it.ownerLibraryId != authority.ownerLibraryId || it.sourceId != authority.sourceId }
        ) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Autoridad no coincide con el snapshot; favoritos intactos.",
            )
        }
        if (snapshot.rawRows.isEmpty()) {
            return FavoriteReconciliationOutcome(
                keptCount = current.size,
                staleRemovedCount = 0,
                skippedReason = "Catálogo vacío; favoritos protegidos.",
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
            coversAllFavoriteSources = authority.coversAllFavoriteSources,
            isStillCurrent = stillCurrent,
        )
        val removable = report.favoriteStatuses
            .filter { it.status == ReferenceAuditStatus.AUSENCIA_VERIFICADA }
            .map { it.trackId }
        var removedCount = 0
        for (id in removable) {
            if (!stillCurrent()) break
            favoritesRepository.removeFavorite(id)
            removedCount++
        }
        return FavoriteReconciliationOutcome(
            keptCount = current.size - removedCount,
            staleRemovedCount = removedCount,
        )
    }

    /**
     * Strictly redacted summary suitable for clipboard export (LIB-01/LIB-04).
     * Never emits paths, URIs, folder names, usernames, tokens, or raw exception messages.
     */
    fun formatRedactedSummary(report: LibraryIntegrityReport): String = buildString {
        appendLine("Michi Library Integrity Report")
        appendLine("origin=${report.origin.name}")
        appendLine("coverage=${report.coverage.name}")
        appendLine("tracks_total=${report.totalTracks}")
        appendLine("tracks_visible=${report.visibleTrackCount}")
        appendLine("exact_duplicates=${report.exactDuplicateCount}")
        appendLine("legitimate_variants=${report.legitimateVariantCount}")
        appendLine("test_staging_artifacts=${report.stagingArtifactCount}")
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
        val classToken = Regex("^\\s*(?:Reconciliación local incompleta|Reconciliación SAF incompleta)\\s*\\(([A-Za-z0-9_$.]{1,64})\\)\\s*$")
        classToken.matchEntire(normalized)?.let { match ->
            val kind = if (normalized.startsWith("Reconciliación SAF")) "SAF_RECONCILIATION_INCOMPLETE" else "LOCAL_RECONCILIATION_INCOMPLETE"
            return "$kind(${match.groupValues[1]})"
        }
        return when (normalized) {
            "La biblioteca cambió durante el análisis" -> "ROOT_CHANGED_DURING_AUDIT"
            "La biblioteca cambió durante la lectura diagnóstica" -> "ROOT_CHANGED_DURING_DIAGNOSTIC_READ"
            else -> "[redacted-warning]"
        }
    }
}
