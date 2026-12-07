package org.michimusic.link

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.michimusic.link.dto.PairingStrategy

@Serializable
data class PairedDevice(
    val deviceId: String = "",
    val deviceName: String = "",
    val serviceType: String = "",
    val deviceToken: String,
    val refreshToken: String = "",
    val permissions: List<String> = emptyList(),
    val roles: List<String> = emptyList(),
    val features: List<String> = emptyList(),
    val authStrategy: PairingStrategy = PairingStrategy.LEGACY,
    val tokenRefreshSupported: Boolean = false,
    val pairedAt: Long = System.currentTimeMillis(),
    val lastUrl: String = "",
    val serverId: String = "",
    val michiId: String = "",
    val publicKey: String = "",
    val identityScheme: String = "ed25519-blake3-v1",
    val remoteServerId: String = "",
    val remoteMichiId: String = "",
    val remotePublicKey: String = "",
    val pairedClientDeviceId: String = "",
    val isRevoked: Boolean = false,
    val featuresMap: Map<String, kotlinx.serialization.json.JsonElement> = emptyMap(),
) {
    val effectiveServerId: String get() = remoteServerId.ifEmpty { serverId.ifEmpty { deviceId } }
    val effectiveMichiId: String get() = remoteMichiId.ifEmpty { michiId }
    val effectivePublicKey: String get() = remotePublicKey.ifEmpty { publicKey }
    val effectiveClientDeviceId: String get() = pairedClientDeviceId
}

class PairedDeviceRegistry(
    private val context: Context,
    private val legacyTokenStore: TokenStore,
    private val injectedPrefs: SharedPreferences? = null,
) {

    companion object {
        private const val REGISTRY_PREFS_NAME = "michi_link_registry_secure"
        private const val DEVICES_KEY = "paired_devices"
        private const val MIGRATED_FROM_TOKENSTORE = "migrated_from_tokenstore"
    }

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * In-memory snapshot of the paired devices.
     *
     * Reading EncryptedSharedPreferences opens the keystore-backed file and decrypts
     * it, so it must never happen on the main thread while the app starts. This class
     * starts no work of its own: collectors of [observeDevices] decide when disk access
     * is acceptable and get the snapshot pushed to them. `null` means "not loaded
     * yet", which lets a caller hide an endpoint without ever authorising one.
     */
    private val _devices = MutableStateFlow<List<PairedDevice>?>(null)
    val devices: StateFlow<List<PairedDevice>?> = _devices.asStateFlow()

    /**
     * Cold flow with the current snapshot, kept current by the preference listener.
     *
     * Nothing runs until this flow is collected, so constructing the registry stays
     * free of threads, coroutines and disk access. Each write made through this class
     * publishes to [devices] directly, and writes from any other process arrive
     * through the listener, so a revoked device disappears on the next emission
     * instead of lingering in a stale cache.
     */
    fun observeDevices(): Flow<List<PairedDevice>> = callbackFlow {
        val prefs = securePrefs
        trySend(readDevices(prefs))
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == DEVICES_KEY) trySend(readDevices(prefs))
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private val securePrefs: SharedPreferences by lazy {
        injectedPrefs?.also { migrateFromLegacyIfNeeded(it) } ?: run {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                REGISTRY_PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            ).also { migrateFromLegacyIfNeeded(it) }
        }
    }

    private fun migrateFromLegacyIfNeeded(prefs: SharedPreferences) {
        if (prefs.getBoolean(MIGRATED_FROM_TOKENSTORE, false)) return

        // D07: never migrate over a registry that exists but cannot be read.
        // Overwriting it would destroy every device paired before the parse or
        // decryption failure. Migration is retried on the next process start.
        val existing = readDevicesResult(prefs).getOrElse { return }

        val legacyServerId = legacyTokenStore.getServerDeviceId() ?: legacyTokenStore.getServerId()
        val legacyToken = legacyTokenStore.getDeviceToken()

        if (!legacyServerId.isNullOrEmpty() && !legacyToken.isNullOrEmpty()) {
            val device = PairedDevice(
                deviceId = legacyServerId,
                deviceName = legacyTokenStore.getServerAlias() ?: legacyTokenStore.getServerName() ?: "Michi Node",
                serviceType = legacyTokenStore.getService() ?: "",
                deviceToken = legacyToken,
                refreshToken = legacyTokenStore.getRefreshToken() ?: "",
                permissions = legacyTokenStore.getPermissions(),
                roles = legacyTokenStore.getRoles(),
                features = legacyTokenStore.getFeatures(),
                authStrategy = legacyTokenStore.getAuthStrategy(),
                tokenRefreshSupported = legacyTokenStore.getTokenRefreshSupported(),
                pairedAt = legacyTokenStore.getPairedAt(),
                lastUrl = legacyTokenStore.getServerUrl() ?: ""
            )
            val current = existing.filter { it.deviceId != device.deviceId }.toMutableList()
            current.add(device)
            // publish = false on purpose: this runs inside the lazy `securePrefs`
            // initialiser, and comparing against that property here would re-enter it.
            if (!writeDevices(current, prefs, publish = false)) return
        }
        prefs.edit().putBoolean(MIGRATED_FROM_TOKENSTORE, true).commit()
    }

    private fun readDevices(prefs: SharedPreferences): List<PairedDevice> =
        readDevicesResult(prefs).getOrDefault(emptyList())

    /**
     * D07: distinguish an absent registry from one that exists but cannot be
     * parsed. Mutations must never replace an unreadable blob with a partial
     * list, because that would silently drop every other paired device.
     */
    private fun readDevicesResult(prefs: SharedPreferences): Result<List<PairedDevice>> {
        val devicesJson = prefs.getString(DEVICES_KEY, null) ?: return Result.success(emptyList())
        if (devicesJson.isBlank()) return Result.success(emptyList())
        return runCatching { json.decodeFromString<List<PairedDevice>>(devicesJson) }
    }

    private fun writeDevices(
        devices: List<PairedDevice>,
        prefs: SharedPreferences,
        publish: Boolean = true,
    ): Boolean {
        // D07: commit before publishing. `apply()` can be lost on process death
        // and reports no failure, which would let the UI claim a pairing whose
        // credential never reached disk.
        val committed = runCatching {
            prefs.edit().putString(DEVICES_KEY, json.encodeToString(devices)).commit()
        }.getOrDefault(false)
        if (committed && publish) _devices.value = devices
        return committed
    }

    /**
     * Synchronous read kept for callers that cannot suspend (pairing flows and the
     * registry's own tests). Returns the in-memory snapshot whenever it exists, so
     * the common path never touches disk; only the very first call before the
     * background load finishes can still block on the preferences file.
     */
    fun getAllDevices(): List<PairedDevice> {
        _devices.value?.let { return it }
        return runCatching { readDevices(securePrefs) }
            .onSuccess { _devices.value = it }
            .getOrDefault(emptyList())
    }

    fun getDevice(deviceId: String): PairedDevice? {
        return getAllDevices().find { 
            it.effectiveServerId == deviceId || it.deviceId == deviceId || (it.remoteMichiId.isNotEmpty() && it.remoteMichiId == deviceId)
        }
    }

    /**
     * D07: returns false when the registry could not be read or committed.
     * Callers must treat false as a persistence failure instead of assuming
     * the credential is durable.
     */
    fun saveDevice(device: PairedDevice, prefs: SharedPreferences = securePrefs): Boolean {
        val existing = readDevicesResult(prefs).getOrElse { return false }
        val targetKey = device.effectiveServerId
        val current = existing.filter {
            it.effectiveServerId != targetKey && it.deviceId != device.deviceId
        }.toMutableList()
        current.add(device)
        return writeDevices(current, prefs, publish = prefs === securePrefs)
    }

    fun removeDevice(deviceId: String): Boolean {
        val existing = readDevicesResult(securePrefs).getOrElse { return false }
        val current = existing.filter {
            it.effectiveServerId != deviceId && it.deviceId != deviceId && (it.remoteMichiId.isEmpty() || it.remoteMichiId != deviceId)
        }
        return writeDevices(current, securePrefs)
    }

    fun clearAll(): Boolean {
        val cleared = runCatching { securePrefs.edit().remove(DEVICES_KEY).commit() }
            .getOrDefault(false)
        if (cleared) _devices.value = emptyList()
        return cleared
    }
}
