package org.michimusic.link

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class LinkCoverCache(private val context: Context) {

    private val cacheDir: File
        get() = File(context.cacheDir, "covers").also { it.mkdirs() }

    fun getFile(coverId: String): File {
        require(COVER_ID.matches(coverId)) { "Identificador de portada inválido" }
        val root = cacheDir.canonicalFile
        val destination = File(root, "$coverId.jpg").canonicalFile
        require(destination.parentFile == root) { "Ruta de portada fuera de caché" }
        return destination
    }

    fun get(coverId: String): File? = runCatching { getFile(coverId) }.getOrNull()?.takeIf { it.exists() }

    suspend fun download(client: LinkClient, coverId: String): Result<File> {
        val destination = runCatching { getFile(coverId) }
            .getOrElse { return Result.failure(it) }
        val temp = File.createTempFile("cover-", ".tmp", cacheDir)
        val result = try {
            client.fetchCover(coverId = coverId, outputStream = FileOutputStream(temp))
        } catch (error: Exception) {
            temp.delete()
            return Result.failure(error)
        }
        if (result.isFailure) {
            temp.delete()
            return Result.failure(requireNotNull(result.exceptionOrNull()))
        }
        return try {
            try {
                Files.move(temp.toPath(), destination.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            Result.success(destination)
        } catch (error: Exception) {
            temp.delete()
            Result.failure(error)
        }
    }

    fun clear() {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    private companion object {
        val COVER_ID = Regex("[A-Za-z0-9_-]{1,120}")
    }
}
