package androidx.media3.exoplayer.source
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.ExtractorsFactory
interface MediaSource {
    fun getMediaItem(): MediaItem
    fun canUpdateMediaItem(mediaItem: MediaItem): Boolean = true
    fun updateMediaItem(mediaItem: MediaItem)
    interface Factory {
        fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): Factory
        fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): Factory
        fun getSupportedTypes(): IntArray
        fun createMediaSource(mediaItem: MediaItem): MediaSource
    }
}
open class PlainSource(private var item: MediaItem): MediaSource {
    override fun getMediaItem() = item
    override fun updateMediaItem(mediaItem: MediaItem) { item = mediaItem }
}
class DefaultMediaSourceFactory(val context: Context, val extractors: ExtractorsFactory): MediaSource.Factory {
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
    override fun getSupportedTypes() = intArrayOf(4)
    override fun createMediaSource(mediaItem: MediaItem) = PlainSource(mediaItem)
}
class ProgressiveMediaSource(item: MediaItem, val data: DataSource.Factory, val extractors: ExtractorsFactory): PlainSource(item) {
    class Factory(private val data: DataSource.Factory, private val extractors: ExtractorsFactory) : MediaSource.Factory {
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
        override fun getSupportedTypes() = intArrayOf(4)
        override fun createMediaSource(mediaItem: MediaItem) = ProgressiveMediaSource(mediaItem,data,extractors)
    }
}
abstract class WrappingMediaSource(val child: MediaSource) : MediaSource {
    override fun getMediaItem() = child.getMediaItem()
    override fun canUpdateMediaItem(mediaItem: MediaItem) = child.canUpdateMediaItem(mediaItem)
    override fun updateMediaItem(mediaItem: MediaItem) = child.updateMediaItem(mediaItem)
}
class ClippingMediaSource(child: MediaSource, val startUs: Long, val endUs: Long): WrappingMediaSource(child) {
    class Builder(private val child: MediaSource) {
        private var start = 0L; private var end = Long.MIN_VALUE
        fun setStartPositionUs(value: Long) = apply { start = value }
        fun setEndPositionUs(value: Long) = apply { end = value }
        fun build() = ClippingMediaSource(child,start,end)
    }
}
