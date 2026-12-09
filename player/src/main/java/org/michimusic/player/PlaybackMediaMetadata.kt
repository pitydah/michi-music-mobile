package org.michimusic.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaMetadata
import org.michimusic.core.models.Track

/**
 * Single authority for the metadata that reaches Android Media3, System UI,
 * notifications and the lock screen.
 *
 * Artwork is not guessed from a bare numeric ID when the track belongs to a
 * remote library: a numeric `coverId` is only a MediaStore album ID for the
 * local device library. SAF and synchronized files use their embedded picture
 * (supplied by [EmbeddedArtwork]) instead.
 */

/** Immutable occurrence token carried by the Media3 item, null for legacy rows. */
internal val MediaMetadata.queueEntryId: String?
    get() = extras?.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)

/** Verified CUE ownership receipt; never inferred from the virtual media id. */
internal val MediaMetadata.cueReceipt: PlaybackMediaMetadata.CueReceipt?
    get() {
        val extras = extras ?: return null
        val physical = extras.getString(PlaybackMediaMetadata.EXTRA_CUE_PHYSICAL_TRACK_ID) ?: return null
        return PlaybackMediaMetadata.CueReceipt(
            physicalTrackId = physical,
            cueFile = extras.getString(PlaybackMediaMetadata.EXTRA_CUE_FILE).orEmpty(),
            cueTrackNumber = extras.getInt(PlaybackMediaMetadata.EXTRA_CUE_TRACK_NUMBER),
        )
    }

internal object PlaybackMediaMetadata {
    const val EXTRA_TRACK_ID = "michi_track_id"
    const val EXTRA_SOURCE_ID = "michi_source_id"
    const val EXTRA_QUEUE_ENTRY_ID = "michi_queue_entry_id"
    const val EXTRA_ORIGIN = "michi_origin"
    const val EXTRA_COVER_MODEL = "michi_cover_model"
    const val EXTRA_CATALOG_REVISION = "michi_catalog_revision"
    const val EXTRA_INDEX_REVISION = "michi_index_revision"
    /** R5: a virtual CUE row is never an independent physical library source. */
    const val EXTRA_CUE_PHYSICAL_TRACK_ID = "michi_cue_physical_track_id"
    const val EXTRA_CUE_FILE = "michi_cue_file"
    const val EXTRA_CUE_TRACK_NUMBER = "michi_cue_track_number"
    /** Published only after LibraryProvider verifies the entire physical clip. */
    const val EXTRA_CUE_SERVICE_RESOLVED = "michi_cue_service_resolved"

    data class CueReceipt(val physicalTrackId: String, val cueFile: String, val cueTrackNumber: Int)

    fun build(
        track: Track,
        artworkBytes: ByteArray? = null,
        queueEntryId: String? = null,
        cueReceipt: CueReceipt? = null,
        cueServiceResolved: Boolean = false,
    ): MediaMetadata {
        val builder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setAlbumArtist(track.albumArtist.ifBlank { track.artist })
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setExtras(
                Bundle().apply {
                    putString(EXTRA_TRACK_ID, track.id)
                    putString(EXTRA_SOURCE_ID, track.sourceId)
                    putString(EXTRA_ORIGIN, track.source.name)
                    putString(EXTRA_CATALOG_REVISION,
                        UI9CatalogRevision.process.token(track.size, track.contentHash))
                    putLong(EXTRA_INDEX_REVISION, ui9IndexRevisionValue(track.playbackCatalogRevision))
                    // Canonical MediaItem construction owns the presentation model.
                    // No prior queue candidate can reintroduce a stale cover.
                    putString(EXTRA_COVER_MODEL, artworkUriFor(track)?.toString()
                        ?: track.coverId.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }.orEmpty())
                    // Identifies this exact queue row, including duplicate tracks.
                    if (!queueEntryId.isNullOrBlank()) putString(EXTRA_QUEUE_ENTRY_ID, queueEntryId)
                    if (cueReceipt != null) {
                        putString(EXTRA_CUE_PHYSICAL_TRACK_ID, cueReceipt.physicalTrackId)
                        putString(EXTRA_CUE_FILE, cueReceipt.cueFile)
                        putInt(EXTRA_CUE_TRACK_NUMBER, cueReceipt.cueTrackNumber)
                        if (cueServiceResolved) putBoolean(EXTRA_CUE_SERVICE_RESOLVED, true)
                    }
                },
            )
            .apply {
                if (track.trackNumber > 0) setTrackNumber(track.trackNumber)
                if (track.year in 1..9999) setReleaseYear(track.year)
                if (track.duration > 0) setDurationMs(track.duration)
            }

        if (artworkBytes != null && artworkBytes.isNotEmpty()) {
            builder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        } else {
            artworkUriFor(track)?.let(builder::setArtworkUri)
        }
        return builder.build()
    }

    /**
     * A numeric cover ID is a MediaStore album ID only for the local device
     * library. SAF roots have their own `sourceId`; synced libraries keep the
     * server owner, so their numeric IDs must never become a local album-art URI.
     */
    fun artworkUriFor(track: Track): Uri? {
        val cover = track.coverId.trim()
        if (cover.isEmpty() || track.source == org.michimusic.core.models.TrackSource.STREAMING) return null
        if (cover.startsWith("content://") || cover.startsWith("file://")) {
            return Uri.parse(cover)
        }
        if (!isLocalDeviceLibrary(track)) return null

        val numeric = when {
            cover.all(Char::isDigit) -> cover
            cover.startsWith("mediastore:") ->
                cover.substringAfter("mediastore:").substringAfterLast(':')
            else -> null
        } ?: return null
        if (numeric.isEmpty() || numeric.toLongOrNull()?.let { it > 0 } != true) return null
        return Uri.parse("content://media/external/audio/albumart/$numeric")
    }

    private fun isLocalDeviceLibrary(track: Track): Boolean =
        track.sourceId.isEmpty() || track.sourceId.startsWith("mediastore:")
}
