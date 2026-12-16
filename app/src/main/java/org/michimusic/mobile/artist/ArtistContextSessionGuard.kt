package org.michimusic.mobile.artist

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull

/** Read-route fence: the captured, displayed and live authorities must agree. */
internal data class ArtistManagementRouteStamp(
    val source: String, val rootEpoch: Long, val revision: Long, val selectionEpoch: Long,
) {
    fun matches(observed: ArtistManagementRouteStamp, live: ArtistManagementRouteStamp): Boolean =
        source.isNotBlank() && rootEpoch >= 0 && revision >= 0 && selectionEpoch >= 0 &&
            this == observed && this == live
}

/** A foreground management session is never resurrected after observed revocation.
 * This guard is not a Room transaction or permission to write an identity. */
internal class ArtistContextSessionGuard(
    private val current: () -> Boolean,
    private val fresh: suspend () -> Boolean,
    private val timeoutMs: Long = 12_000L,
) {
    private val invalid = MutableStateFlow(false)
    val revoked = invalid.asStateFlow()

    fun revoke() { invalid.value = true }

    fun checkCurrent() {
        check(!invalid.value) { "El contexto de enriquecimiento fue revocado." }
        val stillCurrent = try { current() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
        if (invalid.value || !stillCurrent) {
            revoke()
            error("Cambió el contexto de enriquecimiento. Vuelve a verificarlo.")
        }
    }

    suspend fun validate() {
        currentCoroutineContext().ensureActive()
        checkCurrent()
        val verified = try {
            withTimeoutOrNull(timeoutMs) { fresh() } == true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
        currentCoroutineContext().ensureActive()
        if (!verified) revoke()
        checkCurrent()
    }
}
