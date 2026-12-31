package app.linkpoint.viewer.ui

import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelSaleValidationResult
import app.linkpoint.core.model.ParcelSaleValidator
import app.linkpoint.core.model.canSetParcelSale
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.CommerceLedgerBreakdownCard
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCommerceConfirmationDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.audioSelectable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/** Pure, host-JVM-testable helpers for [SellLandModal]. */
object SellLandModalDefaults {
    const val RESIDENT_SEARCH_DEBOUNCE_MS = 250L
    const val MAX_SUGGESTIONS = 5

    /** Parse a user-entered L$ sale price string into a non-negative integer, or null if invalid. */
    fun parseSalePrice(raw: String): Int? = ParcelSaleValidator.parseSalePrice(raw)

    /**
     * Resolve the authorized buyer UUID from explicit UUID input, selected resident suggestion,
     * UUID pasted into the search box, or the parcel's existing authorized buyer.
     */
    fun resolveBuyerId(
        selectedResident: ResidentSuggestion?,
        uuidText: String,
        searchQuery: String,
        existingBuyerId: UUID?,
    ): UUID? {
        if (uuidText.isNotBlank()) {
            return parseFallbackUuid(uuidText)
        }
        if (selectedResident != null) {
            return selectedResident.agentId.takeIf { it != Messages.NULL_UUID }
        }
        parseFallbackUuid(searchQuery)?.let { return it }
        return existingBuyerId?.takeIf { it != Messages.NULL_UUID }
    }
}

/**
 * Dedicated Sell Land modal built on [ThemedToolPanel], matching [BuyLandModal] ergonomics
 * and the approved Stitch mockup (`8c8647ee118b4b55b4fe4cb9777ab9f3`).
 */
@Composable
fun SellLandModal(
    host: ViewerHost,
    parcel: ParcelInfo,
    onDismiss: () -> Unit,
    onSubmitSale: (forSale: Boolean, salePrice: Int, authBuyerId: UUID?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme

    val sessionState by session.state.collectAsStateWithLifecycle()
    val balance by session.balance.collectAsStateWithLifecycle()
    val groups by session.groups.collectAsStateWithLifecycle()
    val gridSearch by session.gridSearch.collectAsStateWithLifecycle()
    val nearbyAvatars by host.visibleNearby.collectAsStateWithLifecycle()
    val friends by session.friends.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()

    val isConnected = sessionState == ConnectionState.CONNECTED
    val isCurrentlyForSale = (parcel.parcelFlags and ParcelFlags.FOR_SALE) != 0L
    val canSetSale = canSetParcelSale(parcel, session.selfId, groups)
    val existingBuyerId = remember(parcel.localId, parcel.authBuyerId) {
        parcel.authBuyerId?.takeIf { it != Messages.NULL_UUID }
    }

    var priceText by remember(parcel.localId, isCurrentlyForSale, parcel.salePrice) {
        mutableStateOf(if (isCurrentlyForSale) parcel.salePrice.toString() else "")
    }
    var sellToSpecificResident by remember(parcel.localId, isCurrentlyForSale, existingBuyerId) {
        mutableStateOf(isCurrentlyForSale && existingBuyerId != null)
    }
    var residentQuery by remember(parcel.localId) { mutableStateOf("") }
    var selectedResident by remember(parcel.localId) { mutableStateOf<ResidentSuggestion?>(null) }
    var showUuidFallback by remember(parcel.localId) { mutableStateOf(false) }
    var uuidText by remember(parcel.localId) { mutableStateOf("") }

    LaunchedEffect(isConnected) {
        if (isConnected && balance == null) {
            try {
                session.refreshBalance()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Balance remains unknown until next refresh
            }
        }
    }

    LaunchedEffect(existingBuyerId, isConnected) {
        if (existingBuyerId != null && isConnected && knownNames[existingBuyerId].isNullOrBlank()) {
            try {
                session.requestAvatarNames(listOf(existingBuyerId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep fallback label until name arrives
            }
        }
    }

    LaunchedEffect(sellToSpecificResident, residentQuery, isConnected) {
        if (sellToSpecificResident && isConnected) {
            val trimmed = residentQuery.trim()
            if (trimmed.length >= 2) {
                delay(SellLandModalDefaults.RESIDENT_SEARCH_DEBOUNCE_MS)
                try {
                    session.searchPeople(trimmed)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Directory search unavailable; nearby/friends/UUID remain usable
                }
            }
        }
    }

    val residentSourceLabels = residentSuggestionSourceLabels()
    val suggestions = remember(
        residentQuery,
        gridSearch.people,
        nearbyAvatars,
        friends,
        knownNames,
        session.selfId,
        residentSourceLabels,
    ) {
        buildResidentSuggestions(
            query = residentQuery,
            directoryPeople = gridSearch.people,
            nearbyAvatars = nearbyAvatars,
            friends = friends,
            knownNames = knownNames,
            selfId = session.selfId,
            sourceLabels = residentSourceLabels,
        ).take(SellLandModalDefaults.MAX_SUGGESTIONS)
    }

    val parsedPrice = SellLandModalDefaults.parseSalePrice(priceText)
    val resolvedBuyerId = if (sellToSpecificResident) {
        SellLandModalDefaults.resolveBuyerId(
            selectedResident = selectedResident,
            uuidText = uuidText,
            searchQuery = residentQuery,
            existingBuyerId = existingBuyerId,
        )
    } else {
        null
    }
    val validation = ParcelSaleValidator.validateSale(
        parcel = parcel,
        selfId = session.selfId,
        groups = groups,
        forSale = true,
        salePrice = parsedPrice,
        specificBuyer = sellToSpecificResident,
        authBuyerId = resolvedBuyerId,
    )

    val priceError = if (priceText.isNotBlank() && parsedPrice == null) {
        stringResource(WorldToolsR.string.settings_sell_land_price_invalid)
    } else {
        null
    }
    val uuidError = if (showUuidFallback && uuidText.isNotBlank() && parseFallbackUuid(uuidText) == null) {
        stringResource(WorldToolsR.string.settings_sell_land_uuid_invalid)
    } else {
        null
    }
    val showFreePublicWarning = !sellToSpecificResident && parsedPrice == 0

    val parcelFallback = stringResource(WorldToolsR.string.settings_estate_tools_parcel_fallback)
    val parcelTitle = parcel.name.ifBlank { parcelFallback }
    val formattedArea = BuyLandModalDefaults.formatWholeNumber(parcel.areaSqm)
    val formattedCurrentPrice = BuyLandModalDefaults.formatWholeNumber(parcel.salePrice)
    val formattedSaleAmount = parsedPrice?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback()
    val formattedBalance = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback()
    val projectedBalanceOnSale = if (balance != null && parsedPrice != null) balance!! + parsedPrice else null
    val formattedProjectedBalanceOnSale = projectedBalanceOnSale?.let {
        LocaleFormatters.formatLinden(it)
    } ?: LocaleFormatters.lindenFallback()
    val summaryStrip = if (isCurrentlyForSale) {
        stringResource(WorldToolsR.string.settings_sell_land_summary_for_sale, parcelTitle, formattedArea, formattedCurrentPrice)
    } else {
        stringResource(WorldToolsR.string.settings_sell_land_summary_not_for_sale, parcelTitle, formattedArea)
    }

    ThemedCommerceConfirmationDialog(
        title = stringResource(
            if (isCurrentlyForSale) WorldToolsR.string.settings_sell_land_edit_title else WorldToolsR.string.settings_sell_land_title,
        ),
        onDismissRequest = onDismiss,
        modifier = modifier.testTag("sell_land_modal"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            // 1. Compact Parcel Summary Strip
            Text(
                text = summaryStrip,
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("sell_land_summary_strip"),
            )

            // 2. Sale Price (L$) numeric input
            ThemedTextField(
                value = priceText,
                onValueChange = { input ->
                    if (input.length <= 12) {
                        priceText = input
                    }
                },
                label = { Text(stringResource(WorldToolsR.string.settings_sell_land_price_label)) },
                placeholder = { Text("0") },
                trailingIcon = {
                    Text(
                        text = "L$",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                    )
                },
                singleLine = true,
                isError = priceError != null,
                errorMessage = priceError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("sell_land_price_input"),
            )

            // 3. Authorized Buyer scope chips
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                ThemedSectionTitle(
                    title = stringResource(WorldToolsR.string.settings_sell_land_authorized_buyer),
                    fillMaxWidth = true,
                )
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = false,
                            label = stringResource(WorldToolsR.string.settings_sell_land_sell_to_anyone),
                            testTag = "sell_land_scope_anyone",
                        ),
                        ThemedSegmentedOption(
                            value = true,
                            label = stringResource(WorldToolsR.string.settings_sell_land_specific_resident),
                            testTag = "sell_land_scope_specific",
                        ),
                    ),
                    selectedValue = sellToSpecificResident,
                    onSelect = { sellToSpecificResident = it },
                    role = Role.RadioButton,
                    fillMaxWidth = true,
                    compact = true,
                )
            }

            // Inline warning when listing for L$ 0 to Anyone
            if (showFreePublicWarning) {
                ThemedInlineStatusBanner(
                    message = stringResource(WorldToolsR.string.settings_sell_land_free_public_warning),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sell_land_free_public_warning"),
                )
            }

            // 4. Specific Resident search, suggestions, and UUID fallback
            if (sellToSpecificResident) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    ThemedSearchTextField(
                        value = residentQuery,
                        onValueChange = { residentQuery = it },
                        label = { Text(stringResource(WorldToolsR.string.settings_sell_land_search_residents)) },
                        leadingIcon = {
                            Icon(
                                imageVector = LinkpointIcons.Action.Search,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("sell_land_resident_search"),
                    )

                    if (suggestions.isNotEmpty()) {
                        ThemedSurface(
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = cs.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            val contentCs = MaterialTheme.colorScheme
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                            ) {
                                suggestions.forEachIndexed { index, suggestion ->
                                    val isSelected = resolvedBuyerId == suggestion.agentId
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .background(
                                                if (isSelected) {
                                                    contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f)
                                                } else {
                                                    contentCs.surfaceContainerLow
                                                },
                                            )
                                            .audioSelectable(
                                                selected = isSelected,
                                                role = Role.RadioButton,
                                                onClick = {
                                                    selectedResident = suggestion
                                                    uuidText = ""
                                                },
                                            )
                                            .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding)
                                            .testTag("sell_land_resident_suggestion_${suggestion.agentId}"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            text = "${suggestion.name} · ${suggestion.source}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (isSelected) contentCs.onSurface else contentCs.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (isSelected) {
                                            Icon(
                                                imageVector = LinkpointIcons.Status.Confirm,
                                                contentDescription = null,
                                                tint = contentCs.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                    if (index < suggestions.lastIndex) {
                                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                                    }
                                }
                            }
                        }
                    } else if (residentQuery.isNotBlank()) {
                        ThemedInlineStatusBanner(
                            message = stringResource(WorldToolsR.string.settings_sell_land_no_residents_found),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = LiveRegionMode.Polite,
                        )
                    }

                    if (resolvedBuyerId != null) {
                        val buyerDisplayName = resolveResidentDisplayName(
                            primary = selectedResident?.takeIf { it.agentId == resolvedBuyerId }?.name,
                            fallback = knownNames[resolvedBuyerId],
                        )
                        ThemedInlineStatusBanner(
                            message = stringResource(WorldToolsR.string.settings_sell_land_selected_buyer, buyerDisplayName),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.labelMedium,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier.testTag("sell_land_selected_buyer"),
                        )
                    } else if (uuidError == null) {
                        ThemedInlineStatusBanner(
                            message = stringResource(WorldToolsR.string.settings_sell_land_buyer_required),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.bodySmall,
                            liveRegionMode = LiveRegionMode.Polite,
                        )
                    }

                    ThemedButton(
                        onClick = { showUuidFallback = !showUuidFallback },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("sell_land_uuid_toggle"),
                    ) {
                        Text(
                            stringResource(
                                if (showUuidFallback) {
                                    WorldToolsR.string.settings_parcel_admin_hide_advanced_uuid
                                } else {
                                    WorldToolsR.string.settings_parcel_admin_advanced_enter_uuid
                                },
                            ),
                        )
                    }

                    if (showUuidFallback) {
                        ThemedTextField(
                            value = uuidText,
                            onValueChange = { uuidText = it },
                            label = { Text(stringResource(WorldToolsR.string.settings_parcel_admin_resident_uuid_advanced)) },
                            singleLine = true,
                            isError = uuidError != null,
                            errorMessage = uuidError,
                            modifier = Modifier
                                .fillMaxWidth()
                                .worldTextInputFocus(host.worldInput)
                                .testTag("sell_land_uuid_input"),
                        )
                    }
                }
            }

            // Cancel Sale action when the parcel is already listed for sale
            if (isCurrentlyForSale) {
                ThemedButton(
                    onClick = { onSubmitSale(false, 0, null) },
                    enabled = isConnected && canSetSale,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sell_land_cancel_sale_btn"),
                ) {
                    Text(stringResource(WorldToolsR.string.settings_sell_land_cancel_sale))
                }
            }

            // Itemized Sale Price, Current Balance, and Projected Balance on Sale ledger card
            CommerceLedgerBreakdownCard(
                amountLabel = stringResource(WorldToolsR.string.commerce_buy_land_sale_price),
                amountValue = formattedSaleAmount,
                amountTestTag = "sell_land_ledger_amount",
                currentBalanceLabel = stringResource(WorldToolsR.string.commerce_linden_payment_modal_current_balance),
                currentBalanceValue = formattedBalance,
                currentBalanceTestTag = "sell_land_current_balance",
                projectedBalanceLabel = stringResource(WorldToolsR.string.commerce_ledger_projected_balance_on_sale),
                projectedBalanceValue = formattedProjectedBalanceOnSale,
                projectedBalanceTestTag = "sell_land_projected_balance",
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // 5. Bottom Action Row: Cancel + Set for Sale / Update Sale
            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = 12.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sell_land_cancel_btn"),
                ) {
                    Text(stringResource(UiComponentsR.string.settings_cache_settings_cancel))
                }
                ThemedButton(
                    onClick = {
                        if (validation is ParcelSaleValidationResult.Valid) {
                            onSubmitSale(true, validation.salePrice, validation.authBuyerId)
                        }
                    },
                    enabled = isConnected && canSetSale && validation is ParcelSaleValidationResult.Valid,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("sell_land_confirm_btn"),
                ) {
                    Text(
                        text = stringResource(
                            if (isCurrentlyForSale) {
                                WorldToolsR.string.settings_sell_land_update_sale
                            } else {
                                WorldToolsR.string.settings_sell_land_set_for_sale
                            },
                        ),
                    )
                }
            }
        }
    }
}
