package org.michimusic.mobile.ui.components

import org.junit.Assert.*
import org.junit.Test
import org.michimusic.mobile.playback.UI9ResultFeedback
import org.michimusic.player.AudioRouteStatus
import org.michimusic.player.OutputDescriptor
import org.michimusic.player.RouteFailure

class UI9RouteOutcomeTest {
    private val a = OutputDescriptor(1, "A", 3)
    private val b = OutputDescriptor(2, "B", 3)
    private val initial = AudioRouteStatus.Confirmed(a, 100)
    private val request = UI9PhysicalRouteAttempt(2, initial, 8L, 101L) {}
    @Test fun requestedAndDetectedAreNotConfirmation() {
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Requested(b), true, 8L))
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Detected(b), true, 8L))
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.LastObserved(b, 101), true, 8L))
    }
    @Test fun freshMatchingObservationIsRequired() {
        assertNull(ui9PhysicalRouteResult(request, 2, initial, true, 8L))
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Confirmed(b, 100), true, 8L))
        assertNull(ui9PhysicalRouteResult(request, 1, AudioRouteStatus.Confirmed(b, 101), true, 8L))
        assertEquals(UI9ResultFeedback.CONFIRMED, ui9PhysicalRouteResult(request, 2,
            AudioRouteStatus.Confirmed(b, 101), true, 8L)?.feedback)
    }
    @Test fun noOpDoesNotVibrate() {
        val existing = UI9PhysicalRouteAttempt(1, initial, 8L, 101L) {}
        assertNull(ui9PhysicalRouteResult(existing, 1, AudioRouteStatus.Confirmed(a, 101), true, 8L)?.feedback)
        val alreadyRouted = UI9PhysicalRouteAttempt(2, AudioRouteStatus.RoutedElsewhere(a, b, 100), 8L, 101L) {}
        assertNull(ui9PhysicalRouteResult(alreadyRouted, 2, AudioRouteStatus.Confirmed(b, 101), true, 8L)?.feedback)
    }
    @Test fun routedElsewhereAndFailureStayUncertain() {
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.RoutedElsewhere(b, a, 101), true, 8L)?.feedback)
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Failed(2, RouteFailure.ROUTING_REJECTED), true, 8L)?.feedback)
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Failed(1, RouteFailure.DISCONNECTED), true, 8L))
    }
    @Test fun staleEpochAndHostCannotConfirm() {
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Confirmed(b, 101), true, 9L)?.feedback)
        assertNull(ui9PhysicalRouteResult(request, 2, AudioRouteStatus.Confirmed(b, 101), false, 8L)?.feedback)
    }
    @Test fun callbackMessageDoesNotInventAudioConfirmation() {
        assertEquals("Controlando Host", ui9HandoffNotice(true, "Controlando Host"))
        assertEquals("Solicitud atendida; reproducción no confirmada", ui9HandoffNotice(true, ""))
        assertEquals("Traspaso no confirmado: Sin conexión", ui9HandoffNotice(false, "Sin conexión"))
    }
}
