package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun MapInspectorQuickActionsSection(
    host: ViewerHost,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    teleportHistory: TeleportHistoryState,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    onBookmarkNameInputChange: (String) -> Unit,
    onBookmarkPinToFavoritesChange: (Boolean) -> Unit,
    showBookmarkButton: Boolean = true,
    showSnackbarHost: Boolean = true,
) {
    val context = LocalContext.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val locationRestrictedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canShowLocation()
    }
    with(uiState) {
        // Teleport History (Back / Fwd) + Teleport Home
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                enabled = isConnected && teleportHistory.canGoBack,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportBack()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_back_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Nav.Back, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_map_back))
            }
            ThemedButton(
                enabled = isConnected && teleportHistory.canGoForward,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportForward()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_forward_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Nav.Forward, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_map_fwd))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = {
                    val _ = runConnectedSessionAction(
                        session = host.session,
                        disconnectedMessage = disconnectedMsg,
                        onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                    ) {
                        host.session.teleportHome()
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_teleport_home_button"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.Nav.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_map_teleport_home))
            }
        }

        // World Anchor Actions: Set Home & Bookmark (Create Landmark)
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 8.dp,
            verticalSpacing = 8.dp,
        ) {
            ThemedButton(
                enabled = isConnected && !locationRestrictedByRlva,
                onClick = {
                    var ok = false
                    if (runConnectedSessionAction(
                            session = host.session,
                            disconnectedMessage = disconnectedMsg,
                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                        ) {
                            ok = host.session.setHomeHere()
                        }
                    ) {
                        scope.launch {
                            snack.showSnackbar(
                                when {
                                    ok -> context.getString(FeatureWorldToolsR.string.world_map_home_set_success)

                                    host.rlvaEnabled.value && !host.session.rlva.canShowLocation() ->
                                        context.getString(UiComponentsR.string.core_notice_rlva_location_restricted)

                                    else -> context.getString(FeatureWorldToolsR.string.world_map_home_set_failed)
                                },
                            )
                        }
                    }
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("map_set_home_button"),
                variant = ThemedButtonVariant.TONAL,
            ) {
                Icon(LinkpointIcons.Action.Pin, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.world_map_set_home))
            }
            if (showBookmarkButton) {
                ThemedButton(
                    enabled = isConnected && !locationRestrictedByRlva,
                    onClick = {
                        val pos = host.session.agentPosition.value
                        val px = (pos?.x ?: 128f).toInt()
                        val py = (pos?.y ?: 128f).toInt()
                        val pz = (pos?.z ?: 30f).toInt()
                        val simName = r.name?.takeIf { it.isNotBlank() }
                            ?: context.getString(FeatureWorldToolsR.string.world_map_region_generic_fallback)
                        val parcelName = host.session.parcel.value?.name?.takeIf { it.isNotBlank() }
                        onBookmarkNameInputChange(
                            if (parcelName != null) {
                                "$parcelName, $simName ($px, $py, $pz)"
                            } else {
                                "$simName ($px, $py, $pz)"
                            },
                        )
                        onBookmarkPinToFavoritesChange(true)
                        val tree = host.session.placesInventorySnapshot.value.landmarkTree
                        landmarkDialogs.createDescriptionInput = ""
                        landmarkDialogs.createTargetFolderId =
                            tree.rootFolderId ?: tree.destinationFolders.firstOrNull()?.folderId
                        landmarkDialogs.showCreateDialog = true
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_create_landmark_button"),
                    variant = ThemedButtonVariant.TONAL,
                    playInteractionSound = false,
                ) {
                    Icon(LinkpointIcons.World.BookmarkAdd, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_bookmark))
                }
            }
        }

        if (locationRestrictedByRlva) {
            Text(
                text = stringResource(UiComponentsR.string.core_notice_rlva_location_restricted),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("map_rlva_location_restricted_note"),
            )
        }

        if (showSnackbarHost) {
            LinkpointSnackbarHost(snack)
        }
    }
}
