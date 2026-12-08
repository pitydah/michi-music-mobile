package org.michimusic.mobile.navigation

import org.junit.Assert.*
import org.junit.Test

class UI9PlayerNavigationTest {
    @Test fun duplicateOrStaleEntryCannotPushAnotherPlayer() {
        val origin = Any()
        assertTrue(ui9MayOpenNowPlaying(origin, origin, "library", true))
        assertFalse(ui9MayOpenNowPlaying(origin, Any(), "nowplaying", true))
        assertFalse(ui9MayOpenNowPlaying(origin, Any(), "library", true))
        assertFalse(ui9MayOpenNowPlaying(null, null, "home", true))
    }

    @Test fun immersiveAndEmptyRoutesDoNotAuthorizeChromeActions() {
        val entry = Any()
        for (route in listOf("nowplaying", "metadata-editor", "sync_wizard/receiver")) {
            assertFalse(ui9MayOpenNowPlaying(entry, entry, route, true))
        }
        assertFalse(ui9MayOpenNowPlaying(entry, entry, "home", false))
        assertFalse(ui9MayOpenNowPlaying(entry, entry, null, true))
        assertTrue(ui9MayOpenNowPlaying(entry, entry, "settings/privacy", true))
    }
}
