package org.michimusic.mobile.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class QrScannerDeliveryTest {

    private class ManualExecutor : Executor {
        private val tasks = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) {
            tasks.addLast(command)
        }

        fun runAll() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }

        val pending: Int get() = tasks.size
    }

    @Test
    fun `a decoded payload is published on the main executor exactly once`() {
        val main = ManualExecutor()
        val delivered = mutableListOf<String>()
        val gate = QrScannerDelivery(main, onDeliver = { delivered += it })

        assertTrue(gate.offer("michi://pair?session=1"))
        assertEquals(emptyList<String>(), delivered)
        assertEquals(1, main.pending)

        main.runAll()
        assertEquals(listOf("michi://pair?session=1"), delivered)
        assertFalse(gate.offer("michi://pair?session=1"))
        assertEquals(0, main.pending)
    }

    @Test
    fun `duplicate frames from the analyzer publish only the first payload`() {
        val main = ManualExecutor()
        val delivered = mutableListOf<String>()
        val gate = QrScannerDelivery(main, onDeliver = { delivered += it })

        assertTrue(gate.offer("first"))
        assertFalse(gate.offer("second"))
        main.runAll()

        assertEquals(listOf("first"), delivered)
    }

    @Test
    fun `cancelling a queued delivery suppresses the payload`() {
        val main = ManualExecutor()
        val delivered = mutableListOf<String>()
        val gate = QrScannerDelivery(main, onDeliver = { delivered += it })

        assertTrue(gate.offer("late"))
        gate.cancel()
        main.runAll()

        assertEquals(emptyList<String>(), delivered)
        assertTrue(gate.isCancelled)
    }

    @Test
    fun `cancelled sessions reject every later frame`() {
        val main = ManualExecutor()
        val delivered = mutableListOf<String>()
        val gate = QrScannerDelivery(main, onDeliver = { delivered += it })

        gate.cancel()
        assertFalse(gate.offer("after-close"))
        main.runAll()

        assertEquals(emptyList<String>(), delivered)
    }

    @Test
    fun `release runs on the main executor before the payload callback`() {
        val main = ManualExecutor()
        val order = mutableListOf<String>()
        val gate = QrScannerDelivery(
            mainExecutor = main,
            beforeDeliver = { order += "release" },
            onDeliver = { order += "payload:$it" },
        )

        assertTrue(gate.offer("qr"))
        assertEquals(emptyList<String>(), order)
        main.runAll()

        assertEquals(listOf("release", "payload:qr"), order)
    }

    @Test
    fun `blank analyser output never owns delivery`() {
        val main = ManualExecutor()
        val delivered = mutableListOf<String>()
        val gate = QrScannerDelivery(main, onDeliver = { delivered += it })

        assertFalse(gate.offer(""))
        assertFalse(gate.offer("   "))
        main.runAll()

        assertEquals(emptyList<String>(), delivered)
    }
}
