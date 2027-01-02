package app.linkpoint.core.mcp

/** Typed origin of an Emergency Kill Switch engagement. */
enum class McpKillSwitchSource(val englishLabel: String) {
    USER("User"),
    CONTROL_CENTER("Control Center"),
    APPROVAL_CARD("Approval Card"),
    NOTIFICATION("Notification"),
    WORLD_HUD("World HUD"),
    WORLD_TOOLS("World Tools"),
    GLOBAL_APP_OVERLAY("Global App Overlay"),
}

/** Typed trigger source for local Quick Routine invocations. */
enum class McpRoutineTriggerSource(val englishLabel: String) {
    VOICE_ASSISTANT("Voice Assistant"),
    LAUNCHER_SHORTCUT("Launcher Shortcut"),
    NFC("NFC tag"),
    URI("URI link"),
}

/** Typed policy/execution note attached to tool or resource audit entries. */
enum class McpToolAuditNote(val englishDiagnosticText: String) {
    UNKNOWN_TOOL("Unknown tool"),
    UNKNOWN_RESOURCE_URI("Unknown resource URI"),
    UNKNOWN_GOVERNING_TOOL("Unknown governing tool"),
    KILL_SWITCH_ACTIVE("Kill Switch active"),
    TOOL_SET_TO_OFF("Tool set to OFF"),
    CANCELLED_BY_KILL_SWITCH("Cancelled by Kill Switch"),
    NO_USER_RESPONSE("No user response"),
    USER_DENIED("User denied"),
    FULL_CONTROL_ENDED("Full Control ended"),
}

/**
 * Typed, locale-neutral actor recorded on [McpAuditEntry].
 * Dynamic third-party MCP client names supplied over the wire remain verbatim via [ExternalClient].
 */
sealed interface McpAuditActor {
    val englishDiagnosticLabel: String

    data object User : McpAuditActor {
        override val englishDiagnosticLabel: String get() = "User"
    }

    data class KillSwitch(val source: McpKillSwitchSource) : McpAuditActor {
        override val englishDiagnosticLabel: String get() = source.englishLabel
    }

    data object QuickRoutine : McpAuditActor {
        override val englishDiagnosticLabel: String get() = QuickRoutineRunner.DEFAULT_CLIENT_NAME
    }

    data object AutoRule : McpAuditActor {
        override val englishDiagnosticLabel: String get() = AutomationRuleEngine.AUTOMATION_CLIENT_NAME
    }

    data object CommandPalette : McpAuditActor {
        override val englishDiagnosticLabel: String get() = CommandPaletteRegistry.CLIENT_NAME
    }

    data class AppFunctions(val callingPackage: String = "") : McpAuditActor {
        override val englishDiagnosticLabel: String
            get() = if (callingPackage.isEmpty()) "AppFunctions" else "AppFunctions ($callingPackage)"
    }

    data class ExternalIntent(val callingSource: String = "") : McpAuditActor {
        override val englishDiagnosticLabel: String
            get() = if (callingSource.isEmpty()) "External Intent" else "External Intent ($callingSource)"
    }

    data class RoutineTrigger(val source: McpRoutineTriggerSource) : McpAuditActor {
        override val englishDiagnosticLabel: String get() = source.englishLabel
    }

    data class ExternalClient(val clientName: String) : McpAuditActor {
        override val englishDiagnosticLabel: String get() = clientName
    }

    companion object {
        private const val APP_FUNCTIONS_PREFIX = "AppFunctions ("
        private const val EXTERNAL_INTENT_PREFIX = "External Intent ("

        /**
         * Classifies a raw client identifier into a typed internal actor when it matches a known
         * internal Linkpoint actor, or wraps dynamic external wire client names verbatim.
         */
        fun fromClientName(raw: String): McpAuditActor {
            val cleaned = raw.trim()
            return when {
                cleaned == "User" -> User

                cleaned == QuickRoutineRunner.DEFAULT_CLIENT_NAME -> QuickRoutine

                cleaned == AutomationRuleEngine.AUTOMATION_CLIENT_NAME -> AutoRule

                cleaned == CommandPaletteRegistry.CLIENT_NAME -> CommandPalette

                cleaned == "AppFunctions" -> AppFunctions()

                cleaned.startsWith(APP_FUNCTIONS_PREFIX) && cleaned.endsWith(")") -> AppFunctions(
                    callingPackage = cleaned.removePrefix(APP_FUNCTIONS_PREFIX).removeSuffix(")").trim(),
                )

                cleaned == "External Intent" -> ExternalIntent()

                cleaned.startsWith(EXTERNAL_INTENT_PREFIX) && cleaned.endsWith(")") -> ExternalIntent(
                    callingSource = cleaned.removePrefix(EXTERNAL_INTENT_PREFIX).removeSuffix(")").trim(),
                )

                cleaned == McpRoutineTriggerSource.VOICE_ASSISTANT.englishLabel -> RoutineTrigger(McpRoutineTriggerSource.VOICE_ASSISTANT)

                cleaned == McpRoutineTriggerSource.LAUNCHER_SHORTCUT.englishLabel -> RoutineTrigger(McpRoutineTriggerSource.LAUNCHER_SHORTCUT)

                cleaned == McpRoutineTriggerSource.NFC.englishLabel -> RoutineTrigger(McpRoutineTriggerSource.NFC)

                cleaned == McpRoutineTriggerSource.URI.englishLabel -> RoutineTrigger(McpRoutineTriggerSource.URI)

                else -> ExternalClient(cleaned.take(64))
            }
        }
    }
}

/**
 * Structured, locale-neutral audit event recorded in [McpAuditEntry].
 * Exposes English diagnostic fallbacks for bug reporter breadcrumbs and headless JVM tests,
 * while UI surfaces render localized copy via Android string resources.
 */
sealed interface McpAuditEvent {
    val actionCode: String
    val englishSummary: String
    val englishNote: String

    data class PermissionProfileApplied(val profile: McpPermissionProfile) : McpAuditEvent {
        override val actionCode: String get() = "PROFILE_${profile.name}"
        override val englishSummary: String get() = "Applied permission profile: ${profile.label}"
        override val englishNote: String
            get() = if (profile == McpPermissionProfile.FULL_CONTROL) {
                "All tools auto-allowed incl. confirmation-floor tools until profile/manual/session change"
            } else {
                ""
            }
    }

    data class KillSwitchEngaged(val source: McpKillSwitchSource) : McpAuditEvent {
        override val actionCode: String get() = "EMERGENCY_KILL_SWITCH"
        override val englishSummary: String get() = "Halted agent actions & avatar movement"
        override val englishNote: String get() = ""
    }

    data object KillSwitchReset : McpAuditEvent {
        override val actionCode: String get() = "REARM_MCP"
        override val englishSummary: String get() = "Emergency Kill Switch reset"
        override val englishNote: String get() = ""
    }

    data class UnknownTool(
        val toolName: String,
        val argumentsSummary: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = toolName
        override val englishSummary: String
            get() = argumentsSummary.ifEmpty { NO_ARGUMENTS_ENGLISH }
        override val englishNote: String get() = McpToolAuditNote.UNKNOWN_TOOL.englishDiagnosticText
    }

    data class ToolCall(
        val toolName: String,
        val argumentsSummary: String,
        val rejectionReason: McpToolAuditNote? = null,
        val resultPreview: String = "",
    ) : McpAuditEvent {
        override val actionCode: String get() = toolName
        override val englishSummary: String
            get() = argumentsSummary.ifEmpty { NO_ARGUMENTS_ENGLISH }
        override val englishNote: String
            get() = rejectionReason?.englishDiagnosticText ?: resultPreview
    }

    data class ResourceRead(
        val uri: String,
        val rejectionReason: McpToolAuditNote? = null,
        val resultPreview: String = "",
    ) : McpAuditEvent {
        override val actionCode: String get() = "read:$uri"
        override val englishSummary: String get() = uri
        override val englishNote: String
            get() = rejectionReason?.englishDiagnosticText ?: resultPreview
    }

    data class RoutineCancelled(
        val routineName: String,
        val stepIndex: Int,
        val totalSteps: Int,
        val reason: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_CANCELLED"
        override val englishSummary: String
            get() = "$routineName cancelled at step $stepIndex/$totalSteps"
        override val englishNote: String get() = reason
    }

    data class RoutineBlockedByKillSwitch(val routineName: String) : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_BLOCKED"
        override val englishSummary: String
            get() = "$routineName blocked by Emergency Kill Switch"
        override val englishNote: String get() = QuickRoutineRunner.KILL_SWITCH_REASON
    }

    data class RoutineTriggerBlockedByKillSwitch(val routineId: String) : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_TRIGGER"
        override val englishSummary: String
            get() = "Blocked routine '$routineId' while Emergency Kill Switch is engaged"
        override val englishNote: String get() = QuickRoutineRunner.KILL_SWITCH_REASON
    }

    data class RoutineTriggerNotFound(val routineId: String) : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_TRIGGER"
        override val englishSummary: String
            get() = "Ignored unknown routine '$routineId'"
        override val englishNote: String get() = "Routine not found"
    }

    data class RoutineTriggerDisallowedTool(
        val routineName: String,
        val toolName: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_TRIGGER"
        override val englishSummary: String
            get() = "Blocked disallowed tool '$toolName' in routine '$routineName'"
        override val englishNote: String get() = "Tool is not allowed in Quick Routines"
    }

    data object RoutineUndo : McpAuditEvent {
        override val actionCode: String get() = "ROUTINE_UNDO"
        override val englishSummary: String
            get() = "Restored viewer settings snapshot from before Quick Routine"
        override val englishNote: String
            get() = "Transient actions such as avatar pose or movement stop are not rolled back."
    }

    data class AutomationRuleBlockedDisallowedTool(
        val ruleName: String,
        val toolName: String,
        val triggerType: AutomationTriggerType,
    ) : McpAuditEvent {
        override val actionCode: String get() = "RULE_BLOCKED"
        override val englishSummary: String
            get() = "Blocked automatic rule '$ruleName': tool '$toolName' is not permitted."
        override val englishNote: String get() = triggerType.name
    }

    data class AutomationRuleBlockedTeleportLoop(
        val ruleName: String,
        val triggerType: AutomationTriggerType,
    ) : McpAuditEvent {
        override val actionCode: String get() = "RULE_LOOP_GUARD"
        override val englishSummary: String
            get() = "Blocked automatic rule '$ruleName': teleport_to_slurl is disallowed on ${triggerType.name} triggers."
        override val englishNote: String get() = "teleport_loop_guard"
    }

    data object ExternalRoutineIntentDisabled : McpAuditEvent {
        override val actionCode: String get() = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME
        override val englishSummary: String
            get() = "Blocked external routine intent while opt-in toggle is disabled"
        override val englishNote: String get() = "External intent triggers are disabled by default"
    }

    data object ExternalRoutineIntentInvalidToken : McpAuditEvent {
        override val actionCode: String get() = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME
        override val englishSummary: String
            get() = "Rejected external routine intent with missing or invalid trigger token"
        override val englishNote: String get() = "Invalid trigger token"
    }

    data object AppFunctionRoutineBlockedByKillSwitch : McpAuditEvent {
        override val actionCode: String get() = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME
        override val englishSummary: String get() = "Blocked by Emergency Kill Switch"
        override val englishNote: String get() = QuickRoutineRunner.KILL_SWITCH_REASON
    }

    data class AppFunctionRoutineDisallowedTool(
        val routineName: String,
        val toolName: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = McpAppFunctionsSchema.RUN_QUICK_ROUTINE_TOOL_NAME
        override val englishSummary: String
            get() = "Blocked disallowed step '$toolName' in routine '$routineName'"
        override val englishNote: String get() = "Tool is not exposed to AppFunctions"
    }

    data class OutboundEventDispatched(
        val channel: String,
        val targetLabel: String,
        val eventName: String,
        val statusDetail: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = "OUTBOUND_${channel.uppercase()}"
        override val englishSummary: String
            get() = "Dispatched outbound $channel '$eventName' to $targetLabel"
        override val englishNote: String get() = statusDetail
    }

    data class OutboundEventBlocked(
        val channel: String,
        val targetLabel: String,
        val eventName: String,
        val reason: String,
    ) : McpAuditEvent {
        override val actionCode: String get() = "OUTBOUND_BLOCKED"
        override val englishSummary: String
            get() = "Blocked outbound $channel '$eventName' to $targetLabel"
        override val englishNote: String get() = reason
    }

    companion object {
        const val NO_ARGUMENTS_ENGLISH: String = "(no arguments)"
    }
}
