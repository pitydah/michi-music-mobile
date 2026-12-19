package org.michimusic.link

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class LinkCoverCacheTest {
    @Test fun coverIdCannotEscapeCacheDirectory() {
        val dir = Files.createTempDirectory("cover-cache").toFile()
        try {
            val context = mockk<Context>()
            every { context.cacheDir } returns dir
            val cache = LinkCoverCache(context)
            val valid = cache.getFile("cover-1")
            assertTrue(valid.canonicalPath.startsWith(dir.resolve("covers").canonicalPath))
            assertEquals("cover-1.jpg", valid.name)
            assertNull(cache.get("../escape"))
            assertNull(cache.get("nested/child"))
            assertNull(cache.get(""))
            listOf("../escape", "a/b", "..", "cover name", "x".repeat(121)).forEach { bad ->
                val failed = runCatching { cache.getFile(bad) }.isFailure
                assertTrue("Expected rejection for $bad", failed)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
