package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.InWorldColladaExportOutcome
import app.linkpoint.core.scene.InWorldColladaExportPhase
import app.linkpoint.core.scene.InWorldColladaExportProgress
import app.linkpoint.core.scene.InWorldColladaOutputFormat
import app.linkpoint.core.scene.OxpArchiveCodec
import app.linkpoint.core.scene.OxpExportAuditReport
import app.linkpoint.core.scene.PrimToColladaExporter
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/** Format tabs inside the unified Export Object modal dialog. */
internal enum class ObjectExportTab {
    BACKUP_OXP,
    COLLADA_DAE,
}

@Composable
internal fun ObjectExportColladaSummaryCard(
    report: OxpExportAuditReport,
    fallbackName: String,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val textureEntries = report.assetEntries.filter { it.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE }
    val permittedTexturesCount = textureEntries.count { it.eligibility.allowed }
    val isColladaFullyPermitted = report.canExportAnything &&
        report.blockedPrims.isEmpty() &&
        textureEntries.all { it.eligibility.allowed }

    val badgeTone = when {
        isColladaFullyPermitted -> StatusBadgeTone.POSITIVE
        report.canExportAnything -> StatusBadgeTone.WARNING
        else -> StatusBadgeTone.ERROR
    }
    val badgeLabel = when {
        isColladaFullyPermitted -> viewerStringResource("world_oxp_backup_badge_full", "Full Export Permitted")
        report.canExportAnything -> viewerStringResource("world_oxp_backup_badge_partial", "Partial Export (Restricted Excluded)")
        else -> viewerStringResource("world_oxp_backup_badge_blocked", "Export Blocked")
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
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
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
                    color = contentCs.onSurface,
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
                    modifier = Modifier.testTag("collada_export_permission_badge"),
                )
            }
            Text(
                text = pluralStringResource(
                    BuildStudioR.plurals.world_collada_export_summary_counts,
                    report.primEntries.size,
                    report.permittedPrims.size,
                    report.primEntries.size,
                    permittedTexturesCount,
                    textureEntries.size,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("collada_export_summary_counts"),
            )
        }
    }
}

@Composable
internal fun ObjectExportColladaOptionsCard(
    outputFormat: InWorldColladaOutputFormat,
    onOutputFormatChange: (InWorldColladaOutputFormat) -> Unit,
    faceLimitPolicy: PrimToColladaExporter.FaceLimitPolicy,
    onFaceLimitPolicyChange: (PrimToColladaExporter.FaceLimitPolicy) -> Unit,
    centerAtRoot: Boolean,
    onCenterAtRootChange: (Boolean) -> Unit,
    includePermittedTextures: Boolean,
    onIncludePermittedTexturesChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_options_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_collada_export_options_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
            )

            Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
                Text(
                    text = stringResource(BuildStudioR.string.world_collada_export_output_format_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = InWorldColladaOutputFormat.SINGLE_DAE,
                            label = stringResource(BuildStudioR.string.offline_build_collada_format_single_dae),
                            testTag = "collada_export_format_single_dae",
                        ),
                        ThemedSegmentedOption(
                            value = InWorldColladaOutputFormat.LOD_ZIP_PACKAGE,
                            label = viewerStringResource("offline_build_collada_format_lod_zip", "4-LOD + Physics .zip"),
                            testTag = "collada_export_format_lod_zip",
                        ),
                    ),
                    selectedValue = outputFormat,
                    onSelect = onOutputFormatChange,
                    role = Role.RadioButton,
                    wrapContentRows = true,
                    compact = true,
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(density.compactSpacing)) {
                Text(
                    text = stringResource(BuildStudioR.string.world_collada_export_face_policy_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = PrimToColladaExporter.FaceLimitPolicy.SPLIT_MESHES,
                            label = viewerStringResource("offline_build_collada_policy_split", "Split meshes"),
                            testTag = "collada_export_policy_split",
                        ),
                        ThemedSegmentedOption(
                            value = PrimToColladaExporter.FaceLimitPolicy.REMAP_EXCESS_FACES,
                            label = viewerStringResource("offline_build_collada_policy_remap", "Remap excess"),
                            testTag = "collada_export_policy_remap",
                        ),
                        ThemedSegmentedOption(
                            value = PrimToColladaExporter.FaceLimitPolicy.FAIL,
                            label = viewerStringResource("offline_build_collada_policy_fail", "Fail (>8 faces)"),
                            testTag = "collada_export_policy_fail",
                        ),
                    ),
                    selectedValue = faceLimitPolicy,
                    onSelect = onFaceLimitPolicyChange,
                    role = Role.RadioButton,
                    wrapContentRows = true,
                    compact = true,
                )
            }

            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_collada_export_center_at_root_title),
                checked = centerAtRoot,
                onCheckedChange = onCenterAtRootChange,
                modifier = Modifier.testTag("collada_export_center_root_toggle"),
            )
            ThemedHorizontalDivider()
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_collada_export_include_textures_title),
                summary = stringResource(BuildStudioR.string.world_collada_export_include_textures_summary),
                checked = includePermittedTextures,
                onCheckedChange = onIncludePermittedTexturesChange,
                modifier = Modifier.testTag("collada_export_include_textures_toggle"),
            )
        }
    }
}

@Composable
internal fun ObjectExportColladaAuditChecklist(
    report: OxpExportAuditReport,
    denyReasonLabel: @Composable (ObjectPermissionsLogic.ExportDenyReason?) -> String,
) {
    val lp = LocalLinkpoint.current
    val density = LocalLinkpointLook.current.densityTokens

    val blockedRows = buildList<Pair<String, ObjectPermissionsLogic.ExportDenyReason?>> {
        for (prim in report.blockedPrims) {
            add(prim.name to prim.eligibility.denyReason)
        }
        for (asset in report.blockedAssets) {
            if (asset.assetType == OxpArchiveCodec.ASSET_TYPE_TEXTURE) {
                add(asset.label to asset.eligibility.denyReason)
            }
        }
    }

    if (blockedRows.isNotEmpty()) {
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_backup_restricted_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("collada_export_restricted_list"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for ((idx, entry) in blockedRows.take(12).withIndex()) {
                    val (label, reason) = entry
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {}
                            .testTag("collada_export_restricted_item_$idx"),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.BlockBan,
                            contentDescription = null,
                            tint = contentCs.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = denyReasonLabel(reason),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.error,
                            )
                        }
                    }
                }
            }
        }
    } else if (report.primEntries.isNotEmpty()) {
        ThemedSectionTitle(stringResource(BuildStudioR.string.world_oxp_backup_checklist_section))
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("collada_export_permitted_list"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
            ) {
                for (prim in report.permittedPrims.take(8)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            tint = lp.ok,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = prim.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_oxp_backup_item_permitted),
                            style = MaterialTheme.typography.labelSmall,
                            color = lp.ok,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ObjectExportColladaProgressCard(progress: InWorldColladaExportProgress) {
    val density = LocalLinkpointLook.current.densityTokens
    val phaseText = when (progress.phase) {
        InWorldColladaExportPhase.DOWNLOADING_TEXTURES ->
            stringResource(
                BuildStudioR.string.world_collada_export_phase_downloading,
                progress.downloadedTexturesCount.coerceAtLeast(1),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        InWorldColladaExportPhase.GENERATING_COLLADA ->
            stringResource(
                BuildStudioR.string.world_collada_export_phase_generating,
                progress.activeLabel,
            )

        InWorldColladaExportPhase.PACKAGING_ZIP ->
            stringResource(BuildStudioR.string.world_collada_export_phase_packaging)
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collada_export_progress_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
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
                color = contentCs.onSurface,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
internal fun ObjectExportColladaOutcomeSection(outcome: InWorldColladaExportOutcome) {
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
                val summaryMessage = if (outcome.isZipPackage) {
                    pluralStringResource(
                        BuildStudioR.plurals.world_collada_export_completed_zip_summary,
                        outcome.primCount,
                        outcome.primCount,
                        outcome.triangleCount,
                        outcome.textureCount,
                    )
                } else {
                    pluralStringResource(
                        BuildStudioR.plurals.world_collada_export_completed_dae_summary,
                        outcome.primCount,
                        outcome.primCount,
                        outcome.triangleCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = summaryMessage,
                    tone = StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
                if (outcome.skippedPrimsCount > 0 || outcome.skippedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = pluralStringResource(
                            BuildStudioR.plurals.world_collada_export_completed_with_skips,
                            outcome.skippedPrimsCount,
                            outcome.skippedPrimsCount,
                            outcome.skippedTexturesCount,
                        ),
                        tone = StatusBadgeTone.WARNING,
                    )
                }
                if (outcome.warnings.isNotEmpty()) {
                    ThemedInlineStatusBanner(
                        message = outcome.warnings.joinToString("\n"),
                        tone = StatusBadgeTone.WARNING,
                    )
                }
            }

            is InWorldColladaExportOutcome.Blocked -> {
                ThemedInlineStatusBanner(
                    message = stringResource(BuildStudioR.string.world_oxp_backup_blocked_banner),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        BuildStudioR.plurals.world_collada_export_cancelled_summary,
                        outcome.totalTexturesCount,
                        outcome.downloadedTexturesCount,
                        outcome.totalTexturesCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = pluralStringResource(
                        BuildStudioR.plurals.world_collada_export_interrupted_summary,
                        outcome.totalTexturesCount,
                        outcome.downloadedTexturesCount,
                        outcome.totalTexturesCount,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }

            is InWorldColladaExportOutcome.Failed -> {
                val detail = outcome.cause.toUserFacingError(
                    context = context,
                    logTag = "ObjectBackupExportDialog",
                )
                ThemedInlineStatusBanner(
                    message = stringResource(
                        BuildStudioR.string.world_collada_export_failed_summary,
                        detail,
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("collada_export_outcome_banner"),
                )
            }
        }
    }
}
