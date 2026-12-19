package org.michimusic.mobile.ui.screens

import java.util.Locale
import java.util.Collections
import org.michimusic.core.models.LibraryScope
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository.LocalAlbum
import org.michimusic.mobile.artist.ArtistExactMembershipProjection
import org.michimusic.mobile.artist.ArtistExactMembershipResult
import org.michimusic.mobile.artist.ArtistExactNavigationPolicy
import org.michimusic.mobile.library.ArtistIdentityMemberships
import org.michimusic.mobile.artist.ArtistMembershipOccurrence
import org.michimusic.mobile.artist.ArtistPresentationEntry
import org.michimusic.mobile.artist.canonicalArtistMbid
import org.michimusic.mobile.artist.exactArtistTrackIdentity
import org.michimusic.mobile.library.ArtistContextEpoch

/** One exact occurrence retained by the in-memory Atlas artist projection. */
data class AtlasArtistOccurrence(
    val trackIdentity: String,
    val albumId: String,
    val literalCredit: String,
)

/** In-memory only: exact track/album keys from the current scoped projection. */
data class AtlasArtistProjection(
    val credit: String,
    val albumIds: List<String>,
    val trackKeys: List<String>,
    val occurrences: List<AtlasArtistOccurrence> = emptyList(),
    val ambiguous: Boolean = false,
    val projectionLimitExceeded: Boolean = false,
)

/** Read-only projection of the authoritative, already-scoped UI7 library. */
internal data class AtlasGenreSnapshot(
    val genreId: String,
    val title: String,
    val songCount: Int,
    val albumCount: Int,
    val artists: List<String>,
    val artistProjections: List<AtlasArtistProjection> = emptyList(),
)

/** Exact canonical destination for an Atlas artist row; null means non-actionable text. */
internal sealed interface AtlasArtistRoute {
    val entry: ArtistPresentationEntry
    data class StandardDetail(override val entry: ArtistPresentationEntry) : AtlasArtistRoute
    data class ExactMembership(override val entry: ArtistPresentationEntry) : AtlasArtistRoute
}

/**
 * K04: resolve the current scoped catalogue to the existing artist route. This function
 * never infers identity from the display name and never consults a provider. Every key,
 * occurrence, owner and aggregate authorization must match the verified projection.
 */
internal fun resolveAtlasArtistRoute(
    projection: AtlasArtistProjection,
    verifiedRows: List<ArtistMembershipOccurrence>,
    presentationEntries: List<ArtistPresentationEntry>,
    scopedAlbums: List<LocalAlbum>,
    libraryId: String?,
    scope: LibraryScope,
    memberships: ArtistIdentityMemberships,
    currentEpoch: ArtistContextEpoch,
    exactCollectionLibrary: String?,
    verifiedReady: Boolean,
    verifiedError: Boolean,
): AtlasArtistRoute? {
    if (!verifiedReady || verifiedError || projection.ambiguous || projection.projectionLimitExceeded) return null
    val requested = projection.occurrences
    if (requested.isEmpty()) return null
    val lib = libraryId?.takeIf { it.isNotBlank() && it == it.trim() } ?: return null
    when (scope) {
        is LibraryScope.One -> if (scope.libraryId != lib || exactCollectionLibrary != lib) return null
        is LibraryScope.All -> if (exactCollectionLibrary != lib || !memberships.ready || memberships.error ||
            memberships.uniqueCollectionLibraryId(currentEpoch) != lib) return null
        else -> return null
    }
    val requestedKeys = HashSet<Triple<String, String, String>>()
    val requestedByTrack = HashMap<String, Pair<String, String>>()
    for (occurrence in requested) {
        if (occurrence.trackIdentity.isBlank() || occurrence.trackIdentity.length > ATLAS_ARTIST_TRACK_KEY_LIMIT ||
            occurrence.literalCredit.isBlank() ||
            occurrence.literalCredit != occurrence.literalCredit.trim() ||
            (occurrence.albumId.isNotEmpty() && occurrence.albumId != occurrence.albumId.trim())) return null
        val key = Triple(occurrence.trackIdentity, occurrence.albumId, occurrence.literalCredit)
        if (!requestedKeys.add(key)) return null
        val prior = requestedByTrack.putIfAbsent(occurrence.trackIdentity,
            occurrence.albumId to occurrence.literalCredit)
        if (prior != null && prior != (occurrence.albumId to occurrence.literalCredit)) return null
    }
    val ownerRows = verifiedRows.filter { it.libraryId == lib }
    // Immutable per-call index: exact occurrence lookups stay O(1); the single
    // owner scan is O(n) instead of filtering the whole projection per occurrence.
    val exactRows = HashMap<Triple<String, String, String>, ArrayList<ArtistMembershipOccurrence>>()
    val rowsByTrackCredit = HashMap<Pair<String, String>, ArrayList<ArtistMembershipOccurrence>>()
    val ownerRowsByCredit = HashMap<String, ArrayList<ArtistMembershipOccurrence>>()
    for (row in ownerRows) {
        exactRows.getOrPut(Triple(row.trackIdentity, row.albumId, row.literalCredit)) { ArrayList(1) }.add(row)
        rowsByTrackCredit.getOrPut(row.trackIdentity to row.literalCredit) { ArrayList(1) }.add(row)
        ownerRowsByCredit.getOrPut(row.literalCredit) { ArrayList(1) }.add(row)
    }
    val matchedRows = ArrayList<ArtistMembershipOccurrence>(requested.size)
    for (occurrence in requested) {
        val rows = if (occurrence.albumId.isBlank())
            rowsByTrackCredit[occurrence.trackIdentity to occurrence.literalCredit]
        else exactRows[Triple(occurrence.trackIdentity, occurrence.albumId, occurrence.literalCredit)]
        if (rows?.size != 1) return null
        val row = rows.single()
        if (row.albumId.isBlank() || row.trackIdentity.isBlank()) return null
        matchedRows += row
    }
    if (matchedRows.map { Triple(it.trackIdentity, it.albumId, it.literalCredit) }.toSet().size != requested.size)
        return null
    val rowMbids = matchedRows.map { row ->
        row.verifiedMbid?.let { canonicalArtistMbid(it) ?: return null }
    }
    val verifiedMbids = rowMbids.filterNotNull().toSet()
    if ((rowMbids.any { it == null } && verifiedMbids.isNotEmpty()) || verifiedMbids.size > 1) return null
    val expectedMbid = verifiedMbids.singleOrNull()
    val candidates = presentationEntries.filter { entry ->
        entry.libraryId == lib &&
            if (expectedMbid == null) entry.mbid == null
            else entry.mbid?.let(::canonicalArtistMbid) == expectedMbid &&
            entry.mergedCredits.containsAll(matchedRows.map { it.literalCredit }) &&
            entry.albumIds.containsAll(matchedRows.map { it.albumId })
    }
    val readyEntries = candidates.mapNotNull { entry ->
        val relevantRows = entry.mergedCredits.distinct().flatMap { ownerRowsByCredit[it].orEmpty() }
        val outcome = when (scope) {
            is LibraryScope.One -> ArtistExactMembershipProjection.prepare(entry, relevantRows, lib)
            is LibraryScope.All -> ArtistExactMembershipProjection.prepareAggregateRead(entry, relevantRows)
            else -> return@mapNotNull null
        }
        val snapshot = (outcome as? ArtistExactMembershipResult.Ready)?.snapshot ?: return@mapNotNull null
        val coversAll = matchedRows.all { row ->
            snapshot.members.any { member ->
                member.albumId == row.albumId && member.literalCredit == row.literalCredit &&
                    member.trackIdentity == row.trackIdentity
            }
        }
        entry.takeIf { coversAll }
    }
    val entry = readyEntries.singleOrNull() ?: return null
    return when (scope) {
        is LibraryScope.One -> if (ArtistExactNavigationPolicy.canUseStandardDetail(entry, scopedAlbums))
            AtlasArtistRoute.StandardDetail(entry) else AtlasArtistRoute.ExactMembership(entry)
        is LibraryScope.All -> AtlasArtistRoute.ExactMembership(entry)
        else -> null
    }
}

/** A missing classification cannot become a cultural/historical entity. */
internal fun atlasGenreIsEligible(genre: LibraryGenre): Boolean =
    atlasCanonicalIdShape(genre.id) && !genreIsUnclassified(genre.id)

private const val ATLAS_ARTIST_OCCURRENCE_LIMIT = 2048
private const val ATLAS_ARTIST_TRACK_KEY_LIMIT = 2048

private class AtlasArtistProjectionBuilder(private val credit: String) {
    val albumIds = LinkedHashSet<String>()
    val trackKeys = LinkedHashSet<String>()
    val occurrences = ArrayList<AtlasArtistOccurrence>()
    private val byTrack = HashMap<String, Pair<String, String>>()
    var ambiguous = false
        private set
    var projectionLimitExceeded = false
        private set

    fun add(track: Track) {
        val literalCredit = track.artist.trim()
        val trackIdentity = exactArtistTrackIdentity(track)
        val albumId = track.albumId.trim()
        if (literalCredit.isBlank() || trackIdentity.isBlank()) {
            ambiguous = true
            return
        }
        if (trackIdentity.length > ATLAS_ARTIST_TRACK_KEY_LIMIT) {
            projectionLimitExceeded = true
            return
        }
        val prior = byTrack[trackIdentity]
        if (prior != null) {
            if (prior != (albumId to literalCredit)) ambiguous = true
            return
        }
        if (occurrences.size >= ATLAS_ARTIST_OCCURRENCE_LIMIT) {
            projectionLimitExceeded = true
            return
        }
        byTrack[trackIdentity] = albumId to literalCredit
        occurrences += AtlasArtistOccurrence(trackIdentity, albumId, literalCredit)
        trackKeys += trackIdentity
        if (albumId.isNotBlank()) albumIds += albumId
    }

    fun build(): AtlasArtistProjection = AtlasArtistProjection(
        credit = credit,
        albumIds = Collections.unmodifiableList(albumIds.sorted()),
        trackKeys = Collections.unmodifiableList(trackKeys.toList()),
        occurrences = Collections.unmodifiableList(occurrences.toList()),
        ambiguous = ambiguous,
        projectionLimitExceeded = projectionLimitExceeded,
    )
}

/** Bounded artist projection. Never infers history, influence, or homonymous identities. */
internal fun atlasGenreSnapshot(genre: LibraryGenre, checkpoint: () -> Unit = {}): AtlasGenreSnapshot? {
    checkpoint()
    if (!atlasGenreIsEligible(genre)) return null
    val builders = LinkedHashMap<String, AtlasArtistProjectionBuilder>(6)
    for (track in genre.tracks) {
        checkpoint()
        val artist = track.artist.trim()
        if (artist.isBlank()) continue
        val key = artist.lowercase(Locale.ROOT)
        val builder = builders[key]
        val target = if (builder != null) builder else {
            if (builders.size >= 6) continue
            AtlasArtistProjectionBuilder(artist).also { builders[key] = it }
        }
        target.add(track)
    }
    val projections = builders.values.map(AtlasArtistProjectionBuilder::build)
    return AtlasGenreSnapshot(
        genreId = genre.id,
        title = genre.title,
        songCount = genre.tracks.size,
        albumCount = genre.albumCount,
        artists = Collections.unmodifiableList(projections.map { it.credit }),
        artistProjections = Collections.unmodifiableList(projections),
    )
}

/** Explicit directional semantics; ASSOCIATED_WITH is NOT a genealogical claim. */
internal enum class AtlasRelationKind {
    INFLUENCE, SUBGENRE, FUSION, SCENE, // K01 compatibility; not used for curated K02 entries.
    INFLUENCED_BY, INFLUENCES, SUBGENRE_OF, FUSION_OF, ASSOCIATED_WITH,
}

internal data class AtlasSource(val title: String, val url: String)

internal data class AtlasVerifiedRelation(
    val fromGenreId: String,
    val toGenreId: String,
    val kind: AtlasRelationKind,
    val sources: List<AtlasSource>,
    val targetDisplayName: String = "",
    val explanation: String = "",
)

/** Reject malformed / insecure / hostless links rather than presenting bogus attribution. */
internal fun atlasSourceIsSafe(source: AtlasSource): Boolean {
    if (source.title.isBlank() || source.title.length > 200 || source.url.length > 2048 ||
        source.title.any { it.isISOControl() } || source.url.any { it.isISOControl() } ||
        !atlasRegistryWellFormedUtf16(source.title) || !atlasRegistryWellFormedUtf16(source.url)) return false
    return atlasSourceUrlIsSafe(source.url)
}

// Deliberately narrow portable HTTPS grammar, shared with the desktop editor.
// DNS names only; no userinfo, explicit port, IP literal, fragment or raw IRI.
// Non-ASCII paths may be UTF-8 percent-encoded by the editorial operator.
private val atlasDnsLabel = Regex("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?")
private fun atlasAsciiHex(ch: Char): Boolean = ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
private fun atlasUrlTailIsSafe(tail: String): Boolean {
    var i = 0
    while (i < tail.length) {
        val ch = tail[i++]
        if (ch == '%') {
            if (i + 1 >= tail.length || !atlasAsciiHex(tail[i]) || !atlasAsciiHex(tail[i + 1])) return false
            i += 2
        } else if (ch !in 'A'..'Z' && ch !in 'a'..'z' && ch !in '0'..'9' &&
            ch !in "._~!\$&'()*+,;=:@/?-") return false
    }
    return true
}
internal fun atlasSourceUrlIsSafe(url: String): Boolean {
    if (url.length !in 9..2048 || !url.startsWith("https://")) return false
    val rest = url.substring(8)
    val boundary = rest.indexOfFirst { it == '/' || it == '?' }.let { if (it < 0) rest.length else it }
    val host = rest.substring(0, boundary)
    val labels = host.split('.')
    if (host.length > 253 || labels.size < 2 || labels.any { !atlasDnsLabel.matches(it) } ||
        labels.last().first() !in 'A'..'Z' && labels.last().first() !in 'a'..'z') return false
    return atlasUrlTailIsSafe(rest.substring(boundary))
}

/** Fail closed on unsourced, ambiguous, invalid, self-referential and duplicate edges. */
internal fun atlasAcceptedRelations(
    genreId: String,
    proposed: List<AtlasVerifiedRelation>,
): List<AtlasVerifiedRelation> = proposed.asSequence().filter { edge ->
    atlasCanonicalIdShape(genreId) && !genreIsUnclassified(genreId) &&
        edge.fromGenreId == genreId && atlasCanonicalIdShape(edge.toGenreId) &&
        !genreIsUnclassified(edge.toGenreId) && edge.toGenreId != genreId && edge.sources.size in 1..3 &&
        edge.sources.all(::atlasSourceIsSafe)
}.distinctBy { Triple(it.fromGenreId, it.toGenreId, it.kind) }.take(12).toList()

internal fun atlasRelationLabel(kind: AtlasRelationKind): String = when (kind) {
    AtlasRelationKind.INFLUENCED_BY -> "Influencias recibidas"
    AtlasRelationKind.INFLUENCES -> "Influyó en"
    AtlasRelationKind.SUBGENRE_OF -> "Subgénero de"
    AtlasRelationKind.FUSION_OF -> "Fusión de"
    AtlasRelationKind.ASSOCIATED_WITH -> "Escena relacionada"
    AtlasRelationKind.INFLUENCE -> "Relación de influencia"
    AtlasRelationKind.SUBGENRE -> "Relación de subgénero"
    AtlasRelationKind.FUSION -> "Relación de fusión"
    AtlasRelationKind.SCENE -> "Escena relacionada"
}

/**
 * K04: exact in-scope resolution. Never show origin songs for a visited page;
 * never query MediaStore/SAF or the network from an Atlas composable.
 * Multiple matches for the same canonical id violate the scoped index contract:
 * fail closed rather than selecting an arbitrary owner.
 */
internal fun atlasScopedGenre(
    genreId: String,
    genres: List<LibraryGenre>,
): LibraryGenre? = genres.singleOrNull { it.id == genreId && atlasGenreIsEligible(it) }

/** One scope-owned, non-track-copying lookup for graph, coverage and comparison.
 * Empty unique genres remain resolvable; only nonempty ones enter presentIds.
 * The host must replace rather than mutate its published LibraryGenre snapshots.
 */
internal class AtlasScopedGenreIndex private constructor(
    private val unique: Map<String, LibraryGenre>,
    val duplicateCanonicalIds: Int,
    val presentIds: Set<String>,
) {
    operator fun get(id: String): LibraryGenre? = unique[id]
    val uniqueCount: Int get() = unique.size
    fun seedCount(): Int = unique.keys.count { MichiAtlasEditorialCatalog.find(it) != null }

    companion object {
        fun build(genres: List<LibraryGenre>, checkpoint: () -> Unit = {}): AtlasScopedGenreIndex {
            val unique = LinkedHashMap<String, LibraryGenre>()
            val duplicates = HashSet<String>()
            for (genre in genres) {
                checkpoint()
                if (!atlasGenreIsEligible(genre) || genre.id in duplicates) continue
                if (unique.putIfAbsent(genre.id, genre) != null) {
                    unique.remove(genre.id)
                    duplicates.add(genre.id)
                }
            }
            val present = LinkedHashSet<String>()
            for ((id, genre) in unique) {
                checkpoint()
                if (genre.tracks.isNotEmpty()) present.add(id)
            }
            checkpoint()
            return AtlasScopedGenreIndex(Collections.unmodifiableMap(unique), duplicates.size,
                Collections.unmodifiableSet(present))
        }
    }
}

/**
 * K05: a plain playable track ID is not sufficient proof of source ownership.
 * A track can legitimately belong to multiple genres; only distinct physical
 * (source, path) identities using the SAME id make that id ambiguous. Reject
 * such ids across the entire active scope, not just inside the current genre.
 * No disk access, media scan or provider call is performed.
 */
internal fun atlasAmbiguousTrackIds(
    genres: List<LibraryGenre>,
    checkpoint: () -> Unit = {},
): Set<String> {
    val firstOwner = HashMap<String, Track>()
    val collisions = HashSet<String>()
    for (genre in genres) {
        checkpoint()
        for (track in genre.tracks) {
            checkpoint()
            if (track.id.isBlank()) {
                collisions.add(track.id)
                continue
            }
            // The input snapshot already owns Track; do not allocate a Pair per membership.
            if (track.id in collisions) continue
            val previous = firstOwner.putIfAbsent(track.id, track)
            if (previous != null && (previous.sourceId != track.sourceId || previous.filepath != track.filepath)) {
                collisions.add(track.id)
                firstOwner.remove(track.id)
            }
        }
    }
    checkpoint()
    return Collections.unmodifiableSet(collisions)
}

/** Playback delegates to UI7's authoritative filter and additionally rejects cross-genre ID collisions. */
internal fun atlasScopedPlayableTracks(
    genreId: String,
    genres: List<LibraryGenre>,
    playableTrackIds: Set<String>,
    globallyBlockedTrackIds: Set<String>,
    ambiguousTrackIds: Set<String> = atlasAmbiguousTrackIds(genres),
    checkpoint: () -> Unit = {},
): List<org.michimusic.core.models.Track> {
    checkpoint()
    val scoped = atlasScopedGenre(genreId, genres) ?: return emptyList()
    return atlasPlayableForScopedGenre(scoped, playableTrackIds, globallyBlockedTrackIds, ambiguousTrackIds, checkpoint)
}

private fun atlasPlayableForScopedGenre(
    scoped: LibraryGenre,
    playableTrackIds: Set<String>,
    globallyBlockedTrackIds: Set<String>,
    ambiguousTrackIds: Set<String>,
    checkpoint: () -> Unit,
): List<Track> {
    checkpoint()
    val admitted = canonicalGenrePlayableTracks(scoped.tracks, playableTrackIds, globallyBlockedTrackIds)
        .filter { checkpoint(); it.id.isNotBlank() && it.id !in ambiguousTrackIds &&
            it.id in playableTrackIds && it.id !in globallyBlockedTrackIds }
    checkpoint()
    return Collections.unmodifiableList(admitted)
}

/** A bounded preview of the real files, including disabled/nonplayable rows. */
internal const val ATLAS_TRACK_PREVIEW_LIMIT = 8
internal const val ATLAS_TRACK_MAX_PAGE = 100_000

internal enum class AtlasPreviewFilter { ALL, PLAYABLE_ONLY }

internal data class AtlasPlaybackSnapshot(
    val genreId: String,
    val tracks: List<org.michimusic.core.models.Track>,
    val ambiguousIds: Set<String>,
    val allPreviews: List<AtlasTrackPreview>,
    val playablePreviews: List<AtlasTrackPreview>,
)

/**
 * Build the complete scope-owned playback projection off the UI thread.
 * A null Compose result means NOT READY, never reuse an earlier owner's queue.
 * No I/O, playback mutation or MediaStore/SAF scan is performed.
 */
internal fun atlasBuildPlaybackSnapshot(
    genreId: String,
    genres: List<LibraryGenre>,
    playableTrackIds: Set<String>,
    blockedIds: Set<String>,
    ambiguousIds: Set<String> = atlasAmbiguousTrackIds(genres),
    includeLegacyPreviews: Boolean = true,
    checkpoint: () -> Unit = {},
): AtlasPlaybackSnapshot {
    // K07: callers with multiple linked Atlas pages reuse one scope-owned collision index.
    // The default keeps the pure API fail-closed for standalone callers and tests.
    checkpoint()
    val collisions = ambiguousIds
    val scoped = atlasScopedGenre(genreId, genres)
    val playable = scoped?.let { atlasPlayableForScopedGenre(it, playableTrackIds, blockedIds, collisions, checkpoint) }.orEmpty()
    return AtlasPlaybackSnapshot(
        genreId = genreId,
        tracks = playable,
        ambiguousIds = collisions,
        // The paginated screen never consumes legacy preview lists.
        allPreviews = if (includeLegacyPreviews) atlasTrackPreviews(scoped, playable, AtlasPreviewFilter.ALL, checkpoint) else emptyList(),
        playablePreviews = if (includeLegacyPreviews) atlasTrackPreviews(scoped, playable, AtlasPreviewFilter.PLAYABLE_ONLY, checkpoint) else emptyList(),
    )
}

/**
 * Explicitly authorize an outbound playback event against the SAME current page.
 * The UI never trusts a previously saved row index after changing genre, scope,
 * or permission. A pending/null projection cannot authorize playback.
 */
internal fun atlasMayDispatch(
    snapshot: AtlasPlaybackSnapshot?,
    currentGenreId: String,
    playbackIndex: Int?,
    canPlayLocally: Boolean,
): Boolean = snapshot != null && snapshot.genreId == currentGenreId &&
    canPlayLocally && playbackIndex != null && playbackIndex in snapshot.tracks.indices &&
    atlasCanonicalIdShape(currentGenreId) && !genreIsUnclassified(currentGenreId) &&
    snapshot.tracks[playbackIndex].id.let { it.isNotBlank() && it !in snapshot.ambiguousIds }

/** Resolve an explicit row against the current snapshot, not merely its index. */
internal fun atlasMayDispatchTrack(
    snapshot: AtlasPlaybackSnapshot?, currentGenreId: String,
    preview: AtlasTrackPreview, canPlayLocally: Boolean,
): Boolean {
    val index = preview.playbackIndex ?: return false
    if (!atlasMayDispatch(snapshot, currentGenreId, index, canPlayLocally)) return false
    val actual = snapshot?.tracks?.getOrNull(index) ?: return false
    return Triple(actual.sourceId, actual.id, actual.filepath) ==
        Triple(preview.track.sourceId, preview.track.id, preview.track.filepath)
}

internal data class AtlasTrackPreview(
    val track: org.michimusic.core.models.Track,
    val playbackIndex: Int?,
)

internal fun atlasTrackPreviews(
    genre: LibraryGenre?,
    playableTracks: List<org.michimusic.core.models.Track>,
    filter: AtlasPreviewFilter = AtlasPreviewFilter.ALL,
    checkpoint: () -> Unit = {},
): List<AtlasTrackPreview> {
    checkpoint()
    if (genre == null) return emptyList()
    val positions = playableTracks.withIndex().associate { (index, track) ->
        checkpoint()
        Triple(track.sourceId, track.id, track.filepath) to index
    }
    return Collections.unmodifiableList(genre.tracks.asSequence()
        .onEach { checkpoint() }
        .distinctBy { Triple(it.sourceId, it.id, it.filepath) }
        .filter { track -> filter == AtlasPreviewFilter.ALL ||
            Triple(track.sourceId, track.id, track.filepath) in positions }
        .take(ATLAS_TRACK_PREVIEW_LIMIT)
        .map { track ->
            AtlasTrackPreview(track, positions[Triple(track.sourceId, track.id, track.filepath)])
        }.toList())
}

/**
 * K08: an explicit, bounded page of local tracks for Atlas exploration.
 * Search is a strict read-only filter on this genre's existing metadata:
 * no calls to MediaStore, no provider lookup, no new playback queue.
 */
internal data class AtlasTrackPage(
    val rows: List<AtlasTrackPreview>,
    val matchingTracks: Int,
    val pageIndex: Int,
    val hasNext: Boolean,
)

/** Single admission scan shared by the standalone page and reusable UI query.
 * Preserve first physical occurrence, last authorized index, Locale.ROOT and exact totals.
 */
private fun atlasScanTrackMatches(
    tracks: List<Track>,
    playableTracks: List<Track>,
    filter: AtlasPreviewFilter,
    rawQuery: String,
    checkpoint: () -> Unit,
    match: (sourceIndex: Int, track: Track, playbackIndex: Int?, ordinal: Int) -> Unit,
): Int {
    checkpoint()
    if (tracks.isEmpty()) return 0
    val normalizedQuery = rawQuery.trim().take(96).lowercase(Locale.ROOT)
    val positions = HashMap<Triple<String, String, String>, Int>()
    for ((index, track) in playableTracks.withIndex()) {
        checkpoint()
        positions[Triple(track.sourceId, track.id, track.filepath)] = index
    }
    val unique = HashSet<Triple<String, String, String>>()
    var count = 0
    for ((sourceIndex, track) in tracks.withIndex()) {
        checkpoint()
        val identity = Triple(track.sourceId, track.id, track.filepath)
        if (!unique.add(identity)) continue
        val playbackIndex = positions[identity]
        if (filter == AtlasPreviewFilter.PLAYABLE_ONLY && playbackIndex == null) continue
        if (normalizedQuery.isNotEmpty() &&
            !track.title.lowercase(Locale.ROOT).contains(normalizedQuery) &&
            !track.artist.lowercase(Locale.ROOT).contains(normalizedQuery) &&
            !track.album.lowercase(Locale.ROOT).contains(normalizedQuery)
        ) continue
        match(sourceIndex, track, playbackIndex, count)
        count++
    }
    checkpoint()
    return count
}

/** Standalone bounded page: no retained index; useful to isolated callers and tests. */
internal fun atlasTrackPage(
    genre: LibraryGenre?,
    playableTracks: List<Track>,
    filter: AtlasPreviewFilter,
    requestedPage: Int,
    rawQuery: String,
    checkpoint: () -> Unit = {},
): AtlasTrackPage {
    val page = requestedPage.coerceIn(0, ATLAS_TRACK_MAX_PAGE)
    val offset = page.toLong() * ATLAS_TRACK_PREVIEW_LIMIT
    val rows = ArrayList<AtlasTrackPreview>(ATLAS_TRACK_PREVIEW_LIMIT)
    val count = atlasScanTrackMatches(genre?.tracks.orEmpty(), playableTracks, filter, rawQuery, checkpoint) { _, track, index, ordinal ->
        if (ordinal.toLong() >= offset && rows.size < ATLAS_TRACK_PREVIEW_LIMIT) {
            rows.add(AtlasTrackPreview(track, index))
        }
    }
    return AtlasTrackPage(Collections.unmodifiableList(rows), count, page,
        page < ATLAS_TRACK_MAX_PAGE && count.toLong() > offset + rows.size)
}

private const val ATLAS_QUERY_MAX_PAGES = 16_384 // 131,072 packed rows = 1 MiB

/** One query per current scope/genre/authorization/filter/text, no track or text copies.
 * A packed Long contains source position and playback position (-1 if unavailable).
 * Arrays are private, grow only on matches, and retain at most 1 MiB.
 * Totals continue counting beyond the retained prefix. A page outside it
 * requests the standalone off-main scan, preserving the original page cap.
 * No queue authority is granted here.
 */
internal class AtlasTrackQuery private constructor(
    private val tracks: List<Track>,
    private val matches: LongArray,
    private val stored: Int,
    val matchingTracks: Int,
) {
    fun page(requestedPage: Int): AtlasTrackPage? {
        val page = requestedPage.coerceIn(0, ATLAS_TRACK_MAX_PAGE)
        val start = page * ATLAS_TRACK_PREVIEW_LIMIT
        // The retained prefix ends at a page boundary. An out-of-range empty page
        // needs no scan; a real page beyond the prefix does.
        if (start >= stored && start < matchingTracks) return null
        val end = minOf(start + ATLAS_TRACK_PREVIEW_LIMIT, stored)
        val rows = ArrayList<AtlasTrackPreview>(ATLAS_TRACK_PREVIEW_LIMIT)
        for (i in start until end) {
            val packed = matches[i]
            val source = (packed ushr 32).toInt()
            val playback = packed.toInt().takeIf { it >= 0 }
            rows.add(AtlasTrackPreview(tracks[source], playback))
        }
        return AtlasTrackPage(Collections.unmodifiableList(rows), matchingTracks, page,
            page < ATLAS_TRACK_MAX_PAGE && matchingTracks > start + rows.size)
    }

    companion object {
        fun build(genre: LibraryGenre?, playableTracks: List<Track>, filter: AtlasPreviewFilter,
                  rawQuery: String, retainedPages: Int = ATLAS_QUERY_MAX_PAGES,
                  checkpoint: () -> Unit = {}): AtlasTrackQuery {
            checkpoint()
            val source = genre?.tracks.orEmpty()
            // Avoid O(n) indexed access on a non-random-access host list. Copy only references.
            val tracks = if (source is java.util.RandomAccess) source else ArrayList<Track>().apply {
                for (track in source) { checkpoint(); add(track) }
            }
            val retainedRows = retainedPages.coerceIn(1, ATLAS_QUERY_MAX_PAGES) * ATLAS_TRACK_PREVIEW_LIMIT
            var packed = LongArray(0)
            var stored = 0
            val total = atlasScanTrackMatches(tracks, playableTracks, filter, rawQuery, checkpoint) { sourceIndex, _, playbackIndex, _ ->
                if (stored < retainedRows) {
                    if (stored == packed.size) {
                        checkpoint()
                        packed = packed.copyOf(minOf(retainedRows, maxOf(8, packed.size * 2)))
                    }
                    packed[stored++] = (sourceIndex.toLong() shl 32) or
                        ((playbackIndex ?: -1).toLong() and 0xffffffffL)
                }
            }
            checkpoint()
            return AtlasTrackQuery(tracks, packed, stored, total)
        }
    }
}

/** A delayed pager action cannot advance a different query result or exceed the cap. */
internal fun atlasTrackPageStep(result: AtlasTrackPage, currentPage: Int, step: Int): Int? {
    if (currentPage != result.pageIndex || currentPage !in 0..ATLAS_TRACK_MAX_PAGE) return null
    return when (step) {
        -1 -> (currentPage - 1).takeIf { currentPage > 0 }
        1 -> (currentPage + 1).takeIf { result.hasNext && currentPage < ATLAS_TRACK_MAX_PAGE }
        else -> null
    }
}

/** K03: maximum eight distinct editorial stops; no duplicate trail or unverified hop. */
internal const val ATLAS_MAX_ROUTE_DEPTH = 8

internal fun atlasRouteShape(rootId: String, trail: List<String>): Boolean =
    trail.size in 1..ATLAS_MAX_ROUTE_DEPTH && trail.first() == rootId &&
        trail.all { atlasCanonicalIdShape(it) && !genreIsUnclassified(it) } &&
        trail.distinct().size == trail.size

/** The saved state is a proposal, explicitly bound to its exact scope and root.
 * It still needs the live documentary validation before exposing actions. */
internal fun atlasEncodeSavedTrail(scope: String, rootId: String, trail: List<String>): List<String> =
    listOf(scope) + if (atlasRouteShape(rootId, trail)) trail else listOf(rootId)

internal fun atlasRestoreSavedTrail(scope: String, rootId: String, saved: List<String>): ArrayList<String>? {
    if (saved.size !in 2..(ATLAS_MAX_ROUTE_DEPTH + 1) || saved.first() != scope) return null
    val proposed = saved.drop(1)
    return if (atlasRouteShape(rootId, proposed)) ArrayList(proposed) else null
}

/**
 * Pure, bounded navigation. The current page must own the accepted directed edge,
 * the destination must have a published page, and a cycle rewinds the existing
 * trail instead of allocating a second copy of the same cultural node.
 */
internal fun atlasAdvanceRoute(
    trail: List<String>,
    fromGenreId: String,
    edge: AtlasVerifiedRelation,
    destinationPublished: Boolean,
): List<String>? {
    val root = trail.firstOrNull() ?: return null
    if (!destinationPublished || !atlasRouteShape(root, trail) ||
        trail.last() != fromGenreId || edge.fromGenreId != fromGenreId ||
        atlasAcceptedRelations(fromGenreId, listOf(edge)).isEmpty()
    ) return null
    val backIndex = trail.indexOf(edge.toGenreId)
    if (backIndex >= 0) return trail.take(backIndex + 1)
    if (trail.size >= ATLAS_MAX_ROUTE_DEPTH) return null
    return trail + edge.toGenreId
}

/** Jump only to an already-visited route stop. No arbitrary genre navigation. */
internal fun atlasRewindRoute(trail: List<String>, genreId: String): List<String>? {
    val root = trail.firstOrNull() ?: return null
    if (!atlasRouteShape(root, trail)) return null
    val index = trail.indexOf(genreId)
    return if (index < 0) null
        else trail.take(index + 1)
}

/** Save only the active trail; popped or invalidated pages must not accumulate
 * in the Activity saved-state Bundle. Root and shared ancestors keep their state.
 * This is a retention policy, not navigation authorization.
 */
internal fun atlasDiscardedRouteIds(previous: List<String>, next: List<String>): Set<String> =
    previous.toSet() - next.toSet()

/** Null at the origin means the containing GenreLibraryPanel owns the back action. */
internal fun atlasPreviousRoute(trail: List<String>): List<String>? =
    if (trail.size > 1) trail.dropLast(1) else null

/**
 * K09 — a transparent, ephemeral listening path through sourced genre relations.
 * A track is a local example of a genre; it is NOT evidence that this particular
 * recording historically influenced another. Nothing is persisted, fetched,
 * tagged or handed to a second playback engine.
 */
internal const val ATLAS_LISTENING_ROUTE_LIMIT = 6

internal data class AtlasListeningStop(
    val genreId: String,
    val displayName: String,
    val track: org.michimusic.core.models.Track,
    val relationKind: AtlasRelationKind?,
)

internal data class AtlasListeningRoute(
    val originGenreId: String,
    val stops: List<AtlasListeningStop>,
) {
    val tracks: List<org.michimusic.core.models.Track> get() = stops.map { it.track }
}

/**
 * Off-main read of already-loaded scope. Only the exact local genre and outgoing
 * edges admitted by atlasAcceptedRelations may contribute. One owner-safe track
 * per distinct genre, no duplicate physical recording, at most six stops.
 * The relation order is the curated editorial order; no inferred similarity or
 * shuffled/implicit playback and no provenance claim for a chosen track.
 */
internal fun atlasBuildListeningRoute(
    originGenreId: String,
    genres: List<LibraryGenre>,
    playableTrackIds: Set<String>,
    globallyBlockedTrackIds: Set<String>,
    ambiguousIds: Set<String>,
    proposedRelations: List<AtlasVerifiedRelation>,
    checkpoint: () -> Unit = {},
): AtlasListeningRoute {
    return atlasBuildListeningRoute(originGenreId, AtlasScopedGenreIndex.build(genres, checkpoint),
        playableTrackIds, globallyBlockedTrackIds, ambiguousIds, proposedRelations, checkpoint)
}

internal fun atlasBuildListeningRoute(
    originGenreId: String,
    index: AtlasScopedGenreIndex,
    playableTrackIds: Set<String>,
    globallyBlockedTrackIds: Set<String>,
    ambiguousIds: Set<String>,
    proposedRelations: List<AtlasVerifiedRelation>,
    checkpoint: () -> Unit = {},
): AtlasListeningRoute {
    checkpoint()
    if (index[originGenreId] == null) {
        return AtlasListeningRoute(originGenreId, emptyList())
    }
    val candidates = listOf(originGenreId to null) +
        atlasAcceptedRelations(originGenreId, proposedRelations).map { it.toGenreId to it }
    val seenTracks = HashSet<Triple<String, String, String>>()
    val seenTrackIds = HashSet<String>()
    val seenGenres = HashSet<String>()
    val stops = ArrayList<AtlasListeningStop>(ATLAS_LISTENING_ROUTE_LIMIT)
    for ((genreId, relation) in candidates) {
        checkpoint()
        if (!seenGenres.add(genreId)) continue
        val local = index[genreId] ?: continue
        val track = atlasPlayableForScopedGenre(local,
            playableTrackIds, globallyBlockedTrackIds, ambiguousIds, checkpoint).firstOrNull {
                checkpoint()
                it.id !in seenTrackIds && Triple(it.sourceId, it.id, it.filepath) !in seenTracks
            }
        if (track == null) {
            if (genreId == originGenreId) return AtlasListeningRoute(originGenreId, emptyList())
            continue
        }
        seenTracks.add(Triple(track.sourceId, track.id, track.filepath))
        seenTrackIds.add(track.id)
        stops += AtlasListeningStop(genreId, local.title, track, relation?.kind)
        if (stops.size >= ATLAS_LISTENING_ROUTE_LIMIT) break
    }
    checkpoint()
    return AtlasListeningRoute(originGenreId, Collections.unmodifiableList(stops))
}

/** Route playback requires explicit tap, current page, local permission and 2+ genres. */
internal fun atlasMayDispatchListeningRoute(
    route: AtlasListeningRoute?,
    currentGenreId: String,
    canPlayLocally: Boolean,
    ambiguousIds: Set<String>?,
): Boolean = route != null && route.originGenreId == currentGenreId &&
    canPlayLocally && ambiguousIds != null && route.stops.size in 2..ATLAS_LISTENING_ROUTE_LIMIT &&
    route.stops.firstOrNull()?.genreId == currentGenreId && route.stops.first().relationKind == null &&
    route.stops.drop(1).all { it.relationKind != null } &&
    route.stops.all { atlasCanonicalIdShape(it.genreId) && !genreIsUnclassified(it.genreId) } &&
    route.stops.map { it.genreId }.distinct().size == route.stops.size &&
    route.stops.none { it.track.id.isBlank() || it.track.id in ambiguousIds } &&
    // A caller-supplied collision index is not proof that the route itself has unique IDs.
    route.stops.map { it.track.id }.distinct().size == route.stops.size &&
    route.stops.map { Triple(it.track.sourceId, it.track.id, it.track.filepath) }
        .distinct().size == route.stops.size
