package org.michimusic.mobile.screens

/** Persisted slot order is authoritative, not the filtered list of available tracks. */
internal fun ui9PlaylistSnapshotMatches(
    expectedId: String, expectedIds: List<String>?, firstId: String, firstSource: String,
    firstIds: List<String>, resolvedIds: List<String>, lastId: String, lastSource: String,
    lastIds: List<String>,
): Boolean = expectedId.isNotBlank() && expectedId == firstId && firstId == lastId &&
    firstSource == lastSource && firstIds.isNotEmpty() && firstIds.none { it.isBlank() } &&
    (expectedIds == null || expectedIds == firstIds) && firstIds == resolvedIds && firstIds == lastIds
