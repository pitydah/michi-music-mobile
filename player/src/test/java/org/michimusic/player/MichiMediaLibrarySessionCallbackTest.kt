package org.michimusic.player

import android.content.Intent
import android.view.KeyEvent
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaSession
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.michimusic.data.repository.LocalMediaRepository
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Reproduces the real regression end-to-end through the actual production entry points.
// LibraryProvider is constructed and NEVER manually refreshed anywhere in this test - no
// provider.refresh() call as an artificial precondition - exactly like a fresh
// MichiPlaybackService process where onGetLibraryRoot/onPlaybackResumption never fire
// because AudioController only ever connects a plain MediaController, never a MediaBrowser.
// Before this fix, onSetMediaItems/onAddMediaItems read LibraryProvider.cachedTracks as-is
// (emptyList()) and every queued track was silently dropped (resolved=0), reproducing the
// exact on-device bug.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MichiMediaLibrarySessionCallbackTest {

    private class FakeLocalMediaRepository(private val tracks: List<Track>) : LocalMediaRepository() {
        override suspend fun loadTracks(): List<Track> = tracks
    }

    private fun buildCallback(tracks: List<Track>): MichiMediaLibrarySessionCallback {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // No provider.refresh() call here - loading must come exclusively from the real
        // production path (onSetMediaItems/onAddMediaItems -> LibraryProvider.ensureLoaded()).
        val provider = LibraryProvider(context, FakeLocalMediaRepository(tracks))
        val stateStore = mockk<PlaybackStateStore>(relaxed = true)
        // Unconfined: the fakes never truly suspend, so the callback's internal
        // scope.launch{} runs to completion synchronously and the returned future is
        // already done by the time onSetMediaItems/onAddMediaItems returns - no manual
        // coroutine-scheduler advancing required.
        return MichiMediaLibrarySessionCallback(provider, stateStore, CoroutineScope(Dispatchers.Unconfined))
    }

    @Test
    fun `onSetMediaItems resolves a local track even though LibraryProvider was never manually refreshed`() {
        val track = Track(
            id = "local_1000258014",
            title = "Test Song",
            filepath = "content://media/external/audio/media/1000258014",
        )
        val callback = buildCallback(listOf(track))
        val queuedItem = MediaItem.Builder()
            .setMediaId(LibraryProvider.buildSongId(track.id))
            .setUri(track.filepath)
            .build()

        val future = callback.onSetMediaItems(
            mockk<MediaSession>(relaxed = true),
            mockk<MediaSession.ControllerInfo>(relaxed = true),
            listOf(queuedItem),
            0,
            0L,
        )

        assertTrue("onSetMediaItems must resolve synchronously under the Unconfined test scope", future.isDone)
        val result = future.get()
        assertEquals(1, result.mediaItems.size)
        assertEquals("song/local_1000258014", result.mediaItems.single().mediaId)
    }

    @Test
    fun `onSetMediaItems resolves a full two-track queue without dropping any item`() {
        val tracks = listOf(
            Track(id = "local_1000258014", title = "Song A", filepath = "content://media/external/audio/media/1000258014"),
            Track(id = "local_1000380277", title = "Song B", filepath = "content://media/external/audio/media/1000380277"),
        )
        val callback = buildCallback(tracks)
        val queuedItems = tracks.map { track ->
            MediaItem.Builder()
                .setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(track.filepath)
                .build()
        }

        val future = callback.onSetMediaItems(
            mockk<MediaSession>(relaxed = true),
            mockk<MediaSession.ControllerInfo>(relaxed = true),
            queuedItems,
            0,
            0L,
        )

        val result = future.get()
        assertEquals(2, result.mediaItems.size)
        assertEquals(
            listOf("local_1000258014", "local_1000380277"),
            result.mediaItems.map { LibraryProvider.extractSongId(it.mediaId) },
        )
    }

    @Test
    fun `UI9 rejects a queue when a missing predecessor would shift the selected song`() {
        val a = Track(id = "ui9-missing-a", title = "A", filepath = "content://ui9/a")
        val b = Track(id = "ui9-present-b", title = "B", filepath = "content://ui9/b")
        val c = Track(id = "ui9-present-c", title = "C", filepath = "content://ui9/c")
        val callback = buildCallback(listOf(b, c))
        val queue = listOf(a, b, c).map { track ->
            MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(track.id))
                .setUri(track.filepath).setMediaMetadata(PlaybackMediaMetadata.build(track)).build()
        }
        for (selectedIndex in listOf(0, 1)) {
            val future = callback.onSetMediaItems(
                mockk<MediaSession>(relaxed = true), mockk<MediaSession.ControllerInfo>(relaxed = true),
                queue, selectedIndex, 0L,
            )
            assertTrue(future.isDone)
            try {
                future.get()
                org.junit.Assert.fail("Missing item must not shift or replace an explicit selection")
            } catch (error: java.util.concurrent.ExecutionException) {
                assertTrue(error.cause is IllegalArgumentException)
            }
        }
    }

    @Test
    fun `UI9 preserves the index of the second occurrence and different owner with same id`() {
        val a = Track(id = "ui9-shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
        val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")
        val callback = buildCallback(listOf(a, b))
        val queue = listOf(b, a, b).map { track ->
            MediaItem.Builder().setMediaId(LibraryProvider.buildSongId(track.id))
                .setRequestMetadata(MediaItem.RequestMetadata.Builder()
                    .setMediaUri(android.net.Uri.parse(track.filepath)).build())
                .setMediaMetadata(PlaybackMediaMetadata.build(track)).build()
        }
        val future = callback.onSetMediaItems(
            mockk<MediaSession>(relaxed = true), mockk<MediaSession.ControllerInfo>(relaxed = true),
            queue, 2, 0L,
        )
        assertTrue(future.isDone)
        val result = future.get()
        assertEquals(2, result.startIndex)
        assertEquals(listOf(b.filepath, a.filepath, b.filepath),
            result.mediaItems.map { it.localConfiguration?.uri.toString() })
    }

    @Test
    @kotlinx.coroutines.ExperimentalCoroutinesApi
    fun `UI9 obsolete replacement and append cannot publish after newer replacement`() {
        val a = Track(id = "ui9-a", title = "A", filepath = "content://ui9/a")
        val b = Track(id = "ui9-b", title = "B", filepath = "content://ui9/b")
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dispatcher = kotlinx.coroutines.test.StandardTestDispatcher()
        val callback = MichiMediaLibrarySessionCallback(
            LibraryProvider(context, FakeLocalMediaRepository(listOf(a, b))),
            mockk<PlaybackStateStore>(relaxed = true), CoroutineScope(dispatcher),
        )
        val session = mockk<MediaSession>(relaxed = true)
        val caller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        fun item(track: Track) = MediaItem.Builder()
            .setMediaId(LibraryProvider.buildSongId(track.id)).setUri(track.filepath).build()
        val old = callback.onSetMediaItems(session, caller, listOf(item(a)), 0, 0L)
        val append = callback.onAddMediaItems(session, caller, listOf(item(a)))
        val latest = callback.onSetMediaItems(session, caller, listOf(item(b)), 0, 0L)
        dispatcher.scheduler.runCurrent()
        assertTrue(old.isDone && append.isDone && latest.isDone)
        for (obsolete in listOf(old, append)) {
            try {
                obsolete.get()
                org.junit.Assert.fail("Obsolete request was published")
            } catch (error: java.util.concurrent.ExecutionException) {
                assertTrue(error.cause is IllegalStateException)
            }
        }
        assertEquals("song/ui9-b", latest.get().mediaItems.single().mediaId)
    }

    @Test
    fun `UI9 nonempty invalid append is exceptional rather than a successful empty queue`() {
        val a = Track(id = "present", title = "A", filepath = "content://ui9/a")
        val callback = buildCallback(listOf(a))
        val future = callback.onAddMediaItems(
            mockk<MediaSession>(relaxed = true), mockk<MediaSession.ControllerInfo>(relaxed = true),
            listOf(MediaItem.Builder().setMediaId("song/missing").build()),
        )
        try {
            future.get()
            org.junit.Assert.fail("Invalid append must fail")
        } catch (error: java.util.concurrent.ExecutionException) {
            assertTrue(error.cause is IllegalArgumentException)
        }
    }

    @Test
    fun `UI9 nonexistent folder cannot replace an existing queue with empty success`() {
        val a = Track(id = "present", title = "A", filepath = "content://ui9/a")
        val callback = buildCallback(listOf(a))
        val future = callback.onSetMediaItems(
            mockk<MediaSession>(relaxed = true), mockk<MediaSession.ControllerInfo>(relaxed = true),
            listOf(MediaItem.Builder().setMediaId("album/missing").build()), 0, 0L,
        )
        try {
            future.get()
            org.junit.Assert.fail("Invalid collection must fail")
        } catch (error: java.util.concurrent.ExecutionException) {
            assertTrue(error.cause is IllegalArgumentException)
        }
    }

    @Test
    fun `onAddMediaItems resolves a local track even though LibraryProvider was never manually refreshed`() {
        val track = Track(
            id = "local_999",
            title = "Another Song",
            filepath = "content://media/external/audio/media/999",
        )
        val callback = buildCallback(listOf(track))
        val queuedItem = MediaItem.Builder()
            .setMediaId(LibraryProvider.buildSongId(track.id))
            .setUri(track.filepath)
            .build()

        val future = callback.onAddMediaItems(
            mockk<MediaSession>(relaxed = true),
            mockk<MediaSession.ControllerInfo>(relaxed = true),
            listOf(queuedItem),
        )

        assertTrue(future.isDone)
        val result = future.get()
        assertEquals(1, result.size)
        assertEquals("song/local_999", result.single().mediaId)
    }

    @Test
    @Config(sdk = [32])
    fun `wrapped session resolves the declared gate for a legacy media key`() {
        val gate = mockk<Wave2MediaSessionPlayGatePlayer>(relaxed = true)
        val wrapper = mockk<UI9SessionPlayer>(relaxed = true)
        every { wrapper.boundGate } returns gate
        val session = mockk<MediaSession>(relaxed = true)
        every { session.player } returns wrapper
        val controller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        every { gate.onLegacyMediaKey(session, controller, key) } returns true
        val callback = MichiMediaLibrarySessionCallback(
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

        val handled = callback.onMediaButtonEvent(
            session,
            controller,
            Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, key),
        )

        assertTrue(handled)
        verify(exactly = 1) { gate.onLegacyMediaKey(session, controller, key) }
    }

    @Test
    @Config(sdk = [31])
    fun `legacy media key gate is active on API 31`() {
        val gate = mockk<Wave2MediaSessionPlayGatePlayer>(relaxed = true)
        val wrapper = mockk<UI9SessionPlayer>(relaxed = true)
        every { wrapper.boundGate } returns gate
        val session = mockk<MediaSession>(relaxed = true)
        every { session.player } returns wrapper
        val controller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
        every { gate.onLegacyMediaKey(session, controller, key) } returns true
        val callback = MichiMediaLibrarySessionCallback(
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

        assertTrue(callback.onMediaButtonEvent(
            session, controller, Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, key),
        ))
        verify(exactly = 1) { gate.onLegacyMediaKey(session, controller, key) }
    }

    @Test
    @Config(sdk = [33])
    fun `API 33 delegates media button events to MediaSession instead of the legacy gate`() {
        val gate = mockk<Wave2MediaSessionPlayGatePlayer>(relaxed = true)
        val wrapper = mockk<UI9SessionPlayer>(relaxed = true)
        every { wrapper.boundGate } returns gate
        val session = mockk<MediaSession>(relaxed = true)
        every { session.player } returns wrapper
        val controller = mockk<MediaSession.ControllerInfo>(relaxed = true)
        val key = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        val callback = MichiMediaLibrarySessionCallback(
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

        org.junit.Assert.assertFalse(callback.onMediaButtonEvent(
            session, controller, Intent(Intent.ACTION_MEDIA_BUTTON).putExtra(Intent.EXTRA_KEY_EVENT, key),
        ))
        verify(exactly = 0) { gate.onLegacyMediaKey(any(), any(), any()) }
    }

    @Test
    fun `legacy media key API matrix is limited to Android 12 and 12L`() {
        org.junit.Assert.assertFalse(handlesLegacyMediaKeyApi(30))
        assertTrue(handlesLegacyMediaKeyApi(31))
        assertTrue(handlesLegacyMediaKeyApi(32))
        org.junit.Assert.assertFalse(handlesLegacyMediaKeyApi(33))
        org.junit.Assert.assertFalse(handlesLegacyMediaKeyApi(35))
        org.junit.Assert.assertFalse(handlesLegacyMediaKeyApi(36))
    }
}
