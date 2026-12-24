package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.mcp.QuickRoutine
import app.linkpoint.core.mcp.QuickRoutineIcon
import app.linkpoint.core.mcp.QuickRoutineStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus

/**
 * Reusable horizontal **Quick Routines** strip with live step progress and Stop/Dismiss banner.
 *
 * Shared by [QuickPrefsDrawer] and [McpControlCenterScreen] so every mobile user has one-tap
 * access to Linkpoint's curated on-device routines without starting the external MCP server.
 */
@Composable
fun QuickRoutinesSection(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    showSectionTitle: Boolean = true,
) {
    val status by host.quickRoutineStatus.collectAsStateWithLifecycle()
    val canUndoQuickRoutine by host.canUndoQuickRoutine.collectAsStateWithLifecycle()
    val killSwitchEngaged by host.mcpKillSwitchEngaged.collectAsStateWithLifecycle()
    val allRoutines by host.allRoutines.collectAsStateWithLifecycle()
    val cs = MaterialTheme.colorScheme
    val running = status as? QuickRoutineStatus.Running
    val isAnyRunning = running != null
    var showStudio by remember { mutableStateOf(false) }
    var previewRoutine by remember { mutableStateOf<QuickRoutine?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("quick_routines_section"),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (showSectionTitle) {
                ThemedSectionTitle(
                    title = stringResource(R.string.quick_routines_section_title),
                    modifier = Modifier.weight(1f),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            ThemedButton(
                onClick = { showStudio = true },
                variant = ThemedButtonVariant.TEXT,
                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 4.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("quick_routines_manage_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Sliders,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(R.string.automation_studio_title),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        FocusableHorizontalStrip(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_routines_carousel"),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (routine in allRoutines) {
                val isThisRunning = running?.routineId == routine.id
                QuickRoutineCard(
                    routine = routine,
                    isRunning = isThisRunning,
                    enabled = !isAnyRunning && !killSwitchEngaged,
                    onClick = { previewRoutine = routine },
                    modifier = Modifier.stripFocusableItem(),
                )
            }
        }

        if (killSwitchEngaged) {
            val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                containerColor = errorColors.container,
                borderColor = cs.error.copy(alpha = 0.5f),
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus(stringResource(R.string.quick_routines_kill_switch_notice))
                    .testTag("quick_routines_kill_switch_notice"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.quick_routines_kill_switch_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = errorColors.content,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = { host.resetMcpKillSwitch() },
                        variant = ThemedButtonVariant.TEXT,
                        colors = ButtonDefaults.textButtonColors(contentColor = errorColors.content),
                        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("quick_routines_kill_switch_reset_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.quick_routines_reset_kill_switch_button),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        val context = LocalContext.current
        when (val st = status) {
            QuickRoutineStatus.Idle -> Unit

            is QuickRoutineStatus.Running -> {
                val progressText = stringResource(
                    R.string.quick_routines_running_banner,
                    LocalizedQuickRoutines.localizedName(context, st.routineId, st.routineName),
                    st.stepIndex,
                    st.totalSteps,
                    LocalizedQuickRoutines.localizedStepLabelByRunningBanner(
                        context = context,
                        routineId = st.routineId,
                        oneBasedStepIndex = st.stepIndex,
                        fallbackLabel = st.stepLabel,
                    ),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.subtleContainerTint(ContainerTone.PRIMARY),
                    borderColor = cs.primary.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(progressText)
                        .testTag("quick_routine_progress_banner"),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayCircle,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ThemedButton(
                            onClick = { host.stopQuickRoutine() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cs.errorContainer,
                                contentColor = cs.onErrorContainer,
                            ),
                            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = 6.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("quick_routine_stop_button"),
                        ) {
                            Text(
                                text = stringResource(R.string.quick_routines_stop_button),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }

            is QuickRoutineStatus.Completed -> {
                val showUndo = canUndoQuickRoutine && st.stepsExecuted > 0
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.subtleContainerTint(ContainerTone.SECONDARY),
                    borderColor = cs.secondary.copy(alpha = 0.45f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(st.summary)
                        .testTag("quick_routine_status_banner"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = cs.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = st.summary,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        ThemedFlowActionRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                        ) {
                            if (showUndo) {
                                ThemedButton(
                                    onClick = { host.undoLastQuickRoutine() },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_routine_undo_button"),
                                ) {
                                    Text(stringResource(R.string.quick_routines_undo_button))
                                }
                            }
                            ThemedButton(
                                onClick = { host.dismissQuickRoutineStatus() },
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("quick_routine_dismiss_button"),
                            ) {
                                Text(stringResource(R.string.quick_routines_dismiss_button))
                            }
                        }
                    }
                }
            }

            is QuickRoutineStatus.Cancelled -> {
                val cancelledText = stringResource(
                    R.string.quick_routines_cancelled_banner,
                    LocalizedQuickRoutines.localizedName(context, st.routineId, st.routineName),
                    st.reason,
                )
                val targetRoutine = allRoutines.firstOrNull { it.id == st.routineId }
                val showRetry = targetRoutine != null && !killSwitchEngaged
                val showUndo = canUndoQuickRoutine && st.completedSteps > 0
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.subtleContainerTint(ContainerTone.ERROR),
                    borderColor = cs.error.copy(alpha = 0.5f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(cancelledText)
                        .testTag("quick_routine_status_banner"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = cs.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = cancelledText,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onErrorContainer,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        ThemedFlowActionRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                        ) {
                            if (showRetry) {
                                ThemedButton(
                                    onClick = { host.startQuickRoutine(targetRoutine) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_routine_retry_button"),
                                ) {
                                    Text(stringResource(R.string.quick_routines_retry_button))
                                }
                            }
                            if (showUndo) {
                                ThemedButton(
                                    onClick = { host.undoLastQuickRoutine() },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_routine_undo_button"),
                                ) {
                                    Text(stringResource(R.string.quick_routines_undo_button))
                                }
                            }
                            ThemedButton(
                                onClick = { host.dismissQuickRoutineStatus() },
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("quick_routine_dismiss_button"),
                            ) {
                                Text(stringResource(R.string.quick_routines_dismiss_button))
                            }
                        }
                    }
                }
            }

            is QuickRoutineStatus.Failed -> {
                val failedText = stringResource(
                    R.string.quick_routines_failed_banner,
                    LocalizedQuickRoutines.localizedName(context, st.routineId, st.routineName),
                    st.failedStepIndex,
                    LocalizedQuickRoutines.localizedStepLabelByRunningBanner(
                        context = context,
                        routineId = st.routineId,
                        oneBasedStepIndex = st.failedStepIndex,
                        fallbackLabel = st.failedStepLabel,
                    ),
                    st.errorMessage,
                )
                val targetRoutine = allRoutines.firstOrNull { it.id == st.routineId }
                val showRetry = targetRoutine != null && !killSwitchEngaged
                val showUndo = canUndoQuickRoutine && st.failedStepIndex > 1
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = cs.subtleContainerTint(ContainerTone.ERROR),
                    borderColor = cs.error.copy(alpha = 0.6f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(failedText)
                        .testTag("quick_routine_status_banner"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = cs.error,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = failedText,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onErrorContainer,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        ThemedFlowActionRow(
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
                        ) {
                            if (showRetry) {
                                ThemedButton(
                                    onClick = { host.startQuickRoutine(targetRoutine) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_routine_retry_button"),
                                ) {
                                    Text(stringResource(R.string.quick_routines_retry_button))
                                }
                            }
                            if (showUndo) {
                                ThemedButton(
                                    onClick = { host.undoLastQuickRoutine() },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("quick_routine_undo_button"),
                                ) {
                                    Text(stringResource(R.string.quick_routines_undo_button))
                                }
                            }
                            ThemedButton(
                                onClick = { host.dismissQuickRoutineStatus() },
                                variant = ThemedButtonVariant.TEXT,
                                contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("quick_routine_dismiss_button"),
                            ) {
                                Text(stringResource(R.string.quick_routines_dismiss_button))
                            }
                        }
                    }
                }
            }
        }
    }

    val selectedPreviewRoutine = previewRoutine
    if (selectedPreviewRoutine != null) {
        QuickRoutinePreviewDialog(
            routine = selectedPreviewRoutine,
            canRun = !isAnyRunning && !killSwitchEngaged,
            onDismiss = { previewRoutine = null },
            onConfirmRun = {
                previewRoutine = null
                host.startQuickRoutine(selectedPreviewRoutine)
            },
        )
    }

    if (showStudio) {
        RoutinesAndRulesDialog(
            host = host,
            onDismiss = { showStudio = false },
        )
    }
}

@Composable
private fun QuickRoutinePreviewDialog(
    routine: QuickRoutine,
    canRun: Boolean,
    onDismiss: () -> Unit,
    onConfirmRun: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val localizedName = LocalizedQuickRoutines.localizedName(context, routine)
    val localizedSummary = LocalizedQuickRoutines.localizedSummary(context, routine)
    val routineIdForSteps = routine.id.takeIf { routine.isBuiltIn }

    ThemedDialog(
        title = localizedName,
        onDismissRequest = onDismiss,
        showCloseButton = true,
        closeTestTag = "quick_routine_preview_close_button",
        modifier = Modifier.testTag("quick_routine_preview_dialog"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("quick_routine_preview_cancel_button"),
            ) {
                Text(stringResource(R.string.quick_routines_preview_cancel_button))
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirmRun,
                enabled = canRun,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("quick_routine_preview_run_button"),
            ) {
                Text(stringResource(R.string.quick_routines_preview_run_button))
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (localizedSummary.isNotBlank()) {
                Text(
                    text = localizedSummary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurface,
                    modifier = Modifier.testTag("quick_routine_preview_summary"),
                )
            }
            Text(
                text = stringResource(R.string.quick_routines_preview_steps_heading),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                routine.steps.forEachIndexed { index, step ->
                    val stepLabel = LocalizedQuickRoutines.localizedStepLabel(
                        context = context,
                        step = step,
                        routineId = routineIdForSteps,
                        stepIndex = index,
                    )
                    Text(
                        text = stringResource(
                            R.string.quick_routines_preview_step_item,
                            index + 1,
                            stepLabel,
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurface,
                        modifier = Modifier.testTag("quick_routine_preview_step_$index"),
                    )
                }
            }
            Text(
                text = stringResource(R.string.quick_routines_preview_undo_note),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("quick_routine_preview_undo_note"),
            )
        }
    }
}

@Composable
private fun QuickRoutineCard(
    routine: QuickRoutine,
    isRunning: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val containerColor = if (isRunning) {
        cs.subtleContainerTint(ContainerTone.PRIMARY)
    } else {
        cs.surfaceContainerHigh
    }
    val borderColor = if (isRunning) {
        cs.primary
    } else {
        cs.outlineVariant.copy(alpha = 0.5f)
    }
    val stepCountLabel = if (isRunning) {
        pluralStringResource(R.plurals.quick_routines_step_count_running, routine.steps.size, routine.steps.size)
    } else {
        pluralStringResource(R.plurals.quick_routines_step_count, routine.steps.size, routine.steps.size)
    }

    ThemedClickableSurface(
        onClick = onClick,
        enabled = enabled,
        shape = LocalLinkpointLook.current.cardShape,
        color = containerColor,
        border = LocalLinkpointLook.current.borderStroke(borderColor),
        modifier = modifier
            .width(136.dp)
            .defaultMinSize(minHeight = 48.dp)
            .testTag("quick_routine_card_${routine.id}"),
    ) {
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Icon(
                imageVector = routine.icon.toMaterialIcon(),
                contentDescription = null,
                tint = if (isRunning) cs.primary else cs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = routine.localizedName(),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled || isRunning) cs.onSurface else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stepCountLabel,
                style = MaterialTheme.typography.labelSmall,
                color = if (isRunning) cs.primary else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun QuickRoutineIcon.toMaterialIcon(): ImageVector = when (this) {
    QuickRoutineIcon.PHOTO_CAMERA -> LinkpointIcons.Media.Camera
    QuickRoutineIcon.MUSIC_NOTE -> Icons.Filled.MusicNote
    QuickRoutineIcon.BATTERY_SAVER -> Icons.Filled.BatterySaver
    QuickRoutineIcon.DARK_MODE -> Icons.Filled.DarkMode
    QuickRoutineIcon.SHIELD -> LinkpointIcons.System.PermissionsShield
    QuickRoutineIcon.CHECKROOM -> LinkpointIcons.Avatar.Outfit
    QuickRoutineIcon.ACCESSIBILITY -> LinkpointIcons.System.Accessibility
    QuickRoutineIcon.WB_SUNNY -> LinkpointIcons.World.EnvironmentSun
    QuickRoutineIcon.PLACE -> Icons.Filled.Place
    QuickRoutineIcon.TUNE -> LinkpointIcons.System.Sliders
    QuickRoutineIcon.AUTO_AWESOME -> LinkpointIcons.System.EffectsSparkle
}
