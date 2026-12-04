package androidx.media3.common
import android.net.Uri
class MediaItem private constructor(
    val mediaId: String,
    val localConfiguration: LocalConfiguration,
    val clippingConfiguration: ClippingConfiguration,
    val mediaMetadata: org.michimusic.player.PlaybackMediaMetadata.TestMetadata,
) {
    data class LocalConfiguration(val uri: Uri, val tag: Any? = null, val drmConfiguration: Any? = null, val adsConfiguration: Any? = null, val subtitleConfigurations: List<Any> = emptyList(), val streamKeys: List<Any> = emptyList())
    class ClippingConfiguration(val startPositionMs: Long, val endPositionMs: Long) {
        class Builder {
            private var start = 0L
            private var end = Long.MAX_VALUE
            fun setStartPositionMs(value: Long) = apply { start = value }
            fun setEndPositionMs(value: Long) = apply { end = value }
            fun build() = ClippingConfiguration(start, end)
        }
    }
    class Builder {
        private var mediaId = ""
        private var uri: Uri? = null
        private var tag: Any? = null
        private var clip = ClippingConfiguration(0L, Long.MAX_VALUE)
        private var metadata: org.michimusic.player.PlaybackMediaMetadata.TestMetadata? = null
        fun setMediaId(value: String) = apply { mediaId = value }
        fun setUri(value: Uri) = apply { uri = value }
        fun setTag(value: Any?) = apply { tag = value }
        fun setClippingConfiguration(value: ClippingConfiguration) = apply { clip = value }
        fun setMediaMetadata(value: org.michimusic.player.PlaybackMediaMetadata.TestMetadata) = apply { metadata = value }
        fun build() = MediaItem(mediaId, LocalConfiguration(requireNotNull(uri),tag),clip,requireNotNull(metadata))
    }
}
object C { const val TIME_END_OF_SOURCE = Long.MIN_VALUE }
