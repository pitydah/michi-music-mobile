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
 * Non-copyable opaque attestation minted exclusively by a live MediaStore read inside `:data`
 * (R22-04). Kept outside `LibraryDiagnosticSnapshot`'s public constructor and `copy()` method
 * so external callers cannot forge or transplant provenance onto a mutated snapshot.
 */
internal class DiagnosticProvenanceProof internal constructor(
    val evidenceDigest: String,
    val capturedAtMs: Long,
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
    /** True ONLY when actual relativePath/bucketDisplayName evidence supports staging detection. */
    val stagingVerifiable: Boolean = false,
    /** Live cursor rows inspected before skipping blank/non-numeric IDs (MediaStore only). */
    val observedCursorRowCount: Int = rawRows.count { it.accessState == DiagnosticAccessState.OBSERVED },
) {
    /**
     * Private backing field outside the data-class primary constructor, so `copy()` NEVER
     * preserves provenance when any snapshot field or `rawRows` list is altered (R22-04).
     */
    internal var provenanceProof: DiagnosticProvenanceProof? = null
        private set

    internal fun attachLiveMediaStoreProvenance(proof: DiagnosticProvenanceProof): LibraryDiagnosticSnapshot {
        check(this.provenanceProof == null) { "Provenance proof is write-once" }
        this.provenanceProof = proof
        return this
    }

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

    val observedLiveRowCount: Int
        get() = rawRows.count { it.accessState == DiagnosticAccessState.OBSERVED }

    val indexOnlyUnverifiedRowCount: Int
        get() = rawRows.count { it.accessState == DiagnosticAccessState.INDEX_ONLY_UNVERIFIED }

    val unverifiedAccessCount: Int
        get() = rawRows.count {
            it.accessState == DiagnosticAccessState.INDEX_ONLY_UNVERIFIED ||
                it.accessState == DiagnosticAccessState.INACCESSIBLE ||
                it.accessState == DiagnosticAccessState.UNKNOWN
        }
}
