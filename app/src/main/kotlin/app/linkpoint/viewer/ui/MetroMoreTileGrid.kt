package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedDensityTokens
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole

/**
 * Computes the adaptive Metro (`NavChrome.TOP_PIVOT`) live tile column count from the available
 * container width, active [fontScale], and optional [densityTokens]:
 * - `< SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT` (`360.dp`) or `fontScale >= 1.5f` -> 1 column
 * - `360.dp..599.dp` -> 2 columns (phone)
 * - `600.dp..839.dp` -> 3 columns (medium / foldable)
 * - `>= 840.dp` -> 4 columns (expanded tablet / desktop)
 *
 * Delegates to [moreHubTileColumnsForWidth] so looser [densityTokens] padding steps down columns
 * whenever remaining per-tile text width falls below [MORE_HUB_TILE_MIN_TEXT_WIDTH].
 */
internal fun metroMoreTileColumnsForWidth(
    availableWidth: Dp,
    fontScale: Float = 1f,
    densityTokens: ResolvedDensityTokens? = null,
): Int = moreHubTileColumnsForWidth(
    availableWidth = availableWidth,
    fontScale = fontScale,
    densityTokens = densityTokens,
)

internal fun metroMoreTileColorPairs(cs: ColorScheme): List<Pair<Color, Color>> = listOf(
    cs.primary to cs.onPrimary,
    cs.secondary to cs.onSecondary,
    cs.tertiary to cs.onTertiary,
    cs.primaryContainer to cs.onPrimaryContainer,
)

internal fun resolveMetroTileSubtitleColor(
    contentColor: Color,
    backgroundColor: Color,
    alpha: Float = 0.88f,
    minContrast: Double = ColorContrast.WCAG_AA_TEXT,
): Color {
    val opaqueBg = backgroundColor.copy(alpha = 1f)
    val dimmed = ColorContrast.compositeOver(contentColor.copy(alpha = alpha), opaqueBg)
    return ColorContrast.ensureMinContrast(dimmed, opaqueBg, minContrast)
}

internal data class MetroMoreTileModel(
    val testTag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val badgeTag: String? = null,
    val onClick: () -> Unit,
)

private fun resolveActiveOutfitName(inventory: InventoryState): String? {
    val cofId = inventory.currentOutfitFolderId() ?: return null
    val cofItems = inventory.items[cofId].orEmpty()
    for (item in cofItems) {
        val folderId = inventory.resolveLinkedFolderId(item) ?: continue
        val name = inventory.folders[folderId]?.name?.trim()
        if (!name.isNullOrEmpty()) return name
    }
    return null
}

@Composable
internal fun buildMetroMoreTileModel(
    screen: MoreScreen,
    unreadNotifications: Int,
    unreadGroupNotices: Int,
    regionName: String?,
    formattedBalance: String,
    inventory: InventoryState = InventoryState(),
    blockedCount: Int = 0,
    cacheBytesUsed: Long = 0L,
    onClick: () -> Unit,
): MetroMoreTileModel {
    val defaultSubtitle = stringResource(screen.subtitleRes)
    val cofId = inventory.currentOutfitFolderId()
    val wornItemCount = cofId?.let { id -> inventory.items[id]?.count { it.assetType != 25 } } ?: 0
    val savedOutfitCount = inventory.collectPersonalOutfitsTree().wearableOutfitFolders.size
    val outfitsBadgeCount = if (savedOutfitCount > 0) savedOutfitCount else wornItemCount
    val inventoryItemCount = inventory.totalLoadedItemCount()
    val subtitle =
        when (screen) {
            MoreScreen.PLACES -> regionName?.takeIf { it.isNotBlank() } ?: defaultSubtitle

            MoreScreen.TRANSACTIONS -> formattedBalance

            MoreScreen.OUTFITS -> resolveActiveOutfitName(inventory)
                ?: wornItemCount.takeIf { it > 0 }?.let {
                    pluralStringResource(R.plurals.settings_outfits_hero_worn_count, it, it)
                }
                ?: defaultSubtitle

            MoreScreen.BLOCKED -> blockedCount.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.social_radar_blocked_count, it, it)
            } ?: defaultSubtitle

            MoreScreen.CACHE -> cacheBytesUsed.takeIf { it > 0L }?.let {
                AssetCacheManager.formatBytes(it)
            } ?: defaultSubtitle

            MoreScreen.INVENTORY -> inventoryItemCount.takeIf { it > 0 }?.let {
                pluralStringResource(R.plurals.inventory_folder_item_count, it, it)
            } ?: defaultSubtitle

            else -> defaultSubtitle
        }
    val (badgeCount, badgeTag) =
        when (screen) {
            MoreScreen.NOTICES -> unreadNotifications to "more_item_notices_badge"
            MoreScreen.GROUPS -> unreadGroupNotices to "more_item_groups_badge"
            MoreScreen.OUTFITS -> outfitsBadgeCount to if (outfitsBadgeCount > 0) "more_item_outfits_badge" else null
            MoreScreen.BLOCKED -> blockedCount to if (blockedCount > 0) "more_item_blocked_badge" else null
            MoreScreen.INVENTORY -> inventoryItemCount to if (inventoryItemCount > 0) "more_item_inventory_badge" else null
            else -> 0 to null
        }
    return MetroMoreTileModel(
        testTag = "more_item_${screen.name.lowercase()}",
        title = stringResource(screen.shortTitleRes),
        subtitle = subtitle,
        icon = screen.icon,
        badgeCount = badgeCount,
        badgeTag = badgeTag,
        onClick = onClick,
    )
}

@Composable
internal fun MetroMoreTileGrid(
    tiles: List<MetroMoreTileModel>,
    columns: Int,
    metroTileColors: List<Pair<Color, Color>>,
    colorOffset: Int,
    modifier: Modifier = Modifier,
) {
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val safeColumns = columns.coerceAtLeast(1)
        val tileWidth = ((maxWidth - spacing * (safeColumns - 1)) / safeColumns).coerceAtLeast(48.dp)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            tiles.chunked(safeColumns).forEachIndexed { rowIdx, rowItems ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Max),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    rowItems.forEachIndexed { colIdx, tile ->
                        val tileIndex = colorOffset + rowIdx * safeColumns + colIdx
                        val (liveBg, liveFg) = metroTileColors[tileIndex % metroTileColors.size]
                        MetroMoreLiveTile(
                            tile = tile,
                            backgroundColor = liveBg,
                            contentColor = liveFg,
                            modifier = Modifier
                                .width(tileWidth)
                                .fillMaxHeight(),
                        )
                    }
                    repeat(safeColumns - rowItems.size) {
                        Spacer(modifier = Modifier.width(tileWidth))
                    }
                }
            }
        }
    }
}

@Composable
private fun MetroMoreLiveTile(
    tile: MetroMoreTileModel,
    backgroundColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    // Authentic Windows Phone / Metro 0dp solid-accent Live Tile with telemetry and counter badge.
    ThemedSurface(
        onClick = tile.onClick,
        role = ThemedSurfaceRole.TILE,
        shape = RectangleShape,
        containerColor = backgroundColor,
        contentColor = contentColor,
        useDefaultBorder = false,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        allowNeutralCardFillNormalization = false,
        modifier =
        modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 96.dp)
            .semantics { role = Role.Button }
            .testTag(tile.testTag),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = tile.icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(26.dp),
                )
                val badgeTag = tile.badgeTag
                if (tile.badgeCount > 0 && badgeTag != null) {
                    val badgeLabel = if (tile.badgeCount > 99) "99+" else tile.badgeCount.toString()
                    ThemedSurface(
                        shape = RectangleShape,
                        containerColor = contentColor,
                        contentColor = backgroundColor,
                        modifier = Modifier.testTag(badgeTag),
                    ) {
                        Text(
                            text = badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.listSpacing))
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = tile.title.lowercase(),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (tile.subtitle.isNotBlank()) {
                    Text(
                        text = tile.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = resolveMetroTileSubtitleColor(
                            contentColor = contentColor,
                            backgroundColor = backgroundColor,
                            minContrast = LocalLinkpointLook.current.textFloor,
                        ),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
