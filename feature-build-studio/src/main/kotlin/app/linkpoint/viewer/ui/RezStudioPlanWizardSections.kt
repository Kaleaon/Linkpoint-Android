package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioPlanPreflightBlocker
import app.linkpoint.core.scene.StudioPlanPreflightResult
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanTextureQuoteSummary
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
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

@Composable
internal fun RezStudioPlanPickerSection(
    project: PrimforgeProject?,
    loadError: String?,
    trimmedNotice: String?,
    onPickPlan: () -> Unit,
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_plan", "Selected Plan"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            if (project == null) {
                Text(
                    text = viewerStringResource("world_build_rez_studio_plan_empty_hint", "Select a saved PrimForge Studio (.pfs) file to inspect parcel eligibility and upload fees before rezzing."),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            } else {
                Text(
                    text = project.manifest.projectName.ifBlank { project.regionName },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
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
                    color = cs.onSurfaceVariant,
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
                        color = cs.onSurfaceVariant,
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
                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_pick_file", "Choose .pfs Plan")
                        } else {
                            ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_change_file", "Change Plan")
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
) {
    val density = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_preflight", "Parcel Preflight"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            val parcelDisplay = preflight.parcelName ?: viewerStringResource("world_build_rez_studio_plan_unknown_value", "—")
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_parcel_label", "Parcel: %1\$s", parcelDisplay),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_parcel_name"),
            )
            Text(
                text = stringResource(
                    if (preflight.canCreateObjects) {
                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_permission_allowed", "Object creation: Allowed")
                    } else {
                        ViewerResourceBridge.stringResByName("world_build_rez_studio_plan_permission_denied", "Object creation: Denied")
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (preflight.canCreateObjects) cs.primary else cs.error,
                modifier = Modifier.testTag("rez_studio_plan_permission_status"),
            )
            Text(
                text = if (preflight.remainingPrims != null) {
                    viewerStringResource(
                        "world_build_rez_studio_plan_capacity_label",
                        "Prim capacity: %1\$d required / %2\$d remaining",
                        preflight.requiredPrims,
                        preflight.remainingPrims!!,
                    )
                } else {
                    viewerStringResource(
                        "world_build_rez_studio_plan_capacity_unknown",
                        "Prim capacity: %1\$d required / — remaining",
                        preflight.requiredPrims,
                    )
                },
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_capacity_status"),
            )
            Text(
                text = viewerStringResource(
                    "world_build_rez_studio_plan_advisory_li_label",
                    "Advisory est. Land Impact: ~%1\$d LI",
                    preflight.advisoryLandImpact.landImpact,
                ),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = if (preflight.hasAdvisoryLandImpactWarning) cs.error else cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li"),
            )
            Text(
                text = viewerStringResource(
                    "world_build_rez_studio_plan_advisory_weights_label",
                    "Advisory weights — Download: %1\$s · Physics: %2\$s · Server: %3\$s",
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.downloadWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.physicsWeight, decimals = 1),
                    LocaleFormatters.formatDecimal(preflight.advisoryLandImpact.serverWeight, decimals = 1),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_weights"),
            )
            preflight.offlineBudgetEvaluation?.let { budget ->
                Text(
                    text = viewerStringResource(
                        "world_build_rez_studio_plan_budget_label",
                        "Target budget: %1\$d LI (remaining: %2\$d LI)",
                        budget.targetBudget,
                        budget.remainingBudget,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (budget.isOverBudget) cs.error else cs.onSurfaceVariant,
                    modifier = Modifier.testTag("rez_studio_plan_budget_status"),
                )
            }
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_advisory_li_note", "Advisory estimate only; simulator GetObjectCost is authoritative when connected."),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_advisory_li_note"),
            )
        }
    }
    if (preflight.exceedsConnectedRemainingCapacity) {
        ThemedInlineStatusBanner(
            message = viewerStringResource(
                "world_build_rez_studio_plan_connected_li_warning",
                "Advisory estimate (~%1\$d LI) exceeds remaining parcel capacity (%2\$d). Verify authoritative GetObjectCost after rezzing.",
                preflight.advisoryLandImpact.landImpact,
                preflight.remainingPrims!!,
            ),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("rez_studio_plan_advisory_li_warning"),
        )
    } else if (preflight.offlineBudgetEvaluation?.isOverBudget == true) {
        val budget = preflight.offlineBudgetEvaluation!!
        ThemedInlineStatusBanner(
            message = viewerStringResource(
                "world_build_rez_studio_plan_budget_over_warning",
                "Advisory estimate (~%1\$d LI) exceeds target budget (%2\$d LI) by %3\$d LI.",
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
private fun preflightBlockerMessage(blocker: StudioPlanPreflightBlocker): String = when (blocker) {
    StudioPlanPreflightBlocker.NotConnected ->
        viewerStringResource("world_build_rez_studio_plan_blocker_disconnected", "Reconnect to a region before rezzing a studio plan.")

    StudioPlanPreflightBlocker.RlvaRezRestricted ->
        viewerStringResource("world_build_rez_studio_plan_blocker_rlva", "Rezzing objects is currently restricted by RLVa.")

    StudioPlanPreflightBlocker.RlvaEditRestricted ->
        viewerStringResource("world_drop_err_rlva_edit", "Editing objects is restricted by RLVa.")

    StudioPlanPreflightBlocker.AnchorUnavailable ->
        viewerStringResource("world_build_rez_studio_plan_blocker_no_anchor", "Waiting for your position in the region before rezzing.")

    StudioPlanPreflightBlocker.EmptyPlan ->
        viewerStringResource("world_build_rez_studio_plan_blocker_empty", "This studio plan contains no prims to rez.")

    StudioPlanPreflightBlocker.ParcelUnavailable ->
        viewerStringResource("world_build_rez_studio_plan_blocker_no_parcel", "Waiting for active parcel details from the simulator.")

    StudioPlanPreflightBlocker.ParcelCreateDenied ->
        viewerStringResource("world_build_rez_studio_plan_blocker_create_denied", "This parcel does not allow you to create objects here.")

    is StudioPlanPreflightBlocker.InsufficientPrimCapacity ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_capacity",
            "Not enough prim capacity: plan needs %1\$d, parcel has %2\$d remaining.",
            blocker.required,
            blocker.available,
        )

    is StudioPlanPreflightBlocker.LinksetLimitExceeded ->
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_linkset_limit",
            "Linkset prim count (%1\$d) exceeds the maximum allowed (%2\$d).",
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
        viewerStringResource(
            "world_build_rez_studio_plan_blocker_upload_fee_approval",
            "Approve the L\$%1\$d upload fee before rezzing.",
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_external_import", "Imported Project Identity"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_external_manifest_card"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Text(
                text = viewerStringResource("world_build_rez_studio_plan_external_import_isolated_notice", "Imported .pfs files default to rezzing a fresh copy so existing live builds are not overwritten."),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("rez_studio_plan_external_manifest_notice"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_bind_external_manifest_toggle", "Reconcile against matching local build"),
                summary = viewerStringResource(
                    "world_build_rez_studio_plan_bind_external_manifest_toggle_summary",
                    "Bind this imported file to existing build \"%1\$s\" on this region instead of rezzing a new copy.",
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_update_in_place", "Live Object Updates"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_update_in_place_card"),
    ) {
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
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_update_in_place_count"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_confirm_update_in_place_toggle", "Approve live in-place updates"),
                summary = viewerStringResource("world_build_rez_studio_plan_confirm_update_in_place_toggle_summary", "Confirm modifying the existing live prims on this parcel before starting."),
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_removed_prims", "Removed Prims"))
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_removed_prims_card"),
    ) {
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
                color = cs.onSurface,
                modifier = Modifier.testTag("rez_studio_plan_removed_prims_count"),
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_delete_remote_toggle", "Delete removed prims in-world"),
                summary = viewerStringResource("world_build_rez_studio_plan_delete_remote_toggle_summary", "Delink and delete removed prims from the region; when off, removed prims are only untracked from the sync manifest."),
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
    val cs = MaterialTheme.colorScheme
    ThemedSectionTitle(viewerStringResource("world_build_rez_studio_plan_section_textures", "Local Textures"))
    ThemedCard(modifier = Modifier.fillMaxWidth()) {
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
                color = cs.onSurface,
            )
            ThemedSwitchRow(
                title = viewerStringResource("world_build_rez_studio_plan_upload_toggle", "Upload referenced local textures"),
                summary = viewerStringResource("world_build_rez_studio_plan_upload_toggle_summary", "Promote local textures to grid assets before rezzing; otherwise synthetic local UUIDs are stripped."),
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
                        Text(viewerStringResource("world_build_rez_studio_plan_quote_button", "Quote Upload Fees"))
                    }
                    if (isQuoting) {
                        CrystalLoader(
                            modifier = Modifier.size(18.dp),
                            variant = CrystalLoaderVariant.Inline,
                        )
                        Text(
                            text = viewerStringResource("world_build_rez_studio_plan_quoting", "Quoting texture upload fees…"),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    } else if (quoteSummary != null) {
                        Text(
                            text = viewerStringResource(
                                "world_build_rez_studio_plan_quote_total",
                                "Estimated upload fee: L\$%1\$d",
                                quoteSummary.totalUploadPrice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = cs.primary,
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
                        title = viewerStringResource(
                            "world_build_rez_studio_plan_approve_upload_fee_toggle",
                            "Approve L\$%1\$d upload fee",
                            quoteSummary.totalUploadPrice,
                        ),
                        summary = viewerStringResource(
                            "world_build_rez_studio_plan_approve_upload_fee_toggle_summary",
                            "Confirm spending L\$%1\$d to upload local textures and PBR materials before rezzing.",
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
internal fun RezStudioPlanOutcomeSection(
    outcome: StudioPlanRezOutcome,
    onResolveConflict: (StudioBuildConflictResolution) -> Unit = {},
) {
    val density = LocalLinkpointLook.current.densityTokens
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("rez_studio_plan_outcome_section"),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        when (outcome) {
            is StudioPlanRezOutcome.Completed -> {
                val primaryMsg = if (outcome.updatedCount > 0 || outcome.skippedCount > 0) {
                    val totalSynced = outcome.rezzedCount + outcome.updatedCount + outcome.skippedCount
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_reconciled_summary",
                        "Synced %1\$d prim (%2\$d updated, %3\$d skipped).",
                        "Synced %1\$d prims (%2\$d updated, %3\$d skipped).",
                        totalSynced,
                        totalSynced,
                        outcome.updatedCount,
                        outcome.skippedCount,
                    )
                } else if (outcome.linked) {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_linked",
                        "Rezzed and linked %1\$d prim.",
                        "Rezzed and linked %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                } else {
                    viewerPluralStringResource(
                        "world_build_rez_studio_plan_completed_unlinked",
                        "Rezzed %1\$d prim.",
                        "Rezzed %1\$d prims.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    )
                }
                ThemedInlineStatusBanner(
                    message = primaryMsg,
                    tone = if (outcome.hasWarnings) StatusBadgeTone.WARNING else StatusBadgeTone.POSITIVE,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                if (outcome.hasLinksetWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.unconfirmedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_linksets",
                            "%1\$d linkset was not confirmed linked by the simulator.",
                            "%1\$d linksets were not confirmed linked by the simulator.",
                            outcome.unconfirmedLinksetCount,
                            outcome.unconfirmedLinksetCount,
                        )
                    }
                    if (outcome.skippedLinksetCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_skipped_linksets",
                            "%1\$d linkset was skipped because a prim is still linked to another root.",
                            "%1\$d linksets were skipped because a prim is still linked to another root.",
                            outcome.skippedLinksetCount,
                            outcome.skippedLinksetCount,
                        )
                    }
                    if (outcome.unconfirmedDelinkCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_unconfirmed_delinks",
                            "%1\$d prim could not be confirmed delinked.",
                            "%1\$d prims could not be confirmed delinked.",
                            outcome.unconfirmedDelinkCount,
                            outcome.unconfirmedDelinkCount,
                        )
                    }
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_linkset_warning_banner"),
                    )
                }
                if (outcome.hasMaterialOrMediaWarnings) {
                    val warningParts = ArrayList<String>(3)
                    if (outcome.failedMaterialPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_materials",
                            "Material updates failed on %1\$d prim.",
                            "Material updates failed on %1\$d prims.",
                            outcome.failedMaterialPrimCount,
                            outcome.failedMaterialPrimCount,
                        )
                    }
                    if (outcome.failedMediaPrimCount > 0) {
                        warningParts += viewerPluralStringResource(
                            "world_build_rez_studio_plan_warning_failed_media",
                            "Media updates failed on %1\$d prim.",
                            "Media updates failed on %1\$d prims.",
                            outcome.failedMediaPrimCount,
                            outcome.failedMediaPrimCount,
                        )
                    }
                    warningParts += viewerStringResource("world_build_rez_studio_plan_warning_retry_reconcile", "Run reconcile again to retry unfinished updates.")
                    ThemedInlineStatusBanner(
                        message = warningParts.joinToString(" "),
                        tone = StatusBadgeTone.WARNING,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_material_media_warning_banner"),
                    )
                }
                if (outcome.deletedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_deleted",
                            "Deleted %1\$d removed prim in-world.",
                            "Deleted %1\$d removed prims in-world.",
                            outcome.deletedCount,
                            outcome.deletedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_deleted_banner"),
                    )
                }
                if (outcome.untrackedCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_untracked",
                            "Untracked %1\$d removed prim from the sync manifest.",
                            "Untracked %1\$d removed prims from the sync manifest.",
                            outcome.untrackedCount,
                            outcome.untrackedCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                        modifier = Modifier.testTag("rez_studio_plan_outcome_untracked_banner"),
                    )
                }
                if (outcome.uploadedTexturesCount > 0) {
                    ThemedInlineStatusBanner(
                        message = viewerPluralStringResource(
                            "world_build_rez_studio_plan_completed_textures",
                            "Uploaded %1\$d local texture.",
                            "Uploaded %1\$d local textures.",
                            outcome.uploadedTexturesCount,
                            outcome.uploadedTexturesCount,
                        ),
                        tone = StatusBadgeTone.PRIMARY,
                    )
                }
            }

            is StudioPlanRezOutcome.ConflictDetected -> {
                val conflictCount = outcome.conflicts.size
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_conflict_summary",
                        "%1\$d prim was edited in-world since the last sync. Choose how to proceed.",
                        "%1\$d prims were edited in-world since the last sync. Choose how to proceed.",
                        conflictCount,
                        conflictCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
                AdaptiveActionButtonGroup(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalSpacing = density.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.SKIP_CONFLICTS) },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_skip_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_conflict_skip_button", "Skip Conflicts"))
                    }
                    ThemedButton(
                        onClick = { onResolveConflict(StudioBuildConflictResolution.OVERWRITE_REMOTE) },
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = itemModifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("rez_studio_plan_conflict_overwrite_button"),
                    ) {
                        Text(viewerStringResource("world_build_rez_studio_plan_conflict_overwrite_button", "Overwrite Remote"))
                    }
                }
            }

            is StudioPlanRezOutcome.Cancelled -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_cancelled_summary",
                        "Rezzing canceled. %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Rezzing canceled. %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                    ),
                    tone = StatusBadgeTone.WARNING,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Interrupted -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_interrupted_summary",
                        "Connection lost (%2\$s). %1\$d prim was already rezzed in-world. Delete any partial prims in-world before retrying.",
                        "Connection lost (%2\$s). %1\$d prims were already rezzed in-world. Delete any partial prims in-world before retrying.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Blocked -> {
                val firstBlocker = outcome.preflight.blockers.firstOrNull()
                val msg = if (firstBlocker != null) {
                    preflightBlockerMessage(firstBlocker)
                } else {
                    viewerStringResource("world_build_rez_studio_plan_blocker_create_denied", "This parcel does not allow you to create objects here.")
                }
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }

            is StudioPlanRezOutcome.Failed -> {
                ThemedInlineStatusBanner(
                    message = viewerPluralStringResource(
                        "world_build_rez_studio_plan_failed_summary",
                        "Rez failed (%2\$s). %1\$d prim was already rezzed in-world.",
                        "Rez failed (%2\$s). %1\$d prims were already rezzed in-world.",
                        outcome.rezzedCount,
                        outcome.rezzedCount,
                        outcome.formatLocalized(),
                    ),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("rez_studio_plan_outcome_banner"),
                )
            }
        }
    }
}
