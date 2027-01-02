package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.core.model.SpendCategoryClassifier
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.BalanceRunwayForecast
import app.linkpoint.viewer.data.BalanceRunwayStatus
import app.linkpoint.viewer.data.CategorySpendTotal
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedActionChip
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@StringRes
internal fun spendCategoryLabelRes(category: SpendCategory): Int = when (category) {
    SpendCategory.RENT_AND_LAND -> R.string.transactions_category_rent_land
    SpendCategory.SHOPPING_AND_FASHION -> R.string.transactions_category_shopping_fashion
    SpendCategory.EVENTS_AND_TIPS -> R.string.transactions_category_events_tips
    SpendCategory.UPLOADS_AND_FEES -> R.string.transactions_category_uploads_fees
    SpendCategory.GIFTS_AND_TRANSFERS -> R.string.transactions_category_gifts_transfers
    SpendCategory.OTHER -> R.string.transactions_category_other
}

@Composable
internal fun spendCategoryLabel(category: SpendCategory): String = stringResource(spendCategoryLabelRes(category))

internal fun formatShortMonthDay(date: LocalDate, locale: Locale = Locale.getDefault()): String = date.format(DateTimeFormatter.ofPattern("MMM d", locale))

@Composable
internal fun BalanceRunwayCard(
    forecast: BalanceRunwayForecast,
    compactCardPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val locale = Locale.getDefault()

    val isLowRunway = forecast.status == BalanceRunwayStatus.BURNING && (forecast.daysRemaining ?: Int.MAX_VALUE) <= 7
    val isDepleted = forecast.status == BalanceRunwayStatus.ZERO_BALANCE
    val accentColor = when {
        isDepleted || isLowRunway -> cs.error
        forecast.status == BalanceRunwayStatus.GROWING -> lp.ok
        else -> cs.primary
    }
    val containerColor = when {
        isDepleted || isLowRunway -> cs.themedSurfaceTint(cs.error, alpha = 0.12f)
        forecast.status == BalanceRunwayStatus.BURNING -> cs.themedSurfaceTint(cs.primary, alpha = 0.10f)
        else -> cs.surfaceContainerLow
    }

    val headlineText = when (forecast.status) {
        BalanceRunwayStatus.BURNING -> {
            val days = forecast.daysRemaining ?: 0
            pluralStringResource(R.plurals.transactions_runway_days_remaining, days, days)
        }

        BalanceRunwayStatus.GROWING -> stringResource(R.string.transactions_runway_net_positive)

        BalanceRunwayStatus.STABLE_ZERO_BURN -> stringResource(R.string.transactions_runway_no_burn)

        BalanceRunwayStatus.ZERO_BALANCE -> stringResource(R.string.transactions_runway_zero_balance)

        BalanceRunwayStatus.BALANCE_UNAVAILABLE -> stringResource(R.string.transactions_runway_unavailable)
    }

    val detailText = when (forecast.status) {
        BalanceRunwayStatus.BURNING -> {
            val burnLinden = LocaleFormatters.formatLinden(forecast.avgDailyNetBurnRounded, locale = locale)
            val estDate = forecast.estimatedZeroDate
            if (estDate != null) {
                val formattedDate = remember(estDate, locale) { formatShortMonthDay(estDate, locale) }
                stringResource(R.string.transactions_runway_burn_detail, burnLinden, formattedDate)
            } else {
                stringResource(R.string.transactions_runway_burn_detail_no_date, burnLinden)
            }
        }

        BalanceRunwayStatus.GROWING,
        BalanceRunwayStatus.STABLE_ZERO_BURN,
        -> stringResource(R.string.transactions_runway_net_positive_detail)

        BalanceRunwayStatus.ZERO_BALANCE -> {
            if (forecast.avgDailyNetBurnLinden > 0.0) {
                val burnLinden = LocaleFormatters.formatLinden(forecast.avgDailyNetBurnRounded, locale = locale)
                stringResource(R.string.transactions_runway_burn_detail_no_date, burnLinden)
            } else {
                null
            }
        }

        BalanceRunwayStatus.BALANCE_UNAVAILABLE -> null
    }

    ThemedAccordionBodyContainer(
        containerColor = containerColor,
        borderColor = cs.themedBorderTint(accentColor, alpha = 0.45f),
        boxedContentPadding = compactCardPadding,
        modifier = modifier
            .fillMaxWidth()
            .testTag("transactions_balance_runway_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
        ) {
            Text(
                text = stringResource(R.string.transactions_runway_title),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.linkpointHeading(),
            )
            Text(
                text = headlineText,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontFamily = look.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = accentColor,
                modifier = Modifier.testTag("transactions_balance_runway_headline"),
            )
            if (detailText != null) {
                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("transactions_balance_runway_detail"),
                )
            }
            if (forecast.wishlistBuyLinden > 0 && forecast.wishlistRunwayDeltaDays > 0) {
                val wishlistFormatted = LocaleFormatters.formatLinden(forecast.wishlistBuyLinden, locale = locale)
                Text(
                    text = pluralStringResource(
                        R.plurals.transactions_runway_wishlist_impact,
                        forecast.wishlistRunwayDeltaDays,
                        wishlistFormatted,
                        forecast.wishlistRunwayDeltaDays,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.tertiary,
                    modifier = Modifier.testTag("transactions_balance_runway_wishlist_delta"),
                )
            }
        }
    }
}

@Composable
internal fun BudgetEnvelopeTile(
    title: String,
    progressText: String,
    spentLinden: Int,
    capLinden: Int,
    overMessage: String,
    compactCardPadding: PaddingValues,
    cardTestTag: String,
    overBannerTestTag: String,
    modifier: Modifier = Modifier,
    resetDateLabel: String? = null,
) {
    val look = LocalLinkpointLook.current
    val contentCs = MaterialTheme.colorScheme
    val overBy = (spentLinden - capLinden).coerceAtLeast(0)
    val ratio = if (capLinden > 0) (spentLinden.toFloat() / capLinden.toFloat()).coerceIn(0f, 1f) else 0f

    if (look.look.card == CardStyle.BOX) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = contentCs.surfaceContainerLow,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        contentPadding = compactCardPadding,
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTestTag),
    ) {
        val tileCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing)) {
            ThemedAdaptiveKeyValueRow(
                labelWeight = 0.5f,
                valueWeight = 0.5f,
                rowVerticalAlignment = Alignment.CenterVertically,
                stackWidthThreshold = 260.dp,
                label = { labelModifier ->
                    Column(modifier = labelModifier) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelSmall,
                            color = tileCs.onSurfaceVariant,
                        )
                        if (!resetDateLabel.isNullOrBlank()) {
                            Text(
                                text = resetDateLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = tileCs.onSurfaceVariant,
                            )
                        }
                    }
                },
                value = { valueModifier ->
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = look.monoFontFamily,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        color = if (overBy > 0) tileCs.error else tileCs.onSurface,
                        modifier = valueModifier,
                    )
                },
            )
            ThemedLinearTrack(
                progress = ratio,
                fillColor = if (overBy > 0) tileCs.error else tileCs.primary,
                contentDescription = title,
                modifier = Modifier.fillMaxWidth(),
            )
            if (overBy > 0) {
                ThemedInlineStatusBanner(
                    message = overMessage,
                    tone = StatusBadgeTone.ERROR,
                    textStyle = MaterialTheme.typography.labelSmall,
                    liveRegionMode = LiveRegionMode.Assertive,
                    modifier = Modifier.testTag(overBannerTestTag),
                )
            }
        }
    }
}

@Composable
internal fun SpendByCategoryCard(
    breakdown: List<CategorySpendTotal>,
    selectedCategory: SpendCategory?,
    onSelectCategory: (SpendCategory) -> Unit,
    compactCardPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    if (breakdown.isEmpty()) return
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val locale = Locale.getDefault()

    if (look.look.card == CardStyle.BOX) {
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
    }
    ThemedAccordionBodyContainer(
        containerColor = cs.surfaceContainerLow,
        boxedContentPadding = compactCardPadding,
        modifier = modifier
            .fillMaxWidth()
            .testTag("transactions_spend_by_category_card"),
    ) { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.transactions_spend_by_category_title),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
            }
            val hintText = if (selectedCategory != null) {
                stringResource(
                    R.string.transactions_spend_by_category_filtered_hint,
                    spendCategoryLabel(selectedCategory),
                )
            } else {
                stringResource(R.string.transactions_spend_by_category_hint)
            }
            Text(
                text = hintText,
                style = MaterialTheme.typography.labelSmall,
                color = if (selectedCategory != null) contentCs.primary else contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("transactions_spend_by_category_hint"),
            )

            breakdown.forEach { entry ->
                val isSelected = selectedCategory == entry.category
                val label = spendCategoryLabel(entry.category)
                val formattedAmount = LocaleFormatters.formatLinden(entry.totalOutflowLinden, locale = locale)
                val percentInt = (entry.shareFraction * 100f).roundToInt().coerceIn(0, 100)
                val rowBg = if (isSelected) {
                    contentCs.themedSurfaceTint(contentCs.primary, alpha = 0.12f)
                } else {
                    contentCs.surfaceContainerLow
                }

                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    shape = look.tileShape,
                    containerColor = rowBg,
                    useDefaultBorder = false,
                    border = if (isSelected) {
                        look.borderStroke(
                            color = contentCs.themedBorderTint(contentCs.primary, alpha = 0.65f),
                            containerColor = rowBg,
                        )
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClick = { onSelectCategory(entry.category) },
                        )
                        .testTag("transactions_category_row_${entry.category.name}"),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = look.densityTokens.listSpacing,
                                vertical = look.densityTokens.compactSpacing,
                            ),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        ThemedAdaptiveKeyValueRow(
                            labelWeight = 0.55f,
                            valueWeight = 0.45f,
                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                            verticalSpacing = look.densityTokens.microSpacing,
                            rowVerticalAlignment = Alignment.CenterVertically,
                            stackWidthThreshold = 260.dp,
                            label = { labelModifier ->
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (isSelected) contentCs.primary else contentCs.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = labelModifier,
                                )
                            },
                            value = { valueModifier ->
                                Text(
                                    text = stringResource(
                                        R.string.transactions_spend_by_category_row_amount,
                                        formattedAmount,
                                        percentInt,
                                    ),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = look.monoFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = if (isSelected) contentCs.primary else contentCs.onSurface,
                                    modifier = valueModifier,
                                )
                            },
                        )
                        ThemedLinearTrack(
                            progress = entry.shareFraction,
                            fillColor = if (isSelected) contentCs.primary else contentCs.secondary,
                            height = 6.dp,
                            decorative = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReceiptCategoryOverrideSection(
    notice: PaymentNotice,
    onSelectCategory: (SpendCategory?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val contentCs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val resolved = remember(notice) { SpendCategoryClassifier.resolve(notice) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("transactions_receipt_category_section"),
        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
    ) {
        Text(
            text = "${stringResource(R.string.transactions_receipt_label_category)}: ${spendCategoryLabel(resolved)}",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = contentCs.onSurface,
        )
        Text(
            text = stringResource(R.string.transactions_receipt_category_override_hint),
            style = MaterialTheme.typography.labelSmall,
            color = contentCs.onSurfaceVariant,
        )
        ThemedFlowActionRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = 6.dp,
            verticalSpacing = 6.dp,
        ) {
            if (notice.categoryOverride != null) {
                ThemedActionChip(
                    onClick = { onSelectCategory(null) },
                    label = { Text(stringResource(R.string.transactions_receipt_category_auto)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_receipt_category_auto"),
                )
            }
            SpendCategory.entries.forEach { category ->
                val isSelected = resolved == category
                ThemedChip(
                    selected = isSelected,
                    onClick = { onSelectCategory(category) },
                    label = { Text(spendCategoryLabel(category)) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_receipt_category_chip_${category.name}"),
                )
            }
        }
    }
}
