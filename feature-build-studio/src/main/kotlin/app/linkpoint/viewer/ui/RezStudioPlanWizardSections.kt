package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezPhase
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
internal fun RezStudioPlanPickerSection(
    project: PrimforgeProject?,
    loadError: String?,
    trimmedNotice: String?,
    onPickPlan: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_plan))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (project == null) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = project.manifest.projectName.ifBlank { project.regionName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_name"),
                )
                Text(
                    text = viewerPluralStringResource(
                        "world_build_rez_studio_plan_prim_count",
                        "%1\$d prim",
                        "%1\$d prims",
                        project.prims.size,
                        project.prims.size,
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_prim_count"),
                )
                if (project.pbrMaterials.isNotEmpty()) {
                    Text(
                        text = viewerPluralStringResource(
                            "world_build_rez_studio_plan_pbr_material_count",
                            "%1\$d PBR material",
                            "%1\$d PBR materials",
                            project.pbrMaterials.size,
                            project.pbrMaterials.size,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("rez_studio_plan_pbr_count"),
                    )
                }
            }
            ThemedButton(
                onClick = onPickPlan,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("rez_studio_plan_pick_file_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Inventory.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(
                        if (project == null) {
                            BuildStudioR.string.world_build_rez_studio_plan_pick_file
                        } else {
                            BuildStudioR.string.world_build_rez_studio_plan_change_file
                        },
                    ),
                    modifier = Modifier.padding(start = density.listSpacing),
                )
            }
        }
    }
    if (trimmedNotice != null) {
        ThemedInlineStatusBanner(
            message = trimmedNotice,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_memory_trimmed_banner"),
        )
    }
    if (loadError != null) {
        ThemedInlineStatusBanner(
            message = loadError,
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_load_error"),
        )
    }
}

@Composable
internal fun RezStudioPlanPreflightSection(
    preflight: StudioPlanPreflightResult,
    isReconcilingExistingBuild: Boolean = false,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_preflight))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val parcelDisplay = preflight.parcelName ?: stringResource(BuildStudioR.string.world_build_rez_studio_plan_unknown_value)
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_parcel_label, parcelDisplay),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_parcel_name"),
            )
            Text(
                text = stringResource(
                    if (preflight.canCreateObjects) {
                        BuildStudioR.string.world_build_rez_studio_plan_permission_allowed
                    } else {
                        BuildStudioR.string.world_build_rez_studio_plan_permission_denied
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (preflight.canCreateObjects) contentCs.primary else contentCs.error,
                modifier = Modifier.testTag("rez_studio_plan_permission_status"),
            )
            Text(
                text = if (preflight.remainingPrims != null) {
                    stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_capacity_label,
                        preflight.requiredPrims,
                        preflight.remainingPrims!!,
                    )
                } else {
                    stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_capacity_unknown,
                        preflight.requiredPrims,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_capacity_status"),
            )
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_advisory_li_label,
                    preflight.advisoryLandImpact.landImpact,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (preflight.hasAdvisoryLandImpactWarning) contentCs.error else contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li"),
            )
            if (isReconcilingExistingBuild) {
                Text(
                    text = viewerStringResource(
                        "world_build_rez_studio_plan_advisory_li_delta_label",
                        "Net advisory Land Impact delta: ~%1\$d LI",
                        preflight.deltaAdvisoryLandImpact,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = if (preflight.exceedsConnectedRemainingCapacity) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_advisory_li_delta"),
                )
            }
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_advisory_weights_label,
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.downloadWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.physicsWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.serverWeight, decimals = 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_weights"),
            )
            preflight.offlineBudgetEvaluation?.let { budget ->
                Text(
                    text = stringResource(
                        BuildStudioR.string.world_build_rez_studio_plan_budget_label,
                        budget.targetBudget,
                        budget.remainingBudget,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (budget.isOverBudget) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_budget_status"),
                )
            }
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_advisory_li_note),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li_note"),
            )
        }
    }
    if (preflight.exceedsConnectedRemainingCapacity) {
        ThemedInlineStatusBanner(
            message = stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_connected_li_warning,
                preflight.deltaAdvisoryLandImpact,
                preflight.remainingPrims!!,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    } else if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation!!
        ThemedInlineStatusBanner(
            message = stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_budget_over_warning,
                budget.estimatedLandImpact,
                budget.targetBudget,
                budget.overBudgetBy,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    }
    for ((idx, blocker) in preflight.blockers.withIndex()) {
        ThemedInlineStatusBanner(
            message = preflightBlockerMessage(blocker),
            tone = StatusBadgeTone.ERROR,
            modifier = Modifier.testTag("rez_studio_plan_blocker_$idx"),
        )
    }
    for ((idx, warning) in preflight.compatibility.warnings.withIndex()) {
        ThemedInlineStatusBanner(
            message = warning.formatLocalized(),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_compat_warning_$idx"),
        )
    }
}

@Composable
internal fun preflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
    StudioPlanPreflightBlocker.NotConnected ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_disconnected)

    StudioPlanPreflightBlocker.RlvaRezRestricted ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_rlva)

    StudioPlanPreflightBlocker.RlvaEditRestricted ->
        viewerStringResource("world_drop_err_rlva_edit", "Editing objects is restricted by RLVa.")

    StudioPlanPreflightBlocker.AnchorUnavailable ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_no_anchor)

    StudioPlanPreflightBlocker.EmptyPlan ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_empty)

    StudioPlanPreflightBlocker.ParcelUnavailable ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_no_parcel)

    StudioPlanPreflightBlocker.ParcelCreateDenied ->
        stringResource(BuildStudioR.string.world_build_rez_studio_plan_blocker_create_denied)

    is StudioPlanPreflightBlocker.InsufficientPrimCapacity ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_capacity,
            blocker.required,
            blocker.available,
        )

    is StudioPlanPreflightBlocker.LinksetLimitExceeded ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_linkset_limit,
            blocker.primCount,
            blocker.maxPrims,
        )

    is StudioPlanPreflightBlocker.LinksetDistanceExceeded ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_linkset_distance",
            "Linkset span (%1\$.1f m) exceeds the maximum allowed (%2\$.0f m).",
            blocker.maxDistanceMeters,
            blocker.maxAllowedMeters,
        )

    is StudioPlanPreflightBlocker.InPlaceUpdateApprovalRequired ->
        viewerPluralStringResource(
            "world_build_rez_studio_plan_blocker_in_place_update_approval",
            "Confirm updating %1\$d live in-world prim before continuing.",
            "Confirm updating %1\$d live in-world prims before continuing.",
            blocker.updateCount,
            blocker.updateCount,
        )

    is StudioPlanPreflightBlocker.UploadFeeQuoteRequired ->
        viewerPluralStringResource(
            "world_build_rez_studio_plan_blocker_upload_fee_quote",
            "Quote upload fees for %1\$d local asset before rezzing.",
            "Quote upload fees for %1\$d local assets before rezzing.",
            blocker.unquotedAssetCount,
            blocker.unquotedAssetCount,
        )

    is StudioPlanPreflightBlocker.UploadFeeApprovalRequired ->
        stringResource(
            BuildStudioR.string.world_build_rez_studio_plan_blocker_upload_fee_approval,
            blocker.quotedUploadFeeLinden,
        )
}

@Composable
internal fun RezStudioPlanExternalImportSection(
    existingBuildName: String,
    bindToExistingEnabled: Boolean,
    onBindToExistingChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_external_import))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_external_manifest_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_external_import_isolated_notice),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_external_manifest_notice"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_bind_external_manifest_toggle),
                summary = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_bind_external_manifest_toggle_summary,
                    existingBuildName,
                ),
                checked = bindToExistingEnabled,
                onCheckedChange = onBindToExistingChange,
                modifier = Modifier.testTag("rez_studio_plan_bind_external_manifest_toggle"),
            )
        }
    }
}

@Composable
internal fun RezStudioPlanUpdateInPlaceSection(
    updateCount: Int,
    confirmed: Boolean,
    onConfirmedChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_update_in_place))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_update_in_place_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_update_in_place_count",
                    "%1\$d live in-world prim will be updated in place.",
                    "%1\$d live in-world prims will be updated in place.",
                    updateCount,
                    updateCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_update_in_place_count"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_confirm_update_in_place_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_confirm_update_in_place_toggle_summary),
                checked = confirmed,
                onCheckedChange = onConfirmedChange,
                modifier = Modifier.testTag("rez_studio_plan_confirm_in_place_updates_toggle"),
            )
        }
    }
}

@Composable
internal fun RezStudioPlanRemovedPrimsSection(
    removedCount: Int,
    deleteRemoteEnabled: Boolean,
    onDeleteRemoteEnabledChange: (Boolean) -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_removed_prims))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_removed_prims_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_removed_prims_count",
                    "%1\$d prim was removed from this plan since the last sync.",
                    "%1\$d prims were removed from this plan since the last sync.",
                    removedCount,
                    removedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_removed_prims_count"),
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_delete_remote_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_delete_remote_toggle_summary),
                checked = deleteRemoteEnabled,
                onCheckedChange = onDeleteRemoteEnabledChange,
                modifier = Modifier.testTag("rez_studio_plan_delete_remote_toggle"),
            )
        }
    }
}

@Composable
internal fun RezStudioPlanTexturesSection(
    referencedCount: Int,
    uploadEnabled: Boolean,
    onUploadEnabledChange: (Boolean) -> Unit,
    isQuoting: Boolean,
    quoteSummary: StudioPlanTextureQuoteSummary?,
    quoteError: String?,
    uploadFeeApproved: Boolean,
    onUploadFeeApprovedChange: (Boolean) -> Unit,
    canQuote: Boolean,
    onRequestQuote: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    ThemedSectionTitle(stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_textures))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerPluralStringResource(
                    "world_build_rez_studio_plan_local_texture_count",
                    "%1\$d local texture referenced",
                    "%1\$d local textures referenced",
                    referencedCount,
                    referencedCount,
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurface,
            )
            ThemedSwitchRow(
                title = stringResource(BuildStudioR.string.world_build_rez_studio_plan_upload_toggle),
                summary = stringResource(BuildStudioR.string.world_build_rez_studio_plan_upload_toggle_summary),
                checked = uploadEnabled,
                onCheckedChange = onUploadEnabledChange,
                modifier = Modifier.testTag("rez_studio_plan_upload_textures_toggle"),
            )
            if (uploadEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onRequestQuote,
                        variant = ThemedButtonVariant.OUTLINED,
                        enabled = canQuote,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_quote_button"),
                    ) {
                        Text(stringResource(BuildStudioR.string.world_build_rez_studio_plan_quote_button))
                    }
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(18.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_rez_studio_plan_quoting),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = stringResource(
                                BuildStudioR.string.world_build_rez_studio_plan_quote_total,
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.primary,
                            modifier = Modifier.testTag("rez_studio_plan_quote_total"),
                        )
                    }
                }
                if (
                    !isQuoting &&
                    quoteSummary != null &&
                    quoteSummary.missingPayloadIds.isEmpty() &&
                    quoteSummary.missingMaterialPayloadIds.isEmpty() &&
                    quoteSummary.totalUploadPrice > 0
                ) {
                    ThemedSwitchRow(
                        title = stringResource(
                            BuildStudioR.string.world_build_rez_studio_plan_approve_upload_fee_toggle,
                            quoteSummary.totalUploadPrice,
                        ),
                        summary = stringResource(
                            BuildStudioR.string.world_build_rez_studio_plan_approve_upload_fee_toggle_summary,
                            quoteSummary.totalUploadPrice,
                        ),
                        checked = uploadFeeApproved,
                        onCheckedChange = onUploadFeeApprovedChange,
                        modifier = Modifier.testTag("rez_studio_plan_approve_upload_fee_toggle"),
                    )
                }
            }
        }
    }
    if (quoteError != null) {
        ThemedInlineStatusBanner(
            message = quoteError,
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_quote_error"),
        )
    }
}

@Composable
fun RezStudioPlanProgressSection(
    progress: StudioPlanRezProgress,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val look = LocalLinkpointLook.current
    val fraction = if (progress.totalSteps > 0) {
        (progress.currentStep.toFloat() / progress.totalSteps.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val phaseText = when (progress.phase) {
        StudioPlanRezPhase.PREFLIGHT ->
            stringResource(BuildStudioR.string.world_build_rez_studio_plan_section_preflight)

        StudioPlanRezPhase.UPLOADING_TEXTURES ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_uploading,
                (progress.uploadedTexturesCount + 1).coerceAtMost(progress.totalTexturesCount.coerceAtLeast(1)),
                progress.totalTexturesCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPLOADING_MATERIALS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_uploading_materials,
                (progress.uploadedMaterialsCount + 1).coerceAtMost(progress.totalMaterialsCount.coerceAtLeast(1)),
                progress.totalMaterialsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.REZZING_PRIMS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_rezzing,
                (progress.rezzedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.UPDATING_PRIMS ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_updating,
                (progress.updatedPrimsCount + 1).coerceAtMost(progress.totalPrimsCount.coerceAtLeast(1)),
                progress.totalPrimsCount.coerceAtLeast(1),
                progress.activeLabel,
            )

        StudioPlanRezPhase.LINKING ->
            stringResource(
                BuildStudioR.string.world_build_rez_studio_plan_phase_linking,
                progress.activeLabel,
            )
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_progress_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                CrystalLoader(
                    modifier = Modifier.size(20.dp),
                    variant = CrystalLoaderVariant.Inline,
                )
                Text(
                    text = phaseText,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = contentCs.onSurface,
                    modifier = Modifier.testTag("rez_studio_plan_phase_text"),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(look.tileShape)
                    .background(contentCs.surfaceVariant)
                    .testTag("rez_studio_plan_progress_bar")
                    .semantics(mergeDescendants = true) {
                        progressBarRangeInfo =
                            ProgressBarRangeInfo(current = fraction, range = 0f..1f)
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(8.dp)
                        .clip(look.tileShape)
                        .background(contentCs.primary),
                )
            }
            Text(
                text = stringResource(
                    BuildStudioR.string.world_build_rez_studio_plan_progress_step,
                    progress.currentStep.coerceAtLeast(1),
                    progress.totalSteps.coerceAtLeast(1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_progress_step_text"),
            )
        }
    }
}
