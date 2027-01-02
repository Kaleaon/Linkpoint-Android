package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import java.util.Locale
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/**
 * Formats a remaining sale duration in milliseconds as a compact human-readable countdown
 * (`2d 4h`, `3h 15m`, `42m`, or `0m`).
 */
fun formatSaleCountdown(remainingMs: Long): String {
    if (remainingMs <= 0L) return "0m"
    val totalMinutes = (remainingMs + 59_999L) / 60_000L
    val days = totalMinutes / (24L * 60L)
    val hours = (totalMinutes % (24L * 60L)) / 60L
    val minutes = totalMinutes % 60L
    return when {
        days > 0L -> "${days}d ${hours}h"
        hours > 0L -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}

/** Compact sale countdown badge shown on wishlist comparison cards and expiring-soon cards. */
@Composable
fun ShoppingWishlistSaleBadge(
    item: ShoppingWishlistItem,
    nowMs: Long,
    modifier: Modifier = Modifier,
) {
    val remaining = item.remainingSaleMs(nowMs) ?: return
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val cs = MaterialTheme.colorScheme
    val isExpired = remaining <= 0L
    val isUrgent = !isExpired && remaining <= 6L * 60L * 60L * 1000L
    val containerColor = when {
        isExpired -> cs.surfaceVariant
        isUrgent -> cs.errorContainer
        else -> cs.secondaryContainer
    }
    val label = if (isExpired) {
        stringResource(FeatureInventoryR.string.commerce_wishlist_sale_ended)
    } else {
        stringResource(FeatureInventoryR.string.commerce_wishlist_sale_ends_in, formatSaleCountdown(remaining))
    }

    ThemedSurface(
        shape = look.badgeShape,
        containerColor = containerColor,
        modifier = modifier.testTag("shopping_wishlist_sale_badge_${item.id}"),
    ) {
        val surfaceCs = MaterialTheme.colorScheme
        val contentColor = when {
            isExpired -> surfaceCs.onSurfaceVariant
            isUrgent -> surfaceCs.onErrorContainer
            else -> surfaceCs.onSecondaryContainer
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(
                horizontal = density.menuItemHorizontalPadding / 2,
                vertical = density.compactSpacing / 2,
            ),
        )
    }
}

/**
 * Horizontal **Expiring Soon** countdown strip shown at the top of [ShoppingWishlistDrawerContent]
 * whenever any active wishlist items have weekend sale deadlines within the expiring-soon window.
 */
@Composable
fun ShoppingWishlistExpiringSoonStrip(
    items: List<ShoppingWishlistItem>,
    nowMs: Long,
    onScheduleReminder: ((ShoppingWishlistItem) -> Unit)?,
    onTeleport: (ShoppingWishlistItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val locale = Locale.getDefault()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("shopping_wishlist_expiring_soon_strip"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        Text(
            text = stringResource(FeatureInventoryR.string.commerce_wishlist_expiring_soon_title),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = cs.tertiary,
            modifier = Modifier.testTag("shopping_wishlist_expiring_soon_heading"),
        )
        LinkpointHorizontalScrollStrip(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
            verticalAlignment = Alignment.Top,
        ) {
            items.forEach { item ->
                val priceFormatted = LocaleFormatters.formatLinden(item.priceLinden, locale = locale)
                val teleportCd = stringResource(
                    FeatureInventoryR.string.commerce_wishlist_teleport_cd,
                    item.creatorName.ifBlank { item.title },
                )
                ThemedCard(
                    borderColor = cs.tertiary,
                    modifier = Modifier
                        .widthIn(min = 216.dp, max = 256.dp)
                        .testTag("shopping_wishlist_expiring_card_${item.id}"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Column(
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = priceFormatted,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = contentCs.secondary,
                            )
                            ShoppingWishlistSaleBadge(
                                item = item,
                                nowMs = nowMs,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (onScheduleReminder != null) {
                                ThemedButton(
                                    onClick = { onScheduleReminder(item) },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("shopping_wishlist_remind_${item.id}"),
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing / 2),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Comms.Notifications,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = stringResource(FeatureInventoryR.string.commerce_wishlist_remind_action),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            ThemedIconButton(
                                onClick = { onTeleport(item) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { contentDescription = teleportCd }
                                    .testTag("shopping_wishlist_expiring_teleport_${item.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.World.LandmarkPin,
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
