package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandStatReportType
import app.linkpoint.core.model.ParcelBuyAvailability
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelPurchaseSubmissionResult
import app.linkpoint.core.model.ParcelPurchaseValidationResult
import app.linkpoint.core.model.ParcelPurchaseValidator
import app.linkpoint.core.model.canReleaseParcel
import app.linkpoint.core.model.canSetParcelSale
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private val covenantDateTimeFmt: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)

/**
 * Land Ownership (Buy / Reclaim / Deed to Group / Buy Pass) & Estate Administration (Covenant, Broadcast,
 * Top Scripts/Colliders, Region Restart) controls displayed inside ParcelAdminScreen.
 */
@Composable
fun EstateToolsSection(
    host: ViewerHost,
    parcel: ParcelInfo,
    onFeedback: (AsyncActionFeedback) -> Unit,
) {
    val context = LocalContext.current
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val parcelFallback = stringResource(ViewerResourceBridge.stringResByName("settings_estate_tools_parcel_fallback", "Parcel"))
    val onStatus: (String) -> Unit = { onFeedback(AsyncActionFeedback.Error(it)) }
    val covenant by host.session.estateCovenant.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val canManageEstate = remember(region, host.session.selfId) {
        host.session.canManageEstate(region)
    }
    val groups by host.session.groups.collectAsStateWithLifecycle()
    val activeGroupId by host.session.activeGroupId.collectAsStateWithLifecycle()
    val balance by host.session.balance.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val landPurchaseRlvaBlockReason = remember(rlvaEnabled, rlvaRestrictions) {
        host.session.rlvaLandPurchaseBlockReason(rlvaEnabled = rlvaEnabled)
    }
    var broadcastMsg by remember { mutableStateOf("") }
    var selectedDeedGroup by remember(groups, activeGroupId) {
        mutableStateOf(
            activeGroupId ?: parcel.groupId?.takeIf { it != UUID(0L, 0L) } ?: groups.firstOrNull()?.id,
        )
    }
    var groupMenuOpen by remember { mutableStateOf(false) }
    var showBuyLandModal by remember { mutableStateOf(false) }
    var showSellLandModal by remember { mutableStateOf(false) }
    var showAbandonDialog by remember { mutableStateOf(false) }
    var topObjectsInitialType by remember { mutableStateOf<LandStatReportType?>(null) }
    var covenantRetryNonce by remember { mutableIntStateOf(0) }
    var confirmAction by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val covenantState = rememberEstateCovenantState(
        session = host.session,
        covenant = covenant,
        retryNonce = covenantRetryNonce,
        enabled = isConnected,
    )

    fun awaitSaleConfirmation(
        revBefore: Long,
        confirmedMessage: String,
    ) {
        onFeedback(AsyncActionFeedback.Running(context.getString(ViewerResourceBridge.stringResByName("settings_sell_land_saving", "Updating parcel sale settings…"))))
        scope.launch {
            try {
                val confirmed = withTimeoutOrNull(5_000L) {
                    host.session.parcelPropertiesRevision.first { it > revBefore }
                }
                onFeedback(
                    if (confirmed != null) {
                        AsyncActionFeedback.Success(confirmedMessage)
                    } else {
                        AsyncActionFeedback.Error(context.getString(ViewerResourceBridge.stringResByName("settings_parcel_admin_save_timeout", "Update sent, but no simulator confirmation arrived yet.")))
                    },
                )
            } catch (e: CancellationException) {
                throw e
            }
        }
    }
    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.requestEstateCovenant()
                host.session.requestEstateInfo()
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "estate_reconnecting_banner")
        }
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_estate_section_parcel_ownership))
        val buyAvailability = ParcelPurchaseValidator.checkAvailability(parcel, host.session.selfId)
        val formattedArea = BuyLandModalDefaults.formatWholeNumber(parcel.areaSqm)
        val formattedPrice = BuyLandModalDefaults.formatWholeNumber(parcel.salePrice)
        val statusLabel = when (buyAvailability) {
            ParcelBuyAvailability.Available ->
                stringResource(FeatureWorldToolsR.string.settings_estate_tools_for_sale_status, formattedPrice, formattedArea)

            ParcelBuyAvailability.NotForSale ->
                stringResource(FeatureWorldToolsR.string.settings_estate_tools_not_for_sale_status, formattedArea)

            is ParcelBuyAvailability.RestrictedToAnotherBuyer -> {
                val buyerLabel = host.session.knownName(buyAvailability.authorizedBuyerId)
                    ?: buyAvailability.authorizedBuyerId.toString()
                stringResource(
                    FeatureWorldToolsR.string.settings_estate_tools_restricted_buyer_status,
                    formattedPrice,
                    formattedArea,
                    buyerLabel,
                )
            }
        }
        Text(
            text = statusLabel,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("parcel_buy_status_text"),
        )
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = { showBuyLandModal = true },
                enabled = isConnected && buyAvailability is ParcelBuyAvailability.Available,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("parcel_buy_btn"),
                playInteractionSound = false,
            ) {
                Icon(LinkpointIcons.Inventory.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_buy_land))
            }
            ThemedButton(
                onClick = { confirmAction = "RECLAIM" },
                enabled = isConnected,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("parcel_reclaim_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_reclaim))
            }
        }
        val isForSale = (parcel.parcelFlags and ParcelFlags.FOR_SALE) != 0L
        val canSetSale = canSetParcelSale(parcel, host.session.selfId, groups)
        val canRelease = canReleaseParcel(parcel, host.session.selfId, groups)
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = { showSellLandModal = true },
                enabled = isConnected && canSetSale,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("parcel_sell_btn"),
                playInteractionSound = false,
            ) {
                Icon(LinkpointIcons.World.ForSale, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(
                    stringResource(
                        if (isForSale) ViewerResourceBridge.stringResByName("settings_estate_tools_edit_sale", "Edit Sale") else ViewerResourceBridge.stringResByName("settings_estate_tools_sell_land", "Sell Land"),
                    ),
                )
            }
            ThemedButton(
                onClick = { showAbandonDialog = true },
                enabled = isConnected && canRelease,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("parcel_abandon_btn"),
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error,
                ),
                playInteractionSound = false,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("settings_estate_tools_abandon_land", "Abandon Land")))
            }
        }

        val passEnabled = (parcel.parcelFlags and ParcelFlags.USE_PASS_LIST) != 0L && parcel.passPrice > 0
        if (passEnabled) {
            val passPriceText = BuyLandModalDefaults.formatWholeNumber(parcel.passPrice)
            val passDurationText = BuyLandModalDefaults.formatPassDuration(parcel.passHours)
            ThemedButton(
                onClick = {
                    val _ = runConnectedSessionAction(host.session) {
                        host.session.refreshBalance()
                    }
                    confirmAction = "BUY_PASS"
                },
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_buy_pass_btn"),
            ) {
                Icon(LinkpointIcons.World.EstateTicket, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_buy_pass, passPriceText, passDurationText))
            }
        }

        if (groups.isNotEmpty()) {
            Box {
                val chosenName = groups.firstOrNull { it.id == selectedDeedGroup }?.name ?: stringResource(FeatureWorldToolsR.string.settings_estate_tools_choose_group)
                ThemedButton(
                    onClick = { groupMenuOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_deed_group, chosenName)) }
                ThemedDropdownMenu(expanded = groupMenuOpen, onDismissRequest = { groupMenuOpen = false }) {
                    for (g in groups) {
                        ThemedDropdownMenuItem(
                            text = { Text(g.name) },
                            onClick = {
                                selectedDeedGroup = g.id
                                groupMenuOpen = false
                            },
                        )
                    }
                }
            }
            ThemedButton(
                onClick = { confirmAction = "DEED" },
                enabled = isConnected && selectedDeedGroup != null,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("parcel_deed_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Icon(LinkpointIcons.System.Moderation, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_deed_parcel_to_group))
            }
        }

        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_estate_section_region_covenant))
        val cov = covenant
        if (cov != null) {
            Text(
                stringResource(
                    FeatureWorldToolsR.string.settings_estate_tools_estate,
                    cov.estateName.ifBlank { stringResource(FeatureWorldToolsR.string.settings_estate_unnamed) },
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            val ownerLabel = host.session.knownName(cov.estateOwnerId) ?: cov.estateOwnerId.toString()
            Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_estate_owner, ownerLabel), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (cov.timestamp > 0L) {
                val dateStr =
                    Instant.ofEpochSecond(cov.timestamp)
                        .atZone(ZoneId.systemDefault())
                        .format(covenantDateTimeFmt.withLocale(Locale.getDefault()))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_covenant_updated, dateStr), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        EstateCovenantViewer(
            state = covenantState,
            onRetry = {
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.requestEstateCovenant()
                    }
                ) {
                    covenantRetryNonce++
                }
            },
            retryEnabled = isConnected,
            loadingTestTag = "estate_covenant_loading",
            noneTestTag = "estate_covenant_none",
            errorTestTag = "estate_covenant_error",
            textBoxTestTag = "estate_covenant_text_box",
            retryButtonModifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("estate_covenant_retry_btn"),
        )
        ThemedButton(
            onClick = {
                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                        host.session.requestEstateCovenant()
                    }
                ) {
                    covenantRetryNonce++
                    onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_covenant_requested)))
                }
            },
            enabled = isConnected,
            modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("estate_refresh_covenant_btn"),
            variant = ThemedButtonVariant.OUTLINED,
        ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_refresh_estate_covenant)) }

        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_estate_section_admin))
        EstateAdminTabs(
            host = host,
            isConnected = isConnected,
            canManageEstate = canManageEstate,
            disconnectedMsg = disconnectedMsg,
            onStatus = { message ->
                onFeedback(
                    if (message == disconnectedMsg) {
                        AsyncActionFeedback.Error(message)
                    } else {
                        AsyncActionFeedback.Success(message)
                    },
                )
            },
        )

        ThemedHorizontalDivider()
        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.world_estate_section_manager_actions))
        ThemedTextField(
            value = broadcastMsg,
            onValueChange = { broadcastMsg = it.take(254) },
            label = { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_broadcast_region_notice_message)) },
            singleLine = true,
            enabled = canManageEstate,
            modifier = Modifier
                .fillMaxWidth()
                .worldTextInputFocus(host.worldInput)
                .testTag("estate_broadcast_input"),
        )
        if (canManageEstate) {
            ThemedButton(
                onClick = {
                    val sender = host.session.selfId?.let { host.session.knownName(it) } ?: context.getString(FeatureWorldToolsR.string.settings_estate_tools_manager_fallback)
                    val trimmedMsg = broadcastMsg.trim()
                    if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                            host.session.sendEstateOwnerMessage("simulatormessage", listOf(sender, trimmedMsg))
                        }
                    ) {
                        onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_broadcast_sent)))
                        broadcastMsg = ""
                    }
                },
                enabled = isConnected && broadcastMsg.isNotBlank(),
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("estate_broadcast_btn"),
            ) {
                Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_broadcast))
            }
        } else {
            ThemedButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).testTag("estate_broadcast_btn"),
            ) {
                Icon(LinkpointIcons.Comms.GroupNotice, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_broadcast))
            }
        }
        AdaptiveActionButtonGroup(
            modifier = Modifier.fillMaxWidth(),
            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        ) { itemModifier ->
            ThemedButton(
                onClick = { topObjectsInitialType = LandStatReportType.TOP_SCRIPTS },
                enabled = isConnected,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("estate_top_scripts_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_top_scripts)) }
            ThemedButton(
                onClick = { topObjectsInitialType = LandStatReportType.TOP_COLLIDERS },
                enabled = isConnected,
                modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("estate_top_colliders_btn"),
                variant = ThemedButtonVariant.OUTLINED,
            ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_top_colliders)) }
        }
        var dangerActionsExpanded by rememberSaveable {
            mutableStateOf(isParcelEstateSectionDefaultExpanded(ParcelEstateSectionIds.ESTATE_DANGER_ACTIONS))
        }
        ThemedAccordionSection(
            title = stringResource(FeatureWorldToolsR.string.settings_estate_tools_restart_title),
            expanded = dangerActionsExpanded,
            onToggle = { dangerActionsExpanded = !dangerActionsExpanded },
            count = 2,
            isDanger = isParcelEstateDangerSection(ParcelEstateSectionIds.ESTATE_DANGER_ACTIONS),
            modifier = Modifier.testTag("estate_tools_danger_actions_accordion"),
            containerModifier = Modifier.fillMaxWidth(),
        ) {
            ThemedAccordionBodyContainer(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                boxedContentPadding = PaddingValues(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                modifier = Modifier.fillMaxWidth(),
            ) { contentPadding ->
                AdaptiveActionButtonGroup(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(contentPadding),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                ) { itemModifier ->
                    ThemedButton(
                        onClick = { confirmAction = "RESTART" },
                        enabled = isConnected && canManageEstate,
                        modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("estate_restart_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Icon(LinkpointIcons.Action.Restart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_restart_2m))
                    }
                    ThemedButton(
                        onClick = {
                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.sendEstateOwnerMessage("restart", listOf("-1"))
                                }
                            ) {
                                onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_restart_cancel_requested)))
                            }
                        },
                        enabled = isConnected && canManageEstate,
                        modifier = itemModifier.defaultMinSize(minHeight = 48.dp).testTag("estate_cancel_restart_btn"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_cancel_restart)) }
                }
            }
        }
    }

    if (showBuyLandModal) {
        val rejectedMarker = context.getString(FeatureWorldToolsR.string.commerce_buy_land_rejected, "").trim()
        BuyLandModal(
            host = host,
            parcel = parcel,
            onDismiss = { showBuyLandModal = false },
            onStatus = { message ->
                val isError = message == disconnectedMsg ||
                    (rejectedMarker.isNotEmpty() && message.contains(rejectedMarker, ignoreCase = true))
                onFeedback(
                    if (isError) {
                        AsyncActionFeedback.Error(message)
                    } else {
                        AsyncActionFeedback.Success(message)
                    },
                )
            },
        )
    }

    val activeTopObjectsType = topObjectsInitialType
    if (activeTopObjectsType != null) {
        val returnFailedMsg = context.getString(FeatureWorldToolsR.string.settings_estate_top_objects_return_failed)
        EstateTopObjectsSheet(
            host = host,
            initialReportType = activeTopObjectsType,
            parcelLocalId = parcel.localId,
            onDismiss = { topObjectsInitialType = null },
            onStatus = { message ->
                val isError = message == disconnectedMsg || message == returnFailedMsg
                onFeedback(
                    if (isError) {
                        AsyncActionFeedback.Error(message)
                    } else {
                        AsyncActionFeedback.Success(message)
                    },
                )
            },
        )
    }

    if (showSellLandModal) {
        SellLandModal(
            host = host,
            parcel = parcel,
            onDismiss = { showSellLandModal = false },
            onSubmitSale = { forSale, salePrice, authBuyerId ->
                if (!isConnected) {
                    onFeedback(AsyncActionFeedback.Error(disconnectedMsg))
                    return@SellLandModal
                }
                val revBefore = host.session.parcelPropertiesRevision.value
                val sent = host.session.setParcelForSale(
                    forSale = forSale,
                    salePrice = salePrice,
                    authBuyerId = authBuyerId,
                )
                if (!sent) {
                    onFeedback(AsyncActionFeedback.Error(context.getString(ViewerResourceBridge.stringResByName("settings_parcel_admin_not_authorized", "You do not have permission to edit this parcel."))))
                    return@SellLandModal
                }
                showSellLandModal = false
                val confirmedMessage = if (forSale) {
                    context.getString(
                        ViewerResourceBridge.stringResByName("settings_sell_land_confirmed", "Parcel listed for sale (L\$ %1\$s)."),
                        BuyLandModalDefaults.formatWholeNumber(salePrice),
                    )
                } else {
                    context.getString(ViewerResourceBridge.stringResByName("settings_sell_land_canceled_confirmed", "Parcel sale canceled."))
                }
                awaitSaleConfirmation(revBefore, confirmedMessage)
            },
        )
    }

    if (showAbandonDialog) {
        val parcelLabel = parcel.name.ifBlank { parcelFallback }
        val areaLabel = BuyLandModalDefaults.formatWholeNumber(parcel.areaSqm)
        ConfirmDestructiveDialog(
            title = stringResource(ViewerResourceBridge.stringResByName("settings_abandon_land_title", "Abandon Land?")),
            message = stringResource(ViewerResourceBridge.stringResByName("settings_abandon_land_message", "Permanently abandon \\\"%1\$s\\\" (%2\$s m²)? Ownership will immediately return to Governor Linden or the estate owner. This cannot be undone."), parcelLabel, areaLabel),
            confirmLabel = stringResource(ViewerResourceBridge.stringResByName("settings_abandon_land_confirm", "Abandon Land")),
            confirmTestTag = "parcel_abandon_confirm_btn",
            dismissTestTag = "parcel_abandon_dismiss_btn",
            onDismiss = { showAbandonDialog = false },
            onConfirm = {
                showAbandonDialog = false
                if (!isConnected) {
                    onFeedback(AsyncActionFeedback.Error(disconnectedMsg))
                } else if (host.session.abandonCurrentParcel()) {
                    onFeedback(AsyncActionFeedback.Success(context.getString(ViewerResourceBridge.stringResByName("settings_abandon_land_sent", "Sent request to abandon \\\"%1\$s\\\"."), parcelLabel)))
                } else {
                    onFeedback(AsyncActionFeedback.Error(context.getString(ViewerResourceBridge.stringResByName("settings_parcel_admin_not_authorized", "You do not have permission to edit this parcel."))))
                }
            },
        )
    }

    confirmAction?.let { act ->
        EstateToolsConfirmActionDialog(
            act = act,
            host = host,
            parcel = parcel,
            parcelFallback = parcelFallback,
            balance = balance,
            isConnected = isConnected,
            disconnectedMsg = disconnectedMsg,
            selectedDeedGroup = selectedDeedGroup,
            landPurchaseRlvaBlockReason = landPurchaseRlvaBlockReason,
            onStatus = onStatus,
            onFeedback = onFeedback,
            onDismiss = { confirmAction = null },
        )
    }
}

@Composable
private fun EstateToolsConfirmActionDialog(
    act: String,
    host: ViewerHost,
    parcel: app.linkpoint.core.model.ParcelInfo,
    parcelFallback: String,
    balance: Int?,
    isConnected: Boolean,
    disconnectedMsg: String,
    selectedDeedGroup: java.util.UUID?,
    landPurchaseRlvaBlockReason: app.linkpoint.core.model.SessionNoticeReason?,
    onStatus: (String) -> Unit,
    onFeedback: (AsyncActionFeedback) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val passValidation = if (act == "BUY_PASS") {
        ParcelPurchaseValidator.validatePassPurchase(parcel, balance)
    } else {
        null
    }
    val passPriceText = BuyLandModalDefaults.formatWholeNumber(parcel.passPrice)
    val passDurationText = BuyLandModalDefaults.formatPassDuration(parcel.passHours)
    val formattedBalance = balance?.let { LocaleFormatters.formatLinden(it) } ?: LocaleFormatters.lindenFallback()
    val (title, body) = when (act) {
        "BUY_PASS" -> stringResource(FeatureWorldToolsR.string.settings_estate_tools_buy_pass_title) to
            stringResource(
                FeatureWorldToolsR.string.settings_estate_tools_buy_pass_body,
                parcel.name.ifBlank { parcelFallback },
                passPriceText,
                passDurationText,
                formattedBalance,
            )

        "RECLAIM" -> stringResource(FeatureWorldToolsR.string.settings_estate_tools_reclaim_title) to
            stringResource(FeatureWorldToolsR.string.settings_estate_tools_reclaim_body, parcel.name.ifBlank { parcelFallback })

        "DEED" -> stringResource(FeatureWorldToolsR.string.settings_estate_tools_deed_title) to
            stringResource(FeatureWorldToolsR.string.settings_estate_tools_deed_body, parcel.name.ifBlank { parcelFallback })

        else -> stringResource(FeatureWorldToolsR.string.settings_estate_tools_restart_title) to
            stringResource(FeatureWorldToolsR.string.settings_estate_tools_restart_body)
    }
    val confirmEnabled = isConnected && (act != "BUY_PASS" || passValidation is ParcelPurchaseValidationResult.Valid)
    val buyPassRlvaBlocked = act == "BUY_PASS" && landPurchaseRlvaBlockReason != null
    ThemedDialog(
        title = title,
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                enabled = confirmEnabled && !buyPassRlvaBlocked,
                modifier = Modifier.testTag("estate_confirm_action_btn"),
                onClick = {
                    when (act) {
                        "BUY_PASS" -> {
                            when (val res = host.session.buyParcelPass()) {
                                is ParcelPurchaseSubmissionResult.Sent -> onFeedback(
                                    AsyncActionFeedback.Success(
                                        context.getString(
                                            FeatureWorldToolsR.string.settings_estate_tools_buy_pass_sent,
                                            BuyLandModalDefaults.formatWholeNumber(res.notice.amount),
                                        ),
                                    ),
                                )

                                is ParcelPurchaseSubmissionResult.Rejected -> onFeedback(
                                    AsyncActionFeedback.Error(
                                        context.getString(
                                            FeatureWorldToolsR.string.commerce_buy_land_rejected,
                                            BuyLandModalDefaults.validationSummary(context, res.reason),
                                        ),
                                    ),
                                )

                                is ParcelPurchaseSubmissionResult.BlockedByRlva -> onFeedback(
                                    AsyncActionFeedback.Error(res.reason.formatLocalized(context)),
                                )

                                ParcelPurchaseSubmissionResult.Disconnected -> onFeedback(
                                    AsyncActionFeedback.Error(
                                        context.getString(
                                            FeatureWorldToolsR.string.commerce_buy_land_rejected,
                                            context.getString(FeatureWorldToolsR.string.settings_estate_tools_not_connected),
                                        ),
                                    ),
                                )
                            }
                        }

                        "RECLAIM" -> {
                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.reclaimCurrentParcel()
                                }
                            ) {
                                onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_reclaim_sent)))
                            }
                        }

                        "DEED" -> {
                            selectedDeedGroup?.let { gid ->
                                if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                        host.session.deedCurrentParcelToGroup(gid)
                                    }
                                ) {
                                    onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_deed_sent)))
                                }
                            }
                        }

                        "RESTART" -> {
                            if (runConnectedSessionAction(host.session, disconnectedMsg, onStatus) {
                                    host.session.sendEstateOwnerMessage("restart", listOf("120"))
                                }
                            ) {
                                onFeedback(AsyncActionFeedback.Success(context.getString(FeatureWorldToolsR.string.settings_estate_tools_restart_scheduled)))
                            }
                        }
                    }
                    onDismiss()
                },
            ) { Text(stringResource(FeatureWorldToolsR.string.settings_estate_tools_confirm)) }
        },
        dismissButton = {
            ThemedButton(onClick = onDismiss, variant = ThemedButtonVariant.TEXT) { Text(stringResource(ViewerResourceBridge.stringResByName("settings_cache_settings_cancel", "Cancel"))) }
        },
    ) {
        Text(body)
        if (buyPassRlvaBlocked) {
            ThemedInlineStatusBanner(
                message = landPurchaseRlvaBlockReason.formatLocalized(context),
                tone = StatusBadgeTone.WARNING,
                modifier = Modifier.testTag("estate_buy_pass_rlva_warning_banner"),
            )
        }
        if (act == "BUY_PASS" && passValidation != null && passValidation !is ParcelPurchaseValidationResult.Valid) {
            ThemedInlineStatusBanner(
                message = BuyLandModalDefaults.validationSummary(context, passValidation),
                tone = StatusBadgeTone.ERROR,
                modifier = Modifier.testTag("estate_buy_pass_validation_error_banner"),
            )
        }
    }
}
