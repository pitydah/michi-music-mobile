package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.michimusic.mobile.artist.artwork.ArtistArtworkSelection
import org.michimusic.mobile.artist.artwork.ArtistArtworkStore
import org.michimusic.mobile.artist.artwork.ArtworkLoadStatus
import org.michimusic.mobile.artist.artwork.ArtworkSlot
import org.michimusic.mobile.artist.artwork.artistIdentityAnchor

/** A confirmed credit is scoped to a *specific* library and exact local album group. */
data class ArtistProfileScope(val libraryId: String, val credit: String, val albumIds: List<String>, val expectedMbid: String? = null)

enum class ArtistProfileStatus { CONFIRMED, MISSING, CONFLICT, UNRESOLVED, ERROR }

data class ArtistProfileConsensus(
    val status: ArtistProfileStatus,
    val saved: PersistedArtistProfile? = null,
    val contributingLibraries: Int = 0,
    val confirmedAssociations: List<ConfirmedArtistAssociation> = emptyList(),
) {
    val portrait: CommonsPortrait?
        get() = saved?.profile?.portrait?.takeIf(::allowedCommonsPortrait)
}

data class ConfirmedArtistAssociation(
    val scope: ArtistProfileScope,
    val saved: PersistedArtistProfile,
)

/**
 * No name-based inference: the only multi-library profile that can be displayed is one
 * already explicitly confirmed for EVERY contributing library, with the SAME MBID.
 * Missing/failed lookup fails closed. No MusicBrainz request occurs here.
 */
suspend fun resolveArtistProfileConsensus(
    scopes: List<ArtistProfileScope>,
    store: ArtistEnrichmentSelectionStore,
): ArtistProfileConsensus {
    val normalized = scopes.distinctBy { it.libraryId }.sortedBy { it.libraryId }
    if (normalized.isEmpty() || normalized.size != scopes.size ||
        normalized.map { it.credit }.distinct().size != 1 ||
        normalized.any { it.albumIds.distinct().size != it.albumIds.size ||
            scopedArtistCreditKey(it.libraryId, it.credit, it.albumIds) == null }
    ) return ArtistProfileConsensus(ArtistProfileStatus.UNRESOLVED)
    // A coherent snapshot avoids mixing old and new associations across owners.
    val captured = if (store is ArtistPresentationProfileSnapshotStore) try {
        if (!artistPresentationProfileScopesValid(normalized)) return ArtistProfileConsensus(ArtistProfileStatus.UNRESOLVED)
        val rows = store.loadPresentationProfileSnapshot(normalized)
            ?: return ArtistProfileConsensus(ArtistProfileStatus.ERROR, contributingLibraries = normalized.size)
        currentCoroutineContext().ensureActive()
        if (!artistPresentationProfileSnapshotMatches(normalized, rows))
            return ArtistProfileConsensus(ArtistProfileStatus.ERROR, contributingLibraries = normalized.size)
        rows
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: ArtistAssociationAmbiguousException) {
        return ArtistProfileConsensus(ArtistProfileStatus.CONFLICT, contributingLibraries = normalized.size)
    } catch (_: Exception) { return ArtistProfileConsensus(ArtistProfileStatus.ERROR, contributingLibraries = normalized.size) }
    else null
    val profiles = mutableListOf<PersistedArtistProfile>()
    for (scope in normalized) {
        val profile = try {
            if (captured != null) captured.single { it.first == scope }.second
            else if (scope.expectedMbid != null) store.loadConfirmedVariantPresentation(scope)
            else store.load(scope.libraryId, scope.credit, scope.albumIds)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: ArtistAssociationAmbiguousException) {
            return ArtistProfileConsensus(ArtistProfileStatus.CONFLICT, contributingLibraries = normalized.size)
        } catch (_: Exception) {
            return ArtistProfileConsensus(ArtistProfileStatus.ERROR,
                contributingLibraries = normalized.size)
        }
        currentCoroutineContext().ensureActive()
        if (profile == null) return ArtistProfileConsensus(ArtistProfileStatus.MISSING, contributingLibraries = normalized.size)
        // Recovered but unbound album rows are a suggestion, not confirmed identity.
        if (profile.needsConfirmation || profile.unboundAlbumIds.isNotEmpty() ||
            canonicalArtistMbid(profile.profile.mbid) != profile.profile.mbid || profile.profile.mbid.isBlank()) {
            return ArtistProfileConsensus(ArtistProfileStatus.UNRESOLVED, contributingLibraries = normalized.size)
        }
        if (!expectedPresentationIdentityMatches(scope.expectedMbid, profile.profile.mbid)) {
            return ArtistProfileConsensus(ArtistProfileStatus.CONFLICT, contributingLibraries = normalized.size)
        }
        profiles += profile
    }
    if (profiles.map { it.profile.mbid }.distinct().size != 1) {
        return ArtistProfileConsensus(ArtistProfileStatus.CONFLICT, contributingLibraries = normalized.size)
    }
    // Stable ordering, preferring durable, fresh facts rather than an arbitrary library.
    val chosen = profiles.maxWithOrNull(compareBy<PersistedArtistProfile> { it.profilePersisted }
        .thenBy { !it.stale }
        .thenBy { !it.profile.biography.isNullOrBlank() }
        .thenBy { it.profile.portrait?.let(::allowedCommonsPortrait) == true })
        ?: return ArtistProfileConsensus(ArtistProfileStatus.MISSING)
    currentCoroutineContext().ensureActive()
    return ArtistProfileConsensus(
        ArtistProfileStatus.CONFIRMED,
        chosen.copy(
            stale = profiles.any { it.stale },
            needsConfirmation = profiles.any { it.needsConfirmation },
        ),
        contributingLibraries = normalized.size,
        confirmedAssociations = normalized.zip(profiles) { scope, saved ->
            ConfirmedArtistAssociation(scope, saved)
        },
    )
}

/**
 * Selects aggregate artwork only after [resolveArtistProfileConsensus] proved that every
 * participating library confirms the same MBID. No provider is consulted. A manual local
 * selection wins, then the newest persisted revision; missing artwork in one library does
 * not invalidate the identity consensus established by all libraries.
 */
data class ArtistArtworkConsensusRead(
    val selection: ArtistArtworkSelection? = null,
    val cacheError: Boolean = false,
)

suspend fun resolveArtistArtworkConsensus(
    consensus: ArtistProfileConsensus,
    artworkStore: ArtistArtworkStore,
    slot: ArtworkSlot = ArtworkSlot.ARTIST_THUMB,
    verifySelection: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection = { it },
): ArtistArtworkSelection? = readArtistArtworkConsensus(consensus, artworkStore, slot, verifySelection).selection

internal fun artistArtworkConsensusAnchors(consensus: ArtistProfileConsensus):
    List<org.michimusic.mobile.artist.artwork.ArtistIdentityAnchor>? {
    val associations = consensus.confirmedAssociations
    if (consensus.status != ArtistProfileStatus.CONFIRMED || associations.isEmpty() ||
        associations.map { it.scope.libraryId }.distinct().size != associations.size ||
        associations.any { it.saved.needsConfirmation || it.saved.unboundAlbumIds.isNotEmpty() ||
            !expectedPresentationIdentityMatches(it.scope.expectedMbid, it.saved.profile.mbid) }
    ) return null
    val mbid = canonicalArtistMbid(associations.first().saved.profile.mbid) ?: return null
    return associations.map { (scope, saved) ->
        artistIdentityAnchor(scope.libraryId, scope.credit, scope.albumIds, saved.profile,
            saved.associationGroupKey)?.takeIf { it.confirmedMbid == mbid } ?: return null
    }
}

/** A valid alternative may paint the slot, but this never overwrites a damaged/manual asset. */
suspend fun readArtistArtworkConsensus(
    consensus: ArtistProfileConsensus,
    artworkStore: ArtistArtworkStore,
    slot: ArtworkSlot = ArtworkSlot.ARTIST_THUMB,
    verifySelection: suspend (ArtistArtworkSelection) -> ArtistArtworkSelection = { it },
): ArtistArtworkConsensusRead {
    val anchors = artistArtworkConsensusAnchors(consensus) ?: return ArtistArtworkConsensusRead()
    val mbid = anchors.first().confirmedMbid
    val candidates = mutableListOf<ArtistArtworkSelection>()
    var failed = false
    for (anchor in anchors) {
        val loaded = try { artworkStore.load(anchor) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { failed = true; continue }
        currentCoroutineContext().ensureActive()
        for (candidate in loaded) {
            if (candidate.slot != slot) continue
            if (candidate.status == ArtworkLoadStatus.CACHE_ERROR ||
                candidate.status == ArtworkLoadStatus.IDENTITY_MISMATCH || candidate.confirmedMbid != mbid) {
                failed = true; continue
            }
            if (candidate.status != ArtworkLoadStatus.READY) continue
            if (candidate.localImagePath.isNullOrBlank()) { failed = true; continue }
            val verified = try { verifySelection(candidate) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { failed = true; continue }
            currentCoroutineContext().ensureActive()
            if (verified == candidate && verified.status == ArtworkLoadStatus.READY) candidates += verified
            else failed = true
        }
    }
    currentCoroutineContext().ensureActive()
    val selected = candidates.maxWithOrNull(compareBy<ArtistArtworkSelection> { it.manuallyChosen }
        .thenBy { it.revision }.thenBy { it.assetId })
    return ArtistArtworkConsensusRead(selected, failed)
}
