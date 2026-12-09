package org.michimusic.player

import android.media.AudioDeviceInfo
import android.media.AudioRouting
import android.media.AudioTrack
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Real Android SDK signatures with mocked devices and AudioTrack instances.
 * R40's JVM-only AudioTrack(AudioDeviceInfo(id)) constructor and .callbacks
 * property exist only in private stubs and DO NOT compile with android.jar.
 * These tests intentionally run under Robolectric + MockK, already present
 * in player/build.gradle.kts. Their Android-runner status remains PENDING until
 * the full Gradle test task is actually executed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31])
class SignalTruthRouteObserverLifecycleTest {
    private class TrackFixture(
        val track: AudioTrack,
        val listeners: CopyOnWriteArrayList<AudioRouting.OnRoutingChangedListener>,
    ) {
        fun snapshotListeners(): List<AudioRouting.OnRoutingChangedListener> = listeners.toList()
        fun fireCallback(callback: AudioRouting.OnRoutingChangedListener) {
            callback.onRoutingChanged(track)
        }
    }

    private fun track(deviceId: Int): TrackFixture {
        val device = mockk<AudioDeviceInfo>()
        every { device.id } returns deviceId
        every { device.type } returns AudioDeviceInfo.TYPE_USB_DEVICE
        every { device.productName } returns "DAC $deviceId"
        every { device.sampleRates } returns intArrayOf(48000)
        every { device.channelCounts } returns intArrayOf(2)
        every { device.encodings } returns intArrayOf(2)

        val listeners = CopyOnWriteArrayList<AudioRouting.OnRoutingChangedListener>()
        val audioTrack = mockk<AudioTrack>(relaxed = true)
        every { audioTrack.playState } returns AudioTrack.PLAYSTATE_PLAYING
        every { audioTrack.routedDevice } returns device
        every { audioTrack.addOnRoutingChangedListener(any(), any()) } answers {
            listeners.add(firstArg())
            Unit
        }
        every { audioTrack.addOnRoutingChangedListener(any<AudioRouting.OnRoutingChangedListener>(), any()) } answers {
            listeners.add(firstArg())
            Unit
        }
        every { audioTrack.removeOnRoutingChangedListener(any()) } answers {
            listeners.remove(firstArg())
            Unit
        }
        return TrackFixture(audioTrack, listeners)
    }

    private fun awaitConfirmed(route: DefaultAudioRouteObserver) {
        val deadline = System.nanoTime() + 2_000_000_000L
        while (route.routeStatus.value !is AudioRouteStatus.Confirmed && System.nanoTime() < deadline) {
            Thread.sleep(5L)
        }
        assertTrue("Worker must publish current route", route.routeStatus.value is AudioRouteStatus.Confirmed)
    }

    @Test fun newGenerationReplacesCurrentTrack() {
        val route = DefaultAudioRouteObserver()
        val old = track(10)
        val newer = track(11)
        route.attachAudioTrack(old.track, 1L)
        route.attachAudioTrack(newer.track, 2L)
        assertSame(newer.track, route.activeObservedAudioTrack)
    }

    @Test fun lateOldGenerationCannotOverwritePhysicalRoute() {
        val route = DefaultAudioRouteObserver()
        val old = track(10)
        val newer = track(11)
        route.attachAudioTrack(newer.track, 2L)
        route.attachAudioTrack(old.track, 1L)
        assertSame(newer.track, route.activeObservedAudioTrack)
        assertEquals(0, old.listeners.size)
    }

    @Test fun duplicateSameTrackGenerationDoesNotRegisterSecondListener() {
        val route = DefaultAudioRouteObserver()
        val active = track(11)
        route.attachAudioTrack(active.track, 2L)
        route.attachAudioTrack(active.track, 2L)
        assertEquals(1, active.listeners.size)
    }

    @Test fun duplicateGenerationFromDifferentTrackCannotReplace() {
        val route = DefaultAudioRouteObserver()
        val first = track(11)
        val second = track(12)
        route.attachAudioTrack(first.track, 2L)
        route.attachAudioTrack(second.track, 2L)
        assertSame(first.track, route.activeObservedAudioTrack)
    }

    @Test fun oldQueuedRoutingCallbackDoesNotOverrideCurrentRoute() {
        val route = DefaultAudioRouteObserver()
        val old = track(10)
        val newer = track(11)
        route.attachAudioTrack(old.track, 1L)
        route.onPlaybackStateChanged(true)
        val staleCallback = old.snapshotListeners().single()
        route.attachAudioTrack(newer.track, 2L)
        route.onPlaybackStateChanged(true)
        awaitConfirmed(route)
        val before = route.routeStatus.value
        old.fireCallback(staleCallback)
        assertEquals(before, route.routeStatus.value)
        assertSame(newer.track, route.activeObservedAudioTrack)
    }

    @Test fun futureGenerationReleaseCannotDetachCurrent() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        route.attachAudioTrack(active.track, 2L)
        route.detachAudioTrack(active.track, 4L)
        assertSame(active.track, route.activeObservedAudioTrack)
    }

    @Test fun previousGenerationReleaseCannotDetachCurrent() {
        val route = DefaultAudioRouteObserver()
        val old = track(10)
        val active = track(11)
        route.attachAudioTrack(old.track, 1L)
        route.attachAudioTrack(active.track, 2L)
        route.detachAudioTrack(old.track, 1L)
        assertSame(active.track, route.activeObservedAudioTrack)
    }

    @Test fun currentReleaseRetainsLastObservedEvidenceNotConfirmation() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        route.onDeviceRequested(OutputDescriptor(10, "usb", 0))
        route.attachAudioTrack(active.track, 1L)
        route.onPlaybackStateChanged(true)
        awaitConfirmed(route)
        route.detachAudioTrack(active.track, 1L)
        assertTrue(route.routeStatus.value is AudioRouteStatus.LastObserved)
    }

    @Test fun newTrackCanStillAcquireCurrentObservedRoute() {
        val route = DefaultAudioRouteObserver()
        val old = track(10)
        val active = track(12)
        route.onDeviceRequested(OutputDescriptor(12, "usb", 0))
        route.attachAudioTrack(old.track, 1L)
        route.attachAudioTrack(active.track, 2L)
        route.onPlaybackStateChanged(true)
        awaitConfirmed(route)
        assertEquals(12, (route.routeStatus.value as AudioRouteStatus.Confirmed).device.androidDeviceId)
    }

    @Test fun slowBinderLookupCannotBlockPauseOrRepublishOldEvidence() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        val entered = java.util.concurrent.CountDownLatch(1)
        val unblock = java.util.concurrent.CountDownLatch(1)
        val exited = java.util.concurrent.CountDownLatch(1)
        val device = active.track.routedDevice
        every { active.track.routedDevice } answers {
            entered.countDown()
            try { unblock.await(5, java.util.concurrent.TimeUnit.SECONDS); device }
            finally { exited.countDown() }
        }
        route.onDeviceRequested(OutputDescriptor(10, "usb", 0))
        route.attachAudioTrack(active.track, 1L)
        route.onPlaybackStateChanged(true)
        try {
            assertTrue("Worker must enter lookup", entered.await(2, java.util.concurrent.TimeUnit.SECONDS))
            val paused = java.util.concurrent.CountDownLatch(1)
            val pauseThread = Thread { route.onPlaybackStateChanged(false); paused.countDown() }.apply { isDaemon=true; start() }
            assertTrue("Pause must not wait for Binder", paused.await(1, java.util.concurrent.TimeUnit.SECONDS))
            pauseThread.join(1_000L)
        } finally { unblock.countDown() }
        assertTrue(exited.await(2, java.util.concurrent.TimeUnit.SECONDS))
        // Queue a subsequent observation on the same process worker. Its success
        // establishes that the old blocked task finished before checking state.
        val next = DefaultAudioRouteObserver()
        next.attachAudioTrack(track(12).track, 2L)
        next.onPlaybackStateChanged(true)
        awaitConfirmed(next)
        assertTrue(route.routeStatus.value !is AudioRouteStatus.Confirmed)
        route.release(); next.release()
    }

    /** Thread failures must fail JUnit: uncaught worker exceptions were invisible to the old test. */
    private fun runConcurrent(first: () -> Unit, second: () -> Unit) {
        val ready = java.util.concurrent.CountDownLatch(1)
        val failures = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        fun worker(block: () -> Unit) = Thread {
            try {
                ready.await()
                block()
            } catch (failure: Throwable) {
                failures.add(failure)
            }
        }.apply { isDaemon = true }
        val a = worker(first)
        val b = worker(second)
        a.start(); b.start(); ready.countDown()
        a.join(5_000L); b.join(5_000L)
        assertTrue("La prueba de concurrencia no debe bloquearse", !a.isAlive && !b.isAlive)
        assertTrue("Errores de hilos concurrentes: $failures", failures.isEmpty())
    }

    @Test fun workerExceptionIsReportedToJUnit() {
        var detected = false
        try {
            runConcurrent({ error("fallo intencionado del hilo") }, {})
        } catch (_: AssertionError) {
            detected = true
        }
        assertTrue("Una excepción del hilo no puede producir PASS", detected)
    }

    @Test fun simultaneousProviderCallbacksAlwaysKeepNewestGeneration() {
        repeat(80) {
            val route = DefaultAudioRouteObserver()
            val first = track(10)
            val newest = track(11)
            runConcurrent(
                { route.attachAudioTrack(first.track, 100L) },
                { route.attachAudioTrack(newest.track, 101L) },
            )
            assertSame(newest.track, route.activeObservedAudioTrack)
        }
    }

    @Test fun concurrentOldReleaseCannotDisconnectNewTrack() {
        repeat(80) {
            val route = DefaultAudioRouteObserver()
            val old = track(10)
            val newest = track(11)
            route.attachAudioTrack(old.track, 100L)
            runConcurrent(
                { route.detachAudioTrack(old.track, 100L) },
                { route.attachAudioTrack(newest.track, 101L) },
            )
            assertSame(newest.track, route.activeObservedAudioTrack)
        }
    }

    @Test fun oldRendererPauseAndPlayCannotMutateNewObservation() {
        val route = DefaultAudioRouteObserver()
        val old = track(10).track
        val newest = track(11).track
        route.attachAudioTrack(old, 1L)
        route.onTrackPlaybackStateChanged(old, 1L, true)
        awaitConfirmed(route)
        val earlier = route.routeStatus.value
        route.attachAudioTrack(newest, 2L)
        route.onTrackPlaybackStateChanged(newest, 2L, true)
        awaitConfirmed(route)
        val current = route.routeStatus.value
        assertTrue(route.isCurrentRouteObservation(current, 2L))
        assertTrue(!route.isCurrentRouteObservation(earlier, 2L))
        assertTrue(!route.isCurrentRouteObservation(current, 1L))
        route.onTrackPlaybackStateChanged(old, 1L, false)
        route.onTrackPlaybackStateChanged(old, 1L, true)
        assertSame(current, route.routeStatus.value)
        route.onTrackPlaybackStateChanged(newest, 2L, false)
        assertTrue(!route.isCurrentRouteObservation(current, 2L))
        route.release()
    }

    @Test fun failureCannotBeReconfirmedByQueuedOldRouteCallback() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        route.attachAudioTrack(active.track, 1L)
        route.onTrackPlaybackStateChanged(active.track, 1L, true)
        awaitConfirmed(route)
        val current = route.routeStatus.value
        route.onRoutingFailed(10, RouteFailure.DISCONNECTED)
        assertTrue(!route.isCurrentRouteObservation(current, 1L))
        // A subsequent request is not a fresh renderer Play.
        route.onDeviceRequested(OutputDescriptor(11, "usb", 0))
        assertTrue(route.routeStatus.value is AudioRouteStatus.Requested)
        route.release()
    }

    @org.junit.Ignore("Robolectric SDK 36 runtime is not available in this environment")
    @Test @Config(sdk = [36]) fun multiRouteRevokesSingleDeviceAndCanRecover() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        val first = active.track.routedDevice!!
        val second = track(11).track.routedDevice!!
        every { active.track.routedDevices } returns listOf(first)
        route.attachAudioTrack(active.track, 1L)
        route.onTrackPlaybackStateChanged(active.track, 1L, true)
        try {
            awaitConfirmed(route)
            val old = route.routeStatus.value
            every { active.track.routedDevices } returns listOf(first, second)
            active.fireCallback(active.snapshotListeners().single())
            assertTrue(!route.isCurrentRouteObservation(old, 1L))
            awaitMultiRoute(route)
            assertTrue(!route.isCurrentRouteObservation(route.routeStatus.value, 1L))
            route.onTrackPlaybackStateChanged(active.track, 1L, false)
            assertTrue(!(route.routeStatus.value as AudioRouteStatus.Unknown).reason.contains("Multiruta"))
            every { active.track.routedDevices } returns listOf(second)
            route.onTrackPlaybackStateChanged(active.track, 1L, true)
            awaitConfirmed(route)
            assertEquals(11, (route.routeStatus.value as AudioRouteStatus.Confirmed).device.androidDeviceId)
        } finally { route.release() }
    }

    @org.junit.Ignore("Robolectric SDK 36 runtime is not available in this environment")
    @Test @Config(sdk = [36]) fun emptyApi36ListNeverFallsBackToLegacySingleDevice() {
        val route = DefaultAudioRouteObserver()
        val active = track(10)
        every { active.track.routedDevices } returns emptyList()
        route.attachAudioTrack(active.track, 1L)
        route.onTrackPlaybackStateChanged(active.track, 1L, true)
        try {
            val deadline = System.nanoTime() + 2_000_000_000L
            while (route.routeStatus.value !is AudioRouteStatus.Unknown && System.nanoTime() < deadline) Thread.sleep(5L)
            assertTrue(route.routeStatus.value is AudioRouteStatus.Unknown)
            assertTrue(!route.isCurrentRouteObservation(route.routeStatus.value, 1L))
        } finally { route.release() }
    }

    private fun awaitMultiRoute(route: DefaultAudioRouteObserver) {
        val deadline = System.nanoTime() + 2_000_000_000L
        while (System.nanoTime() < deadline) {
            val status = route.routeStatus.value
            if (status is AudioRouteStatus.Unknown && status.reason.contains("Multiruta")) return
            Thread.sleep(5L)
        }
        error("No se publicó multiruta")
    }
}
