package org.michimusic.mobile.sync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncWorkerSecurityTest {

    @Test
    fun workInputContainsNoSecretsTest() {
        val inputData = SyncWorker.buildInputData(
            baseUrl = "http://192.168.1.50:8080",
            deviceId = "dev_12345",
            alias = "Pixel 8",
            clientDeviceId = "michi_id_67890",
        )

        // Verify that no credentials, tokens or keys are present in WorkManager inputData
        assertNull("sessionToken must not be stored in WorkManager Data", inputData.getString("sessionToken"))
        assertNull("deviceToken must not be stored in WorkManager Data", inputData.getString("deviceToken"))
        assertNull("token must not be stored in WorkManager Data", inputData.getString("token"))
        assertNull("privateKey must not be stored in WorkManager Data", inputData.getString("privateKey"))
        assertNull("secret must not be stored in WorkManager Data", inputData.getString("secret"))

        val allKeys = inputData.keyValueMap.keys
        assertFalse("No key containing 'token' is allowed", allKeys.any { it.contains("token", ignoreCase = true) })
        assertFalse("No key containing 'secret' is allowed", allKeys.any { it.contains("secret", ignoreCase = true) })
    }

    @Test fun canonicalOriginMustMatchSchemeHostAndEffectivePort() {
        val registered = "https://music.local:8443"
        assertTrue(syncOriginAllowed(registered, "https://music.local:8443"))
        assertTrue(syncOriginAllowed("http://192.168.1.50:8080", "http://192.168.1.50:8080/"))
        assertTrue(syncOriginAllowed("https://music.local", "https://music.local:443"))
        assertFalse(syncOriginAllowed(registered, "http://music.local:8443"))
        assertFalse(syncOriginAllowed(registered, "https://music.local:9443"))
        assertFalse(syncOriginAllowed(registered, "http://127.0.0.1:8443"))
        assertFalse(syncOriginAllowed(registered, "http://localhost:8443"))
        assertFalse(syncOriginAllowed(registered, "https://other.local:8443"))
        assertFalse(syncOriginAllowed("not a url", "https://music.local:8443"))
        assertTrue(syncOriginAllowed("", "http://192.168.1.50:8080"))
    }
}
