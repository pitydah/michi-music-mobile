package org.michimusic.mobile.artist

import android.content.Context
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException

/** Independent, bounded, private observational baseline; never a download queue. */
internal class ArtistCatalogueObservationStorage(file: File) {
    constructor(context: Context) : this(File(context.applicationContext.noBackupFilesDir, "artist_catalogue_observation_v1"))
    companion object { private val lock = Any() }
    private val atomic = AtomicFile(file)
    sealed interface Read {
        data object Missing : Read
        data object Unreadable : Read
        data class Found(val record: ArtistCatalogueObservation) : Read
    }
    fun read(): Read = synchronized(lock) { readLocked() }
    private fun readLocked(): Read {
        return try {
            atomic.openRead().use { input ->
                val bytes = ByteArrayOutputStream(); val buffer = ByteArray(4096)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    if (n == 0 || bytes.size() + n > ArtistCatalogueObservationPolicy.MAX_BYTES) return Read.Unreadable
                    bytes.write(buffer, 0, n)
                }
                ArtistCatalogueObservationPolicy.decode(bytes.toString("UTF-8"))?.let { Read.Found(it) } ?: Read.Unreadable
            }
        } catch (_: FileNotFoundException) {
            if (atomic.baseFile.exists()) Read.Unreadable else Read.Missing
        } catch (_: Exception) { Read.Unreadable }
    }

    /** Compare-and-replace against the observation that the host actually read. No wall-clock
     * ordering. An unreadable baseline is never silently replaced. */
    fun save(expected: Read, record: ArtistCatalogueObservation): Boolean = synchronized(lock) {
        if (expected == Read.Unreadable || readLocked() != expected) return@synchronized false
        val encoded = ArtistCatalogueObservationPolicy.encode(record).toByteArray(Charsets.UTF_8)
        val stream = try { atomic.startWrite() } catch (_: Exception) { return@synchronized false }
        try { stream.write(encoded); atomic.finishWrite(stream) }
        catch (_: Exception) { atomic.failWrite(stream); return@synchronized false }
        readLocked() == Read.Found(record)
    }
    fun clear(expected: Read): Boolean = synchronized(lock) {
        if (readLocked() != expected) return@synchronized false
        atomic.delete()
        readLocked() == Read.Missing
    }
}
