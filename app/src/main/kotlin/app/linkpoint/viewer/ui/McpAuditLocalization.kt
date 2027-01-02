package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.McpAuditActor
import app.linkpoint.core.mcp.McpAuditEvent
import app.linkpoint.core.mcp.McpKillSwitchSource
import app.linkpoint.core.mcp.McpRoutineTriggerSource
import app.linkpoint.viewer.McpConnectionBlockStrings
import app.linkpoint.viewer.R

@StringRes
internal fun McpKillSwitchSource.labelRes(): Int = when (this) {
    McpKillSwitchSource.USER -> R.string.settings_mcp_kill_switch_source_user
    McpKillSwitchSource.CONTROL_CENTER -> R.string.settings_mcp_kill_switch_source_control_center
    McpKillSwitchSource.APPROVAL_CARD -> R.string.settings_mcp_kill_switch_source_approval_card
    McpKillSwitchSource.NOTIFICATION -> R.string.settings_mcp_kill_switch_source_notification
    McpKillSwitchSource.WORLD_HUD -> R.string.settings_mcp_kill_switch_source_world_hud
    McpKillSwitchSource.WORLD_TOOLS -> R.string.settings_mcp_kill_switch_source_world_tools
    McpKillSwitchSource.GLOBAL_APP_OVERLAY -> R.string.settings_mcp_kill_switch_source_global_app_overlay
}

@StringRes
internal fun McpRoutineTriggerSource.labelRes(): Int = when (this) {
    McpRoutineTriggerSource.VOICE_ASSISTANT -> R.string.settings_mcp_audit_actor_voice_assistant
    McpRoutineTriggerSource.LAUNCHER_SHORTCUT -> R.string.settings_mcp_audit_actor_launcher_shortcut
    McpRoutineTriggerSource.NFC -> R.string.settings_mcp_audit_actor_nfc
    McpRoutineTriggerSource.URI -> R.string.settings_mcp_audit_actor_uri
}

@Composable
internal fun McpAuditActor.localizedLabel(): String = when (this) {
    McpAuditActor.User -> stringResource(R.string.settings_mcp_kill_switch_source_user)

    is McpAuditActor.KillSwitch -> stringResource(source.labelRes())

    McpAuditActor.QuickRoutine -> stringResource(R.string.settings_mcp_audit_actor_quick_routine)

    McpAuditActor.AutoRule -> stringResource(R.string.settings_mcp_audit_actor_auto_rule)

    McpAuditActor.CommandPalette -> stringResource(R.string.settings_mcp_audit_actor_command_palette)

    is McpAuditActor.AppFunctions -> if (callingPackage.isEmpty()) {
        stringResource(R.string.settings_mcp_audit_actor_app_functions)
    } else {
        stringResource(R.string.settings_mcp_audit_actor_app_functions_package, callingPackage)
    }

    is McpAuditActor.ExternalIntent -> if (callingSource.isEmpty()) {
        stringResource(R.string.settings_mcp_audit_actor_external_intent)
    } else {
        stringResource(R.string.settings_mcp_audit_actor_external_intent_source, callingSource)
    }

    is McpAuditActor.RoutineTrigger -> stringResource(source.labelRes())

    is McpAuditActor.ExternalClient -> clientName
}

@Composable
internal fun McpAuditEvent.localizedActionLabel(): String = when (this) {
    is McpAuditEvent.PermissionProfileApplied ->
        stringResource(R.string.settings_mcp_audit_action_permission_profile)

    is McpAuditEvent.KillSwitchEngaged ->
        stringResource(R.string.settings_mcp_audit_action_kill_switch)

    McpAuditEvent.KillSwitchReset ->
        stringResource(R.string.settings_mcp_audit_action_kill_switch_reset)

    is McpAuditEvent.UnknownTool -> toolName

    is McpAuditEvent.ToolCall -> toolName

    is McpAuditEvent.ResourceRead ->
        stringResource(R.string.settings_mcp_audit_action_resource_read, uri)

    is McpAuditEvent.RoutineCancelled ->
        stringResource(R.string.settings_mcp_audit_action_routine_cancelled)

    is McpAuditEvent.RoutineBlockedByKillSwitch ->
        stringResource(R.string.settings_mcp_audit_action_routine_blocked)

    is McpAuditEvent.RoutineTriggerBlockedByKillSwitch,
    is McpAuditEvent.RoutineTriggerNotFound,
    is McpAuditEvent.RoutineTriggerDisallowedTool,
    -> stringResource(R.string.settings_mcp_audit_action_routine_trigger)

    McpAuditEvent.RoutineUndo ->
        stringResource(R.string.settings_mcp_audit_action_routine_undo)

    is McpAuditEvent.AutomationRuleBlockedDisallowedTool ->
        stringResource(R.string.settings_mcp_audit_action_rule_blocked)

    is McpAuditEvent.AutomationRuleBlockedTeleportLoop ->
        stringResource(R.string.settings_mcp_audit_action_rule_loop_guard)

    McpAuditEvent.ExternalRoutineIntentDisabled,
    McpAuditEvent.ExternalRoutineIntentInvalidToken,
    McpAuditEvent.AppFunctionRoutineBlockedByKillSwitch,
    is McpAuditEvent.AppFunctionRoutineDisallowedTool,
    -> actionCode

    is McpAuditEvent.OutboundEventDispatched ->
        stringResource(R.string.settings_mcp_audit_action_outbound_dispatched)

    is McpAuditEvent.OutboundEventBlocked ->
        stringResource(R.string.settings_mcp_audit_action_outbound_blocked)
}

@Composable
internal fun McpAuditEvent.localizedSummary(): String = when (this) {
    is McpAuditEvent.PermissionProfileApplied ->
        stringResource(
            R.string.settings_mcp_audit_summary_permission_profile_applied,
            stringResource(profile.labelRes()),
        )

    is McpAuditEvent.KillSwitchEngaged ->
        stringResource(R.string.settings_mcp_audit_summary_kill_switch_engaged)

    McpAuditEvent.KillSwitchReset ->
        stringResource(R.string.settings_mcp_audit_summary_kill_switch_reset)

    is McpAuditEvent.UnknownTool ->
        argumentsSummary.ifEmpty { stringResource(R.string.settings_mcp_audit_no_arguments) }

    is McpAuditEvent.ToolCall ->
        argumentsSummary.ifEmpty { stringResource(R.string.settings_mcp_audit_no_arguments) }

    is McpAuditEvent.ResourceRead -> uri

    is McpAuditEvent.RoutineCancelled ->
        stringResource(
            R.string.settings_mcp_audit_summary_routine_cancelled,
            routineName,
            stepIndex,
            totalSteps,
        )

    is McpAuditEvent.RoutineBlockedByKillSwitch ->
        stringResource(R.string.settings_mcp_audit_summary_routine_blocked, routineName)

    is McpAuditEvent.RoutineTriggerBlockedByKillSwitch ->
        stringResource(R.string.settings_mcp_audit_summary_routine_trigger_blocked, routineId)

    is McpAuditEvent.RoutineTriggerNotFound ->
        stringResource(R.string.settings_mcp_audit_summary_routine_trigger_not_found, routineId)

    is McpAuditEvent.RoutineTriggerDisallowedTool ->
        stringResource(
            R.string.settings_mcp_audit_summary_routine_trigger_disallowed_tool,
            toolName,
            routineName,
        )

    McpAuditEvent.RoutineUndo ->
        stringResource(R.string.settings_mcp_audit_summary_routine_undo)

    is McpAuditEvent.AutomationRuleBlockedDisallowedTool ->
        stringResource(
            R.string.settings_mcp_audit_summary_rule_blocked_disallowed_tool,
            ruleName,
            toolName,
        )

    is McpAuditEvent.AutomationRuleBlockedTeleportLoop ->
        stringResource(
            R.string.settings_mcp_audit_summary_rule_blocked_teleport_loop,
            ruleName,
            triggerType.name,
        )

    McpAuditEvent.ExternalRoutineIntentDisabled ->
        stringResource(R.string.settings_mcp_audit_summary_external_intent_disabled)

    McpAuditEvent.ExternalRoutineIntentInvalidToken ->
        stringResource(R.string.settings_mcp_audit_summary_external_intent_invalid_token)

    McpAuditEvent.AppFunctionRoutineBlockedByKillSwitch ->
        stringResource(R.string.settings_mcp_audit_summary_app_function_blocked_kill_switch)

    is McpAuditEvent.AppFunctionRoutineDisallowedTool ->
        stringResource(
            R.string.settings_mcp_audit_summary_app_function_disallowed_tool,
            toolName,
            routineName,
        )

    is McpAuditEvent.OutboundEventDispatched ->
        stringResource(
            R.string.settings_mcp_audit_summary_outbound_dispatched,
            eventName,
            targetLabel,
            statusDetail.ifBlank { channel },
        )

    is McpAuditEvent.OutboundEventBlocked ->
        stringResource(
            R.string.settings_mcp_audit_summary_outbound_blocked,
            eventName,
            targetLabel,
            reason,
        )
}

internal fun localizedMcpConnectionBlockStrings(context: Context): McpConnectionBlockStrings = McpConnectionBlockStrings(
    relayHeader = context.getString(R.string.settings_mcp_connection_block_relay_header),
    relayProtocolLine = context.getString(R.string.settings_mcp_connection_block_relay_protocol_line),
    relayFooterLine = context.getString(R.string.settings_mcp_connection_block_relay_footer_line),
    httpHeader = context.getString(R.string.settings_mcp_connection_block_http_header),
    httpHowToConnectLine = context.getString(R.string.settings_mcp_connection_block_http_how_to_connect_line),
    httpTokenLifecycleLine = context.getString(R.string.settings_mcp_connection_block_http_token_lifecycle_line),
    httpRulesLine = context.getString(R.string.settings_mcp_connection_block_http_rules_line),
    statusReadyLine = context.getString(R.string.settings_mcp_connection_block_status_ready_line),
    statusNotReadyPrefix = context.getString(R.string.settings_mcp_connection_block_status_not_ready_prefix),
    problemPlaceholderEndpoint = context.getString(R.string.settings_mcp_connection_block_problem_placeholder_endpoint),
    problemMissingBearerToken = context.getString(R.string.settings_mcp_connection_block_problem_missing_bearer_token),
    problemServerNotStarted = context.getString(R.string.settings_mcp_connection_block_problem_server_not_started),
    problemLocalOnlyEndpoint = context.getString(R.string.settings_mcp_connection_block_problem_local_only_endpoint),
    problemRelayScopeNotSelected = context.getString(R.string.settings_mcp_connection_block_problem_relay_scope_not_selected),
)
