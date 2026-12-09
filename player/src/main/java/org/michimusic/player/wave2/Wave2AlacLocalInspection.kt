package org.michimusic.player.wave2

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ContentDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.FileDataSource
import androidx.media3.extractor.DefaultExtractorInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.CancellationException

/** Optional classification of ambiguous M4A, only after the library owner and
 * URI were independently resolved. No player, codec, USB claim, or network.
 * Unsupported/unknown input stays ordinary; a proven tag must recheck the
 * digest at actual extraction. Never persist proof or share across batches. */
@OptIn(UnstableApi::class)
internal object Wave2AlacLocalInspection {
    suspend fun digest(context: Context, uri: Uri): String? = inspect(context,uri)?.metadataDigest

    suspend fun inspect(context: Context, uri: Uri): Wave2AlacMp4Proof? =
        inspectLocal(context,uri,Wave2AlacMp4Preflight::inspect)

    internal suspend fun <T> inspectLocal(context: Context, uri: Uri,
        scan: ((Long, (androidx.media3.extractor.ExtractorInput) -> Unit) -> Unit, () -> Unit) -> T): T? = withContext(Dispatchers.IO) {
        if (uri.scheme !in setOf("file", "content")) return@withContext null
        val jobContext = currentCoroutineContext()
        try {
            val proof = scan({ position, consume ->
                jobContext.ensureActive()
                val source: DataSource = if (uri.scheme == "content") ContentDataSource(context.applicationContext)
                    else FileDataSource()
                try {
                    val remaining = source.open(DataSpec.Builder().setUri(uri).setPosition(position).build())
                    require(remaining >= 0 && position <= Long.MAX_VALUE - remaining)
                    require(source.uri?.toString() == uri.toString())
                    consume(DefaultExtractorInput(source, position, position + remaining))
                } finally { source.close() }
            }, { jobContext.ensureActive() })
            jobContext.ensureActive()
            proof
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: IOException) { jobContext.ensureActive(); null }
        catch (_: RuntimeException) { jobContext.ensureActive(); null }
    }
}
