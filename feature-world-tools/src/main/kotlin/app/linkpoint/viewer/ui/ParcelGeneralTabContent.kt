package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelUpdateFlags
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.CapacitySegmentedMeter
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelAdminScreenState.GeneralTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isConnected: Boolean,
    knownNames: Map<UUID, String>,
    groups: List<GroupInfo>,
    landResourcesController: ParcelLandResourcesUiController,
) {
    // Visual prim usage meter card (aligned with Stitch Parcel cockpit mockup)
    val primFraction = computePrimUsageFraction(p.totalPrims, p.maxPrims)
    val remainingPrims = computeRemainingPrims(p.totalPrims, p.maxPrims)
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag("parcel_prim_usage_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text =
                    stringResource(
                        FeatureWorldToolsR.string.parcel_prim_usage_label,
                        p.totalPrims?.toString() ?: "—",
                        p.maxPrims?.toString() ?: "—",
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                Text(
                    text = stringResource(FeatureWorldToolsR.string.parcel_area_sqm_label, p.areaSqm.toString()),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
            val hasPrimCounts = p.totalPrims != null && p.maxPrims != null && (p.maxPrims ?: 0) > 0
            CapacitySegmentedMeter(
                ratio = if (hasPrimCounts) primFraction else null,
                segments = 24,
                isLive = hasPrimCounts,
                height = 10.dp,
                contentDescription = stringResource(FeatureWorldToolsR.string.parcel_prim_usage_meter_cd),
                modifier =
                Modifier
                    .fillMaxWidth()
                    .testTag("parcel_prim_usage_meter"),
            )
            ThemedFlowActionRow(
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.parcel_prim_remaining_label,
                        remainingPrims?.toString() ?: "—",
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (remainingPrims == 0) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_prim_remaining"),
                )
                val validDwell = p.dwell?.takeIf { it.isFinite() && it >= 0f }
                Text(
                    text = if (validDwell != null) {
                        stringResource(
                            FeatureWorldToolsR.string.parcel_traffic_label,
                            LocaleFormatters.formatInteger(validDwell.roundToInt()),
                        )
                    } else {
                        stringResource(FeatureWorldToolsR.string.parcel_traffic_loading)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (validDwell != null) contentCs.onSurface else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_traffic_value"),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("parcel_prim_breakdown_grid"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ParcelPrimBreakdownTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_owner),
                        count = p.ownerPrims,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_prim_breakdown_owner"),
                    )
                    ParcelPrimBreakdownTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_group),
                        count = p.groupPrims,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_prim_breakdown_group"),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    ParcelPrimBreakdownTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_others),
                        count = p.otherPrims,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_prim_breakdown_others"),
                    )
                    ParcelPrimBreakdownTile(
                        label = stringResource(FeatureWorldToolsR.string.parcel_prim_breakdown_temp),
                        count = p.tempPrims,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("parcel_prim_breakdown_temp"),
                    )
                }
            }
            if (canManage) {
                ThemedButton(
                    onClick = { pendingReturnType = 8L },
                    enabled = canManage,
                    variant = ThemedButtonVariant.OUTLINED,
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = contentCs.error,
                    ),
                    border = LocalLinkpointLook.current.borderStroke(
                        color = contentCs.error,
                        width = LocalLinkpointLook.current.controlBorderWidth.coerceAtLeast(1.dp),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_return_others"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.parcel_action_return_others_prims))
                }
            }
        }
    }

    ParcelOwnershipAccessCard(
        parcel = p,
        knownNames = knownNames,
        groups = groups,
        selfId = host.session.selfId,
    )

    ParcelFlagsSummaryCard(
        parcelFlags = p.parcelFlags,
    )

    ThemedButton(
        onClick = landResourcesController::toggleScriptInfo,
        variant = ThemedButtonVariant.OUTLINED,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("parcel_general_script_info_toggle"),
    ) {
        Text(
            stringResource(
                if (landResourcesController.showScriptInfo) {
                    FeatureWorldToolsR.string.settings_parcel_script_info_toggle_hide
                } else {
                    FeatureWorldToolsR.string.settings_parcel_script_info_toggle_show
                },
            ),
        )
    }

    ParcelGeneralLandWatchdogAction(host = host)
    if (landResourcesController.showScriptInfo) {
        ParcelScriptInfoSection(
            state = landResourcesController.state,
            onRefresh = landResourcesController.refresh,
        )
    }

    if (canManage) {
        ParcelEditDetailsCard(
            host = host,
            activeDraft = activeDraft,
            showEditDetails = showEditDetails,
            saving = saving,
            isSavingGeneral = savingAction == ParcelSaveAction.GENERAL,
            onToggleExpand = { showEditDetails = !showEditDetails },
            onDraftChange = { draft = it },
            onSaveGeneral = {
                saveParcelProperties(
                    action = ParcelSaveAction.GENERAL,
                    updateFlags = ParcelUpdateFlags.GENERAL,
                    confirmedMessageRes = FeatureWorldToolsR.string.settings_parcel_admin_saved_confirmed,
                )
            },
        )
    }
}
