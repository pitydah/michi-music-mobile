package org.michimusic.mobile.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.michimusic.mobile.playback.UI9TransportAction
import org.michimusic.mobile.playback.UI9VisualNoticeEvent
import org.michimusic.mobile.playback.UI9VisualNoticeKind

class MpxNoticeDeliveryTest {
    private fun event(key: String, kind: UI9VisualNoticeKind = UI9VisualNoticeKind.UNVERIFIED_NEXT) =
        UI9VisualNoticeEvent(key, sessionOwner = 1L, epoch = 1L, endpointId = "local", kind = kind,
            action = UI9TransportAction.NEXT, sequence = 1L)

    @Test fun deliveryIsSingleUseAndDeduplicatedAcrossRecomposition() {
        val c = MpxTransientNoticeController()
        val a = event("a")
        assertTrue(c.offer(a, eligible = true, channelAvailable = true))
        assertSame(a, c.current)
        assertFalse(c.offer(a, eligible = true, channelAvailable = true))
        c.dismiss("a")
        assertNull(c.current)
        // Recomposition/re-entry cannot replay the same consumed event.
        assertFalse(c.offer(a, eligible = true, channelAvailable = true))
    }

    @Test fun occupiedChannelOrIneligibleActivationDoesNotQueueLaterDelivery() {
        val c = MpxTransientNoticeController()
        val a = event("a")
        assertFalse(c.offer(a, eligible = true, channelAvailable = false))
        assertNull(c.current)
        assertFalse(c.offer(a, eligible = true, channelAvailable = true))
        assertNull(c.current)
        assertFalse(c.offer(a, eligible = false, channelAvailable = true))
        val b = event("b")
        assertTrue(c.offer(b, eligible = true, channelAvailable = true))
        c.clearActivation()
        assertNull(c.current)
        assertFalse(c.offer(b, eligible = true, channelAvailable = true))
    }

    @Test fun oldDismissalCannotClearNewerEvent() {
        val c = MpxTransientNoticeController()
        val a = event("a")
        val b = event("b", UI9VisualNoticeKind.REJECTED_NEXT)
        assertTrue(c.offer(a, true, true))
        assertTrue(c.offer(b, true, true))
        c.dismiss("a")
        assertSame(b, c.current)
        c.dismiss("b")
        assertNull(c.current)
    }

    @Test fun routesWithCompetingScreenSnackbarHostsSuppressOnlyTransientDelivery() {
        assertTrue(mpxRouteHasCompetingSnackbarHost("home"))
        assertTrue(mpxRouteHasCompetingSnackbarHost("devices"))
        assertTrue(mpxRouteHasCompetingSnackbarHost("playlist/{playlistId}"))
        assertTrue(mpxRouteHasCompetingSnackbarHost("playlist/42"))
        assertFalse(mpxRouteHasCompetingSnackbarHost("playlist"))
        assertFalse(mpxRouteHasCompetingSnackbarHost("library"))
        assertFalse(mpxRouteHasCompetingSnackbarHost("search"))
        assertFalse(mpxRouteHasCompetingSnackbarHost("nowplaying"))
    }

}
