package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.WishlistDemoLinkCandidate
import app.linkpoint.viewer.data.BalanceRunwayStatus
import app.linkpoint.viewer.data.ShoppingWishlistBudgetRollup
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.WishlistCategoryComparison
import app.linkpoint.viewer.data.WishlistComparedItem
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import java.util.Locale
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun ShoppingWishlistBudgetCard(
    rollup: ShoppingWishlistBudgetRollup,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val locale = Locale.getDefault()
    val plannedFormatted = LocaleFormatters.formatLinden(rollup.plannedBuyLinden, locale = locale)
    val capFormatted = LocaleFormatters.formatLinden(rollup.dailyCapLinden, locale = locale)
    val remainingFormatted = LocaleFormatters.formatLinden(rollup.remainingDailyCapLinden, locale = locale)
    val overFormatted = LocaleFormatters.formatLinden(rollup.overDailyCapLinden, locale = locale)
    val todayFormatted = LocaleFormatters.formatLinden(rollup.todayOutflowLinden, locale = locale)
    val monthlyCapFormatted = LocaleFormatters.formatLinden(rollup.monthlyCapLinden, locale = locale)
    val monthlyRemainingFormatted = LocaleFormatters.formatLinden(rollup.remainingMonthlyCapLinden, locale = locale)
    val monthlyOverFormatted = LocaleFormatters.formatLinden(rollup.overMonthlyCapLinden, locale = locale)
    val monthlySpentFormatted = LocaleFormatters.formatLinden(rollup.monthlyOutflowLinden, locale = locale)

    val borderColor = if (rollup.exceedsAnyBudgetCap) cs.error else null
    val trackFillColor = if (rollup.exceedsDailyCap) cs.error else cs.tertiary
    val monthlyTrackFillColor = if (rollup.exceedsMonthlyCap) cs.error else cs.primary

    ThemedCard(
        borderColor = borderColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("shopping_wishlist_budget_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.commerce_wishlist_planned_total, plannedFormatted),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.secondary,
                    modifier = Modifier.testTag("shopping_wishlist_planned_total"),
                )
                Text(
                    text = when {
                        !rollup.hasDailyCap -> stringResource(FeatureInventoryR.string.commerce_wishlist_no_daily_cap)
                        rollup.exceedsDailyCap -> stringResource(FeatureInventoryR.string.commerce_wishlist_daily_cap_over, overFormatted, capFormatted)
                        else -> stringResource(FeatureInventoryR.string.commerce_wishlist_daily_cap_left, remainingFormatted, capFormatted)
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (rollup.exceedsDailyCap) contentCs.error else contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("shopping_wishlist_cap_status"),
                )
            }
            if (rollup.hasDailyCap) {
                ThemedLinearTrack(
                    progress = rollup.progressFraction,
                    fillColor = trackFillColor,
                    height = 8.dp,
                    decorative = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (rollup.hasMonthlyCap) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.commerce_wishlist_monthly_spent, monthlySpentFormatted),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                    )
                    Text(
                        text = if (rollup.exceedsMonthlyCap) {
                            stringResource(
                                FeatureInventoryR.string.commerce_wishlist_monthly_cap_over,
                                monthlyOverFormatted,
                                monthlyCapFormatted,
                            )
                        } else {
                            stringResource(
                                FeatureInventoryR.string.commerce_wishlist_monthly_cap_left,
                                monthlyRemainingFormatted,
                                monthlyCapFormatted,
                            )
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (rollup.exceedsMonthlyCap) contentCs.error else contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("shopping_wishlist_monthly_cap_status"),
                    )
                }
                ThemedLinearTrack(
                    progress = rollup.monthlyProgressFraction,
                    fillColor = monthlyTrackFillColor,
                    height = 8.dp,
                    decorative = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            rollup.balanceRunway?.let { runway ->
                if (runway.status == BalanceRunwayStatus.BURNING) {
                    val days = runway.daysRemaining ?: 0
                    val runwayText = if (runway.wishlistRunwayDeltaDays > 0) {
                        val daysAfterWishlist = (days - runway.wishlistRunwayDeltaDays).coerceAtLeast(0)
                        pluralStringResource(
                            FeatureInventoryR.plurals.commerce_wishlist_runway_impact,
                            runway.wishlistRunwayDeltaDays,
                            runway.wishlistRunwayDeltaDays,
                            daysAfterWishlist,
                        )
                    } else {
                        pluralStringResource(
                            FeatureInventoryR.plurals.commerce_wishlist_runway_days,
                            days,
                            days,
                        )
                    }
                    Text(
                        text = runwayText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (runway.wishlistRunwayDeltaDays > 0) contentCs.tertiary else contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("shopping_wishlist_runway_status"),
                    )
                }
            }
            if (rollup.todayOutflowLinden > 0 || rollup.isHardBlocked) {
                ThemedFlowActionRow(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (rollup.todayOutflowLinden > 0) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.commerce_wishlist_today_spent, todayFormatted),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    if (rollup.isHardBlocked) {
                        val hintRes = if (rollup.exceedsDailyCap) {
                            FeatureInventoryR.string.commerce_wishlist_daily_cap_hard_block_hint
                        } else {
                            FeatureInventoryR.string.commerce_wishlist_budget_hard_block_hint
                        }
                        Text(
                            text = stringResource(hintRes),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.error,
                            modifier = Modifier
                                .padding(start = density.listSpacing)
                                .testTag("shopping_wishlist_hard_block_warning"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ShoppingWishlistComparisonCard(
    compared: WishlistComparedItem,
    groupItemCount: Int,
    onWearDemo: (ShoppingWishlistItem) -> Unit,
    onOpenDemoPicker: (ShoppingWishlistItem) -> Unit,
    onTeleport: (ShoppingWishlistItem) -> Unit,
    onToggleDecision: (ShoppingWishlistItem, WishlistDecision) -> Unit,
    onRemove: (ShoppingWishlistItem) -> Unit,
    modifier: Modifier = Modifier,
    isWearingDemo: Boolean = false,
    demoActionEnabled: Boolean = !isWearingDemo,
    nowMs: Long = System.currentTimeMillis(),
    onScheduleReminder: ((ShoppingWishlistItem) -> Unit)? = null,
) {
    val item = compared.item
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val locale = Locale.getDefault()
    val priceFormatted = LocaleFormatters.formatLinden(item.priceLinden, locale = locale)
    val isBuy = item.decision == WishlistDecision.BUY
    val isSkipped = item.decision == WishlistDecision.SKIPPED
    val isPurchased = item.decision == WishlistDecision.PURCHASED
    val hasDemoLink = !item.linkedDemoId.isNullOrBlank()

    val borderColor = when {
        isBuy -> cs.tertiary
        isPurchased -> cs.primary
        else -> null
    }

    val subtitle = buildString {
        if (item.creatorName.isNotBlank()) {
            append(item.creatorName)
        }
        if (item.regionName.isNotBlank()) {
            if (isNotEmpty()) append(" · ")
            append("${item.regionName} (${item.x}, ${item.y})")
        }
    }

    val teleportLabel = stringResource(
        FeatureInventoryR.string.commerce_wishlist_teleport_cd,
        item.creatorName.ifBlank { item.title },
    )
    val removeLabel = stringResource(FeatureInventoryR.string.commerce_wishlist_remove_item_cd, item.title)

    ThemedCard(
        containerColor = if (isSkipped) cs.surfaceContainerLow else null,
        borderColor = borderColor,
        modifier = modifier
            .testTag("shopping_wishlist_card_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing / 2),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isSkipped) contentCs.onSurfaceVariant else contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                ThemedIconButton(
                    onClick = { onRemove(item) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shopping_wishlist_remove_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = removeLabel,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
            ) {
                Text(
                    text = priceFormatted,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentCs.secondary,
                )
                if (groupItemCount >= 2 && compared.savingsFromHighestLinden > 0 && compared.deltaFromLowestLinden == 0) {
                    val savingsText = stringResource(
                        FeatureInventoryR.string.commerce_wishlist_price_less,
                        LocaleFormatters.formatLinden(compared.savingsFromHighestLinden, locale = locale),
                    )
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = contentCs.tertiaryContainer,
                    ) {
                        Text(
                            text = savingsText,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onTertiaryContainer,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding / 2,
                                vertical = LocalLinkpointDensity.current.compactSpacing / 2,
                            ),
                        )
                    }
                } else if (groupItemCount >= 2 && compared.deltaFromLowestLinden > 0) {
                    val deltaText = stringResource(
                        FeatureInventoryR.string.commerce_wishlist_price_more,
                        LocaleFormatters.formatLinden(compared.deltaFromLowestLinden, locale = locale),
                    )
                    ThemedSurface(
                        shape = look.badgeShape,
                        containerColor = contentCs.surfaceVariant,
                    ) {
                        Text(
                            text = deltaText,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding / 2,
                                vertical = LocalLinkpointDensity.current.compactSpacing / 2,
                            ),
                        )
                    }
                }
                if (item.saleEndsAtMs != null) {
                    ShoppingWishlistSaleBadge(
                        item = item,
                        nowMs = nowMs,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = {
                        if (hasDemoLink) {
                            onWearDemo(item)
                        } else {
                            onOpenDemoPicker(item)
                        }
                    },
                    enabled = demoActionEnabled && !isWearingDemo,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("shopping_wishlist_demo_${item.id}"),
                ) {
                    if (isWearingDemo) {
                        LinkpointLoadingState(
                            layout = LinkpointLoadingLayout.Inline,
                            size = 16.dp,
                            label = stringResource(FeatureInventoryR.string.commerce_wishlist_wearing_demo),
                            labelColor = LocalContentColor.current,
                            modifier = Modifier.testTag("shopping_wishlist_demo_loading_${item.id}"),
                        )
                    } else {
                        Text(
                            text = stringResource(
                                if (hasDemoLink) {
                                    FeatureInventoryR.string.commerce_wishlist_wear_demo
                                } else {
                                    FeatureInventoryR.string.commerce_wishlist_link_demo
                                },
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onScheduleReminder != null && item.isSaleActive(nowMs)) {
                    val remindLabel = stringResource(FeatureInventoryR.string.commerce_wishlist_remind_action)
                    ThemedIconButton(
                        onClick = { onScheduleReminder(item) },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = remindLabel }
                            .testTag("shopping_wishlist_card_remind_${item.id}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Comms.Notifications,
                            contentDescription = null,
                            tint = contentCs.tertiary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = { onTeleport(item) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = teleportLabel }
                        .testTag("shopping_wishlist_teleport_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.LandmarkPin,
                        contentDescription = null,
                        tint = if (isSkipped) contentCs.onSurfaceVariant else contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            val nextDecision = when (item.decision) {
                WishlistDecision.BUY -> WishlistDecision.SKIPPED
                WishlistDecision.SKIPPED -> WishlistDecision.BUY
                WishlistDecision.CONSIDERING -> WishlistDecision.BUY
                WishlistDecision.PURCHASED -> WishlistDecision.PURCHASED
            }
            val decisionButtonLabel = when (item.decision) {
                WishlistDecision.BUY -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_buy)
                WishlistDecision.SKIPPED -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_skip)
                WishlistDecision.CONSIDERING -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_buy)
                WishlistDecision.PURCHASED -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_purchased)
            }
            ThemedButton(
                onClick = {
                    if (!isPurchased) {
                        onToggleDecision(item, nextDecision)
                    }
                },
                enabled = !isPurchased,
                variant = if (isBuy || isPurchased) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                selected = isBuy || isPurchased,
                colors = if (isBuy) {
                    ButtonDefaults.buttonColors(
                        containerColor = contentCs.tertiaryContainer,
                        contentColor = contentCs.onTertiaryContainer,
                    )
                } else {
                    ButtonDefaults.buttonColors()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("shopping_wishlist_decision_${item.id}"),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isBuy || isPurchased) {
                        Icon(
                            imageVector = LinkpointIcons.Status.CheckCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Text(
                        text = decisionButtonLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
fun ShoppingWishlistCategoryPreviewRow(
    comparison: WishlistCategoryComparison,
    onSelectCategory: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val lead = comparison.buyWinner ?: comparison.items.firstOrNull()?.item ?: return
    val priceFormatted = LocaleFormatters.formatLinden(lead.priceLinden, locale = Locale.getDefault())
    val decisionLabel = when (lead.decision) {
        WishlistDecision.BUY -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_buy)
        WishlistDecision.SKIPPED -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_skip)
        WishlistDecision.PURCHASED -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_purchased)
        WishlistDecision.CONSIDERING -> stringResource(FeatureInventoryR.string.commerce_wishlist_decision_considering)
    }

    ThemedCard(
        onClick = { onSelectCategory(comparison.category) },
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .testTag("shopping_wishlist_preview_${comparison.category}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = comparison.category.uppercase(Locale.getDefault()),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "·",
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.outlineVariant,
                )
                Text(
                    text = "${lead.title} · $priceFormatted · $decisionLabel",
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = LinkpointIcons.Nav.Forward,
                contentDescription = null,
                tint = contentCs.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun ShoppingWishlistDemoPickerDialog(
    item: ShoppingWishlistItem,
    suggestions: List<WishlistDemoLinkCandidate>,
    allDemoFolders: List<WishlistDemoLinkCandidate>,
    onSelectCandidate: (WishlistDemoLinkCandidate) -> Unit,
    onUnlinkDemo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val suggestionIds = suggestions.map { it.id }.toSet()
    val remainingFolders = allDemoFolders.filterNot { it.id in suggestionIds }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureInventoryR.string.commerce_wishlist_demo_picker_title),
        text = {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("shopping_wishlist_demo_picker_dialog"),
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                if (suggestions.isNotEmpty()) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.commerce_wishlist_demo_picker_suggested),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.primary,
                    )
                    suggestions.forEach { candidate ->
                        ThemedCard(
                            onClick = { onSelectCandidate(candidate) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("shopping_wishlist_demo_candidate_${candidate.id}"),
                        ) {
                            Text(
                                text = candidate.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (remainingFolders.isNotEmpty()) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.commerce_wishlist_demo_picker_all),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurfaceVariant,
                    )
                    remainingFolders.take(12).forEach { candidate ->
                        ThemedCard(
                            onClick = { onSelectCandidate(candidate) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                        ) {
                            Text(
                                text = candidate.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                if (suggestions.isEmpty() && remainingFolders.isEmpty()) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("commerce_wishlist_demo_picker_empty", "No demo folders found in inventory.")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (!item.linkedDemoId.isNullOrBlank()) {
                ThemedButton(
                    onClick = onUnlinkDemo,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(FeatureInventoryR.string.commerce_wishlist_demo_picker_unlink))
                }
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    )
}
