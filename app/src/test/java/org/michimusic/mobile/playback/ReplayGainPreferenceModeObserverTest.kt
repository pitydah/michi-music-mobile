package org.michimusic.mobile.playback

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.player.ReplayGainMode
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The saved preference must be observed live, not sampled once at composition. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class ReplayGainPreferenceModeObserverTest {
    private val context = RuntimeEnvironment.getApplication()
    private fun prefs() = context.getSharedPreferences("michi_settings", 0)

    @Before
    fun resetStorage() {
        prefs().edit().clear().commit()
    }

    @Test
    fun publishesTheStoredModeAndReactsToLaterPreferenceWrites() = runBlocking {
        prefs().edit().putString("replaygain_mode", "TRACK").commit()
        val observer = ReplayGainPreferenceModeObserver(context)

        assertEquals(ReplayGainMode.TRACK, withTimeout(5_000L) { observer.observe().first() })

        val updates = Channel<ReplayGainMode>(Channel.CONFLATED)
        val job = launch { observer.observe().collect { updates.send(it) } }
        try {
            assertEquals(ReplayGainMode.TRACK, withTimeout(5_000L) { updates.receive() })
            prefs().edit().putString("replaygain_mode", "ALBUM").commit()
            assertEquals(ReplayGainMode.ALBUM, withTimeout(5_000L) { updates.receive() })
            prefs().edit().putString("replaygain_mode", "invalid-mode").commit()
            assertEquals(ReplayGainMode.OFF, withTimeout(5_000L) { updates.receive() })
        } finally {
            job.cancel()
        }
    }
}
