package org.michimusic.mobile.navigation

import org.junit.Assert.*
import org.junit.Test

class UI9NavigationGuardTest {
    @Test fun staleOriginCannotPushOrPop() {
        val a = Any(); val b = Any()
        assertTrue(ui9NavigationAdmission(a, a, true))
        assertFalse(ui9NavigationAdmission(a, b, true))
        assertFalse(ui9NavigationAdmission(null, null, true))
    }

    @Test fun equalityOfRouteArgumentsDoesNotConferOwnership() {
        data class Entry(val route: String)
        val a = Entry("album/{albumId}"); val b = a.copy()
        assertEquals(a, b)
        assertFalse(ui9NavigationAdmission(a, b, true))
    }

    @Test fun pausedOrTransitioningEntryIsNotAdmitted() {
        val a = Any()
        assertFalse(ui9NavigationAdmission(a, a, false))
        assertTrue(ui9NavigationAdmission(a, a, true))
    }

    @Test fun ordinaryDepartureConsumesThePresentedRequestOnlyOnce() {
        val state = UI9HandoffDeparture<Any>(); val request = Any()
        assertNull(state.destinationChanged(false, request))
        assertNull(state.destinationChanged(true, request))
        assertSame(request, state.destinationChanged(false, request))
        assertNull(state.destinationChanged(false, request))
    }

    @Test fun departureCannotClearNewRequestEvenWithEqualContents() {
        data class Request(val id: String)
        val a = Request("same"); val b = a.copy()
        val state = UI9HandoffDeparture<Request>()
        state.destinationChanged(true, a)
        assertNull(state.destinationChanged(true, b))
        assertNull(state.destinationChanged(false, b))
        state.destinationChanged(true, b)
        assertSame(b, state.destinationChanged(false, b))
    }

    @Test fun reattachingAtEditorRetainsRequestUntilActualDeparture() {
        val request = Any()
        val recreated = UI9HandoffDeparture<Any>()
        assertNull(recreated.destinationChanged(true, request))
        assertNull(recreated.destinationChanged(true, request))
        assertSame(request, recreated.destinationChanged(false, request))
    }
}
