package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TrackedFriendLocation
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.tools.LocalCoordinates
import app.linkpoint.core.tools.PairingPayload
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SkeletonDetail
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun MapInspectorTeleportHeader(
    host: ViewerHost,
    context: android.content.Context,
    uiState: MapUiState,
    isConnected: Boolean,
    disconnectedMsg: String,
    r: RegionInfo,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
    trackedFriend: TrackedFriendLocation?,
    scope: CoroutineScope,
    snack: SnackbarHostState,
    clipboard: androidx.compose.ui.platform.Clipboard,
    destination: String,
    onDestinationChange: (String) -> Unit,
    parsedDestination: SlurlDestination?,
    parsedLocalCoordinates: LocalCoordinates? = null,
    onJumpToCoordinates: (LocalCoordinates) -> Unit = {},
    triggerTeleport: () -> Unit,
    triggerRegionSearch: (String, Boolean, SlurlDestination?) -> Unit,
    sel: MapTapResult.OnlineRegion?,
    resolvedX: Float,
    resolvedY: Float,
    resolvedZ: Float,
    headerTitle: String,
    isCompactPortrait: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        if (!isCompactPortrait) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                ) {
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.linkpointHeading(),
                    )
                    MapInspectorSubtitle(
                        selectedTarget = sel,
                        region = r,
                        agentPositionFlow = host.session.agentPosition,
                        resolvedX = resolvedX,
                        resolvedY = resolvedY,
                        resolvedZ = resolvedZ,
                    )
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                ThemedButton(
                    onClick = host::openPlacesDrawer,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_open_places_button"),
                ) {
                    Icon(LinkpointIcons.Action.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_places))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = host::openPlacesDrawer,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("map_open_places_button"),
                ) {
                    Icon(LinkpointIcons.Action.Favorite, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.world_map_places))
                }
            }
        }

        // Tracked Friend Beacon Status & One-Tap Teleport Card (FindAgent)
        trackedFriend?.let { friendLoc ->
            val friendDisplayName = friendLoc.friendName?.takeIf { it.isNotBlank() } ?: "—"
            val friendRegionName = mapBlocks[friendLoc.gridX to friendLoc.gridY]?.name?.takeIf { it.isNotBlank() }
                ?: if (friendLoc.gridX == r.gridX && friendLoc.gridY == r.gridY) {
                    r.name?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                ?: stringResource(FeatureWorldToolsR.string.world_map_region_coords_fallback, friendLoc.gridX, friendLoc.gridY)
            val isUnavailable = friendLoc.status == TrackedFriendLocation.Status.UNAVAILABLE
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = LocalLinkpointLook.current.tileShape,
                containerColor = if (isUnavailable) cs.themedSubtleContainerTint(ContainerTone.ERROR) else cs.themedSubtleContainerTint(ContainerTone.TERTIARY),
                borderColor = if (isUnavailable) cs.error else cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag(
                        if (isUnavailable) "map_friend_tracking_unavailable" else "map_friend_tracking_card",
                    ),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.padding(LocalLinkpointDensity.current.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = friendDisplayName,
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (isUnavailable) contentCs.onErrorContainer else contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val statusText = when (friendLoc.status) {
                                TrackedFriendLocation.Status.SEARCHING -> stringResource(
                                    FeatureWorldToolsR.string.world_map_friend_locating,
                                    friendDisplayName,
                                )

                                TrackedFriendLocation.Status.UNAVAILABLE -> stringResource(
                                    FeatureWorldToolsR.string.world_map_friend_unavailable,
                                    friendDisplayName,
                                )

                                TrackedFriendLocation.Status.LOCATED -> stringResource(
                                    FeatureWorldToolsR.string.world_map_friend_located_coords,
                                    LocaleFormatters.isolateBidi(friendRegionName),
                                    LocaleFormatters.formatInteger(friendLoc.localX.toInt()),
                                    LocaleFormatters.formatInteger(friendLoc.localY.toInt()),
                                    LocaleFormatters.formatInteger(friendLoc.gridX),
                                    LocaleFormatters.formatInteger(friendLoc.gridY),
                                )
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isUnavailable) contentCs.onErrorContainer else contentCs.onSurfaceVariant,
                            )
                        }
                        ThemedIconButton(
                            onClick = { host.session.clearTrackedFriendLocation() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("map_friend_tracking_dismiss"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = stringResource(FeatureWorldToolsR.string.world_map_friend_dismiss),
                            )
                        }
                    }
                    if (friendLoc.status == TrackedFriendLocation.Status.SEARCHING) {
                        SkeletonDetail(
                            contentDescription = stringResource(FeatureWorldToolsR.string.world_map_searching_regions),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else if (friendLoc.status == TrackedFriendLocation.Status.LOCATED) {
                        val refreshLabel = stringResource(FeatureWorldToolsR.string.world_map_friend_refresh)
                        val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
                        AdaptiveCardActionBar(
                            strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                            horizontalSpacing = spacing,
                            verticalSpacing = spacing,
                            actions = listOf(
                                AdaptiveCardButtonAction(
                                    label = stringResource(FeatureWorldToolsR.string.world_map_friend_teleport, friendDisplayName),
                                    onClick = {
                                        val friendBlock = mapBlocks[friendLoc.gridX to friendLoc.gridY]
                                        val tz = MapScreenAccessibility.resolveLandingAltitude(
                                            isSameRegion = friendLoc.gridX == r.gridX && friendLoc.gridY == r.gridY,
                                            agentZ = host.session.agentPosition.value?.z,
                                            targetWaterHeight = friendBlock?.waterHeight,
                                        )
                                        val label = "$friendRegionName (${friendLoc.localX.toInt()}, ${friendLoc.localY.toInt()}, ${tz.toInt()})"
                                        if (runConnectedSessionAction(
                                                session = host.session,
                                                disconnectedMessage = disconnectedMsg,
                                                onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                            ) {
                                                host.session.teleportByRegionHandle(
                                                    regionHandle = friendLoc.regionHandle,
                                                    x = friendLoc.localX,
                                                    y = friendLoc.localY,
                                                    z = tz,
                                                    destinationLabel = label,
                                                )
                                            }
                                        ) {
                                            scope.launch { snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_teleporting_to_friend, friendDisplayName, label)) }
                                        }
                                    },
                                    icon = LinkpointIcons.World.TeleportZap,
                                    enabled = isConnected,
                                    testTag = "map_friend_teleport_button",
                                ),
                                AdaptiveCardButtonAction(
                                    label = refreshLabel,
                                    onClick = {
                                        val _ = runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { msg -> scope.launch { snack.showSnackbar(msg) } },
                                        ) {
                                            host.session.findFriendOnMap(friendLoc.friendId)
                                        }
                                    },
                                    icon = LinkpointIcons.Action.Refresh,
                                    enabled = isConnected,
                                    variant = ThemedButtonVariant.TONAL,
                                    testTag = "map_friend_refresh_button",
                                    weight = null,
                                    customContent = {
                                        Icon(
                                            LinkpointIcons.Action.Refresh,
                                            contentDescription = refreshLabel,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                ),
                            ),
                        )
                    }
                }
            }
        }

        // Compact SLurl Destination Bar + Find + Go + Copy SLurl + Show/Scan QR
        var showSlurlQrSheet by rememberSaveable { mutableStateOf(false) }
        val launchMapQrScanner = FeatureWorldToolsHostBridge.modals.rememberQrScannerLauncher(
            onPayloadScanned = { payload ->
                when (payload) {
                    is PairingPayload.Slurl -> {
                        val dest = payload.destination ?: SlurlParser.parseUrl(payload.rawUrl)
                        onDestinationChange(dest?.toCoordinatePath() ?: payload.rawUrl)
                        scope.launch {
                            snack.showSnackbar(
                                context.getString(FeatureWorldToolsR.string.world_map_scanned_slurl, dest?.toDisplayLabel() ?: payload.rawUrl),
                            )
                        }
                    }

                    else -> {
                        scope.launch {
                            snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_scan_qr_prompt))
                        }
                    }
                }
            },
            onScanError = { message ->
                scope.launch { snack.showSnackbar(message) }
            },
        )
        var showShareOverflowSheet by rememberSaveable { mutableStateOf(false) }
        val copySlurlAction: () -> Unit = {
            val slurlToCopy = destination.trim().ifBlank {
                val pos = host.session.agentPosition.value
                val sx = pos?.x?.toInt() ?: 128
                val sy = pos?.y?.toInt() ?: 128
                val sz = pos?.z?.toInt() ?: 30
                "${r.name ?: context.getString(FeatureWorldToolsR.string.world_map_region_generic_fallback)}/$sx/$sy/$sz"
            }
            scope.launch {
                clipboard.setClipEntry(
                    ClipData.newPlainText("SLurl", slurlToCopy).toClipEntry(),
                )
                snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurlToCopy))
            }
        }
        if (!isCompactPortrait) {
            val destinationError = if (
                destination.isNotBlank() &&
                parsedDestination == null &&
                parsedLocalCoordinates == null
            ) {
                stringResource(FeatureWorldToolsR.string.world_map_destination_invalid)
            } else {
                null
            }
            MapDestinationBar(
                destination = destination,
                onDestinationChange = onDestinationChange,
                parsedDestination = parsedDestination,
                parsedLocalCoordinates = parsedLocalCoordinates,
                destinationError = destinationError,
                isConnected = isConnected,
                isSearching = isSearching,
                onCopySlurl = null,
                onFind = {
                    if (parsedLocalCoordinates != null) {
                        onJumpToCoordinates(parsedLocalCoordinates)
                    } else {
                        triggerRegionSearch(destination, false, null)
                    }
                },
                onTeleport = triggerTeleport,
                inputModifier = Modifier.worldTextInputFocus(host.worldInput),
            )
        }
        val density = LocalLinkpointDensity.current
        val qrActionSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(qrActionSpacing),
            verticalArrangement = Arrangement.spacedBy(qrActionSpacing),
        ) {
            ThemedButton(
                onClick = { showShareOverflowSheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("map_share_button"),
            ) {
                Icon(LinkpointIcons.Action.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(density.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.visual_lens_action_share))
            }
        }

        if (showShareOverflowSheet) {
            @OptIn(ExperimentalMaterial3Api::class)
            val shareSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            @OptIn(ExperimentalMaterial3Api::class)
            ThemedBottomSheet(
                onDismissRequest = { showShareOverflowSheet = false },
                sheetState = shareSheetState,
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                paneTitleText = stringResource(FeatureWorldToolsR.string.visual_lens_action_share),
            ) {
                val frostedCs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = density.listSpacing)
                        .padding(bottom = density.sectionSpacing)
                        .testTag("map_share_sheet"),
                    verticalArrangement = Arrangement.spacedBy(qrActionSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.visual_lens_action_share),
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = frostedCs.onSurface,
                    )
                    ThemedButton(
                        onClick = {
                            showShareOverflowSheet = false
                            copySlurlAction()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_copy_slurl"),
                    ) {
                        Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.world_places_action_copy_slurl))
                    }
                    ThemedButton(
                        onClick = {
                            showShareOverflowSheet = false
                            showSlurlQrSheet = true
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_show_qr_button"),
                    ) {
                        Icon(LinkpointIcons.Action.QrCode, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.qr_action_show))
                    }
                    ThemedButton(
                        onClick = {
                            showShareOverflowSheet = false
                            launchMapQrScanner()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("map_scan_qr_button"),
                    ) {
                        Icon(LinkpointIcons.Action.QrScan, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(density.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.qr_action_scan))
                    }
                }
            }
        }

        if (showSlurlQrSheet) {
            val qrRegion = parsedDestination?.region ?: sel?.regionName
                ?: (r.name?.takeIf { it.isNotBlank() } ?: stringResource(FeatureWorldToolsR.string.world_map_region_generic_fallback))
            val qrX = parsedDestination?.x ?: resolvedX.toInt()
            val qrY = parsedDestination?.y ?: resolvedY.toInt()
            val qrGridHost = parsedDestination?.gridHost
            MapSlurlQrSheet(
                agentPositionFlow = host.session.agentPosition,
                qrRegion = qrRegion,
                qrX = qrX,
                qrY = qrY,
                parsedZ = parsedDestination?.z,
                fallbackZ = resolvedZ.toInt(),
                qrGridHost = qrGridHost,
                onCopySlurl = { slurl ->
                    scope.launch {
                        clipboard.setClipEntry(
                            ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                        )
                        snack.showSnackbar(context.getString(FeatureWorldToolsR.string.world_map_copied_slurl, slurl))
                    }
                },
                onDismiss = { showSlurlQrSheet = false },
                onScanQrClick = launchMapQrScanner,
            )
        }
    }
}
