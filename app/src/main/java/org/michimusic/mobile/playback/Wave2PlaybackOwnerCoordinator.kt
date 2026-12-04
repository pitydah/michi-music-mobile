package org.michimusic.mobile.playback

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicLong

sealed interface PlaybackOwnerState {
    val ownerEpoch: Long
    data class LocalPhone(override val ownerEpoch: Long) : PlaybackOwnerState
    data class MichiStreamRtp(
        override val ownerEpoch: Long,
        val endpointId: String,
        val receiverSessionId: String,
        val senderGeneration: Long,
        val receiverSessionToken: String?,
    ) : PlaybackOwnerState
    data class RemoteHost(override val ownerEpoch: Long, val endpointId: String) : PlaybackOwnerState
    data class Transitioning(
        override val ownerEpoch: Long,
        val fromEndpointId: String,
        val toEndpointId: String,
    ) : PlaybackOwnerState
    data class SafePausedAfterError(override val ownerEpoch: Long, val reason: String) : PlaybackOwnerState
}

interface PlaybackOwnerControlPort {
    suspend fun pauseLocalAndStopRtpTap()
    suspend fun pauseRemoteReceiver(endpointId: String, sessionToken: String?): Result<Unit>
    suspend fun deleteRemoteReceiverSession(endpointId: String, sessionToken: String?): Result<Unit>
    suspend fun pauseRemoteHost(endpointId: String): Result<Unit>
    suspend fun startLocalPlaybackIfIntended(resumePlaying: Boolean): Result<Unit>
    /** Devuelve Triple(sessionId, senderGeneration, sessionToken). */
    suspend fun startRtpStreamSession(endpointId: String, ownerEpoch: Long): Result<Triple<String, Long, String?>>
    suspend fun startRemoteHostPlayback(endpointId: String, ownerEpoch: Long): Result<Unit>
}

sealed interface OwnerHandoffResult {
    data class Committed(val state: PlaybackOwnerState) : OwnerHandoffResult
    data class CancelledByNewerEpoch(val supersededEpoch: Long, val currentEpoch: Long) : OwnerHandoffResult
    data class FailedSafePaused(val reason: String) : OwnerHandoffResult
}

/**
 * Árbitro único de propiedad de reproducción (DT-AUD-012 / R22.3).
 * Si una época se cancela después de activar el destino remoto, ejecuta compensación
 * explícita (deleteRemoteReceiverSession / pauseRemoteHost) para eliminar sesiones huérfanas.
 */
class Wave2PlaybackOwnerCoordinator(
    private val port: PlaybackOwnerControlPort,
    private val remoteAckTimeoutMs: Long = 2_500L,
) {
    private val epochCounter = AtomicLong(1L)
    private val transitionMutex = Mutex()
    private val _state = MutableStateFlow<PlaybackOwnerState>(PlaybackOwnerState.LocalPhone(1L))
    val state: StateFlow<PlaybackOwnerState> = _state.asStateFlow()

    fun cancelInFlightAndAdvanceEpoch(): Long = epochCounter.incrementAndGet()

    suspend fun handoffTo(
        target: PlaybackEndpoint,
        previousReceiverToken: String?,
        resumePlaying: Boolean,
    ): OwnerHandoffResult {
        val myEpoch = epochCounter.incrementAndGet()
        return transitionMutex.withLock {
            if (epochCounter.get() != myEpoch) {
                return@withLock OwnerHandoffResult.CancelledByNewerEpoch(myEpoch, epochCounter.get())
            }
            val previous = _state.value
            val fromId = when (previous) {
                is PlaybackOwnerState.LocalPhone -> "local_phone"
                is PlaybackOwnerState.MichiStreamRtp -> previous.endpointId
                is PlaybackOwnerState.RemoteHost -> previous.endpointId
                is PlaybackOwnerState.Transitioning -> previous.toEndpointId
                is PlaybackOwnerState.SafePausedAfterError -> "safe_paused"
            }
            _state.value = PlaybackOwnerState.Transitioning(myEpoch, fromId, target.id)

            val silenceResult = runCatching {
                withTimeout(remoteAckTimeoutMs) {
                    when (previous) {
                        is PlaybackOwnerState.LocalPhone -> port.pauseLocalAndStopRtpTap()
                        is PlaybackOwnerState.MichiStreamRtp -> {
                            port.pauseLocalAndStopRtpTap()
                            port.pauseRemoteReceiver(previous.endpointId, previousReceiverToken ?: previous.receiverSessionToken).getOrThrow()
                        }
                        is PlaybackOwnerState.RemoteHost -> {
                            port.pauseLocalAndStopRtpTap()
                            port.pauseRemoteHost(previous.endpointId).getOrThrow()
                        }
                        else -> port.pauseLocalAndStopRtpTap()
                    }
                }
            }
            if (epochCounter.get() != myEpoch) {
                port.pauseLocalAndStopRtpTap()
                return@withLock OwnerHandoffResult.CancelledByNewerEpoch(myEpoch, epochCounter.get())
            }
            if (silenceResult.isFailure) {
                val reason = if (silenceResult.exceptionOrNull() is TimeoutCancellationException) {
                    "Timeout (${remoteAckTimeoutMs} ms) esperando ACK de pausa del origen"
                } else {
                    "No se pudo pausar el origen saliente; reproducción detenida por seguridad"
                }
                port.pauseLocalAndStopRtpTap()
                _state.value = PlaybackOwnerState.SafePausedAfterError(myEpoch, reason)
                return@withLock OwnerHandoffResult.FailedSafePaused(reason)
            }

            val activateResult = runCatching {
                withTimeout(remoteAckTimeoutMs) {
                    when {
                        target.isLocal -> {
                            port.startLocalPlaybackIfIntended(resumePlaying).getOrThrow()
                            PlaybackOwnerState.LocalPhone(myEpoch)
                        }
                        target.type == EndpointType.STREAM_RECEIVER -> {
                            val (sessionId, senderGen, sessionTok) = port.startRtpStreamSession(target.id, myEpoch).getOrThrow()
                            PlaybackOwnerState.MichiStreamRtp(myEpoch, target.id, sessionId, senderGen, sessionTok)
                        }
                        else -> {
                            port.startRemoteHostPlayback(target.id, myEpoch).getOrThrow()
                            PlaybackOwnerState.RemoteHost(myEpoch, target.id)
                        }
                    }
                }
            }

            if (epochCounter.get() != myEpoch) {
                // Compensación obligatoria R22.3: si el destino remoto alcanzó a crearse,
                // revocar la sesión huérfana para evitar dos fuentes audibles simultáneas.
                port.pauseLocalAndStopRtpTap()
                activateResult.getOrNull()?.let { orphan ->
                    when (orphan) {
                        is PlaybackOwnerState.MichiStreamRtp -> runCatching {
                            port.deleteRemoteReceiverSession(orphan.endpointId, orphan.receiverSessionToken)
                        }
                        is PlaybackOwnerState.RemoteHost -> runCatching {
                            port.pauseRemoteHost(orphan.endpointId)
                        }
                        else -> Unit
                    }
                }
                return@withLock OwnerHandoffResult.CancelledByNewerEpoch(myEpoch, epochCounter.get())
            }

            activateResult.fold(
                onSuccess = { committed ->
                    _state.value = committed
                    OwnerHandoffResult.Committed(committed)
                },
                onFailure = { err ->
                    port.pauseLocalAndStopRtpTap()
                    val reason = "Handoff fallido hacia ${target.name}: ${err.javaClass.simpleName}"
                    _state.value = PlaybackOwnerState.SafePausedAfterError(myEpoch, reason)
                    OwnerHandoffResult.FailedSafePaused(reason)
                },
            )
        }
    }
}
