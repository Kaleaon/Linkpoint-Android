package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

@Immutable
data class InventoryMutationGateState(
    val isConnected: Boolean = true,
    val isBusy: Boolean = false,
) {
    val canMutate: Boolean
        get() = isConnected && !isBusy
}

@Composable
fun InventoryMutationGateState.statusMessage(): String? = when {
    !isConnected -> stringResource(
        ViewerResourceBridge.stringResByName(
            "inventory_mutation_offline_notice",
            "Disconnected — reconnect to apply changes.",
        ),
    )

    isBusy -> stringResource(
        ViewerResourceBridge.stringResByName(
            "inventory_mutation_busy_notice",
            "Another inventory action is in progress. Wait for it to finish.",
        ),
    )

    else -> null
}

@Composable
fun InventoryMutationGateNotice(
    gateState: InventoryMutationGateState,
    modifier: Modifier = Modifier,
) {
    val message = gateState.statusMessage() ?: return
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .linkpointPoliteStatus()
            .testTag("inventory_mutation_gate_notice"),
    )
}
