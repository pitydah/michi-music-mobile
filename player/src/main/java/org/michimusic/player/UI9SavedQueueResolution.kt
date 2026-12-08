package org.michimusic.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import org.michimusic.core.models.TrackSource

/** Only identity from a resolved MediaItem; a bare ID is not proof of file ownership. */
internal fun savedTrackIdentity(item: MediaItem): PlaybackStateStore.SavedTrackIdentity? {
    val trackId = LibraryProvider.extractSongId(item.mediaId) ?: return null
    val extras = item.mediaMetadata.extras ?: return null
    if (extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID) != trackId) return null
    val sourceId = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ?: return null
    val origin = extras.getString(PlaybackMediaMetadata.EXTRA_ORIGIN) ?: return null
    if (TrackSource.values().none { it.name == origin }) return null
    val uri = item.localConfiguration?.uri?.toString()?.takeIf { it.isNotBlank() } ?: return null
    return PlaybackStateStore.SavedTrackIdentity(trackId, sourceId, origin, uri)
}

/** Both startup and Media3 resumption use the same all-or-nothing identity contract. */
internal suspend fun LibraryProvider.resolveSavedQueue(saved: PlaybackStateStore.SavedState): List<MediaItem>? {
    if (saved.startIndex !in saved.mediaIds.indices || saved.positionMs < 0L ||
        saved.repeatMode !in Player.REPEAT_MODE_OFF..Player.REPEAT_MODE_ALL ||
        saved.identities.size != saved.mediaIds.size) return null
    val catalog = UI9SavedCatalogEvidence.restore(saved.catalogRevisionKey, saved.catalogRevisions, saved.mediaIds.size,
        saved.indexRevisions)
        ?: return null
    val requests = saved.mediaIds.mapIndexed { index, mediaId ->
        val identity = saved.identities[index]
        if (LibraryProvider.extractSongId(mediaId) != identity.trackId || identity.trackId.isBlank() ||
            identity.uri.isBlank() || TrackSource.values().none { it.name == identity.origin }) return null
        MediaItem.Builder().setMediaId(mediaId)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(Uri.parse(identity.uri)).build())
            .setMediaMetadata(MediaMetadata.Builder().setExtras(Bundle().apply {
                putString(PlaybackMediaMetadata.EXTRA_TRACK_ID, identity.trackId)
                putString(PlaybackMediaMetadata.EXTRA_SOURCE_ID, identity.sourceId)
                putString(PlaybackMediaMetadata.EXTRA_ORIGIN, identity.origin)
            }).build()).build()
    }
    ensureLoaded()
    val resolved = resolveForPlayback(requests, catalog)
    if (resolved.size != requests.size) return null
    if (resolved.indices.any { index -> resolved[index].mediaId != saved.mediaIds[index] ||
            savedTrackIdentity(resolved[index]) != saved.identities[index] }) return null
    return resolved
}
