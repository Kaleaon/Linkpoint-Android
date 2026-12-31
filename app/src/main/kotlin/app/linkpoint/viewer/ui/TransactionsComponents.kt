package app.linkpoint.viewer.ui

import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import java.util.Locale

@Composable
internal fun LindeXBuyPackageDialog(
    onSelectPackage: (Int) -> Unit,
    onSelectCustomAmount: () -> Unit,
    onDismiss: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily

    ThemedDialog(
        title = stringResource(R.string.transactions_buy_linden_title),
        subtitle = stringResource(R.string.transactions_buy_linden_subtitle),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("transactions_buy_linden_sheet"),
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("transactions_buy_linden_cancel"),
            ) {
                Text(stringResource(UiComponentsR.string.action_cancel), fontWeight = FontWeight.SemiBold)
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            TransactionsLogic.LINDEX_PACKAGE_AMOUNTS.forEach { amount ->
                ThemedButton(
                    onClick = { onSelectPackage(amount) },
                    variant = ThemedButtonVariant.TONAL,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                        vertical = LocalLinkpointDensity.current.cardPadding,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 56.dp)
                        .testTag("transactions_buy_package_$amount"),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = LocaleFormatters.formatLinden(amount),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = monoFont,
                                    fontWeight = FontWeight.Bold,
                                ),
                                color = contentCs.onSurface,
                            )
                            Text(
                                text = stringResource(R.string.transactions_buy_linden_package_caption),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = LinkpointIcons.Nav.ChevronRight,
                            contentDescription = null,
                            tint = contentCs.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            ThemedButton(
                onClick = onSelectCustomAmount,
                variant = ThemedButtonVariant.OUTLINED,
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding,
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .testTag("transactions_buy_custom_amount"),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.transactions_buy_linden_custom_option),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.transactions_buy_linden_custom_caption),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.TilesGrid,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.transactions_buy_linden_handoff_note),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun TransactionsHeroCard(
    balance: Int?,
    isConnected: Boolean,
    activeWindow: TransactionsTimeWindow,
    onWindowSelected: (TransactionsTimeWindow) -> Unit,
    inflowLabel: String,
    outflowLabel: String,
    totals: SessionTotals,
    filteredCount: Int,
    onRefresh: () -> Unit,
    onSendLinden: () -> Unit,
    onBuyLinden: () -> Unit,
    onExportCsv: () -> Unit,
    exportEnabled: Boolean,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val compactButtonPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
    val netFlow = totals.inflow - totals.outflow
    val netColor = when {
        netFlow > 0 -> lp.ok
        netFlow < 0 -> cs.error
        else -> cs.onSurface
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("transactions_hero_card"),
        contentPadding = PaddingValues(
            horizontal = LocalLinkpointDensity.current.cardPadding,
            vertical = LocalLinkpointDensity.current.listSpacing,
        ),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(WorldToolsR.string.commerce_linden_payment_modal_current_balance),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = balance?.let { LocaleFormatters.formatLinden(it) }
                            ?: LocaleFormatters.isolateLtr(stringResource(WorldToolsR.string.commerce_linden_placeholder)),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("transactions_balance_amount"),
                    )
                    if (isConnected && balance != null) {
                        val currentLocale = Locale.getDefault()
                        val approxUsd = LocaleFormatters.formatDecimal(
                            TransactionsLogic.approximateUsd(balance),
                            decimals = 2,
                            locale = currentLocale,
                        )
                        val benchmarkRate = LocaleFormatters.formatDecimal(
                            TransactionsLogic.LINDEX_BENCHMARK_LINDEN_PER_USD,
                            decimals = 1,
                            locale = currentLocale,
                        )
                        Text(
                            text = stringResource(
                                R.string.transactions_hero_approx_usd_format,
                                approxUsd,
                                benchmarkRate,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("transactions_balance_usd_estimate"),
                        )
                    }
                }
                Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                ThemedButton(
                    enabled = isConnected,
                    onClick = onRefresh,
                    contentPadding = compactButtonPadding,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("transactions_refresh_button"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(InventoryR.string.commerce_linden_payment_modal_refresh),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Single-row adaptive actions: at compact widths or large font scales,
            // keep Send L$ inline and collapse Buy L$ / Export CSV into an overflow
            // menu so the hero stays one 48.dp row high and keeps the Insights toggle
            // above the fold on a 360x600 viewport.
            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_send_linden),
                        icon = LinkpointIcons.Comms.Send,
                        onClick = onSendLinden,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.PRIMARY,
                        testTag = "transactions_send_linden_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_buy_linden),
                        icon = LinkpointIcons.Inventory.ShoppingCart,
                        onClick = onBuyLinden,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "transactions_buy_linden_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.transactions_export_csv),
                        icon = LinkpointIcons.Action.Download,
                        onClick = onExportCsv,
                        enabled = exportEnabled,
                        contentPadding = compactButtonPadding,
                        variant = ThemedButtonVariant.OUTLINED,
                        testTag = "transactions_export_csv_button",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.OVERFLOW_SECONDARY,
                horizontalSpacing = 6.dp,
                overflowButtonTestTag = "transactions_actions_more_button",
                overflowMenuTestTag = "transactions_actions_more_menu",
                modifier = Modifier.testTag("transactions_primary_actions"),
            )

            val windows = listOf(
                Triple(TransactionsTimeWindow.SESSION, R.string.transactions_window_session, "session"),
                Triple(TransactionsTimeWindow.TODAY, R.string.transactions_window_today, "today"),
                Triple(TransactionsTimeWindow.DAYS_7, R.string.transactions_window_7d, "7d"),
                Triple(TransactionsTimeWindow.DAYS_30, R.string.transactions_window_30d, "30d"),
                Triple(TransactionsTimeWindow.ALL, R.string.transactions_window_all, "all"),
            )
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transactions_time_window_chips"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(windows, key = { it.third }) { (window, labelRes, tagSuffix) ->
                    ThemedChip(
                        selected = activeWindow == window,
                        onClick = { onWindowSelected(window) },
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("transactions_window_$tagSuffix"),
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transactions_metrics_strip"),
            ) {
                val inflowValue = LocaleFormatters.formatSignedLinden(totals.inflow, alwaysShowPositiveSign = true)
                val outflowValue = LocaleFormatters.formatSignedLinden(-totals.outflow)
                val netLabel = stringResource(R.string.transactions_net_flow)
                val netValue = LocaleFormatters.formatSignedLinden(netFlow, alwaysShowPositiveSign = netFlow > 0)
                val countLabel = stringResource(R.string.transactions_filtered_count)
                val countValue = LocaleFormatters.formatInteger(filteredCount)

                if (shouldUseFourColumnMetricStrip(maxWidth, currentEffectiveFontScale())) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        TransactionsMetricTile(
                            label = inflowLabel,
                            value = inflowValue,
                            valueColor = lp.ok,
                            modifier = Modifier.weight(1f).testTag("transactions_session_inflow_card"),
                        )
                        TransactionsMetricTile(
                            label = outflowLabel,
                            value = outflowValue,
                            valueColor = contentCs.onSurface,
                            modifier = Modifier.weight(1f).testTag("transactions_session_outflow_card"),
                        )
                        TransactionsMetricTile(
                            label = netLabel,
                            value = netValue,
                            valueColor = netColor,
                            modifier = Modifier.weight(1f).testTag("transactions_net_flow_card"),
                        )
                        TransactionsMetricTile(
                            label = countLabel,
                            value = countValue,
                            valueColor = contentCs.onSurface,
                            modifier = Modifier.weight(1f).testTag("transactions_filtered_count_card"),
                        )
                    }
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            TransactionsMetricTile(
                                label = inflowLabel,
                                value = inflowValue,
                                valueColor = lp.ok,
                                modifier = Modifier.weight(1f).testTag("transactions_session_inflow_card"),
                            )
                            TransactionsMetricTile(
                                label = outflowLabel,
                                value = outflowValue,
                                valueColor = contentCs.onSurface,
                                modifier = Modifier.weight(1f).testTag("transactions_session_outflow_card"),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            TransactionsMetricTile(
                                label = netLabel,
                                value = netValue,
                                valueColor = netColor,
                                modifier = Modifier.weight(1f).testTag("transactions_net_flow_card"),
                            )
                            TransactionsMetricTile(
                                label = countLabel,
                                value = countValue,
                                valueColor = contentCs.onSurface,
                                modifier = Modifier.weight(1f).testTag("transactions_filtered_count_card"),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TransactionsMetricTile(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        shape = look.tileShape,
        containerColor = cs.surfaceContainerLow,
        modifier = modifier,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                    fontWeight = FontWeight.Bold,
                ),
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
