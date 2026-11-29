package org.michimusic.mobile.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.michimusic.mobile.sync.PairingFlowPhase
import org.michimusic.mobile.sync.PairingFlowState
import org.michimusic.mobile.ui.theme.ErrorColor
import org.michimusic.mobile.ui.theme.GlassBorderLow
import org.michimusic.mobile.ui.theme.GlassFillLow
import org.michimusic.mobile.ui.theme.PureWhite
import org.michimusic.mobile.ui.theme.TertiaryCyan
import org.michimusic.mobile.ui.theme.TextSecondary

/**
 * MIM07/M5: the pairing surface states exactly what the node is doing and what
 * the human can do next. A terminal state is dismissible; an in-flight state is
 * cancellable. No state offers a misleading PIN when the server is admin-only.
 */
@Composable
fun PairingFlowStatusCard(
    flow: PairingFlowState,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (flow.phase == PairingFlowPhase.IDLE) return
    val terminal = flow.phase in setOf(
        PairingFlowPhase.PAIRED,
        PairingFlowPhase.AUTHENTICATED,
        PairingFlowPhase.REJECTED,
        PairingFlowPhase.EXPIRED,
        PairingFlowPhase.ERROR,
        PairingFlowPhase.CANCELLED,
    )
    val accent = when (flow.phase) {
        PairingFlowPhase.REJECTED, PairingFlowPhase.EXPIRED, PairingFlowPhase.ERROR -> ErrorColor
        PairingFlowPhase.PAIRED, PairingFlowPhase.AUTHENTICATED -> TertiaryCyan
        else -> TertiaryCyan
    }
    val title = when (flow.phase) {
        PairingFlowPhase.VERIFYING_IDENTITY -> "Verificando identidad"
        PairingFlowPhase.WAITING_FOR_LEGACY_QR -> "QR legacy requerido"
        PairingFlowPhase.WAITING_FOR_HOME_QR -> "Enrollment Home requerido"
        PairingFlowPhase.WAITING_FOR_PIN -> "Esperando código"
        PairingFlowPhase.STARTING_PAIRING -> "Iniciando vinculación"
        PairingFlowPhase.CONFIRMING_PAIRING -> "Confirmando vinculación"
        PairingFlowPhase.PAIRED, PairingFlowPhase.AUTHENTICATED -> "Vinculación"
        PairingFlowPhase.REJECTED -> "Vinculación rechazada"
        PairingFlowPhase.EXPIRED -> "Vinculación expirada"
        PairingFlowPhase.CANCELLED -> "Vinculación cancelada"
        PairingFlowPhase.ERROR -> "Vinculación con error"
        PairingFlowPhase.IDLE -> ""
    }
    GlassCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("pairing_flow_status"),
        backgroundColor = GlassFillLow,
        borderColor = GlassBorderLow,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = listOfNotNull(flow.serverName.takeIf { it.isNotBlank() }, title)
                            .joinToString(" · "),
                        color = PureWhite,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (flow.message.isNotBlank()) {
                        Text(
                            text = flow.message,
                            color = TextSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
                if (terminal) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("pairing_flow_dismiss"),
                    ) { Text("Cerrar", color = accent) }
                } else {
                    TextButton(
                        onClick = onCancel,
                        modifier = Modifier.testTag("pairing_flow_cancel"),
                    ) { Text("Cancelar", color = accent) }
                }
            }
        }
    }
}
