package org.michimusic.player

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.michimusic.core.models.Album
import org.michimusic.core.models.Artist
import org.michimusic.core.models.Playlist
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import org.michimusic.player.wave2.Wave2CueProgram
import org.michimusic.player.wave2.Wave2CueBatchPolicy
import org.michimusic.player.wave2.Wave2CueSessionReceipt

import org.michimusic.data.repository.LocalMediaRepository
import org.michimusic.data.cache.toTrack as toCatalogTrack

class LibraryProvider(
    private val context: Context,
    private val repository: LocalMediaRepository,
    private val currentLocalCatalog: (suspend () -> List<Track>?)? = null,
    private val requireIndexedAuthority: Boolean = false,
    private val indexedLookup: (suspend (List<String>) -> List<Track>)? = null,
    private val localReferenceCurrent: ((List<Track>) -> Boolean)? = null,
    private val selectedFileReadable: ((Track) -> Boolean)? = null,
) {

    companion object {
        const val ROOT = "__ROOT__"
        const val ALBUMS = "albums"
        const val ALBUM = "album"
        const val ARTISTS = "artists"
        const val ARTIST = "artist"
        const val SONGS = "songs"
        const val PLAYLISTS = "playlists"
        const val PLAYLIST = "playlist"
        const val SMART_LAST_ADDED = "smart_last_added"
        const val SMART_TOP_TRACKS = "smart_top_tracks"
        const val QUEUE = "queue"
        const val SEP = "/"
        const val SONG_PREFIX = "song"

        fun buildAlbumId(albumCoverId: String) = "$ALBUM$SEP$albumCoverId"
        fun buildArtistId(artistId: String) = "$ARTIST$SEP$artistId"
        fun buildSongId(songId: String) = "$SONG_PREFIX$SEP$songId"
        fun buildPlaylistId(playlistId: String) = "$PLAYLIST$SEP$playlistId"
        fun buildAlbumSongId(albumCoverId: String, songId: String) =
            "$ALBUM$SEP$albumCoverId$SEP$SONG_PREFIX$SEP$songId"
        fun buildArtistAlbumId(artistId: String, albumCoverId: String) =
            "$ARTIST$SEP$artistId$SEP$ALBUM$SEP$albumCoverId"
        fun buildArtistAlbumSongId(artistId: String, albumCoverId: String, songId: String) =
            "$ARTIST$SEP$artistId$SEP$ALBUM$SEP$albumCoverId$SEP$SONG_PREFIX$SEP$songId"
        fun buildPlaylistSongId(playlistId: String, songId: String) =
            "$PLAYLIST$SEP$playlistId$SEP$SONG_PREFIX$SEP$songId"

        fun extractAlbumCoverId(mediaId: String): String? {
            val parts = mediaId.split(SEP)
            return if (parts.size >= 2 && parts[0] == ALBUM) parts[1] else null
        }

        fun extractArtistId(mediaId: String): String? {
            val parts = mediaId.split(SEP)
            return if (parts.size >= 2 && parts[0] == ARTIST) parts[1] else null
        }

        fun extractArtistAlbumCoverId(mediaId: String): String? {
            val parts = mediaId.split(SEP)
            return if (parts.size >= 4 && parts[0] == ARTIST && parts[2] == ALBUM) parts[3] else null
        }

        fun extractPlaylistId(mediaId: String): String? {
            val parts = mediaId.split(SEP)
            return if (parts.size >= 2 && parts[0] == PLAYLIST) parts[1] else null
        }

        fun extractSongId(mediaId: String): String? = ui9SongMediaId(mediaId)

        private fun coverUri(albumId: String): Uri =
            "content://media/external/audio/albumart/$albumId".toUri()
    }

    private var cachedAlbums: List<LocalMediaRepository.LocalAlbum> = emptyList()
    private var cachedTracks: List<Track> = emptyList()
    private var cachedPlaylists: List<Pair<Playlist, List<Track>>> = emptyList()
    private var cachedArtists: List<Pair<Artist, List<LocalMediaRepository.LocalAlbum>>> = emptyList()

    // Guards resolveForPlayback()'s data: refresh() is real MediaStore I/O (loadPlaylists()
    // in particular runs its own query with no internal caching), so playback commands must
    // not trigger it on every single call. ensureLoaded() runs refresh() exactly once - the
    // first time anything needs the cache - instead of relying on a browsing-only callback
    // (onGetLibraryRoot/onPlaybackResumption) that a plain MediaController never triggers.
    private var isLoaded = false
    private val loadMutex = Mutex()

    suspend fun ensureLoaded() {
        if (isLoaded) return
        loadMutex.withLock {
            if (isLoaded) return@withLock
            refresh()
        }
    }

    suspend fun refresh() {
        cachedTracks = repository.loadTracks()
        cachedAlbums = repository.loadAlbums()
        cachedPlaylists = repository.loadPlaylists()
        cachedArtists = repository.loadArtists()
        isLoaded = true
    }

    /**
     * Adds embedded artwork to one resolved MediaItem. Safe to call from an IO
     * coroutine; returns the original item when the file has no picture.
     */
    suspend fun withEmbeddedArtwork(item: MediaItem): MediaItem {
        val songId = extractSongId(item.mediaId) ?: return item
        val evidence = catalogEvidence(listOf(songId)) ?: return item
        val track = resolveSongTrack(item, evidence) ?: return item
        if (item.mediaMetadata.extras?.containsKey(PlaybackMediaMetadata.EXTRA_CATALOG_REVISION) == true &&
            !ui9CatalogRevisionMatches(track, item)) return item
        if (!catalogStillCurrent(evidence) ||
            ui9ItemIndexRevision(item) != ui9IndexRevisionValue(track.playbackCatalogRevision)) return item
        val bytes = EmbeddedArtwork.load(context, track) ?: return item
        // Never publish artwork read after its catalog authorization changed.
        if (!catalogStillCurrent(evidence)) return item
        val existing = item.mediaMetadata
        return item.buildUpon()
            .setMediaMetadata(PlaybackMediaMetadata.build(
                track,
                bytes,
                queueEntryId = existing.queueEntryId,
                cueReceipt = existing.cueReceipt,
                cueServiceResolved = existing.extras
                    ?.getBoolean(PlaybackMediaMetadata.EXTRA_CUE_SERVICE_RESOLVED) == true,
            ))
            .build()
    }

    fun getRootChildren(): List<MediaItem> = listOf(
        MediaItem.Builder()
            .setMediaId(ALBUMS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Albums")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
        MediaItem.Builder()
            .setMediaId(ARTISTS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Artists")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
        MediaItem.Builder()
            .setMediaId(SONGS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Songs")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
        MediaItem.Builder()
            .setMediaId(PLAYLISTS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Playlists")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
        MediaItem.Builder()
            .setMediaId(SMART_LAST_ADDED)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Last Added")
                    .setSubtitle("Recently added tracks")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
        MediaItem.Builder()
            .setMediaId(SMART_TOP_TRACKS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Top Tracks")
                    .setSubtitle("Most played tracks")
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build(),
    )

    fun getChildren(parentId: String): List<MediaItem> = when (parentId) {
        ALBUMS -> cachedAlbums.map { it.toBrowsableAlbum() }
        ARTISTS -> cachedArtists.map { (artist, _) -> artist.toBrowsableArtist() }
        SONGS -> cachedTracks.map { it.toPlayableSong(it.coverId.let { cid -> "$ALBUM$SEP$cid" }) }
        PLAYLISTS -> cachedPlaylists.map { it.toBrowsablePlaylist() }
        SMART_LAST_ADDED -> cachedTracks
            .sortedByDescending { it.dateAdded }
            .take(50)
            .map { it.toPlayableSong("$SMART_LAST_ADDED$SEP$SONG_PREFIX$SEP${it.id}") }
        SMART_TOP_TRACKS -> cachedTracks.take(50)
            .map { it.toPlayableSong("$SMART_TOP_TRACKS$SEP$SONG_PREFIX$SEP${it.id}") }
        else -> {
            val albumCoverId = extractAlbumCoverId(parentId)
            if (albumCoverId != null) {
                cachedAlbums
                    .singleOrNull { it.album.coverId == albumCoverId }
                    ?.tracks?.map { track ->
                        track.toPlayableSong(buildAlbumId(albumCoverId))
                    } ?: emptyList()
            } else {
                val artistId = extractArtistId(parentId)
                if (artistId != null) {
                    val artistAlbumCoverId = extractArtistAlbumCoverId(parentId)
                    if (artistAlbumCoverId != null) {
                        cachedArtists.singleOrNull { it.first.id == artistId }?.second
                            ?.singleOrNull { it.album.coverId == artistAlbumCoverId }
                            ?.tracks?.map { track ->
                                track.toPlayableSong(buildArtistAlbumId(artistId, artistAlbumCoverId))
                            } ?: emptyList()
                    } else {
                        cachedArtists
                            .singleOrNull { it.first.id == artistId }
                            ?.second?.map { album ->
                                MediaItem.Builder()
                                    .setMediaId(buildArtistAlbumId(artistId, album.album.coverId))
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(album.album.title)
                                            .setArtist(album.album.artist)
                                            .setArtworkUri(coverUri(album.album.coverId))
                                            .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
                                            .setIsBrowsable(true)
                                            .setIsPlayable(false)
                                            .build()
                                    )
                                    .build()
                            } ?: emptyList()
                    }
                } else {
                    val playlistId = extractPlaylistId(parentId)
                    if (playlistId != null) {
                        cachedPlaylists
                            .singleOrNull { it.first.id == playlistId }
                            ?.second?.map { track ->
                                track.toPlayableSong(buildPlaylistId(playlistId))
                            } ?: emptyList()
                    } else emptyList()
                }
            }
        }
    }

    fun getItem(mediaId: String): MediaItem? {
        val songId = extractSongId(mediaId)
        if (songId == null && !ui9CollectionMediaId(mediaId)) return null
        if (songId != null) {
            return songCandidates(mediaId, cachedTracks.filter { it.id == songId })
                .distinctBy(::songIdentity).singleOrNull()
                ?.toPlayableSong()?.buildUpon()?.setMediaId(mediaId)?.build()
        }
        val albumCoverId = extractAlbumCoverId(mediaId)
        if (albumCoverId != null) {
            return cachedAlbums.singleOrNull { it.album.coverId == albumCoverId }?.toBrowsableAlbum()
        }
        val artistId = extractArtistId(mediaId)
        if (artistId != null) {
            val artist = cachedArtists.singleOrNull { it.first.id == artistId }?.first
            if (artist != null && extractArtistAlbumCoverId(mediaId) == null) return artist.toBrowsableArtist()
            val artistAlbumCoverId = extractArtistAlbumCoverId(mediaId)
            if (artistAlbumCoverId != null) {
                return cachedArtists.singleOrNull { it.first.id == artistId }?.second
                    ?.singleOrNull { it.album.coverId == artistAlbumCoverId }?.toBrowsableAlbum()
            }
        }
        val playlistId = extractPlaylistId(mediaId)
        if (playlistId != null) {
            return cachedPlaylists.singleOrNull { it.first.id == playlistId }?.toBrowsablePlaylist()
        }
        return null
    }

    // Contextual song IDs are song requests, not folder expansion requests.
    // Only candidates already present in the appropriate catalog may be played.
    private fun songCandidates(mediaId: String, bareCandidates: List<Track>): List<Track> {
        val songId = extractSongId(mediaId) ?: return emptyList()
        val artistId = extractArtistId(mediaId)
        val artistAlbumId = extractArtistAlbumCoverId(mediaId)
        val albumId = extractAlbumCoverId(mediaId)
        val playlistId = extractPlaylistId(mediaId)
        val candidates = when {
            artistId != null -> {
                val albums = cachedArtists.singleOrNull { it.first.id == artistId }?.second ?: return emptyList()
                if (artistAlbumId == null) albums.flatMap { it.tracks }
                else albums.singleOrNull { it.album.coverId == artistAlbumId }?.tracks ?: return emptyList()
            }
            albumId != null -> {
                val albums = cachedAlbums.filter { it.album.coverId == albumId }
                if (albums.size > 1) return emptyList()
                albums.singleOrNull()?.tracks.orEmpty() +
                    bareCandidates.filter { it.coverId == albumId } // legacy SONGS contextual IDs
            }
            playlistId != null -> cachedPlaylists.singleOrNull { it.first.id == playlistId }?.second ?: return emptyList()
            else -> bareCandidates
        }
        return candidates.filter { it.id == songId }
    }

    private fun songIdentity(track: Track): List<String> =
        listOf(track.source.name, track.sourceId, track.id, track.filepath, track.size.toString(), track.contentHash,
            ui9IndexRevisionValue(track.playbackCatalogRevision).toString())

    private fun playbackUri(path: String): Uri =
        ui9CanonicalUri(path).toUri()

    private data class CatalogEvidence(
        val local: List<Track>?,
        val candidates: Map<String, List<Track>>,
        val publishedById: Map<String, List<Track>>,
    )

    private suspend fun catalogEvidence(ids: List<String>): CatalogEvidence? {
        val local = if (currentLocalCatalog != null) currentLocalCatalog.invoke() else cachedTracks
        val unique = ids.distinct()
        val dao = PlayerDependencies.trackDao
        val lookup = indexedLookup
        val indexed = when {
            lookup != null -> unique.chunked(400).flatMap { lookup(it) }
            dao != null -> dao.getPlaybackTracksByIds(unique).map { it.toCatalogTrack() }
            requireIndexedAuthority -> return null
            else -> null // standalone repository/test: no durable index configured
        }
        val wanted = unique.toHashSet()
        val current = ui9CurrentCatalogCandidates(local.orEmpty().filter { it.id in wanted }, indexed,
            org.michimusic.data.cache.MichiDatabase.DEFAULT_DEVICE_LIBRARY_ID)
        val published = cachedTracks.filter { it.id in wanted }.groupBy { it.id }
        return CatalogEvidence(local, current.groupBy { it.id }, published)
    }

    private suspend fun catalogStillCurrent(evidence: CatalogEvidence): Boolean =
        currentLocalCatalog?.let { it() === evidence.local } ?: true

    private fun resolveSongTrack(item: MediaItem, evidence: CatalogEvidence,
                                 requireContextMembership: Boolean = true): Track? {
        val songId = extractSongId(item.mediaId) ?: return null
        val extras = item.mediaMetadata.extras
        val suppliedId = extras?.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID)
        if (suppliedId != null && suppliedId != songId) return null
        val owner = extras?.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID)
        val origin = extras?.getString(PlaybackMediaMetadata.EXTRA_ORIGIN)
        if ((extras?.containsKey(PlaybackMediaMetadata.EXTRA_TRACK_ID) == true && suppliedId == null) ||
            (extras?.containsKey(PlaybackMediaMetadata.EXTRA_SOURCE_ID) == true && owner == null) ||
            (extras?.containsKey(PlaybackMediaMetadata.EXTRA_ORIGIN) == true && origin == null)) return null
        // MediaController IPC may omit LocalConfiguration. RequestMetadata carries
        // the URI hint explicitly; never open a URI merely because a client supplied it.
        val localUri = item.localConfiguration?.uri?.toString()?.let(::playbackUri)
        val requestUri = item.requestMetadata.mediaUri?.toString()?.let(::playbackUri)
        if (localUri != null && requestUri != null && localUri != requestUri) return null
        val wantedUri = requestUri ?: localUri
        fun matches(track: Track): Boolean = track.id == songId && track.filepath.isNotBlank() &&
            (owner == null || track.sourceId == owner) &&
            (origin == null || track.source.name == origin) &&
            (wantedUri == null || playbackUri(track.filepath) == wantedUri) &&
            (extras?.containsKey(PlaybackMediaMetadata.EXTRA_INDEX_REVISION) != true ||
                ui9ItemIndexRevision(item)?.let { ui9IndexRevisionMatches(it.takeIf { v -> v >= 0L }, track.playbackCatalogRevision) } == true)

        val contextual = extractAlbumCoverId(item.mediaId) != null ||
            extractArtistId(item.mediaId) != null || extractPlaylistId(item.mediaId) != null
        val candidates = evidence.candidates[songId].orEmpty()
        val membership = if (contextual && requireContextMembership) songCandidates(item.mediaId, candidates)
            .mapNotNull(::ui9TrackIdentity).toSet() else null
        val chosen = candidates.filter { track ->
            matches(track) && (membership == null || ui9TrackIdentity(track) in membership)
        }.distinctBy(::songIdentity).singleOrNull() ?: return null
        // Partial hints (owner only, URI only, origin only) must not silently
        // retarget a published binding when another row becomes unique.
        if (owner == null || origin == null || wantedUri == null) {
            val published = songCandidates(item.mediaId, evidence.publishedById[songId].orEmpty())
            if (!ui9PartialPublishedBindingMatches(published, chosen, owner, origin, wantedUri?.toString())) return null
        }
        return chosen
    }

    /** A resolved service item must carry complete file identity, not only its mediaId. */
    internal suspend fun resolveVerifiedTrack(item: MediaItem): Track? {
        val identity = savedTrackIdentity(item) ?: return null
        if (ui9ObservedIdentity(item) != identity) return null
        ensureLoaded()
        val evidence = catalogEvidence(listOf(identity.trackId)) ?: return null
        val track = resolveSongTrack(item, evidence) ?: return null
        if (!catalogStillCurrent(evidence)) return null
        return track.takeIf {
            it.id == identity.trackId && it.sourceId == identity.sourceId &&
                it.source.name == identity.origin && playbackUri(it.filepath).toString() == identity.uri &&
                ui9CatalogRevisionMatches(it, item) &&
                ui9ItemIndexRevision(item) == ui9IndexRevisionValue(it.playbackCatalogRevision)
        }
    }

    /** Re-resolves a CUE clip against an independently enumerated physical
     * local library row. MediaSession callers cannot invent source URI, owner,
     * range or queue evidence by filling MediaMetadata.extras themselves.
     * CUE filenames are NEVER interpreted as filesystem paths.
     */
    private suspend fun resolveVerifiedCueClip(item: MediaItem,
        inspectedM4a: MutableMap<String, String?> = mutableMapOf()): MediaItem? {
        val authority = PlayerDependencies.outputAuthority.value
        if (!authority.isLocal || authority.endpointId != "local_phone" ||
            !org.michimusic.core.intelligence.MichiPlaybackIntentFence.permits()) return null
        val virtualId = extractSongId(item.mediaId) ?: return null
        if (!Wave2CueProgram.isCueMediaId(virtualId)) return null
        val extras = item.mediaMetadata.extras ?: return null
        val physicalId = extras.getString(PlaybackMediaMetadata.EXTRA_CUE_PHYSICAL_TRACK_ID)
            ?.takeIf { it.isNotBlank() } ?: return null
        val cueFile = extras.getString(PlaybackMediaMetadata.EXTRA_CUE_FILE) ?: return null
        val cueTrackNumber = extras.getInt(PlaybackMediaMetadata.EXTRA_CUE_TRACK_NUMBER, 0)
        val requestedSource = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ?: return null
        val occurrence = SignalTruthQueueEntryPolicy.verifiedEntryId(
            virtualId, extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID),
            requestedSource, extras.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID),
        ) ?: return null
        val requestedUri = item.localConfiguration?.uri?.toString() ?: return null
        val startMs = item.clippingConfiguration.startPositionMs
        val endMs = item.clippingConfiguration.endPositionMs
        // SAF rows must be resolved against the current index even if the
        // media browser still has a cached Track. MediaStore remains on its
        // original resolver. The whole program receives a fresh read probe below.
        val uri = Uri.parse(requestedUri)
        val isSaf = uri.scheme == "content" && requestedSource.isNotBlank() &&
            try { android.provider.DocumentsContract.isDocumentUri(context, uri) }
            catch (cancelled: java.util.concurrent.CancellationException) { throw cancelled }
            catch (_: RuntimeException) { return null }
        val indexed = if (isSaf) {
            val row = PlayerDependencies.trackDao?.getTrackBySource(requestedSource, physicalId)
                ?.toTrack() ?: return null
            listOf(row)
        } else {
            val candidates = cachedTracks.filter { it.id == physicalId && it.sourceId == requestedSource }
            if (candidates.isEmpty())
                PlayerDependencies.trackDao?.getTracksById(physicalId)?.map { it.toTrack() }.orEmpty()
            else candidates
        }
        val matches = indexed.filter { physical ->
            physical.id == physicalId && physical.sourceId == requestedSource &&
                physical.source == TrackSource.LOCAL &&
                Wave2CueSessionFactory.uriForOwnedPath(physical.filepath)?.toString() == requestedUri &&
                Wave2CueSessionReceipt.authorized(
                    Wave2CueSessionReceipt.Claim(
                        virtualId, physicalId, requestedSource, cueFile, cueTrackNumber,
                        requestedUri, startMs, endMs, occurrence,
                    ),
                    Wave2CueSessionReceipt.ObservedOwner(
                        physical.id, physical.sourceId, requestedUri, physical.duration,
                        local = physical.source == TrackSource.LOCAL,
                    ),
                )
        }
        // Duplicate library-owner rows are ambiguous even when IDs are equal.
        if (matches.size != 1) return null
        val physical = matches.single()
        val virtual = physical.copy(
            id = virtualId,
            title = item.mediaMetadata.title?.toString()?.take(512)?.takeIf { it.isNotBlank() }
                ?: "Track $cueTrackNumber",
            artist = item.mediaMetadata.artist?.toString()?.take(512) ?: physical.artist,
            album = item.mediaMetadata.albumTitle?.toString()?.take(512) ?: physical.album,
            duration = endMs - startMs,
            trackNumber = cueTrackNumber,
            contentHash = "",
            replayGainTrack = Float.NaN,
            replayGainAlbum = Float.NaN,
            observedArtistMbids = emptyList(),
            observedAlbumArtistMbids = emptyList(),
            observedRecordingMbids = emptyList(),
            observedReleaseMbids = emptyList(),
            observedTagsParsed = false,
        )
        // Never trust a client-side local tag across MediaSession. Reconstruct
        // the exact window only from the verified canonical CUE claim and owner.
        val exactEnabled = Wave2CueExactMediaSourceFactory.enabled()
        // Inspect only the independently verified physical URI; never follow
        // the FILE path in the CUE sheet or trust a client-supplied digest/tag.
        // One bounded, ephemeral cache per atomic program (including negative results).
        val alacDigest = if (exactEnabled && cueFile.endsWith(".m4a", ignoreCase = true)) {
            if (inspectedM4a.containsKey(requestedUri)) inspectedM4a[requestedUri]
            else if (inspectedM4a.size < 16) {
                org.michimusic.player.wave2.Wave2AlacLocalInspection.digest(context, uri)
                    .also { inspectedM4a[requestedUri] = it }
            } else null
        } else null
        val exactTag = if (exactEnabled)
            Wave2CueSessionFactory.verifiedServicePcmTag(item.mediaId, requestedUri, cueFile,
                startMs, endMs, physical.duration, occurrence, alacDigest) else null
        return item.buildUpon()
            .setUri(requireNotNull(Wave2CueSessionFactory.uriForOwnedPath(physical.filepath)))
            .setTag(exactTag)
            .setMediaMetadata(PlaybackMediaMetadata.build(
                virtual,
                queueEntryId = occurrence,
                cueReceipt = PlaybackMediaMetadata.CueReceipt(physical.id, cueFile, cueTrackNumber),
                cueServiceResolved = true,
            ))
            .build()
    }

    suspend fun resolveForPlayback(mediaItems: List<MediaItem>): List<MediaItem> =
        resolveForPlayback(mediaItems, null)

    internal suspend fun resolveForPlayback(mediaItems: List<MediaItem>,
                                            savedCatalog: UI9SavedCatalogEvidence?): List<MediaItem> {
        val requestedIds = mediaItems.map { it.mediaId }
        if (Wave2CueBatchPolicy.containsReservedCue(requestedIds)) {
            // Unlike ordinary browse expansion, a CUE queue is an atomic
            // user-confirmed program. One invalid clip revokes the ENTIRE list.
            if (!Wave2CueBatchPolicy.isCanonicalRequest(requestedIds)) return emptyList()
            val beforeAuthority = PlayerDependencies.outputAuthority.value
            val beforeIntent = org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot()
            if (!beforeAuthority.isLocal || beforeAuthority.endpointId != "local_phone" ||
                !beforeIntent.localAllowed || beforeIntent.pending) return emptyList()
            val resolvedClips = ArrayList<MediaItem>(mediaItems.size)
            val receipts = ArrayList<Wave2CueBatchPolicy.VerifiedClip>(mediaItems.size)
            val inspectedM4a = mutableMapOf<String, String?>()
            for (requested in mediaItems) {
                val verified = resolveVerifiedCueClip(requested, inspectedM4a) ?: return emptyList()
                val extras = verified.mediaMetadata.extras ?: return emptyList()
                receipts += Wave2CueBatchPolicy.VerifiedClip(
                    mediaId = verified.mediaId,
                    queueEntryId = extras.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)
                        ?: return emptyList(),
                    physicalTrackId = extras.getString(PlaybackMediaMetadata.EXTRA_CUE_PHYSICAL_TRACK_ID)
                        ?: return emptyList(),
                    sourceId = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID)
                        ?: return emptyList(),
                    sourceUri = verified.localConfiguration?.uri?.toString()
                        ?: return emptyList(),
                    trackNumber = extras.getInt(PlaybackMediaMetadata.EXTRA_CUE_TRACK_NUMBER, 0),
                    startMs = verified.clippingConfiguration.startPositionMs,
                    endMs = verified.clippingConfiguration.endPositionMs,
                )
                resolvedClips += verified
            }
            if (!Wave2CueBatchPolicy.acceptsWholeProgram(requestedIds, receipts)) return emptyList()
            // Read each unique SAF URI off-main before the whole queue is admitted.
            // A revoked grant rejects every clip, including previously verified ones.
            val access = org.michimusic.player.wave2.Wave2SafAndroidRestorePreflight(context)
                .inspectResolved(resolvedClips)
            if (!access.decision.mayRestore) return emptyList()
            // A handoff may happen during suspended DAO fallback resolution.
            // A stale local CUE claim must not borrow the new output authority.
            if (PlayerDependencies.outputAuthority.value != beforeAuthority ||
                org.michimusic.core.intelligence.MichiPlaybackIntentFence.snapshot() != beforeIntent)
                return emptyList()
            return resolvedClips
        }
        val resolved = mutableListOf<MediaItem>()
        val explicit = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<MediaItem, Boolean>())
        for (item in mediaItems) {
            val previousSize = resolved.size
            val mediaId = item.mediaId
            val songId = extractSongId(mediaId)
            if (songId == null && !ui9CollectionMediaId(mediaId)) return emptyList()
            if (songId != null && Wave2CueProgram.isCueMediaId(songId)) return emptyList()
            when {
                songId != null -> { explicit.add(item); resolved.add(item) }
                mediaId == ALBUMS -> {
                    cachedAlbums.forEach { album ->
                        album.tracks.forEach { track ->
                            resolved.add(track.toPlayableSong(buildAlbumId(album.album.coverId)))
                        }
                    }
                }
                mediaId == ARTISTS -> {
                    cachedArtists.forEach { (_, albums) ->
                        albums.forEach { album ->
                            album.tracks.forEach { track ->
                                resolved.add(track.toPlayableSong())
                            }
                        }
                    }
                }
                mediaId == SONGS -> {
                    cachedTracks.forEach { track ->
                        resolved.add(track.toPlayableSong())
                    }
                }
                mediaId == PLAYLISTS -> {
                    cachedPlaylists.forEach { (_, tracks) ->
                        tracks.forEach { track ->
                            resolved.add(track.toPlayableSong())
                        }
                    }
                }
                mediaId == SMART_LAST_ADDED -> {
                    cachedTracks.sortedByDescending { it.dateAdded }.take(50).forEach { track ->
                        resolved.add(track.toPlayableSong())
                    }
                }
                mediaId == SMART_TOP_TRACKS -> {
                    cachedTracks.take(50).forEach { track ->
                        resolved.add(track.toPlayableSong())
                    }
                }
                extractAlbumCoverId(mediaId) != null -> {
                    val albumCoverId = extractAlbumCoverId(mediaId)
                    val album = cachedAlbums.singleOrNull { it.album.coverId == albumCoverId } ?: return emptyList()
                    album.tracks.forEach { track ->
                        resolved.add(track.toPlayableSong(mediaId))
                    }
                }
                extractArtistId(mediaId) != null -> {
                    val artistId = extractArtistId(mediaId)!!
                    val artistAlbumCoverId = extractArtistAlbumCoverId(mediaId)
                    if (artistAlbumCoverId != null) {
                        val album = cachedArtists.singleOrNull { it.first.id == artistId }?.second
                            ?.singleOrNull { it.album.coverId == artistAlbumCoverId } ?: return emptyList()
                        album.tracks.forEach { track ->
                            resolved.add(track.toPlayableSong(mediaId))
                        }
                    } else {
                        val albums = cachedArtists.singleOrNull { it.first.id == artistId }?.second ?: return emptyList()
                        albums.forEach { album ->
                            album.tracks.forEach { track ->
                                resolved.add(track.toPlayableSong(buildArtistAlbumId(artistId, album.album.coverId)))
                            }
                        }
                    }
                }
                extractPlaylistId(mediaId) != null -> {
                    val playlistId = extractPlaylistId(mediaId)
                    val playlist = cachedPlaylists.singleOrNull { it.first.id == playlistId } ?: return emptyList()
                    playlist.second.forEach { track ->
                        resolved.add(track.toPlayableSong(mediaId))
                    }
                }
            }
            if (resolved.size == previousSize) return emptyList()
        }
        if (resolved.isEmpty()) return emptyList()
        val ids = resolved.map { extractSongId(it.mediaId) ?: return emptyList() }
        val evidence = catalogEvidence(ids) ?: return emptyList()
        val used = HashSet<String>(resolved.size)
        if (savedCatalog != null && resolved.size != savedCatalog.count) return emptyList()
        val verified = resolved.mapIndexed { index, item ->
            val track = resolveSongTrack(item, evidence, requireContextMembership = item in explicit)
                ?: return emptyList()
            // A supplied revision is corroboration, never authority to bypass catalog lookup.
            if (item.mediaMetadata.extras?.containsKey(PlaybackMediaMetadata.EXTRA_CATALOG_REVISION) == true &&
                !ui9CatalogRevisionMatches(track, item)) return emptyList()
            if (savedCatalog != null && !savedCatalog.matches(index, track.size, track.contentHash,
                    track.playbackCatalogRevision)) return emptyList()
            val token = ui9ResolvedOccurrence(item) ?: return emptyList()
            if (!used.add(token)) return emptyList()
            track.toPlayableSong(queueEntryId = token).buildUpon().setMediaId(item.mediaId)
                .setRequestMetadata(ui9RequestMetadata(track.filepath, token)).build()
        }
        return if (catalogStillCurrent(evidence)) verified else emptyList()
    }

    /** Second, batched identity read immediately before a service-side commit.
     * No new provider scan. Preserve occurrence, mediaId and latest catalog metadata.
     * A fresh local reference is checked again synchronously on Main; Room/provider
     * changes after this read still require a stronger cross-resource contract.
     */
    internal suspend fun revalidateForCommit(items: List<MediaItem>, selectedIndex: Int? = null): UI9QueueCommitReceipt? {
        val identities = ui9CommitIdentities(items) ?: return null
        if (selectedIndex != null && selectedIndex !in items.indices) return null
        val evidence = catalogEvidence(identities.map { it.identity.trackId }) ?: return null
        val rebuilt = items.mapIndexed { index, item ->
            val track = resolveSongTrack(item, evidence, requireContextMembership = false) ?: return null
            if (ui9TrackIdentity(track) != identities[index].identity) return null
            if (index == selectedIndex && selectedFileReadable?.invoke(track) == false) return null
            track.toPlayableSong(queueEntryId = identities[index].occurrence).buildUpon()
                .setMediaId(item.mediaId)
                .setRequestMetadata(ui9RequestMetadata(track.filepath, identities[index].occurrence)).build()
        }
        if (ui9CommitIdentities(rebuilt) != identities || !catalogStillCurrent(evidence)) return null
        val hasLocal = identities.any { it.identity.origin == TrackSource.LOCAL.name }
        val local = evidence.local
        val fence = localReferenceCurrent
        if (hasLocal && fence != null && local == null) return null
        return UI9QueueCommitReceipt(rebuilt) {
            !hasLocal || fence == null || (local != null && fence(local))
        }
    }

    private fun LocalMediaRepository.LocalAlbum.toBrowsableAlbum(): MediaItem =
        MediaItem.Builder()
            .setMediaId(buildAlbumId(album.coverId))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(album.title)
                    .setArtist(album.artist)
                    .setArtworkUri(coverUri(album.coverId))
                    .setMediaType(MediaMetadata.MEDIA_TYPE_ALBUM)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun Pair<Playlist, List<Track>>.toBrowsablePlaylist(): MediaItem =
        MediaItem.Builder()
            .setMediaId(buildPlaylistId(first.id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(first.name)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun Artist.toBrowsableArtist(): MediaItem =
        MediaItem.Builder()
            .setMediaId(buildArtistId(id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(name)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun Track.toPlayableSong(contextMediaId: String? = null,
                                     queueEntryId: String? = null): MediaItem {
        val uri = playbackUri(filepath)
        val mediaId = contextMediaId?.let { "$it$SEP$SONG_PREFIX$SEP${this.id}" } ?: "${SONG_PREFIX}$SEP${this.id}"
        return MediaItem.Builder()
            .setMediaId(mediaId)
            .setUri(uri)
            .setMediaMetadata(PlaybackMediaMetadata.build(this, queueEntryId = queueEntryId))
            .build()
    }
}

private fun org.michimusic.data.cache.CachedTrack.toTrack(): Track = Track(
    id = id,
    title = title,
    artist = artist,
    album = album,
    albumArtist = albumArtist,
    duration = duration,
    size = size,
    format = format,
    bitrate = bitrate,
    sampleRate = sampleRate,
    channels = channels,
    coverId = coverId,
    trackNumber = trackNumber,
    year = year,
    filepath = filepath,
    source = when {
        org.michimusic.data.cache.isLocalLibrarySource(sourceId) -> TrackSource.LOCAL
        downloaded -> TrackSource.SYNCED
        sourceId.isNotEmpty() -> TrackSource.STREAMING
        else -> TrackSource.LOCAL
    },
    sourceId = sourceId,
)
