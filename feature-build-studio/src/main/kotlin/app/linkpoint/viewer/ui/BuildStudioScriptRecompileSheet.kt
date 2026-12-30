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
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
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
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.roundToInt

fun recompileLogMaxHeight(windowHeight: Dp): Dp = if (windowHeight < 480.dp) 160.dp else 320.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildStudioBulkScriptRecompileSheet(
    scriptItems: List<TaskInventoryItem>,
    objId: UUID,
    boxName: String,
    session: ViewerSession,
    isConnected: Boolean,
    disconnectedMsg: String,
    onStatus: (String, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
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
                        ViewerResourceBridge.pluralResByName("world_build_studio_scripts_recompile_cancelled_summary", "Cancelled · %1\$d of %2\$d script compiled", "Cancelled · %1\$d of %2\$d scripts compiled"),
                        result.totalCount,
                        result.compiledCount,
                        result.totalCount,
                    )
                } else {
                    context.getString(
                        ViewerResourceBridge.stringResByName("world_build_studio_scripts_recompile_summary", "Compiled %1\$d · Skipped %2\$d · Failed %3\$d"),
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
                            ViewerResourceBridge.pluralResByName("world_build_studio_scripts_recompile_cancelled_summary", "Cancelled · %1\$d of %2\$d script compiled", "Cancelled · %1\$d of %2\$d scripts compiled"),
                            cancelledSnapshot.totalCount,
                            cancelledSnapshot.compiledCount,
                            cancelledSnapshot.totalCount,
                        ),
                        true,
                    )
                }
                throw ce
            } catch (err: Exception) {
                val msg = when {
                    err is IllegalStateException && !session.rlva.canViewScript() ->
                        context.getString(ViewerResourceBridge.stringResByName("core_notice_rlva_viewscript_restricted", "Viewing or editing scripts is blocked by RLVa restrictions."))

                    err is IllegalStateException ->
                        disconnectedMsg

                    else ->
                        err.message?.takeIf(String::isNotBlank)
                            ?: context.getString(ViewerResourceBridge.stringResByName("world_build_studio_scripts_recompile_status_failed_fallback", "Compilation failed"))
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
        title = viewerStringResource("world_build_studio_scripts_recompile_title", "Recompile Scripts"),
        subtitle = viewerPluralStringResource(
            "world_build_studio_scripts_recompile_subtitle",
            "%1\$s · %2\$d script",
            "%1\$s · %2\$d scripts",
            scriptItems.size,
            boxName,
            scriptItems.size,
        ),
        closeTestTag = "contents_scripts_recompile_close",
        closeContentDescription = viewerStringResource("world_build_studio_scripts_recompile_close_cd", "Close recompile sheet"),
        scrollableBody = true,
        modifier = Modifier.testTag("contents_scripts_recompile_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                Text(
                    text = viewerStringResource("world_build_studio_scripts_recompile_target_label", "Target Runtime"),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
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
                        label = { Text(viewerStringResource("world_lsl_script_editor_mono", "Mono")) },
                        modifier = Modifier.testTag("contents_scripts_recompile_target_mono"),
                    )
                    ThemedChip(
                        selected = selectedTarget == ScriptTarget.LSL2,
                        enabled = !isCompiling,
                        onClick = { selectedTarget = ScriptTarget.LSL2 },
                        label = { Text(viewerStringResource("world_build_studio_scripts_recompile_target_lsl2", "Legacy LSL (LSO)")) },
                        modifier = Modifier.testTag("contents_scripts_recompile_target_lsl2"),
                    )
                    if (supportsSlua) {
                        ThemedChip(
                            selected = selectedTarget == ScriptTarget.SLUA,
                            enabled = !isCompiling,
                            onClick = { selectedTarget = ScriptTarget.SLUA },
                            label = { Text(viewerStringResource("world_lsl_script_editor_slua", "SLua")) },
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
                    currentProgress.cancelled -> viewerPluralStringResource(
                        "world_build_studio_scripts_recompile_cancelled_summary",
                        "Cancelled · %1\$d of %2\$d script compiled",
                        "Cancelled · %1\$d of %2\$d scripts compiled",
                        currentProgress.totalCount,
                        currentProgress.compiledCount,
                        currentProgress.totalCount,
                    )

                    currentProgress.isFinished -> viewerStringResource(
                        "world_build_studio_scripts_recompile_summary",
                        "Compiled %1\$d · Skipped %2\$d · Failed %3\$d",
                        currentProgress.compiledCount,
                        currentProgress.skippedCount,
                        currentProgress.failedCount,
                    )

                    else -> {
                        val activeStep = (currentProgress.currentIndex ?: currentProgress.completedCount)
                            .coerceIn(0, total - 1) + 1
                        viewerPluralStringResource(
                            "world_build_studio_scripts_recompile_progress",
                            "Compiling %1\$d of %2\$d script…",
                            "Compiling %1\$d of %2\$d scripts…",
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
                            color = contentCs.onSurface,
                            modifier = Modifier.weight(1f).testTag("contents_scripts_recompile_progress_label"),
                        )
                        Text(
                            text = viewerStringResource("world_build_studio_scripts_recompile_percent", "%1\$d%%", percent),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.primary,
                            modifier = Modifier.padding(start = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                        )
                    }
                    ThemedLinearTrack(
                        progress = fraction,
                        height = 8.dp,
                        contentDescription = viewerStringResource("world_build_studio_scripts_recompile_progress_cd", "Script recompilation progress"),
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
            val maxLogHeight = recompileLogMaxHeight(rememberWindowHeightDp())
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = contentCs.surfaceContainerLow,
                shape = LocalLinkpointLook.current.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxLogHeight)
                    .testTag("contents_scripts_recompile_log"),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .compactChromeAdaptiveVerticalScroll(),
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
                    Text(viewerStringResource("world_build_studio_scripts_recompile_cancel", "Cancel"))
                }
            } else {
                val actions = if (currentProgress == null) {
                    listOf(
                        AdaptiveCardButtonAction(
                            label = viewerStringResource("world_build_studio_scripts_recompile_cancel", "Cancel"),
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = "contents_scripts_recompile_cancel",
                        ),
                        AdaptiveCardButtonAction(
                            label = viewerStringResource("world_build_studio_scripts_recompile_start", "Start Recompile"),
                            onClick = { startRecompile() },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.PRIMARY,
                            testTag = "contents_scripts_recompile_start",
                        ),
                    )
                } else {
                    listOf(
                        AdaptiveCardButtonAction(
                            label = viewerStringResource("world_build_studio_scripts_recompile_all", "Recompile"),
                            onClick = { startRecompile() },
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = "contents_scripts_recompile_start",
                        ),
                        AdaptiveCardButtonAction(
                            label = viewerStringResource("world_build_studio_scripts_recompile_done", "Done"),
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.PRIMARY,
                            testTag = "contents_scripts_recompile_done",
                        ),
                    )
                }
                AdaptiveCardActionBar(
                    actions = actions,
                    strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                    horizontalSpacing = densityTokens.listSpacing,
                    verticalSpacing = densityTokens.listSpacing,
                )
            }
        }
    }
}

@Composable
fun BuildStudioRecompileLogRow(row: BulkScriptRecompileItemResult) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val targetLabel = when (row.target) {
        ScriptTarget.MONO -> viewerStringResource("world_lsl_script_editor_mono", "Mono")
        ScriptTarget.LSL2 -> viewerStringResource("world_build_studio_scripts_recompile_target_lsl2", "Legacy LSL (LSO)")
        ScriptTarget.SLUA -> viewerStringResource("world_lsl_script_editor_slua", "SLua")
    }
    val statusText = when (row.state) {
        BulkScriptRecompileItemState.PENDING ->
            viewerStringResource("world_build_studio_scripts_recompile_status_queued", "Queued")

        BulkScriptRecompileItemState.COMPILING ->
            viewerStringResource("world_build_studio_scripts_recompile_status_compiling", "Compiling…")

        BulkScriptRecompileItemState.COMPILED ->
            viewerStringResource("world_build_studio_scripts_recompile_status_compiled", "Compiled (%1\$s)", targetLabel)

        BulkScriptRecompileItemState.SKIPPED -> when (row.skipReason) {
            BulkScriptRecompileSkipReason.INSUFFICIENT_PERMISSIONS ->
                viewerStringResource("world_build_studio_scripts_recompile_status_skipped_permissions", "Skipped · Insufficient permissions")

            BulkScriptRecompileSkipReason.LANGUAGE_MISMATCH ->
                viewerStringResource("world_build_studio_scripts_recompile_status_skipped_language", "Skipped · Target language mismatch")

            BulkScriptRecompileSkipReason.EXPERIENCE_UNAUTHORIZED ->
                viewerStringResource("world_build_studio_scripts_recompile_status_skipped_experience_unauthorized", "Skipped · Unauthorized Experience")

            BulkScriptRecompileSkipReason.NO_MODIFY_PERMISSION,
            null,
            -> viewerStringResource("world_build_studio_scripts_recompile_status_skipped_no_modify", "Skipped · No modify permission")
        }

        BulkScriptRecompileItemState.FAILED ->
            viewerStringResource("world_build_studio_scripts_recompile_status_failed", "Failed")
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
                    imageVector = LinkpointIcons.Status.CheckCircle,
                    contentDescription = null,
                    tint = cs.secondary,
                    modifier = Modifier.size(20.dp),
                )

                BulkScriptRecompileItemState.FAILED -> Icon(
                    imageVector = LinkpointIcons.Status.ErrorOutline,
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
                    imageVector = LinkpointIcons.Status.HourglassEmpty,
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
                else -> viewerStringResource("world_build_studio_scripts_recompile_status_failed_fallback", "Compilation failed")
            }
            val look = LocalLinkpointLook.current
            ThemedSurface(
                role = ThemedSurfaceRole.TILE,
                containerColor = cs.errorContainer,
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
