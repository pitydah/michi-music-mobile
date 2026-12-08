package org.michimusic.mobile.ui.components

import android.view.MotionEvent
import android.view.Window
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class UI9NativeWindowCallbackTest {
    private val forwarded = mutableListOf<Int>()
    private var revoked = 0
    private val delegate = mockk<Window.Callback>(relaxed = true).also {
        every { it.dispatchTouchEvent(any()) } answers { forwarded.add(firstArg<MotionEvent>().actionMasked); true }
    }
    private val callback = UI9NativeWindowCallback(delegate) { revoked++ }
    private fun send(action: Int, count: Int = 1) {
        val properties = Array(count) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(count) { i -> MotionEvent.PointerCoords().apply { x = 10f + i; y = 20f; pressure = 1f; size = 1f } }
        val event = MotionEvent.obtain(1L, 2L, action, count, properties, coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        try { assertTrue(callback.dispatchTouchEvent(event)) } finally { event.recycle() }
    }
    @Test fun secondFingerProducesOneRealCancelAndNeverUp() {
        send(MotionEvent.ACTION_DOWN)
        send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2)
        send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2)
        send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL),forwarded)
        assertEquals(1,revoked)
        send(MotionEvent.ACTION_DOWN); send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP),forwarded)
    }
    @Test fun systemCancelPassesOnceAndFocusCancelPreventsNativeClick() {
        send(MotionEvent.ACTION_DOWN); send(MotionEvent.ACTION_CANCEL)
        send(MotionEvent.ACTION_UP)
        send(MotionEvent.ACTION_DOWN); callback.cancelActive(); callback.cancelActive(); send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_CANCEL,MotionEvent.ACTION_DOWN,MotionEvent.ACTION_CANCEL),forwarded)
        assertEquals(2,revoked)
    }
    @Test fun nativeScrollAndDetachedCallbackAreForwarded() {
        send(MotionEvent.ACTION_DOWN);send(MotionEvent.ACTION_MOVE);send(MotionEvent.ACTION_UP)
        callback.detach();send(MotionEvent.ACTION_DOWN);send(MotionEvent.ACTION_UP)
        assertEquals(listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_MOVE,MotionEvent.ACTION_UP,MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP),forwarded)
        assertEquals(0,revoked)
    }
}
