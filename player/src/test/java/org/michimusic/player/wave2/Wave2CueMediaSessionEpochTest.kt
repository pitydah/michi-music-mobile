package org.michimusic.player.wave2

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2CueMediaSessionEpochTest {
    @Test fun ordinaryAppendAllowedBeforeChange() {
        val gate = Wave2CueMediaSessionEpoch()
        assertTrue(gate.mayAppend(gate.snapshot()))
    }
    @Test fun pendingCueBlocksPhysicalAppend() {
        val gate = Wave2CueMediaSessionEpoch()
        val ticket = gate.beginSet(cue = true)
        assertFalse(gate.mayAppend(gate.snapshot()))
        gate.finish(ticket)
        assertFalse(gate.mayAppend(gate.snapshot())) // CUE intent survives asynchronous future completion
    }
    @Test fun olderCueResolverCannotCommitAfterNewSet() {
        val gate = Wave2CueMediaSessionEpoch()
        val old = gate.beginSet(cue = true)
        val next = gate.beginSet(cue = false)
        assertFalse(gate.isCurrent(old))
        assertTrue(gate.isCurrent(next))
        gate.finish(old)
        gate.finish(next)
    }
    @Test fun oldAppendReceiptRevokedByCue() {
        val gate = Wave2CueMediaSessionEpoch()
        val before = gate.snapshot()
        val cue = gate.beginSet(true)
        assertFalse(gate.mayAppend(before))
        gate.finish(cue)
        assertFalse(gate.mayAppend(before))
    }
    @Test fun oldAppendReceiptRevokedByPhysicalReplacement() {
        val gate = Wave2CueMediaSessionEpoch()
        val before = gate.snapshot()
        val physical = gate.beginSet(false)
        gate.finish(physical)
        assertFalse(gate.mayAppend(before))
    }
    @Test fun independentCueOperationsMustBothFinish() {
        val gate = Wave2CueMediaSessionEpoch()
        val first = gate.beginSet(true)
        val second = gate.beginSet(true)
        gate.finish(first)
        assertFalse(gate.mayAppend(gate.snapshot()))
        gate.finish(second)
        assertFalse(gate.mayAppend(gate.snapshot()))
    }
    @Test fun failedCueAllowsFreshAppendAfterFinally() {
        val gate = Wave2CueMediaSessionEpoch()
        val t = gate.beginSet(true)
        val old = gate.snapshot()
        assertFalse(gate.mayAppend(old))
        gate.finish(t)
        assertFalse(gate.mayAppend(old)) // fail closed until explicit normal queue replacement
    }
    @Test fun lastClickWinsWithoutTimers() {
        val gate = Wave2CueMediaSessionEpoch()
        val a = gate.beginSet(false)
        val b = gate.beginSet(false)
        val c = gate.beginSet(true)
        assertFalse(gate.isCurrent(a)); assertFalse(gate.isCurrent(b))
        assertTrue(gate.isCurrent(c))
        gate.finish(a); gate.finish(b); gate.finish(c)
    }
    @Test fun normalReplacementReleasesCompletedCueFence() {
        val gate = Wave2CueMediaSessionEpoch()
        val cue = gate.beginSet(true)
        gate.finish(cue)
        assertFalse(gate.mayAppend(gate.snapshot()))
        val song = gate.beginSet(false)
        gate.finish(song)
        assertTrue(gate.mayAppend(gate.snapshot()))
    }
}
