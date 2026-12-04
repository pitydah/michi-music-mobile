package org.michimusic.mobile

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import org.michimusic.mobile.devices.aircat.AirCatHomeAuthorityProvider
import org.michimusic.mobile.devices.aircat.AirCatHomeEnrollmentStore
import org.michimusic.mobile.devices.aircat.HomeEndpointRebinder
import org.michimusic.mobile.playback.PlaybackSessionManager

/**
 * Resolves the graph started by [MichiApp], not a test-local Koin module.
 *
 * The endpoint-rebind certification is only meaningful if the production app
 * receives the same enrolled store through every trust interface.
 */
@RunWith(AndroidJUnit4::class)
class KoinProductionGraphInstrumentedTest {

    @Test
    fun productionGraphBindsTheRebinderToTheSameEnrolledStore() {
        val koin = GlobalContext.get()
        val store = koin.get<AirCatHomeEnrollmentStore>()
        val provider = koin.get<AirCatHomeAuthorityProvider>()
        val rebinder = koin.get<HomeEndpointRebinder>()

        assertSame("The Home trust provider must be the enrolled store", store, provider)
        assertSame("The endpoint rebinder must be the enrolled store", store, rebinder)

        val manager = koin.get<PlaybackSessionManager>()
        val field = PlaybackSessionManager::class.java
            .getDeclaredField("homeEndpointRebinder")
            .apply { isAccessible = true }
        assertSame(
            "PlaybackSessionManager must receive the production rebinder",
            store,
            field.get(manager),
        )
    }
}
