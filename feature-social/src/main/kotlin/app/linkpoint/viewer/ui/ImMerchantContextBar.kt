package app.linkpoint.viewer.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/**
 * Collapsible merchant buyer purchase context bar displayed inside active 1-to-1 IM threads
 * when one or more incoming verified L$ payments match the active IM peer.
 *
 * Hidden completely when [purchases] is empty so non-merchant IM threads remain uncluttered.
 */
@Composable
fun ImMerchantContextBar(
    peerId: UUID,
    purchases: List<MerchantBuyerPurchase>,
    isConnected: Boolean,
    onRedeliver: (MerchantBuyerPurchase) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (purchases.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val look = LocalLinkpointLook.current
    var expanded by rememberSaveable(peerId) { mutableStateOf(true) }
    var showAll by rememberSaveable(peerId) { mutableStateOf(false) }

    val latestAmount = purchases.first().notice.amount
    val headerSummary = pluralStringResource(
        FeatureSocialR.plurals.im_merchant_purchases_summary,
        purchases.size,
        purchases.size,
        LocaleFormatters.formatLinden(latestAmount),
    )
    val toggleCd = if (expanded) {
        stringResource(FeatureSocialR.string.im_merchant_context_collapse_cd)
    } else {
        stringResource(FeatureSocialR.string.im_merchant_context_expand_cd)
    }
    val visiblePurchases = remember(purchases, showAll) {
        if (showAll) purchases else purchases.take(MerchantImContextLogic.DEFAULT_VISIBLE_PURCHASES)
    }
    val nowMs = remember(purchases) { System.currentTimeMillis() }
    val paymentReceivedFallback = stringResource(FeatureSocialR.string.im_merchant_purchase_fallback_description)

    ResponsiveReadingChromeContainer(modifier = modifier) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerLow,
            shape = look.tileShape,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = density.screenPadding, vertical = look.densityTokens.compactSpacing)
                .testTag("im_merchant_context_bar"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            role = Role.Button,
                            sound = if (!expanded) UiInteractionSound.TOGGLE_ON else UiInteractionSound.TOGGLE_OFF,
                        ) { expanded = !expanded }
                        .semantics { contentDescription = toggleCd }
                        .padding(horizontal = density.sectionSpacing, vertical = look.densityTokens.compactSpacing)
                        .testTag("im_merchant_context_toggle"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Inventory.ShoppingBag,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = headerSummary,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (expanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                    )
                }

                if (expanded) {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = density.sectionSpacing, vertical = look.densityTokens.compactSpacing)
                            .testTag("im_merchant_purchases_list"),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        visiblePurchases.forEach { purchase ->
                            val itemText = purchase.displayDescription.ifBlank { paymentReceivedFallback }
                            val relativeTime = DateUtils.getRelativeTimeSpanString(
                                purchase.notice.timestampMs,
                                nowMs,
                                DateUtils.MINUTE_IN_MILLIS,
                                DateUtils.FORMAT_ABBREV_RELATIVE,
                            ).toString()
                            val amountLabel = LocaleFormatters.formatLinden(purchase.notice.amount)
                            val isMatched = purchase.redeliveryFolderId != null
                            val actionCd = if (isMatched) {
                                stringResource(
                                    FeatureSocialR.string.im_merchant_redeliver_cd,
                                    purchase.matchedListing?.folderName?.ifBlank { itemText } ?: itemText,
                                )
                            } else {
                                stringResource(
                                    FeatureSocialR.string.im_merchant_send_item_cd,
                                    itemText,
                                )
                            }
                            val actionLabel = if (isMatched) {
                                stringResource(FeatureSocialR.string.im_merchant_redeliver_action)
                            } else {
                                stringResource(FeatureSocialR.string.im_merchant_send_item_action)
                            }
                            val actionTag = if (isMatched) {
                                "im_merchant_redeliver_${purchase.notice.id}"
                            } else {
                                "im_merchant_send_item_${purchase.notice.id}"
                            }
                            AdaptiveContentActionRow(
                                modifier = Modifier.testTag("im_merchant_purchase_row_${purchase.notice.id}"),
                                horizontalSpacing = look.densityTokens.compactSpacing,
                                verticalSpacing = look.densityTokens.compactSpacing,
                                content = {
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                                    ) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                                            itemVerticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = amountLabel,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = contentCs.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                text = relativeTime,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = contentCs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        Text(
                                            text = itemText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = contentCs.onSurface,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                                actions = {
                                    ThemedButton(
                                        onClick = { onRedeliver(purchase) },
                                        enabled = isConnected,
                                        variant = if (isMatched) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .semantics { contentDescription = actionCd }
                                            .testTag(actionTag),
                                    ) {
                                        Text(
                                            text = actionLabel,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                            )
                        }

                        if (purchases.size > MerchantImContextLogic.DEFAULT_VISIBLE_PURCHASES) {
                            ThemedButton(
                                onClick = { showAll = !showAll },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("im_merchant_context_show_all"),
                            ) {
                                Text(
                                    text = if (showAll) {
                                        stringResource(FeatureSocialR.string.im_merchant_purchases_show_less)
                                    } else {
                                        stringResource(FeatureSocialR.string.im_merchant_purchases_show_all, purchases.size)
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
