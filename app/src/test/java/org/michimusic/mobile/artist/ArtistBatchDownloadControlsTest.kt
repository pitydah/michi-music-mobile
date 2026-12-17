package org.michimusic.mobile.artist

import org.junit.Assert.*
import org.junit.Test

class ArtistBatchDownloadControlsTest {
    private val stamp = ArtistBatchStamp("root", 1, 2, 3, "all")
    private val d = ArtistContextDestination("lib", setOf(ArtistContextOccurrence("a", "t")))
    private val receipt = ArtistDestinationReceipt(ArtistDestinationPlan.Ready(ArtistContextSnapshot("root", 1, 2, 3, "A"), listOf(d)), d, "A")
    private val plan = ArtistBatchPlan(stamp, listOf(ArtistBatchTask(ArtistBatchKey("A", "lib"), receipt)))
    private val audit = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(plan.tasks.single().key,
        ArtistBatchRowStatus.PARTIAL, ArtistBatchCoverage(true, false, false, false), "MISSING_LOCAL_FIELDS")))
    private fun controls(options: ArtistDownloadOptions = ArtistDownloadOptions(), current: Boolean = true,
        idle: Boolean = true, requiresAudit: Boolean = false, release: Boolean = true, network: Boolean = true,
        before: ArtistBatchState = ArtistBatchState(), observation: ArtistBatchState = audit,
        series: ArtistDownloadOptions? = if (before.rows.isEmpty()) null else ArtistDownloadOptions()) =
        artistDownloadControls(plan, observation, before, options, current, idle, requiresAudit, release, network, series)
    @Test fun productionReleaseIsEnabledAndClosedGateStillRejects() { assertTrue(ArtistBatchDownloadRelease.certified); assertFalse(controls(release = false).canStart) }
    @Test fun eligiblePageRequiresNetworkAndLiveContext() {
        assertTrue(controls().canStart); assertFalse(controls(network = false).canStart)
        assertFalse(controls(current = false).canStart); assertFalse(controls(idle = false).canStart)
    }
    @Test fun noProviderGrantDeniesStart() { assertFalse(controls(options = ArtistDownloadOptions(profiles = false, artwork = false)).canStart) }
    @Test fun forceClearedWhenLeavingComplete() {
        val o = ArtistDownloadOptions().withMode(ArtistBatchMode.COMPLETE).withForce(true)
        assertTrue(o.force); assertFalse(o.withMode(ArtistBatchMode.REPAIR).force); assertFalse(o.withProfiles(false).force)
        assertFalse(ArtistDownloadOptions().withForce(true).force)
    }
    @Test fun cancellationAndRevocationRequireNewFullAudit() {
        for (phase in listOf(ArtistBatchPhase.CANCELLED, ArtistBatchPhase.CONTEXT_CHANGED, ArtistBatchPhase.FAILED)) {
            val c = controls(before = ArtistBatchState(phase, listOf(ArtistBatchRow(plan.tasks.single().key, ArtistBatchRowStatus.NOT_EXECUTED))))
            assertTrue(c.needsAudit); assertNull(c.retry); assertFalse(c.canStart)
        }
        assertFalse(controls(requiresAudit = true).canStart)
    }
    @Test fun historicalOrPartialAuditCannotAuthorize() {
        assertTrue(controls(observation = ArtistBatchState()).needsAudit)
        assertFalse(controls(observation = audit.copy(phase = ArtistBatchPhase.RUNNING)).canStart)
        assertFalse(controls(observation = audit.copy(rows = emptyList())).canStart)
    }
    @Test fun failedRowCanBeExplicitlyRetriedAfterNormalFinishedSession() {
        val previous = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(plan.tasks.single().key, ArtistBatchRowStatus.FAILED, reason = "PROFILE_PROVIDER_RETRYABLE")))
        val c = controls(before = previous); assertNull(c.next); assertNotNull(c.retry); assertTrue(c.canStart)
    }
    @Test fun completedContextIsNotAdmittedAgain() {
        val previous = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(plan.tasks.single().key,
            ArtistBatchRowStatus.COMPLETE, ArtistBatchCoverage(true, true, true, true))))
        assertFalse(controls(before = previous).canStart)
    }
    @Test fun changedOptionsCannotContinuePreviouslyObservedSeries() {
        val previous = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(plan.tasks.single().key, ArtistBatchRowStatus.FAILED, reason = "PROFILE_PROVIDER_RETRYABLE")))
        val changed = controls(options = ArtistDownloadOptions(artwork = false), before = previous)
        assertTrue(changed.needsAudit); assertFalse(changed.canStart); assertNull(changed.retry)
        assertFalse(controls(before = previous, series = null).canStart)
    }
    @Test fun exactSeriesOptionsPermitRetryAfterNormalFinishedSession() {
        val previous = ArtistBatchState(ArtistBatchPhase.FINISHED, listOf(ArtistBatchRow(plan.tasks.single().key, ArtistBatchRowStatus.FAILED, reason = "PROFILE_PROVIDER_RETRYABLE")))
        val options = ArtistDownloadOptions(artwork = false)
        assertTrue(controls(options = options, before = previous, series = options).canStart)
    }
    @Test fun uncertainCommitShowsNewAuditInsteadOfRetry() {
        val before=ArtistBatchState(ArtistBatchPhase.FINISHED,listOf(ArtistBatchRow(plan.tasks.single().key,
            ArtistBatchRowStatus.PARTIAL,ArtistBatchCoverage(true,true,true,true),"PROFILE_COMMIT_UNCERTAIN")))
        val result=controls(before=before)
        assertTrue(result.needsAudit);assertFalse(result.canStart);assertNull(result.next);assertNull(result.retry)
    }

}
