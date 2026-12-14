package org.michimusic.mobile.ui.screens

import org.michimusic.core.models.Track
import kotlin.math.abs

/**
 * Historical UI9 drag helpers.
 *
 * UNREFERENCED by production: PlaylistDetailScreen#PlaylistTracksListLegacy
 * computes its drag geometry inline for the productive reorder path. Nothing
 * under app/src/main calls these functions, so UI9PlaylistDragPolicyTest is not
 * evidence for the productive drag and must not be cited as TOUCH-02 proof.
 */

internal data class UI9PlaylistRowIdentity(val key: String, val id: String, val sourceId: String,
    val origin: String, val uri: String, val size: Long = 0L, val digest: String = "",
    val revision: Long? = null)

internal fun ui9PlaylistRows(tracks: List<Track>, keys: List<String>): List<UI9PlaylistRowIdentity> =
    tracks.mapIndexed { index, track ->
        UI9PlaylistRowIdentity(keys[index], track.id, track.sourceId, track.source.name, track.filepath,
            track.size, track.contentHash, track.playbackCatalogRevision)
    }

internal data class UI9PlaylistDragRow(val index: Int, val key: String, val center: Float)
internal data class UI9PlaylistDragGeometry(val destination: Int?, val translation: Float, val edge: Int)

/** Center is in viewport coordinates and does not move when the list scrolls. */
internal fun ui9PlaylistDragGeometry(owner: String, center: Float, fallbackShift: Float,
    rows: List<UI9PlaylistDragRow>, start: Float, end: Float, threshold: Float): UI9PlaylistDragGeometry {
    val origin = rows.firstOrNull { it.key == owner }
    val translation = origin?.let { center - it.center } ?: fallbackShift
    val destination = rows.minByOrNull { abs(it.center - center) }?.index
    val edgeSize = threshold.coerceIn(0f, ((end - start) / 2f).coerceAtLeast(0f))
    val edge = when {
        end <= start -> 0
        center < start + edgeSize -> -1
        center > end - edgeSize -> 1
        else -> 0
    }
    return UI9PlaylistDragGeometry(destination, translation, edge)
}

internal fun ui9PlaylistDropAllowed(expected: List<UI9PlaylistRowIdentity>, current: List<UI9PlaylistRowIdentity>,
    owner: String, from: Int, to: Int): Boolean = expected == current &&
    from in current.indices && to in current.indices && from != to && current[from].key == owner &&
    ui9PlaylistOrderEligible(current)

internal fun ui9PlaylistOrderEligible(rows: List<UI9PlaylistRowIdentity>): Boolean =
    rows.all { it.id.isNotBlank() && it.key.isNotBlank() } &&
    rows.map { it.key }.distinct().size == rows.size &&
    rows.map { it.id }.distinct().size == rows.size

/** The native menu and accessibility actions use the same frozen revision as drag. */
internal fun ui9PlaylistStep(expected: List<UI9PlaylistRowIdentity>, current: List<UI9PlaylistRowIdentity>,
    owner: String, from: Int, step: Int): Int? {
    if (step != -1 && step != 1 || from !in expected.indices) return null
    val to = from + step
    return to.takeIf { ui9PlaylistDropAllowed(expected, current, owner, from, it) }
}
