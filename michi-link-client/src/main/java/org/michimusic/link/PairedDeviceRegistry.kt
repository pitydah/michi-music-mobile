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
import java.util.concurrent.atomic.AtomicLong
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
    // KR-25: monotonic per-server revision. A credential produced by an older
    // operation must not overwrite a newer one for the same server.
    val revision: Long = 0L,
) {
    val effectiveServerId: String get() = remoteServerId.ifEmpty { serverId.ifEmpty { deviceId } }
    val effectiveMichiId: String get() = remoteMichiId.ifEmpty { michiId }
    val effectivePublicKey: String get() = remotePublicKey.ifEmpty { publicKey }
    val effectiveClientDeviceId: String get() = pairedClientDeviceId
}

/** Whether the registry could be read, and what it contained. */
sealed interface PairedDeviceRead {
    data class Ready(val devices: List<PairedDevice>) : PairedDeviceRead
    data class Corrupt(val detail: String) : PairedDeviceRead
    data object Unavailable : PairedDeviceRead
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

        /**
         * All instances in this process share the same preferences file, so the
         * read-modify-write sequence must be serialized across instances, not
         * only within one object. Tests and instrumented labs do create extra
         * registry instances; without this lock their concurrent saves can lose
         * one another even though each individual commit succeeds.
         */
        private val mutationLock = Any()

        /** Bumped after every successful durable mutation (single-process model). */
        private val writeGeneration = AtomicLong(0L)
    }

    @Volatile private var seenGeneration = -1L
    private val _readState = MutableStateFlow<PairedDeviceRead?>(null)
    val readState: StateFlow<PairedDeviceRead?> = _readState.asStateFlow()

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
        when (val read = readDevicesState(prefs)) {
            is PairedDeviceRead.Ready -> {
                _readState.value = read
                trySend(read.devices)
            }
            // A corrupt or unreadable registry is not an empty registry. Keep
            // the last confirmed snapshot for observers instead of telling the
            // UI that no server is paired.
            is PairedDeviceRead.Corrupt,
            PairedDeviceRead.Unavailable -> _readState.value = read
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == DEVICES_KEY) {
                when (val read = readDevicesState(prefs)) {
                    is PairedDeviceRead.Ready -> {
                        _readState.value = read
                        trySend(read.devices)
                    }
                    is PairedDeviceRead.Corrupt,
                    PairedDeviceRead.Unavailable -> _readState.value = read
                }
            }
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

        synchronized(mutationLock) {
            if (prefs.getBoolean(MIGRATED_FROM_TOKENSTORE, false)) return
            // D07/KR-20: never migrate over a registry that exists but cannot be
            // read. Overwriting it would destroy every device paired before the
            // parse or decryption failure. Migration is retried on the next
            // process start.
            val existing = when (val read = readDevicesState(prefs)) {
                is PairedDeviceRead.Ready -> read.devices
                is PairedDeviceRead.Corrupt,
                PairedDeviceRead.Unavailable -> return
            }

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
    }

    /**
     * KR-20: keep absence, a valid empty registry, corruption and an
     * inaccessible store distinct. Never turn a failed read into `emptyList()`
     * at the caller.
     */
    private fun readDevicesState(prefs: SharedPreferences): PairedDeviceRead {
        val devicesJson = try {
            prefs.getString(DEVICES_KEY, null)
        } catch (error: Exception) {
            return PairedDeviceRead.Unavailable
        } ?: return PairedDeviceRead.Ready(emptyList())
        if (devicesJson.isBlank()) return PairedDeviceRead.Ready(emptyList())
        return try {
            PairedDeviceRead.Ready(json.decodeFromString<List<PairedDevice>>(devicesJson))
        } catch (error: Exception) {
            PairedDeviceRead.Corrupt(error.message ?: "registry JSON cannot be decoded")
        }
    }

    private fun writeDevices(
        devices: List<PairedDevice>,
        prefs: SharedPreferences,
        publish: Boolean = true,
    ): Boolean {
        // D07/KR-19: commit before publishing. `apply()` can be lost on process
        // death and reports no failure, which would let the UI claim a pairing
        // whose credential never reached disk. Callers hold [mutationLock] for
        // the surrounding read-modify-write sequence.
        val committed = runCatching {
            prefs.edit().putString(DEVICES_KEY, json.encodeToString(devices)).commit()
        }.getOrDefault(false)
        if (committed) {
            writeGeneration.incrementAndGet()
            seenGeneration = writeGeneration.get()
            if (publish) _devices.value = devices
        }
        return committed
    }

    /**
     * Forces a fresh read (for example after a suspected external corruption)
     * while preserving the last confirmed snapshot if the read fails.
     */
    fun refreshDevices(): PairedDeviceRead {
        val prefs = securePrefs
        val generation = writeGeneration.get()
        val read = readDevicesState(prefs)
        _readState.value = read
        if (read is PairedDeviceRead.Ready) {
            seenGeneration = generation
            _devices.value = read.devices
        }
        return read
    }

    /**
     * Synchronous read kept for callers that cannot suspend (pairing flows and the
     * registry's own tests). Returns the in-memory snapshot whenever it is
     * current, so the common path never touches disk; a failed read preserves
     * the last confirmed snapshot instead of pretending the registry is empty.
     */
    fun getAllDevices(): List<PairedDevice> {
        val prefs = securePrefs
        val generation = writeGeneration.get()
        val cached = _devices.value
        if (cached != null && seenGeneration == generation) return cached
        return when (val read = readDevicesState(prefs)) {
            is PairedDeviceRead.Ready -> {
                seenGeneration = generation
                _readState.value = read
                _devices.value = read.devices
                read.devices
            }
            is PairedDeviceRead.Corrupt,
            PairedDeviceRead.Unavailable -> {
                _readState.value = read
                cached ?: emptyList()
            }
        }
    }

    fun getDevice(deviceId: String): PairedDevice? {
        return getAllDevices().find { 
            it.effectiveServerId == deviceId || it.deviceId == deviceId || (it.remoteMichiId.isNotEmpty() && it.remoteMichiId == deviceId)
        }
    }

    /**
     * KR-27: authorization-critical lookup. A historical snapshot may still be
     * shown, but it must not authorize a new connection unless the durable
     * registry was read successfully and the matching credential is not revoked.
     */
    fun getAuthorizedDevice(deviceId: String): PairedDevice? {
        val read = refreshDevices()
        if (read !is PairedDeviceRead.Ready) return null
        return read.devices.find {
            !it.isRevoked &&
                (it.effectiveServerId == deviceId ||
                    it.deviceId == deviceId ||
                    (it.remoteMichiId.isNotEmpty() && it.remoteMichiId == deviceId))
        }
    }

    /**
     * D07: returns false when the registry could not be read or committed.
     * Callers must treat false as a persistence failure instead of assuming
     * the credential is durable.
     */
    fun saveDevice(device: PairedDevice, prefs: SharedPreferences = securePrefs): Boolean {
        synchronized(mutationLock) {
            val existing = when (val read = readDevicesState(prefs)) {
                is PairedDeviceRead.Ready -> read.devices
                is PairedDeviceRead.Corrupt,
                PairedDeviceRead.Unavailable -> return false
            }
            val targetKey = device.effectiveServerId
            val previous = existing.firstOrNull {
                it.effectiveServerId == targetKey || it.deviceId == device.deviceId
            }
            val current = existing.filter {
                it.effectiveServerId != targetKey && it.deviceId != device.deviceId
            }.toMutableList()
            current.add(device.copy(revision = (previous?.revision ?: 0L) + 1L))
            return writeDevices(current, prefs, publish = prefs === securePrefs)
        }
    }

    /**
     * KR-25: compare-and-set for a server-confirmed credential. [expectedRevision]
     * is the revision the operation observed before it started; null means it
     * observed no credential. A newer, different or revoked credential makes the
     * late result lose without overwriting it. A late result must never revive a
     * revoked identity.
     */
    fun saveDeviceIfCurrent(
        device: PairedDevice,
        expectedRevision: Long?,
        prefs: SharedPreferences = securePrefs,
    ): Boolean {
        synchronized(mutationLock) {
            val existing = when (val read = readDevicesState(prefs)) {
                is PairedDeviceRead.Ready -> read.devices
                is PairedDeviceRead.Corrupt,
                PairedDeviceRead.Unavailable -> return false
            }
            val targetKey = device.effectiveServerId
            val previous = existing.firstOrNull {
                it.effectiveServerId == targetKey || it.deviceId == device.deviceId
            }
            if (expectedRevision == null) {
                if (previous != null) return false
            } else if (previous == null ||
                previous.revision != expectedRevision ||
                previous.isRevoked
            ) {
                return false
            }
            val current = existing.filter {
                it.effectiveServerId != targetKey && it.deviceId != device.deviceId
            }.toMutableList()
            current.add(device.copy(revision = (previous?.revision ?: 0L) + 1L))
            return writeDevices(current, prefs, publish = prefs === securePrefs)
        }
    }

    fun removeDevice(deviceId: String): Boolean {
        synchronized(mutationLock) {
            val existing = when (val read = readDevicesState(securePrefs)) {
                is PairedDeviceRead.Ready -> read.devices
                is PairedDeviceRead.Corrupt,
                PairedDeviceRead.Unavailable -> return false
            }
            val current = existing.filter {
                it.effectiveServerId != deviceId && it.deviceId != deviceId && (it.remoteMichiId.isEmpty() || it.remoteMichiId != deviceId)
            }
            return writeDevices(current, securePrefs)
        }
    }

    fun clearAll(): Boolean {
        synchronized(mutationLock) {
            val cleared = runCatching { securePrefs.edit().remove(DEVICES_KEY).commit() }
                .getOrDefault(false)
            if (cleared) {
                writeGeneration.incrementAndGet()
                seenGeneration = writeGeneration.get()
                _devices.value = emptyList()
                _readState.value = PairedDeviceRead.Ready(emptyList())
            }
            return cleared
        }
    }
}
