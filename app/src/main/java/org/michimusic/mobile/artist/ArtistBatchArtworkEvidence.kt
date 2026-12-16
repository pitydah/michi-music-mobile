package org.michimusic.mobile.artist

import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkSlotStamp
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot

internal class ArtistBatchArtworkInconsistent : IllegalStateException("La fotografía no coincide con su identidad")

/** A local, short-lived snapshot, not a permission or a cache of verified bytes. */
internal data class ArtistBatchArtworkEvidence(val selections: List<ArtistArtworkSelection>,
    val stamps: List<ArtistArtworkSlotStamp>?)

/** Room supplies both exact slots, including absence and foreign replacements, in one
 * transaction. Historic stores retain the existing uncached read; malformed evidence
 * from a capable store never degrades to the legacy path. */
internal suspend fun readArtistBatchArtworkEvidence(store: ArtistArtworkStore,
    anchor: ArtistIdentityAnchor): ArtistBatchArtworkEvidence {
    val stamps = store.readBatchArtworkStamps(anchor)
    val selections = if (stamps == null) store.load(anchor) else {
        if (stamps.map { it.slot } != ArtworkSlot.entries.toList() || stamps.any {
                it.anchor != anchor || !it.matchesIdentity() || (it.row != null && it.presentation == null)
            }) throw ArtistBatchArtworkInconsistent()
        stamps.mapNotNull { it.presentation }
    }
    if (selections.size > ArtworkSlot.entries.size || selections.map { it.slot }.distinct().size != selections.size ||
        selections.any { it.confirmedMbid != anchor.confirmedMbid }) throw ArtistBatchArtworkInconsistent()
    return ArtistBatchArtworkEvidence(selections.sortedBy { it.slot }, stamps?.toList())
}

/** A verifier may reject a resource, never promote a previously unready resource or
 * mutate the selection. Re-read the complete snapshot after byte verification. */
internal suspend fun verifyArtistBatchArtworkEvidence(evidence: ArtistBatchArtworkEvidence,
    verify: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection,
    checkpoint: suspend () -> Unit): List<ArtistArtworkSelection> = evidence.selections.map { row ->
    checkpoint()
    val result = verify(row)
    checkpoint()
    check(result.copy(status = row.status) == row &&
        (result.status != ArtworkLoadStatus.READY || row.status == ArtworkLoadStatus.READY)) {
        "Verificador alteró la selección"
    }
    result
}
