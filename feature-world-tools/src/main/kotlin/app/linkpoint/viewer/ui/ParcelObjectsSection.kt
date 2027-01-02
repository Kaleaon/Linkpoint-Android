package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.core.model.ParcelReturnType
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.borderStroke
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelObjectsSection(
    parcel: ParcelInfo,
    host: ViewerHost,
    canManage: Boolean,
    saving: Boolean,
    savingAutoReturn: Boolean,
    autoReturnText: String,
    autoReturnError: String?,
    onAutoReturnTextChange: (String) -> Unit,
    onApplyAutoReturn: () -> Unit,
    objectOwners: List<ParcelObjectOwner>,
    knownNames: Map<UUID, String>,
    selectedOwnerIds: Set<UUID>,
    onToggleOwner: (UUID, Boolean) -> Unit,
    onRefreshOwners: () -> Unit,
    onRequestReturnSelected: () -> Unit,
    onRequestReturnOthers: () -> Unit,
    onRequestReturnGroup: () -> Unit,
    showScriptInfo: Boolean,
    onToggleScriptInfo: () -> Unit,
    landResourcesState: ResourceLoadState<LandResourcesReport>,
    onRefreshScriptInfo: () -> Unit,
    onOpenBudgetInspector: (() -> Unit)? = null,
    activeHighlight: ParcelObjectHighlightState? = null,
    onToggleHighlightOwner: (ParcelObjectOwner) -> Unit = {},
    onHighlightSelected: () -> Unit = {},
    onShowOwner: () -> Unit = {},
    onShowOthers: () -> Unit = {},
    onShowGroup: () -> Unit = {},
    onClearHighlight: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val primFraction = computePrimUsageFraction(parcel.totalPrims, parcel.maxPrims)

    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("parcel_objects_prim_summary"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.6f,
                valueWeight = 0.4f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Text(
                        text =
                        stringResource(
                            ViewerResourceBridge.stringResByName("parcel_prim_usage_label"),
                            parcel.totalPrims?.toString() ?: "—",
                            parcel.maxPrims?.toString() ?: "—",
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        modifier = labelModifier,
                    )
                },
                value = { valueModifier ->
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("parcel_area_sqm_label"), parcel.areaSqm.toString()),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = valueModifier,
                    )
                },
            )
            val hasPrimCounts = parcel.totalPrims != null && parcel.maxPrims != null && (parcel.maxPrims ?: 0) > 0
            CapacitySegmentedMeter(
                ratio = if (hasPrimCounts) primFraction else null,
                segments = 24,
                isLive = hasPrimCounts,
                height = 10.dp,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("parcel_prim_usage_meter_cd")),
                modifier = Modifier.fillMaxWidth().testTag("parcel_objects_prim_usage_meter"),
            )
        }
    }

    if (activeHighlight != null) {
        val bannerLabel = activeHighlight.label.trim()
        val bannerPrimCount = activeHighlight.primCount
        val bannerObjectCount = activeHighlight.objectCount
        val bannerSummary = when {
            bannerLabel.isNotEmpty() && bannerPrimCount != null && bannerPrimCount > 0 -> pluralStringResource(
                ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_label_prims"),
                bannerPrimCount,
                LocaleFormatters.isolateBidi(bannerLabel),
                bannerPrimCount,
            )

            bannerLabel.isNotEmpty() && bannerObjectCount > 0 -> pluralStringResource(
                ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_label_objects"),
                bannerObjectCount,
                LocaleFormatters.isolateBidi(bannerLabel),
                bannerObjectCount,
            )

            bannerLabel.isNotEmpty() -> stringResource(
                ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_label_only"),
                LocaleFormatters.isolateBidi(bannerLabel),
            )

            else -> pluralStringResource(
                ViewerResourceBridge.pluralResByName("world_parcel_highlight_banner_default"),
                bannerObjectCount,
                bannerObjectCount,
            )
        }
        val clearCd = stringResource(ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_clear_cd"))
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.themedSubtleContainerTint(ContainerTone.PRIMARY),
            border = look.borderStroke(color = cs.primary),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag("parcel_objects_highlight_banner"),
        ) {
            val bannerCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = LocalLinkpointDensity.current.cardPadding,
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.VisibilityOn,
                    contentDescription = null,
                    tint = bannerCs.primary,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = bannerSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = bannerCs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onClearHighlight,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = clearCd }
                        .testTag("parcel_objects_highlight_clear"),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_parcel_highlight_banner_clear")),
                    )
                }
            }
        }
    }

    if (onOpenBudgetInspector != null) {
        ThemedButton(
            onClick = onOpenBudgetInspector,
            variant = ThemedButtonVariant.PRIMARY,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_objects_budget_inspector_open"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_open_button))
        }
    }

    ThemedButton(
        onClick = onToggleScriptInfo,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("parcel_objects_script_info_toggle"),
    ) {
        Text(
            stringResource(
                if (showScriptInfo) {
                    ViewerResourceBridge.stringResByName("settings_parcel_script_info_toggle_hide")
                } else {
                    ViewerResourceBridge.stringResByName("settings_parcel_script_info_toggle_show")
                },
            ),
        )
    }
    if (showScriptInfo) {
        ParcelScriptInfoSection(
            state = landResourcesState,
            onRefresh = onRefreshScriptInfo,
        )
    }

    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_objects_section_title))
    AdaptiveInputActionRow(
        input = { fieldModifier ->
            ThemedTextField(
                value = autoReturnText,
                onValueChange = onAutoReturnTextChange,
                readOnly = !canManage,
                label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_auto_return_label)) },
                isError = autoReturnError != null,
                supportingText = autoReturnError?.let { err -> { Text(err) } },
                singleLine = true,
                modifier = fieldModifier
                    .worldTextInputFocus(host.worldInput)
                    .linkpointFieldError(autoReturnError)
                    .testTag("parcel_auto_return_input"),
            )
        },
        action = { buttonModifier ->
            ThemedButton(
                onClick = onApplyAutoReturn,
                enabled = canManage && !saving,
                modifier = buttonModifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_auto_return_apply"),
            ) {
                if (savingAutoReturn) {
                    CrystalLoader(
                        modifier = Modifier.size(16.dp).testTag("parcel_auto_return_apply_progress"),
                        variant = CrystalLoaderVariant.Inline,
                        bounded = true,
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                }
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_auto_return_apply))
            }
        },
    )

    AdaptiveCompactEntityHeader(
        title = {
            ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_object_owners_title))
        },
        trailing = {
            ThemedButton(
                onClick = onRefreshOwners,
                variant = ThemedButtonVariant.OUTLINED,
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_owners_refresh"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_refresh_owners))
            }
        },
    )

    val highlightedState = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_state_active)
    val notHighlightedState = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_state_inactive)

    if (objectOwners.isEmpty()) {
        LinkpointStateBlock(
            kind = StateBlockKind.EMPTY,
            surface = StateBlockSurface.INLINE,
            icon = LinkpointIcons.World.Object3d,
            title = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_no_object_owners_title),
            message = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_no_object_owners),
            actionLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_refresh_owners),
            onAction = onRefreshOwners,
            scrollable = false,
            primaryActionTestTag = "parcel_owners_empty_refresh",
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parcel_owners_empty"),
        )
    } else {
        for (owner in objectOwners) {
            val ownerLabel =
                resolveResidentDisplayName(
                    owner.name,
                    if (!owner.isGroupOwned) knownNames[owner.ownerId] else null,
                )
            val summary =
                if (owner.isGroupOwned) {
                    stringResource(FeatureWorldToolsR.string.settings_parcel_admin_owner_group_prim_summary, owner.count)
                } else {
                    stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_owner_prim_summary"), owner.count)
                }
            val isOwnerHighlighted =
                activeHighlight != null &&
                    activeHighlight.returnType == ParcelReturnType.LIST &&
                    activeHighlight.ownerIds.size == 1 &&
                    owner.ownerId in activeHighlight.ownerIds
            val showCd =
                stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_show_owner_cd"), ownerLabel)
            ThemedCheckboxRow(
                title = ownerLabel,
                summary = summary,
                checked = owner.ownerId in selectedOwnerIds,
                onCheckedChange = { checked -> onToggleOwner(owner.ownerId, checked) },
                enabled = canManage,
                modifier = Modifier.testTag("parcel_owner_row_${owner.ownerId}"),
                trailingContent = {
                    ThemedButton(
                        onClick = {
                            if (isOwnerHighlighted) {
                                onClearHighlight()
                            } else {
                                onToggleHighlightOwner(owner)
                            }
                        },
                        enabled = canManage,
                        variant = if (isOwnerHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        checked = isOwnerHighlighted,
                        stateDescription = if (isOwnerHighlighted) highlightedState else notHighlightedState,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { contentDescription = showCd }
                            .testTag("parcel_owner_show_${owner.ownerId}"),
                    ) {
                        Icon(
                            imageVector = if (isOwnerHighlighted) LinkpointIcons.Status.Confirm else LinkpointIcons.Action.VisibilityOn,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_show_owner")),
                        )
                    }
                },
            )
        }
    }

    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = onHighlightSelected,
            enabled = canManage && selectedOwnerIds.isNotEmpty(),
            variant = ThemedButtonVariant.PRIMARY,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_highlight_selected"),
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_highlight_selected"), selectedOwnerIds.size),
            )
        }
        ThemedButton(
            onClick = onRequestReturnSelected,
            enabled = canManage && selectedOwnerIds.isNotEmpty(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_selected"),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_return_selected, selectedOwnerIds.size),
            )
        }
    }

    ThemedHorizontalDivider()
    ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_category_actions_title))
    val isOwnerCategoryHighlighted = activeHighlight?.returnType == ParcelReturnType.OWNER
    val isGroupHighlighted = activeHighlight?.returnType == ParcelReturnType.GROUP
    val isOthersHighlighted = activeHighlight?.returnType == ParcelReturnType.OTHER
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = {
                if (isOwnerCategoryHighlighted) {
                    onClearHighlight()
                } else {
                    onShowOwner()
                }
            },
            enabled = canManage,
            checked = isOwnerCategoryHighlighted,
            stateDescription = if (isOwnerCategoryHighlighted) highlightedState else notHighlightedState,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_show_owner"),
            variant = if (isOwnerCategoryHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        ) {
            if (isOwnerCategoryHighlighted) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            }
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_show_owner_category),
            )
        }
        ThemedButton(
            onClick = {
                if (isGroupHighlighted) {
                    onClearHighlight()
                } else {
                    onShowGroup()
                }
            },
            enabled = canManage,
            checked = isGroupHighlighted,
            stateDescription = if (isGroupHighlighted) highlightedState else notHighlightedState,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_show_group"),
            variant = if (isGroupHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        ) {
            if (isGroupHighlighted) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            }
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_show_group")),
            )
        }
        ThemedButton(
            onClick = {
                if (isOthersHighlighted) {
                    onClearHighlight()
                } else {
                    onShowOthers()
                }
            },
            enabled = canManage,
            checked = isOthersHighlighted,
            stateDescription = if (isOthersHighlighted) highlightedState else notHighlightedState,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_show_others"),
            variant = if (isOthersHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        ) {
            if (isOthersHighlighted) {
                Icon(
                    imageVector = LinkpointIcons.Status.Confirm,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
            }
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_show_others")),
            )
        }
    }
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = onRequestReturnOthers,
            enabled = canManage,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_others"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_return_others")),
            )
        }
        ThemedButton(
            onClick = onRequestReturnGroup,
            enabled = canManage,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_group"),
            variant = ThemedButtonVariant.OUTLINED,
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_return_group")),
            )
        }
    }
}
