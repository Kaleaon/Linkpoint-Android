package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.viewer.data.ScriptCompileOutcome
import app.linkpoint.viewer.data.ScriptRevision
import app.linkpoint.viewer.data.ScriptRevisionKind
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.linkpointDpadCapture
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private val revisionTimestampFormatter: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT, FormatStyle.SHORT)

/** Target against which a selected revision is compared in [LslScriptRevisionHistoryDialog]. */
enum class ScriptDiffCompareMode {
    CURRENT_DRAFT,
    LIVE_SOURCE,
}

/**
 * Compact banner offered when a persisted local draft revision differs from the newly fetched
 * live in-world script source (for example after an Android process kill or disconnect).
 */
@Composable
fun LslRecoveredDraftBanner(
    timestampMs: Long,
    onRestore: () -> Unit,
    onCompare: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val formattedTime = remember(timestampMs) { formatRevisionTimestamp(timestampMs) }
    ThemedSurface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("lsl_recovered_draft_banner"),
        containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = density.itemSpacing),
            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.History,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = "${stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_recovered_draft_title)} · $formattedTime",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = density.itemSpacing,
                verticalSpacing = density.itemSpacing,
            ) {
                ThemedButton(
                    onClick = onRestore,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lsl_recovered_draft_restore"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_recovered_draft_restore))
                }
                ThemedButton(
                    onClick = onCompare,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lsl_recovered_draft_compare"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_recovered_draft_compare))
                }
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("lsl_recovered_draft_dismiss"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_recovered_draft_dismiss))
                }
            }
        }
    }
}

/**
 * Revision history, unified line diff preview, and one-tap undoable rollback dialog for the
 * LSL / SLua script editor.
 */
@Composable
fun LslScriptRevisionHistoryDialog(
    scriptName: String,
    revisions: List<ScriptRevision>,
    currentSource: String,
    baselineSource: String?,
    readOnly: Boolean,
    initialSelectedRevisionId: String? = null,
    onRollback: (ScriptRevision) -> Unit,
    onDismiss: () -> Unit,
) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current

    // null selection means "Current draft vs live source" when baselineSource is available.
    var selectedRevisionId by remember(revisions, initialSelectedRevisionId) {
        mutableStateOf(
            when {
                initialSelectedRevisionId != null && revisions.any { it.id == initialSelectedRevisionId } ->
                    initialSelectedRevisionId

                revisions.isNotEmpty() -> revisions.first().id

                else -> null
            },
        )
    }
    var compareMode by remember { mutableStateOf(ScriptDiffCompareMode.CURRENT_DRAFT) }

    val selectedRevision = remember(revisions, selectedRevisionId) {
        revisions.firstOrNull { it.id == selectedRevisionId }
    }

    val diffPair: Pair<String, String> = remember(selectedRevision, compareMode, currentSource, baselineSource) {
        if (selectedRevision == null) {
            (baselineSource ?: currentSource) to currentSource
        } else {
            when (compareMode) {
                ScriptDiffCompareMode.CURRENT_DRAFT -> selectedRevision.source to currentSource
                ScriptDiffCompareMode.LIVE_SOURCE -> (baselineSource ?: currentSource) to selectedRevision.source
            }
        }
    }
    val diffResult = remember(diffPair) {
        ScriptLineDiff.compute(oldText = diffPair.first, newText = diffPair.second)
    }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_title),
        subtitle = scriptName,
        onDismissRequest = onDismiss,
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 280.dp,
        closeTestTag = "lsl_history_close_button",
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val cs = MaterialTheme.colorScheme
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_history_dialog"),
            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            if (revisions.isEmpty() && baselineSource == null) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = density.sectionSpacing)
                        .testTag("lsl_history_empty"),
                )
            } else {
                MovableTwoPaneContainer(
                    useTwoPane = twoColumn,
                    layoutKey = Pair(twoColumn, isUnifiedScroll),
                    twoPaneModifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    },
                    stackedModifier = if (isUnifiedScroll) {
                        Modifier.fillMaxWidth()
                    } else {
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                    },
                    primaryTwoPaneModifier = { Modifier.weight(0.4f) },
                    secondaryTwoPaneModifier = { Modifier.weight(0.6f) },
                    primaryStackedModifier = {
                        if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(0.5f, fill = false)
                        }
                    },
                    secondaryStackedModifier = {
                        if (isUnifiedScroll) {
                            Modifier.fillMaxWidth()
                        } else {
                            Modifier
                                .fillMaxWidth()
                                .weight(0.5f, fill = false)
                        }
                    },
                    horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                    verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                    divider = {
                        ThemedVerticalDivider(style = ThemedDividerStyle.SUBTLE)
                    },
                    primaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("lsl_history_revisions_pane"),
                            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        ) {
                            if (selectedRevision != null && baselineSource != null) {
                                ThemedFlowActionRow(
                                    horizontalSpacing = density.itemSpacing,
                                    verticalSpacing = density.itemSpacing,
                                ) {
                                    ThemedChip(
                                        selected = compareMode == ScriptDiffCompareMode.CURRENT_DRAFT,
                                        onClick = { compareMode = ScriptDiffCompareMode.CURRENT_DRAFT },
                                        label = {
                                            Text(
                                                text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_compare_current),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        modifier = Modifier.testTag("lsl_diff_compare_current"),
                                    )
                                    ThemedChip(
                                        selected = compareMode == ScriptDiffCompareMode.LIVE_SOURCE,
                                        onClick = { compareMode = ScriptDiffCompareMode.LIVE_SOURCE },
                                        label = {
                                            Text(
                                                text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_compare_live),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                        modifier = Modifier.testTag("lsl_diff_compare_live"),
                                    )
                                }
                            }

                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveDialogListHeight(
                                        columnScope = this,
                                        unifiedScrollMaxHeight = 200.dp,
                                    )
                                    .testTag("lsl_revision_list"),
                                verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                            ) {
                                if (baselineSource != null) {
                                    item(key = "live_diff") {
                                        val isSelected = selectedRevision == null
                                        ThemedClickableSurface(
                                            onClick = { selectedRevisionId = null },
                                            selected = isSelected,
                                            color = if (isSelected) {
                                                cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
                                            } else {
                                                cs.surfaceContainerLow
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("lsl_revision_live_diff_item"),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = density.controlHorizontalPadding, vertical = density.itemSpacing),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                                            ) {
                                                Icon(
                                                    imageVector = LinkpointIcons.Action.Compare,
                                                    contentDescription = null,
                                                    tint = cs.primary,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Text(
                                                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_current_vs_live),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                    color = cs.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }

                                itemsIndexed(items = revisions, key = { _, rev -> rev.id }) { index, rev ->
                                    RevisionRowItem(
                                        revision = rev,
                                        selected = rev.id == selectedRevisionId,
                                        index = index,
                                        onSelect = { selectedRevisionId = rev.id },
                                    )
                                }
                            }
                        }
                    },
                    secondaryContent = { paneModifier ->
                        Column(
                            modifier = paneModifier.testTag("lsl_history_diff_pane"),
                            verticalArrangement = Arrangement.spacedBy(density.itemSpacing),
                        ) {
                            if (!twoColumn) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            }

                            // Diff summary header + Rollback button
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
                            ) {
                                Text(
                                    text = if (diffResult.hasChanges) {
                                        stringResource(
                                            FeatureWorldToolsR.string.world_lsl_script_editor_history_diff_summary,
                                            diffResult.addedLines,
                                            diffResult.removedLines,
                                        )
                                    } else {
                                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_diff_identical)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("lsl_diff_summary"),
                                )
                                if (selectedRevision != null && !readOnly) {
                                    ThemedButton(
                                        onClick = { onRollback(selectedRevision) },
                                        variant = ThemedButtonVariant.PRIMARY,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("lsl_revision_rollback_button"),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Action.ResetUndo,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(look.densityTokens.microSpacing))
                                        Text(
                                            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_rollback),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }

                            if (diffResult.truncated) {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_diff_truncated),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.tertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            // Unified diff preview
                            val diffListState = rememberLazyListState()
                            val hScroll = rememberScrollState()
                            val diffScrollScope = rememberCoroutineScope()
                            val composeDensity = LocalDensity.current
                            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                            LaunchedEffect(selectedRevisionId, compareMode) {
                                diffListState.scrollToItem(0, 0)
                                hScroll.scrollTo(0)
                            }
                            ThemedSurface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .adaptiveDialogListHeight(
                                        columnScope = this,
                                        unifiedScrollMinHeight = 120.dp,
                                        unifiedScrollMaxHeight = 240.dp,
                                    )
                                    .heightIn(min = 120.dp)
                                    .linkpointDpadCapture(
                                        enabled = diffResult.hasChanges,
                                        onCapturedKeyEvent = { event ->
                                            if (event.type != KeyEventType.KeyDown) {
                                                return@linkpointDpadCapture false
                                            }
                                            val verticalStepPx = with(composeDensity) { DIFF_DPAD_VERTICAL_STEP_DP.toPx() }
                                            val horizontalStepPx = with(composeDensity) { DIFF_DPAD_HORIZONTAL_STEP_DP.toPx() }
                                            val pageStepPx = (diffListState.layoutInfo.viewportSize.height * 0.85f)
                                                .takeIf { it > 0f }
                                                ?: (verticalStepPx * 4f)
                                            val horizontalSign = if (isRtl) -1f else 1f
                                            when (event.key) {
                                                Key.DirectionDown -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = diffListState.scrollBy(verticalStepPx)
                                                    }
                                                    true
                                                }

                                                Key.DirectionUp -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = diffListState.scrollBy(-verticalStepPx)
                                                    }
                                                    true
                                                }

                                                Key.PageDown -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = diffListState.scrollBy(pageStepPx)
                                                    }
                                                    true
                                                }

                                                Key.PageUp -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = diffListState.scrollBy(-pageStepPx)
                                                    }
                                                    true
                                                }

                                                Key.DirectionRight -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = hScroll.scrollBy(horizontalStepPx * horizontalSign)
                                                    }
                                                    true
                                                }

                                                Key.DirectionLeft -> {
                                                    val _ = diffScrollScope.launch {
                                                        val _ = hScroll.scrollBy(-horizontalStepPx * horizontalSign)
                                                    }
                                                    true
                                                }

                                                else -> false
                                            }
                                        },
                                    )
                                    .testTag("lsl_revision_diff_preview"),
                                containerColor = cs.surfaceContainerLowest,
                            ) {
                                if (!diffResult.hasChanges) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(density.sectionSpacing),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_diff_identical),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                } else {
                                    val gutterScale = currentEffectiveFontScale().coerceAtLeast(1f)
                                    val lineNumberGutterWidth = 36.dp * gutterScale
                                    val prefixGutterWidth = 14.dp * gutterScale
                                    val codeStyle = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = look.monoFontFamily,
                                    )
                                    val addedBg = cs.themedSubtleContainerTint(ContainerTone.SECONDARY)
                                    val removedBg = cs.themedSubtleContainerTint(ContainerTone.ERROR)
                                    LazyColumn(
                                        state = diffListState,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = density.itemSpacing),
                                    ) {
                                        diffResult.hunks.forEachIndexed { hunkIdx, hunk ->
                                            item(key = "hunk_hdr_$hunkIdx") {
                                                Text(
                                                    text = "@@ -${hunk.oldStart},${hunk.oldCount} +${hunk.newStart},${hunk.newCount} @@",
                                                    style = codeStyle,
                                                    color = cs.primary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .background(cs.surfaceContainerLow)
                                                        .padding(horizontal = density.controlHorizontalPadding, vertical = 2.dp),
                                                )
                                            }
                                            itemsIndexed(
                                                items = hunk.lines,
                                                key = { lineIdx, _ -> "hunk_${hunkIdx}_line_$lineIdx" },
                                            ) { lineIdx, line ->
                                                val prefix = when (line.kind) {
                                                    ScriptDiffLineKind.ADDED -> "+"
                                                    ScriptDiffLineKind.REMOVED -> "-"
                                                    ScriptDiffLineKind.UNCHANGED -> " "
                                                }
                                                val rowBg = when (line.kind) {
                                                    ScriptDiffLineKind.ADDED -> addedBg
                                                    ScriptDiffLineKind.REMOVED -> removedBg
                                                    ScriptDiffLineKind.UNCHANGED -> cs.surfaceContainerLowest
                                                }
                                                val prefixColor = when (line.kind) {
                                                    ScriptDiffLineKind.ADDED -> lp.ok
                                                    ScriptDiffLineKind.REMOVED -> cs.error
                                                    ScriptDiffLineKind.UNCHANGED -> lp.mutedOnSurface
                                                }
                                                val lineNoLabel = (line.newLineNumber ?: line.oldLineNumber)?.toString().orEmpty()
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .background(rowBg)
                                                        .horizontalScroll(hScroll)
                                                        .padding(horizontal = density.itemSpacing, vertical = 1.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(
                                                        text = lineNoLabel,
                                                        style = codeStyle.copy(fontFeatureSettings = "tnum"),
                                                        color = lp.mutedOnSurface,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .width(lineNumberGutterWidth)
                                                            .testTag("lsl_diff_line_no_${hunkIdx}_$lineIdx"),
                                                    )
                                                    Text(
                                                        text = prefix,
                                                        style = codeStyle,
                                                        color = prefixColor,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier
                                                            .width(prefixGutterWidth)
                                                            .testTag("lsl_diff_prefix_${hunkIdx}_$lineIdx"),
                                                    )
                                                    Text(
                                                        text = line.text,
                                                        style = codeStyle,
                                                        color = cs.onSurface,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun RevisionRowItem(
    revision: ScriptRevision,
    selected: Boolean,
    index: Int,
    onSelect: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    val kindLabel = when (revision.kind) {
        ScriptRevisionKind.AUTOSAVE ->
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_kind_autosave)

        ScriptRevisionKind.PRE_SAVE ->
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_kind_pre_save)

        ScriptRevisionKind.POST_COMPILE ->
            stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_kind_post_compile)
    }
    val formattedTime = remember(revision.timestampMs) { formatRevisionTimestamp(revision.timestampMs) }

    ThemedClickableSurface(
        onClick = onSelect,
        selected = selected,
        color = if (selected) {
            cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        } else {
            cs.surfaceContainerLow
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lsl_revision_item_$index"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.controlHorizontalPadding, vertical = density.itemSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(density.itemSpacing),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = kindLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = formattedTime,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Target badge (MONO / LSL2 / SLUA)
            Box(
                modifier = Modifier
                    .clip(look.badgeShape)
                    .background(contentCs.surfaceContainerHigh)
                    .padding(horizontal = look.densityTokens.compactSpacing, vertical = 2.dp),
            ) {
                Text(
                    text = revision.target,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // Compile outcome badge when applicable
            when (revision.compileOutcome) {
                ScriptCompileOutcome.SUCCESS -> {
                    Box(
                        modifier = Modifier
                            .clip(look.badgeShape)
                            .background(contentCs.themedSubtleContainerTint(ContainerTone.SECONDARY))
                            .padding(horizontal = look.densityTokens.compactSpacing, vertical = 2.dp)
                            .testTag("lsl_revision_badge_compiled_$index"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_badge_compiled),
                            style = MaterialTheme.typography.labelSmall,
                            color = lp.ok,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ScriptCompileOutcome.FAILURE -> {
                    val failLabel = if (revision.errorCount > 0) {
                        "${stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_badge_failed)} (${revision.errorCount})"
                    } else {
                        stringResource(FeatureWorldToolsR.string.world_lsl_script_editor_history_badge_failed)
                    }
                    Box(
                        modifier = Modifier
                            .clip(look.badgeShape)
                            .background(contentCs.themedSubtleContainerTint(ContainerTone.ERROR))
                            .padding(horizontal = look.densityTokens.compactSpacing, vertical = 2.dp)
                            .testTag("lsl_revision_badge_failed_$index"),
                    ) {
                        Text(
                            text = failLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.error,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ScriptCompileOutcome.NONE -> Unit
            }
        }
    }
}

private val DIFF_DPAD_VERTICAL_STEP_DP = 48.dp
private val DIFF_DPAD_HORIZONTAL_STEP_DP = 48.dp

internal fun formatRevisionTimestamp(timestampMs: Long): String {
    if (timestampMs <= 0L) return "—"
    return runCatching {
        Instant.ofEpochMilli(timestampMs)
            .atZone(ZoneId.systemDefault())
            .format(revisionTimestampFormatter.withLocale(Locale.getDefault()))
    }.getOrDefault("—")
}
