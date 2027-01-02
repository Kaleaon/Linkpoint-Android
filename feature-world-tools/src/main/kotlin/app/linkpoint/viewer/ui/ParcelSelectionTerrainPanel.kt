package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal const val PARCEL_TERRAIN_CONFIRM_AREA_THRESHOLD_SQM = 256

internal fun applyParcelSelectionTerrain(
    ctx: Context,
    host: ViewerHost,
    action: TerraformAction,
    bounds: ParcelSelectionBounds,
    brushSize: Int,
    targetParcel: ParcelInfo,
    region: RegionInfo?,
    isConnected: Boolean,
): AsyncActionFeedback {
    val applied = host.session.terraformLandSelection(
        action = action,
        bounds = bounds,
        brushSize = brushSize,
        parcel = targetParcel,
    )
    val actionLabel = ctx.getString(action.labelRes())
    val formattedArea = BuyLandModalDefaults.formatWholeNumber(bounds.areaSqm)
    return if (applied) {
        AsyncActionFeedback.Success(
            ctx.getString(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_applied, actionLabel, formattedArea),
        )
    } else {
        val rlvaBlockMsg = host.session.rlvaLandEditBlockReason(rlvaEnabled = host.rlvaEnabled.value)
            ?.formatLocalized(ctx)
        AsyncActionFeedback.Error(
            rlvaBlockMsg ?: ctx.getString(
                when {
                    !isConnected -> UiComponentsR.string.shell_reconnecting_action_unavailable
                    region?.blockTerraform == true -> FeatureWorldToolsR.string.world_terrain_sculpt_blocked_region
                    else -> FeatureWorldToolsR.string.world_terrain_sculpt_blocked_parcel
                },
            ),
        )
    }
}

internal fun undoParcelSelectionTerrain(
    ctx: Context,
    host: ViewerHost,
): AsyncActionFeedback {
    val rlvaBlock = host.session.rlvaLandEditBlockReason(rlvaEnabled = host.rlvaEnabled.value)
    if (rlvaBlock != null) {
        return AsyncActionFeedback.Error(rlvaBlock.formatLocalized(ctx))
    }
    return runCatching {
        host.session.undoTerraform()
    }.fold(
        onSuccess = {
            AsyncActionFeedback.Success(
                ctx.getString(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain_requested),
            )
        },
        onFailure = {
            AsyncActionFeedback.Error(
                ctx.getString(UiComponentsR.string.shell_reconnecting_action_unavailable),
            )
        },
    )
}

@Composable
internal fun ParcelSelectionTerrainPanel(
    selectedAction: TerraformAction,
    onSelectAction: (TerraformAction) -> Unit,
    brushSize: Int,
    onSelectBrushSize: (Int) -> Unit,
    selectedBounds: ParcelSelectionBounds?,
    region: RegionInfo?,
    isConnected: Boolean,
    canTerraform: Boolean,
    rlvaLandEditBlockReason: SessionNoticeReason?,
    onApply: () -> Unit,
    onUndo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val actionLabel = stringResource(selectedAction.labelRes())
    val applyEnabled = isConnected && canTerraform && rlvaLandEditBlockReason == null && selectedBounds != null
    val undoEnabled = isConnected && canTerraform && rlvaLandEditBlockReason == null

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_selection_terrain_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
            )

            if (rlvaLandEditBlockReason != null) {
                ThemedInlineStatusBanner(
                    message = rlvaLandEditBlockReason.formatLocalized(ctx),
                    tone = StatusBadgeTone.WARNING,
                    icon = null,
                    liveRegionMode = null,
                    modifier = Modifier.testTag("parcel_selection_terrain_blocked_notice"),
                )
            } else if (isConnected && !canTerraform) {
                ThemedInlineStatusBanner(
                    message = stringResource(
                        if (region?.blockTerraform == true) {
                            FeatureWorldToolsR.string.world_terrain_sculpt_blocked_region
                        } else {
                            FeatureWorldToolsR.string.world_terrain_sculpt_blocked_parcel
                        },
                    ),
                    tone = StatusBadgeTone.NEUTRAL,
                    icon = null,
                    liveRegionMode = null,
                    modifier = Modifier.testTag("parcel_selection_terrain_blocked_notice"),
                )
            }

            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("parcel_selection_terrain_actions_row"),
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
            ) {
                for (action in TerraformAction.entries) {
                    ThemedChip(
                        selected = selectedAction == action,
                        onClick = { onSelectAction(action) },
                        label = { Text(stringResource(action.labelRes())) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("parcel_selection_terrain_action_${action.name.lowercase()}"),
                    )
                }
            }

            Text(
                text = stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_strength),
                style = MaterialTheme.typography.labelMedium,
                color = contentCs.onSurfaceVariant,
            )

            val strengthOptions = listOf(
                Triple(0, "small", FeatureWorldToolsR.string.settings_parcel_admin_brush_small),
                Triple(1, "medium", FeatureWorldToolsR.string.world_build_studio_shininess_medium),
                Triple(2, "large", FeatureWorldToolsR.string.settings_parcel_admin_brush_large),
            )
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("parcel_selection_terrain_strength_row"),
                horizontalSpacing = listSpacing,
                verticalSpacing = listSpacing,
            ) {
                for ((size, key, labelRes) in strengthOptions) {
                    ThemedChip(
                        selected = brushSize == size,
                        onClick = { onSelectBrushSize(size) },
                        label = { Text(stringResource(labelRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("parcel_selection_terrain_strength_$key"),
                    )
                }
            }

            ThemedButton(
                onClick = onApply,
                enabled = applyEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_selection_terrain_apply_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_bounds_terrain_apply, actionLabel))
            }

            ThemedButton(
                onClick = onUndo,
                enabled = undoEnabled,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_selection_terrain_undo_btn"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Undo,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_parcel_admin_undo_terrain))
            }
        }
    }
}
