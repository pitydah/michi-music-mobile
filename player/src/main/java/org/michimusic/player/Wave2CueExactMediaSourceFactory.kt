package org.michimusic.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.FileDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.ExtractorsFactory
import androidx.media3.extractor.flac.FlacExtractor
import androidx.media3.extractor.mp4.Mp4Extractor
import org.michimusic.player.wave2.MichiWavExactExtractor
import org.michimusic.player.wave2.MichiAiffCleanRoomExtractor
import org.michimusic.player.wave2.Wave2AiffExtractorsFactory
import org.michimusic.player.wave2.Wave2NativeLossless
import org.michimusic.player.wave2.Wave2NativeLosslessExtractor

/** Source-level single trim owner for native FLAC, inspected ALAC and raw AIFF/WAV CUE. Media3 clips the
 * timeline in microseconds; the extractor clips the actual decoded frames.
 * Ordinary media and untagged CUE continue through the previous factory.
 * A tagged source MUST use the exact path or fail, never silently fall back. */
@OptIn(UnstableApi::class)
internal class Wave2CueExactMediaSourceFactory(
    context: Context,
    private val onHttpResponseContentType: ((uri: String, contentType: String) -> Unit)? = null,
) : MediaSource.Factory {
    private val app = context.applicationContext
    private val observingDataSourceFactory = DataSource.Factory {
        val delegate = DefaultDataSource.Factory(app).createDataSource()
        val cb = onHttpResponseContentType
        if (cb == null) delegate else HttpContentTypeObservingDataSource(delegate, cb)
    }
    private val stock = DefaultMediaSourceFactory(observingDataSourceFactory, Wave2AiffExtractorsFactory())
    private var drm: DrmSessionManagerProvider? = null
    private var errors: LoadErrorHandlingPolicy? = null
    override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider): MediaSource.Factory = apply {
        drm = provider; stock.setDrmSessionManagerProvider(provider)
    }
    override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy): MediaSource.Factory = apply {
        errors = policy; stock.setLoadErrorHandlingPolicy(policy)
    }
    override fun getSupportedTypes(): IntArray = stock.getSupportedTypes()
    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val local = mediaItem.localConfiguration
        if (local?.tag !is Wave2CueSessionFactory.ExactPcmTag) return stock.createMediaSource(mediaItem)
        val tag = requireNotNull(Wave2CueSessionFactory.exactPcmTag(mediaItem))
        check(enabled()) { "Exact PCM CUE is not enabled" }
        require(local.drmConfiguration == null && local.adsConfiguration == null &&
            local.subtitleConfigurations.isEmpty() && local.streamKeys.isEmpty())
        val data = when (local.uri.scheme) {
            "content" -> DataSource.Factory { ContentDataSource(app) }
            "file" -> DataSource.Factory { FileDataSource() }
            else -> error("Exact PCM CUE requires an owned local URI")
        }
        val extractors = ExtractorsFactory {
            arrayOf<Extractor>(when (tag) {
                is Wave2CueSessionFactory.ExactFlacTag -> Wave2NativeLosslessExtractor(FlacExtractor(),
                    exactCue = tag.window, confirmExactCue = tag::confirmNativeWindow)
                is Wave2CueSessionFactory.ExactAlacTag -> Wave2NativeLosslessExtractor(Mp4Extractor(),
                    exactCue = tag.window, confirmExactCue = tag::confirmNativeWindow, confirmAlacMetadata = tag::confirmMetadata)
                is Wave2CueSessionFactory.ExactWavTag -> tag.bindExtractor().let { binding ->
                    MichiWavExactExtractor(tag.window, { info,bounds -> binding.confirm(org.michimusic.player.wave2.Wave2RawCueGeometry.Wav(info,bounds)) },
                        binding.marker,binding.fail)
                }
                is Wave2CueSessionFactory.ExactAiffTag -> tag.bindExtractor().let { binding ->
                    MichiAiffCleanRoomExtractor(tag.window,null,binding.marker,binding.confirm,binding.fail)
                }
            })
        }
        val progressive = ProgressiveMediaSource.Factory(data, extractors)
        drm?.let { progressive.setDrmSessionManagerProvider(it) }
        errors?.let { progressive.setLoadErrorHandlingPolicy(it) }
        val child = ClippingMediaSource.Builder(progressive.createMediaSource(mediaItem))
            .setStartPositionUs(tag.window.startUs)
            .setEndPositionUs(tag.window.endUs ?: C.TIME_END_OF_SOURCE)
            .build()
        // Never update the immutable CUE window in an already loading source.
        // Metadata-only updates with the same exact tag remain possible.
        return object : WrappingMediaSource(child) {
            override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
                tag.matches(mediaItem) && super.canUpdateMediaItem(mediaItem)
            override fun updateMediaItem(mediaItem: MediaItem) {
                require(canUpdateMediaItem(mediaItem))
                super.updateMediaItem(mediaItem)
            }
        }
    }
    companion object {
        fun enabled(): Boolean = Wave2ExclusiveLabAccess.ordinaryUsbEnabled() &&
            BuildConfig.WAVE2_NATIVE_LOSSLESS && Wave2NativeLossless.available
        // A native candidate still needs the controller's observed signature,
        // consent, stopped handoff, renderer epoch and actual source proof.
        // All exact tags must enter the causal admission path, never generic raw PCM.
        fun isExact(item: MediaItem?): Boolean = enabled() && Wave2CueSessionFactory.exactPcmTag(item) != null
    }
}

/** R46-AUD04: Lightweight read-only DataSource wrapper capturing HTTP Content-Type per URI. */
@OptIn(UnstableApi::class)
internal class HttpContentTypeObservingDataSource(
    private val delegate: DataSource,
    private val onHttpResponseContentType: (uri: String, contentType: String) -> Unit,
) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) =
        delegate.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val length = delegate.open(dataSpec)
        val scheme = dataSpec.uri.scheme?.lowercase(java.util.Locale.ROOT)
        if (scheme == "http" || scheme == "https") {
            val contentType = delegate.responseHeaders.entries
                .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                ?.value?.firstOrNull { !it.isNullOrBlank() }
            if (!contentType.isNullOrBlank()) {
                onHttpResponseContentType(dataSpec.uri.toString(), contentType)
            }
        }
        return length
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        delegate.read(buffer, offset, length)

    override fun getUri() = delegate.uri

    override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders

    override fun close() = delegate.close()
}
