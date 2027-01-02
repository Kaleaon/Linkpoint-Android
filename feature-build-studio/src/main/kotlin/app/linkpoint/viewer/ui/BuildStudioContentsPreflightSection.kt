package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BoxItemAuditResult
import app.linkpoint.core.model.BoxPackagingWarning
import app.linkpoint.core.model.BoxPermissionPreset
import app.linkpoint.core.model.BoxPreflightAuditReport
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import java.util.UUID
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun BuildStudioPreflightSummaryStrip(
    report: BoxPreflightAuditReport,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onSelectPreset: (BoxPermissionPreset) -> Unit,
    canFixPermissions: Boolean,
    onRequestFixAll: () -> Unit,
    onOpenBulkContentPermissions: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens
    val statusText = if (report.isClean) {
        stringResource(BuildStudioR.string.world_build_studio_preflight_status_ready)
    } else {
        stringResource(BuildStudioR.string.world_build_studio_preflight_status_attention)
    }
    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = PaddingValues(
            horizontal = density.listSpacing,
            vertical = density.menuItemVerticalPadding,
        ),
        modifier = Modifier.fillMaxWidth().testTag("contents_preflight_strip"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    Icon(
                        imageVector = if (report.hasCriticalLeak) {
                            LinkpointIcons.Status.Warning
                        } else if (report.isClean) {
                            LinkpointIcons.Status.Confirm
                        } else {
                            LinkpointIcons.Status.SecurityAlert
                        },
                        contentDescription = null,
                        tint = when {
                            report.hasCriticalLeak -> contentCs.error
                            report.isClean -> lp.ok
                            else -> lp.warn
                        },
                        modifier = Modifier.size(18.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_preflight_title),
                            style = MaterialTheme.typography.labelLarge,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.labelSmall,
                            color = when {
                                report.hasCriticalLeak -> contentCs.error
                                report.isClean -> lp.ok
                                else -> contentCs.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("contents_preflight_status"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onToggleExpanded,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("contents_preflight_toggle"),
                ) {
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(
                            if (expanded) {
                                BuildStudioR.string.world_build_studio_preflight_collapse_cd
                            } else {
                                BuildStudioR.string.world_build_studio_preflight_expand_cd
                            },
                        ),
                    )
                }
            }
            if (expanded) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_preflight_preset_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    for (preset in BoxPermissionPreset.entries) {
                        ThemedChip(
                            onClick = { onSelectPreset(preset) },
                            selected = report.preset == preset,
                            label = { Text(presetLabel(preset)) },
                            modifier = Modifier.testTag(presetTestTag(preset)),
                        )
                    }
                }
                if (report.hasCriticalLeak) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_studio_preflight_leak_alert",
                            "Copy+Transfer leak detected on %1\$d item. Buyers could both copy and resell it.",
                            "Copy+Transfer leaks detected on %1\$d items. Buyers could both copy and resell them.",
                            report.leakCount,
                            report.leakCount,
                        ),
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.Warning,
                        modifier = Modifier.testTag("contents_preflight_leak_banner"),
                    )
                }
                if (report.packagingWarnings.isNotEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("contents_preflight_packaging_warnings"),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        for (warning in report.packagingWarnings) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(packagingWarningTestTag(warning)),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Warning,
                                    contentDescription = null,
                                    tint = lp.warn,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = packagingWarningLabel(warning),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                if (report.mismatchCount > 0 || onOpenBulkContentPermissions != null) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    ) {
                        if (report.mismatchCount > 0) {
                            ThemedButton(
                                enabled = canFixPermissions && report.fixableItems.isNotEmpty(),
                                onClick = onRequestFixAll,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_preflight_fix_all"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_preflight_fix_all))
                            }
                        }
                        if (onOpenBulkContentPermissions != null) {
                            ThemedButton(
                                onClick = onOpenBulkContentPermissions,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("contents_preflight_bulk_perms"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_short))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NextOwnerPermissionBadges(
    itemId: UUID,
    itemAudit: BoxItemAuditResult,
    badgeMLabel: String,
    badgeCLabel: String,
    badgeTLabel: String,
    contentDescriptionText: String,
) {
    val cs = MaterialTheme.colorScheme
    val micro = LocalLinkpointLook.current.densityTokens.microSpacing
    Row(
        modifier = Modifier
            .semantics(mergeDescendants = true) {
                contentDescription = contentDescriptionText
            }
            .testTag("contents_item_perms_$itemId"),
        horizontalArrangement = Arrangement.spacedBy(micro),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PermissionBitBadge(
            letter = badgeMLabel,
            granted = itemAudit.nextOwnerModify,
            isLeakBit = false,
            cs = cs,
        )
        PermissionBitBadge(
            letter = badgeCLabel,
            granted = itemAudit.nextOwnerCopy,
            isLeakBit = itemAudit.hasCopyTransferLeak,
            cs = cs,
        )
        PermissionBitBadge(
            letter = badgeTLabel,
            granted = itemAudit.nextOwnerTransfer,
            isLeakBit = itemAudit.hasCopyTransferLeak,
            cs = cs,
        )
    }
}

@Composable
internal fun PermissionBitBadge(
    letter: String,
    granted: Boolean,
    isLeakBit: Boolean,
    cs: androidx.compose.material3.ColorScheme,
) {
    val bg = when {
        granted && isLeakBit -> cs.error
        granted -> cs.primaryContainer
        else -> cs.surfaceContainerHigh
    }
    val fg = when {
        granted && isLeakBit -> cs.onError
        granted -> cs.onPrimaryContainer
        else -> cs.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .defaultMinSize(minWidth = 22.dp, minHeight = 20.dp)
            .clip(LocalLinkpointLook.current.badgeShape)
            .background(bg)
            .padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = letter,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (granted) FontWeight.Bold else FontWeight.Normal,
            ),
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun PreflightInlineTag(
    label: String,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .clip(LocalLinkpointLook.current.badgeShape)
            .background(containerColor)
            .padding(horizontal = LocalLinkpointDensity.current.hudChipHorizontalPadding, vertical = 2.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun presetLabel(preset: BoxPermissionPreset): String = when (preset) {
    BoxPermissionPreset.COPY_NO_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_copy_no_trans)
    BoxPermissionPreset.MOD_COPY_NO_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_mod_copy_no_trans)
    BoxPermissionPreset.NO_COPY_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_no_copy_trans)
    BoxPermissionPreset.MOD_NO_COPY_TRANSFER -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_mod_no_copy_trans)
    BoxPermissionPreset.FULL_PERM -> stringResource(BuildStudioR.string.world_build_studio_preflight_preset_full_perm)
}

internal fun presetTestTag(preset: BoxPermissionPreset): String = when (preset) {
    BoxPermissionPreset.COPY_NO_TRANSFER -> "contents_preflight_preset_copy_no_transfer"
    BoxPermissionPreset.MOD_COPY_NO_TRANSFER -> "contents_preflight_preset_mod_copy_no_transfer"
    BoxPermissionPreset.NO_COPY_TRANSFER -> "contents_preflight_preset_no_copy_transfer"
    BoxPermissionPreset.MOD_NO_COPY_TRANSFER -> "contents_preflight_preset_mod_no_copy_transfer"
    BoxPermissionPreset.FULL_PERM -> "contents_preflight_preset_full_perm"
}

@Composable
internal fun packagingWarningLabel(warning: BoxPackagingWarning): String = when (warning) {
    BoxPackagingWarning.DEFAULT_OR_BLANK_NAME -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_default_name)
    BoxPackagingWarning.MISSING_UNPACKER_SCRIPT -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_script)
    BoxPackagingWarning.MISSING_LANDMARK -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_landmark)
    BoxPackagingWarning.MISSING_NOTECARD -> stringResource(BuildStudioR.string.world_build_studio_preflight_warning_missing_notecard)
}

internal fun packagingWarningTestTag(warning: BoxPackagingWarning): String = when (warning) {
    BoxPackagingWarning.DEFAULT_OR_BLANK_NAME -> "contents_preflight_warning_default_name"
    BoxPackagingWarning.MISSING_UNPACKER_SCRIPT -> "contents_preflight_warning_missing_script"
    BoxPackagingWarning.MISSING_LANDMARK -> "contents_preflight_warning_missing_landmark"
    BoxPackagingWarning.MISSING_NOTECARD -> "contents_preflight_warning_missing_notecard"
}
