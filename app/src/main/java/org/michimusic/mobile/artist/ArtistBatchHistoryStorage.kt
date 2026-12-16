package org.michimusic.mobile.artist

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

internal sealed interface ArtistBatchHistoryRead {
    data object Missing : ArtistBatchHistoryRead
    data object Unreadable : ArtistBatchHistoryRead
    data class Found(val history: ArtistBatchHistory) : ArtistBatchHistoryRead
}

/** App-private, no-backup, bounded receipt store. All calls are made on IO by the
 * foreground host. AtomicFile protects replacement and readback verifies the bytes.
 * This is historical output, never a persistent execution queue or grant. */
internal class ArtistBatchHistoryStorage(file: File) {
    constructor(context: Context) : this(File(context.applicationContext.noBackupFilesDir, "artist_batch_history_v1"))
    // Download observations use a separate file and independent corruption/deletion handling.
    companion object {
        private val lock = Any()
        fun downloads(context: Context) = ArtistBatchHistoryStorage(
            File(context.applicationContext.noBackupFilesDir, "artist_batch_download_history_v1"))
    }
    private val atomic = AtomicFile(file)
    fun read(key: String): ArtistBatchHistoryRead = synchronized(lock) {
        val all = readAll() ?: return@synchronized ArtistBatchHistoryRead.Unreadable
        all.singleOrNull { it.key == key }?.let { ArtistBatchHistoryRead.Found(it) } ?: ArtistBatchHistoryRead.Missing
    }
    fun save(record: ArtistBatchHistory): Boolean = synchronized(lock) {
        val previous = readAll() ?: return@synchronized false
        replace(ArtistBatchHistoryPolicy.put(previous, record))
    }
    fun clear(key: String): Boolean = synchronized(lock) {
        val previous = readAll() ?: return@synchronized false
        replace(previous.filter { it.key != key })
    }
    fun resetUnreadable(): Boolean = synchronized(lock) {
        // Cannot remove other valid records by treating a failed key lookup as corruption.
        if (readAll() != null) return@synchronized false
        atomic.delete()
        readAll() == emptyList<ArtistBatchHistory>()
    }
    private fun replace(records: List<ArtistBatchHistory>): Boolean {
        val encoded = ArtistBatchHistoryPolicy.encode(records).toByteArray(Charsets.UTF_8)
        val stream = try { atomic.startWrite() } catch (_: Exception) { return false }
        try {
            stream.write(encoded)
            atomic.finishWrite(stream)
        } catch (_: Exception) {
            atomic.failWrite(stream)
            return false
        }
        return readAll() == records
    }
    private fun readAll(): List<ArtistBatchHistory>? {
        return try {
            atomic.openRead().use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0 || bytes.size() + n > ArtistBatchHistoryPolicy.MAX_BYTES) return null
                bytes.write(buffer, 0, n)
            }
            ArtistBatchHistoryPolicy.decode(bytes.toString("UTF-8"))
            }
        } catch (_: FileNotFoundException) {
            if (atomic.baseFile.exists()) null else emptyList()
        } catch (_: Exception) { null }
    }
}
