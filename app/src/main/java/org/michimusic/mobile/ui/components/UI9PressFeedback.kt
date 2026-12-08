package org.michimusic.mobile.ui.components

import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.flow.collect

/** Observe the native recognizer's tokens, never add a second click recognizer.
 * Collector lives only while the interactive control is composed. */
@Composable
internal fun rememberUI9PressPhase(source: InteractionSource, enabled: Boolean): UI9PressPhase {
    val touch = LocalUI9TouchScope.current
    val allowed = enabled && touch?.blocked != true && touch?.isOpen != false && LocalUI9DeckAdmission.current?.invoke() != false
    val latestAllowed = rememberUpdatedState(allowed)
    val ledger = remember(source) { UI9PressLedger<PressInteraction.Press>() }
    val phase = remember(source) { mutableStateOf(UI9PressPhase.IDLE) }
    SideEffect { if (!allowed) phase.value = ledger.revoke() }
    LaunchedEffect(source, ledger) {
        source.interactions.collect { event ->
            phase.value = when (event) {
                is PressInteraction.Press -> ledger.press(event, latestAllowed.value)
                is PressInteraction.Release -> if (latestAllowed.value) ledger.end(event.press, false) else ledger.revoke()
                is PressInteraction.Cancel -> ledger.end(event.press, true)
                else -> ledger.phase
            }
        }
    }
    return if (allowed) phase.value else UI9PressPhase.CANCELLED
}
