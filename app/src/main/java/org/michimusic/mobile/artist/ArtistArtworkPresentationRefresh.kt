package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.TimeoutCancellationException
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkSlotStamp
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor
import org.michimusic.mobile.artist.artwork.ArtworkSlot

/** Composition-owned, never shared across roots, profile revisions or explicit retries. */
internal data class ArtistArtworkPresentationState(
    val stamps: List<ArtistArtworkSlotStamp>? = null,
    val read: ArtistArtworkConsensusRead = ArtistArtworkConsensusRead(),
)

/**
 * A table signal is not proof that this artist changed. Read exact rows, retain only an
 * unchanged verified slot, revoke on any relevant difference, then verify changed bytes.
 * No image read is retained across a profile invalidation; the caller owns that boundary.
 */
internal suspend fun refreshArtistArtworkPresentation(
    consensus: ArtistProfileConsensus,
    store: ArtistArtworkStore,
    slot: ArtworkSlot,
    previous: ArtistArtworkPresentationState,
    onInvalidated: () -> Unit,
    verifySelection: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection,
): ArtistArtworkPresentationState {
    fun errorState() = ArtistArtworkPresentationState(read = ArtistArtworkConsensusRead(cacheError = true))
    val anchors = artistArtworkConsensusAnchors(consensus)
    if (anchors == null) {
        currentCoroutineContext().ensureActive()
        onInvalidated()
        return ArtistArtworkPresentationState()
    }
    fun valid(stamps: List<ArtistArtworkSlotStamp>) =
        stamps.map { it.anchor } == anchors && stamps.all { it.slot == slot && it.matchesIdentity() }
    return try {
        val stamps = artistPresentationReadGate.readWithin(3_000L) { store.readPresentationArtworkStamps(anchors, slot) }
        currentCoroutineContext().ensureActive()
        if (stamps != null && !valid(stamps)) {
            onInvalidated()
            return errorState()
        }
        if (stamps != null && stamps == previous.stamps && !previous.read.cacheError) return previous
        onInvalidated()
        if (stamps == null) {
            // No proof of a stable scoped snapshot: retain D15's uncached, fail-closed read.
            return ArtistArtworkPresentationState(read = artistPresentationReadGate.readWithin(6_000L) {
                readArtistArtworkConsensus(consensus, store, slot, verifySelection)
            })
        }
        // Reuse the exact rows already read. No extra full-slot load for a changed image.
        val snapshotStore = object : ArtistArtworkStore by store {
            override suspend fun load(anchor: ArtistIdentityAnchor): List<ArtistArtworkSelection> {
                val row = stamps.single { it.anchor == anchor }
                if (row.row != null && row.presentation == null) error("Recurso local no verificable")
                return listOfNotNull(row.presentation)
            }
        }
        val read = artistPresentationReadGate.readWithin(6_000L) {
            readArtistArtworkConsensus(consensus, snapshotStore, slot, verifySelection)
        }
        currentCoroutineContext().ensureActive()
        // Do not publish a result if selection/provenance changed while bytes were checked.
        val current = artistPresentationReadGate.readWithin(3_000L) { store.readPresentationArtworkStamps(anchors, slot) }
        currentCoroutineContext().ensureActive()
        if (current != stamps) errorState() else ArtistArtworkPresentationState(stamps, read)
    } catch (_: TimeoutCancellationException) {
        // A cancelled parent must still propagate; a local read timeout revokes the slot.
        currentCoroutineContext().ensureActive()
        onInvalidated()
        errorState()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        onInvalidated()
        errorState()
    }
}
