package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HourglassEmpty
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.BulkScriptRecompileItemResult
import app.linkpoint.core.model.BulkScriptRecompileItemState
import app.linkpoint.core.model.BulkScriptRecompileProgress
import app.linkpoint.core.model.BulkScriptRecompileSkipReason
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

internal fun recompileLogMaxHeight(windowHeightPx: Int, density: Density): Dp = with(density) {
    if (windowHeightPx.toDp() < 480.dp) 160.dp else 320.dp
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BuildStudioBulkScriptRecompileSheet(
    scriptItems: List<TaskInventoryItem>,
    objId: UUID,
    boxName: String,
    session: ViewerSession,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val capabilityProfile by session.gridCapabilityProfile.collectAsStateWithLifecycle()
    val supportsSlua = capabilityProfile.supportsSlua
    var selectedTarget by rememberSaveable(objId.toString()) { mutableStateOf(ScriptTarget.MONO) }
    var progress by remember(objId) { mutableStateOf<BulkScriptRecompileProgress?>(null) }
    var activeJob by remember(objId) { mutableStateOf<Job?>(null) }
    val isCompiling = activeJob?.isActive == true

    LaunchedEffect(supportsSlua) {
        if (!supportsSlua && selectedTarget == ScriptTarget.SLUA) {
            selectedTarget = ScriptTarget.MONO
        }
    }

    LaunchedEffect(isConnected) {
        if (!isConnected && activeJob?.isActive == true) {
            activeJob?.cancel()
        }
    }

    DisposableEffect(objId) {
        onDispose {
            activeJob?.cancel()
        }
    }

    fun startRecompile() {
        if (isCompiling) return
        if (!isConnected) {
            onStatus(disconnectedMsg, true)
            return
        }
        val target = selectedTarget
        activeJob = scope.launch {
            try {
                val result = session.recompileTaskScripts(
                    taskId = objId,
                    scripts = scriptItems,
                    target = target,
                    onProgress = { snapshot -> progress = snapshot },
                )
                progress = result
                val summary = if (result.cancelled) {
                    context.resources.getQuantityString(
                        R.plurals.world_build_studio_scripts_recompile_cancelled_summary,
                        result.totalCount,
                        result.compiledCount,
                        result.totalCount,
                    )
                } else {
                    context.getString(
                        R.string.world_build_studio_scripts_recompile_summary,
                        result.compiledCount,
                        result.skippedCount,
                        result.failedCount,
                    )
                }
                onStatus(summary, result.failedCount > 0 || result.cancelled)
            } catch (ce: CancellationException) {
                val latest = progress
                if (latest != null) {
                    val cancelledSnapshot = latest.copy(cancelled = true, currentIndex = null)
                    progress = cancelledSnapshot
                    onStatus(
                        context.resources.getQuantityString(
                            R.plurals.world_build_studio_scripts_recompile_cancelled_summary,
                            cancelledSnapshot.totalCount,
                            cancelledSnapshot.compiledCount,
                            cancelledSnapshot.totalCount,
                        ),
                        true,
                    )
                }
                throw ce
            } catch (err: Exception) {
                val msg = if (err is IllegalStateException) {
                    disconnectedMsg
                } else {
                    err.message?.takeIf(String::isNotBlank)
                        ?: context.getString(R.string.world_build_studio_scripts_recompile_status_failed_fallback)
                }
                onStatus(msg, true)
            } finally {
                activeJob = null
            }
        }
    }

    ThemedBottomSheet(
        onDismissRequest = {
            activeJob?.cancel()
            onDismiss()
        },
        title = stringResource(R.string.world_build_studio_scripts_recompile_title),
        subtitle = pluralStringResource(
            R.plurals.world_build_studio_scripts_recompile_subtitle,
            scriptItems.size,
            boxName,
            scriptItems.size,
        ),
        closeTestTag = "contents_scripts_recompile_close",
        closeContentDescription = stringResource(R.string.world_build_studio_scripts_recompile_close_cd),
        scrollableBody = true,
        modifier = Modifier.testTag("contents_scripts_recompile_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_build_studio_scripts_recompile_target_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth().selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    ThemedChip(
                        selected = selectedTarget == ScriptTarget.MONO,
                        enabled = !isCompiling,
                        onClick = { selectedTarget = ScriptTarget.MONO },
                        label = { Text(stringResource(R.string.world_lsl_script_editor_mono)) },
                        modifier = Modifier.testTag("contents_scripts_recompile_target_mono"),
                    )
                    ThemedChip(
                        selected = selectedTarget == ScriptTarget.LSL2,
                        enabled = !isCompiling,
                        onClick = { selectedTarget = ScriptTarget.LSL2 },
                        label = { Text(stringResource(R.string.world_build_studio_scripts_recompile_target_lsl2)) },
                        modifier = Modifier.testTag("contents_scripts_recompile_target_lsl2"),
                    )
                    if (supportsSlua) {
                        ThemedChip(
                            selected = selectedTarget == ScriptTarget.SLUA,
                            enabled = !isCompiling,
                            onClick = { selectedTarget = ScriptTarget.SLUA },
                            label = { Text(stringResource(R.string.world_lsl_script_editor_slua)) },
                            modifier = Modifier.testTag("contents_scripts_recompile_target_slua"),
                        )
                    }
                }
            }

            val currentProgress = progress
            if (currentProgress != null) {
                val total = currentProgress.totalCount.coerceAtLeast(1)
                val fraction = (currentProgress.completedCount.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                val percent = (fraction * 100f).roundToInt()
                val progressHeading = when {
                    currentProgress.cancelled -> pluralStringResource(
                        R.plurals.world_build_studio_scripts_recompile_cancelled_summary,
                        currentProgress.totalCount,
                        currentProgress.compiledCount,
                        currentProgress.totalCount,
                    )

                    currentProgress.isFinished -> stringResource(
                        R.string.world_build_studio_scripts_recompile_summary,
                        currentProgress.compiledCount,
                        currentProgress.skippedCount,
                        currentProgress.failedCount,
                    )

                    else -> {
                        val activeStep = (currentProgress.currentIndex ?: currentProgress.completedCount)
                            .coerceIn(0, total - 1) + 1
                        pluralStringResource(
                            R.plurals.world_build_studio_scripts_recompile_progress,
                            currentProgress.totalCount,
                            activeStep,
                            currentProgress.totalCount,
                        )
                    }
                }
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("contents_scripts_recompile_progress_section"),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = progressHeading,
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f).testTag("contents_scripts_recompile_progress_label"),
                        )
                        Text(
                            text = stringResource(R.string.world_build_studio_scripts_recompile_percent, percent),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.primary,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                        )
                    }
                    ThemedLinearTrack(
                        progress = fraction,
                        height = 8.dp,
                        contentDescription = stringResource(R.string.world_build_studio_scripts_recompile_progress_cd),
                        modifier = Modifier.fillMaxWidth().testTag("contents_scripts_recompile_progress_bar"),
                    )
                }
            }

            val displayRows = currentProgress?.results ?: scriptItems.map { item ->
                BulkScriptRecompileItemResult(
                    itemId = item.itemId,
                    itemName = item.name,
                    state = BulkScriptRecompileItemState.PENDING,
                    target = selectedTarget,
                )
            }
            val maxLogHeight = recompileLogMaxHeight(
                windowHeightPx = LocalWindowInfo.current.containerSize.height,
                density = LocalDensity.current,
            )
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.surfaceContainerLow,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxLogHeight)
                    .testTag("contents_scripts_recompile_log"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    displayRows.forEachIndexed { index, row ->
                        if (index > 0) {
                            ThemedHorizontalDivider()
                        }
                        BuildStudioRecompileLogRow(row = row)
                    }
                }
            }

            if (isCompiling) {
                ThemedButton(
                    onClick = { activeJob?.cancel() },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("contents_scripts_recompile_cancel"),
                ) {
                    Text(stringResource(R.string.world_build_studio_scripts_recompile_cancel))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    if (currentProgress == null) {
                        ThemedButton(
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("contents_scripts_recompile_cancel"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_scripts_recompile_cancel))
                        }
                        ThemedButton(
                            enabled = isConnected,
                            onClick = { startRecompile() },
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("contents_scripts_recompile_start"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_scripts_recompile_start))
                        }
                    } else {
                        ThemedButton(
                            enabled = isConnected,
                            onClick = { startRecompile() },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("contents_scripts_recompile_start"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_scripts_recompile_all))
                        }
                        ThemedButton(
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("contents_scripts_recompile_done"),
                        ) {
                            Text(stringResource(R.string.world_build_studio_scripts_recompile_done))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BuildStudioRecompileLogRow(row: BulkScriptRecompileItemResult) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val targetLabel = when (row.target) {
        ScriptTarget.MONO -> stringResource(R.string.world_lsl_script_editor_mono)
        ScriptTarget.LSL2 -> stringResource(R.string.world_build_studio_scripts_recompile_target_lsl2)
        ScriptTarget.SLUA -> stringResource(R.string.world_lsl_script_editor_slua)
    }
    val statusText = when (row.state) {
        BulkScriptRecompileItemState.PENDING ->
            stringResource(R.string.world_build_studio_scripts_recompile_status_queued)

        BulkScriptRecompileItemState.COMPILING ->
            stringResource(R.string.world_build_studio_scripts_recompile_status_compiling)

        BulkScriptRecompileItemState.COMPILED ->
            stringResource(R.string.world_build_studio_scripts_recompile_status_compiled, targetLabel)

        BulkScriptRecompileItemState.SKIPPED -> when (row.skipReason) {
            BulkScriptRecompileSkipReason.INSUFFICIENT_PERMISSIONS ->
                stringResource(R.string.world_build_studio_scripts_recompile_status_skipped_permissions)

            BulkScriptRecompileSkipReason.LANGUAGE_MISMATCH ->
                stringResource(R.string.world_build_studio_scripts_recompile_status_skipped_language)

            BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
            null,
            -> stringResource(R.string.world_build_studio_scripts_recompile_status_skipped_no_modify)
        }

        BulkScriptRecompileItemState.FAILED ->
            stringResource(R.string.world_build_studio_scripts_recompile_status_failed)
    }
    val statusColor = when (row.state) {
        BulkScriptRecompileItemState.COMPILED -> cs.secondary

        BulkScriptRecompileItemState.FAILED -> cs.error

        BulkScriptRecompileItemState.SKIPPED -> cs.tertiary

        BulkScriptRecompileItemState.COMPILING,
        BulkScriptRecompileItemState.PENDING,
        -> cs.onSurfaceVariant
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
            .testTag("contents_scripts_recompile_row_${row.itemId}"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (row.state) {
                BulkScriptRecompileItemState.COMPILED -> Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = null,
                    tint = cs.secondary,
                    modifier = Modifier.size(20.dp),
                )

                BulkScriptRecompileItemState.FAILED -> Icon(
                    imageVector = Icons.Filled.ErrorOutline,
                    contentDescription = null,
                    tint = cs.error,
                    modifier = Modifier.size(20.dp),
                )

                BulkScriptRecompileItemState.SKIPPED -> Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = null,
                    tint = cs.tertiary,
                    modifier = Modifier.size(20.dp),
                )

                BulkScriptRecompileItemState.COMPILING -> LinkpointLoadingState(
                    layout = LinkpointLoadingLayout.Inline,
                    size = 18.dp,
                    label = null,
                    contentDescription = statusText,
                )

                BulkScriptRecompileItemState.PENDING -> Icon(
                    imageVector = Icons.Filled.HourglassEmpty,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = row.itemName,
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor,
                )
            }
        }
        if (row.state == BulkScriptRecompileItemState.FAILED) {
            val detail = row.detailMessage
            val errorBody = when {
                row.errors.isNotEmpty() -> row.errors.joinToString("\n")
                !detail.isNullOrBlank() -> detail
                else -> stringResource(R.string.world_build_studio_scripts_recompile_status_failed_fallback)
            }
            val look = LocalLinkpointLook.current
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.errorContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = LocalLinkpointDensity.current.controlHorizontalPadding + LocalLinkpointDensity.current.listSpacing),
            ) {
                Text(
                    text = errorBody,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                    color = cs.onErrorContainer,
                    modifier = Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                        .testTag("contents_scripts_recompile_error_${row.itemId}"),
                )
            }
        }
    }
}
