package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test

class UI9RowGesturePolicyTest {
    @Test fun oldSemanticCallbackCannotBorrowLaterIdenticalRow() {
        val binding = UI9RowBinding(); val first = Any(); val changed = Any(); val returned = Any()
        binding.publish(first); assertTrue(binding.current(first))
        binding.publish(changed); binding.publish(returned)
        assertFalse(binding.current(first)); assertFalse(binding.current(changed)); assertTrue(binding.current(returned))
        binding.retire(); binding.publish(first); assertFalse(binding.current(first))
    }
    @Test fun exactReleaseAdmittedOnlyOnce() {
        val p = UI9RowGesturePolicy("a", true)
        p.begin(); assertFalse(p.admit()); p.release()
        assertTrue(p.admit()); assertFalse(p.admit())
        p.reset(); p.begin(); p.release(); assertTrue(p.admit())
    }
    @Test fun identityChangeDuringPressRejectsEvenAba() {
        val p = UI9RowGesturePolicy("a", true)
        p.begin(); assertTrue(p.update("b", true)); assertFalse(p.update("a", true))
        p.release(); assertFalse(p.admit()); p.reset(); assertTrue(p.admit())
    }
    @Test fun disablingAndReenablingCannotRecoverOldGesture() {
        val p = UI9RowGesturePolicy("a", true)
        p.begin(); assertTrue(p.update("a", false)); p.update("a", true)
        p.release(); assertFalse(p.admit())
    }
    @Test fun scrollOrSecondFingerCancelsUntilAllPointersUp() {
        val p = UI9RowGesturePolicy("a", true)
        p.begin(); assertTrue(p.invalidate()); assertFalse(p.invalidate())
        p.release(); assertFalse(p.admit()); p.reset()
        p.begin(); p.release(); assertTrue(p.admit())
    }
    @Test fun unchangedIdentityAllowsMetadataRecomposition() {
        val p = UI9RowGesturePolicy(listOf("id", "file", 2), true)
        p.begin(); assertFalse(p.update(listOf("id", "file", 2), true))
        p.release(); assertTrue(p.admit())
    }
    @Test fun semanticActionWithoutPointerUsesCurrentAvailability() {
        val p = UI9RowGesturePolicy("a", false)
        assertFalse(p.admit()); p.update("a", true); assertTrue(p.admit())
        p.begin(); p.invalidate(); p.reset(); assertTrue(p.admit())
    }
    @Test fun distinctOccurrencesCannotSubstituteAtSamePosition() {
        val p = UI9RowGesturePolicy(listOf("song", "entry-1"), true)
        p.begin(); p.update(listOf("song", "entry-2"), true); p.release(); assertFalse(p.admit())
    }
    @Test fun staleSemanticCallbackAndDisposedRowCannotDispatch() {
        val p = UI9RowGesturePolicy("a", true)
        p.update("b", true); assertFalse(p.admit("a")); assertTrue(p.admit("b"))
        p.retire(); assertFalse(p.admit("b")); p.begin(); p.release(); assertFalse(p.admit("b"))
    }
    @Test fun physicalLeaseNeedsMeasurementButSemanticActionDoesNot() {
        val p = UI9RowGesturePolicy("a", true, requireMeasuredHitbox = true)
        assertTrue(p.admit()); p.begin(); p.release(); assertFalse(p.admit()); p.reset()
        p.updateHitbox(UI9Hitbox(0f, 0f, 240, 64))
        p.begin(); p.release(); assertTrue(p.admit())
    }
    @Test fun boundsAbaNeverReauthorizesContact() {
        val p = UI9RowGesturePolicy("a", true, requireMeasuredHitbox = true)
        val a = UI9Hitbox(0f, 0f, 240, 64)
        p.updateHitbox(a); p.begin()
        assertTrue(p.updateHitbox(a.copy(x = 10f))); assertFalse(p.updateHitbox(a))
        p.release(); assertFalse(p.admit()); p.reset()
        p.begin(); p.release(); assertTrue(p.admit())
    }
    @Test fun repeatedSameBoundsDoNotCancel() {
        val p = UI9RowGesturePolicy("a", true, requireMeasuredHitbox = true)
        val a = UI9Hitbox(0f, 0f, 240, 64)
        p.updateHitbox(a); p.begin(); assertFalse(p.updateHitbox(a.copy()))
        p.release(); assertTrue(p.admit())
    }
    @Test fun resizedOrInvalidBoundsRevokeBeforeRelease() {
        val p = UI9RowGesturePolicy("a", true, requireMeasuredHitbox = true)
        val a = UI9Hitbox(0f, 0f, 240, 64)
        p.updateHitbox(a); p.begin(); assertTrue(p.updateHitbox(a.copy(width = 180)))
        p.release(); assertFalse(p.admit()); p.reset(); p.begin()
        assertTrue(p.updateHitbox(a.copy(x = Float.NaN))); p.release(); assertFalse(p.admit())
        p.reset(); p.begin(); p.release(); assertFalse(p.admit())
    }
    @Test fun physicalDownOutsideMeasuredHitboxCannotBorrowExpandedTarget() {
        val p = UI9RowGesturePolicy("menu", true, requireMeasuredHitbox = true)
        p.updateHitbox(UI9Hitbox(60f, 20f, 48, 48))
        for ((x,y) in listOf(-1f to 24f, 48f to 24f, 24f to 48f, Float.NaN to 1f)) {
            p.beginAt(x,y); p.releaseAt(24f,24f); assertFalse(p.admit()); p.reset()
        }
        assertTrue(p.admit()) // keyboard/accessibility
        p.beginAt(0f,0f); p.releaseAt(47f,47f); assertTrue(p.admit())
    }
    @Test fun releaseOutsideMeasuredHitboxIsRejectedEvenWithinTouchSlop() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        p.updateHitbox(UI9Hitbox(0f,0f,48,48))
        p.beginAt(47f,24f); p.releaseAt(48f,24f); assertFalse(p.admit()); p.reset()
        p.beginAt(24f,24f); p.releaseAt(24f,24f); assertTrue(p.admit())
    }
    private fun clippedGeometry(left: Float = 12f, right: Float = 48f) = UI9WindowGeometry(
        UI9WindowPoint(48f, 0f), UI9WindowPoint(0f, 48f), UI9WindowPoint(48f, 48f), left, 0f, right, 48f)
    @Test fun clippedContactCannotActivateEvenInsideLocalRect() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        p.updateHitbox(UI9Hitbox(0f, 0f, 48, 48, clippedGeometry()))
        p.beginAt(5f, 20f, UI9WindowPoint(5f, 20f)); p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f))
        assertFalse(p.admit()); p.reset()
        p.beginAt(20f, 20f, UI9WindowPoint(20f, 20f)); p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f))
        assertTrue(p.admit())
    }
    @Test fun clippedReleaseAndMissingProjectionReject() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        p.updateHitbox(UI9Hitbox(0f, 0f, 48, 48, clippedGeometry()))
        p.beginAt(20f, 20f, UI9WindowPoint(20f, 20f)); p.releaseAt(5f, 20f, UI9WindowPoint(5f, 20f))
        assertFalse(p.admit()); p.reset()
        p.beginAt(20f, 20f); p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f)); assertFalse(p.admit())
    }
    @Test fun transformAbaWithSameOriginAndSizeRevokesPhysicalLease() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        val a = UI9Hitbox(0f, 0f, 48, 48, clippedGeometry())
        p.updateHitbox(a); p.beginAt(20f, 20f, UI9WindowPoint(20f, 20f))
        assertTrue(p.updateHitbox(a.copy(window = a.window!!.copy(topRight = UI9WindowPoint(50f, 0f)))))
        assertFalse(p.updateHitbox(a)); p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f)); assertFalse(p.admit())
    }
    @Test fun fullyClippedOrInvalidGeometryCannotAuthorizePhysicalButSemanticRemains() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        for (window in listOf(clippedGeometry(48f, 48f), clippedGeometry().copy(bottomRight = UI9WindowPoint(Float.NaN, 48f)))) {
            p.updateHitbox(UI9Hitbox(0f, 0f, 48, 48, window)); p.beginAt(20f, 20f, UI9WindowPoint(20f, 20f))
            p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f)); assertFalse(p.admit()); p.reset()
        }
        assertTrue(p.admit())
    }
    @Test fun clipBoundaryAbaRevokesEvenIfPointerRemainsVisible() {
        val p = UI9RowGesturePolicy("row", true, requireMeasuredHitbox = true)
        val a = UI9Hitbox(0f, 0f, 48, 48, clippedGeometry())
        p.updateHitbox(a); p.beginAt(20f, 20f, UI9WindowPoint(20f, 20f))
        assertTrue(p.updateHitbox(a.copy(window = clippedGeometry(14f))))
        p.updateHitbox(a); p.releaseAt(20f, 20f, UI9WindowPoint(20f, 20f)); assertFalse(p.admit())
    }

}
