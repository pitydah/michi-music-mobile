package org.michimusic.mobile.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UI9RowGesturePolicyJitterTest {

    @Test
    fun subpixelLayoutJitterDoesNotRevokeValidTapWhileRealMoveDoes() {
        val policy = UI9RowGesturePolicy(initialIdentity = "track-1", initialEnabled = true, requireMeasuredHitbox = true)
        val initial = UI9Hitbox(10f, 100f, 300, 66)
        policy.updateHitbox(initial)
        policy.beginAt(50f, 20f)

        // <=0.5px subpixel rounding keeps gesture lease valid.
        assertFalse(policy.updateHitbox(UI9Hitbox(10.4f, 100.3f, 300, 66)))
        policy.releaseAt(50f, 20f)
        assertTrue(policy.admit("track-1"))

        // Real relocation (>0.5px, e.g. 2px shift or jump) still cancels the gesture.
        policy.reset()
        policy.beginAt(50f, 20f)
        assertTrue(policy.updateHitbox(UI9Hitbox(12.4f, 100.3f, 300, 66)))
        policy.releaseAt(50f, 20f)
        assertFalse(policy.admit("track-1"))
    }

    @Test
    fun cumulativeSubpixelDriftExceedingHalfPixelFromAnchorRevokesGesture() {
        val policy = UI9RowGesturePolicy(initialIdentity = "track-1", initialEnabled = true, requireMeasuredHitbox = true)
        policy.updateHitbox(UI9Hitbox(10.0f, 100.0f, 300, 66))
        policy.beginAt(50f, 20f)

        // First +0.3px step stays within 0.5px of anchor (10.0 -> 10.3).
        assertFalse(policy.updateHitbox(UI9Hitbox(10.3f, 100.0f, 300, 66)))
        // Second +0.3px step (10.3 -> 10.6) is only 0.3px from prev, but 0.6px from anchor -> MUST revoke!
        assertTrue(policy.updateHitbox(UI9Hitbox(10.6f, 100.0f, 300, 66)))
        policy.releaseAt(50f, 20f)
        assertFalse(policy.admit("track-1"))
    }
}
