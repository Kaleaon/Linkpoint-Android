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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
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
                        ViewerResourceBridge.stringResByName("parcel_prim_usage_label", "Prims %1\$s / %2\$s"),
                        parcel.totalPrims?.toString() ?: "—",
                        parcel.maxPrims?.toString() ?: "—",
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("parcel_area_sqm_label", "%1\$s m²"), parcel.areaSqm.toString()),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
            ThemedLinearTrack(
                progress = primFraction,
                fillColor = if (primFraction >= 0.90f) contentCs.error else contentCs.primary,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("parcel_prim_usage_meter_cd", "Parcel prim usage")),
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
                    ViewerResourceBridge.stringResByName("settings_parcel_script_info_toggle_hide", "Hide Script Info")
                } else {
                    ViewerResourceBridge.stringResByName("settings_parcel_script_info_toggle_show", "Script Info")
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
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedTextField(
            value = autoReturnText,
            onValueChange = onAutoReturnTextChange,
            readOnly = !canManage,
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_auto_return_label)) },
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
            Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_auto_return_apply))
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_object_owners_title))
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
    }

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
                    stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_owner_prim_summary", "Prims: %1\$d"), owner.count)
                }
            ThemedCheckboxRow(
                title = ownerLabel,
                summary = summary,
                checked = owner.ownerId in selectedOwnerIds,
                onCheckedChange = { checked -> onToggleOwner(owner.ownerId, checked) },
                enabled = canManage,
                modifier = Modifier.testTag("parcel_owner_row_${owner.ownerId}"),
            )
        }
    }

    ThemedButton(
        onClick = onRequestReturnSelected,
        enabled = canManage && selectedOwnerIds.isNotEmpty(),
        modifier =
        Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("parcel_return_selected"),
    ) {
        Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_return_selected, selectedOwnerIds.size))
    }

    ThemedHorizontalDivider()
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
        ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_return_others", "Return Others"))) }
        ThemedButton(
            onClick = onRequestReturnGroup,
            enabled = canManage,
            modifier =
            itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("parcel_return_group"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_parcel_admin_return_group", "Return Group"))) }
    }
}
