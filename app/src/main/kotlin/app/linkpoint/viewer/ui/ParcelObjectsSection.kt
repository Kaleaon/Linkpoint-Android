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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectHighlightState
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID

@Composable
internal fun ParcelObjectsSection(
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
    activeHighlight: ParcelObjectHighlightState = ParcelObjectHighlightState(),
    onHighlightOwner: (UUID) -> Unit = {},
    onHighlightSelected: () -> Unit = {},
    onHighlightOthers: () -> Unit = {},
    onHighlightGroup: () -> Unit = {},
    onClearHighlight: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val primFraction = computePrimUsageFraction(parcel.totalPrims, parcel.maxPrims)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("parcel_objects_prim_summary"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth().padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                    stringResource(
                        R.string.parcel_prim_usage_label,
                        parcel.totalPrims?.toString() ?: "—",
                        parcel.maxPrims?.toString() ?: "—",
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(R.string.parcel_area_sqm_label, parcel.areaSqm.toString()),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
            ThemedLinearTrack(
                progress = primFraction,
                fillColor = if (primFraction >= 0.90f) contentCs.error else contentCs.primary,
                contentDescription = stringResource(R.string.parcel_prim_usage_meter_cd),
                modifier = Modifier.fillMaxWidth().height(8.dp),
            )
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
            Text(stringResource(R.string.world_parcel_budget_open_button))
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
                    R.string.settings_parcel_script_info_toggle_hide
                } else {
                    R.string.settings_parcel_script_info_toggle_show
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

    ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_objects_section_title))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedTextField(
            value = autoReturnText,
            onValueChange = onAutoReturnTextChange,
            readOnly = !canManage,
            label = { Text(stringResource(R.string.settings_parcel_admin_auto_return_label)) },
            isError = autoReturnError != null,
            supportingText = autoReturnError?.let { err -> { Text(err) } },
            singleLine = true,
            modifier =
            Modifier
                .weight(1f)
                .worldTextInputFocus(host.worldInput)
                .linkpointFieldError(autoReturnError)
                .testTag("parcel_auto_return_input"),
        )
        ThemedButton(
            onClick = onApplyAutoReturn,
            enabled = canManage && !saving,
            modifier =
            Modifier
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
            Text(stringResource(R.string.settings_parcel_admin_auto_return_apply))
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(stringResource(R.string.settings_parcel_admin_object_owners_title))
        ThemedButton(
            onClick = onRefreshOwners,
            variant = ThemedButtonVariant.OUTLINED,
            modifier =
            Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_owners_refresh"),
        ) {
            Text(stringResource(R.string.settings_parcel_admin_refresh_owners))
        }
    }

    if (objectOwners.isEmpty()) {
        LinkpointStateBlock(
            kind = StateBlockKind.EMPTY,
            surface = StateBlockSurface.INLINE,
            icon = LinkpointIcons.World.Object3d,
            title = stringResource(R.string.settings_parcel_admin_no_object_owners_title),
            message = stringResource(R.string.settings_parcel_admin_no_object_owners),
            actionLabel = stringResource(R.string.settings_parcel_admin_refresh_owners),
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
                    stringResource(R.string.settings_parcel_admin_owner_group_prim_summary, owner.count)
                } else {
                    stringResource(R.string.settings_parcel_admin_owner_prim_summary, owner.count)
                }
            val isOwnerHighlighted = activeHighlight.active &&
                activeHighlight.returnType == ParcelObjectHighlightState.RETURN_TYPE_LIST &&
                owner.ownerId in activeHighlight.ownerIds
            val showOwnerCd = stringResource(R.string.settings_parcel_admin_highlight_owner_cd, ownerLabel)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedCheckboxRow(
                    title = ownerLabel,
                    summary = summary,
                    checked = owner.ownerId in selectedOwnerIds,
                    onCheckedChange = { checked -> onToggleOwner(owner.ownerId, checked) },
                    enabled = canManage,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("parcel_owner_row_${owner.ownerId}"),
                )
                ThemedButton(
                    onClick = {
                        if (isOwnerHighlighted && activeHighlight.ownerIds.size == 1) {
                            onClearHighlight()
                        } else {
                            onHighlightOwner(owner.ownerId)
                        }
                    },
                    enabled = canManage,
                    variant = if (isOwnerHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = showOwnerCd }
                        .testTag("parcel_owner_show_${owner.ownerId}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.VisibilityOn,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(R.string.settings_parcel_admin_highlight_owner))
                }
            }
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
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_highlight_selected"),
        ) {
            Text(stringResource(R.string.settings_parcel_admin_highlight_selected, selectedOwnerIds.size))
        }
        ThemedButton(
            onClick = onRequestReturnSelected,
            enabled = canManage && selectedOwnerIds.isNotEmpty(),
            variant = ThemedButtonVariant.OUTLINED,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_selected"),
        ) {
            Text(stringResource(R.string.settings_parcel_admin_return_selected, selectedOwnerIds.size))
        }
    }

    ThemedHorizontalDivider()
    val isOthersHighlighted = activeHighlight.active &&
        activeHighlight.returnType == ParcelObjectHighlightState.RETURN_TYPE_OTHER
    val isGroupHighlighted = activeHighlight.active &&
        activeHighlight.returnType == ParcelObjectHighlightState.RETURN_TYPE_GROUP
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = {
                if (isOthersHighlighted) onClearHighlight() else onHighlightOthers()
            },
            enabled = canManage,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_highlight_others"),
            variant = if (isOthersHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.settings_parcel_admin_show_others)) }
        ThemedButton(
            onClick = onRequestReturnOthers,
            enabled = canManage,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_others"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.settings_parcel_admin_return_others)) }
    }
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = {
                if (isGroupHighlighted) onClearHighlight() else onHighlightGroup()
            },
            enabled = canManage,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_highlight_group"),
            variant = if (isGroupHighlighted) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.settings_parcel_admin_show_group)) }
        ThemedButton(
            onClick = onRequestReturnGroup,
            enabled = canManage,
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_group"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(R.string.settings_parcel_admin_return_group)) }
    }
}
