package org.michimusic.mobile.artist.artwork

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import org.michimusic.data.artist.ArtistArtworkAssetRecord
import org.michimusic.data.artist.ArtistArtworkLinkRecord
import org.michimusic.data.artist.ArtistArtworkSelectionRecord

/** Local observation only; neither a checksum nor authorization to write. */
data class ArtistArtworkFileStamp(val length: Long, val modifiedAtMs: Long)

/** Complete exact-slot database read. Equality includes provenance, focus and file presence. */
data class ArtistArtworkSlotStamp(
    val anchor: ArtistIdentityAnchor,
    val slot: ArtworkSlot,
    val row: ArtistArtworkSelectionRecord?,
    val asset: ArtistArtworkAssetRecord?,
    val link: ArtistArtworkLinkRecord?,
    val file: ArtistArtworkFileStamp? = null,
    val presentation: ArtistArtworkSelection? = null,
) {
    internal fun matchesIdentity(): Boolean {
        val selected = row ?: return asset == null && link == null && file == null && presentation == null
        if (selected.libraryId != anchor.libraryId || selected.creditKey != anchor.creditKey ||
            selected.albumGroupKey != anchor.albumGroupKey || selected.slot != slot.name ||
            selected.confirmedMbid != anchor.confirmedMbid) return false
        // Asset bytes may legitimately be shared. The scoped link, not the global asset's
        // provenance, binds those bytes to this MBID and slot.
        if (asset != null && asset.assetId != selected.assetId) return false
        if (link != null && (link.libraryId != anchor.libraryId || link.creditKey != anchor.creditKey ||
                link.albumGroupKey != anchor.albumGroupKey || link.slot != slot.name ||
                link.confirmedMbid != anchor.confirmedMbid || link.assetId != selected.assetId)) return false
        if (presentation?.status == ArtworkLoadStatus.READY &&
            (asset == null || link == null || file == null || file.length <= 0L ||
                presentation.localImagePath.isNullOrBlank())) return false
        return presentation == null || (presentation.slot == slot && presentation.confirmedMbid == anchor.confirmedMbid &&
            presentation.assetId == selected.assetId && presentation.revision == selected.revision &&
            presentation.manuallyChosen == selected.manuallyChosen &&
            presentation.focus == ArtworkFocus(selected.focusX, selected.focusY))
    }
}

/** Compatibility for fakes/legacy stores. Their reads remain uncached, not inferred from a counter. */
internal fun observeLegacyArtworkInvalidations(
    libraryIds: List<String>, observe: (String) -> Flow<Long>,
): Flow<Unit> {
    val sources = libraryIds.distinct().sorted().map(observe)
    return if (sources.isEmpty()) flowOf(Unit) else combine(sources) { Unit }
}
