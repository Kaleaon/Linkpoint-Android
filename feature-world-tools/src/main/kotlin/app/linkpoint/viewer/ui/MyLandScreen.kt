package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupParcelInfo
import app.linkpoint.core.model.LandHoldingsState
import app.linkpoint.core.model.LandRequestError
import app.linkpoint.core.model.LandTierSummary
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.calendar.EventCalendarIntents
import app.linkpoint.viewer.data.TenantLeaseRecord
import app.linkpoint.viewer.data.TenantLeaseStatus
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.land.LandWatchdogController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Dedicated My Land overview screen (`MoreScreen.MY_LAND`) providing Second Life Viewer /
 * Firestorm `LLFloaterLandHoldings` parity:
 * 1. Land Tier Allowance summary card (Allowed, Current, Available m² + usage progress bar)
 * 2. Owned Parcels list with inline filter, Teleport (respecting RLVa), and Show on Map actions
 * 3. Group Contributions list with deep links into each group's `GroupLandAndMoneyTab`
 */
@Composable
fun MyLandScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val holdingsState by host.session.landHoldings.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val tenantLeases by host.landWatchdog.tenantLeases.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val uiScope = rememberCoroutineScope()
    val hostSnack = LocalSnackbarHostState.current
    val ctx = LocalContext.current
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val teleportFailedMsg = stringResource(FeatureWorldToolsR.string.my_land_teleport_failed)
    var actionError by remember { mutableStateOf<String?>(null) }
    var managingTenantTarget by remember { mutableStateOf<Pair<GroupParcelInfo, TenantLeaseRecord?>?>(null) }

    LaunchedEffect(host.landWatchdog) {
        host.landWatchdog.ensureHydrated()
    }

    val showSnackbar: (String) -> Unit = { message ->
        val _ = uiScope.launch {
            val _ = hostSnack?.showSnackbar(message)
        }
    }

    fun triggerRefresh() {
        actionError = null
        val dispatched = runConnectedSessionAction(
            session = host.session,
            disconnectedMessage = disconnectedMsg,
            onDisconnected = { msg ->
                host.session.recordMyLandError(msg)
                showSnackbar(msg)
            },
        ) {
            val _ = runCatching { host.session.requestMyLand() }.onFailure { err ->
                if (err is CancellationException) throw err
                val msg = err.toUserFacingError(ctx, fallbackMessage = disconnectedMsg)
                host.session.recordMyLandError(msg)
                showSnackbar(msg)
            }
        }
        if (!dispatched) {
            host.session.recordMyLandError(disconnectedMsg)
        }
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            triggerRefresh()
        }
    }

    MyLandScreenContent(
        state = holdingsState,
        actionError = actionError,
        onRefresh = ::triggerRefresh,
        onTeleportToParcel = { parcel ->
            actionError = null
            val _ = uiScope.launch {
                val ok = try {
                    host.session.teleportToParcel(parcel)
                } catch (err: CancellationException) {
                    throw err
                } catch (_: Exception) {
                    false
                }
                if (!ok) {
                    actionError = teleportFailedMsg
                }
            }
        },
        onShowParcelOnMap = { parcel ->
            actionError = null
            val region = parcel.simName.trim()
            if (region.isBlank()) {
                val label = parcel.name.ifBlank { "—" }
                actionError = ctx.getString(FeatureWorldToolsR.string.my_land_map_unavailable, label)
            } else {
                host.openLocationOnMap(
                    SlurlDestination(
                        region = region,
                        x = parcel.localX.toInt(),
                        y = parcel.localY.toInt(),
                        z = parcel.localZ.toInt(),
                    ),
                )
            }
        },
        onOpenGroupContribution = { group ->
            host.openGroupLandAndMoney(group.id)
        },
        tenantLeases = tenantLeases,
        onManageTenant = { parcel, existingLease ->
            managingTenantTarget = parcel to existingLease
        },
        modifier = modifier,
    )

    managingTenantTarget?.let { (parcel, existingLease) ->
        val region = parcel.simName.trim()
        val defaultSlurl = existingLease?.slurl?.takeIf { it.isNotBlank() }
            ?: if (region.isNotBlank()) {
                EventCalendarIntents.formatAppSlurl(
                    regionName = region,
                    localX = parcel.localX.toInt(),
                    localY = parcel.localY.toInt(),
                    localZ = parcel.localZ.toInt(),
                    gridHost = activeGridCacheKey,
                )
            } else {
                ""
            }
        TenantLeaseEditorDialog(
            initial = existingLease,
            defaultParcelId = parcel.parcelId.takeUnless { it == java.util.UUID(0L, 0L) },
            defaultParcelName = parcel.name,
            defaultRegionName = region,
            defaultLocalX = parcel.localX.toInt(),
            defaultLocalY = parcel.localY.toInt(),
            defaultLocalZ = parcel.localZ.toInt(),
            defaultSlurl = defaultSlurl,
            onSave = { updated ->
                val _ = host.landWatchdog.saveTenantLease(updated)
                managingTenantTarget = null
            },
            onDismiss = { managingTenantTarget = null },
        )
    }
}

@Composable
fun MyLandScreenContent(
    state: LandHoldingsState,
    onRefresh: () -> Unit,
    onTeleportToParcel: (GroupParcelInfo) -> Unit,
    onShowParcelOnMap: (GroupParcelInfo) -> Unit,
    onOpenGroupContribution: (GroupInfo) -> Unit,
    modifier: Modifier = Modifier,
    actionError: String? = null,
    tenantLeases: List<TenantLeaseRecord> = emptyList(),
    nowMs: Long = System.currentTimeMillis(),
    onManageTenant: (GroupParcelInfo, TenantLeaseRecord?) -> Unit = { _, _ -> },
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    var searchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    val filteredParcels = remember(state.parcels, searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            state.parcels
        } else {
            state.parcels.filter { parcel ->
                parcel.name.contains(q, ignoreCase = true) ||
                    parcel.simName.contains(q, ignoreCase = true) ||
                    parcel.landTypeLabel.contains(q, ignoreCase = true)
            }
        }
    }

    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize(),
        maxWidth = 760.dp,
        contentModifier = Modifier.testTag("my_land_screen_content"),
    ) {
        val look = LocalLinkpointLook.current
        val controlExtraSpacing = (density.listSpacing - look.sectionCardStackSpacing).coerceAtLeast(0.dp)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("my_land_list"),
            contentPadding = PaddingValues(density.screenPadding).withShellOverlayBottom(),
            verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
        ) {
            item(key = "my_land_tier_section") {
                LandTierAllowanceCard(
                    tier = state.tier,
                    loading = state.loading,
                    onRefresh = onRefresh,
                )
            }

            if (actionError != null) {
                item(key = "my_land_action_error") {
                    Text(
                        text = actionError,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.error,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = controlExtraSpacing, bottom = controlExtraSpacing)
                            .semantics { liveRegion = LiveRegionMode.Assertive }
                            .testTag("my_land_action_error"),
                    )
                }
            }

            item(key = "my_land_parcels_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = controlExtraSpacing, bottom = controlExtraSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.my_land_parcels_heading),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        MyLandCountPill(
                            count = filteredParcels.size,
                            testTag = "my_land_parcels_count",
                        )
                    }
                    ThemedIconButton(
                        onClick = {
                            searchVisible = !searchVisible
                            if (!searchVisible) {
                                searchQuery = ""
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("my_land_search_toggle"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = stringResource(FeatureWorldToolsR.string.my_land_filter_parcels_cd),
                        )
                    }
                }
            }

            if (searchVisible) {
                item(key = "my_land_parcels_search") {
                    ThemedSearchTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        accessibilityLabel = stringResource(FeatureWorldToolsR.string.my_land_parcels_search_placeholder),
                        placeholder = {
                            Text(stringResource(FeatureWorldToolsR.string.my_land_parcels_search_placeholder))
                        },
                        trailingIcon = if (searchQuery.isNotEmpty()) {
                            {
                                ThemedIconButton(
                                    onClick = { searchQuery = "" },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("my_land_search_clear"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = stringResource(FeatureWorldToolsR.string.my_land_clear_search_cd),
                                    )
                                }
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing)
                            .testTag("my_land_search_input"),
                    )
                }
            }

            val holdingsError = state.error
            when {
                state.loading && !state.hasReceivedReply && state.parcels.isEmpty() -> {
                    item(key = "my_land_parcels_loading") {
                        LinkpointStateBlock(
                            message = stringResource(FeatureWorldToolsR.string.my_land_parcels_loading),
                            kind = StateBlockKind.LOADING,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("my_land_parcels_loading"),
                        )
                    }
                }

                holdingsError != null && state.parcels.isEmpty() -> {
                    item(key = "my_land_parcels_error") {
                        val errorMessage = when (holdingsError) {
                            LandRequestError.TimedOut -> stringResource(ViewerResourceBridge.stringResByName("my_land_parcels_timeout_error", "Timed out waiting for land holdings data from the simulator."))
                            is LandRequestError.Custom -> holdingsError.message
                        }
                        LinkpointStateBlock(
                            message = errorMessage,
                            kind = StateBlockKind.ERROR,
                            actionLabel = stringResource(FeatureWorldToolsR.string.my_land_action_retry),
                            onAction = onRefresh,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("my_land_parcels_error"),
                        )
                    }
                }

                state.parcels.isEmpty() -> {
                    item(key = "my_land_parcels_empty") {
                        LinkpointStateBlock(
                            message = stringResource(ViewerResourceBridge.stringResByName("my_land_parcels_empty", "You do not own any personal parcels.")),
                            kind = StateBlockKind.EMPTY,
                            actionLabel = stringResource(FeatureWorldToolsR.string.my_land_action_refresh),
                            onAction = onRefresh,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("my_land_parcels_empty"),
                        )
                    }
                }

                filteredParcels.isEmpty() -> {
                    item(key = "my_land_parcels_filter_empty") {
                        LinkpointStateBlock(
                            message = stringResource(FeatureWorldToolsR.string.my_land_parcels_filter_empty, searchQuery.trim()),
                            kind = StateBlockKind.EMPTY,
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("my_land_parcels_filter_empty"),
                        )
                    }
                }

                else -> {
                    itemsIndexed(
                        items = filteredParcels,
                        key = { index, parcel ->
                            "${parcel.ownerId}_${parcel.simName}_${parcel.name}_${parcel.globalX}_${parcel.globalY}_$index"
                        },
                    ) { index, parcel ->
                        val assignedTenant = remember(tenantLeases, parcel) {
                            LandWatchdogController.findTenantLeaseForParcel(
                                leases = tenantLeases,
                                parcelId = parcel.parcelId,
                                parcelName = parcel.name,
                                regionName = parcel.simName,
                            )
                        }
                        OwnedParcelCard(
                            parcel = parcel,
                            index = index,
                            assignedTenant = assignedTenant,
                            nowMs = nowMs,
                            onTeleport = { onTeleportToParcel(parcel) },
                            onShowOnMap = { onShowParcelOnMap(parcel) },
                            onManageTenant = { onManageTenant(parcel, assignedTenant) },
                        )
                    }
                }
            }

            item(key = "my_land_groups_header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.my_land_group_contributions_heading),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                    )
                    MyLandCountPill(
                        count = state.groupContributions.size,
                        testTag = "my_land_groups_count",
                    )
                }
            }

            item(key = "my_land_groups_card") {
                GroupContributionsSection(
                    contributions = state.groupContributions,
                    onOpenGroup = onOpenGroupContribution,
                )
            }
        }
    }
}

@Composable
private fun LandTierAllowanceCard(
    tier: LandTierSummary,
    loading: Boolean,
    onRefresh: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val percentLabel = remember(tier) {
        if (!tier.hasReceivedTier || tier.allowedSqm <= 0) {
            "—"
        } else {
            val pct = tier.usageFraction * 100f
            val formatted = if (pct % 1f == 0f) {
                pct.toInt().toString()
            } else {
                LocaleFormatters.formatDecimal(pct, decimals = 1)
            }
            formatted
        }
    }

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.my_land_tier_heading),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_land_tier_card"),
        headerActions = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                if (tier.hasReceivedTier && tier.allowedSqm > 0) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.my_land_tier_percent_used, percentLabel),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier.testTag("my_land_tier_percent"),
                    )
                }
                ThemedIconButton(
                    onClick = onRefresh,
                    enabled = !loading,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("my_land_refresh_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(FeatureWorldToolsR.string.my_land_refresh_cd),
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
            ) {
                val progress = if (tier.hasReceivedTier) tier.usageFraction else 0f
                val progressTrackShape = look.progressTrackShape
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(progressTrackShape)
                        .background(cs.surfaceContainerHigh)
                        .semantics {
                            progressBarRangeInfo = ProgressBarRangeInfo(
                                current = progress,
                                range = 0f..1f,
                            )
                        }
                        .testTag("my_land_tier_progress"),
                ) {
                    if (progress > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress)
                                .clip(progressTrackShape)
                                .background(cs.primaryContainer),
                        )
                    }
                }
                val usedSubtitle = if (tier.hasReceivedTier) {
                    stringResource(
                        FeatureWorldToolsR.string.my_land_tier_used_of_total,
                        LocaleFormatters.formatInteger(tier.committedSqm),
                        LocaleFormatters.formatInteger(tier.allowedSqm),
                    )
                } else {
                    "—"
                }
                Text(
                    text = usedSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("my_land_tier_used_subtitle"),
                )
            }

            ThemedHorizontalDivider()

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
            ) {
                TierSummaryRow(
                    label = stringResource(FeatureWorldToolsR.string.my_land_tier_allowed_label),
                    value = if (tier.hasReceivedTier) {
                        stringResource(ViewerResourceBridge.stringResByName("my_land_sqm_format", "%1\$s m²"), LocaleFormatters.formatInteger(tier.allowedSqm))
                    } else {
                        "—"
                    },
                    valueColor = cs.onSurface,
                    valueTag = "my_land_tier_allowed_value",
                )
                TierSummaryRow(
                    label = stringResource(FeatureWorldToolsR.string.my_land_tier_current_label),
                    value = if (tier.hasReceivedTier) {
                        stringResource(ViewerResourceBridge.stringResByName("my_land_sqm_format", "%1\$s m²"), LocaleFormatters.formatInteger(tier.committedSqm))
                    } else {
                        "—"
                    },
                    valueColor = cs.onSurface,
                    valueTag = "my_land_tier_current_value",
                )
                TierSummaryRow(
                    label = stringResource(FeatureWorldToolsR.string.my_land_tier_available_label),
                    value = if (tier.hasReceivedTier) {
                        stringResource(ViewerResourceBridge.stringResByName("my_land_sqm_format", "%1\$s m²"), LocaleFormatters.formatInteger(tier.availableSqm))
                    } else {
                        "—"
                    },
                    valueColor = if (tier.hasReceivedTier) cs.secondary else cs.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    valueTag = "my_land_tier_available_value",
                )
            }
        }
    }
}

@Composable
private fun TierSummaryRow(
    label: String,
    value: String,
    valueColor: Color,
    valueTag: String,
    fontWeight: FontWeight = FontWeight.Medium,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.width(LocalLinkpointDensity.current.listSpacing))
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = fontWeight,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag(valueTag),
        )
    }
}

@Composable
private fun OwnedParcelCard(
    parcel: GroupParcelInfo,
    index: Int,
    assignedTenant: TenantLeaseRecord?,
    nowMs: Long,
    onTeleport: () -> Unit,
    onShowOnMap: () -> Unit,
    onManageTenant: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val landType = parcel.landTypeLabel
    val displayArea = parcel.billableArea.takeIf { it > 0 } ?: parcel.actualArea.takeIf { it > 0 }
    val areaText = if (displayArea != null) {
        stringResource(ViewerResourceBridge.stringResByName("my_land_sqm_format", "%1\$s m²"), LocaleFormatters.formatInteger(displayArea))
    } else {
        "—"
    }
    val regionLabel = parcel.simName.ifBlank { "—" }
    val coordsLabel = "(${parcel.localX.toInt()}, ${parcel.localY.toInt()}, ${parcel.localZ.toInt()})"
    val subtitleText = "$regionLabel $coordsLabel · $areaText"
    val badgeColor = when (landType) {
        "Mainland" -> cs.primary
        "Estate", "Homestead", "OpenSpace" -> cs.tertiary
        else -> cs.onSurfaceVariant
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_land_parcel_card_$index"),
        shape = look.cardShape,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding / 2),
                ) {
                    Text(
                        text = parcel.name.ifBlank { "—" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(density.listSpacing))
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.chipShape,
                    containerColor = contentCs.surfaceContainerHigh,
                    modifier = Modifier
                        .semantics(mergeDescendants = true) {}
                        .testTag("my_land_parcel_type_$index"),
                ) {
                    Text(
                        text = landType,
                        style = MaterialTheme.typography.labelSmall,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
                    )
                }
            }

            assignedTenant?.let { tenant ->
                val tenantStatus = tenant.statusAt(nowMs)
                ThemedStatusBadge(
                    label = stringResource(
                        FeatureWorldToolsR.string.my_land_tenant_badge_format,
                        tenant.displayTenantName(),
                        tenantLeaseStatusLabel(tenantStatus),
                    ),
                    icon = if (tenantStatus == TenantLeaseStatus.OVERDUE || tenantStatus == TenantLeaseStatus.GRACE_PERIOD) {
                        LinkpointIcons.Status.Warning
                    } else {
                        LinkpointIcons.Avatar.People
                    },
                    tone = tenantLeaseStatusTone(tenantStatus),
                    surface = contentCs.surfaceContainerLow,
                    modifier = Modifier.testTag("my_land_parcel_tenant_badge_$index"),
                )
            }

            AdaptiveActionButtonGroup(
                modifier = Modifier.fillMaxWidth(),
                horizontalSpacing = density.listSpacing,
            ) { itemModifier ->
                ThemedButton(
                    onClick = onTeleport,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("my_land_parcel_teleport_$index"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.World.TeleportZap,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.my_land_action_teleport))
                }
                ThemedButton(
                    onClick = onShowOnMap,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("my_land_parcel_map_$index"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.WorldMap,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.my_land_action_map))
                }
                ThemedButton(
                    onClick = onManageTenant,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = itemModifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("my_land_parcel_manage_tenant_$index"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Avatar.ManageAccounts,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(FeatureWorldToolsR.string.my_land_action_manage_tenant))
                }
            }
        }
    }
}

@Composable
private fun GroupContributionsSection(
    contributions: List<GroupInfo>,
    onOpenGroup: (GroupInfo) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    if (contributions.isEmpty()) {
        LinkpointStateBlock(
            message = stringResource(FeatureWorldToolsR.string.my_land_group_contributions_empty),
            kind = StateBlockKind.EMPTY,
            scrollable = false,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("my_land_groups_empty"),
        )
        return
    }

    ThemedSurface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("my_land_groups_list"),
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainerLow,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(modifier = Modifier.fillMaxWidth()) {
            contributions.forEachIndexed { index, group ->
                if (index > 0) {
                    ThemedHorizontalDivider()
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 64.dp)
                        .themedAudioClickable(drawBorder = false, role = Role.Button, onClick = { onOpenGroup(group) })
                        .padding(
                            horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                look = LocalLinkpointLook.current,
                                defaultHorizontal = density.cardPadding,
                            ),
                            vertical = density.rowVerticalPadding,
                        )
                        .testTag("my_land_group_row_$index"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding / 3),
                    ) {
                        Text(
                            text = group.name.ifBlank { "—" },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = stringResource(
                                FeatureWorldToolsR.string.my_land_group_donated_format,
                                LocaleFormatters.formatInteger(group.contribution),
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronRight,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MyLandCountPill(
    count: Int,
    testTag: String,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = cs.surfaceContainerHigh,
        modifier = Modifier
            .semantics(mergeDescendants = true) {}
            .testTag(testTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Text(
            text = count.toString(),
            style = MaterialTheme.typography.labelSmall,
            color = contentCs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
        )
    }
}
