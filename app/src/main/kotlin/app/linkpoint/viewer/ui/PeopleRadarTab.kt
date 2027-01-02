package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RlvaPrivacyRedactor
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.audio.UiSoundEffectiveSource
import app.linkpoint.viewer.audio.UiSoundRowEffectiveState
import app.linkpoint.viewer.safetyWatchlist
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneLayout
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.ResponsiveReadingChromeContainer
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.hypot
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal const val DEFAULT_RADAR_FILTERS_EXPANDED = false

internal fun countActiveRadarFilters(
    isObjectMode: Boolean,
    effectiveAvatarFilter: RadarAvatarFilter,
    effectiveAvatarSort: RadarAvatarSort,
    objectFilter: RadarObjectFilter,
    effectiveObjectSort: RadarObjectSort,
    radarAlertsActive: Boolean,
    conferenceSelectMode: Boolean,
    freezeOrder: Boolean,
    bouncerMode: Boolean = false,
): Int {
    var count = 0
    if (isObjectMode) {
        if (objectFilter != RadarObjectFilter.ALL) count++
        if (effectiveObjectSort != RadarObjectSort.DISTANCE) count++
    } else {
        if (effectiveAvatarFilter != RadarAvatarFilter.ALL) count++
        if (effectiveAvatarSort != RadarAvatarSort.DISTANCE) count++
        if (radarAlertsActive) count++
        if (conferenceSelectMode) count++
        if (bouncerMode) count++
        if (freezeOrder) count++
    }
    return count
}

internal class RadarElevationTagCache<T>(
    private val maxEntries: Int = MAX_ELEVATION_TAG_CACHE_ENTRIES,
) {
    private val entries = LinkedHashMap<Int, T>()

    val size: Int
        get() = entries.size

    fun getOrPut(zDelta: Int, compute: () -> T): T {
        entries[zDelta]?.let { return it }
        if (entries.size >= maxEntries) {
            entries.clear()
        }
        val computed = compute()
        entries[zDelta] = computed
        return computed
    }

    companion object {
        const val MAX_ELEVATION_TAG_CACHE_ENTRIES = 256
    }
}

@Composable
internal fun rememberRadarObjectSceneTick(
    isObjectMode: Boolean,
    scene: SceneStore,
): Int {
    var observedSceneVersion by remember(scene) { mutableLongStateOf(scene.version) }
    var objectTick by remember(scene) { mutableIntStateOf(0) }
    LaunchedEffect(isObjectMode, scene) {
        if (isObjectMode) {
            observedSceneVersion = scene.version
            while (true) {
                delay(1000)
                val currentVersion = scene.version
                if (currentVersion != observedSceneVersion) {
                    observedSceneVersion = currentVersion
                    objectTick++
                }
            }
        }
    }
    return objectTick
}

@Composable
internal fun rememberRadarDwellNowMs(active: Boolean): Long {
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (active) {
            nowMs = System.currentTimeMillis()
            while (true) {
                delay(1_000L)
                nowMs = System.currentTimeMillis()
            }
        }
    }
    return nowMs
}

@Composable
fun RadarScreen(
    host: ViewerHost,
    showSubViewFilterBar: Boolean = false,
) {
    RadarScreenContent(
        host = host,
        showSubViewFilterBar = showSubViewFilterBar,
    )
}

internal class RadarUiState(
    private val splitSelection: NonWorldSplitSelectionState? = null,
) {
    var selectedObjectLocalId by mutableStateOf<Long?>(null)
    var moderationAvatarId by mutableStateOf<UUID?>(null)
    var moderationObjectLocalId by mutableStateOf<Long?>(null)
    private var localSelectedAvatarId by mutableStateOf<UUID?>(null)
    var selectedAvatarId: UUID?
        get() = splitSelection?.selectedRadarAvatarId ?: localSelectedAvatarId
        set(value) {
            localSelectedAvatarId = value
            splitSelection?.selectRadarAvatar(value)
        }
    var conferenceSelectMode by mutableStateOf(false)
    var selectedConferenceIds by mutableStateOf<Set<UUID>>(emptySet())
    var bouncerMode by mutableStateOf(false)
    var selectedBouncerIds by mutableStateOf<Set<UUID>>(emptySet())
    var pendingBouncerAction by mutableStateOf<PendingBouncerBatchAction?>(null)
    var showAlertsSheet by mutableStateOf(false)
    var showEventHostDeckSheet by mutableStateOf(false)
    var sortMenuExpanded by mutableStateOf(false)
    var listHasFocus by mutableStateOf(false)
    var confirmRemoveFriendId by mutableStateOf<Pair<UUID, String>?>(null)
    var pendingTeleportPrompt by mutableStateOf<PendingTeleportPrompt?>(null)
    var confirmEstateBanTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var confirmFreezeTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var confirmEjectTarget by mutableStateOf<Pair<UUID, String>?>(null)
    var pendingParcelBanTarget by mutableStateOf<PendingParcelBanTarget?>(null)
}

internal fun radarBandColor(
    band: RadarDistanceBand,
    cs: ColorScheme,
    lp: LinkpointColors,
): Color = when (band) {
    RadarDistanceBand.WHISPER -> cs.primary
    RadarDistanceBand.CHAT -> lp.ok
    RadarDistanceBand.SHOUT -> cs.tertiary
    RadarDistanceBand.OUT_OF_RANGE -> cs.onSurfaceVariant
}

@Composable
internal fun RadarScreenContent(
    host: ViewerHost,
    onRadarPlotRecompose: (() -> Unit)? = null,
    showSubViewFilterBar: Boolean = false,
) {
    val splitSelection = LocalNonWorldSplitSelection.current
    val uiState = remember(splitSelection) { RadarUiState(splitSelection) }
    with(uiState) {
        val rawNearby by host.visibleNearby.collectAsStateWithLifecycle()
        val canShowNearby by host.canShowNearby.collectAsStateWithLifecycle()
        val friends by host.session.friends.collectAsStateWithLifecycle()
        val contactSetState by host.contactSetState.collectAsStateWithLifecycle()
        val avatarMarkColors by host.avatarMarkColors.collectAsStateWithLifecycle()
        val knownNames by host.session.knownNames.collectAsStateWithLifecycle()
        val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
        val activeRadarSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_RADAR] ?: "avatar"
        val isObjectMode = activeRadarSubView == "object"
        val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
        val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
        val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
        val privacyPolicy = remember(rlvaEnabled, rlvaRestrictions) {
            RlvaPrivacyRedactor.resolve(rlvaEnabled = rlvaEnabled, rlva = host.session.rlva)
        }
        val hideNames = privacyPolicy.hideNames || privacyShield.isActive
        val canShowNameFor: (UUID?) -> Boolean = remember(privacyPolicy, privacyShield.isActive) {
            { avatarId -> !privacyShield.isActive && privacyPolicy.canShowNameFor(avatarId) }
        }
        val hideLocation = remember(rlvaEnabled, rlvaRestrictions) {
            rlvaEnabled && !host.session.rlva.canShowLocation()
        }
        val hideNearby = !canShowNearby
        val nearby = remember(rawNearby) {
            nearbyWithIdentity(rawNearby)
        }
        val objectTick = rememberRadarObjectSceneTick(
            isObjectMode = isObjectMode,
            scene = host.session.scene,
        )
        val refPos by rememberQuantizedAgentPosition(host.session.agentPosition)
        val nearbyObjects by produceState<List<AreaSearchItem>>(
            initialValue = emptyList(),
            keys = arrayOf(isObjectMode, objectTick, knownNames, refPos),
        ) {
            value = if (!isObjectMode) {
                emptyList()
            } else {
                withContext(Dispatchers.Default) {
                    AreaSearchEngine.search(
                        scene = host.session.scene,
                        referencePos = refPos,
                        query = AreaSearchQuery(
                            includeObjects = true,
                            includeAvatars = false,
                        ),
                        nameLookup = { host.session.knownName(it) },
                    )
                }
            }
        }
        val mutedIds by host.session.mutedIds.collectAsStateWithLifecycle()
        val sessionState by host.session.state.collectAsStateWithLifecycle()
        val isConnected = sessionState == ConnectionState.CONNECTED
        val autoPilot by host.session.autoPilot.collectAsStateWithLifecycle()
        val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
        val parcel by host.session.parcel.collectAsStateWithLifecycle()
        val region by host.session.region.collectAsStateWithLifecycle()
        val groups by host.session.groups.collectAsStateWithLifecycle()
        val estateCovenant by host.session.estateCovenant.collectAsStateWithLifecycle()
        val parcelBannedList by host.session.parcelBannedList.collectAsStateWithLifecycle()
        val canModerateLand = remember(parcel, groups, estateCovenant, rlvaEnabled, rlvaRestrictions) {
            host.session.canManageParcel(parcel) && host.session.rlvaLandEditBlockReason(rlvaEnabled = rlvaEnabled) == null
        }
        val canModerateParcelAvatars = remember(parcel, region, groups, estateCovenant) {
            host.session.canModerateParcelAvatars(parcel, region)
        }
        val canManageEstate = remember(region, host.session.selfId) {
            host.session.canManageEstate(region)
        }
        val cs = MaterialTheme.colorScheme
        val lp = LocalLinkpoint.current
        val layout = LocalLinkpointLayout.current
        val navChrome = layout.navChrome
        val crtEnabled = LocalCrtEffectsEnabled.current
        val decorativeMotionAllowed = LocalDecorativeMotionAllowed.current
        val primary = cs.primary
        val secondary = cs.secondary
        val tertiary = cs.tertiary
        val primaryContainer = cs.primaryContainer
        val outline = cs.outlineVariant
        val reticleStroke = lp.trackOutline
        val okColor = lp.ok
        val specularHighlight = lp.specularHighlight
        val selfFill = cs.primary
        val selfHalo = cs.background

        var searchQuery by rememberSaveable { mutableStateOf("") }
        var avatarFilter by rememberSaveable { mutableStateOf(RadarAvatarFilter.ALL) }
        var avatarSort by rememberSaveable { mutableStateOf(RadarAvatarSort.DISTANCE) }
        var objectFilter by rememberSaveable { mutableStateOf(RadarObjectFilter.ALL) }
        var objectSort by rememberSaveable { mutableStateOf(RadarObjectSort.DISTANCE) }
        var lastObjectMode by rememberSaveable { mutableStateOf(isObjectMode) }
        val radarAlertChatRange by host.radarAlertChatRange.collectAsStateWithLifecycle()
        val radarAlertDrawDistance by host.radarAlertDrawDistance.collectAsStateWithLifecycle()
        val radarAlertRegion by host.radarAlertRegion.collectAsStateWithLifecycle()
        val radarAlertYoungAvatarEnabled by host.radarAlertYoungAvatarEnabled.collectAsStateWithLifecycle()
        val radarAlertYoungAvatarMaxDays by host.radarAlertYoungAvatarMaxDays.collectAsStateWithLifecycle()
        val radarAlertLocalChat by host.radarAlertLocalChat.collectAsStateWithLifecycle()
        val radarAlertToast by host.radarAlertToast.collectAsStateWithLifecycle()
        val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
        val notificationToneUris by host.notificationToneUris.collectAsStateWithLifecycle()
        val notifyRadarAlerts by host.notifyRadarAlerts.collectAsStateWithLifecycle()
        val nearbyComplexity by host.nearbyAvatarComplexity.collectAsStateWithLifecycle()
        val avatarOverrides by host.avatarOverrides.collectAsStateWithLifecycle()
        val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
        val safetyWatchlistSnapshot by host.safetyWatchlist.collectAsStateWithLifecycle()
        val activeWatchlistEntries = remember(safetyWatchlistSnapshot) {
            val nowMs = System.currentTimeMillis()
            safetyWatchlistSnapshot.entries
                .filter { !it.isExpired(nowMs) }
                .associateBy { it.avatarId }
        }
        val nearbyWatchlistCount = remember(nearby, activeWatchlistEntries, hideNames) {
            if (hideNames) 0 else nearby.count { it.id in activeWatchlistEntries }
        }
        val radarChimeState = UiSoundRowEffectiveState.resolve(
            effect = UiSoundEffect.RADAR_ALERT,
            settings = audioSettings,
            notificationToneUris = notificationToneUris,
        )
        val radarChimeSummary = when (radarChimeState.source) {
            UiSoundEffectiveSource.PARENT_MUTED -> stringResource(R.string.sound_ui_source_parent_muted)
            UiSoundEffectiveSource.SILENT_NOTIFICATION_TONE -> stringResource(R.string.sound_ui_source_silent_notification_tone)
            else -> null
        }
        val radarAlertsActive = (radarAlertChatRange || radarAlertDrawDistance || radarAlertRegion || radarAlertYoungAvatarEnabled) &&
            (radarAlertLocalChat || radarAlertToast || radarChimeState.canPlayForeground || notifyRadarAlerts)
        val dwellNowMs = rememberRadarDwellNowMs(active = !isObjectMode && nearby.any { it.firstSeenMs != null })
        LaunchedEffect(isObjectMode) {
            if (lastObjectMode != isObjectMode) {
                lastObjectMode = isObjectMode
                searchQuery = ""
                avatarFilter = RadarAvatarFilter.ALL
                avatarSort = RadarAvatarSort.DISTANCE
                objectFilter = RadarObjectFilter.ALL
                objectSort = RadarObjectSort.DISTANCE
                sortMenuExpanded = false
                if (isObjectMode) {
                    conferenceSelectMode = false
                    selectedConferenceIds = emptySet()
                    bouncerMode = false
                    selectedBouncerIds = emptySet()
                    pendingBouncerAction = null
                    moderationAvatarId = null
                } else {
                    moderationObjectLocalId = null
                }
            }
        }
        LaunchedEffect(hideNames, hideNearby, isObjectMode) {
            if ((hideNames || hideNearby) && !isObjectMode && searchQuery.isNotEmpty()) {
                searchQuery = ""
            }
        }
        var tapToTeleportMode by rememberSaveable { mutableStateOf(true) }
        var freezeOrder by rememberSaveable { mutableStateOf(false) }
        val listState = rememberLazyListState()
        val objectListState = rememberLazyListState()
        val uiScope = rememberCoroutineScope()
        RadarBouncerConfirmHost(
            host = host,
            uiState = uiState,
            nearby = nearby,
            isConnected = isConnected,
            canModerateParcelAvatars = canModerateParcelAvatars,
            canModerateLand = canModerateLand,
            canManageEstate = canManageEstate,
            hideNames = hideNames,
        )
        RadarModerationConfirmDialogs(
            host = host,
            uiState = uiState,
            parcelBannedList = parcelBannedList,
            isConnected = isConnected,
        )
        confirmEjectTarget?.let { (targetId, targetName) ->
            ParcelEjectConfirmDialog(
                residentName = targetName,
                isConnected = isConnected,
                testTagPrefix = "radar_eject",
                onEjectAndBan = {
                    confirmEjectTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.ejectParcelUser(targetId, banFromParcel = true)
                    }
                },
                onEjectOnly = {
                    confirmEjectTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.ejectParcelUser(targetId, banFromParcel = false)
                    }
                },
                onDismiss = { confirmEjectTarget = null },
            )
        }
        confirmRemoveFriendId?.let { (fid, fname) ->
            ThemedDialog(
                title = stringResource(R.string.social_people_remove_friend),
                onDismissRequest = { confirmRemoveFriendId = null },
                confirmButton = {
                    val contentCs = MaterialTheme.colorScheme
                    ThemedButton(
                        enabled = isConnected,
                        onClick = {
                            if (runConnectedSessionAction(host.session) {
                                    host.session.removeFriend(fid)
                                }
                            ) {
                                confirmRemoveFriendId = null
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = contentCs.error),
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) { Text(stringResource(R.string.social_people_remove)) }
                },
                dismissButton = {
                    ThemedButton(
                        onClick = { confirmRemoveFriendId = null },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                        variant = ThemedButtonVariant.TEXT,
                    ) { Text(stringResource(FeatureSocialR.string.social_info_cancel)) }
                },
            ) {
                Text(stringResource(R.string.social_people_remove_from_your_friends_list, LocaleFormatters.isolateBidi(fname)))
            }
        }
        HostTeleportPromptDispatcher(host, pendingTeleportPrompt) { pendingTeleportPrompt = null }

        val friendIdSet = remember(friends) { friends.mapTo(HashSet()) { it.id } }

        val effectiveAvatarQuery = RadarFilterSortLogic.effectiveAvatarSearchQuery(searchQuery, hideNames)
        val effectiveAvatarFilter = RadarFilterSortLogic.effectiveAvatarFilter(avatarFilter, hideLocation, hideNames)
        val effectiveAvatarSort = RadarFilterSortLogic.effectiveAvatarSort(avatarSort, hideNames, hideLocation)
        val effectiveObjectSort = RadarFilterSortLogic.effectiveObjectSort(objectSort, hideLocation)
        val hasActiveAvatarFilter = effectiveAvatarQuery.isNotEmpty() || effectiveAvatarFilter != RadarAvatarFilter.ALL
        val hasActiveObjectFilter = searchQuery.isNotBlank() || objectFilter != RadarObjectFilter.ALL

        val objectQuery = remember(searchQuery, objectFilter, effectiveObjectSort, hideLocation) {
            RadarFilterSortLogic.buildObjectAreaSearchQuery(
                query = searchQuery,
                filter = objectFilter,
                sort = effectiveObjectSort,
                hideLocation = hideLocation,
            )
        }
        val activeLocale = LocalConfiguration.current.locales.get(0)
            ?: LocaleFormatters.defaultLocale()
        val displayedObjects by produceState<List<AreaSearchItem>>(
            initialValue = emptyList(),
            keys = arrayOf(
                isObjectMode,
                objectTick,
                knownNames,
                refPos,
                objectQuery,
                effectiveObjectSort,
                hideLocation,
                nearbyObjects,
                hasActiveObjectFilter,
                LocalConfiguration.current.locales.toLanguageTags(),
                activeLocale,
            ),
        ) {
            val defaultLocale = activeLocale
            value = if (!isObjectMode) {
                emptyList()
            } else if (!hasActiveObjectFilter && effectiveObjectSort == RadarObjectSort.DISTANCE) {
                RadarFilterSortLogic.sortObjectsForRadar(
                    items = nearbyObjects,
                    sort = effectiveObjectSort,
                    selfZ = refPos.z,
                    hideLocation = hideLocation,
                    locale = defaultLocale,
                )
            } else {
                withContext(Dispatchers.Default) {
                    val queried = AreaSearchEngine.search(
                        scene = host.session.scene,
                        referencePos = refPos,
                        query = objectQuery,
                        nameLookup = { host.session.knownName(it) },
                    )
                    RadarFilterSortLogic.sortObjectsForRadar(
                        items = queried,
                        sort = effectiveObjectSort,
                        selfZ = refPos.z,
                        hideLocation = hideLocation,
                        locale = defaultLocale,
                    )
                }
            }
        }

        val radarLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val radarDefaultLocale = activeLocale
        val filteredSortedNearby = remember(
            nearby,
            searchQuery,
            avatarFilter,
            avatarSort,
            friendIdSet,
            refPos,
            hideNames,
            hideLocation,
            radarLocaleTags,
            radarDefaultLocale,
            nearbyComplexity,
            maxAvatarComplexity,
            activeWatchlistEntries,
        ) {
            RadarFilterSortLogic.filterAndSortAvatars(
                avatars = nearby,
                query = searchQuery,
                filter = avatarFilter,
                sort = avatarSort,
                friendIds = friendIdSet,
                selfX = refPos.x,
                selfY = refPos.y,
                selfZ = refPos.z,
                hideNames = hideNames,
                hideLocation = hideLocation,
                locale = radarDefaultLocale,
                complexityReports = nearbyComplexity,
                maxAvatarComplexity = maxAvatarComplexity,
                watchlistEntries = activeWatchlistEntries,
            )
        }

        val isOrderFrozen = freezeOrder || listHasFocus || listState.isScrollInProgress
        val displayedNearby = rememberFrozenOrderList(
            items = filteredSortedNearby,
            frozen = isOrderFrozen,
            keySelector = { it.id },
            resetKey = effectiveAvatarSort,
        )
        LaunchedEffect(effectiveAvatarQuery, effectiveAvatarFilter, effectiveAvatarSort) {
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0) {
                listState.scrollToItem(0)
            }
        }
        LaunchedEffect(searchQuery, objectFilter, effectiveObjectSort) {
            if (objectListState.firstVisibleItemIndex > 0 || objectListState.firstVisibleItemScrollOffset > 0) {
                objectListState.scrollToItem(0)
            }
        }

        val selectedAvatar = remember(displayedNearby, selectedAvatarId) {
            selectedAvatarId?.let { id -> displayedNearby.firstOrNull { it.id == id } }
        }

        val radarPlot: @Composable (Modifier, Boolean, Dp, Boolean, (@Composable () -> Unit)?) -> Unit =
            { mod, portraitLayout, portraitScopeSize, chipBelowScope, collapseToggle ->
                RadarPlotPanel(
                    host = host,
                    uiState = uiState,
                    modifier = mod,
                    portraitLayout = portraitLayout,
                    portraitScopeSize = portraitScopeSize,
                    chipBelowScope = chipBelowScope,
                    collapseToggle = collapseToggle,
                    onRadarPlotRecompose = onRadarPlotRecompose,
                    nearby = nearby,
                    contactSetState = contactSetState,
                    avatarMarkColors = avatarMarkColors,
                    isObjectMode = isObjectMode,
                    refPos = refPos,
                    nearbyObjects = nearbyObjects,
                    mutedIds = mutedIds,
                    hideNames = hideNames,
                    hideLocation = hideLocation,
                    decorativeMotionAllowed = decorativeMotionAllowed,
                    tapToTeleportMode = tapToTeleportMode,
                    onTapToTeleportModeChange = { tapToTeleportMode = it },
                    listState = listState,
                    objectListState = objectListState,
                    uiScope = uiScope,
                    friendIdSet = friendIdSet,
                    displayedNearby = displayedNearby,
                    selectedAvatar = selectedAvatar,
                )
            }

        var filterChipsExpanded by rememberSaveable { mutableStateOf(DEFAULT_RADAR_FILTERS_EXPANDED) }

        val nearbyList: @Composable (Modifier, Boolean, Boolean) -> Unit =
            { mod, isPortrait, scrollableHeader ->
                LaunchedEffect(scrollableHeader, isObjectMode) {
                    if (scrollableHeader) {
                        val activeListState = if (isObjectMode) objectListState else listState
                        if (activeListState.firstVisibleItemIndex <= 1 && activeListState.firstVisibleItemScrollOffset == 0) {
                            activeListState.scrollToItem(0)
                        }
                    }
                }
                val filterHeader: @Composable () -> Unit = {
                    RadarNearbyFilterHeader(
                        host = host,
                        uiState = uiState,
                        isPortrait = isPortrait,
                        filterChipsExpanded = filterChipsExpanded,
                        onToggleFilterChips = { filterChipsExpanded = !filterChipsExpanded },
                        nearby = nearby,
                        isObjectMode = isObjectMode,
                        refPos = refPos,
                        nearbyObjects = nearbyObjects,
                        isConnected = isConnected,
                        autoPilot = autoPilot,
                        hideNames = hideNames,
                        hideLocation = hideLocation,
                        hideNearby = hideNearby,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        avatarFilter = avatarFilter,
                        onAvatarFilterChange = { avatarFilter = it },
                        avatarSort = avatarSort,
                        onAvatarSortChange = { avatarSort = it },
                        objectFilter = objectFilter,
                        onObjectFilterChange = { objectFilter = it },
                        objectSort = objectSort,
                        onObjectSortChange = { objectSort = it },
                        radarAlertsActive = radarAlertsActive,
                        youngAvatarAlertEnabled = radarAlertYoungAvatarEnabled,
                        youngAvatarAlertMaxDays = radarAlertYoungAvatarMaxDays,
                        freezeOrder = freezeOrder,
                        onFreezeOrderChange = { freezeOrder = it },
                        effectiveAvatarFilter = effectiveAvatarFilter,
                        effectiveAvatarSort = effectiveAvatarSort,
                        effectiveObjectSort = effectiveObjectSort,
                        hasActiveAvatarFilter = hasActiveAvatarFilter,
                        hasActiveObjectFilter = hasActiveObjectFilter,
                        displayedNearby = displayedNearby,
                        displayedObjects = displayedObjects,
                        nearbyWatchlistCount = nearbyWatchlistCount,
                        horizontalPadding = if (scrollableHeader) 4.dp else 16.dp,
                    )
                }
                Column(mod) {
                    if (!scrollableHeader) {
                        filterHeader()
                    }
                    if (isObjectMode) {
                        RadarObjectListSection(
                            host = host,
                            uiState = uiState,
                            refPos = refPos,
                            isConnected = isConnected,
                            activeBeacon = activeBeacon,
                            canModerateLand = canModerateLand,
                            hideLocation = hideLocation,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            objectFilter = objectFilter,
                            onObjectFilterChange = { objectFilter = it },
                            objectListState = objectListState,
                            hasActiveObjectFilter = hasActiveObjectFilter,
                            displayedObjects = displayedObjects,
                            headerContent = if (scrollableHeader) filterHeader else null,
                        )
                    } else {
                        RadarAvatarListSection(
                            host = host,
                            uiState = uiState,
                            friends = friends,
                            contactSetState = contactSetState,
                            avatarMarkColors = avatarMarkColors,
                            refPos = refPos,
                            mutedIds = mutedIds,
                            isConnected = isConnected,
                            autoPilot = autoPilot,
                            activeBeacon = activeBeacon,
                            canModerateLand = canModerateLand,
                            canModerateParcelAvatars = canModerateParcelAvatars,
                            canManageEstate = canManageEstate,
                            hideNames = hideNames,
                            hideLocation = hideLocation,
                            searchQuery = searchQuery,
                            onSearchQueryChange = { searchQuery = it },
                            avatarFilter = avatarFilter,
                            onAvatarFilterChange = { avatarFilter = it },
                            listState = listState,
                            friendIdSet = friendIdSet,
                            hasActiveAvatarFilter = hasActiveAvatarFilter,
                            displayedNearby = displayedNearby,
                            selectedAvatar = selectedAvatar,
                            nearbyComplexity = nearbyComplexity,
                            avatarOverrides = avatarOverrides,
                            maxAvatarComplexity = maxAvatarComplexity,
                            dwellNowMs = dwellNowMs,
                            youngAvatarAlertEnabled = radarAlertYoungAvatarEnabled,
                            youngAvatarAlertMaxDays = radarAlertYoungAvatarMaxDays,
                            headerContent = if (scrollableHeader) filterHeader else null,
                            canShowName = canShowNameFor,
                            watchlistEntries = activeWatchlistEntries,
                        )
                    }
                    if (!isObjectMode) {
                        RadarBouncerDeckSlot(
                            host = host,
                            uiState = uiState,
                            nearby = nearby,
                            contactSetState = contactSetState,
                            mutedIds = mutedIds,
                            isConnected = isConnected,
                            canModerateParcelAvatars = canModerateParcelAvatars,
                            canModerateLand = canModerateLand,
                            canManageEstate = canManageEstate,
                            hideNames = hideNames,
                        )
                    }
                    if (!isObjectMode && conferenceSelectMode) {
                        ConferenceSelectionActionBar(
                            selectedCount = selectedConferenceIds.size,
                            onStart = {
                                val sid = runCatching {
                                    host.session.startConferenceSession(selectedConferenceIds)
                                }.getOrNull()
                                if (sid != null) {
                                    val title = host.session.conferenceSessions.value[sid]?.title.orEmpty()
                                    conferenceSelectMode = false
                                    selectedConferenceIds = emptySet()
                                    host.conferenceTarget.value = sid to title
                                }
                            },
                            onCancel = {
                                conferenceSelectMode = false
                                selectedConferenceIds = emptySet()
                            },
                            barTestTag = "radar_conference_action_bar",
                            buttonTestTag = "radar_conference_start_btn",
                        )
                    }
                }
            }

        val windowLayoutClass = LocalWindowLayoutClass.current
        val splitSelection = LocalNonWorldSplitSelection.current
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val useTwoPaneRadar = windowLayoutClass.canUseInternalTwoPaneSplitInPane(maxWidth, splitSelection)
            DisposableEffect(host, useTwoPaneRadar) {
                host.subViews.setRadarTwoPaneActive(useTwoPaneRadar)
                onDispose {
                    host.subViews.setRadarTwoPaneActive(false)
                }
            }
            Column(Modifier.fillMaxSize()) {
                if (showSubViewFilterBar) {
                    ResponsiveReadingChromeContainer(
                        widthPolicy = if (useTwoPaneRadar) {
                            PanelContentWidthPolicy.FULL_WORKSPACE
                        } else {
                            PanelContentWidthPolicy.READING
                        },
                    ) {
                        PeopleSubScreenFilterStrip(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_RADAR,
                        )
                    }
                }
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val availW = maxWidth
                    val availH = maxHeight
                    val isCompactHeight = availH < 460.dp || (currentEffectiveFontScale() >= 1.5f && availH < 680.dp)
                    var portraitPlotExpanded by rememberSaveable(isCompactHeight) { mutableStateOf(!isCompactHeight) }
                    val radarTitle = stringResource(R.string.tab_radar)
                    val toggleStateDesc = stringResource(
                        if (portraitPlotExpanded) R.string.settings_panel_state_expanded else R.string.settings_panel_state_collapsed,
                    )
                    val scopeSize = minOf(availW * 0.32f, availH * 0.22f, 112.dp).coerceAtLeast(72.dp)
                    val chipBelowScope = availW < 280.dp
                    val portraitPlotLayout = !useTwoPaneRadar
                    val plotScopeSize = if (useTwoPaneRadar) 120.dp else scopeSize
                    val plotChipBelowScope = if (useTwoPaneRadar) false else chipBelowScope
                    val portraitCollapseToggle: (@Composable () -> Unit)? = if (useTwoPaneRadar) {
                        null
                    } else {
                        {
                            ThemedIconButton(
                                onClick = { portraitPlotExpanded = false },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .semantics { stateDescription = toggleStateDesc }
                                    .testTag("radar_portrait_plot_toggle"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Nav.ExpandLess,
                                    contentDescription = stringResource(FeatureWorldToolsR.string.settings_panel_collapse_cd, radarTitle),
                                )
                            }
                        }
                    }
                    val isPortraitList = !useTwoPaneRadar
                    val scrollableListHeader = if (useTwoPaneRadar) availH < 460.dp else isCompactHeight
                    MovableTwoPaneLayout(
                        primaryContent = { paneMod ->
                            radarPlot(
                                paneMod,
                                portraitPlotLayout,
                                plotScopeSize,
                                plotChipBelowScope,
                                portraitCollapseToggle,
                            )
                        },
                        secondaryContent = { paneMod ->
                            nearbyList(paneMod, isPortraitList, scrollableListHeader)
                        },
                        layoutKey = useTwoPaneRadar,
                    ) { movableRadarPlot, movableNearbyList ->
                        if (useTwoPaneRadar) {
                            Row(Modifier.fillMaxSize().testTag("radar_two_pane_row")) {
                                val plotPaneWidth = (availW * 0.45f).coerceAtMost(420.dp)
                                movableRadarPlot(Modifier.width(plotPaneWidth).fillMaxHeight())
                                ThemedVerticalDivider()
                                movableNearbyList(Modifier.weight(1f).fillMaxHeight())
                            }
                        } else {
                            val showPortraitPlot = portraitPlotExpanded
                            Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                                if (showPortraitPlot) {
                                    ResponsiveReadingChromeContainer {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("radar_portrait_plot_container"),
                                            contentAlignment = Alignment.TopCenter,
                                        ) {
                                            movableRadarPlot(Modifier.fillMaxWidth())
                                        }
                                    }
                                } else if (availH >= 260.dp) {
                                    val collapsedSelfPos = remember(refPos) { floatArrayOf(refPos.x, refPos.y, refPos.z) }
                                    val collapsedNearestAvatar = remember(nearby, collapsedSelfPos) {
                                        RadarAccessibility.findNearestAvatar(nearby, collapsedSelfPos)
                                    }
                                    val collapsedNearestObject = remember(nearbyObjects) {
                                        RadarAccessibility.findNearestObject(nearbyObjects)
                                    }
                                    val collapsedNearestDistMeters: Float? = if (isObjectMode) {
                                        collapsedNearestObject?.distanceMeters
                                    } else {
                                        collapsedNearestAvatar?.let { av ->
                                            av.distance?.takeIf { it.isFinite() && it >= 0.0 }?.toFloat()
                                                ?: hypot((av.x - refPos.x).toDouble(), (av.y - refPos.y).toDouble()).toFloat()
                                        }
                                    }
                                    val collapsedNearestBandLabel = collapsedNearestDistMeters?.let { dist ->
                                        when (RadarAccessibility.classifyDistanceBand(dist)) {
                                            RadarDistanceBand.WHISPER -> stringResource(R.string.radar_band_whisper)
                                            RadarDistanceBand.CHAT -> stringResource(R.string.radar_band_chat)
                                            RadarDistanceBand.SHOUT -> stringResource(R.string.radar_band_shout)
                                            RadarDistanceBand.OUT_OF_RANGE -> stringResource(R.string.radar_band_far)
                                        }
                                    }
                                    val collapsedNearestMeters = collapsedNearestDistMeters?.let {
                                        RadarAccessibility.saturatingRoundedMeters(it)
                                    }
                                    val collapsedNearestReadoutText = if (collapsedNearestMeters != null && collapsedNearestBandLabel != null) {
                                        stringResource(
                                            R.string.radar_nearest_readout,
                                            collapsedNearestMeters,
                                            collapsedNearestBandLabel,
                                        )
                                    } else {
                                        stringResource(R.string.radar_nearest_none)
                                    }
                                    ResponsiveReadingChromeContainer {
                                        ThemedSurface(
                                            role = ThemedSurfaceRole.TILE,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = 2.dp)
                                                .testTag("radar_portrait_collapsed_bar"),
                                            containerColor = cs.surfaceContainer,
                                        ) {
                                            val frostedCs = MaterialTheme.colorScheme
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = "$radarTitle · $collapsedNearestReadoutText",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = frostedCs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .testTag("radar_nearest_readout"),
                                                )
                                                ThemedIconButton(
                                                    onClick = { portraitPlotExpanded = true },
                                                    modifier = Modifier
                                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                        .semantics { stateDescription = toggleStateDesc }
                                                        .testTag("radar_portrait_plot_toggle"),
                                                ) {
                                                    Icon(
                                                        imageVector = LinkpointIcons.Nav.ExpandMore,
                                                        contentDescription = stringResource(FeatureWorldToolsR.string.settings_panel_expand_cd, radarTitle),
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                movableNearbyList(Modifier.weight(1f).fillMaxWidth())
                            }
                        }
                    }
                }
            }
        }

        if (showAlertsSheet || showEventHostDeckSheet) {
            RadarAuxiliaryBottomSheets(
                host = host,
                showAlertsSheet = showAlertsSheet,
                onDismissAlerts = { showAlertsSheet = false },
                showEventHostDeckSheet = showEventHostDeckSheet,
                onDismissEventHostDeck = { showEventHostDeckSheet = false },
                radarAlertChatRange = radarAlertChatRange,
                radarAlertDrawDistance = radarAlertDrawDistance,
                radarAlertRegion = radarAlertRegion,
                radarAlertLocalChat = radarAlertLocalChat,
                radarAlertToast = radarAlertToast,
                radarChimeEnabled = radarChimeState.perEventEnabled,
                notifyRadarAlerts = notifyRadarAlerts,
                radarChimeSummary = radarChimeSummary,
                radarAlertYoungAvatarEnabled = radarAlertYoungAvatarEnabled,
                radarAlertYoungAvatarMaxDays = radarAlertYoungAvatarMaxDays,
            )
        }
    }
}

@Composable
private fun RadarAuxiliaryBottomSheets(
    host: ViewerHost,
    showAlertsSheet: Boolean,
    onDismissAlerts: () -> Unit,
    showEventHostDeckSheet: Boolean,
    onDismissEventHostDeck: () -> Unit,
    radarAlertChatRange: Boolean,
    radarAlertDrawDistance: Boolean,
    radarAlertRegion: Boolean,
    radarAlertLocalChat: Boolean,
    radarAlertToast: Boolean,
    radarChimeEnabled: Boolean,
    notifyRadarAlerts: Boolean,
    radarChimeSummary: String?,
    radarAlertYoungAvatarEnabled: Boolean,
    radarAlertYoungAvatarMaxDays: Int,
) {
    if (showAlertsSheet) {
        RadarPresenceAlertsBottomSheet(
            chatRangeEnabled = radarAlertChatRange,
            onChatRangeChange = host::setRadarAlertChatRange,
            drawDistanceEnabled = radarAlertDrawDistance,
            onDrawDistanceChange = host::setRadarAlertDrawDistance,
            regionEnabled = radarAlertRegion,
            onRegionChange = host::setRadarAlertRegion,
            localChatEnabled = radarAlertLocalChat,
            onLocalChatChange = host::setRadarAlertLocalChat,
            toastEnabled = radarAlertToast,
            onToastChange = host::setRadarAlertToast,
            soundEnabled = radarChimeEnabled,
            onSoundChange = host::setRadarAlertSound,
            backgroundEnabled = notifyRadarAlerts,
            onBackgroundChange = host::setNotifyRadarAlerts,
            onDismiss = onDismissAlerts,
            soundSummary = radarChimeSummary,
            youngAvatarEnabled = radarAlertYoungAvatarEnabled,
            onYoungAvatarEnabledChange = host::setRadarAlertYoungAvatarEnabled,
            youngAvatarMaxDays = radarAlertYoungAvatarMaxDays,
            onYoungAvatarMaxDaysChange = host::setRadarAlertYoungAvatarMaxDays,
        )
    }
    if (showEventHostDeckSheet) {
        EventHostDeckSheet(
            host = host,
            onDismiss = onDismissEventHostDeck,
        )
    }
}

@Composable
private fun RadarNearbyFilterHeader(
    host: ViewerHost,
    uiState: RadarUiState,
    isPortrait: Boolean,
    filterChipsExpanded: Boolean = DEFAULT_RADAR_FILTERS_EXPANDED,
    onToggleFilterChips: () -> Unit = {},
    nearby: List<NearbyAvatar>,
    isObjectMode: Boolean,
    refPos: Vec3,
    nearbyObjects: List<AreaSearchItem>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    hideNames: Boolean,
    hideLocation: Boolean,
    hideNearby: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    avatarFilter: RadarAvatarFilter,
    onAvatarFilterChange: (RadarAvatarFilter) -> Unit,
    avatarSort: RadarAvatarSort,
    onAvatarSortChange: (RadarAvatarSort) -> Unit,
    objectFilter: RadarObjectFilter,
    onObjectFilterChange: (RadarObjectFilter) -> Unit,
    objectSort: RadarObjectSort,
    onObjectSortChange: (RadarObjectSort) -> Unit,
    radarAlertsActive: Boolean,
    youngAvatarAlertEnabled: Boolean,
    youngAvatarAlertMaxDays: Int,
    freezeOrder: Boolean,
    onFreezeOrderChange: (Boolean) -> Unit,
    effectiveAvatarFilter: RadarAvatarFilter,
    effectiveAvatarSort: RadarAvatarSort,
    effectiveObjectSort: RadarObjectSort,
    hasActiveAvatarFilter: Boolean,
    hasActiveObjectFilter: Boolean,
    displayedNearby: List<NearbyAvatar>,
    displayedObjects: List<AreaSearchItem>,
    nearbyWatchlistCount: Int = 0,
    horizontalPadding: Dp = 16.dp,
) {
    with(uiState) {
        if (!isConnected) {
            SimulatorReconnectingBanner(
                modifier = Modifier.padding(
                    horizontal = (horizontalPadding - LocalLinkpointDensity.current.microSpacing).coerceAtLeast(0.dp),
                    vertical = LocalLinkpointDensity.current.compactSpacing,
                ),
                testTag = "people_radar_reconnecting_banner",
            )
        }
        val autoPilotStoppedMessage =
            stringResource(R.string.world_chat_status_autopilot_stopped)
        AutoPilotStatusBanner(
            autoPilot = autoPilot,
            onStop = { host.session.stopAutoPilot(autoPilotStoppedMessage) },
        )

        val inChatCount = if (isObjectMode) {
            displayedObjects.count { RadarAccessibility.isInChatRange(it.distanceMeters) }
        } else {
            displayedNearby.count {
                RadarAccessibility.isInChatRange(
                    RadarFilterSortLogic.avatarDistanceMeters(it, refPos.x, refPos.y),
                )
            }
        }
        val totalObjectCount = maxOf(nearbyObjects.size, displayedObjects.size)
        val censusText = if (isObjectMode) {
            if (hasActiveObjectFilter) {
                pluralStringResource(
                    R.plurals.radar_object_census_filtered,
                    totalObjectCount,
                    displayedObjects.size,
                    totalObjectCount,
                    inChatCount,
                )
            } else {
                pluralStringResource(R.plurals.radar_object_census, displayedObjects.size, displayedObjects.size, inChatCount)
            }
        } else {
            if (hasActiveAvatarFilter) {
                pluralStringResource(
                    R.plurals.radar_avatar_census_filtered,
                    nearby.size,
                    displayedNearby.size,
                    nearby.size,
                    inChatCount,
                )
            } else {
                pluralStringResource(R.plurals.radar_avatar_census, displayedNearby.size, displayedNearby.size, inChatCount)
            }
        }
        val headerDensity = LocalLinkpointLook.current.densityTokens
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding, vertical = if (isPortrait) 0.dp else LocalLinkpointDensity.current.microSpacing),
            verticalArrangement = Arrangement.spacedBy(
                if (isPortrait) headerDensity.microSpacing / 2 else headerDensity.listSpacing,
            ),
        ) {
            if (!isObjectMode && hideNearby) {
                Text(
                    text = stringResource(R.string.outfits_action_blocked_by_rlva),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("radar_nearby_restricted_notice"),
                )
            } else {
                Text(
                    text = censusText,
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.testTag("radar_census_header"),
                )
            }
            val searchEnabled = isObjectMode || (!hideNames && !hideNearby)
            val searchPlaceholder = when {
                isObjectMode -> stringResource(R.string.radar_search_objects_placeholder)
                hideNames || hideNearby -> stringResource(R.string.radar_search_avatars_hidden_placeholder)
                else -> stringResource(R.string.radar_search_avatars_placeholder)
            }
            ThemedSearchTextField(
                value = if (searchEnabled) searchQuery else "",
                onValueChange = { if (searchEnabled) onSearchQueryChange(it) },
                enabled = searchEnabled,
                singleLine = true,
                accessibilityLabel = stringResource(
                    if (isObjectMode) {
                        R.string.radar_search_objects_placeholder
                    } else {
                        R.string.radar_search_avatars_placeholder
                    },
                ),
                placeholder = {
                    Text(
                        text = searchPlaceholder,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = LinkpointIcons.Action.Search,
                        contentDescription = null,
                    )
                },
                trailingIcon = {
                    if (searchEnabled && searchQuery.isNotEmpty()) {
                        ThemedIconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.testTag("radar_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(UiComponentsR.string.radar_search_clear_cd),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("radar_search_input"),
            )
            val chipItems: List<@Composable () -> Unit> = if (isObjectMode) {
                val activeObjectSortLabel = when (effectiveObjectSort) {
                    RadarObjectSort.DISTANCE -> stringResource(R.string.radar_sort_distance)
                    RadarObjectSort.NAME -> stringResource(R.string.radar_sort_name)
                    RadarObjectSort.ALTITUDE -> stringResource(R.string.radar_sort_altitude)
                }
                listOf(
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.ALL,
                            onClick = { onObjectFilterChange(RadarObjectFilter.ALL) },
                            label = { Text(stringResource(R.string.radar_filter_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_all"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.CHAT_RANGE,
                            onClick = { onObjectFilterChange(RadarObjectFilter.CHAT_RANGE) },
                            label = { Text(stringResource(R.string.radar_filter_chat_range)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_chat"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.SCRIPTED,
                            onClick = { onObjectFilterChange(RadarObjectFilter.SCRIPTED) },
                            label = { Text(stringResource(R.string.radar_filter_scripted)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_scripted"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.LIGHTS,
                            onClick = { onObjectFilterChange(RadarObjectFilter.LIGHTS) },
                            label = { Text(stringResource(R.string.radar_filter_lights)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_lights"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = objectFilter == RadarObjectFilter.ATTACHMENTS,
                            onClick = { onObjectFilterChange(RadarObjectFilter.ATTACHMENTS) },
                            label = { Text(stringResource(FeatureWorldToolsR.string.radar_filter_attachments)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_object_filter_attachments"),
                        )
                    },
                    {
                        Box {
                            ThemedChip(
                                onClick = { sortMenuExpanded = true },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Sort,
                                        contentDescription = null,
                                    )
                                },
                                label = {
                                    Text(stringResource(R.string.radar_sort_chip_label, activeObjectSortLabel))
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("radar_sort_chip"),
                            )
                            ThemedDropdownMenu(
                                expanded = sortMenuExpanded,
                                onDismissRequest = { sortMenuExpanded = false },
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_distance)) },
                                    selected = effectiveObjectSort == RadarObjectSort.DISTANCE,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.DISTANCE) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.DISTANCE)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_distance"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_name)) },
                                    selected = effectiveObjectSort == RadarObjectSort.NAME,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.NAME) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.NAME)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_name"),
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text(stringResource(R.string.radar_sort_altitude)) },
                                    selected = effectiveObjectSort == RadarObjectSort.ALTITUDE,
                                    enabled = !hideLocation,
                                    trailingIcon = if (effectiveObjectSort == RadarObjectSort.ALTITUDE) {
                                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                                    } else {
                                        null
                                    },
                                    onClick = {
                                        onObjectSortChange(RadarObjectSort.ALTITUDE)
                                        sortMenuExpanded = false
                                    },
                                    modifier = Modifier.testTag("radar_sort_option_altitude"),
                                )
                            }
                        }
                    },
                )
            } else {
                val activeAvatarSortLabel = when (effectiveAvatarSort) {
                    RadarAvatarSort.DISTANCE -> stringResource(R.string.radar_sort_distance)
                    RadarAvatarSort.NAME -> stringResource(R.string.radar_sort_name)
                    RadarAvatarSort.ALTITUDE -> stringResource(R.string.radar_sort_altitude)
                    RadarAvatarSort.FRIENDS_FIRST -> stringResource(R.string.radar_sort_friends_first)
                    RadarAvatarSort.AGE -> stringResource(R.string.radar_sort_age)
                    RadarAvatarSort.TIME_IN_REGION -> stringResource(R.string.radar_sort_time_in_region)
                    RadarAvatarSort.COMPLEXITY -> stringResource(R.string.radar_sort_complexity)
                }
                val baseAvatarChips: List<@Composable () -> Unit> = listOf(
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.ALL,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.ALL) },
                            label = { Text(stringResource(R.string.radar_filter_all)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_all"),
                        )
                    },
                    {
                        RadarWatchlistFilterChip(
                            nearbyWatchlistCount = nearbyWatchlistCount,
                            hideNames = hideNames,
                            selected = effectiveAvatarFilter == RadarAvatarFilter.WATCHLIST,
                            onToggle = {
                                onAvatarFilterChange(
                                    if (effectiveAvatarFilter == RadarAvatarFilter.WATCHLIST) {
                                        RadarAvatarFilter.ALL
                                    } else {
                                        RadarAvatarFilter.WATCHLIST
                                    },
                                )
                            },
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.CHAT_RANGE,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.CHAT_RANGE) },
                            label = { Text(stringResource(R.string.radar_filter_chat_range)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_chat"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.FRIENDS,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.FRIENDS) },
                            label = { Text(stringResource(R.string.radar_filter_friends)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_friends"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.SAME_ALTITUDE,
                            enabled = !hideLocation,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.SAME_ALTITUDE) },
                            label = { Text(stringResource(R.string.radar_filter_same_altitude)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_same_altitude"),
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.HEAVY,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.HEAVY) },
                            label = { Text(stringResource(R.string.radar_filter_heavy)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_heavy"),
                        )
                    },
                    {
                        RadarAvatarSortDropdown(
                            effectiveAvatarSort = effectiveAvatarSort,
                            activeAvatarSortLabel = activeAvatarSortLabel,
                            sortMenuExpanded = sortMenuExpanded,
                            hideNames = hideNames,
                            hideLocation = hideLocation,
                            onSortMenuExpandedChange = { sortMenuExpanded = it },
                            onAvatarSortChange = onAvatarSortChange,
                        )
                    },
                    {
                        ThemedChip(
                            selected = effectiveAvatarFilter == RadarAvatarFilter.SAME_PARCEL,
                            enabled = !hideLocation,
                            onClick = { onAvatarFilterChange(RadarAvatarFilter.SAME_PARCEL) },
                            label = { Text(stringResource(R.string.radar_filter_same_parcel)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_filter_same_parcel"),
                        )
                    },
                )
                val ageAlertIndicatorChip: List<@Composable () -> Unit> = if (youngAvatarAlertEnabled && !hideNames) {
                    listOf {
                        val indicatorCs = MaterialTheme.colorScheme
                        ThemedChip(
                            label = stringResource(R.string.radar_age_alert_indicator, youngAvatarAlertMaxDays),
                            icon = LinkpointIcons.Status.Warning,
                            checked = true,
                            accent = indicatorCs.error,
                            // ui-audio-quiet: opening radar alerts sheet emits modal transition audio
                            playInteractionSound = false,
                            onClick = { showAlertsSheet = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_age_alert_indicator"),
                        )
                    }
                } else {
                    emptyList()
                }
                baseAvatarChips + ageAlertIndicatorChip + listOf(
                    { EventHostDeckRadarChip(host = host, onOpen = { showEventHostDeckSheet = true }) },
                    {
                        ThemedChip(
                            label = stringResource(R.string.radar_alerts_chip_label),
                            icon = LinkpointIcons.Comms.Notifications,
                            checked = radarAlertsActive,
                            // ui-audio-quiet: opening radar alerts sheet emits modal transition audio
                            playInteractionSound = false,
                            onClick = { showAlertsSheet = true },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_alerts_chip"),
                        )
                    },
                    { RadarBouncerModeChip(uiState = uiState) },
                    { RadarConferenceSelectChip(uiState = uiState) },
                    {
                        ThemedChip(
                            selected = freezeOrder,
                            onClick = { onFreezeOrderChange(!freezeOrder) },
                            label = { Text(stringResource(R.string.social_radar_freeze_order)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_toggle_freeze_order"),
                        )
                    },
                )
            }
            val activeFilterCount = countActiveRadarFilters(
                isObjectMode = isObjectMode,
                effectiveAvatarFilter = effectiveAvatarFilter,
                effectiveAvatarSort = effectiveAvatarSort,
                objectFilter = objectFilter,
                effectiveObjectSort = effectiveObjectSort,
                radarAlertsActive = radarAlertsActive,
                conferenceSelectMode = conferenceSelectMode,
                freezeOrder = freezeOrder,
                bouncerMode = bouncerMode,
            )
            ThemedAccordionSection(
                title = stringResource(R.string.radar_filters_and_utilities),
                expanded = filterChipsExpanded,
                onToggle = onToggleFilterChips,
                activeCount = activeFilterCount,
                hasActiveOverride = activeFilterCount > 0,
                activeBadgeTestTag = "radar_filter_active_badge",
                isHeading = false,
                modifier = Modifier.testTag("radar_filter_toggle"),
            ) {
                if (isPortrait) {
                    LazyRow(
                        state = remember { LazyListState() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("radar_filter_chip_strip"),
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(chipItems.size) { index ->
                            chipItems[index]()
                        }
                    }
                } else {
                    ThemedFlowActionRow(
                        modifier = Modifier.testTag("radar_filter_chip_strip"),
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 4.dp,
                    ) {
                        chipItems.forEach { it() }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarModerationConfirmDialogs(
    host: ViewerHost,
    uiState: RadarUiState,
    parcelBannedList: List<app.linkpoint.core.model.ParcelAccessEntry>,
    isConnected: Boolean,
) {
    with(uiState) {
        pendingParcelBanTarget?.let { target ->
            ParcelBanDurationDialog(
                residentName = target.displayName,
                onDismiss = { pendingParcelBanTarget = null },
                onConfirm = { expiryEpochSeconds ->
                    pendingParcelBanTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val updated = upsertParcelBanEntry(
                            existing = parcelBannedList,
                            agentId = target.agentId,
                            expiryEpochSeconds = expiryEpochSeconds,
                            name = target.entryName,
                        )
                        val _ = host.session.updateParcelAccessList(
                            isBanList = true,
                            entries = updated,
                        )
                    }
                },
            )
        }
        confirmEstateBanTarget?.let { (targetId, targetName) ->
            ConfirmDestructiveDialog(
                title = stringResource(R.string.radar_estate_ban_confirm_title),
                message = stringResource(R.string.radar_estate_ban_confirm_message, LocaleFormatters.isolateBidi(targetName)),
                confirmLabel = stringResource(R.string.radar_action_estate_ban),
                confirmTestTag = "radar_estate_ban_confirm_btn",
                dismissTestTag = "radar_estate_ban_dismiss_btn",
                onDismiss = { confirmEstateBanTarget = null },
                onConfirm = {
                    confirmEstateBanTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        host.session.updateEstateAccess(
                            flags = EstateAccessDeltaFlags.BANNED_AGENT_ADD,
                            targetId = targetId,
                        )
                    }
                },
            )
        }
        confirmFreezeTarget?.let { (targetId, targetName) ->
            ParcelFreezeConfirmDialog(
                residentName = targetName,
                isConnected = isConnected,
                testTagPrefix = "radar_freeze",
                onFreeze = {
                    confirmFreezeTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.freezeParcelUser(targetId, unfreeze = false)
                    }
                },
                onUnfreeze = {
                    confirmFreezeTarget = null
                    val _ = runConnectedSessionAction(host.session) {
                        val _ = host.session.freezeParcelUser(targetId, unfreeze = true)
                    }
                },
                onDismiss = { confirmFreezeTarget = null },
            )
        }
    }
}

@Composable
private fun RadarConferenceSelectChip(
    uiState: RadarUiState,
) {
    with(uiState) {
        ThemedChip(
            label = stringResource(
                if (conferenceSelectMode) R.string.social_conference_cancel else R.string.social_conference_select,
            ),
            icon = LinkpointIcons.Avatar.NearbyGroup,
            checked = conferenceSelectMode,
            onClick = {
                conferenceSelectMode = !conferenceSelectMode
                selectedConferenceIds = emptySet()
                if (conferenceSelectMode) {
                    bouncerMode = false
                    selectedBouncerIds = emptySet()
                    pendingBouncerAction = null
                    selectedAvatarId = null
                    moderationAvatarId = null
                }
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("radar_conference_select_toggle"),
        )
    }
}
