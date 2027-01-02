package app.linkpoint.viewer.ui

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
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
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.shouldUseFourColumnMetricStrip
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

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
    onBuyLinden: (() -> Unit)?,
    onWebHistory: (() -> Unit)?,
    portalDisclosure: String,
    hasWebPortal: Boolean,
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
            vertical = LocalLinkpointDensity.current.compactSpacing,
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
                        text = stringResource(FeatureWorldToolsR.string.commerce_linden_payment_modal_current_balance),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = balance?.let { LocaleFormatters.formatLinden(it) }
                            ?: LocaleFormatters.isolateLtr(stringResource(R.string.commerce_linden_placeholder)),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontFamily = LocalLinkpointLook.current.monoFontFamily,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("transactions_balance_amount"),
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics(mergeDescendants = true) {}
                            .testTag("transactions_portal_disclosure"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Info,
                            contentDescription = null,
                            tint = if (hasWebPortal) contentCs.primary else contentCs.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = portalDisclosure,
                            style = MaterialTheme.typography.labelSmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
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
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(
                        text = stringResource(FeatureInventoryR.string.commerce_linden_payment_modal_refresh),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Single-row adaptive actions: at compact widths or large font scales,
            // keep Send L$ inline and collapse secondary actions (Buy L$, Web History,
            // Export CSV) into an overflow menu so the hero stays one 48.dp row high
            // and keeps the Insights toggle above the fold on a 360x600 viewport.
            val sendLabel = stringResource(R.string.transactions_send_linden)
            val buyLabel = stringResource(R.string.transactions_buy_linden)
            val webHistoryLabel = stringResource(R.string.transactions_web_history)
            val exportCsvLabel = stringResource(R.string.transactions_export_csv)
            AdaptiveCardActionBar(
                actions = buildList {
                    add(
                        AdaptiveCardButtonAction(
                            label = sendLabel,
                            icon = LinkpointIcons.Comms.Send,
                            onClick = onSendLinden,
                            contentPadding = compactButtonPadding,
                            variant = ThemedButtonVariant.PRIMARY,
                            testTag = "transactions_send_linden_button",
                        ),
                    )
                    if (onBuyLinden != null) {
                        add(
                            AdaptiveCardButtonAction(
                                label = buyLabel,
                                icon = LinkpointIcons.Action.OpenExternal,
                                onClick = onBuyLinden,
                                contentPadding = compactButtonPadding,
                                variant = ThemedButtonVariant.OUTLINED,
                                testTag = "transactions_buy_linden_button",
                            ),
                        )
                    }
                    if (onWebHistory != null) {
                        add(
                            AdaptiveCardButtonAction(
                                label = webHistoryLabel,
                                icon = LinkpointIcons.World.PublicGlobe,
                                onClick = onWebHistory,
                                contentPadding = compactButtonPadding,
                                variant = ThemedButtonVariant.OUTLINED,
                                testTag = "transactions_web_history_button",
                            ),
                        )
                    }
                    add(
                        AdaptiveCardButtonAction(
                            label = exportCsvLabel,
                            icon = LinkpointIcons.Action.Download,
                            onClick = onExportCsv,
                            enabled = exportEnabled,
                            contentPadding = compactButtonPadding,
                            variant = ThemedButtonVariant.OUTLINED,
                            testTag = "transactions_export_csv_button",
                        ),
                    )
                },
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
                .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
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
