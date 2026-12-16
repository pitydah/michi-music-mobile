package org.michimusic.mobile.ui.screens

import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Prepared Android checks; only an isolated cache directory and synthetic scope. */
@RunWith(AndroidJUnit4::class)
class MichiAtlasGeneratedCardRuntimeTest {
    @Test fun coldAndWarmCardKeepSameDimensionsAndCallerOwnership() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("atlas-card-fixture", ".dir", base.cacheDir).apply {
            check(delete()); check(mkdir())
        }
        val context = object : ContextWrapper(base) { override fun getCacheDir(): File = root }
        val session = AtlasCardCacheSession()
        var cold: Bitmap? = null
        var warm: Bitmap? = null
        try {
            val variant = AtlasCardVariant.WIDE
            val first = requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                "fixture|1", "techno", setOf("techno"), session, variant))
            cold = first
            val target = File(File(root, "michi-atlas-cards"), atlasCardFileName("fixture", "techno", variant))
            assertTrue("Verified WebP was not published", target.isFile)
            assertTrue(target.length() in 1..512L * 1024L)
            val second = requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                "fixture|1", "techno", setOf("techno"), session, variant))
            warm = second
            assertEquals(variant.width, first.width); assertEquals(variant.height, first.height)
            assertEquals(variant.width, second.width); assertEquals(variant.height, second.height)
            session.close()
            assertFalse(first.isRecycled); assertFalse(second.isRecycled)
            assertTrue(first.sameAs(second))
        } finally {
            session.close(); cold?.recycle(); warm?.recycle(); root.deleteRecursively()
        }
    }

    @Test fun closedSessionAndMissingGenreCannotPublishArt() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("atlas-closed-fixture", ".dir", base.cacheDir).apply {
            check(delete()); check(mkdir())
        }
        val context = object : ContextWrapper(base) { override fun getCacheDir(): File = root }
        val session = AtlasCardCacheSession()
        try {
            assertNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context, "fixture|1", "pop", emptySet(), session))
            session.close()
            val result = runCatching { MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                "fixture|1", "pop", setOf("pop"), session) }
            assertTrue(result.exceptionOrNull() is CancellationException)
            assertTrue(root.listFiles().orEmpty().isEmpty())
        } finally { session.close(); root.deleteRecursively() }
    }
    private suspend fun withIsolatedCache(block: suspend (ContextWrapper, File) -> Unit) {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File.createTempFile("atlas-card-k55", ".dir", base.cacheDir).apply {
            check(delete()); check(mkdir())
        }
        val context = object : ContextWrapper(base) { override fun getCacheDir(): File = root }
        try { block(context, root) } finally { root.deleteRecursively() }
    }

    @Test fun concurrentRequestsReturnDistinctCallerOwnedBitmaps() = runBlocking {
        withIsolatedCache { context, root ->
            val session = AtlasCardCacheSession()
            val owned = java.util.Collections.synchronizedList(mutableListOf<Bitmap>())
            try {
                coroutineScope {
                    val jobs = (1..3).map {
                        async {
                            requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                                "scope|1", "techno", setOf("techno"), session)).also { owned.add(it) }
                        }
                    }
                    jobs.forEach { it.await() }
                }
                assertEquals(3, owned.size)
                assertNotSame(owned[0], owned[1]); assertNotSame(owned[1], owned[2]); assertNotSame(owned[0], owned[2])
                assertTrue(owned.all { !it.isRecycled && it.sameAs(owned[0]) })
                val entries = File(root, "michi-atlas-cards").listFiles().orEmpty()
                assertEquals(1, entries.size)
                assertEquals(atlasCardFileName("scope", "techno"), entries.single().name)
            } finally { session.close(); owned.forEach { it.recycle() } }
        }
    }

    @Test fun wrongDimensionOrTruncatedCardIsRegenerated() = runBlocking {
        withIsolatedCache { context, root ->
            val session = AtlasCardCacheSession()
            val dir = File(root, "michi-atlas-cards").apply { mkdir() }
            val target = File(dir, atlasCardFileName("scope", "pop"))
            try {
                val wrong = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
                try { target.outputStream().use { assertTrue(wrong.compress(Bitmap.CompressFormat.WEBP, 82, it)) } }
                finally { wrong.recycle() }
                repeat(2) { iteration ->
                    if (iteration == 1) target.writeBytes(byteArrayOf(1, 2, 3))
                    val bitmap = requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                        "scope|1", "pop", setOf("pop"), session))
                    try {
                        assertEquals(AtlasCardVariant.STANDARD.width, bitmap.width)
                        assertEquals(AtlasCardVariant.STANDARD.height, bitmap.height)
                        assertTrue(target.length() > 3)
                        assertEquals(1, dir.listFiles()?.size)
                    } finally { bitmap.recycle() }
                }
            } finally { session.close() }
        }
    }

    @Test fun membershipChangePrunesOnlyCurrentScopeAndKeepsCallerBitmap() = runBlocking {
        withIsolatedCache { context, root ->
            val old = AtlasCardCacheSession()
            val next = AtlasCardCacheSession()
            val owned = mutableListOf<Bitmap>()
            try {
                suspend fun load(scope: String, genre: String, ids: Set<String>, session: AtlasCardCacheSession) {
                    owned += requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context, scope, genre, ids, session))
                }
                load("scope-a|1", "techno", setOf("techno", "pop"), old)
                load("scope-b|1", "techno", setOf("techno"), old)
                old.close()
                load("scope-a|2", "pop", setOf("pop"), next)
                val dir = File(root, "michi-atlas-cards")
                assertFalse(File(dir, atlasCardFileName("scope-a", "techno")).exists())
                assertTrue(File(dir, atlasCardFileName("scope-b", "techno")).isFile)
                assertTrue(File(dir, atlasCardFileName("scope-a", "pop")).isFile)
                assertTrue(owned.all { !it.isRecycled })
            } finally { old.close(); next.close(); owned.forEach { it.recycle() } }
        }
    }

    @Test fun nonEvictableQuotaPressureReturnsArtWithoutWritingCache() = runBlocking {
        withIsolatedCache { context, root ->
            val session = AtlasCardCacheSession()
            val dir = File(root, "michi-atlas-cards").apply { mkdir() }
            val unrelated = File(dir, "unrelated.bin")
            java.io.RandomAccessFile(unrelated, "rw").use { it.setLength(ATLAS_CARD_CACHE_MAX_BYTES) }
            try {
                val bitmap = requireNotNull(MichiAtlasGeneratedCardCache.loadOrGenerate(context,
                    "scope|1", "pop", setOf("pop"), session))
                try {
                    assertFalse(bitmap.isRecycled)
                    assertEquals(ATLAS_CARD_CACHE_MAX_BYTES, unrelated.length())
                    assertEquals(listOf("unrelated.bin"), dir.listFiles().orEmpty().map { it.name })
                } finally { bitmap.recycle() }
            } finally { session.close() }
        }
    }

}
