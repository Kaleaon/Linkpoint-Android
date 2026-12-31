package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.DefaultCreationPermissions
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.BuildGridSettings
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.buildstudio.R as BuildStudioR

@Composable
fun BuildStudioCreateTab(
    backend: BuildMutationBackend,
    selectedObject: SimObject?,
    isConnected: Boolean = backend.canMutate,
    rlvaAllowsRez: Boolean = true,
    rlvaAllowsEdit: Boolean = true,
    multiSelectEnabled: Boolean,
    canLink: Boolean,
    effectiveSelectedIds: List<Long>,
    rootLocalId: Long?,
    onToggleMultiSelect: (Boolean) -> Unit,
    onClearMultiSelect: () -> Unit,
    onLinkSelected: () -> Unit,
    onRequestDelete: () -> Unit,
    onOpenRezStudioPlan: () -> Unit = {},
    onOpenImportOxp: () -> Unit = {},
    canQueueOfflineBuild: Boolean = false,
    gridSettings: BuildGridSettings? = null,
    onUpdateGridSettings: (((BuildGridSettings) -> BuildGridSettings) -> Unit)? = null,
    defaultCreationPermissions: DefaultCreationPermissions? = null,
    onUpdateDefaultCreationPermissions: (((DefaultCreationPermissions) -> DefaultCreationPermissions) -> Unit)? = null,
    foliageSelection: FoliageRezzerSelectionState = remember { FoliageRezzerSelectionState() },
    selectionModes: BuildStudioSelectionModes = BuildStudioSelectionModes(),
    rezPlatformSizeMeters: Float = 5f,
    accordionState: BuildStudioAccordionState = rememberBuildStudioAccordionState(),
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val canRez = isConnected && rlvaAllowsRez
    var showDefaultPermissionsDialog by remember { mutableStateOf(false) }
    if (!rlvaAllowsRez) {
        ThemedInlineStatusBanner(
            message = viewerStringResource(ViewerHostStringKey.CORE_NOTICE_RLVA_REZ_RESTRICTED),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("build_rlva_rez_restricted_banner"),
        )
    }
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_rez_prim),
        expanded = accordionState.isExpanded(BuildStudioAccordionSections.CREATE_REZ_PRIM),
        onToggle = { accordionState.toggle(BuildStudioAccordionSections.CREATE_REZ_PRIM) },
        modifier = Modifier.testTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_REZ_PRIM)),
        activeBadgeTestTag = BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.CREATE_REZ_PRIM),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (preset in PrimPreset.entries) {
                val presetLabel = stringResource(preset.labelRes())
                ThemedChip(
                    label = presetLabel,
                    icon = LinkpointIcons.Action.AddBox,
                    enabled = canRez,
                    onClick = {
                        if (backend.rezPrim(preset, onError = { onStatus(it, true) })) {
                            onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_rezzed_preset, presetLabel), false)
                        }
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("build_rez_${preset.name.lowercase()}"),
                )
            }
        }
        if (backend.isLiveSession) {
            val platformWidthLabel = LocaleFormatters.formatTrimmedDecimal(
                value = rezPlatformSizeMeters.coerceIn(0.01f, 64f).toDouble(),
                maxDecimals = 2,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = viewerStringResource(
                        "world_build_rez_platform_chip",
                        "Rez Platform (%1\$sm)",
                        platformWidthLabel,
                    ),
                    icon = LinkpointIcons.Layout.Layers,
                    active = true,
                    enabled = canRez,
                    onClick = {
                        if (backend.rezPlatform(rezPlatformSizeMeters, onError = { onStatus(it, true) })) {
                            onStatus(
                                resources.getString(
                                    ViewerResourceBridge.stringResByName(
                                        "world_build_studio_status_rezzed_platform",
                                        "Rezzed %1\$sm platform beneath avatar",
                                    ),
                                    platformWidthLabel,
                                ),
                                false,
                            )
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_rez_platform"),
                )
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_rez_studio_plan_here),
                    icon = LinkpointIcons.Action.AddBox,
                    enabled = !isConnected || rlvaAllowsRez,
                    onClick = onOpenRezStudioPlan,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_rez_studio_plan_here"),
                )
                if (isConnected) {
                    ThemedChip(
                        label = stringResource(BuildStudioR.string.world_build_import_oxp_linkset),
                        icon = LinkpointIcons.Inventory.Archive,
                        enabled = rlvaAllowsRez,
                        onClick = onOpenImportOxp,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("build_import_oxp_linkset"),
                    )
                }
            }
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_rez_studio_plan_queue_offline_button),
                    icon = LinkpointIcons.Action.UploadFile,
                    enabled = canQueueOfflineBuild,
                    onClick = onOpenRezStudioPlan,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_queue_offline_outbox"),
                )
            }
        }
    }
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_linden_foliage),
        expanded = accordionState.isExpanded(BuildStudioAccordionSections.CREATE_FOLIAGE),
        onToggle = { accordionState.toggle(BuildStudioAccordionSections.CREATE_FOLIAGE) },
        modifier = Modifier.testTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_FOLIAGE)),
        activeBadgeTestTag = BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.CREATE_FOLIAGE),
    ) {
        BuildStudioFoliageSection(
            backend = backend,
            canRez = canRez,
            selection = foliageSelection,
            onStatus = onStatus,
        )
    }
    ThemedAccordionSection(
        title = stringResource(BuildStudioR.string.world_build_section_multiselect_linking),
        expanded = accordionState.isExpanded(BuildStudioAccordionSections.CREATE_SELECTION_LINKING),
        onToggle = { accordionState.toggle(BuildStudioAccordionSections.CREATE_SELECTION_LINKING) },
        activeCount = BuildStudioAccordionBadgeLogic.createSelectionLinkingActiveCount(
            multiSelectEnabled = multiSelectEnabled,
            boxSelectEnabled = selectionModes.boxSelectEnabled,
            gridSettings = gridSettings,
            effectiveSelectedCount = effectiveSelectedIds.size,
        ),
        modifier = Modifier.testTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTION_LINKING)),
        activeBadgeTestTag = BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.CREATE_SELECTION_LINKING),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedChip(
                label = stringResource(BuildStudioR.string.world_build_studio_multi_select),
                icon = LinkpointIcons.Action.SelectAll,
                checked = multiSelectEnabled,
                onClick = {
                    val next = !multiSelectEnabled
                    onToggleMultiSelect(next)
                    onStatus(
                        resources.getString(
                            if (next) {
                                BuildStudioR.string.world_build_studio_status_multi_select_on
                            } else {
                                BuildStudioR.string.world_build_studio_status_multi_select_off
                            },
                        ),
                        false,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_multi_select_toggle"),
            )
            ThemedChip(
                label = stringResource(BuildStudioR.string.world_build_studio_box_select),
                icon = LinkpointIcons.Action.SelectChecked,
                checked = selectionModes.boxSelectEnabled,
                onClick = {
                    val next = !selectionModes.boxSelectEnabled
                    selectionModes.onToggleBoxSelect(next)
                    onStatus(
                        resources.getString(
                            if (next) {
                                BuildStudioR.string.world_build_studio_status_box_select_on
                            } else {
                                BuildStudioR.string.world_build_studio_status_box_select_off
                            },
                        ),
                        false,
                    )
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_box_select_toggle"),
            )
            if (gridSettings != null && onUpdateGridSettings != null) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_filter_my_objects_chip),
                    icon = LinkpointIcons.Avatar.Profile,
                    checked = gridSettings.selectOwnedOnly,
                    onClick = {
                        onUpdateGridSettings { it.copy(selectOwnedOnly = !it.selectOwnedOnly) }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_filter_owned_only_chip"),
                )
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_filter_movable_chip),
                    icon = LinkpointIcons.Action.MoveObject,
                    checked = gridSettings.selectMovableOnly,
                    onClick = {
                        onUpdateGridSettings { it.copy(selectMovableOnly = !it.selectMovableOnly) }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_filter_movable_only_chip"),
                )
                val maxDistFormatted = LocaleFormatters.formatTrimmedDecimal(
                    value = BuildGridSettings.sanitizeMaxSelectDistance(gridSettings.maxSelectDistanceMeters).toDouble(),
                    maxDecimals = 0,
                )
                ThemedChip(
                    label = if (gridSettings.limitSelectDistance) {
                        viewerStringResource("world_build_studio_filter_limit_distance_on_chip", "Limit: %1\$sm", maxDistFormatted)
                    } else {
                        stringResource(BuildStudioR.string.world_build_studio_filter_limit_distance_off_chip)
                    },
                    icon = LinkpointIcons.Nav.Radar,
                    checked = gridSettings.limitSelectDistance,
                    onClick = {
                        onUpdateGridSettings { it.copy(limitSelectDistance = !it.limitSelectDistance) }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_filter_limit_distance_chip"),
                )
            }
            if (defaultCreationPermissions != null && onUpdateDefaultCreationPermissions != null) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_default_perms_chip),
                    icon = LinkpointIcons.System.PermissionsShield,
                    onClick = { showDefaultPermissionsDialog = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("build_default_permissions_chip"),
                )
            }
            if (canLink) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_link),
                    icon = LinkpointIcons.Action.LinkSlurl,
                    active = true,
                    enabled = isConnected && rlvaAllowsEdit,
                    onClick = {
                        if (backend.linkObjects(effectiveSelectedIds, onError = { onStatus(it, true) })) {
                            onLinkSelected()
                            onStatus(
                                resources.getQuantityString(
                                    ViewerResourceBridge.pluralResByName("world_build_studio_linked_prims", "Linked %1\$d prim (root #%2\$d)", "Linked %1\$d prims (root #%2\$d)"),
                                    effectiveSelectedIds.size,
                                    effectiveSelectedIds.size,
                                    rootLocalId ?: 0L,
                                ),
                                false,
                            )
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_link"),
                )
            }
            if (effectiveSelectedIds.size > 1) {
                ThemedChip(
                    label = viewerStringResource("world_build_studio_clear_selection", "Clear"),
                    icon = LinkpointIcons.Action.Refresh,
                    onClick = {
                        onClearMultiSelect()
                        onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_cleared_multi_select), false)
                    },
                    modifier =
                    Modifier
                        .defaultMinSize(
                            minHeight = 48.dp,
                        ).testTag("build_clear_multiselect"),
                )
            }
        }
    }
    if (showDefaultPermissionsDialog && defaultCreationPermissions != null && onUpdateDefaultCreationPermissions != null) {
        val savedStatus = stringResource(BuildStudioR.string.world_build_default_perms_saved_status)
        DefaultCreationPermissionsDialog(
            permissions = defaultCreationPermissions,
            onDismiss = { showDefaultPermissionsDialog = false },
            onSave = { updated ->
                onUpdateDefaultCreationPermissions { updated }
                showDefaultPermissionsDialog = false
                onStatus(savedStatus, false)
            },
        )
    }
    if (selectedObject != null) {
        ThemedAccordionSection(
            title = stringResource(BuildStudioR.string.world_build_section_selected_actions),
            expanded = accordionState.isExpanded(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS),
            onToggle = { accordionState.toggle(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS) },
            activeCount = BuildStudioAccordionBadgeLogic.createSelectedActionsActiveCount(selectionModes),
            modifier = Modifier.testTag(BuildStudioAccordionSections.headerTestTag(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS)),
            activeBadgeTestTag = BuildStudioAccordionSections.activeBadgeTestTag(BuildStudioAccordionSections.CREATE_SELECTED_ACTIONS),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_copy_selection),
                    icon = LinkpointIcons.Action.Copy,
                    checked = selectionModes.copySelectionEnabled,
                    enabled = canRez,
                    onClick = {
                        val next = !selectionModes.copySelectionEnabled
                        selectionModes.onToggleCopySelection(next)
                        onStatus(
                            resources.getString(
                                if (next) {
                                    BuildStudioR.string.world_build_studio_status_copy_selection_on
                                } else {
                                    BuildStudioR.string.world_build_studio_status_copy_selection_off
                                },
                            ),
                            false,
                        )
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_copy_selection_toggle"),
                )
                ThemedChip(
                    label = viewerStringResource("automation_duplicate_button", "Duplicate"),
                    icon = LinkpointIcons.Action.Copy,
                    enabled = canRez,
                    onClick = {
                        val targetIds = effectiveSelectedIds.ifEmpty { listOf(selectedObject.localId) }
                        if (backend.duplicateObjects(targetIds, onError = { onStatus(it, true) })) {
                            onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_duplicated_object), false)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_duplicate"),
                )
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_delink),
                    icon = LinkpointIcons.Action.Unlink,
                    enabled = isConnected && rlvaAllowsEdit,
                    onClick = {
                        if (backend.delinkObjects(listOf(selectedObject.localId), onError = { onStatus(it, true) })) {
                            onStatus(resources.getString(BuildStudioR.string.world_build_studio_status_delink_requested), false)
                        }
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delink"),
                )
                ThemedChip(
                    label = viewerStringResource("world_places_action_delete", "Delete"),
                    icon = LinkpointIcons.Action.Trash,
                    accent = cs.error,
                    enabled = isConnected,
                    onClick = onRequestDelete,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delete"),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_copy_keep_tool),
                    checked = selectionModes.copySelectionKeepTool,
                    enabled = canRez,
                    onClick = {
                        selectionModes.onToggleCopySelectionKeepTool(!selectionModes.copySelectionKeepTool)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_copy_keep_tool_toggle"),
                )
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_copy_center),
                    checked = selectionModes.copySelectionCenterCopy,
                    enabled = canRez,
                    onClick = {
                        selectionModes.onToggleCopySelectionCenterCopy(!selectionModes.copySelectionCenterCopy)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_copy_center_toggle"),
                )
                ThemedChip(
                    label = stringResource(BuildStudioR.string.world_build_studio_copy_rotate),
                    checked = selectionModes.copySelectionRotateCopy,
                    enabled = canRez,
                    onClick = {
                        selectionModes.onToggleCopySelectionRotateCopy(!selectionModes.copySelectionRotateCopy)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_copy_rotate_toggle"),
                )
            }
        }
    }
}
