package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.InWorldColladaExportOutcome
import app.linkpoint.core.scene.InWorldColladaExportPhase
import app.linkpoint.core.scene.InWorldColladaExportProgress
import app.linkpoint.core.scene.InWorldColladaExportRequest
import app.linkpoint.core.scene.InWorldColladaOutputFormat
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpExportAuditReport
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant

/** Active export format tab inside the unified object export modal dialog. */
enum class ObjectExportFormatTab {
    BACKUP_OXP,
    COLLADA_DAE,
}

@Composable
internal fun ObjectExportFormatTabBar(
    selectedTab: ObjectExportFormatTab,
    enabled: Boolean,
    onSelectTab: (ObjectExportFormatTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val oxpLabel = stringResource(R.string.world_object_export_tab_oxp)
    val daeLabel = stringResource(R.string.world_object_export_tab_dae)
    val options = listOf(
        ThemedSegmentedOption(
            value = ObjectExportFormatTab.BACKUP_OXP,
            label = oxpLabel,
            enabled = enabled,
            testTag = "object_export_tab_oxp",
        ),
        ThemedSegmentedOption(
            value = ObjectExportFormatTab.COLLADA_DAE,
            label = daeLabel,
            enabled = enabled,
            testTag = "object_export_tab_dae",
        ),
    )
    ThemedSegmentedSelector(
        options = options,
        selectedValue = selectedTab,
        onSelect = onSelectTab,
        modifier = modifier.fillMaxWidth(),
        role = Role.Tab,
        fillMaxWidth = true,
        scrollable = false,
        containerTestTag = "object_export_format_tabs",
    )
}

@Composable
internal fun ColladaExportSummaryCard(
    report: OxpExportAuditReport,
    fallbackName: String,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val permittedTexturesCount = report.permittedAssets.count {
        it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE
    }
    val totalTexturesCount = report.assetEntries.count {
        it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE
    }
    val blockedTexturesCount = totalTexturesCount - permittedTexturesCount
    val isColladaFullyPermitted = report.canExportAnything &&
        report.blockedPrims.isEmpty() &&
        blockedTexturesCount == 0

    val badgeTone = when {
        isColladaFullyPermitted -> StatusBadgeTone.POSITIVE
        report.canExportAnything -> StatusBadgeTone.WARNING
        else -> StatusBadgeTone.ERROR
    }
    val badgeLabel = when {
        isColladaFullyPermitted -> stringResource(R.string.world_oxp_backup_badge_full)
        report.canExportAnything -> stringResource(R.string.world_oxp_backup_badge_partial)
        else -> stringResource(R.string.world_oxp_backup_badge_blocked)
    }
    val badgeIcon = when {
        isColladaFullyPermitted -> LinkpointIcons.System.PermissionsShield
        report.canExportAnything -> LinkpointIcons.Status.Warning
        else -> LinkpointIcons.Action.BlockBan
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_summary_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = report.rootName.ifBlank { fallbackName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                )
                ThemedStatusBadge(
                    label = badgeLabel,
                    icon = badgeIcon,
                    tone = badgeTone,
                    modifier = Modifier.testTag("oxp_backup_permission_badge"),
                )
            }
            Text(
                text = stringResource(
                    R.string.world_collada_export_summary_counts,
                    pluralStringResource(
                        R.plurals.world_collada_export_permitted_prim_ratio,
                        report.primEntries.size,
                        report.permittedPrims.size,
                        report.primEntries.size,
                    ),
                    pluralStringResource(
                        R.plurals.world_collada_export_permitted_texture_ratio,
                        totalTexturesCount,
                        permittedTexturesCount,
                        totalTexturesCount,
                    ),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("collada_export_summary_counts"),
            )
        }
    }
}

@Composable
internal fun ColladaExportOptionsCard(
    request: InWorldColladaExportRequest,
    onRequestChange: (InWorldColladaExportRequest) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_options_card"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(R.string.world_collada_export_options_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
            )

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_collada_export_output_format_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = density.compactSpacing,
                ) {
                    ThemedChip(
                        selected = request.outputFormat == InWorldColladaOutputFormat.SINGLE_DAE,
                        onClick = {
                            onRequestChange(request.copy(outputFormat = InWorldColladaOutputFormat.SINGLE_DAE))
                        },
                        label = { Text(stringResource(R.string.offline_build_collada_format_single_dae)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_format_single_dae"),
                    )
                    ThemedChip(
                        selected = request.outputFormat == InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
                        onClick = {
                            onRequestChange(request.copy(outputFormat = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE))
                        },
                        label = { Text(stringResource(R.string.offline_build_collada_format_lod_zip)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_format_lod_zip"),
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                Text(
                    text = stringResource(R.string.offline_build_collada_face_policy_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalSpacing = density.compactSpacing,
                ) {
                    ThemedChip(
                        selected = request.faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                        onClick = {
                            onRequestChange(
                                request.copy(faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES),
                            )
                        },
                        label = { Text(stringResource(R.string.offline_build_collada_policy_split)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_policy_split"),
                    )
                    ThemedChip(
                        selected = request.faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                        onClick = {
                            onRequestChange(
                                request.copy(faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES),
                            )
                        },
                        label = { Text(stringResource(R.string.offline_build_collada_policy_remap)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_policy_remap"),
                    )
                    ThemedChip(
                        selected = request.faceLimitPolicy == PrimToColladaExporter.FaceLimitPolicy.FAIL,
                        onClick = {
                            onRequestChange(
                                request.copy(faceLimitPolicy = PrimToColladaExporter.FaceLimitPolicy.FAIL),
                            )
                        },
                        label = { Text(stringResource(R.string.offline_build_collada_policy_fail)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("collada_export_policy_fail"),
                    )
                }
            }

            ThemedHorizontalDivider()

            ThemedSwitchRow(
                title = stringResource(R.string.world_collada_export_center_at_root_title),
                checked = request.centerAtRoot,
                onCheckedChange = { checked ->
                    onRequestChange(request.copy(centerAtRoot = checked))
                },
                modifier = Modifier.testTag("collada_export_center_at_root_toggle"),
            )

            ThemedHorizontalDivider()

            ThemedSwitchRow(
                title = stringResource(R.string.world_collada_export_include_textures_title),
                summary = stringResource(R.string.world_collada_export_include_textures_summary),
                checked = request.includePermittedTextures,
                onCheckedChange = { checked ->
                    onRequestChange(request.copy(includePermittedTextures = checked))
                },
                modifier = Modifier.testTag("collada_export_include_textures_toggle"),
            )
        }
    }
}

@Composable
internal fun ColladaExportProgressCard(progress: InWorldColladaExportProgress) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    val phaseText = when (progress.phase) {
        InWorldColladaExportPhase.DOWNLOADING_TEXTURES ->
            stringResource(
                R.string.world_oxp_backup_phase_downloading,
                progress.downloadedTexturesCount.coerceAtLeast(1),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        InWorldColladaExportPhase.WRITING_COLLADA ->
            stringResource(R.string.world_collada_export_phase_writing)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_progress_card"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CrystalLoader(
                modifier = Modifier.size(22.dp),
                variant = CrystalLoaderVariant.Inline,
            )
            Text(
                text = phaseText,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun ColladaExportOutcomeSection(outcome: InWorldColladaExportOutcome) {
    val context = LocalContext.current
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is InWorldColladaExportOutcome.Completed -> {
                val message = if (outcome.summary.isZipArchive) {
                    stringResource(
                        R.string.world_collada_export_completed_zip_summary,
                        pluralStringResource(
                            R.plurals.world_collada_export_prim_count,
                            outcome.summary.primCount,
                            outcome.summary.primCount,
                        ),
                        pluralStringResource(
                            R.plurals.world_collada_export_texture_count,
                            outcome.summary.textureCount,
                            outcome.summary.textureCount,
                        ),
                        pluralStringResource(
                            R.plurals.world_collada_export_file_count,
                            outcome.summary.fileCount,
                            outcome.summary.fileCount,
                        ),
                    )
                } else {
                    stringResource(
                        R.string.world_collada_export_completed_dae_summary,
                        pluralStringResource(
                            R.plurals.world_collada_export_prim_count,
                            outcome.summary.primCount,
                            outcome.summary.primCount,
                        ),
                        pluralStringResource(
                            R.plurals.world_collada_export_triangle_count,
                            outcome.summary.triangleCount,
                            outcome.summary.triangleCount,
                        ),
                    )
                }
                ThemedInlineStatusBanner(
                    message = message,
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
                if (outcome.excludedPrimsCount > 0 || outcome.excludedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = stringResource(
                            R.string.world_collada_export_completed_with_skips,
                            pluralStringResource(
                                R.plurals.world_collada_export_restricted_prim_count,
                                outcome.excludedPrimsCount,
                                outcome.excludedPrimsCount,
                            ),
                            pluralStringResource(
                                R.plurals.world_collada_export_restricted_texture_count,
                                outcome.excludedTexturesCount,
                                outcome.excludedTexturesCount,
                            ),
                        ),
                        tone = StatusBadgeTone.WARNING,
                    )
                }
            }

            is InWorldColladaExportOutcome.Blocked -> {
                ThemedInlineStatusBanner(
                    message = stringResource(R.string.world_oxp_backup_blocked_banner),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_cancelled_summary,
                        outcome.downloadedTexturesCount,
                        outcome.totalTexturesCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.world_oxp_backup_interrupted_summary,
                        outcome.downloadedTexturesCount,
                        outcome.totalTexturesCount,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.LimitExceeded -> {
                val maxMb = (outcome.maxBytes / (1024L * 1024L)).coerceAtLeast(1L)
                val message = if (outcome.isEntryLimit) {
                    stringResource(
                        R.string.world_oxp_backup_entry_limit_exceeded_summary,
                        outcome.assetLabel.orEmpty().ifBlank { "—" },
                        maxMb,
                    )
                } else {
                    stringResource(
                        R.string.world_oxp_backup_limit_exceeded_summary,
                        maxMb,
                        outcome.downloadedTexturesCount,
                        outcome.totalTexturesCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = message,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Failed -> {
                val cause = outcome.cause
                val detail = when (cause) {
                    is PrimToColladaExporter.FaceLimitExceededException ->
                        stringResource(
                            R.string.offline_build_collada_face_limit_error,
                            cause.primName,
                            cause.faceCount,
                            cause.maxFaces,
                        )

                    else -> cause.toUserFacingError(context = context, logTag = "ObjectBackupExportDialog")
                }
                ThemedInlineStatusBanner(
                    message = stringResource(
                        R.string.offline_build_collada_export_failed,
                        detail,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }
        }
    }
}
