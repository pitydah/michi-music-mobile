package org.michimusic.player

import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// Regression tests for the mediaId contract between AudioController (the session client used
// by every screen that plays local media: AlbumsScreen, HomeScreen, SearchScreen, etc.) and
// LibraryProvider.resolveForPlayback (running inside MichiMediaLibrarySessionCallback, hosted
// by MichiPlaybackService). AudioController used to send the raw Track.id as mediaId;
// LibraryProvider only recognizes ids built with LibraryProvider.buildSongId(), so every
// queue was silently discarded (resolved=0) and ExoPlayer never received anything to play -
// confirmed on-device via the MichiPlaybackDebug logs.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AudioControllerTest {

    private fun controllerWithMockedSession(mediaController: MediaController): AudioController {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val audioController = AudioController(context, scope)
        // AudioController only builds MediaItems once its private `mediaController` is
        // non-null (post MediaController.Builder(...).buildAsync() connection). Injecting the
        // mock via reflection exercises the real playQueue()/addToQueue() code paths without
        // standing up a real bound MediaLibraryService connection.
        val field = AudioController::class.java.getDeclaredField("mediaController")
        field.isAccessible = true
        field.set(audioController, mediaController)
        return audioController
    }

    @Test
    fun `selection transport sends the canonical LibraryProvider song mediaId, not the raw track id`() {
        val track = Track(id = "local_1000258014", title = "Test Song", filepath = "content://ui9/song")
        val entries = ui9SelectionEntries(listOf(track))
        val item = ui9SelectionItems(entries).single()
        assertEquals(entries.single().entryId, ui9Occurrence(item))
        val sentMediaId = item.mediaId
        assertEquals(LibraryProvider.buildSongId("local_1000258014"), sentMediaId)
        assertEquals("song/local_1000258014", sentMediaId)
        // This is exactly the format LibraryProvider.resolveForPlayback/extractSongId expect;
        // sending track.id directly (the pre-fix behavior) would make this null.
        assertEquals("local_1000258014", LibraryProvider.extractSongId(sentMediaId))
    }

    @Test
    fun `insert request builds canonical song identity`() {
        val track = Track(id = "local_999", title = "Another Song", filepath = "content://ui9/999")
        val entry = ui9SelectionEntries(listOf(track)).single()
        val item = ui9SelectionItems(listOf(entry)).single()
        assertEquals("song/local_999", item.mediaId)
        assertEquals(entry.entryId, ui9Occurrence(item))
    }

    @Test
    fun `disconnected move and remove are rejected instead of replayed by ID`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val audioController = AudioController(context, CoroutineScope(Dispatchers.Unconfined))
        val track = Track(id = "dup", title = "Duplicate", filepath = "content://ui9/dup")
        val entries = ui9SelectionEntries(listOf(track, track))
        val field = AudioController::class.java.getDeclaredField("_state")
        field.isAccessible = true
        val state = field.get(audioController) as kotlinx.coroutines.flow.MutableStateFlow<PlayerState>
        state.value = PlayerState(queue = listOf(track, track), queueEntries = entries, queueIndex = 0)
        audioController.moveQueueItem(1, 0)
        audioController.removeFromQueue(1)
        assertEquals(entries, state.value.queueEntries)
        org.junit.Assert.assertNotNull(state.value.lastError)
        val ctrl = mockk<MediaController>(relaxed = true)
        val ctrlField = AudioController::class.java.getDeclaredField("mediaController")
        ctrlField.isAccessible = true
        ctrlField.set(audioController, ctrl)
        verify(exactly = 0) { ctrl.moveMediaItem(any(), any()); ctrl.removeMediaItem(any()) }
    }
}
