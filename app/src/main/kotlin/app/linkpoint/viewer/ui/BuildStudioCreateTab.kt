package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddBox
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle

@Composable
internal fun BuildStudioCreateTab(
    session: ViewerSession,
    selectedObject: SimObject?,
    isConnected: Boolean,
    rlvaAllowsRez: Boolean = true,
    disconnectedMsg: String,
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
    onStatus: (String, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val resources = LocalContext.current.resources
    val canRez = isConnected && rlvaAllowsRez
    if (!rlvaAllowsRez) {
        ThemedInlineStatusBanner(
            message = stringResource(R.string.core_notice_rlva_rez_restricted),
            tone = StatusBadgeTone.WARNING,
            modifier = Modifier.testTag("build_rlva_rez_restricted_banner"),
        )
    }
    ThemedSectionTitle(stringResource(R.string.world_build_section_rez_prim))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        for (preset in PrimPreset.entries) {
            val presetLabel = stringResource(preset.labelRes())
            ThemedHudChip(
                label = presetLabel,
                icon = Icons.Filled.AddBox,
                enabled = canRez,
                onClick = {
                    var rezzed = false
                    if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(it, true) },
                        ) {
                            rezzed = session.rezPrim(preset)
                        } && rezzed
                    ) {
                        onStatus(resources.getString(R.string.world_build_studio_status_rezzed_preset, presetLabel), false)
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
    if (isConnected) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedHudChip(
                label = stringResource(R.string.world_build_rez_studio_plan_here),
                icon = Icons.Filled.AddBox,
                enabled = rlvaAllowsRez,
                onClick = onOpenRezStudioPlan,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_rez_studio_plan_here"),
            )
            ThemedHudChip(
                label = stringResource(R.string.world_build_import_oxp_linkset),
                icon = LinkpointIcons.Inventory.Archive,
                enabled = rlvaAllowsRez,
                onClick = onOpenImportOxp,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("build_import_oxp_linkset"),
            )
        }
    }
    ThemedHorizontalDivider()
    ThemedSectionTitle(stringResource(R.string.world_build_section_multiselect_linking))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedHudChip(
            label = stringResource(R.string.world_build_studio_multi_select),
            icon = Icons.Filled.SelectAll,
            checked = multiSelectEnabled,
            onClick = {
                val next = !multiSelectEnabled
                onToggleMultiSelect(next)
                onStatus(
                    resources.getString(
                        if (next) {
                            R.string.world_build_studio_status_multi_select_on
                        } else {
                            R.string.world_build_studio_status_multi_select_off
                        },
                    ),
                    false,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_multi_select_toggle"),
        )
        if (canLink) {
            ThemedHudChip(
                label = stringResource(R.string.world_build_studio_link),
                icon = Icons.Filled.Link,
                active = true,
                enabled = isConnected,
                onClick = {
                    if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(it, true) },
                        ) {
                            onLinkSelected()
                        }
                    ) {
                        onStatus(
                            resources.getQuantityString(
                                R.plurals.world_build_studio_linked_prims,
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
            ThemedHudChip(
                label = stringResource(R.string.world_build_studio_clear_selection),
                icon = Icons.Filled.Refresh,
                onClick = {
                    onClearMultiSelect()
                    onStatus(resources.getString(R.string.world_build_studio_status_cleared_multi_select), false)
                },
                modifier =
                Modifier
                    .defaultMinSize(
                        minHeight = 48.dp,
                    ).testTag("build_clear_multiselect"),
            )
        }
    }
    if (selectedObject != null) {
        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(R.string.world_build_section_selected_actions))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedHudChip(
                label = stringResource(R.string.automation_duplicate_button),
                icon = Icons.Filled.ContentCopy,
                enabled = canRez,
                onClick = {
                    var duplicated = false
                    if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(it, true) },
                        ) {
                            duplicated = session.duplicateObject(selectedObject.localId)
                        } && duplicated
                    ) {
                        onStatus(resources.getString(R.string.world_build_studio_status_duplicated_object), false)
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_duplicate"),
            )
            ThemedHudChip(
                label = stringResource(R.string.world_build_studio_delink),
                icon = Icons.Filled.LinkOff,
                enabled = isConnected,
                onClick = {
                    if (runConnectedSessionAction(
                            session = session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { onStatus(it, true) },
                        ) {
                            session.delinkObjects(listOf(selectedObject.localId))
                        }
                    ) {
                        onStatus(resources.getString(R.string.world_build_studio_status_delink_requested), false)
                    }
                },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delink"),
            )
            ThemedHudChip(
                label = stringResource(R.string.world_places_action_delete),
                icon = Icons.Filled.Delete,
                accent = cs.error,
                enabled = isConnected,
                onClick = onRequestDelete,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("build_delete"),
            )
        }
    }
}
