package org.michimusic.player

import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.core.models.Track
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class UI9LocalQueueCommitTest {
    private val a = Track(id = "shared", title = "A", sourceId = "root-a", filepath = "content://ui9/a")
    private val b = a.copy(title = "B", sourceId = "root-b", filepath = "content://ui9/b")
    private val entries = ui9SelectionEntries(listOf(a, b, a))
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

    @Test fun selectionPlaybackProofWaitsForPlayingAndRevokesOnRevisionOrGeneration() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true) { true })
        var current = true
        every { p.isPlaying } returns false
        val proof = ui9CaptureSelectionPlaybackProof(p, ui9CommitIdentities(resolved)!!, 2) { current }!!
        assertFalse(proof())
        every { p.isPlaying } returns true
        assertTrue(proof())
        every { p.currentMediaItem } returns resolved[0]
        assertFalse(proof())
        every { p.currentMediaItem } returns resolved[2]
        assertFalse(proof()) // an observed contradiction cannot be resurrected
        current = false
        assertFalse(proof())
    }

    @Test fun selectionProofDoesNotConfirmBufferingEvenWithPlayingFlag() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true) { true })
        every { p.isPlaying } returns true
        every { p.playbackState } returns Player.STATE_BUFFERING
        val proof = ui9CaptureSelectionPlaybackProof(p, ui9CommitIdentities(resolved)!!, 2) { true }!!
        assertFalse(proof())
        every { p.playbackState } returns Player.STATE_READY
        assertTrue(proof())
    }
    @Test fun selectionPlaybackProofRejectsChangedNonActiveQueueMember() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true) { true })
        every { p.isPlaying } returns true
        val proof = ui9CaptureSelectionPlaybackProof(p, ui9CommitIdentities(resolved)!!, 2) { true }!!
        every { p.getMediaItemAt(1) } returns resolved[0]
        assertFalse(proof())
    }

    @Test fun deniedInstallAdmissionPreparesButNeverPlays() {
        val p = player()
        var admissions = 0
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            admitPlay = { admissions++; LocalPlayAdmission.Rejected }, current = { true }))
        assertEquals(1, admissions)
        verify { p.setMediaItems(resolved, 2, 0L); p.prepare() }
        verify(exactly = 0) { p.play() }
    }

    @Test fun handledInstallAdmissionDoesNotIssueASecondPlay() {
        val p = player()
        var admissions = 0
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            admitPlay = { admissions++; LocalPlayAdmission.PlaybackHandled }, current = { true }))
        assertEquals(1, admissions)
        verify { p.setMediaItems(resolved, 2, 0L); p.prepare() }
        verify(exactly = 0) { p.play() }
    }

    @Test fun admissionThatRevokesTheGenerationCannotPlay() {
        val p = player()
        var current = true
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            admitPlay = { current = false; LocalPlayAdmission.Allowed },
            current = { current }))
        verify { p.setMediaItems(resolved, 2, 0L); p.prepare() }
        verify(exactly = 0) { p.play() }
    }

    @Test fun deniedQueueMutationAuthorityNeverTouchesTheEngine() {
        val p = player()
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            preflightMutation = { false }, current = { true }))
        verify(exactly = 0) {
            p.pause()
            p.setMediaItems(any<List<MediaItem>>(), any(), any())
            p.prepare()
            p.play()
        }
    }

    @Test fun authorityLostAfterPauseNeverMutatesMediaItems() {
        val p = player()
        var preflights = 0
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            preflightMutation = { ++preflights <= 1 }, current = { true }))
        assertEquals(2, preflights)
        verify(exactly = 1) { p.pause() }
        verify(exactly = 0) {
            p.setMediaItems(any<List<MediaItem>>(), any(), any())
            p.prepare()
            p.play()
        }
    }

    @Test fun lostQueueMutationAuthorityBeforePrepareNeverPreparesOrPlays() {
        val p = player()
        var preflights = 0
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true,
            preflightMutation = { ++preflights <= 2 }, current = { true }))
        assertEquals(3, preflights)
        verify { p.pause(); p.setMediaItems(resolved, 2, 0L) }
        verify(exactly = 0) { p.prepare(); p.play() }
    }

    @Test fun deniedObservedResumeAdmissionNeverPlays() {
        val p = player()
        assertFalse(ui9ResumeObservedQueue(p, entries[2], 2, 3,
            admitPlay = { LocalPlayAdmission.Rejected }, current = { true }))
        verify(exactly = 0) { p.play() }
    }

    @Test fun handledObservedResumeAdmissionDoesNotIssueSecondPlay() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, false) { true })
        assertTrue(ui9ResumeObservedQueue(p, entries[2], 2, 3,
            admitPlay = { LocalPlayAdmission.PlaybackHandled }, current = { true }))
        verify(exactly = 0) { p.play() }
    }

    @Test fun deniedPreparedResumeAdmissionNeverPlays() {
        val p = player()
        val prepared = UI9PreparedHandoff(1L, entries, 1, 0L)
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        assertFalse(ui9ResumePreparedQueue(p, prepared,
            admitPlay = { LocalPlayAdmission.Rejected },
            origin = PlayCommandOrigin.IN_APP_UI_BUTTON,
            current = { true }))
        verify(exactly = 0) { p.play() }
    }

    @Test fun handledPreparedResumeAdmissionDoesNotIssueSecondPlay() {
        val p = player()
        val prepared = UI9PreparedHandoff(1L, entries, 1, 0L)
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        assertTrue(ui9ResumePreparedQueue(p, prepared,
            admitPlay = { LocalPlayAdmission.PlaybackHandled },
            origin = PlayCommandOrigin.IN_APP_UI_BUTTON,
            current = { true }))
        verify(exactly = 0) { p.play() }
    }

    @Test fun handledSubmitConfirmsTheReplacementWithoutPermanentBlock() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns
            UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.PlaybackHandled },
            onInterruption = {})
        assertTrue(commit.submit(
            entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON,
        ) { true })
        assertTrue(epoch.canResume())
        verify(exactly = 0) { p.play() }
    }

    @Test fun recoveryPendingSubmitKeepsTheInstalledQueueAndNeverIssuesPlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns
            UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.RecoveryPending(1L) },
            onInterruption = {})
        assertTrue(commit.submit(
            entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON,
        ) { true })
        assertTrue(epoch.canResume())
        verify(exactly = 0) { p.play() }
    }

    @Test fun rejectedAdmissionStillReportsInstalledWithoutClaimingPlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Rejected },
            onInterruption = {})
        val outcome = commit.submitOutcome(entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertFalse(outcome.playDispatched)
        assertEquals(LocalPlayAdmission.Rejected, outcome.admission)
        assertTrue(epoch.canResume())
        verify(exactly = 0) { p.play() }
    }

    @Test fun revokedAdmissionStillReportsInstalledWithoutClaimingPlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Revoked },
            onInterruption = {})
        val outcome = commit.submitOutcome(entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertFalse(outcome.playDispatched)
        assertEquals(LocalPlayAdmission.Revoked, outcome.admission)
        verify(exactly = 0) { p.play() }
    }

    @Test fun recoveryPendingOutcomePreservesTransactionIdentity() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.RecoveryPending(7L) },
            onInterruption = {})
        val outcome = commit.submitOutcome(entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertFalse(outcome.playDispatched)
        assertEquals(7L, (outcome.admission as LocalPlayAdmission.RecoveryPending).transactionId)
        assertTrue(epoch.canResume())
        verify(exactly = 0) { p.play() }
    }

    @Test fun allowedOutcomeReportsTheActuallyIssuedPlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = {})
        val outcome = commit.submitOutcome(entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.playDispatched)
        verify(exactly = 1) { p.play() }
    }

    @Test fun playbackHandledOutcomeNeverClaimsAnIssuedPlay() = runBlocking {
        val p = player()
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } returns Unit
        coEvery { provider.resolveForPlayback(any()) } returns resolved
        coEvery { provider.revalidateForCommit(resolved, 0) } returns UI9QueueCommitReceipt(resolved) { true }
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.PlaybackHandled },
            onInterruption = {})
        val outcome = commit.submitOutcome(entries, 0, 0L, true, generation, PlayCommandOrigin.IN_APP_UI_BUTTON) { true }
        assertTrue(outcome is UI9InstallOutcome.Installed)
        outcome as UI9InstallOutcome.Installed
        assertTrue(outcome.installed)
        assertFalse(outcome.playDispatched)
        verify(exactly = 0) { p.play() }
    }

    @Test fun exactSecondOccurrenceIsInstalledBeforePlay() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, true) { true })
        assertEquals(entries[2].entryId, ui9Occurrence(p.currentMediaItem!!))
        verifyOrder { p.pause(); p.setMediaItems(resolved, 2, 0L); p.prepare(); p.play() }
    }

    @Test fun missingOrReorderedFilesDoNotTouchOldQueue() {
        val p = player()
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved.drop(1), 1, 0L, true) { true })
        assertFalse(ui9InstallVerifiedQueue(p, entries, listOf(resolved[1], resolved[0], resolved[2]), 0, 0L, true) { true })
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()); p.play(); p.pause() }
    }

    @Test fun wrongPhysicalFileWithSameIdIsRejected() {
        val p = player()
        val wrong = resolved.toMutableList().apply { this[1] = this[1].buildUpon().setUri(a.filepath).build() }
        assertFalse(ui9InstallVerifiedQueue(p, entries, wrong, 1, 0L, true) { true })
        verify(exactly = 0) { p.play() }
    }

    @Test fun absentInstallationNeverPlaysPreviousQueue() {
        val p = player(install = false)
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { true })
        verify(exactly = 0) { p.play(); p.prepare() }
    }

    @Test fun handoffInstallsPositionWithoutStartingAudio() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 41_000L, false) { true })
        verify { p.setMediaItems(resolved, 1, 41_000L); p.prepare() }
        verify(exactly = 0) { p.play() }
    }

    @Test fun staleAndInvalidIndexAreRejectedWithoutMutation() {
        val p = player()
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { false })
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, -1, 0L, true) { true })
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, entries.size, 0L, true) { true })
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()); p.play() }
    }

    @Test fun revocationDuringPauseDoesNotReplaceQueue() {
        val p = player()
        var current = true
        every { p.pause() } answers { current = false }
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { current })
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()); p.play() }
    }

    @Test fun revocationDuringPrepareDoesNotPlay() {
        val p = player()
        var current = true
        every { p.prepare() } answers { current = false }
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { current })
        verify(exactly = 0) { p.play() }
    }

    @Test fun prepareCannotStartDifferentCurrentItem() {
        val p = player()
        every { p.prepare() } answers {
            every { p.currentMediaItem } returns resolved[0]
        }
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { true })
        verify(exactly = 0) { p.play() }
    }

    @Test fun reentrantPlayCannotReportOldSelectionInstalled() {
        val p = player()
        var current = true
        every { p.play() } answers { current = false }
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { current })
        verify(exactly = 1) { p.play() }
    }
    @Test fun separateResumeRejectsRevisionChangeAtSameIndex() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        val different = ui9SelectionItems(listOf(entries[1].copy(track = entries[1].track.copy(size = 123L)))).single()
        every { p.currentMediaItem } returns different
        every { p.getMediaItemAt(1) } returns different
        assertFalse(ui9ResumeObservedQueue(p, entries[1], 1, entries.size) { true })
        verify(exactly = 0) { p.play() }
    }
    @Test fun separateResumeRequiresActualOccurrenceAndFile() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, false) { true })
        assertFalse(ui9ResumeObservedQueue(p, entries[0], 2, 3) { true })
        assertFalse(ui9ResumeObservedQueue(p, entries[2], 0, 3) { true })
        assertFalse(ui9ResumeObservedQueue(p, entries[2], 2, 2) { true })
        assertFalse(ui9ResumeObservedQueue(p, entries[2], 2, 3) { false })
        verify(exactly = 0) { p.play() }
        assertTrue(ui9ResumeObservedQueue(p, entries[2], 2, 3) { true })
        verify(exactly = 1) { p.play() }
    }

    @Test fun maskedActiveItemCannotAuthorizeServiceResume() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        every { p.currentMediaItem } returns resolved[1].buildUpon().setUri(a.filepath).build()
        assertFalse(ui9ResumeObservedQueue(p, entries[1], 1, 3) { true })
        verify(exactly = 0) { p.play() }
    }

    @Test fun revokedAuthorityAtFinalResumeGuardDoesNotPlay() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        var checks = 0
        assertFalse(ui9ResumeObservedQueue(p, entries[1], 1, 3) { ++checks == 1 })
        verify(exactly = 0) { p.play() }
    }

    @Test fun lostAuthorityAfterInstallKeepsPlayerPaused() {
        val p = player()
        var checks = 0
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { ++checks <= 3 })
        verify { p.pause(); p.setMediaItems(resolved, 1, 0L) }
        verify(exactly = 0) { p.play() }
    }
    @Test fun replacementUnderSameUriAndOccurrenceIsRejectedBeforeMutation() {
        val p = player()
        val changed = resolved.toMutableList().apply {
            this[1] = this[1].buildUpon().setMediaMetadata(PlaybackMediaMetadata.build(b.copy(contentHash = "replacement"))).build()
        }
        assertFalse(ui9InstallVerifiedQueue(p, entries, changed, 1, 0L, true) { true })
        verify(exactly = 0) { p.setMediaItems(any<List<MediaItem>>(), any(), any()); p.pause(); p.play() }
    }
    @Test fun replacementDuringPrepareCannotStartPlayback() {
        val p = player()
        every { p.prepare() } answers {
            every { p.currentMediaItem } returns resolved[1].buildUpon()
                .setMediaMetadata(PlaybackMediaMetadata.build(b.copy(size = b.size + 1L))).build()
        }
        assertFalse(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, true) { true })
        verify(exactly = 0) { p.play() }
    }

    @Test fun automaticResumeAdmissionReceivesTheAutomaticOrigin() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 2, 0L, false) { true })
        var seen: PlayCommandOrigin? = null
        val commit = UI9LocalQueueCommit(p, mockk(relaxed = true), UI9QueueRequestEpoch(),
            preflightMutation = { true },
            admitPlay = { seen = it; LocalPlayAdmission.Rejected },
            onInterruption = {})
        assertFalse(commit.resumeCurrent(entries[2], 2, entries.size,
            PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK) { true })
        assertEquals(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, seen)
        verify(exactly = 0) { p.play() }
    }

    @Test fun preparedResumeAdmissionReceivesTheSuppliedOrigin() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        var seen: PlayCommandOrigin? = null
        val prepared = UI9PreparedHandoff(1L, entries, 1, 0L)
        assertFalse(ui9ResumePreparedQueue(p, prepared,
            admitPlay = { seen = it; LocalPlayAdmission.Rejected },
            origin = PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
            current = { true }))
        assertEquals(PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK, seen)
        verify(exactly = 0) { p.play() }
    }

    @Test fun preparedResumeExecutionPreservesPendingRecoveryIdentity() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        val prepared = UI9PreparedHandoff(1L, entries, 1, 0L)
        val outcome = ui9ResumePreparedExecution(p, prepared,
            admitPlay = { LocalPlayAdmission.RecoveryPending(4L) },
            origin = PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
            current = { true })
        assertTrue(outcome is UI9ResumeOutcome.Resumed)
        outcome as UI9ResumeOutcome.Resumed
        assertFalse(outcome.playDispatched)
        assertEquals(4L, (outcome.admission as LocalPlayAdmission.RecoveryPending).transactionId)
        verify(exactly = 0) { p.play() }
    }

    @Test fun preparedResumeExecutionReportsTheActuallyIssuedPlay() {
        val p = player()
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        val prepared = UI9PreparedHandoff(1L, entries, 1, 0L)
        val outcome = ui9ResumePreparedExecution(p, prepared,
            admitPlay = { LocalPlayAdmission.Allowed },
            origin = PlayCommandOrigin.AUTOMATIC_FOCUS_OR_SYSTEM_CALLBACK,
            current = { true })
        assertTrue(outcome is UI9ResumeOutcome.Resumed)
        assertTrue((outcome as UI9ResumeOutcome.Resumed).playDispatched)
        verify(exactly = 1) { p.play() }
    }

    @Test fun directSeekInvalidatesManualStallContextBeforeDispatch() {
        val p = player()
        every { p.isCurrentMediaItemSeekable } returns true
        every { p.duration } returns 120_000L
        assertTrue(ui9InstallVerifiedQueue(p, entries, resolved, 1, 0L, false) { true })
        var interruptions = 0
        val commit = UI9LocalQueueCommit(p, mockk(relaxed = true), UI9QueueRequestEpoch(),
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = { interruptions++ })
        commit.seekVerified(entries, 1, 42_000L, { true }) {}
        assertEquals(1, interruptions)
        verify(exactly = 1) { p.seekTo(42_000L) }
    }

    @Test fun directPauseInvalidatesManualStallContextBeforeDispatch() {
        val p = player()
        var interruptions = 0
        val commit = UI9LocalQueueCommit(p, mockk(relaxed = true), UI9QueueRequestEpoch(),
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = { interruptions++ })
        assertTrue(commit.cancelAndPause())
        assertEquals(1, interruptions)
        verify(exactly = 1) { p.pause() }
    }

    @Test fun explicitReplacementInvalidatesManualStallContextBeforeResolution() = runBlocking {
        val p = player()
        var interruptions = 0
        val epoch = UI9QueueRequestEpoch()
        val generation = epoch.reserveLocalReplacement()
        val provider = mockk<LibraryProvider>(relaxed = true)
        coEvery { provider.ensureLoaded() } throws IllegalStateException("resolution stopped")
        val commit = UI9LocalQueueCommit(p, provider, epoch,
            preflightMutation = { true },
            admitPlay = { LocalPlayAdmission.Allowed },
            onInterruption = { interruptions++ })
        try {
            commit.submit(
                entries, 0, 0L, false, generation, PlayCommandOrigin.IN_APP_UI_BUTTON,
            ) { true }
        } catch (_: IllegalStateException) {
            // Resolution is intentionally stopped after the interruption point.
        }
        assertEquals(1, interruptions)
    }
}
