package org.michimusic.mobile.playback

import org.junit.Assert.*
import org.junit.Test

class UI9RemoteSeekEvidenceTest {
    private val before = UI9RemoteSeekSample(listOf("a", "b"), 0, "a", 10000L,
        "q", "q", 0, 1000L, false)
    private val after = before.copy(position = 5000L)
    private fun pre(sample: UI9RemoteSeekSample?, target: Long = 5000L) =
        ui9RemoteSeekPreflight(before.keys, 0, "a", 10000L, target, sample)
    private fun confirm(first: UI9RemoteSeekSample? = before, second: UI9RemoteSeekSample? = after,
        target: Long = 5000L, elapsed: Long = 500L) = ui9RemoteSeekConfirmed(first, second, target, elapsed)

    @Test fun exactPausedReadbackConfirms() { assertTrue(pre(before)); assertTrue(confirm()) }
    @Test fun missingReadbackAndAckCannotConfirm() { assertFalse(confirm(second = null)); assertFalse(confirm(first = null)) }
    @Test fun positionDefaultAndNoOpAreNotEvidence() {
        assertFalse(confirm(second = after.copy(position = null)))
        assertFalse(confirm(first = before.copy(position = null)))
        assertFalse(confirm(second = before, target = 1000L))
    }
    @Test fun preflightRejectsDifferentOccurrenceOrVector() {
        assertFalse(pre(before.copy(keys = listOf("b", "a"))))
        assertFalse(pre(before.copy(index = 1, activeKey = "b")))
        assertFalse(pre(before.copy(duration = 9000L)))
        assertFalse(pre(before.copy(queueIndex = 1)))
    }
    @Test fun preflightRejectsOutOfBoundsAndDuplicate() {
        assertFalse(pre(before, -1L)); assertFalse(pre(before, 10001L))
        val repeated = before.copy(keys = listOf("a", "a"))
        assertFalse(ui9RemoteSeekPreflight(repeated.keys, 0, "a", 10000L, 5000L, repeated))
    }
    @Test fun legacyIdentityMayDispatchButCannotConfirm() {
        val legacy = before.copy(queueId = "", stateQueueId = "", queueIndex = -1)
        assertTrue(pre(legacy)); assertFalse(confirm(legacy, legacy.copy(position = 5000L)))
    }
    @Test fun changedQueueIdentityAndContradictoryAliasesDoNotConfirm() {
        assertFalse(confirm(second = after.copy(queueId = "q2", stateQueueId = "q2")))
        assertFalse(pre(before.copy(stateQueueId = "different")))
        assertFalse(confirm(second = after.copy(queueIndex = -1)))
    }
    @Test fun playbackProgressAndChangedModeAreNotConfirmation() {
        val playing = before.copy(playing = true)
        assertFalse(confirm(playing, playing.copy(position = 1500L), target = 1500L))
        assertTrue(confirm(playing, playing.copy(position = 5000L)))
        assertFalse(confirm(playing, after))
        assertFalse(confirm(first = before.copy(playing = null)))
    }
    @Test fun backwardsReadbackMustBeDistinctFromSmallDrift() {
        val playing = before.copy(playing = true, position = 5000L)
        assertTrue(confirm(playing, playing.copy(position = 1000L), target = 1000L))
        assertFalse(confirm(playing, playing.copy(position = 4900L), target = 4900L))
    }
    @Test fun targetZeroNeedsAnExplicitChangedPosition() {
        assertTrue(confirm(second = after.copy(position = 0L), target = 0L))
        assertFalse(confirm(first = before.copy(position = -1L), second = after.copy(position = 0L), target = 0L))
    }
}
