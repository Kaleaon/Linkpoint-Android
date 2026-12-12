package app.linkpoint.viewer.ui

import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.R

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpRelayProtocol
import kotlinx.coroutines.delay
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert

/**
 * Compact persistent HUD chip displayed whenever the Local MCP Server is running, offering
 * an always-reachable one-tap **Kill Switch** directly over the 3D viewport.
 */
@Composable
fun McpHudKillSwitchChip(
    killSwitchEngaged: Boolean,
    pendingCount: Int,
    onKillSwitch: () -> Unit,
    onOpenCenter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = if (killSwitchEngaged) onOpenCenter else onKillSwitch,
        color = if (killSwitchEngaged) cs.errorContainer else cs.error,
        contentColor = if (killSwitchEngaged) cs.onErrorContainer else cs.onError,
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, cs.error),
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_mcp_kill_switch_chip"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Dangerous,
                contentDescription = if (killSwitchEngaged) "MCP Halted" else "MCP Emergency Kill Switch",
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = when {
                    killSwitchEngaged -> "MCP Halted"
                    pendingCount > 0 -> "Kill MCP ($pendingCount)"
                    else -> "Kill MCP"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Non-blocking **Agent Action Approval Card** sliding into the 3D HUD when an external MCP client
 * invokes an `ASK`-guarded tool, with a live fail-safe countdown timer and Kill Switch button.
 */
@Composable
fun McpApprovalOverlayCard(
    pending: McpPendingApproval,
    queueCount: Int,
    onDecision: (requestId: String, choice: McpApprovalChoice) -> Unit,
    onKillSwitch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    var remainingSec by remember(pending.id) {
        mutableLongStateOf(((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L))
    }
    LaunchedEffect(pending.id) {
        while (remainingSec > 0L) {
            delay(500L)
            remainingSec = ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        }
    }

    val alertTitle = stringResource(R.string.settings_mcp_hud_agent_action_request)
    val alertBody = stringResource(
        R.string.settings_mcp_hud_wants_to_run,
        pending.clientName,
        pending.toolTitle,
        pending.category.label,
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
        border = BorderStroke(1.5.dp, cs.primary),
        modifier = modifier
            .fillMaxWidth()
            .widthIn(max = 460.dp)
            .linkpointAssertiveAlert(announcement = "$alertTitle. $alertBody")
            .testTag("mcp_approval_card"),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.SmartToy, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.settings_mcp_hud_agent_action_request),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Text(
                    text = if (queueCount > 1) "${remainingSec}s · +${queueCount - 1} queued" else "${remainingSec}s",
                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                    color = if (remainingSec <= 10L) cs.error else cs.tertiary,
                )
            }

            Text(
                text = stringResource(R.string.settings_mcp_hud_wants_to_run, pending.clientName, pending.toolTitle, pending.category.label),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
            )
            if (McpRelayProtocol.isUntrustedRelayClientName(pending.clientName)) {
                Text(
                    text = stringResource(R.string.settings_mcp_hud_untrusted_relay_identity),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                )
            }
            Surface(
                color = cs.surfaceContainerLowest,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "${pending.toolName}: ${pending.argumentsSummary}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedButton(
                    onClick = { onDecision(pending.id, McpApprovalChoice.APPROVE_ONCE) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_approve_once_button"),
                ) {
                    Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.settings_mcp_hud_approve))
                }
                ThemedButton(
                    onClick = { onDecision(pending.id, McpApprovalChoice.DENY) },
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_deny_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(Icons.Filled.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.settings_mcp_hud_deny))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (pending.canApproveForSession) {
                    ThemedButton(
                        onClick = { onDecision(pending.id, McpApprovalChoice.APPROVE_FOR_SESSION) },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_approve_session_button"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.settings_mcp_hud_allow_for_session))
                    }
                }
                ThemedButton(
                    onClick = onKillSwitch,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                    border = BorderStroke(1.dp, cs.error),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_approval_kill_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.settings_mcp_hud_kill_switch))
                }
            }
        }
    }
}
