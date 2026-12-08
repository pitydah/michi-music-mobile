package org.michimusic.player

import android.content.Context
import android.net.Uri
import org.michimusic.core.models.Track
import org.michimusic.core.models.TrackSource
import java.io.File

/** Run only on an existing IO path and only for the selected file. The resolved
 * catalog URI (never a client URI) is used with current Android permissions.
 * This is availability/length evidence, not a checksum or an atomic decoder open. */
internal fun ui9SelectedFileReadable(context: Context, track: Track): Boolean {
    if (track.filepath.isBlank() || track.size < 0L) return false
    val uri = Uri.parse(ui9CanonicalUri(track.filepath))
    return try {
        when (uri.scheme) {
            "content" -> {
                if (uri.authority.isNullOrBlank()) false
                else context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { descriptor ->
                    ui9ReadableFileEvidence(track.size, true, descriptor.length.takeIf { it >= 0L })
                } ?: false
            }
            "file" -> {
                val path = uri.path ?: return false
                if (!uri.authority.isNullOrEmpty()) return false
                val file = File(path)
                if (!file.isFile) return false
                file.inputStream().use { input -> ui9ReadableFileEvidence(track.size, true, input.channel.size()) }
            }
            // Do not open a network stream during selection; the host/decoder owns it.
            "http", "https" -> track.source != TrackSource.LOCAL && !uri.host.isNullOrBlank()
            else -> false
        }
    } catch (cancelled: kotlinx.coroutines.CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}
