package app.linkpoint.viewer.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.PrivacyShieldState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal data class AreaSearchStrings(
    val disconnectedMsg: String,
    val teleportBlockedRlvaMessage: String,
    val teleportDisconnectedMessage: String,
    val teleportFailedMessage: String,
    val residentFallbackLabel: String,
    val sitBlockedRlvaMessage: String,
    val standBlockedRlvaMessage: String,
)

internal class AreaSearchPanelState(
    val host: ViewerHost,
    val resolvedActions: AreaSearchActionCallbacks,
    val listState: LazyListState,
    editStudioLocalIdsState: MutableState<List<Long>?>,
    queryTextState: MutableState<String>,
    includeObjectsState: MutableState<Boolean>,
    includeAvatarsState: MutableState<Boolean>,
    onlyScriptedState: MutableState<Boolean>,
    onlyHoverTextState: MutableState<Boolean>,
    onlyLightsState: MutableState<Boolean>,
    filterDraftState: MutableState<AreaSearchFilterDraft>,
    selectModeState: MutableState<Boolean>,
    selectedRangeState: MutableState<AreaSearchRange>,
    freezeOrderState: MutableState<Boolean>,
) {
    var editStudioLocalIds by editStudioLocalIdsState
    var queryText by queryTextState
    var includeObjects by includeObjectsState
    var includeAvatars by includeAvatarsState
    var onlyScripted by onlyScriptedState
    var onlyHoverText by onlyHoverTextState
    var onlyLights by onlyLightsState
    var filterDraft by filterDraftState
    var selectMode by selectModeState
    var selectedRange by selectedRangeState
    var freezeOrder by freezeOrderState

    var resolvingCount by mutableIntStateOf(0)
    var hydratingCreatorCount by mutableIntStateOf(0)
    var sitStandStatus by mutableStateOf<String?>(null)
    var bulkActionStatus by mutableStateOf<String?>(null)
    var teleportStatus by mutableStateOf<String?>(null)
    var detailsHit by mutableStateOf<PickHit?>(null)
    var pendingBulkAction by mutableStateOf<PendingAreaSearchBulkAction?>(null)
    var showFilterSheet by mutableStateOf(false)
    var selectedLocalIds by mutableStateOf<Set<Long>>(emptySet())
    var listHasFocus by mutableStateOf(false)
    var observedSceneVersion by mutableLongStateOf(host.session.scene.version)
    var sceneVersionTick by mutableIntStateOf(0)
    val requestedCreatorLocalIds: MutableSet<Long> = mutableSetOf()

    internal lateinit var strings: AreaSearchStrings

    fun resetStructuredFilters() {
        filterDraft = AreaSearchFilterDraft()
    }

    fun resetAllSearchFilters() {
        queryText = ""
        includeObjects = true
        includeAvatars = true
        onlyScripted = false
        onlyHoverText = false
        onlyLights = false
        selectedRange = AreaSearchRange.REGION
        resetStructuredFilters()
    }

    fun resetSheetFilters() {
        includeObjects = true
        includeAvatars = true
        onlyHoverText = false
        onlyLights = false
        freezeOrder = false
        selectedRange = AreaSearchRange.REGION
        resetStructuredFilters()
    }

    fun performLocalTeleport(targetPos: Vec3) {
        val session = host.session
        val ok = session.teleportLocal(targetPos.x, targetPos.y, targetPos.z)
        teleportStatus = if (ok) {
            null
        } else {
            when (
                resolveAreaSearchTeleportFailureReason(
                    isConnected = session.state.value == ConnectionState.CONNECTED,
                    canTeleportLocation = session.rlva.canTeleportLocation(),
                )
            ) {
                AreaSearchTeleportFailure.DISCONNECTED -> strings.teleportDisconnectedMessage
                AreaSearchTeleportFailure.RLVA_RESTRICTED -> strings.teleportBlockedRlvaMessage
                AreaSearchTeleportFailure.UNAVAILABLE -> strings.teleportFailedMessage
            }
        }
    }
}

internal data class AreaSearchPanelSnapshot(
    val state: AreaSearchPanelState,
    val strings: AreaSearchStrings,
    val activeBeacon: WorldBeacon?,
    val isConnected: Boolean,
    val isSeated: Boolean,
    val canShowNearby: Boolean,
    val commerceRlva: WorldCommerceRlvaUiState,
    val canShowNames: Boolean,
    val canShowLocation: Boolean,
    val canShowWorldHoverText: Boolean,
    val showInlineInspect: Boolean,
    val effectiveIncludeAvatars: Boolean,
    val activeFilterCount: Int,
    val displayedResults: List<AreaSearchItem>,
    val visibleResults: List<AreaSearchItem>,
    val selectableDisplayedItems: List<AreaSearchItem>,
    val selectedItems: List<AreaSearchItem>,
    val seatedObjectLocalId: Long?,
    val panelTitle: String,
    val panelSubtitle: String,
)

internal data class AreaSearchQueryInputs(
    val activeBeacon: WorldBeacon?,
    val isConnected: Boolean,
    val groups: List<GroupInfo>,
    val isSeated: Boolean,
    val privacyShield: PrivacyShieldState,
    val rlvaEnabled: Boolean,
    val rlvaRestrictions: List<RlvaRestriction>,
    val canShowNearby: Boolean,
    val commerceRlva: WorldCommerceRlvaUiState,
    val canShowNames: Boolean,
    val canShowLocation: Boolean,
    val canShowWorldHoverText: Boolean,
    val customMaxDistanceMeters: Float?,
    val effectiveIncludeAvatars: Boolean,
    val activeQuery: AreaSearchQuery,
    val activeFilterCount: Int,
)

@Composable
internal fun rememberAreaSearchPanelState(
    host: ViewerHost,
    resolvedActions: AreaSearchActionCallbacks,
): AreaSearchPanelState {
    val session = host.session
    val editStudioLocalIdsState = rememberSaveable(stateSaver = NullableLongListSaver) {
        mutableStateOf<List<Long>?>(null)
    }
    val queryTextState = rememberSaveable { mutableStateOf("") }
    val includeObjectsState = rememberSaveable { mutableStateOf(true) }
    val includeAvatarsState = rememberSaveable { mutableStateOf(true) }
    val onlyScriptedState = rememberSaveable { mutableStateOf(false) }
    val onlyHoverTextState = rememberSaveable { mutableStateOf(false) }
    val onlyLightsState = rememberSaveable { mutableStateOf(false) }
    val filterDraftState = rememberSaveable(stateSaver = AreaSearchFilterDraft.Saver) {
        mutableStateOf(AreaSearchFilterDraft())
    }
    val selectModeState = rememberSaveable { mutableStateOf(false) }
    val selectedRangeState = rememberSaveable { mutableStateOf(AreaSearchRange.REGION) }
    val freezeOrderState = rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val state = remember(host, resolvedActions, listState) {
        AreaSearchPanelState(
            host = host,
            resolvedActions = resolvedActions,
            listState = listState,
            editStudioLocalIdsState = editStudioLocalIdsState,
            queryTextState = queryTextState,
            includeObjectsState = includeObjectsState,
            includeAvatarsState = includeAvatarsState,
            onlyScriptedState = onlyScriptedState,
            onlyHoverTextState = onlyHoverTextState,
            onlyLightsState = onlyLightsState,
            filterDraftState = filterDraftState,
            selectModeState = selectModeState,
            selectedRangeState = selectedRangeState,
            freezeOrderState = freezeOrderState,
        )
    }

    val strings = AreaSearchStrings(
        disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable),
        teleportBlockedRlvaMessage = stringResource(FeatureWorldToolsR.string.world_area_search_teleport_blocked_rlva),
        teleportDisconnectedMessage = stringResource(FeatureWorldToolsR.string.world_area_search_teleport_disconnected),
        teleportFailedMessage = stringResource(FeatureWorldToolsR.string.world_area_search_teleport_failed),
        residentFallbackLabel = stringResource(UiComponentsR.string.notif_fallback_resident),
        sitBlockedRlvaMessage = stringResource(FeatureWorldToolsR.string.world_action_sit_blocked_rlva),
        standBlockedRlvaMessage = stringResource(FeatureWorldToolsR.string.world_action_stand_blocked_rlva),
    )
    state.strings = strings

    // Prefetch missing object names so rows resolve from placeholders to real names.
    LaunchedEffect(Unit) {
        try {
            val _ = session.prefetchMissingObjectNames { remaining -> state.resolvingCount = remaining }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep Area Search usable if prefetch fails transiently.
        }
        state.resolvingCount = 0
    }

    return state
}

@Composable
internal fun rememberAreaSearchQueryInputs(
    host: ViewerHost,
    state: AreaSearchPanelState,
    hasCustomActionCallbacks: Boolean,
    debouncedQueryText: String,
): AreaSearchQueryInputs {
    val session = host.session
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = if (hasCustomActionCallbacks) {
        state.resolvedActions.isConnected()
    } else {
        sessionState == ConnectionState.CONNECTED
    }
    val groups by session.groups.collectAsStateWithLifecycle()
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val canShowNearby by host.canShowNearby.collectAsStateWithLifecycle()
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val canShowNames = remember(privacyShield.isActive, rlvaEnabled, rlvaRestrictions) {
        !privacyShield.isActive && (!rlvaEnabled || session.rlva.canShowNames())
    }
    val canShowLocation = remember(privacyShield.isActive, rlvaEnabled, rlvaRestrictions) {
        !privacyShield.effectiveHideLocation(rlvaEnabled && !session.rlva.canShowLocation())
    }
    val canShowWorldHoverText = remember(privacyShield.isActive, rlvaEnabled, rlvaRestrictions) {
        !privacyShield.isActive && (!rlvaEnabled || session.rlva.canShowHoverTextWorld())
    }
    val customMinDistanceMeters = parseOptionalDistanceMeters(state.filterDraft.minDistanceText)
    val customMaxDistanceMeters = parseOptionalDistanceMeters(state.filterDraft.maxDistanceText)
    val effectiveIncludeAvatars = state.includeAvatars && canShowNearby

    val activeQuery = remember(
        debouncedQueryText,
        state.includeObjects,
        effectiveIncludeAvatars,
        state.onlyScripted,
        state.onlyHoverText,
        state.onlyLights,
        state.selectedRange,
        state.filterDraft,
        customMinDistanceMeters,
        customMaxDistanceMeters,
        canShowNames,
        canShowLocation,
        canShowWorldHoverText,
    ) {
        AreaSearchQuery(
            text = debouncedQueryText,
            includeObjects = state.includeObjects,
            includeAvatars = effectiveIncludeAvatars,
            onlyScripted = state.onlyScripted,
            onlyWithHoverText = canShowWorldHoverText && state.onlyHoverText,
            onlyLights = state.onlyLights,
            onlyAttachments = state.filterDraft.onlyAttachments,
            onlyPhysical = state.filterDraft.onlyPhysical,
            onlyTemporary = state.filterDraft.onlyTemporary,
            onlyPhantom = state.filterDraft.onlyPhantom,
            onlyLocked = state.filterDraft.onlyLocked,
            clickActionFilter = state.filterDraft.clickActionFilter,
            minDistanceMeters = if (canShowLocation) customMinDistanceMeters ?: 0f else 0f,
            maxDistanceMeters = if (canShowLocation) customMaxDistanceMeters ?: state.selectedRange.maxDistanceMeters else Float.POSITIVE_INFINITY,
            excludePhysical = state.filterDraft.excludePhysical,
            excludeTemporary = state.filterDraft.excludeTemporary,
            excludeAttachments = state.filterDraft.excludeAttachments,
            sortByDistance = canShowLocation && state.filterDraft.sortByDistance,
            descriptionQuery = state.filterDraft.descriptionQuery,
            ownerQuery = if (canShowNames) state.filterDraft.ownerQuery else "",
            creatorQuery = if (canShowNames) state.filterDraft.creatorQuery else "",
            groupQuery = state.filterDraft.groupQuery,
            onlyMine = state.filterDraft.onlyMine,
            requireCopy = state.filterDraft.requireCopy,
            requireModify = state.filterDraft.requireModify,
            requireTransfer = state.filterDraft.requireTransfer,
            onlyForSale = state.filterDraft.onlyForSale,
            minSalePrice = parseOptionalSalePrice(state.filterDraft.minSalePriceText),
            maxSalePrice = parseOptionalSalePrice(state.filterDraft.maxSalePriceText),
        )
    }
    val activeFilterCount = activeQuery.activeStructuredFilterCount() -
        if (canShowLocation && customMaxDistanceMeters == null && state.selectedRange.maxDistanceMeters.isFinite()) 1 else 0

    return AreaSearchQueryInputs(
        activeBeacon = activeBeacon,
        isConnected = isConnected,
        groups = groups,
        isSeated = isSeated,
        privacyShield = privacyShield,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
        canShowNearby = canShowNearby,
        commerceRlva = commerceRlva,
        canShowNames = canShowNames,
        canShowLocation = canShowLocation,
        canShowWorldHoverText = canShowWorldHoverText,
        customMaxDistanceMeters = customMaxDistanceMeters,
        effectiveIncludeAvatars = effectiveIncludeAvatars,
        activeQuery = activeQuery,
        activeFilterCount = activeFilterCount,
    )
}

@Composable
internal fun rememberAreaSearchPanelSnapshot(
    host: ViewerHost,
    state: AreaSearchPanelState,
    inputs: AreaSearchQueryInputs,
    showInlineInspect: Boolean,
    refPos: Vec3,
    structuralRevision: Long,
    debouncedKnownNames: Map<UUID, String>,
    debouncedObjectProperties: Map<UUID, ObjectInspectInfo>,
    results: List<AreaSearchItem>,
): AreaSearchPanelSnapshot {
    val session = host.session
    val resolvedActions = state.resolvedActions
    val strings = state.strings
    val isConnected = inputs.isConnected
    val canShowNames = inputs.canShowNames
    val canShowLocation = inputs.canShowLocation

    // Hydrate full ObjectProperties (which includes creatorId) in bounded batches when creatorQuery is active.
    LaunchedEffect(state.filterDraft.creatorQuery, state.filterDraft.onlyAttachments, structuralRevision, isConnected, canShowNames) {
        if (!canShowNames || state.filterDraft.creatorQuery.isBlank() || !isConnected) {
            state.hydratingCreatorCount = 0
            return@LaunchedEffect
        }
        val alreadyRequestedSnapshot = state.requestedCreatorLocalIds.toSet()
        val candidates = withContext(Dispatchers.Default) {
            collectCreatorHydrationCandidates(
                scene = session.scene,
                referencePos = refPos,
                onlyAttachments = state.filterDraft.onlyAttachments,
                inspectLookup = { localId, fullId ->
                    resolvedActions.inspectLookupOverride?.invoke(localId, fullId)
                        ?: session.objectPropertiesFor(localId, fullId)
                },
                alreadyRequested = alreadyRequestedSnapshot,
                maxCount = AREA_SEARCH_CREATOR_HYDRATION_MAX,
            )
        }
        if (candidates.isEmpty()) {
            state.hydratingCreatorCount = 0
            return@LaunchedEffect
        }
        var remaining = candidates.size
        state.hydratingCreatorCount = remaining
        try {
            val batches = candidates.chunked(AREA_SEARCH_CREATOR_HYDRATION_BATCH_SIZE)
            for ((index, batch) in batches.withIndex()) {
                for ((localId, fullId) in batch) {
                    val _ = state.requestedCreatorLocalIds.add(localId)
                    resolvedActions.onRequestObjectProperties(localId, fullId, true)
                    remaining--
                }
                state.hydratingCreatorCount = remaining.coerceAtLeast(0)
                if (index < batches.lastIndex) {
                    delay(AREA_SEARCH_CREATOR_HYDRATION_BATCH_DELAY_MS)
                }
            }
        } finally {
            state.hydratingCreatorCount = 0
        }
    }

    // Request missing group names when filtering by group so group UUIDs resolve to names.
    LaunchedEffect(state.filterDraft.groupQuery, debouncedObjectProperties, isConnected) {
        if (state.filterDraft.groupQuery.isNotBlank() && isConnected) {
            val missingGroupIds = collectMissingGroupNameIds(
                objectProperties = debouncedObjectProperties,
                knownGroupNameLookup = session::knownGroupName,
            )
            if (missingGroupIds.isNotEmpty()) {
                session.requestGroupNames(missingGroupIds)
            }
        }
    }

    val isOrderFrozen = state.freezeOrder || state.listHasFocus || state.listState.isScrollInProgress
    val displayedResults = rememberFrozenOrderList(
        items = results,
        frozen = isOrderFrozen,
        keySelector = { it.localId },
    )
    val visibleResults = remember(displayedResults) { displayedResults.take(150) }

    // Automatically prune selection when objects leave SceneStore or disappear from visible filtered results.
    LaunchedEffect(visibleResults, structuralRevision, session.selfId) {
        val pruned = pruneSelectedAreaSearchIds(
            selectedLocalIds = state.selectedLocalIds,
            displayedResults = visibleResults,
            scene = session.scene,
            selfId = session.selfId,
        )
        if (pruned != state.selectedLocalIds) {
            state.selectedLocalIds = pruned
        }
    }

    val selectableDisplayedItems = remember(visibleResults, session.selfId) {
        filterActionableAreaSearchTargets(visibleResults, session.selfId)
    }
    val selectedItems = remember(selectableDisplayedItems, state.selectedLocalIds) {
        selectableDisplayedItems.filter { it.localId in state.selectedLocalIds }
    }
    val seatedObjectLocalId = remember(inputs.isSeated, structuralRevision, state.sceneVersionTick, results) {
        resolveSeatedObjectLocalId(session.scene, session.selfId, inputs.isSeated)
    }

    val effectiveCapMeters = if (canShowLocation) {
        inputs.customMaxDistanceMeters?.roundToInt() ?: state.selectedRange.capMeters
    } else {
        null
    }
    val matchSummary = effectiveCapMeters?.let { cap ->
        pluralStringResource(FeatureWorldToolsR.plurals.world_area_search_matches_within, displayedResults.size, displayedResults.size, cap)
    } ?: pluralStringResource(FeatureWorldToolsR.plurals.world_area_search_matches_in_region, displayedResults.size, displayedResults.size)
    val totalPrims = remember(displayedResults) {
        displayedResults.sumOf { if (it.isAvatar) 0 else it.primCount }
    }
    val primSummary = pluralStringResource(FeatureWorldToolsR.plurals.world_area_search_prim_count, totalPrims, totalPrims)

    val panelTitle = stringResource(
        if (showInlineInspect) FeatureWorldToolsR.string.world_area_search_object_inspector_title else FeatureWorldToolsR.string.world_tools_more_area_search,
    )
    val panelSubtitle = if (showInlineInspect) {
        state.detailsHit?.let { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (hit.isAvatar && !canShowNames && targetId != session.selfId) {
                strings.residentFallbackLabel
            } else {
                resolveObjectDisplayName(
                    hit.obj,
                    session.objectPropertiesFor(hit.obj.localId, targetId),
                    debouncedKnownNames,
                )
            }
        } ?: stringResource(FeatureWorldToolsR.string.world_area_search_inspector_subtitle_empty)
    } else {
        listOfNotNull(
            matchSummary,
            primSummary,
            if (isOrderFrozen) stringResource(FeatureWorldToolsR.string.world_area_search_order_frozen) else null,
            inputs.activeBeacon?.let { stringResource(FeatureWorldToolsR.string.world_area_search_subtitle_beacon, it.label) },
        ).joinToString(" · ")
    }

    return AreaSearchPanelSnapshot(
        state = state,
        strings = strings,
        activeBeacon = inputs.activeBeacon,
        isConnected = isConnected,
        isSeated = inputs.isSeated,
        canShowNearby = inputs.canShowNearby,
        commerceRlva = inputs.commerceRlva,
        canShowNames = canShowNames,
        canShowLocation = canShowLocation,
        canShowWorldHoverText = inputs.canShowWorldHoverText,
        showInlineInspect = showInlineInspect,
        effectiveIncludeAvatars = inputs.effectiveIncludeAvatars,
        activeFilterCount = inputs.activeFilterCount,
        displayedResults = displayedResults,
        visibleResults = visibleResults,
        selectableDisplayedItems = selectableDisplayedItems,
        selectedItems = selectedItems,
        seatedObjectLocalId = seatedObjectLocalId,
        panelTitle = panelTitle,
        panelSubtitle = panelSubtitle,
    )
}
