package org.michimusic.player
import org.michimusic.core.models.Track
object LibraryProvider { fun buildSongId(value: String) = "song/$value" }
object PlaybackMediaMetadata {
    data class CueReceipt(val physicalTrackId: String, val cueFile: String, val cueTrackNumber: Int)
    const val EXTRA_QUEUE_ENTRY_ID = "michi_queue_entry_id"
    data class TestMetadata(val track: Track, val queueEntryId: String?, val cueReceipt: CueReceipt?) {
        val extras = Extras(queueEntryId)
    }
    class Extras(private val id: String?) {
        fun getString(key: String): String? = if (key == EXTRA_QUEUE_ENTRY_ID) id else null
    }
    fun build(track: Track, artworkBytes: ByteArray? = null, queueEntryId: String? = null, cueReceipt: CueReceipt? = null): TestMetadata {
        return TestMetadata(track, queueEntryId, cueReceipt)
    }
}
