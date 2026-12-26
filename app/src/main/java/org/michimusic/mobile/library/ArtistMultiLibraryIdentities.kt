package org.michimusic.mobile.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map as flowMap
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.MusicLibrary
import org.michimusic.core.models.ResolvedTrack
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.data.repository.MusicLibraryRepository
import org.michimusic.mobile.artist.ArtistProfileScope
import org.michimusic.mobile.artist.ArtistContextAlbum
import org.michimusic.mobile.artist.ArtistContextCatalogue
import org.michimusic.mobile.artist.ArtistContextLibraryCatalogue
import org.michimusic.mobile.artist.ArtistContextCoverage
import org.michimusic.mobile.artist.ArtistContextResolution
import org.michimusic.mobile.artist.ArtistContextSnapshot

/** Values come from the existing root and selection authorities, not a second counter. */
internal data class ArtistContextEpoch(
    val rootSourceId: String,
    val rootEpoch: Long,
    val catalogueRevision: Long,
    val selectionEpoch: Long,
) {
    fun forEntry(entryKey: String) = ArtistContextSnapshot(rootSourceId, rootEpoch,
        catalogueRevision, selectionEpoch, entryKey)
}

internal fun artistContextEpoch(rootAuthority: MusicRootAuthority, scopeStore: LibraryScopeStore): ArtistContextEpoch {
    val root = rootAuthority.currentReviewStamp()
    return ArtistContextEpoch(root.sourceId, root.epoch, rootAuthority.revision.value,
        scopeStore.currentSnapshot().selectionEpoch)
}

/** Reuse a single shared membership observer for the entire grid, not one per portrait tile. */
internal data class ArtistIdentityMemberships(
    val ready: Boolean,
    val byCredit: Map<String, List<ArtistProfileScope>>,
    val unscopedCredits: Set<String> = emptySet(),
    val error: Boolean = false,
    val contexts: Map<String, ArtistContextCoverage> = emptyMap(),
    val observedEpoch: ArtistContextEpoch? = null,
) {
    /** Allows an exact read of the aggregate only when EVERY visible credit has the same owner. */
    fun uniqueCollectionLibraryId(current: ArtistContextEpoch): String? {
        if (!ready || error || observedEpoch != current || unscopedCredits.isNotEmpty() || contexts.isEmpty()) return null
        val first = contexts.values.first().uniqueLibraryId ?: return null
        return first.takeIf { owner -> contexts.values.all { it.uniqueLibraryId == owner } }
    }

    /** Candidate only: does not grant MBID, playback or persistence authority. */
    fun resolveContext(credit: String, entryKey: String, current: ArtistContextEpoch): ArtistContextResolution {
        if (!ready) return ArtistContextResolution.Loading
        if (error) return ArtistContextResolution.ReadFailed
        val observed = observedEpoch ?: return ArtistContextResolution.Stale
        if (observed != current) return ArtistContextResolution.Stale
        if (credit in unscopedCredits) return ArtistContextResolution.Incomplete
        val coverage = contexts[credit] ?: return ArtistContextResolution.Missing
        return coverage.resolve(current.forEntry(entryKey), observed.forEntry(entryKey))
    }
}

internal fun resolveArtistIdentityMemberships(
    aggregate: ArtistScopedCollection,
    localAlbums: List<LocalAlbum>,
    libraries: List<MusicLibrary>,
    tracksByLibrary: Map<String, List<ResolvedTrack>>,
): ArtistIdentityMemberships {
    if (!aggregate.ready) return ArtistIdentityMemberships(false, emptyMap())
    val expected = libraries.map { it.id }
    // The aggregate mapper can deduplicate legacy rows. Detect collisions before
    // treating its projection as evidence of ownership.
    val localTrackIds = localAlbums.flatMap { it.tracks }.map { it.id }
    if (localTrackIds.size != localTrackIds.toSet().size)
        return ArtistIdentityMemberships(true, emptyMap(), error = true)
    if (!tracksByLibrary.keys.containsAll(expected)) return ArtistIdentityMemberships(false, emptyMap())
    if (tracksByLibrary.keys != expected.toSet()) return ArtistIdentityMemberships(true, emptyMap(), error = true)
    fun List<LocalAlbum>.contextAlbums() = map { group ->
        ArtistContextAlbum(group.album.id, group.album.artist, group.tracks.map { it.id })
    }
    val reads = libraries.map { library ->
        val records = tracksByLibrary.getValue(library.id)
        val one = resolveArtistScopedCollection(localAlbums, LibraryScope.One(library.id), libraries, records)
        ArtistContextLibraryCatalogue(library.id, one.albums.contextAlbums(), records.map { it.identity.id })
    }
    val coverage = ArtistContextCatalogue.project(aggregate.albums.contextAlbums(), expected, reads)
        ?: return ArtistIdentityMemberships(true, emptyMap(), error = true)
    val scopes = coverage.byCredit.mapValues { (credit, context) ->
        context.byLibrary.map { (libraryId, rows) ->
            ArtistProfileScope(libraryId, credit, rows.map { it.albumId }.distinct().sorted())
        }
    }
    return ArtistIdentityMemberships(true, scopes, coverage.unsupportedCredits,
        contexts = coverage.byCredit)
}

@Composable
internal fun rememberArtistIdentityMemberships(
    aggregate: ArtistScopedCollection,
    localAlbums: List<LocalAlbum>,
    libraries: List<MusicLibrary>,
    repository: MusicLibraryRepository,
    rootAuthority: MusicRootAuthority,
    scopeStore: LibraryScopeStore,
    retryKey: Int = 0,
): ArtistIdentityMemberships {
    val identities = libraries.map { it.id }.sorted()
    val rootStamp by rootAuthority.reviewStamp.collectAsStateWithLifecycle()
    val revision by rootAuthority.revision.collectAsStateWithLifecycle()
    val scopeSnapshot by scopeStore.snapshot.collectAsStateWithLifecycle()
    val resolution = scopeSnapshot.resolution
    val epoch = ArtistContextEpoch(rootStamp.sourceId, rootStamp.epoch, revision,
        scopeSnapshot.selectionEpoch)
    fun current(): Boolean {
        val liveSnap = scopeStore.currentSnapshot()
        val liveRoot = rootAuthority.currentReviewStamp()
        val liveEpoch = ArtistContextEpoch(liveRoot.sourceId, liveRoot.epoch, rootAuthority.revision.value, liveSnap.selectionEpoch)
        return liveEpoch == epoch && liveSnap.authorizedScope() == aggregate.scope
    }
    // produceState alone retains its old value while a new producer starts. A
    // composition key gives a new state holder when any catalogue input changes.
    return key(aggregate, localAlbums, identities, repository, rootAuthority, scopeStore, epoch, resolution, retryKey) {
        val observed by produceState(ArtistIdentityMemberships(false, emptyMap())) {
            if (aggregate.scope !is LibraryScope.All || !aggregate.ready || !current()) {
                value = ArtistIdentityMemberships(aggregate.ready && current(), emptyMap())
                return@produceState
            }
            if (libraries.isEmpty()) {
                value = ArtistIdentityMemberships(true, emptyMap(),
                    unscopedCredits = aggregate.albums.map { it.album.artist }.toSet(), observedEpoch = epoch)
                return@produceState
            }
            try {
                val flows = libraries.map { library ->
                    repository.observeTracks(LibraryScope.One(library.id))
                        .flowMap { tracks -> library.id to tracks }
                }
                combine(flows) { pairs -> pairs.toMap() }
                    .flowOn(Dispatchers.IO)
                    .collect { records ->
                        if (!current()) {
                            value = ArtistIdentityMemberships(false, emptyMap())
                        } else {
                            val next = kotlinx.coroutines.withContext(Dispatchers.Default) {
                                resolveArtistIdentityMemberships(aggregate, localAlbums, libraries, records)
                            }
                            value = if (current()) next.copy(observedEpoch = epoch)
                                else ArtistIdentityMemberships(false, emptyMap())
                        }
                    }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                value = ArtistIdentityMemberships(true, emptyMap(), error = true)
            }
        }
        if (current()) observed else ArtistIdentityMemberships(false, emptyMap())
    }
}
