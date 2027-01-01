package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Collapsible global Favorites bar rendered inside `Root.kt`'s `activeContent` so all
 * `NavChrome` layout packs inherit one-tap landmark teleports without per-shell duplication.
 */
@Composable
fun FavoritesBar(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val favorites by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val inv by host.session.inventory.collectAsStateWithLifecycle()

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.loadPlacesFolders()
            }
        }
    }

    ThemedSurface(
        role = ThemedSurfaceRole.PANEL,
        modifier = modifier
            .fillMaxWidth()
            .testTag("favorites_bar"),
        containerColor = cs.surfaceContainerLow,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = true,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            val density = LocalLinkpointLook.current.densityTokens
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.cardPadding, vertical = density.rowVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (favorites.isEmpty()) {
                    ThemedClickableSurface(
                        onClick = host::openPlacesDrawer,
                        role = ThemedSurfaceRole.CARD,
                        shape = LocalLinkpointLook.current.chipShape,
                        color = contentCs.surfaceContainerHigh,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("favorites_bar_empty_chip"),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.world_places_no_favorites_chip),
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    LazyRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        contentPadding = PaddingValues(end = LocalLinkpointDensity.current.microSpacing),
                    ) {
                        items(favorites, key = { it.id }) { item ->
                            val resolvedAssetId = remember(item, inv) {
                                inv.resolveItem(item).assetId ?: item.assetId
                            }
                            ThemedClickableSurface(
                                onClick = {
                                    if (resolvedAssetId != null) {
                                        val _ = runConnectedSessionAction(host.session) {
                                            host.session.teleportToLandmark(resolvedAssetId, item.name)
                                        }
                                    }
                                },
                                enabled = isConnected && resolvedAssetId != null,
                                role = ThemedSurfaceRole.CARD,
                                shape = LocalLinkpointLook.current.chipShape,
                                color = contentCs.surfaceContainerHigh,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("favorites_bar_chip_${item.id}"),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.cardPadding),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // Trailing Places pill button matching Stitch design
                ThemedClickableSurface(
                    onClick = host::openPlacesDrawer,
                    role = ThemedSurfaceRole.CARD,
                    shape = LocalLinkpointLook.current.chipShape,
                    color = contentCs.surfaceContainerHigh,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("favorites_bar_places_button"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Favorite,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("world_map_places", "Places")),
                            style = MaterialTheme.typography.labelMedium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                ThemedIconButton(
                    onClick = { host.setShowFavoritesBar(false) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("favorites_bar_collapse_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(FeatureInventoryR.string.world_places_hide_favorites_bar_cd),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }
    }
}
