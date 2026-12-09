package org.michimusic.mobile.devices.link

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import org.michimusic.link.LinkDiscovery

/**
 * One foreground Michi Devices discovery session.
 *
 * MIM05-01: the visible "searching" phase is a bounded bootstrap, but the
 * multicast/mDNS reception remains active while the Devices surface is alive.
 * A server started after the bootstrap must still be discovered; only leaving
 * the surface stops the socket/NSD/lock.
 *
 * A known peer is never a trusted grant.
 */
internal class LinkDiscoveryCoordinator(
    private val linkDiscovery: LinkDiscovery,
    private val scope: CoroutineScope,
    private val onWindowFinished: () -> Unit,
    // A68-08: teardown must not borrow the caller's scope. The Devices screen cancels
    // its scope when the ViewModel dies, and a cancelled scope drops the very job that
    // would release the multicast socket and lock — the session would end with the radio
    // still listening. This scope owns teardown only, and close() shuts it down.
    teardownContext: CoroutineContext = Dispatchers.IO,
    // MIM04-03: mDNS shares the same foreground session; it is a locator only.
    private val nsdDiscovery: org.michimusic.link.MichiNsdDiscovery? = null,
) {
    private companion object {
        /** Visible bootstrap only; does not bound continuous reception. */
        const val DISCOVERY_BOOTSTRAP_MS = 10_000L
    }

    private val _isActive = MutableStateFlow(false)
    /** Visible searching indicator (bootstrap), not the lifetime of reception. */
    val isActive: StateFlow<Boolean> = _isActive.asStateFlow()

    private val _isReceiving = MutableStateFlow(false)
    /** Continuous presence reception while Michi Devices is visible. */
    val isReceiving: StateFlow<Boolean> = _isReceiving.asStateFlow()

    /** Discovery session generation; endpoint evidence is never reused across it. */
    val discoveryGeneration: Long get() = epoch

    private val teardownScope = CoroutineScope(SupervisorJob() + teardownContext)
    private val closeMutex = Mutex()
    private var scanJob: Job? = null
    private var bootstrapJob: Job? = null
    private var stopJob: Job? = null
    @Volatile private var epoch = 0L
    private var retainResultsOnStop = false
    private var closed = false

    /**
     * Start (or visibly refresh) a discovery session. A second call while the
     * socket is already receiving only restarts the visible bootstrap; it never
     * creates a duplicate listener.
     */
    @Synchronized
    fun start(): Boolean {
        if (closed) return false
        if (scanJob?.isActive == true) {
            beginBootstrap(epoch)
            // R1.7 fast path: manual refresh wakes a late server's signed
            // announcement without opening a second listener.
            scope.launch { linkDiscovery.requestImmediateAnnounce() }
            return true
        }
        val generation = ++epoch
        val pendingStop = stopJob
        retainResultsOnStop = false
        nsdDiscovery?.start()
        scanJob = scope.launch {
            try {
                pendingStop?.join()
                if (generation != epoch || closed) return@launch
                _isReceiving.value = true
                linkDiscovery.start()
            } finally {
                // A62: a timeout, screen close, ViewModel cancellation or fast
                // stop/start must all release the multicast socket/lock. The
                // cancelled screen scope cannot be relied on to launch cleanup.
                withContext(NonCancellable) {
                    closeMutex.withLock {
                        nsdDiscovery?.stop(preservePeers = retainResultsOnStop && generation != epoch)
                        linkDiscovery.stop(preservePeers = retainResultsOnStop && generation != epoch)
                    }
                }
                _isReceiving.value = false
                if (generation == epoch) {
                    _isActive.value = false
                    scanJob = null
                    // A cancelled ViewModel scope must not be asked to launch
                    // another callback into itself: that dispatches cancellation
                    // onto a Main dispatcher that tests have already reset.
                    if (scope.isActive) onWindowFinished()
                }
            }
        }
        beginBootstrap(generation)
        return true
    }

    private fun beginBootstrap(generation: Long) {
        bootstrapJob?.cancel()
        _isActive.value = true
        bootstrapJob = scope.launch {
            delay(DISCOVERY_BOOTSTRAP_MS)
            if (generation != epoch || closed) return@launch
            _isActive.value = false
            // The visible bootstrap is not the end of the receiver. Only the
            // scan's own finally reports a finished session.
        }
    }

    /** Stop the visible spinner and the receiver; teardown is idempotent. */
    @Synchronized
    fun stop(preserveResults: Boolean = false) {
        if (closed && stopJob != null) return
        ++epoch
        retainResultsOnStop = preserveResults
        _isActive.value = false
        bootstrapJob?.cancel()
        bootstrapJob = null
        val running = scanJob
        val previousStop = stopJob
        // A coroutine that was cancelled before its dispatcher ever ran it completes only
        // when something else completes it, so joining that one would wedge the teardown
        // that exists to release the socket. Only wait for a scan that actually started.
        val runningWasStarted = running?.isActive == true
        running?.cancel()
        _isReceiving.value = false
        stopJob = teardownScope.launch {
            try {
                previousStop?.join()
                if (runningWasStarted) running?.join()
            } finally {
                // This is a second idempotent guard for a scan that never
                // started; an active scan also cleans itself in its finally.
                withContext(NonCancellable) {
                    closeMutex.withLock {
                        nsdDiscovery?.stop(preservePeers = preserveResults)
                        linkDiscovery.stop(preservePeers = preserveResults)
                    }
                }
            }
        }
    }

    /** No cancellation of stopJob: that would discard an in-flight teardown. */
    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        stop(preserveResults = false)
        val finishing = stopJob
        // Cancel the teardown scope only after the release it owns has finished; doing
        // it first would discard the cleanup that close() exists to guarantee.
        teardownScope.launch {
            finishing?.join()
            teardownScope.cancel()
        }
    }
}
