package org.michimusic.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import org.michimusic.core.models.Track

/** One service-owned registry. Main writes immutable snapshots; playback thread reads once.
 * A period UID alone is not a source identity; a queue row alone is not a period. */
@OptIn(UnstableApi::class)
class Wave2PeriodGainRegistry {
    data class Key(val uid: Any, val entry: String, val track: String, val source: String, val uri: String)
    data class Entry(val key: Key, val owner: Long, val song: Track?, val expires: Long, val published: Long)
    private data class State(val current: Entry? = null, val previous: Entry? = null, val next: Entry? = null)
    @Volatile private var state = State()
    fun clearNext() { state = state.copy(next = null) }
    fun invalidateLookahead() { state = state.copy(next = null, previous = null) }
    fun clear() { state = State() }
    fun publishNext(key: Key, owner: Long, song: Track?, now: Long) {
        if (now < 0 || song == null || song.id != key.track || song.sourceId != key.source) return
        state = state.copy(next = Entry(key, owner, song, deadline(now), now))
    }
    fun publishCurrent(key: Key?, owner: Long, song: Track?, now: Long) {
        if (key == null || now < 0) { clear(); return }
        val old = state
        val validSong = song?.takeIf { it.id == key.track && it.sourceId == key.source }
        val current = old.current
        val next = old.next
        val previous = if (current != null && current.key != key && current.owner == owner)
            current.copy(expires = deadline(now), published = now) else old.previous?.takeIf { it.owner == owner && it.key != key }
        // Preserve the prepared track values during promotion; the expiry changes.
        val record = when {
            current != null && current.key == key && current.owner == owner && current.song == validSong -> current
            next != null && next.key == key && next.owner == owner && next.song == validSong && fresh(next, now) -> next.copy(expires = Long.MAX_VALUE)
            else -> Entry(key, owner, validSong, Long.MAX_VALUE, now)
        }
        state = State(record, previous, next?.takeIf { it.key != key && it.owner == owner })
    }
    fun resolve(key: Key, owner: Long, now: Long): Entry? {
        val s = state
        fun matches(e: Entry?) = e != null && e.key == key && e.owner == owner && fresh(e, now)
        return when { matches(s.current) -> s.current; matches(s.previous) -> s.previous; matches(s.next) -> s.next; else -> null }
    }
    fun current(key: Key, owner: Long, now: Long): Boolean = state.current?.let {
        it.key == key && it.owner == owner && fresh(it, now)
    } == true
    private fun fresh(e: Entry, now: Long) = now >= e.published && now <= e.expires
    private fun deadline(now: Long) = if (now > Long.MAX_VALUE - 30_000L) Long.MAX_VALUE else now + 30_000L
    companion object {
        /** Same mapping on Main and renderer timelines; no window-index guess. */
        @JvmStatic fun keyOf(timeline: Timeline, uid: Any): Key? {
            val i = timeline.getIndexOfPeriod(uid)
            if (i < 0) return null
            val period = timeline.getPeriod(i, Timeline.Period())
            val window = timeline.getWindow(period.windowIndex, Timeline.Window())
            if (window.firstPeriodIndex != i || window.lastPeriodIndex != i) return null
            val item = window.mediaItem
            if (item.clippingConfiguration != MediaItem.ClippingConfiguration.UNSET) return null
            val extras = item.mediaMetadata.extras ?: return null
            if (extras.containsKey(PlaybackMediaMetadata.EXTRA_CUE_PHYSICAL_TRACK_ID)) return null
            val uri = item.localConfiguration?.uri?.toString() ?: return null
            val track = extras.getString(PlaybackMediaMetadata.EXTRA_TRACK_ID)?.takeIf { it.isNotBlank() } ?: return null
            val source = extras.getString(PlaybackMediaMetadata.EXTRA_SOURCE_ID) ?: return null
            val entry = extras.getString(PlaybackMediaMetadata.EXTRA_QUEUE_ENTRY_ID)?.takeIf { it.isNotBlank() } ?: return null
            return Key(uid, entry, track, source, uri)
        }
    }
}
