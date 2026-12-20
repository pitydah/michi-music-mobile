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
}
