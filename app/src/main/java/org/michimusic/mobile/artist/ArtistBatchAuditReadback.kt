package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor

/** No gateway, no coordinator, no write methods invoked. A combined-view resolution
 * cannot prove each album: inspect every album before attributing any field. */
internal class ArtistBatchAuditReadback(
    private val store: ArtistEnrichmentSelectionStore,
    private val artwork: ArtistArtworkStore,
    private val verify: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection,
) : ArtistBatchWorker {
    override suspend fun execute(receipt: ArtistDestinationReceipt, mode: ArtistBatchMode,
        checkpoint: suspend () -> Unit): ArtistBatchOutcome {
        val library = receipt.destination.libraryId
        val credit = receipt.credit
        val albums = receipt.destination.albumIds
        fun review(reason: String) = ArtistBatchOutcome(ArtistBatchRowStatus.REVIEW, reason = reason)
        fun confirmed(p: PersistedArtistProfile?) = p != null && !p.associationGroupKey.isNullOrBlank() &&
            !p.needsConfirmation && p.unboundAlbumIds.isEmpty() && canonicalArtistMbid(p.profile.mbid) == p.profile.mbid
        suspend fun load(ids: List<String>): PersistedArtistProfile? {
            checkpoint()
            val p = store.load(library, credit, ids)
            checkpoint()
            return p
        }
        if (albums.isEmpty() || albums.size > 512) return review("ALBUM_BUDGET")
        try {
            val saved = load(albums) ?: return review("IDENTITY_NOT_CONFIRMED")
            if (!confirmed(saved)) return review("INCOMPLETE_BINDING")
            suspend fun allAlbumsMatch(): Boolean = artistBatchAlbumsMatch(store, library, credit, albums, saved, checkpoint)
            if (!allAlbumsMatch()) return review("MIXED_ALBUM_BINDINGS")
            suspend fun stillMatches(): Boolean = if (store is ArtistBatchDirectReadStore) allAlbumsMatch()
                else load(albums) == saved && allAlbumsMatch()
            val anchor = artistIdentityAnchor(library, credit, albums, saved.profile, saved.associationGroupKey)
                ?: return review("INVALID_ANCHOR")
            checkpoint()
            val initial = readArtistBatchArtworkEvidence(artwork, anchor)
            checkpoint()
            val checked = verifyArtistBatchArtworkEvidence(initial, verify, checkpoint)
            if (!stillMatches()) return review("IDENTITY_CHANGED_DURING_READ")
            checkpoint()
            val after = readArtistBatchArtworkEvidence(artwork, anchor)
            checkpoint()
            if (initial != after) return review("CACHE_CHANGED_DURING_READ")
            if (!stillMatches()) return review("IDENTITY_CHANGED_DURING_READ")
            fun ready(slot: ArtworkSlot) = checked.any { it.slot == slot && it.status == ArtworkLoadStatus.READY && !it.localImagePath.isNullOrBlank() }
            val coverage = ArtistBatchCoverage(true, saved.profilePersisted && !saved.profile.biography.isNullOrBlank(),
                ready(ArtworkSlot.ARTIST_THUMB), ready(ArtworkSlot.ARTIST_HERO))
            return if (coverage.complete) ArtistBatchOutcome(ArtistBatchRowStatus.COMPLETE, coverage)
            else ArtistBatchOutcome(ArtistBatchRowStatus.PARTIAL, coverage, "MISSING_LOCAL_FIELDS")
        } catch (e: CancellationException) { throw e }
        catch (_: ArtistBatchArtworkInconsistent) { return review("INCONSISTENT_ARTWORK") }
        catch (_: ArtistAssociationAmbiguousException) { return review("AMBIGUOUS_ASSOCIATION") }
        catch (_: Exception) { return ArtistBatchOutcome(ArtistBatchRowStatus.FAILED, reason = "LOCAL_READ_ERROR") }
    }
}
