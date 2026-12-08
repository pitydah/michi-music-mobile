package org.michimusic.player

internal const val UI9_NO_INDEX_REVISION = -1L
internal fun ui9IndexRevisionValue(revision: Long?): Long = revision ?: UI9_NO_INDEX_REVISION
internal fun ui9ValidIndexRevision(revision: Long): Boolean = revision >= UI9_NO_INDEX_REVISION

/** UI requests may lack the Room clock. Once observed, absence is not a wildcard. */
internal fun ui9IndexRevisionMatches(requested: Long?, observed: Long?): Boolean =
    (requested == null || requested >= 0L && requested == observed) && (observed == null || observed >= 0L)

/** Saved evidence compares the complete ordered vector, including explicit absence. */
internal fun ui9SavedIndexRevisionMatches(expected: Long, actual: Long?): Boolean =
    ui9ValidIndexRevision(expected) && (actual == null || actual >= 0L) && expected == ui9IndexRevisionValue(actual)
