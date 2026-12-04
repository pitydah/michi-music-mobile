package org.michimusic.player.wave2

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * R1: transactional orchestration CONTRACT. No native USB driver or Android player is bound.
 * The port MUST run side effects on its owner's playback thread, not the Compose thread.
 * In particular, prepare() cannot prompt the user or start audio, and rollback() cannot autoplay.
 */
interface Wave2BackendSwitchPort {
    fun activeBackend(): AudioBackend
    fun snapshot(): Wave2PlaybackSnapshot
    suspend fun prepareSilent(target: AudioBackend, before: Wave2PlaybackSnapshot): Boolean
    suspend fun switchPrepared(target: AudioBackend, before: Wave2PlaybackSnapshot)
    fun observedBackend(): AudioBackend?
    suspend fun rollbackSilent(previous: AudioBackend, before: Wave2PlaybackSnapshot): Boolean
    suspend fun enterSafePaused(before: Wave2PlaybackSnapshot)
}

enum class Wave2BackendPhase {
    IDLE, REJECTED, PREPARING, HANDOFF, VERIFYING, ACTIVE, ROLLBACK, SAFE_PAUSED,
}

data class Wave2BackendTransitionState(
    val phase: Wave2BackendPhase = Wave2BackendPhase.IDLE,
    val requestId: Long = 0L,
    val requested: AudioBackend? = null,
    val effective: AudioBackend? = null,
    val reason: BackendDecisionReason? = null,
    /** Never equate a successfully observed backend to verified bit-perfect PCM. */
    val bitPerfectVerified: Boolean = false,
    val message: String? = null,
)

/**
 * Single-writer transition coordinator. All side effects are inside a coroutine Mutex.
 * A port is mandatory; if no real backend adapter exists, do NOT instantiate the
 * coordinator with a fake port in production just to make a UI selector appear active.
 */
class Wave2BackendCoordinator(private val port: Wave2BackendSwitchPort) {
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(Wave2BackendTransitionState())
    val state: StateFlow<Wave2BackendTransitionState> = mutableState.asStateFlow()
    private var nextRequestId = 0L

    suspend fun select(
        preference: BackendPreference,
        context: BackendSelectionContext,
        positionToleranceMs: Long = 400L,
        elapsedAudibleMs: Long = 0L,
    ): Wave2BackendTransitionState = mutex.withLock {
        require(positionToleranceMs >= 0 && elapsedAudibleMs >= 0)
        val id = ++nextRequestId
        val decision = Wave2BackendSelectionPolicy.decide(preference, context)
        if (!decision.accepted) {
            return@withLock publish(Wave2BackendTransitionState(
                phase = Wave2BackendPhase.REJECTED, requestId = id,
                effective = port.observedBackend(), reason = decision.reason,
                message = "Backend request rejected without touching playback",
            ))
        }
        val target = requireNotNull(decision.target)
        val previous = port.activeBackend()
        val before = port.snapshot()
        if (target == previous && port.observedBackend() == target) {
            return@withLock publish(Wave2BackendTransitionState(
                phase = Wave2BackendPhase.ACTIVE, requestId = id, requested = target,
                effective = target, reason = decision.reason,
                message = "Already active; no playback reconfiguration",
            ))
        }
        publish(Wave2BackendTransitionState(
            phase = Wave2BackendPhase.PREPARING, requestId = id, requested = target,
            effective = port.observedBackend(), reason = decision.reason,
        ))
        try {
            if (!port.prepareSilent(target, before)) {
                // An unsuccessful prepare MUST leave the previous engine untouched.
                return@withLock publish(Wave2BackendTransitionState(
                    phase = Wave2BackendPhase.REJECTED, requestId = id, requested = target,
                    effective = port.observedBackend(), reason = decision.reason,
                    message = "Silent prepare failed; original backend retained",
                ))
            }
            publish(state.value.copy(phase = Wave2BackendPhase.HANDOFF))
            port.switchPrepared(target, before)
            publish(state.value.copy(phase = Wave2BackendPhase.VERIFYING))
            val after = port.snapshot()
            val violations = Wave2TransitionInvariants.violationsWithElapsed(
                before = before, after = after,
                elapsedAudibleMs = elapsedAudibleMs, positionToleranceMs = positionToleranceMs,
            )
            check(port.observedBackend() == target && violations.isEmpty()) {
                "Backend observation or transport invariant failed: $violations"
            }
            publish(Wave2BackendTransitionState(
                phase = Wave2BackendPhase.ACTIVE, requestId = id,
                requested = target, effective = target, reason = decision.reason,
            ))
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { recover(id, target, previous, before, decision.reason) }
            throw cancelled
        } catch (failure: Exception) {
            recover(id, target, previous, before, decision.reason, failure.message)
        }
    }

    /** Rollback is authoritative only if the old backend is observed again. */
    private suspend fun recover(
        id: Long,
        requested: AudioBackend,
        previous: AudioBackend,
        before: Wave2PlaybackSnapshot,
        reason: BackendDecisionReason,
        cause: String? = null,
    ): Wave2BackendTransitionState {
        publish(state.value.copy(phase = Wave2BackendPhase.ROLLBACK, message = cause))
        val rolledBack = try { port.rollbackSilent(previous, before) } catch (_: Exception) { false }
        val restoredTransport = if (rolledBack) try {
            Wave2TransitionInvariants.violationsWithElapsed(
                before, port.snapshot(), elapsedAudibleMs = 0L, positionToleranceMs = 400L,
            ).isEmpty()
        } catch (_: Exception) { false } else false
        if (rolledBack && port.observedBackend() == previous && restoredTransport) {
            return publish(Wave2BackendTransitionState(
                phase = Wave2BackendPhase.ROLLBACK, requestId = id,
                requested = requested, effective = previous, reason = reason,
                message = "Restored previous backend; ${cause ?: "handoff cancelled"}",
            ))
        }
        try { port.enterSafePaused(before) } catch (_: Exception) { /* never claim output recovery */ }
        return publish(Wave2BackendTransitionState(
            phase = Wave2BackendPhase.SAFE_PAUSED, requestId = id,
            requested = requested, effective = null, reason = reason,
            message = "Output unverified; recovery requires an explicit user action",
        ))
    }

    private fun publish(next: Wave2BackendTransitionState): Wave2BackendTransitionState {
        mutableState.value = next
        return next
    }
}
