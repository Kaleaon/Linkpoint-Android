package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Checkroom
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.TryOnAttachmentDiffEntry
import app.linkpoint.core.TryOnAttachmentDiffKind
import app.linkpoint.core.TryOnComplexitySummary
import app.linkpoint.core.TryOnWearableDiffEntry
import app.linkpoint.core.TryOnWearableDiffKind
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TryOnSessionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs

/**
 * Stateful host that observes [ViewerHost.tryOnSession], keeps its diff synchronized with live
 * wearables, attachments, scene revisions, and ARC updates, and renders both [TryOnFloatingBar]
 * and the expandable [TryOnDiffBottomSheet].
 */
@Composable
internal fun TryOnSandboxBannerHost(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 560.dp,
) {
    val tryOnSession by host.tryOnSession.collectAsStateWithLifecycle()
    val session = tryOnSession ?: return
    val wornWearables by host.session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by host.session.wornAttachmentIds.collectAsStateWithLifecycle()
    val structuralRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val selfComplexity by host.selfAvatarComplexity.collectAsStateWithLifecycle()
    val maxComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val performHaptic = rememberHapticPerformer()
    var diffSheetExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(wornWearables, wornAttachmentIds, structuralRevision, selfComplexity) {
        host.refreshTryOnDiff()
    }

    TryOnFloatingBar(
        state = session,
        onExpandDiff = { diffSheetExpanded = true },
        onRevert = {
            performHaptic(HapticEffect.CHIP_TAP)
            scope.launch {
                val _ = host.revertTryOnSession()
            }
        },
        onKeep = {
            performHaptic(HapticEffect.CONFIRM)
            diffSheetExpanded = false
            host.keepTryOnSession()
        },
        maxWidth = maxWidth,
        modifier = modifier,
    )

    if (diffSheetExpanded) {
        TryOnDiffBottomSheet(
            state = session,
            maxAvatarComplexity = maxComplexity,
            onDismiss = { diffSheetExpanded = false },
            onRevert = {
                performHaptic(HapticEffect.CHIP_TAP)
                scope.launch {
                    val result = host.revertTryOnSession()
                    if (result.isFullRevert) {
                        diffSheetExpanded = false
                    }
                }
            },
            onKeep = {
                performHaptic(HapticEffect.CONFIRM)
                diffSheetExpanded = false
                host.keepTryOnSession()
            },
            onToggleAttachment = { entry ->
                performHaptic(HapticEffect.CHIP_TAP)
                scope.launch {
                    val _ = host.toggleTryOnAttachmentDiff(entry)
                }
            },
            onToggleWearable = { entry ->
                performHaptic(HapticEffect.CHIP_TAP)
                scope.launch {
                    val _ = host.toggleTryOnWearableDiff(entry)
                }
            },
            onDismissNotice = host::dismissTryOnNotice,
        )
    }
}

/**
 * Compact floating Try-On Bar pinned over the World viewport or Outfits screen while a try-on
 * session is active. Matches the approved Stitch dark-mode HUD design with Checkroom icon,
 * active demo title, changed slot count + ARC delta subtitle, and compact Revert/Keep pills.
 */
@Composable
internal fun TryOnFloatingBar(
    state: TryOnSessionState,
    onExpandDiff: () -> Unit,
    onRevert: () -> Unit,
    onKeep: () -> Unit,
    modifier: Modifier = Modifier,
    maxWidth: Dp = 560.dp,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val slotsLabel = pluralStringResource(
        R.plurals.try_on_slots_changed,
        state.diff.changedSlotCount,
        state.diff.changedSlotCount,
    )
    val arcDeltaLabel = formatArcDeltaLabel(state.diff.complexity.deltaArc, numberFormat)
    val subtitleText = stringResource(R.string.try_on_bar_subtitle, slotsLabel, arcDeltaLabel)
    val expandCd = stringResource(R.string.try_on_bar_expand_cd, state.activeDemoName)

    Surface(
        shape = look.cardShape,
        color = cs.surfaceContainer.copy(alpha = 0.92f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 4.dp,
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .testTag("try_on_floating_bar"),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .audioClickable(role = Role.Button, onClick = onExpandDiff)
                    .semantics { contentDescription = expandCd }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(look.buttonShape)
                        .background(cs.surfaceContainerHigh.copy(alpha = 0.85f))
                        .border(1.dp, cs.outlineVariant.copy(alpha = 0.45f), look.buttonShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Checkroom,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.try_on_bar_title, state.activeDemoName),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("try_on_bar_title"),
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("try_on_bar_subtitle"),
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onRevert,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_bar_revert_button"),
                    ) {
                        Text(
                            text = stringResource(
                                if (state.isReverting) R.string.try_on_action_reverting else R.string.try_on_action_revert,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                    ThemedButton(
                        onClick = onKeep,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_bar_keep_button"),
                    ) {
                        Text(
                            text = stringResource(R.string.try_on_action_keep),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }
                }
            }

            if (!state.lastNotice.isNullOrBlank()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (state.lastNoticeIsError) {
                                cs.errorContainer.copy(alpha = 0.85f)
                            } else {
                                cs.surfaceContainerHigh
                            },
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .linkpointAssertiveAlert()
                        .testTag("try_on_bar_notice"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = if (state.lastNoticeIsError) cs.onErrorContainer else cs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = state.lastNotice,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.lastNoticeIsError) cs.onErrorContainer else cs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Expanded Material 3 dark bottom sheet listing every displaced attachment point, changed wearable
 * or BoM alpha layer, and total + per-attachment ARC complexity impact, with per-item remove or
 * restore toggles.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TryOnDiffBottomSheet(
    state: TryOnSessionState,
    maxAvatarComplexity: Int = AvatarComplexity.DEFAULT_MAX_COMPLEXITY,
    onDismiss: () -> Unit,
    onRevert: () -> Unit,
    onKeep: () -> Unit,
    onToggleAttachment: (TryOnAttachmentDiffEntry) -> Unit,
    onToggleWearable: (TryOnWearableDiffEntry) -> Unit,
    onDismissNotice: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val numberFormat = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = stringResource(R.string.try_on_diff_sheet_title),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 20.dp)
                .testTag("try_on_diff_sheet"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.try_on_diff_sheet_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("try_on_diff_close_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.try_on_diff_close_cd),
                        tint = cs.onSurfaceVariant,
                    )
                }
            }

            ThemedHorizontalDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!state.lastNotice.isNullOrBlank()) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.TILE,
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointAssertiveAlert()
                            .testTag("try_on_diff_notice_banner"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ErrorOutline,
                                contentDescription = null,
                                tint = cs.error,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = state.lastNotice,
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                            ThemedIconButton(
                                onClick = onDismissNotice,
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = stringResource(R.string.try_on_diff_close_cd),
                                    tint = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                // Section 1: Displaced Attachments
                if (state.diff.attachmentDiffs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.try_on_diff_attachments_section_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("try_on_diff_attachments_section"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                state.diff.attachmentDiffs.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        ThemedHorizontalDivider()
                                    }
                                    TryOnAttachmentDiffRow(
                                        entry = entry,
                                        numberFormat = numberFormat,
                                        onToggle = { onToggleAttachment(entry) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Section 2: Wearable & Alpha Layers
                if (state.diff.wearableDiffs.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = stringResource(R.string.try_on_diff_wearables_section_title),
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant,
                        )
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("try_on_diff_wearables_section"),
                        ) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                state.diff.wearableDiffs.forEachIndexed { index, entry ->
                                    if (index > 0) {
                                        ThemedHorizontalDivider()
                                    }
                                    TryOnWearableDiffRow(
                                        entry = entry,
                                        onToggle = { onToggleWearable(entry) },
                                    )
                                }
                            }
                        }
                    }
                }

                if (!state.diff.hasChanges) {
                    Text(
                        text = stringResource(R.string.try_on_diff_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("try_on_diff_empty_state"),
                    )
                }

                // Section 3: Complexity Impact
                TryOnComplexityImpactSection(
                    complexity = state.diff.complexity,
                    maxAvatarComplexity = maxAvatarComplexity,
                    numberFormat = numberFormat,
                )

                // Footer actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedButton(
                        onClick = onRevert,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_diff_revert_button"),
                    ) {
                        Text(
                            stringResource(
                                if (state.isReverting) R.string.try_on_action_reverting else R.string.try_on_action_revert,
                            ),
                        )
                    }
                    ThemedButton(
                        onClick = onKeep,
                        enabled = !state.isReverting,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("try_on_diff_keep_button"),
                    ) {
                        Text(stringResource(R.string.try_on_action_keep))
                    }
                }
            }
        }
    }
}

@Composable
private fun TryOnAttachmentDiffRow(
    entry: TryOnAttachmentDiffEntry,
    numberFormat: NumberFormat,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val descriptionText = when (entry.kind) {
        TryOnAttachmentDiffKind.DISPLACED -> stringResource(
            R.string.try_on_diff_attachment_replaced,
            entry.addedName ?: "—",
            entry.displacedName ?: "—",
        )

        TryOnAttachmentDiffKind.ADDED -> stringResource(
            R.string.try_on_diff_attachment_added,
            entry.addedName ?: "—",
        )

        TryOnAttachmentDiffKind.REMOVED -> stringResource(
            R.string.try_on_diff_attachment_removed,
            entry.displacedName ?: "—",
        )
    }
    val actionTargetName = entry.addedName ?: entry.displacedName ?: entry.pointLabel
    val isRemoveAction = entry.kind == TryOnAttachmentDiffKind.ADDED
    val toggleCd = stringResource(
        if (isRemoveAction) R.string.try_on_action_remove_item_cd else R.string.try_on_action_restore_item_cd,
        actionTargetName,
    )
    val arcText = formatArcDeltaLabel(entry.arcDelta, numberFormat)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
            .testTag("try_on_diff_attachment_row_${entry.pointId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = entry.pointLabel,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = descriptionText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = arcText,
            style = MaterialTheme.typography.labelMedium,
            color = cs.secondary,
            maxLines = 1,
        )
        ThemedIconButton(
            onClick = onToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("try_on_diff_attachment_toggle_${entry.pointId}"),
        ) {
            Icon(
                imageVector = if (isRemoveAction) Icons.Filled.RemoveCircleOutline else Icons.Filled.Restore,
                contentDescription = toggleCd,
                tint = cs.primary,
            )
        }
    }
}

@Composable
private fun TryOnWearableDiffRow(
    entry: TryOnWearableDiffEntry,
    onToggle: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val slotLabel = stringResource(entry.slot.labelRes())
    val descriptionText = when (entry.kind) {
        TryOnWearableDiffKind.ADDED -> stringResource(
            R.string.try_on_diff_wearable_added_layer,
            entry.itemName,
            (entry.currentLayerIndex ?: 0) + 1,
        )

        TryOnWearableDiffKind.REMOVED -> stringResource(
            R.string.try_on_diff_wearable_hidden,
            entry.itemName,
        )

        TryOnWearableDiffKind.REPLACED -> stringResource(
            R.string.try_on_diff_wearable_replaced,
            entry.itemName,
            entry.previousItemName ?: "—",
        )

        TryOnWearableDiffKind.LAYER_REORDERED -> stringResource(
            R.string.try_on_diff_wearable_reordered,
            entry.itemName,
            (entry.previousLayerIndex ?: 0) + 1,
            (entry.currentLayerIndex ?: 0) + 1,
        )
    }
    val isRemoveAction = entry.kind == TryOnWearableDiffKind.ADDED
    val toggleCd = stringResource(
        if (isRemoveAction) R.string.try_on_action_remove_item_cd else R.string.try_on_action_restore_item_cd,
        entry.itemName,
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
            .testTag("try_on_diff_wearable_row_${entry.slot.code}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = slotLabel,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = descriptionText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            imageVector = if (entry.kind == TryOnWearableDiffKind.REMOVED) {
                Icons.Filled.VisibilityOff
            } else {
                Icons.Filled.Layers
            },
            contentDescription = null,
            tint = if (entry.kind == TryOnWearableDiffKind.REMOVED) cs.onSurfaceVariant else cs.primary,
            modifier = Modifier.size(18.dp),
        )
        ThemedIconButton(
            onClick = onToggle,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("try_on_diff_wearable_toggle_${entry.slot.code}"),
        ) {
            Icon(
                imageVector = if (isRemoveAction) Icons.Filled.RemoveCircleOutline else Icons.Filled.Restore,
                contentDescription = toggleCd,
                tint = cs.primary,
            )
        }
    }
}

@Composable
private fun TryOnComplexityImpactSection(
    complexity: TryOnComplexitySummary,
    maxAvatarComplexity: Int,
    numberFormat: NumberFormat,
) {
    val cs = MaterialTheme.colorScheme
    val baselineText = complexity.baselineArc?.let { numberFormat.format(it) } ?: "—"
    val currentText = complexity.currentArc?.let { numberFormat.format(it) } ?: "—"
    val percentText = complexity.percentDelta?.let { pct ->
        if (pct >= 0) {
            stringResource(R.string.try_on_complexity_percent_positive, pct)
        } else {
            stringResource(R.string.try_on_complexity_percent_negative, abs(pct))
        }
    } ?: "—"
    val ceiling = maxAvatarComplexity.takeIf { it > 0 } ?: AvatarComplexity.DEFAULT_MAX_COMPLEXITY
    val progress = ((complexity.currentArc ?: 0).toFloat() / ceiling.toFloat()).coerceIn(0f, 1f)

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.try_on_complexity_section_title),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        ThemedSurface(
            role = ThemedSurfaceRole.TILE,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("try_on_diff_complexity_section"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(
                            R.string.try_on_complexity_baseline_to_current,
                            baselineText,
                            currentText,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text(
                        text = percentText,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.secondary,
                        maxLines = 1,
                    )
                }
                LinearProgressIndicator(
                    progress = { progress },
                    color = cs.secondaryContainer,
                    trackColor = cs.surfaceContainerHighest,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
            }
        }
    }
}

@Composable
private fun formatArcDeltaLabel(
    deltaArc: Int?,
    numberFormat: NumberFormat,
): String = when {
    deltaArc == null -> stringResource(R.string.try_on_arc_delta_unknown)
    deltaArc >= 0 -> stringResource(R.string.try_on_arc_delta_positive, numberFormat.format(deltaArc))
    else -> stringResource(R.string.try_on_arc_delta_negative, numberFormat.format(abs(deltaArc)))
}
