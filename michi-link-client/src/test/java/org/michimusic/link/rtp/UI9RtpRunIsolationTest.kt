package org.michimusic.link.rtp

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.michimusic.link.dto.ReceiverSessionEffectiveDto
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class UI9RtpRunIsolationTest {
    private fun format(port: Int) = ReceiverSessionEffectiveDto(streamPort = port,
        sampleRate = 8000, channels = 1, bitDepth = 16, packetMs = 10)

    @Test fun retiredPcmSinkCannotFeedReplacement() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sender = RtpAudioSender()
        try {
            sender.start("127.0.0.1", format(10001), scope)
            val old = sender.capturePcmSink()
            sender.start("127.0.0.1", format(10002), scope)
            old(ByteArray(160))
            assertEquals(0L, sender.getMetrics().pcmBytesReceived)
            sender.capturePcmSink()(ByteArray(160))
            assertEquals(160L, sender.getMetrics().pcmBytesReceived)
        } finally { sender.stop(); scope.cancel() }
    }

    @Test fun retiredSocketFailureCannotBeDeliveredToReplacement() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val newSent = CountDownLatch(1)
        val errors = AtomicInteger()
        val calls = AtomicInteger()
        val oldSocket = object : DatagramSocket() {
            override fun send(p: DatagramPacket) {
                entered.countDown()
                try {
                    check(release.await(3, TimeUnit.SECONDS))
                    throw SocketException("retired socket")
                } finally { finished.countDown() }
            }
        }
        val newSocket = object : DatagramSocket() {
            override fun send(p: DatagramPacket) {
                check(p.port == 10002)
                newSent.countDown()
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sender = RtpAudioSender { if (calls.getAndIncrement() == 0) oldSocket else newSocket }
        try {
            sender.onError = { errors.incrementAndGet() }
            sender.start("127.0.0.1", format(10001), scope)
            sender.capturePcmSink()(ByteArray(160))
            assertTrue(entered.await(3, TimeUnit.SECONDS))
            sender.onError = { errors.incrementAndGet() }
            sender.start("127.0.0.1", format(10002), scope)
            release.countDown()
            assertTrue(finished.await(3, TimeUnit.SECONDS))
            sender.capturePcmSink()(ByteArray(160))
            assertTrue(newSent.await(3, TimeUnit.SECONDS))
            // Old failure must neither increment the new run's counters nor invoke its callback.
            assertEquals(0L, sender.getMetrics().socketErrors)
            assertEquals(0, errors.get())
        } finally { release.countDown(); sender.stop(); scope.cancel(); oldSocket.close(); newSocket.close() }
    }
    @Test fun currentFailureStillSignalsAndStopsAdmission() {
        val error = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val sender = RtpAudioSender { object : DatagramSocket() {
            override fun send(p: DatagramPacket) { throw SocketException("current socket") }
        } }
        try {
            sender.onError = { error.countDown() }
            sender.start("127.0.0.1", format(10001), scope)
            val sink = sender.capturePcmSink()
            sink(ByteArray(160))
            assertTrue(error.await(3, TimeUnit.SECONDS))
            assertFalse(sender.isActive)
            assertEquals(1L, sender.getMetrics().socketErrors)
            sink(ByteArray(160))
            assertEquals(160L, sender.getMetrics().pcmBytesReceived)
        } finally { sender.stop(); scope.cancel() }
    }

}
