package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineRunner
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.core.mcp.QuickRoutineStep
import app.linkpoint.viewer.TriggerSource
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge

/**
 * Typed `@StringRes` mappings for [BuiltInRoutines] names, summaries, and step labels.
 *
 * Custom user-authored routines and steps fall back to their stored [QuickRoutine.name],
 * [QuickRoutine.summary], and [QuickRoutineStep.label].
 */
object LocalizedQuickRoutines {

    @StringRes
    fun nameResOrNull(routineId: String): Int? = when (routineId) {
        BuiltInRoutines.PHOTO_STUDIO.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_NAME)
        BuiltInRoutines.CLUB_ARRIVAL.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CLUB_ARRIVAL_NAME)
        BuiltInRoutines.BATTERY_SAVER.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_BATTERY_SAVER_NAME)
        BuiltInRoutines.LOW_BATTERY_ENDURANCE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_LOW_BATTERY_ENDURANCE_NAME)
        BuiltInRoutines.CRITICAL_3D_PAUSE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CRITICAL_3D_PAUSE_NAME)
        BuiltInRoutines.CHARGER_RESTORE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_NAME)
        BuiltInRoutines.STEALTH_AWAY.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STEALTH_AWAY_NAME)
        BuiltInRoutines.SAFETY_CHECK.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_SAFETY_CHECK_NAME)
        BuiltInRoutines.PRIVACY_SHIELD.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PRIVACY_SHIELD_NAME)
        BuiltInRoutines.COMMUTE_MODE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_COMMUTE_MODE_NAME)
        else -> null
    }

    @StringRes
    fun summaryResOrNull(routineId: String): Int? = when (routineId) {
        BuiltInRoutines.PHOTO_STUDIO.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_SUMMARY)
        BuiltInRoutines.CLUB_ARRIVAL.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CLUB_ARRIVAL_SUMMARY)
        BuiltInRoutines.BATTERY_SAVER.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_BATTERY_SAVER_SUMMARY)
        BuiltInRoutines.LOW_BATTERY_ENDURANCE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_LOW_BATTERY_ENDURANCE_SUMMARY)
        BuiltInRoutines.CRITICAL_3D_PAUSE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CRITICAL_3D_PAUSE_SUMMARY)
        BuiltInRoutines.CHARGER_RESTORE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_SUMMARY)
        BuiltInRoutines.STEALTH_AWAY.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STEALTH_AWAY_SUMMARY)
        BuiltInRoutines.SAFETY_CHECK.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_SAFETY_CHECK_SUMMARY)
        BuiltInRoutines.PRIVACY_SHIELD.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PRIVACY_SHIELD_SUMMARY)
        BuiltInRoutines.COMMUTE_MODE.id -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_COMMUTE_MODE_SUMMARY)
        else -> null
    }

    /**
     * Maps each of the 17 built-in [QuickRoutineStep] entries by `(routineId, stepIndex)`
     * to its localized `@StringRes` label.
     */
    @StringRes
    fun stepLabelResOrNull(routineId: String, stepIndex: Int): Int? = when (routineId) {
        BuiltInRoutines.PHOTO_STUDIO.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_STEP_2)
            3 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PHOTO_STUDIO_STEP_3)
            else -> null
        }

        BuiltInRoutines.CLUB_ARRIVAL.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CLUB_ARRIVAL_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CLUB_ARRIVAL_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CLUB_ARRIVAL_STEP_2)
            else -> null
        }

        BuiltInRoutines.BATTERY_SAVER.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_BATTERY_SAVER_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_BATTERY_SAVER_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_BATTERY_SAVER_STEP_2)
            else -> null
        }

        BuiltInRoutines.LOW_BATTERY_ENDURANCE.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_LOW_BATTERY_ENDURANCE_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_LOW_BATTERY_ENDURANCE_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_LOW_BATTERY_ENDURANCE_STEP_2)
            else -> null
        }

        BuiltInRoutines.CRITICAL_3D_PAUSE.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CRITICAL_3D_PAUSE_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CRITICAL_3D_PAUSE_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CRITICAL_3D_PAUSE_STEP_2)
            else -> null
        }

        BuiltInRoutines.CHARGER_RESTORE.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_STEP_2)
            3 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_CHARGER_RESTORE_STEP_3)
            else -> null
        }

        BuiltInRoutines.STEALTH_AWAY.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STEALTH_AWAY_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STEALTH_AWAY_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STEALTH_AWAY_STEP_2)
            else -> null
        }

        BuiltInRoutines.SAFETY_CHECK.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_SAFETY_CHECK_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_SAFETY_CHECK_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_SAFETY_CHECK_STEP_2)
            else -> null
        }

        BuiltInRoutines.PRIVACY_SHIELD.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_PRIVACY_SHIELD_STEP_0)
            else -> null
        }

        BuiltInRoutines.COMMUTE_MODE.id -> when (stepIndex) {
            0 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_COMMUTE_MODE_STEP_0)
            1 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_COMMUTE_MODE_STEP_1)
            2 -> ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_COMMUTE_MODE_STEP_2)
            else -> null
        }

        else -> null
    }

    /**
     * Fallback step label lookup by `(toolName, rawLabel)` for built-in steps displayed
     * inside duplicated custom routines or running banners.
     */
    @StringRes
    fun builtInStepLabelResOrNull(toolName: String, rawLabel: String): Int? {
        for (builtIn in BuiltInRoutines.ALL) {
            val idx = builtIn.steps.indexOfFirst { it.toolName == toolName && it.label == rawLabel }
            if (idx >= 0) {
                return stepLabelResOrNull(builtIn.id, idx)
            }
        }
        return null
    }

    fun localizedName(context: Context, routine: QuickRoutine): String {
        val res = if (routine.isBuiltIn) nameResOrNull(routine.id) else null
        return if (res != null) context.getString(res) else routine.name
    }

    fun localizedName(context: Context, routineId: String, fallbackName: String): String {
        val res = nameResOrNull(routineId)
        return if (res != null) context.getString(res) else fallbackName
    }

    fun localizedSummary(context: Context, routine: QuickRoutine): String {
        val res = if (routine.isBuiltIn) summaryResOrNull(routine.id) else null
        return if (res != null) context.getString(res) else routine.summary
    }

    fun localizedSummary(context: Context, routineId: String, fallbackSummary: String): String {
        val res = summaryResOrNull(routineId)
        return if (res != null) context.getString(res) else fallbackSummary
    }

    fun localizedTriggerSource(context: Context, source: TriggerSource): String = when (source) {
        TriggerSource.Uri -> context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_TRIGGER_SOURCE_URI))

        TriggerSource.Nfc -> context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_TRIGGER_SOURCE_NFC))

        TriggerSource.VoiceAssistant -> context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_TRIGGER_SOURCE_VOICE_ASSISTANT))

        is TriggerSource.Qr -> {
            val cleanTitle = source.title?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanTitle != null) {
                context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.VISUAL_LENS_QR_SOURCE_WITH_TITLE), cleanTitle)
            } else {
                context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.VISUAL_LENS_QR_SOURCE))
            }
        }

        is TriggerSource.Custom -> source.label.trim().ifEmpty {
            context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_TRIGGER_SOURCE_URI))
        }
    }

    fun localizedStepLabelByIndex(
        context: Context,
        routineId: String,
        zeroBasedStepIndex: Int,
        fallbackLabel: String,
    ): String {
        val res = stepLabelResOrNull(routineId, zeroBasedStepIndex)
        return if (res != null) context.getString(res) else fallbackLabel
    }

    fun localizedCompletedSummary(
        context: Context,
        status: QuickRoutineStatus.Completed,
        localizedRoutineName: String,
    ): String {
        val defaultEnglishSummary = "${status.routineName} complete (${status.stepsExecuted} steps)"
        return if (status.summary.isBlank() || status.summary == defaultEnglishSummary) {
            context.resources.getQuantityString(
                ViewerResourceBridge.pluralRes(ViewerHostPluralKey.QUICK_ROUTINE_STATUS_COMPLETED),
                status.stepsExecuted,
                localizedRoutineName,
                status.stepsExecuted,
            )
        } else {
            status.summary
        }
    }

    fun localizedCancelledReason(
        context: Context,
        reason: String,
    ): String = when (reason) {
        QuickRoutineRunner.DEFAULT_STOP_REASON -> context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STATUS_STOPPED_BY_USER))
        QuickRoutineRunner.KILL_SWITCH_REASON -> context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STATUS_HALTED_BY_KILL_SWITCH))
        else -> reason
    }

    fun localizedFailedErrorMessage(
        context: Context,
        status: QuickRoutineStatus.Failed,
    ): String {
        val blockedEnglishMessage =
            "Blocked: Quick Routines cannot execute world-building or restricted tool '${status.failedToolName}'."
        return if (status.errorMessage == blockedEnglishMessage) {
            context.getString(ViewerResourceBridge.stringRes(ViewerHostStringKey.QUICK_ROUTINE_STATUS_BLOCKED_TOOL), status.failedToolName)
        } else {
            status.errorMessage
        }
    }

    fun localizedStepLabel(
        context: Context,
        step: QuickRoutineStep,
        routineId: String? = null,
        stepIndex: Int = -1,
    ): String {
        val byIndex = if (routineId != null && stepIndex >= 0) stepLabelResOrNull(routineId, stepIndex) else null
        val res = byIndex ?: builtInStepLabelResOrNull(step.toolName, step.label)
        return if (res != null) context.getString(res) else step.label
    }

    fun localizedStepLabelByRunningBanner(
        context: Context,
        routineId: String,
        oneBasedStepIndex: Int,
        fallbackLabel: String,
    ): String {
        val res = stepLabelResOrNull(routineId, oneBasedStepIndex - 1)
        return if (res != null) context.getString(res) else fallbackLabel
    }

    fun localizedStepsSummary(context: Context, routine: QuickRoutine): String {
        if (routine.isBuiltIn) {
            summaryResOrNull(routine.id)?.let { return context.getString(it) }
        }
        if (routine.steps.isEmpty()) return ""
        return routine.steps.mapIndexed { idx, step ->
            localizedStepLabel(context, step, routine.id.takeIf { routine.isBuiltIn }, idx)
        }.joinToString(" · ")
    }
}
