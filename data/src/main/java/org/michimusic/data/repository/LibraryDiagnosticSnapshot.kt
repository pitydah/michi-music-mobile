package org.michimusic.data.repository

import org.michimusic.core.models.Track

/** Source authority backing a read-only diagnostic library snapshot (OMEGA R2.2 LIB-01/02). */
enum class DiagnosticOrigin {
    /** Raw MediaStore query of the active default Music root. */
    MEDIASTORE_PRIMARY,

    /** Room index cache for an authorized SAF tree; never proves live document existence. */
    SAF_INDEX_CACHE,

    /** Origin could not be established safely. */
    UNKNOWN,
}

/** Honest coverage state for a diagnostic read; never silently promotes partial/index to COMPLETE. */
enum class DiagnosticCoverage {
    COMPLETE,
    PARTIAL,
    EMPTY,
    PERMISSION_DENIED,
    ERROR,
    UNKNOWN,
}

/** Reason a raw row is excluded from the operational visible catalog (or NONE when visible). */
enum class DiagnosticDiscardReason {
    NONE,
    NON_REAL_TRACK_TYPE,
    OUTSIDE_MUSIC_ROOT,
    NON_MUSIC_AUDIO,
    TEST_STAGING_PATH,
    LIKELY_NON_MUSIC_GENERIC,
    USER_EXCLUDED,
    DUPLICATE_ALIAS,
}

/** Honest live-access certainty for a single row observed during a diagnostic read. */
enum class DiagnosticAccessState {
    /** Observed directly in a live MediaStore cursor during this diagnostic read. */
    OBSERVED,

    /** Read solely from Room index cache (e.g., SAF) without live document verification. */
    INDEX_ONLY_UNVERIFIED,

    PERMISSION_DENIED,
    INACCESSIBLE,
    UNKNOWN,
}

/**
 * Single pre-filter row captured during a strictly read-only diagnostic pass.
 * Indexed by [rowIndex] so duplicate IDs pointing at different paths/buckets never collide.
 */
data class DiagnosticRawRow(
    val rowIndex: Int,
    val origin: DiagnosticOrigin,
    val ownerLibraryId: String,
    val sourceId: String,
    val trackId: String,
    val uri: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val relativePath: String?,
    val bucketDisplayName: String?,
    val cueSegmentId: String? = null,
    val playlistOccurrenceId: String? = null,
    val discardReason: DiagnosticDiscardReason = DiagnosticDiscardReason.NONE,
    val visibleInCatalog: Boolean,
    val accessState: DiagnosticAccessState,
    val track: Track,
)

/**
 * Immutable, strictly read-only diagnostic snapshot captured separately from the
 * operational catalog cache (`cachedTracks`), reconciliation, ReplayGain, tag evidence,
 * and genre scan cursor.
 */
data class LibraryDiagnosticSnapshot(
    val origin: DiagnosticOrigin,
    val ownerLibraryId: String,
    val sourceId: String,
    val rootStamp: MusicRootStamp,
    val isDefaultRoot: Boolean,
    val coverage: DiagnosticCoverage,
    val includesHiddenRows: Boolean,
    val capturedAtMs: Long,
    val rawRows: List<DiagnosticRawRow>,
    val visibleTrackCount: Int,
    val errorSimpleName: String? = null,
    val reconciliationWarning: String? = null,
) {
    val stagingArtifactCount: Int
        get() = rawRows.count { it.discardReason == DiagnosticDiscardReason.TEST_STAGING_PATH }

    val userExcludedCount: Int
        get() = rawRows.count { it.discardReason == DiagnosticDiscardReason.USER_EXCLUDED }

    val nonMusicOrOutsideCount: Int
        get() = rawRows.count {
            it.discardReason == DiagnosticDiscardReason.NON_REAL_TRACK_TYPE ||
                it.discardReason == DiagnosticDiscardReason.OUTSIDE_MUSIC_ROOT ||
                it.discardReason == DiagnosticDiscardReason.NON_MUSIC_AUDIO ||
                it.discardReason == DiagnosticDiscardReason.LIKELY_NON_MUSIC_GENERIC
        }

    val unverifiedAccessCount: Int
        get() = rawRows.count {
            it.accessState == DiagnosticAccessState.INDEX_ONLY_UNVERIFIED ||
                it.accessState == DiagnosticAccessState.INACCESSIBLE ||
                it.accessState == DiagnosticAccessState.UNKNOWN
        }
}
