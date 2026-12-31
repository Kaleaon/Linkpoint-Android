package app.linkpoint.viewer.ui

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface

@Composable
fun UriRoutineTriggerConfirmDialogContent(
    trigger: app.linkpoint.viewer.PendingRoutineTrigger,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val sourceLabel = LocalizedQuickRoutines.localizedTriggerSource(context, trigger.triggerSource)
    val isKnownRoutine = !trigger.routineName.isNullOrBlank()
    val displayName = if (isKnownRoutine) {
        val rawName = trigger.routineName.orEmpty()
        if (trigger.isBuiltIn) {
            LocalizedQuickRoutines.localizedName(context, trigger.routineId, rawName)
        } else {
            rawName
        }
    } else {
        trigger.routineId
    }
    val displaySummary = trigger.routineSummary?.takeIf { it.isNotBlank() }?.let { rawSummary ->
        if (trigger.isBuiltIn) {
            LocalizedQuickRoutines.localizedSummary(context, trigger.routineId, rawSummary)
        } else {
            rawSummary
        }
    }
    val displaySteps = trigger.stepSummaries.mapIndexed { index, rawLabel ->
        if (trigger.isBuiltIn) {
            LocalizedQuickRoutines.localizedStepLabelByIndex(
                context = context,
                routineId = trigger.routineId,
                zeroBasedStepIndex = index,
                fallbackLabel = rawLabel,
            )
        } else {
            rawLabel
        }
    }

    ThemedDialog(
        title = stringResource(WorldToolsR.string.uri_routine_confirm_title),
        subtitle = stringResource(WorldToolsR.string.uri_routine_confirm_subtitle, sourceLabel),
        accentColor = cs.primary,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("uri_routine_trigger_confirm_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_routine_trigger_cancel"),
            ) {
                Text(stringResource(UiComponentsR.string.shell_login_cancel))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = isKnownRoutine,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("uri_routine_trigger_confirm"),
            ) {
                Text(stringResource(WorldToolsR.string.uri_routine_confirm_run))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (isKnownRoutine) {
            Text(
                text = stringResource(WorldToolsR.string.uri_routine_confirm_body, sourceLabel),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            ThemedSurface(
                shape = LocalLinkpointLook.current.cardShape,
                containerColor = contentCs.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = contentCs.onSurface,
                    )
                    displaySummary?.let { summary ->
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    if (displaySteps.isNotEmpty()) {
                        Text(
                            text = stringResource(WorldToolsR.string.uri_routine_confirm_steps_header, displaySteps.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                        displaySteps.forEachIndexed { index, stepLabel ->
                            Text(
                                text = "${index + 1}. $stepLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurface,
                            )
                        }
                    }
                }
            }
        } else {
            Text(
                text = stringResource(
                    WorldToolsR.string.uri_routine_confirm_unknown_body,
                    trigger.routineId,
                    sourceLabel,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
        }
    }
}
