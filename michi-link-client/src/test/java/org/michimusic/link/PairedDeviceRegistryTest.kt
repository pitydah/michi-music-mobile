package org.michimusic.link

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.michimusic.link.dto.PairingStrategy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PairedDeviceRegistryTest {

    private lateinit var context: Context
    private lateinit var legacyTokenStore: TokenStore
    private lateinit var prefs: FakeSharedPreferences
    private lateinit var registry: PairedDeviceRegistry

    @Before
    fun setup() {
        context = mockk(relaxed = true)
        legacyTokenStore = mockk(relaxed = true)
        prefs = FakeSharedPreferences()
        
        // Prevent auto-migration in standard tests
        prefs.edit().putBoolean("migrated_from_tokenstore", true).apply()
        
        registry = PairedDeviceRegistry(context, legacyTokenStore, prefs)
    }

    @Test
    fun `saveDevice saves a device correctly`() {
        val device = PairedDevice(
            deviceId = "dev_1",
            deviceName = "My Device",
            deviceToken = "token_abc",
            serverId = "srv_uuid_123",
            michiId = "michi_id_xyz",
            roles = listOf("audio_receiver"),
            features = listOf("session", "heartbeat")
        )
        registry.saveDevice(device)
        
        val retrieved = registry.getDevice("dev_1")
        assertNotNull(retrieved)
        assertEquals("My Device", retrieved?.deviceName)
        assertEquals("token_abc", retrieved?.deviceToken)
        assertEquals("srv_uuid_123", retrieved?.serverId)
        assertEquals("michi_id_xyz", retrieved?.michiId)
        assertEquals(listOf("audio_receiver"), retrieved?.roles)
        assertEquals(listOf("session", "heartbeat"), retrieved?.features)
    }

    @Test
    fun `saveDevice updates existing device`() {
        val device = PairedDevice(deviceId = "dev_1", deviceName = "Old", deviceToken = "token")
        registry.saveDevice(device)
        
        val updatedDevice = device.copy(deviceName = "New")
        registry.saveDevice(updatedDevice)
        
        val all = registry.getAllDevices()
        assertEquals(1, all.size)
        assertEquals("New", all[0].deviceName)
    }

    @Test
    fun `removeDevice removes the correct device`() {
        registry.saveDevice(PairedDevice(deviceId = "dev_1", deviceToken = "t1"))
        registry.saveDevice(PairedDevice(deviceId = "dev_2", deviceToken = "t2"))
        
        registry.removeDevice("dev_1")
        
        assertNull(registry.getDevice("dev_1"))
        assertNotNull(registry.getDevice("dev_2"))
    }

    @Test
    fun `clearAll removes all devices`() {
        registry.saveDevice(PairedDevice(deviceId = "dev_1", deviceToken = "t1"))
        registry.clearAll()
        assertEquals(0, registry.getAllDevices().size)
    }

    @Test
    fun `a failed commit is reported and never published`() {
        prefs.commitSucceeds = false

        val saved = registry.saveDevice(
            PairedDevice(deviceId = "dev_1", deviceToken = "token"),
        )

        assertFalse(saved)
        assertNull(prefs.getString("paired_devices", null))
        assertEquals(0, registry.getAllDevices().size)
    }

    @Test
    fun `saveDevice refuses to overwrite an unreadable registry`() {
        prefs.edit().putString("paired_devices", "{not-json").commit()

        val saved = registry.saveDevice(
            PairedDevice(deviceId = "dev_1", deviceToken = "token"),
        )

        assertFalse(saved)
        assertEquals("{not-json", prefs.getString("paired_devices", null))
    }

    @Test
    fun `migration preserves an unreadable registry instead of replacing it`() {
        val freshPrefs = FakeSharedPreferences()
        freshPrefs.edit().putString("paired_devices", "{not-json").commit()
        every { legacyTokenStore.getServerDeviceId() } returns "legacy_id"
        every { legacyTokenStore.getDeviceToken() } returns "legacy_token"

        val freshRegistry = PairedDeviceRegistry(context, legacyTokenStore, freshPrefs)

        assertNull(freshRegistry.getDevice("legacy_id"))
        assertEquals("{not-json", freshPrefs.getString("paired_devices", null))
        assertFalse(freshPrefs.getBoolean("migrated_from_tokenstore", false))
    }

    @Test
    fun `migrates from legacy TokenStore if not migrated yet`() {
        // Reset prefs for migration test
        prefs = FakeSharedPreferences()
        
        every { legacyTokenStore.getServerDeviceId() } returns "legacy_id"
        every { legacyTokenStore.getDeviceToken() } returns "legacy_token"
        every { legacyTokenStore.getServerName() } returns "Legacy Node"
        every { legacyTokenStore.getServerAlias() } returns null
        every { legacyTokenStore.getAuthStrategy() } returns PairingStrategy.LEGACY
        
        // The registry runs migration on init of securePrefs
        registry = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        
        val device = registry.getDevice("legacy_id")
        assertNotNull(device)
        assertEquals("legacy_token", device?.deviceToken)
        assertEquals("Legacy Node", device?.deviceName)
        assertEquals(true, prefs.getBoolean("migrated_from_tokenstore", false))
    }

    @Test
    fun `a corrupt registry is not reported as an empty registry`() {
        registry.saveDevice(PairedDevice(deviceId = "dev_1", deviceToken = "t1"))
        val confirmed = registry.getAllDevices()
        prefs.edit().putString("paired_devices", "{not-json").commit()

        val read = registry.refreshDevices()

        assertTrue(read is PairedDeviceRead.Corrupt)
        assertEquals(listOf("dev_1"), registry.getAllDevices().map { it.deviceId })
        assertEquals(confirmed, registry.getAllDevices())
        // KR-27: the historical snapshot remains visible but cannot authorize.
        assertNull(registry.getAuthorizedDevice("dev_1"))
        assertFalse(registry.saveDevice(PairedDevice(deviceId = "dev_2", deviceToken = "t2")))
        assertEquals("{not-json", prefs.getString("paired_devices", null))
    }

    @Test
    fun `concurrent saves through two instances keep both devices`() {
        val second = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val firstSave = executor.submit<Boolean> {
                start.await(5, TimeUnit.SECONDS)
                registry.saveDevice(PairedDevice(deviceId = "dev_a", deviceToken = "ta"))
            }
            val secondSave = executor.submit<Boolean> {
                start.await(5, TimeUnit.SECONDS)
                second.saveDevice(PairedDevice(deviceId = "dev_b", deviceToken = "tb"))
            }
            start.countDown()
            assertTrue(firstSave.get(5, TimeUnit.SECONDS))
            assertTrue(secondSave.get(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }

        val fresh = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        assertEquals(setOf("dev_a", "dev_b"), fresh.getAllDevices().map { it.deviceId }.toSet())
    }

    @Test
    fun `a failed durable commit never reports a successful pairing even if memory changed`() {
        val registry = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        prefs.mutateMemoryOnFailedCommit = true
        prefs.commitSucceeds = false

        assertFalse(registry.saveDevice(PairedDevice(deviceId = "dev_1", deviceToken = "not-durable")))
    }

    @Test
    fun `a late credential cannot overwrite a newer revision for the same server`() {
        val registry = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        val first = PairedDevice(deviceId = "dev_1", deviceToken = "first")
        assertTrue(registry.saveDevice(first))
        val observed = registry.getDevice("dev_1")!!.revision
        val second = PairedDevice(deviceId = "dev_1", deviceToken = "second")
        assertTrue(registry.saveDevice(second))
        val current = registry.getDevice("dev_1")!!

        assertFalse(
            registry.saveDeviceIfCurrent(
                PairedDevice(deviceId = "dev_1", deviceToken = "late"),
                expectedRevision = observed,
            ),
        )
        assertEquals("second", registry.getDevice("dev_1")!!.deviceToken)
        assertTrue(current.revision > observed)
    }

    @Test
    fun `a late confirmation cannot revive a revoked credential or create a duplicate`() {
        val registry = PairedDeviceRegistry(context, legacyTokenStore, prefs)
        assertTrue(registry.saveDevice(PairedDevice(deviceId = "dev_1", deviceToken = "revoked", isRevoked = true)))
        val revoked = registry.getDevice("dev_1")!!

        assertFalse(
            registry.saveDeviceIfCurrent(
                PairedDevice(deviceId = "dev_1", deviceToken = "late"),
                expectedRevision = revoked.revision,
            ),
        )
        assertFalse(
            registry.saveDeviceIfCurrent(
                PairedDevice(deviceId = "dev_1", deviceToken = "late-null"),
                expectedRevision = null,
            ),
        )
        assertEquals("revoked", registry.getDevice("dev_1")!!.deviceToken)
        assertEquals(1, registry.getAllDevices().size)
    }
}

class FakeSharedPreferences : SharedPreferences {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
    var commitSucceeds: Boolean = true
    // KR-26: real SharedPreferences may update the in-memory map even when the
    // durable commit reports failure. Model that separately from a clean failure.
    var mutateMemoryOnFailedCommit: Boolean = false

    override fun getAll(): MutableMap<String, *> = map

    override fun getString(key: String, defValue: String?): String? = map[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = map[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String, defValue: Int): Int = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = map.containsKey(key)
    
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

    override fun edit(): SharedPreferences.Editor = EditorImpl()

    inner class EditorImpl : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { changes[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply { changes[key] = values }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { changes[key] = value }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { changes[key] = value }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { changes[key] = value }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { changes[key] = value }
        override fun remove(key: String): SharedPreferences.Editor = apply { changes[key] = null }
        override fun clear(): SharedPreferences.Editor = apply { clear = true }

        override fun commit(): Boolean {
            if (!commitSucceeds) {
                if (mutateMemoryOnFailedCommit) apply()
                return false
            }
            apply()
            return true
        }

        override fun apply() {
            if (clear) map.clear()
            for ((k, v) in changes) {
                if (v == null) map.remove(k) else map[k] = v
            }
        }
    }
}
