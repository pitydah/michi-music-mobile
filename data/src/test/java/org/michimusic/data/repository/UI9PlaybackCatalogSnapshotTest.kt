package org.michimusic.data.repository

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9PlaybackCatalogSnapshotTest {
    private val ctx = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = MusicRootPreferences(ctx)
    private val tree = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AMusic")
    private val song = Track(id = "a", title = "A", sourceId = customRootSourceId(tree),
        filepath = "content://tree/document/a")

    private fun grant() {
        ctx.getSharedPreferences("michi_library", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        prefs.setCustomRoot(tree, "Music")
    }

    @Test fun rootAbaDoesNotReuseOldCatalogWithoutARead() = runTest {
        grant()
        var queries = 0
        val repository = object : LocalMediaRepository(ctx, rootPreferences = prefs) {
            internal override suspend fun queryTracksResult(): MediaResult<List<Track>> {
                queries++
                return MediaResult.Success(listOf(song))
            }
        }
        repository.fetchTracksResult()
        assertEquals(listOf(song), repository.playbackCatalogSnapshot())
        prefs.restoreDefault()
        prefs.setCustomRoot(tree, "Music")
        assertNull(repository.playbackCatalogSnapshot())
        assertEquals(1, queries)
        repository.fetchTracksResult()
        assertEquals(2, queries)
        assertEquals(listOf(song), repository.playbackCatalogSnapshot())
        ctx.contentResolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertNull(repository.playbackCatalogSnapshot())
        assertEquals(2, queries)
    }

    @Test fun rootChangeDuringQueryCannotPublishOldSnapshot() = runTest {
        grant()
        val repository = object : LocalMediaRepository(ctx, rootPreferences = prefs) {
            internal override suspend fun queryTracksResult(): MediaResult<List<Track>> {
                prefs.restoreDefault()
                prefs.setCustomRoot(tree, "Music")
                return MediaResult.Success(listOf(song))
            }
        }
        assertTrue(repository.fetchTracksResult() is MediaResult.QueryFailed)
        assertNull(repository.playbackCatalogSnapshot())
    }

    @Test fun invalidationDoesNotStartAnotherRead() = runTest {
        grant()
        var queries = 0
        val repository = object : LocalMediaRepository(ctx, rootPreferences = prefs) {
            internal override suspend fun queryTracksResult(): MediaResult<List<Track>> {
                queries++
                return MediaResult.Success(listOf(song))
            }
        }
        repository.fetchTracksResult()
        repository.invalidateCache()
        assertNull(repository.playbackCatalogSnapshot())
        assertEquals(1, queries)
    }
}
