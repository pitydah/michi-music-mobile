package org.michimusic.link

import android.content.Context
import android.net.nsd.NsdManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.net.nsd.NsdServiceInfo
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.michimusic.core.models.DiscoveredPeer

/**
 * MIM04-03 / MIM05-03: Android NSD/DNS-SD locator for `_michi-link._tcp`.
 *
 * mDNS is only a locator. Its TXT values are unauthenticated hints and are
 * NEVER treated as a Home/TLS authority or as permission to send a bearer.
 * Every start has an explicit generation; callbacks from an older generation,
 * including unregister callbacks, cannot finish a newer resolution.
 */
class MichiNsdDiscovery(
    context: Context?,
    nsdManagerOverride: NsdManager? = null,
    connectivityManagerOverride: android.net.ConnectivityManager? = null,
    handlerOverride: Handler? = null,
) {

    companion object {
        /** NsdManager expects the service type without the `.local.` suffix. */
        const val SERVICE_TYPE = "_michi-link._tcp."
        const val MAX_PEERS = 128
        const val MAX_RESOLVE_QUEUE = 32
        const val RESOLVE_TIMEOUT_MS = 5_000L
    }

    private data class PendingResolve(val info: NsdServiceInfo, val generation: Long)

    private val nsdManager: NsdManager? = nsdManagerOverride
        ?: context?.applicationContext?.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val connectivityManager: android.net.ConnectivityManager? =
        connectivityManagerOverride
            ?: context?.applicationContext?.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager
    @Volatile private var lastNetworkRestartMs = 0L
    private var networkCallbackRegistered = false
    private val networkCallback = object : android.net.ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: android.net.Network) {
            if (!running) return
            val now = System.currentTimeMillis()
            if (now - lastNetworkRestartMs < 2_000L) return
            lastNetworkRestartMs = now
            restart()
        }
    }

    private val _peers = MutableStateFlow<Map<String, DiscoveredPeer>>(emptyMap())
    val peers: StateFlow<Map<String, DiscoveredPeer>> = _peers.asStateFlow()

    private val _events = MutableSharedFlow<DiscoveryEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<DiscoveryEvent> = _events.asSharedFlow()

    private val resolveQueue = ArrayDeque<PendingResolve>()
    private val pendingByService = mutableMapOf<String, NsdServiceInfo>()
    private val serviceKey = mutableMapOf<String, String>()
    private val serviceInfoCallbacks = mutableMapOf<String, Pair<Long, NsdManager.ServiceInfoCallback>>()
    private val callbackExecutor = java.util.concurrent.Executor { it.run() }
    private val handler = handlerOverride ?: Handler(Looper.getMainLooper())
    private var resolveTimeout: Runnable? = null
    private var resolving = false
    @Volatile private var running = false
    @Volatile private var generation = 0L

    private var activeDiscoveryListener: NsdManager.DiscoveryListener? = null

    private fun discoveryListener(gen: Long): NsdManager.DiscoveryListener =
        object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (!running || gen != generation) return
                synchronized(resolveQueue) {
                    if (pendingByService.containsKey(serviceInfo.serviceName)) return
                    if (resolveQueue.size >= MAX_RESOLVE_QUEUE) return
                    pendingByService[serviceInfo.serviceName] = serviceInfo
                    resolveQueue.addLast(PendingResolve(serviceInfo, gen))
                }
                drainResolveQueue()
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                if (!running || gen != generation) return
                synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(serviceInfo.serviceName) }
                val key = synchronized(serviceKey) { serviceKey.remove(serviceInfo.serviceName) }
                    ?: serviceInfo.serviceName
                synchronized(resolveQueue) { pendingByService.remove(serviceInfo.serviceName) }
                val removed = _peers.value[key] ?: return
                _peers.value = _peers.value - key
                _events.tryEmit(DiscoveryEvent.PeerLost(peerKey = removed.deviceId.ifBlank { key }, alias = removed.alias))
            }

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (gen == generation) {
                    running = false
                    generation++
                }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                if (gen == generation) running = false
            }
        }

    fun start(): Boolean {
        val manager = nsdManager ?: return false
        if (running) return false
        running = true
        generation++
        if (!networkCallbackRegistered) {
            runCatching {
                connectivityManager?.registerDefaultNetworkCallback(networkCallback)
                networkCallbackRegistered = true
            }
        }
        val currentGeneration = generation
        val listener = discoveryListener(currentGeneration)
        activeDiscoveryListener = listener
        return runCatching {
            // The 3-arg overload is the stable discovery API across API 31..36.
            manager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
            true
        }.getOrElse {
            activeDiscoveryListener = null
            running = false
            generation++
            false
        }
    }

    fun stop(preservePeers: Boolean = false) {
        running = false
        generation++
        val callbacks = synchronized(serviceInfoCallbacks) {
            serviceInfoCallbacks.values.map { it.second }.also { serviceInfoCallbacks.clear() }
        }
        synchronized(resolveQueue) {
            resolveQueue.clear()
            pendingByService.clear()
            resolving = false
        }
        resolveTimeout?.let { handler.removeCallbacks(it) }
        resolveTimeout = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            unregisterServiceInfoCallbacks(callbacks)
        }
        val listener = activeDiscoveryListener
        activeDiscoveryListener = null
        listener?.let { runCatching { nsdManager?.stopServiceDiscovery(it) } }
        if (networkCallbackRegistered) {
            runCatching { connectivityManager?.unregisterNetworkCallback(networkCallback) }
            networkCallbackRegistered = false
        }
        if (!preservePeers) {
            _peers.value = emptyMap()
            synchronized(serviceKey) { serviceKey.clear() }
        }
    }

    @android.annotation.SuppressLint("NewApi")
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun unregisterServiceInfoCallbacks(callbacks: List<NsdManager.ServiceInfoCallback>) {
        callbacks.forEach { callback ->
            runCatching { nsdManager?.unregisterServiceInfoCallback(callback) }
        }
    }

    /** Network change recovery: stop, then start a clean discovery generation. */
    fun restart(): Boolean {
        stop(preservePeers = true)
        return start()
    }

    private fun drainResolveQueue() {
        val candidate: PendingResolve = synchronized(resolveQueue) {
            if (resolving) return
            val next = resolveQueue.removeFirstOrNull()
            if (next == null) {
                resolving = false
                return
            }
            resolving = true
            next
        }
        synchronized(resolveQueue) { pendingByService.remove(candidate.info.serviceName) }
        if (candidate.generation != generation || !running) {
            synchronized(resolveQueue) { resolving = false }
            drainResolveQueue()
            return
        }
        val manager = nsdManager
        if (manager == null) {
            finishResolve(candidate.generation)
            return
        }
        scheduleResolveTimeout(candidate.generation)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            resolveWithCallback(manager, candidate.info, candidate.generation)
        } else {
            val listener = object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) =
                    finishResolve(candidate.generation)

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    if (candidate.generation == generation && running) {
                        publish(serviceInfo, candidate.generation)
                    }
                    finishResolve(candidate.generation)
                }
            }
            runCatching { manager.resolveService(candidate.info, listener) }
                .onFailure { finishResolve(candidate.generation) }
        }
    }

    private fun scheduleResolveTimeout(gen: Long) {
        resolveTimeout?.let { handler.removeCallbacks(it) }
        val runnable = Runnable { finishResolve(gen) }
        resolveTimeout = runnable
        handler.postDelayed(runnable, RESOLVE_TIMEOUT_MS)
    }

    /** Complete exactly one resolution for the current generation. */
    private fun finishResolve(gen: Long) {
        if (gen != generation) return
        val shouldDrain = synchronized(resolveQueue) {
            if (!resolving) return
            resolving = false
            true
        }
        if (!shouldDrain) return
        resolveTimeout?.let { handler.removeCallbacks(it) }
        resolveTimeout = null
        drainResolveQueue()
    }

    @android.annotation.SuppressLint("NewApi")
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun resolveWithCallback(manager: NsdManager, info: NsdServiceInfo, gen: Long) {
        lateinit var callback: NsdManager.ServiceInfoCallback
        callback = object : NsdManager.ServiceInfoCallback {
            override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                if (gen == generation && running) publish(serviceInfo, gen)
                unregisterIfCurrent(info.serviceName, gen, manager, callback)
                finishResolve(gen)
            }

            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(info.serviceName) }
                finishResolve(gen)
            }

            override fun onServiceInfoCallbackUnregistered() {
                // A late unregister from generation N must not finish N+1.
                synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(info.serviceName) }
                finishResolve(gen)
            }

            override fun onServiceLost() {
                if (gen == generation) {
                    synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(info.serviceName) }
                }
                finishResolve(gen)
            }
        }
        synchronized(serviceInfoCallbacks) { serviceInfoCallbacks[info.serviceName] = gen to callback }
        runCatching { manager.registerServiceInfoCallback(info, callbackExecutor, callback) }
            .onFailure {
                synchronized(serviceInfoCallbacks) { serviceInfoCallbacks.remove(info.serviceName) }
                finishResolve(gen)
            }
    }

    @android.annotation.SuppressLint("NewApi")
    private fun unregisterIfCurrent(
        serviceName: String,
        gen: Long,
        manager: NsdManager,
        callback: NsdManager.ServiceInfoCallback,
    ) {
        val owned = synchronized(serviceInfoCallbacks) {
            val current = serviceInfoCallbacks[serviceName]
            if (current?.first == gen && current.second === callback) {
                serviceInfoCallbacks.remove(serviceName)
                true
            } else false
        }
        if (owned && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { manager.unregisterServiceInfoCallback(callback) }
        }
    }

    private fun publish(info: NsdServiceInfo, gen: Long) {
        if (gen != generation || !running) return
        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching { info.hostAddresses }.getOrNull().orEmpty()
        } else {
            emptyList()
        }
        val fallbackHost = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION") info.host?.hostAddress
        } else null
        val host = ((addresses.firstOrNull { it is java.net.Inet4Address } ?: addresses.firstOrNull())
            ?.hostAddress ?: fallbackHost) ?: return
        if (info.port !in 1..65535) return
        val txt = info.attributes.mapValues { (_, bytes) ->
            runCatching { bytes.toString(Charsets.UTF_8) }.getOrDefault("")
        }
        val peer = MichiNsdTxt.toPeer(
            instanceName = info.serviceName,
            host = host,
            port = info.port,
            txt = txt,
            nowMs = System.currentTimeMillis(),
        ) ?: return
        val key = peer.michiId.ifBlank { info.serviceName }
        if (key !in _peers.value && _peers.value.size >= MAX_PEERS) return
        synchronized(serviceKey) { serviceKey[info.serviceName] = key }
        val previous = _peers.value[key]
        _peers.value = _peers.value + (key to peer)
        if (previous == null) _events.tryEmit(DiscoveryEvent.PeerFound(peer))
    }
}

/** Pure TXT decoder; no Android type leaks into the contract. */
object MichiNsdTxt {
    /** R1.6: mDNS is public; any secret-bearing TXT key is a hostile record. */
    private val FORBIDDEN_KEYS = setOf(
        "token", "session_token", "claim_token", "password", "secret",
        "private_key", "pin", "authorization", "bearer",
    )

    fun toPeer(
        instanceName: String,
        host: String,
        port: Int,
        txt: Map<String, String>,
        nowMs: Long,
    ): DiscoveredPeer? {
        if (host.isBlank() || port !in 1..65535) return null
        if (txt.keys.any { it.lowercase() in FORBIDDEN_KEYS }) return null
        val service = txt["service"].orEmpty()
        val michiId = txt["michi_id"].orEmpty().takeIf { it.length == 43 }.orEmpty()
        val publicKey = txt["public_key"].orEmpty()
        val scheme = txt["identity_scheme"].orEmpty()
        val verifiedHint = scheme == "ed25519-blake3-v1" && michiId.isNotBlank() &&
            publicKey.isNotBlank() &&
            runCatching { org.michimusic.link.home.MichiIdentityHash.deriveMichiId(publicKey) }
                .getOrNull() == michiId
        val keyMismatch = michiId.isNotBlank() && publicKey.isNotBlank() && !verifiedHint
        val trust = when {
            scheme.isNotBlank() && scheme != "ed25519-blake3-v1" -> "UNTRUSTED"
            michiId.isBlank() -> "UNTRUSTED"
            keyMismatch -> "MDNS_MISMATCH"
            else -> "MDNS_HINT"
        }
        val roles = txt["roles"].orEmpty()
            .split(',', ' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return DiscoveredPeer(
            alias = txt["name"].orEmpty().ifBlank { instanceName },
            ip = host,
            port = port,
            deviceType = txt["device_type"].orEmpty()
                .ifBlank { txt["device"].orEmpty() }
                .ifBlank { service.ifBlank { "unknown" } },
            deviceId = txt["device_id"].orEmpty(),
            version = txt["version"].orEmpty().ifBlank { "1.0" },
            authRequired = txt["auth_strategy"].orEmpty() != "NONE",
            identityTrust = trust,
            michiId = michiId,
            service = service,
            roles = roles,
            advertisedFeatures = emptyMap(),
            michiHomeId = txt["michi_home_id"].orEmpty(),
            apiVersion = txt["api_version"].orEmpty(),
            discoverySource = "mdns",
            lastSeenMs = nowMs,
            transport = "http",
            tlsReady = txt["tls_ready"].equals("true", ignoreCase = true),
            tlsPort = txt["tls_port"]?.toIntOrNull()?.takeIf { it in 1..65535 },
            capabilitiesHint = txt["capabilities"].orEmpty()
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() },
            serverBootId = txt["server_boot_id"].orEmpty(),
            publicKeyHint = publicKey,
        )
    }

    fun endpointKey(host: String, port: Int): String = "$host:$port"
}
