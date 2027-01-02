package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.GroupAccountingState
import app.linkpoint.core.model.GroupAccountingSubView
import app.linkpoint.core.model.GroupContributionResult
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.GroupParcelsState
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveInputActionRow
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointFieldError
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

/** Standalone scrollable wrapper for testing or embedding the Group Land & L$ tab. */
@Composable
fun GroupLandAndMoneyTab(
    groupId: UUID,
    personalContribution: Int,
    totalContributed: Int?,
    parcelsState: GroupParcelsState,
    accountingState: GroupAccountingState,
    canViewAccounting: Boolean,
    activeSubView: GroupAccountingSubView,
    onSelectSubView: (GroupAccountingSubView) -> Unit,
    onSelectInterval: (Int) -> Unit,
    onApplyContribution: (Int) -> GroupContributionResult,
    onTeleportToParcel: (GroupParcelInfo) -> Unit,
    onRefreshParcels: () -> Unit,
    onRefreshAccounting: () -> Unit,
    modifier: Modifier = Modifier,
    teleportError: String? = null,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize().testTag("group_land_and_money_tab"),
        contentPadding = LocalLinkpointDensity.current.cardContentPadding.withShellOverlayBottom(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
    ) {
        groupLandAndMoneyTabContent(
            groupId = groupId,
            personalContribution = personalContribution,
            totalContributed = totalContributed,
            parcelsState = parcelsState,
            accountingState = accountingState,
            canViewAccounting = canViewAccounting,
            activeSubView = activeSubView,
            onSelectSubView = onSelectSubView,
            onSelectInterval = onSelectInterval,
            onApplyContribution = onApplyContribution,
            onTeleportToParcel = onTeleportToParcel,
            onRefreshParcels = onRefreshParcels,
            onRefreshAccounting = onRefreshAccounting,
            teleportError = teleportError,
        )
    }
}

/**
 * Populates the `Land & L$` tab inside [GroupsScreen]'s `LazyColumn`.
 * Follows the approved Group Detail — Land & L$ mockup with three cards:
 * 1. Land & Tier Contribution
 * 2. Group Parcels (with Teleport actions)
 * 3. Group L$ Accounting (gated behind `GroupPowers.GP_ACCOUNTING_ACCOUNTABLE`)
 */
fun LazyListScope.groupLandAndMoneyTabContent(
    groupId: UUID,
    personalContribution: Int,
    totalContributed: Int?,
    parcelsState: GroupParcelsState,
    accountingState: GroupAccountingState,
    canViewAccounting: Boolean,
    activeSubView: GroupAccountingSubView,
    onSelectSubView: (GroupAccountingSubView) -> Unit,
    onSelectInterval: (Int) -> Unit,
    onApplyContribution: (Int) -> GroupContributionResult,
    onTeleportToParcel: (GroupParcelInfo) -> Unit,
    onRefreshParcels: () -> Unit,
    onRefreshAccounting: () -> Unit,
    teleportError: String? = null,
) {
    item(key = "grp_land_tier_card_$groupId") {
        GroupLandTierContributionCard(
            groupId = groupId,
            personalContribution = personalContribution,
            totalLandInUse = if (parcelsState.hasReceivedReply) parcelsState.totalLandInUse else null,
            totalContributed = totalContributed,
            onApplyContribution = onApplyContribution,
        )
    }

    item(key = "grp_land_parcels_card_$groupId") {
        GroupParcelsCard(
            parcelsState = parcelsState,
            teleportError = teleportError,
            onTeleportToParcel = onTeleportToParcel,
            onRefreshParcels = onRefreshParcels,
        )
    }

    item(key = "grp_land_accounting_card_$groupId") {
        GroupAccountingCard(
            accountingState = accountingState,
            canViewAccounting = canViewAccounting,
            activeSubView = activeSubView,
            onSelectSubView = onSelectSubView,
            onSelectInterval = onSelectInterval,
            onRefreshAccounting = onRefreshAccounting,
        )
    }
}

@Composable
fun GroupLandTierContributionCard(
    groupId: UUID,
    personalContribution: Int,
    totalLandInUse: Int?,
    totalContributed: Int?,
    onApplyContribution: (Int) -> GroupContributionResult,
) {
    val cs = MaterialTheme.colorScheme
    var contributionInput by remember(groupId, personalContribution) {
        mutableStateOf(personalContribution.toString())
    }
    var validationError by remember(groupId) { mutableStateOf<String?>(null) }
    var submissionError by remember(groupId) { mutableStateOf<String?>(null) }
    var statusMessage by remember(groupId) { mutableStateOf<String?>(null) }
    val invalidMsg = stringResource(FeatureSocialR.string.group_land_contribution_invalid)
    val offlineMsg = stringResource(FeatureSocialR.string.group_land_contribution_offline)
    val savedMsg = stringResource(FeatureSocialR.string.group_land_contribution_saved)

    val availableLand = if (totalLandInUse != null && totalContributed != null) {
        totalContributed - totalLandInUse
    } else {
        null
    }

    ThemedToolPanel(
        title = stringResource(FeatureSocialR.string.group_land_tier_panel_title),
        modifier = Modifier.testTag("group_land_tier_panel"),
    ) {
        ThemedSurface(
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            AdaptiveActionButtonGroup(
                modifier = Modifier.padding(
                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                        look = LocalLinkpointLook.current,
                        defaultHorizontal = LocalLinkpointDensity.current.cardPadding,
                    ),
                    vertical = LocalLinkpointDensity.current.cardPadding,
                ),
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalAlignment = Alignment.Top,
            ) { itemModifier ->
                LandTierMetricColumn(
                    label = stringResource(ViewerResourceBridge.stringResByName("group_land_metric_in_use", "In Use")),
                    value = formatAreaOrDash(totalLandInUse),
                    valueColor = contentCs.onSurface,
                    modifier = itemModifier.testTag("group_land_metric_in_use"),
                )
                LandTierMetricColumn(
                    label = stringResource(ViewerResourceBridge.stringResByName("group_land_metric_contributed", "Contributed")),
                    value = formatAreaOrDash(totalContributed),
                    valueColor = contentCs.onSurface,
                    modifier = itemModifier.testTag("group_land_metric_contributed"),
                )
                LandTierMetricColumn(
                    label = stringResource(ViewerResourceBridge.stringResByName("group_land_metric_available", "Available")),
                    value = formatAreaOrDash(availableLand),
                    valueColor = if (availableLand != null && availableLand < 0) contentCs.error else contentCs.primary,
                    modifier = itemModifier.testTag("group_land_metric_available"),
                )
            }
        }

        AdaptiveInputActionRow(
            rowVerticalAlignment = Alignment.Bottom,
            input = { fieldModifier ->
                ThemedTextField(
                    value = contributionInput,
                    onValueChange = { updated ->
                        contributionInput = updated
                        validationError = null
                        submissionError = null
                        statusMessage = null
                    },
                    label = { Text(stringResource(FeatureSocialR.string.group_land_your_contribution_label)) },
                    singleLine = true,
                    isError = validationError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = fieldModifier
                        .linkpointFieldError(validationError)
                        .testTag("group_land_contribution_input"),
                )
            },
            action = { buttonModifier ->
                ThemedButton(
                    onClick = {
                        val parsed = contributionInput.trim().toIntOrNull()
                        if (parsed == null || parsed < 0) {
                            validationError = invalidMsg
                            submissionError = null
                            statusMessage = null
                        } else {
                            when (onApplyContribution(parsed)) {
                                GroupContributionResult.Submitted -> {
                                    validationError = null
                                    submissionError = null
                                    statusMessage = savedMsg
                                }

                                GroupContributionResult.InvalidAmount -> {
                                    validationError = invalidMsg
                                    submissionError = null
                                    statusMessage = null
                                }

                                GroupContributionResult.NotConnected -> {
                                    validationError = null
                                    submissionError = offlineMsg
                                    statusMessage = null
                                }
                            }
                        }
                    },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = buttonModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_land_contribution_apply"),
                ) {
                    Text(stringResource(FeatureSocialR.string.group_land_apply_button))
                }
            },
        )

        val errorText = validationError ?: submissionError
        if (errorText != null) {
            // Mirror c1173 / iOS s2106: group contribution
            // validation error migrates to ThemedInline --
            // ERROR tone (assertive by default, explicit
            // here), explicit bodySmall (footnote analog),
            // no bottom/trailing action, testTag kept.
            ThemedInlineStatusBanner(
                message = errorText,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_land_contribution_error"),
            )
        } else if (statusMessage != null) {
            Text(
                text = statusMessage!!,
                style = MaterialTheme.typography.bodySmall,
                color = cs.primary,
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("group_land_contribution_status"),
            )
        }
    }
}

@Composable
private fun LandTierMetricColumn(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier.semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GroupParcelsCard(
    parcelsState: GroupParcelsState,
    teleportError: String?,
    onTeleportToParcel: (GroupParcelInfo) -> Unit,
    onRefreshParcels: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val title = if (parcelsState.hasReceivedReply) {
        stringResource(FeatureSocialR.string.group_land_parcels_panel_title_count, parcelsState.parcels.size)
    } else {
        stringResource(FeatureSocialR.string.group_land_parcels_panel_title)
    }

    ThemedToolPanel(
        title = title,
        modifier = Modifier.testTag("group_land_parcels_panel"),
    ) {
        if (teleportError != null) {
            // Mirror c1174: group teleport error migrates
            // to ThemedInline -- ERROR tone (assertive by
            // default, explicit here), explicit bodySmall
            // (footnote analog), no bottom/trailing
            // action, testTag kept.
            ThemedInlineStatusBanner(
                message = teleportError,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("group_land_teleport_error"),
            )
        }

        val parcelsError = parcelsState.error
        when {
            parcelsState.loading && !parcelsState.hasReceivedReply -> {
                LinkpointStateBlock(
                    message = stringResource(FeatureSocialR.string.group_land_parcels_loading),
                    kind = StateBlockKind.LOADING,
                    scrollable = false,
                    modifier = Modifier.testTag("group_land_parcels_loading"),
                )
            }

            parcelsError != null && parcelsState.parcels.isEmpty() -> {
                LinkpointStateBlock(
                    message = resolveGroupLandErrorMessage(parcelsError),
                    kind = StateBlockKind.ERROR,
                    actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                    onAction = onRefreshParcels,
                    scrollable = false,
                    modifier = Modifier.testTag("group_land_parcels_error"),
                )
            }

            parcelsState.parcels.isEmpty() -> {
                LinkpointStateBlock(
                    message = stringResource(FeatureSocialR.string.group_land_parcels_empty),
                    kind = StateBlockKind.EMPTY,
                    actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                    onAction = onRefreshParcels,
                    scrollable = false,
                    modifier = Modifier.testTag("group_land_parcels_empty"),
                )
            }

            else -> {
                Column(modifier = Modifier.fillMaxWidth()) {
                    parcelsState.parcels.forEachIndexed { index, parcel ->
                        if (index > 0) {
                            ThemedHorizontalDivider()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                                .testTag("group_land_parcel_row_$index"),
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Text(
                                    text = parcel.name.ifBlank { "—" },
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val simLabel = parcel.simName.ifBlank { "—" }
                                val areaLabel = formatAreaOrDash(parcel.actualArea.takeIf { it > 0 })
                                Text(
                                    text = "$simLabel · $areaLabel",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ThemedButton(
                                onClick = { onTeleportToParcel(parcel) },
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("group_land_parcel_teleport_$index"),
                            ) {
                                Text(stringResource(FeatureSocialR.string.group_land_teleport_button))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupAccountingCard(
    accountingState: GroupAccountingState,
    canViewAccounting: Boolean,
    activeSubView: GroupAccountingSubView,
    onSelectSubView: (GroupAccountingSubView) -> Unit,
    onSelectInterval: (Int) -> Unit,
    onRefreshAccounting: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ThemedToolPanel(
        title = stringResource(FeatureSocialR.string.group_land_accounting_panel_title),
        modifier = Modifier.testTag("group_land_accounting_panel"),
    ) {
        if (!canViewAccounting) {
            LinkpointStateBlock(
                title = stringResource(FeatureSocialR.string.group_land_accounting_no_permission_title),
                message = stringResource(FeatureSocialR.string.group_land_accounting_no_permission_body),
                kind = StateBlockKind.EMPTY,
                icon = LinkpointIcons.System.Locked,
                scrollable = false,
                modifier = Modifier.testTag("group_land_accounting_permission_notice"),
            )
            return@ThemedToolPanel
        }

        val accountingSubViews = listOf(
            SubViewEntry("planning", stringResource(FeatureSocialR.string.commerce_group_accounting_tab_planning)),
            SubViewEntry("details", stringResource(FeatureSocialR.string.commerce_group_accounting_tab_details)),
            SubViewEntry("sales", stringResource(FeatureSocialR.string.commerce_group_accounting_tab_sales)),
        )
        ThemedSegmentedSubViewBar(
            entries = accountingSubViews,
            selectedId = activeSubView.name.lowercase(),
            onSelect = { id ->
                GroupAccountingSubView.entries
                    .firstOrNull { it.name.equals(id, ignoreCase = true) }
                    ?.let(onSelectSubView)
            },
            hideOnLcars = false,
            scrollable = false,
            labelProvider = { entry ->
                when (entry.id) {
                    "planning" -> stringResource(FeatureSocialR.string.group_land_accounting_tab_planning)
                    "details" -> stringResource(FeatureSocialR.string.group_land_accounting_tab_details)
                    else -> stringResource(FeatureSocialR.string.group_land_accounting_tab_sales)
                }
            },
            testTagProvider = { entry -> "group_accounting_subtab_${entry.id}" },
        )

        val currentInterval = accountingState.currentInterval.coerceAtLeast(0)
        val matchingSummary = accountingState.summary?.takeIf { it.currentInterval == currentInterval }
        val matchingDetails = accountingState.details?.takeIf { it.currentInterval == currentInterval }
        val matchingTransactions = accountingState.transactions?.takeIf { it.currentInterval == currentInterval }
        val periodStartDate = when (activeSubView) {
            GroupAccountingSubView.PLANNING -> matchingSummary?.startDate
            GroupAccountingSubView.DETAILS -> matchingDetails?.startDate
            GroupAccountingSubView.SALES -> matchingTransactions?.startDate
        }?.takeIf { it.isNotBlank() }

        val periodLabel = periodStartDate ?: if (currentInterval == 0) {
            stringResource(FeatureSocialR.string.group_land_accounting_period_current)
        } else {
            stringResource(FeatureSocialR.string.group_land_accounting_period_weeks_ago, currentInterval)
        }

        ThemedSurface(
            shape = LocalLinkpointLook.current.tileShape,
            containerColor = cs.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.microSpacing),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedIconButton(
                    onClick = { onSelectInterval(currentInterval + 1) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_accounting_prev_period"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronLeft,
                        contentDescription = stringResource(FeatureSocialR.string.group_land_accounting_prev_period_cd),
                    )
                }
                Text(
                    text = periodLabel,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("group_accounting_period_label"),
                )
                ThemedIconButton(
                    onClick = { if (currentInterval > 0) onSelectInterval(currentInterval - 1) },
                    enabled = currentInterval > 0,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("group_accounting_next_period"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = stringResource(FeatureSocialR.string.group_land_accounting_next_period_cd),
                    )
                }
            }
        }

        when (activeSubView) {
            GroupAccountingSubView.PLANNING -> GroupAccountingPlanningView(
                accountingState = accountingState,
                onRefresh = onRefreshAccounting,
            )

            GroupAccountingSubView.DETAILS -> GroupAccountingDetailsView(
                accountingState = accountingState,
                onRefresh = onRefreshAccounting,
            )

            GroupAccountingSubView.SALES -> GroupAccountingSalesView(
                accountingState = accountingState,
                onRefresh = onRefreshAccounting,
            )
        }
    }
}

@Composable
private fun GroupAccountingPlanningView(
    accountingState: GroupAccountingState,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val currentInterval = accountingState.currentInterval.coerceAtLeast(0)
    val summary = accountingState.summary?.takeIf { it.currentInterval == currentInterval }
    val summaryError = accountingState.summaryError
    if (accountingState.loadingSummary && summary == null) {
        LinkpointStateBlock(
            message = stringResource(FeatureSocialR.string.group_land_accounting_loading),
            kind = StateBlockKind.LOADING,
            scrollable = false,
            modifier = Modifier.testTag("group_accounting_planning_loading"),
        )
        return
    }
    if (summaryError != null && summary == null) {
        LinkpointStateBlock(
            message = resolveGroupLandErrorMessage(summaryError),
            kind = StateBlockKind.ERROR,
            actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
            onAction = onRefresh,
            scrollable = false,
            modifier = Modifier.testTag("group_accounting_planning_error"),
        )
        return
    }
    if (summary == null) {
        LinkpointStateBlock(
            message = stringResource(FeatureSocialR.string.group_land_accounting_planning_empty),
            kind = StateBlockKind.EMPTY,
            actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
            onAction = onRefresh,
            scrollable = false,
            modifier = Modifier.testTag("group_accounting_planning_empty"),
        )
        return
    }

    val balanceText = LocaleFormatters.formatLinden(summary.balance)
    val feesText = LocaleFormatters.formatLinden(summary.landAndDirectoryFeesCurrent)
    val creditsText = LocaleFormatters.formatLinden(summary.totalCredits)
    val debitsText = LocaleFormatters.formatLinden(summary.totalDebits)
    val stipendText = summary.projectedStipendPerMember?.let {
        stringResource(FeatureSocialR.string.group_land_accounting_stipend_per_member, LocaleFormatters.formatLinden(it))
    } ?: "—"

    Column(modifier = Modifier.fillMaxWidth().testTag("group_accounting_planning_table")) {
        AccountingKeyValueRow(
            label = stringResource(FeatureSocialR.string.group_land_accounting_current_balance),
            value = balanceText,
            valueColor = cs.onSurface,
            testTag = "group_accounting_balance",
        )
        ThemedHorizontalDivider()
        AccountingKeyValueRow(
            label = stringResource(FeatureSocialR.string.group_land_accounting_land_dir_fees),
            value = feesText,
            valueColor = cs.onSurface,
            testTag = "group_accounting_fees",
        )
        ThemedHorizontalDivider()
        AccountingKeyValueRow(
            label = stringResource(FeatureSocialR.string.group_land_accounting_total_credits),
            value = creditsText,
            valueColor = cs.primary,
            testTag = "group_accounting_credits",
        )
        ThemedHorizontalDivider()
        AccountingKeyValueRow(
            label = stringResource(FeatureSocialR.string.group_land_accounting_total_debits),
            value = debitsText,
            valueColor = cs.onSurface,
            testTag = "group_accounting_debits",
        )
        ThemedHorizontalDivider()
        AccountingKeyValueRow(
            label = stringResource(FeatureSocialR.string.group_land_accounting_projected_stipend),
            value = stipendText,
            valueColor = cs.onSurface,
            testTag = "group_accounting_stipend",
        )
    }
}

@Composable
private fun GroupAccountingDetailsView(
    accountingState: GroupAccountingState,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val currentInterval = accountingState.currentInterval.coerceAtLeast(0)
    val details = accountingState.details?.takeIf { it.currentInterval == currentInterval }
    val detailsError = accountingState.detailsError
    when {
        accountingState.loadingDetails && details == null -> {
            LinkpointStateBlock(
                message = stringResource(FeatureSocialR.string.group_land_accounting_loading),
                kind = StateBlockKind.LOADING,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_details_loading"),
            )
        }

        detailsError != null && details == null -> {
            LinkpointStateBlock(
                message = resolveGroupLandErrorMessage(detailsError),
                kind = StateBlockKind.ERROR,
                actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_details_error"),
            )
        }

        details == null || details.items.isEmpty() -> {
            LinkpointStateBlock(
                message = stringResource(FeatureSocialR.string.group_land_accounting_details_empty),
                kind = StateBlockKind.EMPTY,
                actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_details_empty"),
            )
        }

        else -> {
            Column(modifier = Modifier.fillMaxWidth().testTag("group_accounting_details_list")) {
                details.items.forEachIndexed { index, entry ->
                    if (index > 0) {
                        ThemedHorizontalDivider()
                    }
                    AccountingKeyValueRow(
                        label = entry.description.ifBlank { "—" },
                        value = LocaleFormatters.formatLinden(entry.amount),
                        valueColor = if (entry.amount > 0) cs.primary else cs.onSurface,
                        testTag = "group_accounting_detail_row_$index",
                    )
                }
            }
        }
    }
}

@Composable
private fun GroupAccountingSalesView(
    accountingState: GroupAccountingState,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val currentInterval = accountingState.currentInterval.coerceAtLeast(0)
    val transactions = accountingState.transactions?.takeIf { it.currentInterval == currentInterval }
    val transactionsError = accountingState.transactionsError
    when {
        accountingState.loadingTransactions && transactions == null -> {
            LinkpointStateBlock(
                message = stringResource(FeatureSocialR.string.group_land_accounting_loading),
                kind = StateBlockKind.LOADING,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_sales_loading"),
            )
        }

        transactionsError != null && transactions == null -> {
            LinkpointStateBlock(
                message = resolveGroupLandErrorMessage(transactionsError),
                kind = StateBlockKind.ERROR,
                actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_sales_error"),
            )
        }

        transactions == null || transactions.items.isEmpty() -> {
            LinkpointStateBlock(
                message = stringResource(FeatureSocialR.string.group_land_accounting_sales_empty),
                kind = StateBlockKind.EMPTY,
                actionLabel = stringResource(FeatureSocialR.string.group_land_refresh_button),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier.testTag("group_accounting_sales_empty"),
            )
        }

        else -> {
            Column(modifier = Modifier.fillMaxWidth().testTag("group_accounting_sales_list")) {
                transactions.items.forEachIndexed { index, tx ->
                    if (index > 0) {
                        ThemedHorizontalDivider()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("group_accounting_sale_row_$index"),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Text(
                                text = tx.item.ifBlank { "—" },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${tx.user.ifBlank { "—" }} · ${tx.time.ifBlank { "—" }}",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = LocaleFormatters.formatLinden(tx.amount),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = if (tx.amount > 0) cs.primary else cs.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountingKeyValueRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    AdaptiveCompactEntityHeader(
        modifier =
        Modifier
            .defaultMinSize(minHeight = 48.dp)
            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
            .semantics(mergeDescendants = true) {}
            .testTag(testTag),
        horizontalSpacing = LocalLinkpointDensity.current.screenPadding,
        title = {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailing = {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@Composable
private fun formatAreaOrDash(squareMeters: Int?): String = if (squareMeters == null) {
    "—"
} else {
    stringResource(ViewerResourceBridge.stringResByName("group_land_area_sqm", "%1\$s m²"), LocaleFormatters.formatInteger(squareMeters))
}

@Composable
private fun resolveGroupLandErrorMessage(error: LandRequestError): String = when (error) {
    LandRequestError.TimedOut -> stringResource(ViewerResourceBridge.stringResByName("group_land_request_timeout_error", "Request timed out."))
    is LandRequestError.Custom -> error.message
}
