package org.michimusic.player

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9ExternalQueueAuthorityTest {
    private val a = ui9SelectionItems(ui9SelectionEntries(listOf(Track(id="a", title="A", filepath="content://ui9/a"))))
    private val b = ui9SelectionItems(ui9SelectionEntries(listOf(Track(id="b", title="B", filepath="content://ui9/b"))))
    private val c = ui9SelectionItems(ui9SelectionEntries(listOf(Track(id="c", title="C", filepath="content://ui9/c"))))
    private fun engine(initial: List<MediaItem> = a): Player {
        val p = mockk<Player>(relaxed = true)
        var items = initial
        var index = 0
        every { p.mediaItemCount } answers { items.size }
        every { p.currentMediaItemIndex } answers { index }
        every { p.playerError } returns null
        every { p.currentMediaItem } answers { items.getOrNull(index) }
        every { p.getMediaItemAt(any()) } answers { items[firstArg<Int>()] }
        every { p.setMediaItems(any<List<MediaItem>>(), any(), any()) } answers { items = firstArg(); index = secondArg() }
        every { p.addMediaItems(any<Int>(), any<List<MediaItem>>()) } answers { val at = firstArg<Int>(); items = items.take(at) + secondArg<List<MediaItem>>() + items.drop(at) }
        every { p.replaceMediaItems(any<Int>(), any<Int>(), any<List<MediaItem>>()) } answers { items = items.take(firstArg<Int>()) + thirdArg<List<MediaItem>>() + items.drop(secondArg<Int>()) }
        return p
    }
    @Test fun verifiedExternalInstallInvalidatesManualStallBeforeEngineMutation() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine()
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(a) { true }, 0, 0L))
        assertTrue(authority.install(p, a, 0, 0L))
        assertEquals(1, interruptions)
    }

    @Test fun admittedExternalSeekInvalidatesManualStall() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine()
        assertTrue(authority.admitSeek(p, 0, 1_000L))
        assertEquals(1, interruptions)
    }

    @Test fun replacingTheActiveOccurrenceInvalidatesManualStall() {
        var interruptions = 0
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch, onInterruption = { interruptions++ })
        val p = engine(a + b)
        val before = ui9CommitIdentities(a + b)!!
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(c) { true }, before))
        assertTrue(authority.edit(p, c, 0, 1))
        assertEquals(1, interruptions)
    }

    @Test fun inertInsertionAfterTheActiveOccurrencePreservesRecoveryContext() {
        var interruptions = 0
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch, onInterruption = { interruptions++ })
        val p = engine(a + b)
        val before = ui9CommitIdentities(a + b)!!
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(c) { true }, before))
        assertTrue(authority.edit(p, c, 1, 1))
        assertEquals(0, interruptions)
    }

    @Test fun removingTheActiveOccurrenceInvalidatesManualStall() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine(a + b)
        assertTrue(authority.admitRemove(p, 0, 1))
        assertEquals(1, interruptions)
    }

    @Test fun removingAnInertOccurrenceAfterTheActiveOnePreservesContext() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine(a + b)
        assertTrue(authority.admitRemove(p, 1, 2))
        assertEquals(0, interruptions)
    }

    @Test fun movingTheActiveOccurrenceInvalidatesManualStall() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine(a + b + c)
        assertTrue(authority.admitMove(p, 0, 1, 2))
        assertEquals(1, interruptions)
    }

    @Test fun movingAnInertOccurrenceAfterTheActiveOnePreservesContext() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine(a + b + c)
        assertTrue(authority.admitMove(p, 1, 2, 2))
        assertEquals(0, interruptions)
    }

    @Test fun admittedExternalPlayWhenReadyInvalidatesOnce() {
        var interruptions = 0
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch(), onInterruption = { interruptions++ })
        val p = engine(a)
        assertTrue(authority.admitExplicitPlay(p))
        authority.noteTransportInterruption()
        assertEquals(1, interruptions)
    }

    @Test fun rejectedReplacementCannotResumeOldQueue() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        assertTrue(authority.mayPlay(p))
        authority.begin()
        assertFalse(authority.mayPlay(p))
        assertFalse(authority.install(p, b, 0, 0L))
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()) }
    }
    @Test fun staleFutureCannotConsumeNewPermit() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        val old = authority.begin()
        assertTrue(authority.stage(old, UI9QueueCommitReceipt(a) { true }, 0, 0L))
        val latest = authority.begin()
        assertTrue(authority.stage(latest, UI9QueueCommitReceipt(b) { true }, 0, 0L))
        assertFalse(authority.install(p, a, 0, 0L))
        assertTrue(authority.install(p, b, 0, 0L))
        assertTrue(authority.mayPlay(p))
        assertFalse(authority.install(p, b, 0, 0L))
    }
    @Test fun revocationAfterFuturePublicationBlocksInstallation() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        var current = true
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { current }, 0, 0L))
        current = false
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.mayPlay(p))
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()) }
    }
    @Test fun internalSelectionInvalidatesAnAlreadyPublishedExternalPermit() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 0L))
        val internal = epoch.beginReplacement()
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.mayPlay(p))
        assertTrue(epoch.completeReplacement(internal))
        assertTrue(authority.mayPlay(p))
    }
    @Test fun reentrantPlayCannotCompleteOlderExternalPermit() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        every { p.playWhenReady } returns true
        every { p.play() } answers { epoch.beginReplacement(); Unit }
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 0L))
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.mayPlay(p))
    }
    @Test fun localReservationBlocksPreviouslyStagedExternalBeforeDeferredLoad() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 0L))
        val local = epoch.reserveLocalReplacement()
        assertFalse(authority.install(p, b, 0, 0L))
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()) }
        assertTrue(epoch.consumeLocalReplacement(local))
        assertFalse(authority.mayPlay(p))
    }
    @Test fun externalInstallDoesNotOpenFenceBeforePlayReturns() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        every { p.playWhenReady } returns true
        every { p.play() } answers { assertFalse(authority.mayPlay(p)); Unit }
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 0L))
        assertTrue(authority.install(p, b, 0, 0L))
        assertTrue(authority.mayPlay(p))
    }
    @Test fun revokedReceiptDuringPlayCannotOpenExternalResume() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        var current = true
        every { p.playWhenReady } returns true
        every { p.play() } answers { current = false; Unit }
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { current }, 0, 0L))
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.mayPlay(p))
    }
    @Test fun alteredIndexOrPositionCannotConsumePermit() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 42L))
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.install(p, b, 1, 42L))
        assertTrue(authority.install(p, b, 0, 42L))
    }
    @Test fun appendRequiresCapturedQueueAndUniqueOccurrence() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        val before = authority.captureEdit(p)
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(a) { true }, before))
        assertFalse(authority.edit(p, a, 1, 1)) // cannot duplicate an occurrence token
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(b) { true }, before))
        assertTrue(authority.edit(p, b, 1, 1))
        assertFalse(authority.edit(p, b, 1, 1))
    }
    @Test fun queuedEditCannotMutateChangedBaselineOrGeneration() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(b) { true }, authority.captureEdit(p)))
        p.setMediaItems(b, 0, 0L)
        assertFalse(authority.edit(p, b, 1, 1))
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(a) { true }, authority.captureEdit(p)))
        authority.begin()
        assertFalse(authority.edit(p, a, 0, 1))
        verify(exactly = 0) { p.addMediaItems(any<Int>(), any<List<MediaItem>>()); p.replaceMediaItems(any<Int>(), any<Int>(), any<List<MediaItem>>()) }
    }
    @Test fun pauseOrStopInvalidatesPublishedReplacementWithoutOpeningFence() {
        val authority = UI9ExternalQueueAuthority(UI9QueueRequestEpoch())
        val p = engine()
        assertTrue(authority.stage(authority.begin(), UI9QueueCommitReceipt(b) { true }, 0, 0L))
        authority.cancelPending()
        assertFalse(authority.install(p, b, 0, 0L))
        assertFalse(authority.mayPlay(p))
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()) }
    }
    @Test fun seekAndModeRevokeOldOutputGenerationButNotOpenBlockedReplacement() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        val before = epoch.current()
        assertTrue(authority.admitSeek(p, 0, 0L))
        assertFalse(epoch.isCurrent(before))
        val afterSeek = epoch.current()
        assertTrue(authority.admitMode())
        assertFalse(epoch.isCurrent(afterSeek))
        val pending = authority.begin()
        assertFalse(authority.admitSeek(p, 0, 0L))
        assertFalse(authority.admitMode())
        assertFalse(authority.mayPrepare(p))
        assertTrue(epoch.isCurrent(pending))
    }
    @Test fun reentrantReceiptCannotOverwriteNewReplacementPermit() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        val old = authority.begin()
        assertFalse(authority.stage(old, UI9QueueCommitReceipt(a) {
            val newer = authority.begin()
            assertTrue(authority.stage(newer, UI9QueueCommitReceipt(b) { true }, 0, 0L))
            true
        }, 0, 0L))
        assertTrue(authority.install(p, b, 0, 0L))
    }
    @Test fun cancellationAlsoRevokesAnAppendPermit() {
        val epoch = UI9QueueRequestEpoch()
        val authority = UI9ExternalQueueAuthority(epoch)
        val p = engine()
        assertTrue(authority.stageEdit(epoch.current(), UI9QueueCommitReceipt(b) { true }, authority.captureEdit(p)))
        authority.cancelPending()
        assertFalse(authority.edit(p, b, 1, 1))
        assertTrue(authority.mayPlay(p)) // no replacement was pending
    }
}
