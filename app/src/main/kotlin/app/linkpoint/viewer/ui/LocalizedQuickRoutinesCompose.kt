package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineStep

@Composable
internal fun QuickRoutine.localizedName(): String {
    val res = if (isBuiltIn) LocalizedQuickRoutines.nameResOrNull(id) else null
    return if (res != null) stringResource(res) else name
}

@Composable
internal fun QuickRoutine.localizedSummary(): String {
    val res = if (isBuiltIn) LocalizedQuickRoutines.summaryResOrNull(id) else null
    return if (res != null) stringResource(res) else summary
}

@Composable
internal fun QuickRoutineStep.localizedLabel(routineId: String? = null, stepIndex: Int = -1): String {
    val byIndex = if (routineId != null && stepIndex >= 0) {
        LocalizedQuickRoutines.stepLabelResOrNull(routineId, stepIndex)
    } else {
        null
    }
    val res = byIndex ?: LocalizedQuickRoutines.builtInStepLabelResOrNull(toolName, label)
    return if (res != null) stringResource(res) else label
}
