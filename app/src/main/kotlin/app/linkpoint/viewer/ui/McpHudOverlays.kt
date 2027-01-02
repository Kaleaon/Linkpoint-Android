package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.mcp.McpApprovalChoice
import app.linkpoint.core.mcp.McpPendingApproval
import app.linkpoint.core.mcp.McpRelayProtocol
import app.linkpoint.core.mcp.McpToolCategory
import app.linkpoint.viewer.McpUiAutomation
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.NonModalPanelFocusEffect
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveViewportOverlayAccentBorder
import kotlinx.coroutines.delay

/**
 * Pure, JVM-testable announcement formatting helpers for MCP HUD overlays and approval cards
 * (WCAG 2.2 SC 4.1.3).
 */
data class McpHudAnnouncementLabels(
    val approvalRequest: String =
        "Agent action request: %1\$s wants to run %2\$s (%3\$s). Expires in %4\$d seconds.",
    val expiryWarning: String = "%1\$d seconds remaining to approve or deny %2\$s.",
    val approvalExtended: String = "Extended timer for %1\$s. %2\$d seconds remaining.",
    val killSwitchAlert: String = "MCP emergency kill switch engaged. All agent actions halted.",
    val pendingNone: String = "No pending MCP approvals.",
    val pendingOne: String = "1 pending MCP approval.",
    val pendingMany: String = "%1\$d pending MCP approvals.",
    val formatApprovalRequest: ((clientName: String, toolTitle: String, categoryLabel: String, remainingSec: Long) -> String)? = null,
    val formatExpiryWarning: ((remainingSec: Long, toolTitle: String) -> String)? = null,
    val formatApprovalExtended: ((toolTitle: String, remainingSec: Long) -> String)? = null,
    val formatPendingCount: ((pendingCount: Int) -> String)? = null,
    val resolveCategoryLabel: (McpToolCategory) -> String = { it.label },
    val resolveToolTitle: (toolName: String, fallbackTitle: String) -> String = { _, fallbackTitle -> fallbackTitle },
)

private fun String.mcpHudFormat(vararg args: Any): String = LocaleFormatters.format(this, *args)

object McpHudAnnouncementDefaults {
    const val EXPIRY_WARNING_THRESHOLD_SEC: Long = 20L

    fun formatApprovalRequestAnnouncement(
        pending: McpPendingApproval,
        initialRemainingSec: Long,
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String {
        val sec = initialRemainingSec.coerceAtLeast(0L)
        val toolTitle = labels.resolveToolTitle(pending.toolName, pending.toolTitle)
        val categoryLabel = labels.resolveCategoryLabel(pending.category)
        return labels.formatApprovalRequest?.invoke(
            pending.clientName,
            toolTitle,
            categoryLabel,
            sec,
        ) ?: labels.approvalRequest.mcpHudFormat(
            pending.clientName,
            toolTitle,
            categoryLabel,
            sec,
        )
    }

    fun formatExpiryWarningAnnouncement(
        toolTitle: String,
        remainingSec: Long,
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String {
        val sec = remainingSec.coerceAtLeast(1L)
        return labels.formatExpiryWarning?.invoke(sec, toolTitle)
            ?: labels.expiryWarning.mcpHudFormat(sec, toolTitle)
    }

    fun formatApprovalExtendedAnnouncement(
        toolTitle: String,
        newRemainingSec: Long,
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String {
        val sec = newRemainingSec.coerceAtLeast(1L)
        return labels.formatApprovalExtended?.invoke(toolTitle, sec)
            ?: labels.approvalExtended.mcpHudFormat(toolTitle, sec)
    }

    fun formatKillSwitchAlert(
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String = labels.killSwitchAlert

    fun formatPendingCountStatus(
        pendingCount: Int,
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String = when {
        pendingCount <= 0 -> labels.pendingNone
        labels.formatPendingCount != null -> labels.formatPendingCount.invoke(pendingCount)
        pendingCount == 1 -> labels.pendingOne
        else -> labels.pendingMany.mcpHudFormat(pendingCount)
    }
}

@Composable
private fun rememberMcpHudAnnouncementLabels(): McpHudAnnouncementLabels {
    val context = LocalContext.current
    val resources = context.resources
    val killSwitchAlert = stringResource(R.string.settings_mcp_hud_announce_kill_switch)
    val pendingNone = stringResource(R.string.settings_mcp_hud_announce_pending_none)
    return remember(context, resources, killSwitchAlert, pendingNone) {
        McpHudAnnouncementLabels(
            killSwitchAlert = killSwitchAlert,
            pendingNone = pendingNone,
            formatApprovalRequest = { clientName, toolTitle, categoryLabel, sec ->
                resources.getQuantityString(
                    R.plurals.settings_mcp_hud_announce_approval_request,
                    sec.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    clientName,
                    toolTitle,
                    categoryLabel,
                    sec,
                )
            },
            formatExpiryWarning = { sec, toolTitle ->
                resources.getQuantityString(
                    R.plurals.settings_mcp_hud_announce_expiry_warning,
                    sec.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    sec,
                    toolTitle,
                )
            },
            formatApprovalExtended = { toolTitle, sec ->
                resources.getQuantityString(
                    R.plurals.settings_mcp_hud_announce_approval_extended,
                    sec.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                    toolTitle,
                    sec,
                )
            },
            formatPendingCount = { count ->
                resources.getQuantityString(
                    R.plurals.settings_mcp_hud_announce_pending,
                    count,
                    count,
                )
            },
            resolveCategoryLabel = { category ->
                resources.getString(category.labelRes())
            },
            resolveToolTitle = { toolName, fallbackTitle ->
                LocalizedCommandPalette.localizedToolTitle(
                    context = context,
                    toolName = toolName,
                    fallbackTitle = fallbackTitle,
                )
            },
        )
    }
}

/**
 * Pure state machine that emits at most one assertive expiry warning per deadline window when
 * the countdown crosses [McpHudAnnouncementDefaults.EXPIRY_WARNING_THRESHOLD_SEC] (20s per WCAG
 * 2.2 SC 2.2.1 SCR16), resetting when [onDeadlineChanged] observes an extended deadline and
 * preventing 500 ms countdown tick speech spam.
 */
class McpApprovalExpiryTracker {
    private var warned: Boolean = false
    private var lastExpiresAtMs: Long? = null

    fun reset() {
        warned = false
    }

    /**
     * Records the current deadline and resets the warning latch whenever [expiresAtMs] increases
     * (e.g. after the user taps Extend). Returns `true` if the deadline was extended.
     */
    fun onDeadlineChanged(expiresAtMs: Long): Boolean {
        val previous = lastExpiresAtMs
        lastExpiresAtMs = expiresAtMs
        if (previous != null && expiresAtMs > previous) {
            warned = false
            return true
        }
        return false
    }

    fun onTick(
        remainingSec: Long,
        toolTitle: String,
        labels: McpHudAnnouncementLabels = McpHudAnnouncementLabels(),
    ): String? {
        if (warned || remainingSec <= 0L || remainingSec > McpHudAnnouncementDefaults.EXPIRY_WARNING_THRESHOLD_SEC) {
            return null
        }
        warned = true
        return McpHudAnnouncementDefaults.formatExpiryWarningAnnouncement(toolTitle, remainingSec, labels)
    }
}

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
    minSize: Dp = 48.dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val clampedScale = HudOverlayLayoutSettings.clampClusterScale(scale)
    val effectiveMinSize = maxOf(minSize, computeScaledTouchTargetDp(scale = clampedScale))
    val labels = rememberMcpHudAnnouncementLabels()
    var killSwitchAlert by remember { mutableStateOf("") }
    var pendingStatus by remember { mutableStateOf("") }
    var prevPendingCount by remember { mutableIntStateOf(pendingCount) }

    LaunchedEffect(killSwitchEngaged, labels) {
        killSwitchAlert = if (killSwitchEngaged) {
            McpHudAnnouncementDefaults.formatKillSwitchAlert(labels)
        } else {
            ""
        }
    }

    LaunchedEffect(pendingCount, killSwitchEngaged, labels) {
        if (!killSwitchEngaged && (pendingCount != prevPendingCount || pendingCount > 0)) {
            pendingStatus = McpHudAnnouncementDefaults.formatPendingCountStatus(pendingCount, labels)
        }
        prevPendingCount = pendingCount
    }

    val haltedLabel = stringResource(R.string.settings_mcp_hud_chip_halted)
    val label = when {
        killSwitchEngaged -> haltedLabel
        pendingCount > 0 -> stringResource(R.string.settings_mcp_hud_chip_kill_count, pendingCount)
        else -> stringResource(R.string.settings_mcp_hud_chip_kill)
    }
    val contentDesc = if (killSwitchEngaged) {
        haltedLabel
    } else {
        stringResource(R.string.settings_mcp_hud_chip_kill_description)
    }
    Box(modifier = modifier) {
        if (killSwitchAlert.isNotBlank()) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointAssertiveAlert(killSwitchAlert)
                    .testTag("mcp_kill_switch_live_alert"),
            )
        }
        if (pendingStatus.isNotBlank() && !killSwitchEngaged) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(pendingStatus)
                    .testTag("mcp_pending_count_live_status"),
            )
        }
        ThemedHudChip(
            label = label,
            icon = LinkpointIcons.Status.Dangerous,
            active = !killSwitchEngaged,
            stateDescription = if (killSwitchEngaged) {
                stringResource(R.string.shell_mcp_state_halted)
            } else {
                stringResource(R.string.my_environments_active_badge)
            },
            accent = cs.error,
            scale = clampedScale,
            onClick = if (killSwitchEngaged) onOpenCenter else onKillSwitch,
            modifier = Modifier
                .widthIn(min = effectiveMinSize)
                .defaultMinSize(minHeight = effectiveMinSize)
                .semantics { contentDescription = contentDesc }
                .testTag("world_mcp_kill_switch_chip"),
        )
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
    onExtend: (requestId: String) -> Unit = {},
    restoreFocusRequester: FocusRequester? = null,
) {
    val cs = MaterialTheme.colorScheme
    val cardTitle = stringResource(R.string.settings_mcp_hud_agent_action_request)
    val headerFocusRequester = remember { FocusRequester() }
    val initialRemainingSec = remember(pending.id) {
        ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
    }
    var remainingSec by remember(pending.id) {
        mutableLongStateOf(initialRemainingSec)
    }
    val labels = rememberMcpHudAnnouncementLabels()
    val localizedToolTitle = remember(pending.toolName, pending.toolTitle, labels) {
        labels.resolveToolTitle(pending.toolName, pending.toolTitle)
    }
    val requestAnnouncement = remember(pending.id, labels) {
        McpHudAnnouncementDefaults.formatApprovalRequestAnnouncement(pending, initialRemainingSec, labels)
    }
    val expiryTracker = remember(pending.id) { McpApprovalExpiryTracker() }
    var expiryWarning by remember(pending.id) { mutableStateOf("") }
    var extensionStatus by remember(pending.id) { mutableStateOf("") }

    var panelHasFocus by remember { mutableStateOf(false) }
    NonModalPanelFocusEffect(
        panelFocusRequester = headerFocusRequester,
        restoreFocusRequester = restoreFocusRequester,
        focusKey = pending.id,
        panelHasFocus = { panelHasFocus },
    )

    LaunchedEffect(pending.id, pending.expiresAtMs, labels) {
        val updatedRemaining = ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
        remainingSec = updatedRemaining
        if (expiryTracker.onDeadlineChanged(pending.expiresAtMs)) {
            expiryWarning = ""
            extensionStatus = McpHudAnnouncementDefaults.formatApprovalExtendedAnnouncement(
                toolTitle = localizedToolTitle,
                newRemainingSec = updatedRemaining,
                labels = labels,
            )
        }
        expiryTracker.onTick(remainingSec, localizedToolTitle, labels)?.let { expiryWarning = it }
        while (remainingSec > 0L) {
            delay(500L)
            remainingSec = ((pending.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            expiryTracker.onTick(remainingSec, localizedToolTitle, labels)?.let { expiryWarning = it }
        }
    }

    val isWarningPhase = remainingSec <= McpHudAnnouncementDefaults.EXPIRY_WARNING_THRESHOLD_SEC
    val look = LocalLinkpointLook.current
    val approvalAccent = if (isWarningPhase) cs.error else cs.primary

    ThemedHudSurface(
        modifier = modifier
            .onFocusChanged { panelHasFocus = it.hasFocus }
            .widthIn(max = 460.dp)
            .fillMaxWidth()
            .semantics { paneTitle = cardTitle }
            .testTag("mcp_approval_card"),
        accentColor = approvalAccent,
        borderOverride = resolveViewportOverlayAccentBorder(look, approvalAccent, width = look.hudOverlayBorderWidth),
        showTopStrip = true,
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(1.dp)
                    .linkpointAssertiveAlert(requestAnnouncement)
                    .testTag("mcp_approval_live_alert"),
            )
            if (expiryWarning.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointAssertiveAlert(expiryWarning)
                        .testTag("mcp_approval_expiry_warning"),
                )
            }
            if (extensionStatus.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(1.dp)
                        .linkpointPoliteStatus(extensionStatus)
                        .testTag("mcp_approval_extension_status"),
                )
            }
            AdaptiveCompactEntityHeader(
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                leading = {
                    Icon(LinkpointIcons.System.AutomationBot, contentDescription = null, tint = cs.primary, modifier = Modifier.size(18.dp))
                },
                title = {
                    Text(
                        text = cardTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.linkpointFocusableHeader(headerFocusRequester),
                    )
                },
                trailing = {
                    Text(
                        text = if (queueCount > 1) {
                            pluralStringResource(R.plurals.shell_mcp_hud_queued_countdown, queueCount - 1, remainingSec, queueCount - 1)
                        } else {
                            "${remainingSec}s"
                        },
                        style = MaterialTheme.typography.labelMedium.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                        color = if (isWarningPhase) cs.error else cs.tertiary,
                    )
                },
            )

            Text(
                text = stringResource(
                    R.string.settings_mcp_hud_wants_to_run,
                    pending.clientName,
                    localizedToolTitle,
                    stringResource(pending.category.labelRes()),
                ),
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
            ThemedSurface(
                containerColor = cs.surfaceContainerLowest,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = "${pending.toolName}: ${pending.argumentsSummary}",
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = LocalLinkpointLook.current.monoFontFamily),
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.padding(LocalLinkpointDensity.current.compactSpacing),
                )
            }

            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = {
                        if (!McpUiAutomation.isSyntheticInputActive) {
                            onDecision(pending.id, McpApprovalChoice.APPROVE_ONCE)
                        }
                    },
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_approve_once_button"),
                ) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.settings_mcp_hud_approve))
                }
                ThemedButton(
                    onClick = { onDecision(pending.id, McpApprovalChoice.DENY) },
                    modifier = itemModifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_deny_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(LinkpointIcons.Action.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(R.string.settings_mcp_hud_deny))
                }
            }

            val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
            AdaptiveCardActionBar(
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = spacing,
                verticalSpacing = spacing,
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.settings_mcp_hud_extend),
                        onClick = { onExtend(pending.id) },
                        icon = LinkpointIcons.System.ExtendTime,
                        enabled = pending.canExtend,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "mcp_extend_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.settings_mcp_hud_kill_switch),
                        onClick = onKillSwitch,
                        destructive = true,
                        variant = ThemedButtonVariant.OUTLINED,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                        border = LocalLinkpointLook.current.borderStroke(color = cs.error),
                        testTag = "mcp_approval_kill_button",
                    ),
                ),
            )

            if (pending.canApproveForSession) {
                ThemedButton(
                    onClick = {
                        if (!McpUiAutomation.isSyntheticInputActive) {
                            onDecision(pending.id, McpApprovalChoice.APPROVE_FOR_SESSION)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("mcp_approve_session_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Text(stringResource(R.string.settings_mcp_hud_allow_for_session))
                }
            }
        }
    }
}
