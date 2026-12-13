package org.michimusic.player

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * LOOP/INF-05: exact index selection on submit.
 *
 * SCN-001: index 0 with a valid authority and Allowed admission installs the
 * exact queue and issues exactly one Play.
 * SCN-002: a three-track queue at index 1 installs index 1 and issues exactly
 * one Play.
 *
 * The file is intentionally separate from UI9LocalQueueCommitTest so earlier
 * evidence bound to that file's path is not retroactively invalidated.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9QueueIndexSelectionTest {
    private val a = Track(id = "shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = Track(id = "b", title = "B", sourceId = "root-b", filepath = "content://ui9/b")
    private val c = Track(id = "c", title = "C", sourceId = "root-c", filepath = "content://ui9/c")
    private val entries = ui9SelectionEntries(listOf(a, b, c))
    private val resolved = ui9SelectionItems(entries)

    private fun player(install: Boolean = true): Player {
        val p = mockk<Player>(relaxed = true)
        var items = emptyList<MediaItem>()
        var index = -1
        every { p.mediaItemCount } answers { items.size }
        every { p.currentMediaItemIndex } answers { index }
        every { p.currentMediaItem } answers { items.getOrNull(index) }
        every { p.getMediaItemAt(any()) } answers { items[firstArg<Int>()] }
        every { p.playerError } returns null
        every { p.playbackState } returns Player.STATE_READY
        every { p.applicationLooper } returns Looper.getMainLooper()
        every { p.setMediaItems(any<List<MediaItem>>(), any(), any()) } answers {
            if (install) { items = firstArg(); index = secondArg() }
        }
        return p
    }

    private fun provider(): LibraryProvider {
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(any(), any()) } returns
            UI9QueueCommitReceipt(resolved) { true }
        return provider
    }

    @Test fun firstIndexInstallsTheExactQueueAndIssuesOnePlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val commit = UI9LocalQueueCommit(p, provider(), epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = {})
        val outcome = commit.submitOutcome(
            entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON,
        ) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertTrue(outcome.playDispatched)
        assertEquals(0, p.currentMediaItemIndex)
        assertEquals(entries[0].entryId, ui9Occurrence(p.currentMediaItem!!))
        verify(exactly = 1) { p.setMediaItems(resolved, 0, 0L) }
        verify(exactly = 1) { p.play() }
    }

    @Test fun secondIndexOfThreeInstallsExactlyThatIndexAndIssuesOnePlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val commit = UI9LocalQueueCommit(p, provider(), epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = {})
        val outcome = commit.submitOutcome(
            entries, 1, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON,
        ) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertTrue(outcome.playDispatched)
        assertEquals(1, p.currentMediaItemIndex)
        assertEquals(entries[1].entryId, ui9Occurrence(p.currentMediaItem!!))
        verify(exactly = 1) { p.setMediaItems(resolved, 1, 0L) }
        verify(exactly = 1) { p.play() }
    }
}
