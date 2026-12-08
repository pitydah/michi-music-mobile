package org.michimusic.mobile.ui.motion

import org.michimusic.core.models.TrackSource

/** A bare album ID belongs only to the phone's MediaStore namespace. Remote
 * hosts cannot name a local file/content URI. Synced files may hold local art. */
internal fun ui9ArtworkModel(source: TrackSource, coverId: String, sourceId: String): String? {
    val value = coverId.trim().takeIf { it.isNotBlank() } ?: return null
    val numeric = if (value.startsWith("mediastore:")) value.substringAfterLast(':') else value
    if (numeric.all(Char::isDigit)) {
        return numeric.takeIf { source == TrackSource.LOCAL &&
            (sourceId.isBlank() || sourceId.startsWith("mediastore:")) &&
            it.toLongOrNull()?.let { id -> id > 0L } == true }
    }
    if (value.startsWith("http://", true) || value.startsWith("https://", true)) return value
    if (source == TrackSource.STREAMING) return null
    return value.takeIf { it.startsWith("content://", true) || it.startsWith("file://", true) ||
        (it.startsWith("/") && !it.startsWith("//")) }
}
