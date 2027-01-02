package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.model.TeleportPhase
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.RegionRatingKind
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.viewer.CrowdReadinessLevel
import app.linkpoint.viewer.PreTeleportCrowdAdvisor
import app.linkpoint.viewer.PreTeleportOrigin
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.input.WorldInputController
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveCardActionBar
import app.linkpoint.viewer.ui.components.AdaptiveCardActionStrategy
import app.linkpoint.viewer.ui.components.AdaptiveCardButtonAction
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.RegionHealthBadge
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class TeleportLandmarkMetadata(
    val health: MapTiles.RegionHealth,
    val rating: RegionRatingKind?,
    val avatarCount: Int?,
    val crowdLevel: CrowdReadinessLevel? = null,
)

/**
 * Pure metadata resolver for landmark and history cards.
 * Strictly respects [MapTiles.REGION_HEALTH_FRESHNESS_MS] and never fabricates maturity,
 * avatar count, or capacity when [block] is absent, stale, or water/nonexistent.
 */
internal fun resolveTeleportLandmarkMetadata(
    block: MapBlockInfo?,
    fetchedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    deviceTier: DeviceTier = DeviceTier.STANDARD,
): TeleportLandmarkMetadata {
    val health = MapTiles.regionHealth(block, fetchedAtMs, nowMs)
    if (block == null || !MapTiles.showsDestinationBadge(health)) {
        return TeleportLandmarkMetadata(
            health = MapTiles.RegionHealth.UNKNOWN,
            rating = null,
            avatarCount = null,
            crowdLevel = null,
        )
    }
    val rating = MapTiles.ratingKind(block.access).takeIf {
        it == RegionRatingKind.GENERAL ||
            it == RegionRatingKind.MODERATE ||
            it == RegionRatingKind.ADULT
    }
    val avatarCount = if (health == MapTiles.RegionHealth.ONLINE && block.agents >= 0) {
        block.agents
    } else {
        null
    }
    val crowdLevel = avatarCount?.let { PreTeleportCrowdAdvisor.classify(it, deviceTier) }
    return TeleportLandmarkMetadata(
        health = health,
        rating = rating,
        avatarCount = avatarCount,
        crowdLevel = crowdLevel,
    )
}

internal fun resolveTeleportLandmarkBlock(
    item: InventoryItem,
    inv: InventoryState,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): MapBlockInfo? = resolveTeleportLandmarkBlockForTarget(
    item = item,
    target = inv.resolveItem(item),
    resolvedLandmarks = resolvedLandmarks,
    mapBlocks = mapBlocks,
)

internal fun resolveTeleportLandmarkBlock(
    item: InventoryItem,
    placesSnapshot: PlacesInventorySnapshot,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): MapBlockInfo? = resolveTeleportLandmarkBlockForTarget(
    item = item,
    target = placesSnapshot.resolvedTarget(item),
    resolvedLandmarks = resolvedLandmarks,
    mapBlocks = mapBlocks,
)

private fun resolveTeleportLandmarkBlockForTarget(
    item: InventoryItem,
    target: InventoryItem,
    resolvedLandmarks: Map<UUID, ResolvedLandmark>,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): MapBlockInfo? {
    val resolved = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id] ?: return null
    val gx = resolved.gridX
    val gy = resolved.gridY
    if (gx != null && gy != null) {
        mapBlocks[gx to gy]?.let { return it }
    }
    val regionName = resolved.regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return mapBlocks.values.firstOrNull { it.name.equals(regionName, ignoreCase = true) }
}

internal fun resolveTeleportHistoryBlock(
    entry: TeleportHistoryEntry,
    mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
): MapBlockInfo? {
    if (entry.regionHandle != 0L) {
        mapBlocks[entry.gridX to entry.gridY]?.let { return it }
    }
    val regionName = entry.regionName.trim().takeIf { it.isNotEmpty() } ?: return null
    return mapBlocks.values.firstOrNull { it.name.equals(regionName, ignoreCase = true) }
}

@StringRes
private fun regionRatingLabelRes(rating: RegionRatingKind): Int = when (rating) {
    RegionRatingKind.GENERAL -> UiComponentsR.string.settings_maturity_option_general
    RegionRatingKind.MODERATE -> UiComponentsR.string.settings_maturity_option_moderate
    RegionRatingKind.ADULT -> UiComponentsR.string.settings_maturity_option_adult
    RegionRatingKind.OFFLINE -> UiComponentsR.string.world_map_sim_status_offline
    RegionRatingKind.WATER -> UiComponentsR.string.world_map_sim_status_water
    RegionRatingKind.UNKNOWN -> UiComponentsR.string.settings_maturity_option_general
}

private const val CATEGORY_ALL = "__all__"
private const val CATEGORY_FAVORITES = "__favorites__"

/**
 * Dedicated Teleport screen routed from `MoreScreen.TELEPORT` with `LANDMARK` and `HISTORY`
 * sub-views, top SLURL resolver card, [BlockKeypadDialog], live landmark metadata badges, and
 * inline [TeleportRecoverySheet].
 */
@Composable
internal fun TeleportScreen(
    host: ViewerHost,
    onOpenMaturitySettings: () -> Unit = {},
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val snack = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()

    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_TELEPORT] ?: "landmark"

    LocalRecompositionObserver.current?.invoke("TeleportScreen")
    val sessionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val currentRegion by host.session.region.collectAsStateWithLifecycle()
    val teleportState by host.session.teleportSession.collectAsStateWithLifecycle()
    val accountMaturity by host.session.accountMaturity.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val canSkipAndRetryLater = remember(teleportState, hopItineraryState) {
        host.hopItineraryController.canSkipAndRetryLater(teleportState)
    }

    val placesSnapshot by host.session.placesInventorySnapshot.collectAsStateWithLifecycle()
    val favorites by host.session.favoriteLandmarks.collectAsStateWithLifecycle()
    val allLandmarks by host.session.allLandmarks.collectAsStateWithLifecycle()
    val resolvedLandmarks by host.session.resolvedLandmarks.collectAsStateWithLifecycle()
    val mapBlocks by host.session.mapBlocks.collectAsStateWithLifecycle()
    val mapBlocksFetchedAtMs by host.session.mapBlocksFetchedAtMs.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val recentLocations by host.recentTeleportLocations.collectAsStateWithLifecycle()

    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideLocation = remember(rlvaEnabled, rlvaRestrictions, privacyShield.isActive) {
        privacyShield.effectiveHideLocation(
            rlvaHidesLocation = rlvaEnabled && !host.session.rlva.canShowLocation(),
        )
    }
    val canLocationTeleport = PlacesUiLogic.canExecuteLocationTeleport(
        connectionState = sessionState,
        rlvaEnabled = rlvaEnabled,
        canTeleportLocation = host.session.rlva.canTeleportLocation(),
    )
    val landmarkTeleportAllowed = !rlvaEnabled || host.session.rlva.canTeleportLandmark()
    val canSaveHere = PlacesUiLogic.canSaveLandmarkHere(isConnected, currentRegion?.name, hideLocation = hideLocation)
    val canTeleportHome = isConnected && canLocationTeleport && landmarkTeleportAllowed

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.loadPlacesFolders()
                host.session.resolveLandmarksForMap()
            }
        }
    }
    LaunchedEffect(isConnected, favorites.size, allLandmarks.size) {
        if (isConnected && (favorites.isNotEmpty() || allLandmarks.isNotEmpty())) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.resolveLandmarksForMap()
            }
        }
    }

    var slurlInput by rememberSaveable { mutableStateOf("") }
    var slurlError by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var statusMessage by rememberSaveable(stateSaver = NullableUiTextSaver) { mutableStateOf<UiText?>(null) }
    var statusIsError by rememberSaveable { mutableStateOf(false) }
    var showKeypad by rememberSaveable { mutableStateOf(false) }
    var selectedCategory by rememberSaveable { mutableStateOf(CATEGORY_ALL) }

    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val disconnectedUiText = UiText.StringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
    val homeSetSuccessUiText = UiText.StringResource(FeatureWorldToolsR.string.world_map_home_set_success)
    val homeSetFailedUiText = UiText.StringResource(FeatureWorldToolsR.string.world_map_home_set_failed)
    val invalidSlurlUiText = UiText.StringResource(R.string.world_places_invalid_slurl)
    val slurlCopiedMsg = stringResource(FeatureInventoryR.string.world_places_slurl_copied)
    val slurlCopiedUiText = UiText.StringResource(FeatureInventoryR.string.world_places_slurl_copied)
    val pendingUiText = UiText.StringResource(R.string.world_places_landmark_pending)
    val unresolvedUiText = UiText.StringResource(UiComponentsR.string.world_places_landmark_unresolved)

    val favoriteTargetIds = placesSnapshot.favoriteTargetIds
    val landmarkTree = placesSnapshot.landmarkTree
    val folderNamesByItemId = landmarkTree.folderPathByItemId
    val categoryPills = remember(landmarkTree) {
        buildList {
            add(CATEGORY_ALL to null)
            add(CATEGORY_FAVORITES to null)
            landmarkTree.subfolders.forEach { folder ->
                val label = folder.name.trim()
                if (label.isNotEmpty()) {
                    add(folder.path to label)
                }
            }
        }
    }
    val displayedLandmarks = remember(allLandmarks, favorites, placesSnapshot, selectedCategory, folderNamesByItemId) {
        when (selectedCategory) {
            CATEGORY_ALL -> allLandmarks

            CATEGORY_FAVORITES -> favorites.ifEmpty {
                allLandmarks.filter { item ->
                    item.id in favoriteTargetIds || placesSnapshot.resolvedTarget(item).id in favoriteTargetIds
                }
            }

            else -> allLandmarks.filter { item ->
                val path = folderNamesByItemId[item.id].orEmpty()
                path.equals(selectedCategory, ignoreCase = true) ||
                    path.startsWith("$selectedCategory/", ignoreCase = true)
            }
        }
    }
    val historySections = remember(recentLocations) {
        PlacesUiLogic.groupHistoryByDate(recentLocations)
    }

    fun copyLandmarkSlurl(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val immediate = PlacesUiLogic.formatLandmarkSlurl(cached, fallbackItem = null)
        if (immediate != null) {
            scope.launch {
                clipboard.setClipEntry(ClipData.newPlainText("SLurl", immediate.second).toClipEntry())
                snack?.showSnackbar(slurlCopiedMsg)
            }
            statusIsError = false
            statusMessage = slurlCopiedUiText
            return
        }
        scope.launch {
            val resolved = PlacesUiLogic.resolveLandmarkDestination(
                item = item,
                inv = host.session.inventory.value,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                currentRegion = currentRegion,
                fetchLandmarkAsset = host.session::fetchLandmarkAsset,
            )
            if (resolved != null) {
                clipboard.setClipEntry(ClipData.newPlainText("SLurl", resolved.slurl).toClipEntry())
                snack?.showSnackbar(slurlCopiedMsg)
                statusIsError = false
                statusMessage = slurlCopiedUiText
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingUiText else unresolvedUiText
            }
        }
    }

    fun previewLandmarkOnMap(item: InventoryItem) {
        val inv = host.session.inventory.value
        val target = PlacesUiLogic.resolveEditableLandmarkTarget(item, inv)
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id]
        val cachedRegion = cached?.regionName?.takeIf { it.isNotBlank() }
        if (cachedRegion != null) {
            statusMessage = null
            host.previewRegionOnMap(cachedRegion)
            return
        }
        scope.launch {
            val resolved = PlacesUiLogic.resolveLandmarkDestination(
                item = item,
                inv = host.session.inventory.value,
                resolvedLandmarks = resolvedLandmarks,
                mapBlocks = mapBlocks,
                currentRegion = currentRegion,
                fetchLandmarkAsset = host.session::fetchLandmarkAsset,
            )
            if (resolved != null) {
                statusMessage = null
                host.previewRegionOnMap(resolved.destination.region)
            } else {
                statusIsError = true
                statusMessage = if (PlacesUiLogic.isPendingResolution(cached)) pendingUiText else unresolvedUiText
            }
        }
    }

    val triggerResolveAndTeleport: () -> Unit = {
        val target = PlacesUiLogic.parseQuickTeleportInput(slurlInput)
        if (target != null && canLocationTeleport) {
            slurlError = null
            statusMessage = null
            val _ = runConnectedSessionAction(
                session = host.session,
                disconnectedMessage = disconnectedMsg,
                onDisconnected = {
                    statusIsError = true
                    statusMessage = disconnectedUiText
                },
            ) {
                host.requestPreTeleportLocation(
                    regionName = target.region,
                    x = target.x,
                    y = target.y,
                    z = target.z,
                    displayTitle = target.region,
                    origin = PreTeleportOrigin.TELEPORT_SCREEN,
                )
            }
        } else if (target == null) {
            slurlError = invalidSlurlUiText
            statusIsError = true
            statusMessage = null
        }
    }

    ResponsiveScreenContainer {
        val controlExtraSpacing = (density.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("teleport_screen"),
            contentPadding = PaddingValues(horizontal = density.cardPadding, vertical = density.listSpacing)
                .withShellOverlayBottom(),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            if (!isConnected) {
                item(key = "teleport_reconnecting_banner") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing),
                    ) {
                        SimulatorReconnectingBanner(testTag = "teleport_reconnecting_banner")
                    }
                }
            }

            // Top SLURL Resolver Card
            item(key = "teleport_resolver_card") {
                TeleportSlurlResolverCard(
                    currentRegionName = currentRegion?.name,
                    agentPosition = host.session.agentPosition,
                    hideLocation = hideLocation,
                    canTeleportHome = canTeleportHome,
                    canSetHome = canSaveHere,
                    canLocationTeleport = canLocationTeleport,
                    slurlInput = slurlInput,
                    slurlError = slurlError?.asString(),
                    statusMessage = statusMessage?.asString(),
                    statusIsError = statusIsError,
                    worldInput = host.worldInput,
                    onSlurlChange = {
                        slurlInput = it
                        slurlError = null
                        statusMessage = null
                    },
                    onTeleportHome = {
                        if (canTeleportHome) {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = {
                                    statusIsError = true
                                    statusMessage = disconnectedUiText
                                },
                            ) {
                                host.session.teleportHome()
                            }
                        }
                    },
                    onSetHomeHere = {
                        var ok = false
                        if (runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = {
                                    statusIsError = true
                                    statusMessage = disconnectedUiText
                                },
                            ) {
                                ok = host.session.setHomeHere()
                            }
                        ) {
                            statusIsError = !ok
                            statusMessage = resolveSetHomeStatusUiText(ok, host, homeSetSuccessUiText, homeSetFailedUiText)
                        }
                    },
                    onOpenKeypad = { showKeypad = true },
                    onResolveAndTeleport = triggerResolveAndTeleport,
                )
            }

            // Inline TeleportRecoverySheet beneath SLURL bar when teleport fails
            val activeFailure = teleportState?.takeIf { it.phase == TeleportPhase.FAILED }
            if (activeFailure != null) {
                item(key = "teleport_recovery_sheet") {
                    TeleportRecoverySheet(
                        teleport = activeFailure,
                        accountMaturity = accountMaturity,
                        hideLocation = hideLocation,
                        canSkipAndRetryLater = canSkipAndRetryLater,
                        isConnected = isConnected,
                        onRetry = { host.session.retryTeleport() },
                        onTeleportHome = {
                            val _ = runConnectedSessionAction(
                                session = host.session,
                                disconnectedMessage = disconnectedMsg,
                                onDisconnected = {
                                    statusIsError = true
                                    statusMessage = disconnectedUiText
                                },
                            ) {
                                host.session.teleportHome()
                            }
                        },
                        onDismiss = { host.session.cancelTeleportSession() },
                        onCancelAutoRetry = { host.session.cancelTeleportAutoRetry() },
                        onRaiseMaturityAndRetry = { host.raiseAccountMaturityAndRetryTeleport() },
                        onOpenMaturitySettings = {
                            host.session.cancelTeleportSession()
                            host.openSettingsTargetKey.value = SETTINGS_MATURITY_PANEL_KEY
                            onOpenMaturitySettings()
                        },
                        onSkipAndRetryLater = {
                            val _ = host.hopItineraryController.skipAndRetryLaterCurrentStop()
                        },
                    )
                }
            }

            if (activeSubView == "history") {
                if (historySections.isEmpty()) {
                    item(key = "teleport_history_empty") {
                        LinkpointStateBlock(
                            message = stringResource(R.string.world_places_empty_history),
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("teleport_history_empty_state"),
                        )
                    }
                } else {
                    historySections.forEach { section ->
                        item(key = "teleport_history_header_${section.bucket.name}") {
                            val headerLabel = when (section.bucket) {
                                HistoryDateBucket.TODAY -> stringResource(R.string.world_places_history_section_today)
                                HistoryDateBucket.YESTERDAY -> stringResource(R.string.world_places_history_section_yesterday)
                                HistoryDateBucket.EARLIER -> stringResource(R.string.world_places_history_section_earlier)
                            }
                            ThemedSectionTitle(
                                title = headerLabel,
                                fillMaxWidth = true,
                                modifier = Modifier
                                    .padding(top = controlExtraSpacing, bottom = controlExtraSpacing)
                                    .testTag("teleport_history_section_${section.bucket.name.lowercase()}"),
                            )
                        }
                        items(
                            items = section.entries,
                            key = { "history_${it.regionName}_${it.x}_${it.y}_${it.z}_${it.timestampMs}" },
                        ) { entry ->
                            val block = resolveTeleportHistoryBlock(entry, mapBlocks)
                            val metadata = resolveTeleportLandmarkMetadata(
                                block = block,
                                fetchedAtMs = mapBlocksFetchedAtMs,
                                deviceTier = deviceTier,
                            )
                            TeleportHistoryCard(
                                entry = entry,
                                hideLocation = hideLocation,
                                canTeleport = canLocationTeleport,
                                metadata = metadata,
                                onTeleport = {
                                    if (canLocationTeleport) {
                                        host.requestPreTeleportHistory(
                                            entry = entry,
                                            origin = PreTeleportOrigin.TELEPORT_SCREEN,
                                        )
                                    }
                                },
                            )
                        }
                    }
                    item(key = "teleport_clear_history") {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.CenterEnd,
                        ) {
                            ThemedButton(
                                onClick = {
                                    if (snack != null) {
                                        clearRecentTeleportHistoryWithUndo(host, context, snack)
                                    } else {
                                        host.clearRecentTeleportLocations()
                                    }
                                },
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("teleport_clear_history_button"),
                            ) {
                                Text(stringResource(R.string.world_places_clear_history))
                            }
                        }
                    }
                }
            } else {
                // LANDMARK sub-view: category filter pills + landmark cards
                item(key = "teleport_landmark_filters") {
                    LazyRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = controlExtraSpacing, bottom = controlExtraSpacing)
                            .testTag("teleport_category_filters"),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    ) {
                        items(
                            items = categoryPills,
                            key = { it.first },
                        ) { (key, customLabel) ->
                            val label = customLabel ?: when (key) {
                                CATEGORY_FAVORITES -> stringResource(R.string.teleport_screen_filter_favorites)
                                else -> stringResource(R.string.teleport_screen_filter_all)
                            }
                            val pillTag = when (key) {
                                CATEGORY_ALL -> "teleport_filter_all"
                                CATEGORY_FAVORITES -> "teleport_filter_favorites"
                                else -> "teleport_filter_${key.lowercase().replace(' ', '_')}"
                            }
                            ThemedChip(
                                selected = selectedCategory == key,
                                onClick = { selectedCategory = key },
                                label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag(pillTag),
                            )
                        }
                    }
                }

                if (displayedLandmarks.isEmpty()) {
                    item(key = "teleport_landmarks_empty") {
                        LinkpointStateBlock(
                            message = stringResource(
                                if (selectedCategory == CATEGORY_FAVORITES) {
                                    R.string.world_places_empty_favorites
                                } else {
                                    R.string.world_places_empty_landmarks
                                },
                            ),
                            scrollable = false,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("teleport_landmarks_empty_state"),
                        )
                    }
                } else {
                    items(
                        items = displayedLandmarks,
                        key = { "landmark_${it.id}" },
                    ) { item ->
                        val resolved = PlacesUiLogic.resolveCachedLandmarkDestination(
                            item = item,
                            placesSnapshot = placesSnapshot,
                            resolvedLandmarks = resolvedLandmarks,
                        )
                        val block = resolveTeleportLandmarkBlock(item, placesSnapshot, resolvedLandmarks, mapBlocks)
                        val metadata = resolveTeleportLandmarkMetadata(
                            block = block,
                            fetchedAtMs = mapBlocksFetchedAtMs,
                            deviceTier = deviceTier,
                        )
                        val targetItem = placesSnapshot.resolvedTarget(item)
                        val isPinned = item.id in favoriteTargetIds || targetItem.id in favoriteTargetIds
                        val canTogglePin = isConnected && placesSnapshot.canToggleFavorite(item)
                        val assetId = targetItem.assetId ?: item.assetId

                        TeleportLandmarkCard(
                            item = item,
                            resolvedDestination = resolved,
                            metadata = metadata,
                            isPinned = isPinned,
                            canTogglePin = canTogglePin,
                            canTeleport = isConnected && landmarkTeleportAllowed && assetId != null,
                            hideLocation = hideLocation,
                            onTogglePin = {
                                if (canTogglePin) {
                                    if (isPinned) {
                                        host.session.unpinLandmarkFromFavorites(item.id)
                                    } else {
                                        host.session.pinLandmarkToFavorites(item.id)
                                    }
                                }
                            },
                            onTeleport = {
                                if (assetId != null && landmarkTeleportAllowed) {
                                    val _ = runConnectedSessionAction(
                                        session = host.session,
                                        disconnectedMessage = disconnectedMsg,
                                        onDisconnected = {
                                            statusIsError = true
                                            statusMessage = disconnectedUiText
                                        },
                                    ) {
                                        val resolvedRecord = resolvedLandmarks[item.id]
                                            ?: resolvedLandmarks[targetItem.id]
                                        val dest = resolved?.destination
                                        host.requestPreTeleportLandmark(
                                            assetId = assetId,
                                            landmarkName = item.name,
                                            regionName = dest?.region ?: resolvedRecord?.regionName,
                                            x = dest?.x ?: resolvedRecord?.localX?.toInt(),
                                            y = dest?.y ?: resolvedRecord?.localY?.toInt(),
                                            z = dest?.z ?: resolvedRecord?.localZ?.toInt(),
                                            gridX = resolvedRecord?.gridX,
                                            gridY = resolvedRecord?.gridY,
                                            origin = PreTeleportOrigin.TELEPORT_SCREEN,
                                        )
                                    }
                                }
                            },
                            onShowOnMap = { previewLandmarkOnMap(item) },
                            onCopySlurl = { copyLandmarkSlurl(item) },
                        )
                    }
                }
            }
        }
    }

    if (showKeypad) {
        BlockKeypadDialog(
            currentSlurl = slurlInput,
            defaultRegion = currentRegion?.name.orEmpty(),
            onConfirmSlurl = { updatedSlurl ->
                slurlInput = updatedSlurl
                slurlError = null
                statusMessage = null
                showKeypad = false
            },
            onDismiss = { showKeypad = false },
        )
    }
}

private fun resolveSetHomeStatusUiText(
    ok: Boolean,
    host: ViewerHost,
    successText: UiText,
    failedText: UiText,
): UiText = when {
    ok -> successText

    host.rlvaEnabled.value && !host.session.rlva.canShowLocation() ->
        UiText.StringResource(UiComponentsR.string.core_notice_rlva_location_restricted)

    else -> failedText
}

@Composable
private fun TeleportCurrentCoordsText(
    agentPosition: StateFlow<Vec3?>,
    monoFont: FontFamily,
) {
    val coords by collectIntRegionCoordsAsState(agentPosition)
    val current = coords ?: return
    Text(
        text = "<${current.x}, ${current.y}, ${current.z}>",
        style = MaterialTheme.typography.labelSmall.copy(
            fontFamily = monoFont,
        ),
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.testTag("teleport_current_coords"),
    )
}

@Composable
private fun TeleportSlurlResolverCard(
    currentRegionName: String?,
    agentPosition: StateFlow<Vec3?>,
    hideLocation: Boolean,
    canTeleportHome: Boolean,
    canSetHome: Boolean,
    canLocationTeleport: Boolean,
    slurlInput: String,
    slurlError: String?,
    statusMessage: String?,
    statusIsError: Boolean,
    worldInput: WorldInputController,
    onSlurlChange: (String) -> Unit,
    onTeleportHome: () -> Unit,
    onSetHomeHere: () -> Unit,
    onOpenKeypad: () -> Unit,
    onResolveAndTeleport: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val regionDisplay = if (hideLocation) {
        stringResource(FeatureWorldToolsR.string.teleport_screen_location_masked)
    } else {
        currentRegionName?.takeIf { it.isNotBlank() } ?: "—"
    }

    ThemedCard(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("teleport_resolver_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing / 2),
            ) {
                Text(
                    text = stringResource(R.string.teleport_screen_current_region_label, regionDisplay),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("teleport_current_region"),
                )
                if (!hideLocation) {
                    TeleportCurrentCoordsText(
                        agentPosition = agentPosition,
                        monoFont = monoFont,
                    )
                }
            }

            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(FeatureWorldToolsR.string.world_map_teleport_home),
                        onClick = onTeleportHome,
                        enabled = canTeleportHome,
                        variant = ThemedButtonVariant.TONAL,
                        testTag = "teleport_home_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.teleport_screen_set_home_here),
                        onClick = onSetHomeHere,
                        enabled = canSetHome,
                        variant = ThemedButtonVariant.TONAL,
                        testTag = "teleport_set_home_button",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = density.listSpacing,
                verticalSpacing = density.listSpacing,
            )

            ThemedTextField(
                value = slurlInput,
                onValueChange = onSlurlChange,
                label = {
                    Text(
                        text = stringResource(R.string.dest_teleport_slurl_label),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                placeholder = {
                    Text(
                        text = stringResource(R.string.teleport_screen_slurl_placeholder),
                        fontFamily = monoFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                isError = slurlError != null,
                errorMessage = slurlError,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(worldInput)
                    .testTag("teleport_slurl_input"),
            )

            AdaptiveCardActionBar(
                actions = listOf(
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.teleport_screen_keypad_coords),
                        onClick = onOpenKeypad,
                        variant = ThemedButtonVariant.TONAL,
                        icon = LinkpointIcons.Nav.TilesGrid,
                        testTag = "teleport_keypad_button",
                    ),
                    AdaptiveCardButtonAction(
                        label = stringResource(R.string.teleport_screen_resolve_teleport),
                        onClick = onResolveAndTeleport,
                        enabled = canLocationTeleport && slurlInput.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = contentCs.primary,
                            contentColor = contentCs.onPrimary,
                        ),
                        testTag = "teleport_resolve_button",
                    ),
                ),
                strategy = AdaptiveCardActionStrategy.STACKED_ROWS,
                horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
            )

            if (!statusMessage.isNullOrBlank()) {
                Text(
                    text = statusMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (statusIsError) contentCs.error else contentCs.primary,
                    modifier = Modifier.testTag("teleport_status_message"),
                )
            }
        }
    }
}

@Composable
internal fun TeleportLandmarkCard(
    item: InventoryItem,
    resolvedDestination: ResolvedLandmarkDestination?,
    metadata: TeleportLandmarkMetadata,
    isPinned: Boolean,
    canTogglePin: Boolean,
    canTeleport: Boolean,
    hideLocation: Boolean,
    onTogglePin: () -> Unit,
    onTeleport: () -> Unit,
    onShowOnMap: () -> Unit,
    onCopySlurl: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val coordsLabel = when {
        hideLocation -> stringResource(FeatureWorldToolsR.string.teleport_screen_location_masked)

        resolvedDestination != null -> {
            val dest = resolvedDestination.destination
            "${dest.region} <${dest.x}, ${dest.y}, ${dest.z}>"
        }

        else -> null
    }

    ThemedCard(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("teleport_landmark_card_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 4),
                ) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (coordsLabel != null) {
                        Text(
                            text = coordsLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = monoFont,
                            ),
                            color = contentCs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("teleport_landmark_coords_${item.id}"),
                        )
                    }
                }
                ThemedIconButton(
                    onClick = onTogglePin,
                    enabled = canTogglePin,
                    checked = isPinned,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("teleport_landmark_pin_${item.id}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Pin,
                        contentDescription = stringResource(
                            if (isPinned) {
                                R.string.teleport_screen_unpin_landmark_cd
                            } else {
                                R.string.teleport_screen_pin_landmark_cd
                            },
                            item.name,
                        ),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            TeleportMetadataBadgesRow(
                metadata = metadata,
                tagPrefix = "teleport_landmark",
                itemKey = item.id.toString(),
            )

            ThemedFlowActionRow(
                horizontalSpacing = 8.dp,
                verticalSpacing = 8.dp,
            ) {
                ThemedButton(
                    onClick = onTeleport,
                    enabled = canTeleport,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = contentCs.primary,
                        contentColor = contentCs.onPrimary,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("teleport_landmark_tp_${item.id}"),
                ) {
                    Text(
                        text = stringResource(R.string.more_teleport_label),
                        fontWeight = FontWeight.Bold,
                    )
                }
                ThemedButton(
                    onClick = onShowOnMap,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("teleport_landmark_map_${item.id}"),
                ) {
                    Text(stringResource(R.string.world_places_action_show_on_map))
                }
                ThemedButton(
                    onClick = onCopySlurl,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("teleport_landmark_copy_${item.id}"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_places_action_copy_slurl))
                }
            }
        }
    }
}

@Composable
private fun TeleportHistoryCard(
    entry: TeleportHistoryEntry,
    hideLocation: Boolean,
    canTeleport: Boolean,
    metadata: TeleportLandmarkMetadata,
    onTeleport: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val coordsLabel = if (hideLocation) {
        stringResource(FeatureWorldToolsR.string.teleport_screen_location_masked)
    } else {
        "${entry.regionName} <${entry.x.toInt()}, ${entry.y.toInt()}, ${entry.z.toInt()}>"
    }
    val timestampLabel = remember(entry.timestampMs) {
        if (entry.timestampMs > 0L) LocaleFormatters.formatLocalizedShortTime(entry.timestampMs) else "—"
    }

    ThemedCard(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("teleport_history_card_${entry.regionName}_${entry.timestampMs}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing / 4),
                ) {
                    Text(
                        text = if (hideLocation) stringResource(FeatureWorldToolsR.string.teleport_screen_location_masked) else entry.regionName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = coordsLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = timestampLabel,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFont),
                    color = contentCs.onSurfaceVariant,
                )
            }

            TeleportMetadataBadgesRow(
                metadata = metadata,
                tagPrefix = "teleport_history",
                itemKey = "${entry.regionName}_${entry.timestampMs}",
            )

            ThemedButton(
                onClick = onTeleport,
                enabled = canTeleport,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.primary,
                    contentColor = contentCs.onPrimary,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("teleport_history_tp_${entry.regionName}_${entry.timestampMs}"),
            ) {
                Text(
                    text = stringResource(R.string.more_teleport_label),
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

@Composable
internal fun TeleportMetadataBadgesRow(
    metadata: TeleportLandmarkMetadata,
    tagPrefix: String,
    itemKey: String,
) {
    val hasHealth = MapTiles.showsDestinationBadge(metadata.health)
    if (metadata.rating == null && metadata.avatarCount == null && !hasHealth) return
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
        verticalSpacing = 6.dp,
    ) {
        metadata.rating?.let { rating ->
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.tileShape,
                containerColor = cs.surfaceContainerHigh,
                modifier = Modifier.testTag("${tagPrefix}_maturity_$itemKey"),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = stringResource(regionRatingLabelRes(rating)),
                    style = MaterialTheme.typography.labelSmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
            }
        }
        metadata.avatarCount?.let { agents ->
            val crowdLevel = metadata.crowdLevel
            val badgeContainer = when (crowdLevel) {
                CrowdReadinessLevel.CROWDED -> cs.errorContainer
                CrowdReadinessLevel.BUSY -> cs.tertiaryContainer
                CrowdReadinessLevel.NORMAL, null -> cs.surfaceContainerHigh
            }
            val badgeBorder = when (crowdLevel) {
                CrowdReadinessLevel.CROWDED -> cs.error
                CrowdReadinessLevel.BUSY -> cs.tertiary
                CrowdReadinessLevel.NORMAL, null -> cs.outlineVariant
            }
            val badgeTextColor = when (crowdLevel) {
                CrowdReadinessLevel.CROWDED -> cs.onErrorContainer
                CrowdReadinessLevel.BUSY -> cs.onTertiaryContainer
                CrowdReadinessLevel.NORMAL, null -> cs.onSurfaceVariant
            }
            ThemedSurface(
                role = ThemedSurfaceRole.CARD,
                shape = look.tileShape,
                containerColor = badgeContainer,
                border = look.borderStroke(badgeBorder),
                modifier = Modifier.testTag("${tagPrefix}_agents_$itemKey"),
            ) {
                Text(
                    text = stringResource(R.string.teleport_screen_agents_in_region, agents),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (crowdLevel == CrowdReadinessLevel.CROWDED || crowdLevel == CrowdReadinessLevel.BUSY) {
                        FontWeight.SemiBold
                    } else {
                        FontWeight.Normal
                    },
                    color = badgeTextColor,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                )
            }
            if (crowdLevel == CrowdReadinessLevel.CROWDED || crowdLevel == CrowdReadinessLevel.BUSY) {
                val crowdLabel = if (crowdLevel == CrowdReadinessLevel.CROWDED) {
                    stringResource(R.string.teleport_readiness_level_crowded)
                } else {
                    stringResource(R.string.teleport_readiness_level_busy)
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = look.tileShape,
                    containerColor = badgeContainer,
                    border = look.borderStroke(badgeBorder),
                    modifier = Modifier.testTag("${tagPrefix}_crowd_$itemKey"),
                ) {
                    Text(
                        text = crowdLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeTextColor,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                    )
                }
            }
        }
        if (hasHealth) {
            RegionHealthBadge(
                health = metadata.health,
                testTag = "${tagPrefix}_health_$itemKey",
            )
        }
    }
}
