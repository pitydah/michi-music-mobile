package org.michimusic.data.repository

import org.michimusic.core.models.Track

/**
 * Reproducible provenance diagnostics for library duplicate / ghost-track reports.
 * Never deletes user audio or deduplicates purely by title/metadata.
 */
object GhostTrackProvenanceDiagnostics {
    enum class Classification {
        /** Distinct canonical identity (unique source, owner, id, URI, and CUE range). */
        UNIQUE,
        /** Exact duplicate entry sharing source, sourceId, id, URI, and occurrence. */
        EXACT_DUPLICATE,
        /** Legitimate variant: same title/artist/album, different URI, source, or CUE segment. */
        LEGITIMATE_VARIANT,
        /** Resides inside a reserved Michi test staging folder (never user music). */
        TEST_STAGING_ARTIFACT,
        /** Same source/id/URI repeated deliberately inside a playlist occurrence. */
        PLAYLIST_OCCURRENCE,
    }

    data class Entry(
        val track: Track,
        val classification: Classification,
        val provenanceKey: String,
        val relativePath: String? = null,
        val playlistOccurrenceId: String? = null,
        val cueSegmentId: String? = null,
        val reasonEs: String,
    )

    data class Report(
        val entries: List<Entry>,
        val exactDuplicateCount: Int,
        val stagingArtifactCount: Int,
        val legitimateVariantCount: Int,
        val playlistOccurrenceCount: Int,
    )

    fun provenanceKey(
        track: Track,
        cueSegmentId: String? = null,
        playlistOccurrenceId: String? = null,
    ): String = listOf(
        track.source.name,
        track.sourceId.trim(),
        track.id.trim(),
        track.filepath.trim(),
        cueSegmentId.orEmpty().trim(),
        playlistOccurrenceId.orEmpty().trim(),
    ).joinToString("\u0000")

    /**
     * Pre-filter diagnostic classifier keyed strictly by [DiagnosticRawRow.rowIndex] so
     * distinct rows sharing the same `trackId` never overwrite each other's `relativePath`
     * or `bucketDisplayName`. Uses real staging evidence instead of null paths.
     */
    fun diagnoseRawRows(rows: List<DiagnosticRawRow>): Report {
        val seenKeys = mutableSetOf<String>()
        val seenTitleKeys = mutableMapOf<String, MutableSet<String>>()
        val out = ArrayList<Entry>(rows.size)
        var exactDuplicates = 0
        var stagingArtifacts = 0
        var variants = 0
        var playlistOccurrences = 0

        rows.sortedBy { it.rowIndex }.forEach { row ->
            val track = row.track
            val relPath = row.relativePath
            val bucket = row.bucketDisplayName
            val cueId = row.cueSegmentId
            val occId = row.playlistOccurrenceId
            val key = listOf(
                row.origin.name,
                row.ownerLibraryId.trim(),
                row.sourceId.trim(),
                row.trackId.trim(),
                row.uri.trim(),
                cueId.orEmpty().trim(),
                occId.orEmpty().trim(),
            ).joinToString("\u0000")
            val baseKey = listOf(
                row.origin.name,
                row.ownerLibraryId.trim(),
                row.sourceId.trim(),
                row.trackId.trim(),
                row.uri.trim(),
                cueId.orEmpty().trim(),
                "",
            ).joinToString("\u0000")
            val titleKey = "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"

            val isStaging = row.discardReason == DiagnosticDiscardReason.TEST_STAGING_PATH ||
                isExcludedTestStagingPath(relPath, bucket)

            val classification: Classification
            val reason: String
            when {
                isStaging -> {
                    classification = Classification.TEST_STAGING_ARTIFACT
                    reason = "Archivo dentro de carpeta reservada de staging de pruebas."
                    stagingArtifacts++
                }
                !occId.isNullOrBlank() && !seenKeys.add(key) -> {
                    classification = Classification.EXACT_DUPLICATE
                    reason = "Ocurrencia de playlist repetida con el mismo identificador."
                    exactDuplicates++
                }
                !occId.isNullOrBlank() -> {
                    classification = Classification.PLAYLIST_OCCURRENCE
                    reason = "Ocurrencia legítima dentro de una playlist."
                    playlistOccurrences++
                }
                !seenKeys.add(baseKey) -> {
                    classification = Classification.EXACT_DUPLICATE
                    reason = "Coincidencia exacta de fuente, propietario, ID y URI."
                    exactDuplicates++
                }
                seenTitleKeys[titleKey]?.isNotEmpty() == true -> {
                    classification = Classification.LEGITIMATE_VARIANT
                    reason = "Mismo título/artista con URI, fuente o segmento CUE distinto."
                    variants++
                }
                else -> {
                    classification = Classification.UNIQUE
                    reason = "Identidad canónica única en el catálogo inspeccionado."
                }
            }
            if (classification != Classification.TEST_STAGING_ARTIFACT &&
                classification != Classification.PLAYLIST_OCCURRENCE
            ) {
                seenTitleKeys.getOrPut(titleKey) { mutableSetOf() }.add(baseKey)
            }
            out += Entry(
                track = track,
                classification = classification,
                provenanceKey = key,
                relativePath = relPath,
                playlistOccurrenceId = occId,
                cueSegmentId = cueId,
                reasonEs = reason,
            )
        }
        return Report(
            entries = out,
            exactDuplicateCount = exactDuplicates,
            stagingArtifactCount = stagingArtifacts,
            legitimateVariantCount = variants,
            playlistOccurrenceCount = playlistOccurrences,
        )
    }

    fun diagnose(
        tracks: List<Track>,
        relativePathsByTrackId: Map<String, String> = emptyMap(),
        cueSegmentsByIndex: Map<Int, String> = emptyMap(),
        playlistOccurrencesByIndex: Map<Int, String> = emptyMap(),
    ): Report {
        val seenKeys = mutableSetOf<String>()
        val seenTitleKeys = mutableMapOf<String, MutableSet<String>>()
        val out = ArrayList<Entry>(tracks.size)
        var exactDuplicates = 0
        var stagingArtifacts = 0
        var variants = 0
        var playlistOccurrences = 0

        tracks.forEachIndexed { index, track ->
            val relPath = relativePathsByTrackId[track.id]
            val cueId = cueSegmentsByIndex[index]
            val occId = playlistOccurrencesByIndex[index]
            val key = provenanceKey(track, cueId, occId)
            val baseKey = provenanceKey(track, cueId, null)
            val titleKey = "${track.title.trim().lowercase()}|${track.artist.trim().lowercase()}"

            val classification: Classification
            val reason: String
            when {
                isExcludedTestStagingPath(relPath, null) -> {
                    classification = Classification.TEST_STAGING_ARTIFACT
                    reason = "Archivo dentro de carpeta reservada de staging de pruebas."
                    stagingArtifacts++
                }
                !occId.isNullOrBlank() && !seenKeys.add(key) -> {
                    classification = Classification.EXACT_DUPLICATE
                    reason = "Ocurrencia de playlist repetida con el mismo identificador."
                    exactDuplicates++
                }
                !occId.isNullOrBlank() -> {
                    classification = Classification.PLAYLIST_OCCURRENCE
                    reason = "Ocurrencia legítima dentro de una playlist."
                    playlistOccurrences++
                }
                !seenKeys.add(baseKey) -> {
                    classification = Classification.EXACT_DUPLICATE
                    reason = "Coincidencia exacta de fuente, propietario, ID y URI."
                    exactDuplicates++
                }
                seenTitleKeys[titleKey]?.isNotEmpty() == true -> {
                    classification = Classification.LEGITIMATE_VARIANT
                    reason = "Mismo título/artista con URI, fuente o segmento CUE distinto."
                    variants++
                }
                else -> {
                    classification = Classification.UNIQUE
                    reason = "Identidad canónica única en el catálogo inspeccionado."
                }
            }
            if (classification != Classification.TEST_STAGING_ARTIFACT &&
                classification != Classification.PLAYLIST_OCCURRENCE
            ) {
                seenTitleKeys.getOrPut(titleKey) { mutableSetOf() }.add(baseKey)
            }
            out += Entry(
                track = track,
                classification = classification,
                provenanceKey = key,
                relativePath = relPath,
                playlistOccurrenceId = occId,
                cueSegmentId = cueId,
                reasonEs = reason,
            )
        }
        return Report(
            entries = out,
            exactDuplicateCount = exactDuplicates,
            stagingArtifactCount = stagingArtifacts,
            legitimateVariantCount = variants,
            playlistOccurrenceCount = playlistOccurrences,
        )
    }
}
