package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Dangerous
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.McpAuditDecision
import app.linkpoint.core.mcp.McpCatalog
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.core.mcp.McpToolPermission
import app.linkpoint.viewer.McpRuntimeStatus
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Full **MCP Agent Control Center**:
 * - Start/Stop Local Streamable HTTP (`2025-03-26`) MCP Server (`127.0.0.1` loopback default; opt-in private Wi-Fi/LAN)
 * - Copy endpoint URL, Bearer token (masked by default), or ready-to-paste MCP client JSON config
 * - One-tap token rotation & global Emergency Kill Switch / Re-Arm controls
 * - Per-tool `Off` / `Ask` / `Allow` governance matrix grouped by risk tier
 * - Live audited Action Trail
 */
@Composable
fun McpControlCenterScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val status by host.mcpStatus.collectAsState()
    val lanEnabled by host.mcpLanEnabled.collectAsState()
    val port by host.mcpPort.collectAsState()
    val token by host.mcpBearerToken.collectAsState()
    val permissions by host.mcpPermissions.collectAsState()
    val pending by host.mcpPendingApprovals.collectAsState()
    val auditLog by host.mcpAuditLog.collectAsState()
    val killEngaged by host.mcpKillSwitchEngaged.collectAsState()

    var showToken by remember { mutableStateOf(false) }
    var copiedNotice by remember { mutableStateOf<String?>(null) }
    var selectedCategory by remember { mutableStateOf<McpToolCategory?>(null) }

    val isRunning = status is McpRuntimeStatus.Running || status is McpRuntimeStatus.Starting
    val endpointUrl = (status as? McpRuntimeStatus.Running)?.endpointUrl ?: "http://127.0.0.1:$port/mcp"
    val timeFmt = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    fun copyText(label: String, text: String) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        copiedNotice = "$label copied to clipboard"
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // ---- Emergency Kill Switch Banner / Panic Control ----
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (killEngaged) cs.errorContainer else cs.surfaceContainerHigh,
                ),
                border = BorderStroke(
                    width = if (killEngaged) 2.dp else 1.dp,
                    color = if (killEngaged) cs.error else cs.outlineVariant,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = if (killEngaged) Icons.Filled.Dangerous else Icons.Filled.Shield,
                            contentDescription = if (killEngaged) "Kill Switch Engaged" else "MCP Safety Active",
                            tint = if (killEngaged) cs.error else cs.primary,
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (killEngaged) "Emergency Kill Switch Engaged" else "Agent Safety & Kill Switch",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (killEngaged) cs.onErrorContainer else cs.onSurface,
                            )
                            Text(
                                text = if (killEngaged) {
                                    "All MCP tool calls and avatar autopilot are halted. Re-arm when ready."
                                } else {
                                    "Instantly halts active MCP tool calls, clears pending prompts, stops movement, and resets mutating tools."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (killEngaged) cs.onErrorContainer else cs.onSurfaceVariant,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (killEngaged) {
                            Button(
                                onClick = { host.resetMcpKillSwitch() },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_rearm_kill_switch_button"),
                            ) {
                                Text("Re-Arm MCP Server")
                            }
                        } else {
                            Button(
                                onClick = { host.triggerMcpKillSwitch("Control Center") },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = cs.error,
                                    contentColor = cs.onError,
                                ),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_kill_switch_button"),
                            ) {
                                Icon(Icons.Filled.Dangerous, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Emergency Kill Switch")
                            }
                        }
                    }
                }
            }
        }

        // ---- Live Pending Approvals (if any) ----
        if (pending.isNotEmpty()) {
            item {
                McpApprovalOverlayCard(
                    pending = pending.first(),
                    queueCount = pending.size,
                    onDecision = { id, choice -> host.resolveMcpApproval(id, choice) },
                    onKillSwitch = { host.triggerMcpKillSwitch("Approval Card") },
                )
            }
        }

        // ---- Server Endpoint & Security Card ----
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainer),
                border = BorderStroke(1.dp, cs.outlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Filled.SmartToy, contentDescription = null, tint = cs.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Local MCP Server (Streamable HTTP)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = when (val st = status) {
                                    is McpRuntimeStatus.Running -> "Running · ${if (st.lanEnabled) "Private Wi-Fi / LAN" else "Device Only (127.0.0.1)"}"
                                    McpRuntimeStatus.Starting -> "Starting local endpoint..."
                                    is McpRuntimeStatus.Failed -> "Failed: ${st.message}"
                                    McpRuntimeStatus.Stopped -> "Stopped · Toggle on to accept external MCP clients"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (status is McpRuntimeStatus.Failed) cs.error else cs.onSurfaceVariant,
                            )
                        }
                    }

                    ThemedSwitchRow(
                        title = "Enable Local MCP Server",
                        summary = "Runs in a foreground service with a Kill Switch notification.",
                        checked = isRunning,
                        onCheckedChange = { host.setMcpServerEnabled(it) },
                        modifier = Modifier.testTag("mcp_enable_switch"),
                    )

                    ThemedSwitchRow(
                        title = "Allow Private Wi-Fi / LAN Clients",
                        summary = "Off = strictly this device (127.0.0.1). On = reachable on local Wi-Fi with Bearer token.",
                        checked = lanEnabled,
                        onCheckedChange = { host.setMcpLanEnabled(it) },
                        modifier = Modifier.testTag("mcp_lan_switch"),
                    )

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.5f))

                    Text("Endpoint URL", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Surface(
                        color = cs.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = endpointUrl,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    Text("Bearer Token (Android Keystore)", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Surface(
                        color = cs.surfaceContainerHighest,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (showToken) token else "••••••••••••••••••••••••••••••••",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(10.dp),
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { copyText("MCP URL", endpointUrl) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_url_button"),
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy URL")
                        }
                        OutlinedButton(
                            onClick = { copyText("Bearer Token", token) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_token_button"),
                        ) {
                            Icon(Icons.Filled.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Token")
                        }
                        OutlinedButton(
                            onClick = {
                                val snippet = """
                                    {
                                      "mcpServers": {
                                        "linkpoint": {
                                          "type": "streamable-http",
                                          "url": "$endpointUrl",
                                          "headers": {
                                            "Authorization": "Bearer $token"
                                          }
                                        }
                                      }
                                    }
                                """.trimIndent()
                                copyText("MCP Client JSON", snippet)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_copy_snippet_button"),
                        ) {
                            Text("Copy Client Config")
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { showToken = !showToken },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_reveal_token_button"),
                        ) {
                            Icon(
                                if (showToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (showToken) "Hide Token" else "Reveal Token")
                        }
                        OutlinedButton(
                            onClick = {
                                host.rotateMcpBearerToken()
                                copiedNotice = "Bearer token rotated"
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("mcp_rotate_token_button"),
                        ) {
                            Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Rotate Token")
                        }
                    }

                    copiedNotice?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                }
            }
        }

        // ---- Per-Tool Permission Matrix ----
        item {
            ThemedSectionTitle("Per-Tool Permissions (${McpCatalog.TOOLS.size} Tools)")
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterChip(
                    selected = selectedCategory == null,
                    onClick = { selectedCategory = null },
                    label = { Text("All") },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                for (cat in McpToolCategory.entries) {
                    FilterChip(
                        selected = selectedCategory == cat,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat.label) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    )
                }
            }
        }

        val filteredTools = if (selectedCategory == null) {
            McpCatalog.TOOLS
        } else {
            McpCatalog.TOOLS.filter { it.category == selectedCategory }
        }
        items(filteredTools, key = { it.name }) { tool ->
            val currentPerm = permissions[tool.name] ?: tool.defaultPermission
            Card(
                colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tool.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = tool.category.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                        )
                    }
                    Text(
                        text = tool.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (perm in McpToolPermission.entries) {
                            val disabledAllow = tool.requireConfirmationFloor && perm == McpToolPermission.ALLOW
                            FilterChip(
                                selected = currentPerm == perm,
                                enabled = !disabledAllow,
                                onClick = { host.setMcpToolPermission(tool.name, perm) },
                                label = { Text(perm.label) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("mcp_perm_${tool.name}_${perm.name.lowercase()}"),
                            )
                        }
                    }
                    if (tool.requireConfirmationFloor) {
                        Text(
                            text = "Safety floor: World Building tools always require explicit confirmation when enabled.",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.tertiary,
                        )
                    }
                }
            }
        }

        // ---- Live Audit Trail ----
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle("Live Audit Trail (${auditLog.size})")
                if (auditLog.isNotEmpty()) {
                    OutlinedButton(
                        onClick = { host.clearMcpAuditLog() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("mcp_clear_audit_button"),
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
        }

        if (auditLog.isEmpty()) {
            item {
                Text(
                    text = "No agent tool calls recorded yet. Once an external MCP client connects, every read, prompt, and tool call appears here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        } else {
            items(auditLog.take(30), key = { it.id }) { entry ->
                val toneColor = when (entry.decision) {
                    McpAuditDecision.KILLED, McpAuditDecision.DENIED_BY_USER, McpAuditDecision.DENIED_BY_POLICY -> cs.error
                    McpAuditDecision.TIMED_OUT, McpAuditDecision.ERROR -> cs.tertiary
                    else -> cs.primary
                }
                Surface(
                    color = cs.surfaceContainerLowest,
                    shape = MaterialTheme.shapes.small,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${timeFmt.format(Date(entry.timestampMs))} · ${entry.action}",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = entry.decision.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = toneColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Text(
                            text = "${entry.clientName} — ${entry.summary}",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}
