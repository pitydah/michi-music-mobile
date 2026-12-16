package org.michimusic.mobile.artist.artwork

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom

/** Real Android decoder and filesystem: the old successful memo must not bless changed bytes. */
@RunWith(AndroidJUnit4::class)
class ArtistArtworkIntegrityInstrumentedTest {
    @Test fun cachedDecodeNeverAuthorizesSameLengthReplacement() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bitmap = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888)
        val bytes = try {
            bitmap.eraseColor(SecureRandom().nextInt() or 0xff000000.toInt())
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); out.toByteArray()
            }
        } finally { bitmap.recycle() }
        val hash = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        val directory = File(context.filesDir, ArtworkDownloader.DIRECTORY).apply { mkdirs() }
        val file = File(directory, "$hash.png")
        check(file.createNewFile()) { "No se sobreescribe una imagen existente" }
        try {
            file.writeBytes(bytes)
            val modified = file.lastModified()
            val selection = ArtistArtworkSelection(ArtworkSlot.ARTIST_THUMB, "sha256:$hash",
                "05072650-4b05-4e8b-83d0-dba2576e306a", file.absolutePath, ArtworkFocus(), false, 1)
            assertEquals(ArtworkLoadStatus.READY, verifyCachedArtwork(context, selection).status)
            assertEquals(ArtworkLoadStatus.READY, verifyCachedArtwork(context, selection).status)
            file.writeBytes(ByteArray(bytes.size))
            assertTrue(file.setLastModified(modified)); assertEquals(modified, file.lastModified())
            assertEquals(bytes.size.toLong(), file.length())
            assertEquals(ArtworkLoadStatus.CACHE_ERROR, verifyCachedArtwork(context, selection).status)
        } finally { file.delete() }
    }
}
