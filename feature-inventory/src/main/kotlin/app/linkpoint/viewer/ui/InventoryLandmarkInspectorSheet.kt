package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
private fun LandmarkSummaryRow(
    label: String,
    value: String,
    valueTestTag: String,
    tabularNumbers: Boolean = false,
    secondaryValueStyle: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemHorizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = value,
            style = when {
                secondaryValueStyle -> MaterialTheme.typography.bodySmall
                tabularNumbers -> MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum")
                else -> MaterialTheme.typography.bodyMedium
            },
            color = if (secondaryValueStyle) cs.onSurfaceVariant else cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier
                .weight(1f)
                .testTag(valueTestTag),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryLandmarkInspectorSheet(
    landmark: InventoryItem,
    inv: InventoryState,
    host: ViewerHost,
    onDismiss: () -> Unit,
    onNotice: (String) -> Unit = {},
    fetchLandmarkAssetOverride: (suspend (UUID) -> app.linkpoint.core.tools.LandmarkAssetData?)? = null,
) {
    val look = LocalLinkpointLook.current
    val clipboard = LocalClipboard.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val favoriteLandmarks by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val currentRegion by host.session.region.collectAsStateWithLifecycle()

    val resolvedItem = remember(inv, landmark) { inv.resolveItem(landmark) }
    val assetId = resolvedItem.assetId ?: landmark.assetId
    val canToggleFavorite = remember(landmark, inv) {
        PlacesUiLogic.canToggleLandmarkFavorite(landmark, inv)
    }
    val isPinned = remember(landmark, favoriteLandmarks, inv) {
        PlacesUiLogic.isLandmarkPinned(landmark, favoriteLandmarks, inv)
    }
    val cachedNow = remember(landmark, inv, resolvedLandmarks) {
        PlacesUiLogic.resolveCachedLandmarkDestination(landmark, inv, resolvedLandmarks)
    }

    var resolvedDestination by remember(landmark.id, assetId) { mutableStateOf(cachedNow) }
    var isResolving by remember(landmark.id, assetId) { mutableStateOf(cachedNow == null) }
    var copiedSlurl by remember(landmark.id, assetId) { mutableStateOf(false) }

    val effectiveResolved = resolvedDestination ?: cachedNow
    val slurlCopiedMsg = stringResource(ViewerResourceBridge.stringResByName("world_places_slurl_copied", "SLurl copied to clipboard"))
    val unknownPlaceholder = "—"

    LaunchedEffect(landmark.id, assetId) {
        if (cachedNow != null) {
            resolvedDestination = cachedNow
            isResolving = false
            return@LaunchedEffect
        }
        isResolving = true
        try {
            resolvedDestination = PlacesUiLogic.resolveLandmarkDestination(
                item = landmark,
                inv = inv,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                currentRegion = currentRegion,
                fetchLandmarkAsset = fetchLandmarkAssetOverride ?: host.session::fetchLandmarkAsset,
            )
        } finally {
            isResolving = false
        }
    }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureInventoryR.string.inventory_landmark_about_title),
        enableReaderTypographyToggle = true,
        scrollableBody = true,
        modifier = Modifier.testTag("inventory_landmark_confirm_dialog"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            // 1. Landmark Title & Description
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.LocationPlace,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp),
                    )
                    Text(
                        text = landmark.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentCs.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (landmark.description.isNotBlank()) {
                    Text(
                        text = landmark.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(start = LocalLinkpointDensity.current.controlHorizontalPadding + LocalLinkpointDensity.current.listSpacing),
                    )
                }
            }

            // 2. Destination Summary Card
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.cardShape,
                containerColor = contentCs.surfaceContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (isResolving) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding)
                                .testTag("inventory_landmark_inspector_loading"),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CrystalLoader(
                                size = 16.dp,
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("world_map_landmarks_resolving", "Resolving coordinates…")),
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                        ThemedHorizontalDivider()
                    }
                    LandmarkSummaryRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("world_area_search_range_region", "Region")),
                        value = effectiveResolved?.destination?.region ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_region",
                    )
                    ThemedHorizontalDivider()
                    LandmarkSummaryRow(
                        label = stringResource(FeatureInventoryR.string.inventory_landmark_coordinates_label),
                        value = effectiveResolved?.destination?.let { "${it.x}, ${it.y}, ${it.z}" }
                            ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_coordinates",
                        tabularNumbers = true,
                    )
                    ThemedHorizontalDivider()
                    LandmarkSummaryRow(
                        label = stringResource(ViewerResourceBridge.stringResByName("qr_summary_slurl", "SLurl")),
                        value = effectiveResolved?.slurl ?: unknownPlaceholder,
                        valueTestTag = "inventory_landmark_inspector_slurl",
                        secondaryValueStyle = true,
                    )
                }
            }

            if (assetId == null) {
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_landmark_no_destination_asset),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.error,
                    modifier = Modifier.testTag("inventory_landmark_inspector_no_asset"),
                )
            } else if (!isResolving && effectiveResolved == null) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_places_landmark_unresolved", "Landmark coordinates are not available yet.")),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("inventory_landmark_inspector_unresolved"),
                )
            }

            // 3. Primary Full-width Teleport Button
            ThemedButton(
                onClick = {
                    onDismiss()
                    if (assetId != null) {
                        val dest = effectiveResolved?.destination
                        val resolvedRecord = resolvedLandmarks[landmark.id]
                            ?: resolvedLandmarks[resolvedItem.id]
                        host.requestPreTeleportLandmark(
                            assetId = assetId,
                            landmarkName = landmark.name,
                            regionName = dest?.region ?: resolvedRecord?.regionName,
                            x = dest?.x ?: resolvedRecord?.localX?.toInt(),
                            y = dest?.y ?: resolvedRecord?.localY?.toInt(),
                            z = dest?.z ?: resolvedRecord?.localZ?.toInt(),
                            gridX = resolvedRecord?.gridX,
                            gridY = resolvedRecord?.gridY,
                            origin = PreTeleportOrigin.LANDMARK_INSPECTOR,
                        )
                    }
                },
                enabled = assetId != null,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_landmark_inspector_teleport"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.World.NearMe,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_teleport", "Teleport")))
            }

            // 4. Secondary Outlined Action Buttons
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = {
                        val dest = effectiveResolved?.destination ?: return@ThemedButton
                        onDismiss()
                        host.openLocationOnMap(dest)
                    },
                    enabled = effectiveResolved != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_landmark_inspector_show_on_map"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.WorldMap,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(stringResource(ViewerResourceBridge.stringResByName("world_places_action_show_on_map", "Show on Map")))
                    }
                }

                ThemedButton(
                    onClick = {
                        val slurl = effectiveResolved?.slurl ?: return@ThemedButton
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText("SLurl", slurl).toClipEntry(),
                            )
                        }
                        copiedSlurl = true
                        onNotice(slurlCopiedMsg)
                    },
                    enabled = effectiveResolved != null,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_landmark_inspector_copy_slurl"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            stringResource(
                                if (copiedSlurl) {
                                    FeatureInventoryR.string.inventory_landmark_slurl_copied_label
                                } else {
                                    ViewerResourceBridge.stringResByName("world_places_action_copy_slurl", "Copy SLurl")
                                },
                            ),
                        )
                    }
                }

                if (canToggleFavorite) {
                    ThemedButton(
                        onClick = {
                            if (isPinned) {
                                host.session.unpinLandmarkFromFavorites(landmark.id)
                                onNotice(ctx.getString(ViewerResourceBridge.stringResByName("inventory_landmark_unpinned_notice", "Removed \\\"%1\$s\\\" from Favorites."), landmark.name))
                            } else {
                                host.session.pinLandmarkToFavorites(landmark.id)
                                onNotice(ctx.getString(ViewerResourceBridge.stringResByName("inventory_landmark_pinned_notice", "Pinned \\\"%1\$s\\\" to Favorites."), landmark.name))
                            }
                        },
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        checked = isPinned,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_landmark_inspector_favorite"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Favorite,
                                contentDescription = null,
                                tint = if (isPinned) contentCs.primary else contentCs.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                stringResource(
                                    if (isPinned) {
                                        FeatureInventoryR.string.inventory_landmark_unpin_from_favorites
                                    } else {
                                        ViewerResourceBridge.stringResByName("world_map_bookmark_pin_to_favorites", "Pin to Favorites")
                                    },
                                ),
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
        }
    }
}
