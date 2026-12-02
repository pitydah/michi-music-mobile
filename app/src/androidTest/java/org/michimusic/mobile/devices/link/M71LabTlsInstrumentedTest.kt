package org.michimusic.mobile.devices.link

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.michimusic.link.LinkClient

/**
 * M71-05/M71-11 opt-in Android TLS check. It uses the production LinkClient
 * with the debug Network Security Config generated from `-PmichiLabCa`; no
 * custom trust manager and no hostname bypass. Run with:
 *
 * adb shell am instrument -w \
 *   -e michi071.lab.url https://10.0.2.2:19443 \
 *   -e class org.michimusic.mobile.devices.link.M71LabTlsInstrumentedTest \
 *   org.michimusic.mobile.debug.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class M71LabTlsInstrumentedTest {
    @Test
    fun productionClientTrustsOnlyTheConfiguredDebugCa() = runBlocking {
        val arguments = InstrumentationRegistry.getArguments()
        val url = arguments.getString("michi071.lab.url")
        val expectedCommit = arguments.getString("michi071.lab.commit")
        assumeTrue("michi071.lab.url not provided", !url.isNullOrBlank())
        val client = LinkClient(baseUrl = url!!)
        try {
            val info = client.getServerInfo().getOrThrow()
            if (!expectedCommit.isNullOrBlank()) {
                assertEquals(expectedCommit, info.commit)
            }
            assertTrue(info.tlsReady == true)
        } finally {
            client.close()
        }
    }
}
