package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventorySaleType
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StatePrimitivesDefaults
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.floor
import kotlin.math.roundToInt

internal const val AREA_SEARCH_DEBOUNCE_MS = 150L
internal const val AREA_SEARCH_FALLBACK_POLL_MS = 3_000L
internal const val AREA_SEARCH_CREATOR_HYDRATION_MAX = 48
internal const val AREA_SEARCH_CREATOR_HYDRATION_BATCH_SIZE = 6
internal const val AREA_SEARCH_CREATOR_HYDRATION_BATCH_DELAY_MS = 100L
internal val DEFAULT_AREA_SEARCH_REFERENCE_POS = Vec3(128f, 128f, 30f)

internal enum class AreaSearchBulkAction(
    @StringRes val labelRes: Int,
    val isDestructive: Boolean,
) {
    RETURN(R.string.world_confirm_return_action, true),
    DELETE(R.string.world_confirm_delete_action, true),
    TAKE(R.string.world_action_take_chip, false),
    BUY(R.string.world_build_studio_click_action_buy, false),
    BLACKLIST(R.string.world_area_search_bulk_action_blacklist, true),
    MUTE(R.string.group_mute_chip_label, false),
}

internal data class PendingAreaSearchBulkAction(
    val action: AreaSearchBulkAction,
    val targets: List<AreaSearchItem>,
)

/**
 * Action callbacks used by [AreaSearchPanel] for bulk object management and on-demand creator
 * metadata hydration. Defaults wire directly to [ViewerHost] and [app.linkpoint.core.ViewerSession].
 */
data class AreaSearchActionCallbacks(
    val isConnected: () -> Boolean,
    val onReturnObject: (Long) -> Unit,
    val onDeleteObject: (Long) -> Unit,
    val onTakeObject: (Long) -> Unit,
    val onBuyObject: suspend (AreaSearchItem) -> BuyObjectResult,
    val onBlacklistObject: (UUID, String) -> Boolean,
    val onMuteObject: (UUID, String) -> Unit,
    val onRequestObjectProperties: (Long, UUID?, Boolean) -> Unit,
    val inspectLookupOverride: ((Long, UUID?) -> ObjectInspectInfo?)? = null,
) {
    companion object {
        fun forHost(host: ViewerHost): AreaSearchActionCallbacks = AreaSearchActionCallbacks(
            isConnected = { host.session.state.value == ConnectionState.CONNECTED },
            onReturnObject = { localId -> host.session.returnObject(localId) },
            onDeleteObject = { localId -> host.session.deleteObject(localId) },
            onTakeObject = { localId -> host.session.takeObject(localId) },
            onBuyObject = { item ->
                host.session.buyObjectAsync(
                    localId = item.localId,
                    saleType = item.saleType,
                    salePrice = item.salePrice,
                    objectName = item.name,
                    objectId = item.fullId,
                )
            },
            onBlacklistObject = { id, name ->
                host.derenderPermanent(id = id, name = name, type = AssetBlacklistType.OBJECT)
            },
            onMuteObject = { id, name ->
                host.session.muteEntity(id = id, name = name, isObject = true)
            },
            onRequestObjectProperties = { localId, fullId, force ->
                host.session.requestObjectProperties(localId = localId, fullId = fullId, force = force)
            },
        )
    }
}

/** Parses an optional non-negative L$ sale price string; blank or invalid text returns `null`. */
internal fun parseOptionalSalePrice(input: String): Int? = input.trim().toIntOrNull()?.takeIf { it >= 0 }

/** Resolves a Second Life `LLSaleInfo::EForSale` code to a localized string resource for badges and dialogs. */
@StringRes
internal fun formatSaleTypeLabel(saleType: Int): Int = when (saleType) {
    InventorySaleType.ORIGINAL -> R.string.inventory_properties_sale_original
    InventorySaleType.COPY -> R.string.inventory_properties_sale_copy
    InventorySaleType.CONTENTS -> R.string.inventory_properties_sale_contents
    else -> R.string.inventory_properties_for_sale
}

/**
 * Filters out avatars and the local user's own avatar so bulk actions (Return, Delete, Take, Buy,
 * Blacklist, Mute) can never target a resident.
 */
internal fun filterActionableAreaSearchTargets(
    items: List<AreaSearchItem>,
    selfId: UUID?,
): List<AreaSearchItem> = items.filter { item ->
    !item.isAvatar && (selfId == null || item.fullId != selfId)
}

/**
 * Prunes [selectedLocalIds] so objects that left [scene] or disappeared from [displayedResults]
 * (as well as any avatar or local self avatar) are automatically removed from selection.
 */
internal fun pruneSelectedAreaSearchIds(
    selectedLocalIds: Set<Long>,
    displayedResults: List<AreaSearchItem>,
    scene: SceneStore,
    selfId: UUID?,
): Set<Long> {
    if (selectedLocalIds.isEmpty()) return emptySet()
    val validDisplayedIds = filterActionableAreaSearchTargets(displayedResults, selfId)
        .mapTo(HashSet()) { it.localId }
    return selectedLocalIds.filterTo(LinkedHashSet()) { localId ->
        if (localId !in validDisplayedIds) return@filterTo false
        val sceneObj = scene.get(localId) ?: return@filterTo false
        !sceneObj.isAvatar && (selfId == null || sceneObj.fullId != selfId)
    }
}

/**
 * Selects up to [maxCount] nearest non-avatar objects lacking `creatorId` metadata so `creatorQuery`
 * can hydrate full `ObjectProperties` in bounded batches without flooding the simulator.
 */
internal fun collectCreatorHydrationCandidates(
    scene: SceneStore,
    referencePos: Vec3,
    onlyAttachments: Boolean,
    inspectLookup: (Long, UUID?) -> ObjectInspectInfo?,
    alreadyRequested: Set<Long>,
    maxCount: Int = AREA_SEARCH_CREATOR_HYDRATION_MAX,
): List<Pair<Long, UUID?>> {
    if (maxCount <= 0) return emptyList()
    data class Candidate(val localId: Long, val fullId: UUID?, val distSq: Float)
    val candidates = ArrayList<Candidate>()
    scene.forEachObject { obj ->
        if (obj.isAvatar || obj.localId <= 0L || obj.localId in alreadyRequested) return@forEachObject
        val attachRoot = scene.attachmentRoot(obj)
        val isAttachment = attachRoot != null
        if (isAttachment && AttachmentPoint.isHud(attachRoot.attachmentPoint)) return@forEachObject
        if (onlyAttachments && !isAttachment) return@forEachObject
        if (!onlyAttachments && isAttachment) return@forEachObject
        if (obj.parentId != 0L && !isAttachment) return@forEachObject

        val existing = inspectLookup(obj.localId, obj.fullId)
        if (existing?.creatorId != null && existing.creatorId != Messages.NULL_UUID) return@forEachObject

        val wp = scene.worldTransform(obj)?.first ?: obj.position
        val dx = wp.x - referencePos.x
        val dy = wp.y - referencePos.y
        val dz = wp.z - referencePos.z
        candidates += Candidate(obj.localId, obj.fullId, dx * dx + dy * dy + dz * dz)
    }
    candidates.sortWith(compareBy<Candidate> { it.distSq }.thenBy { it.localId })
    return candidates.take(maxCount).map { it.localId to it.fullId }
}

internal enum class AreaSearchRange(
    val maxDistanceMeters: Float,
    val capMeters: Int?,
    val testTag: String,
) {
    REGION(Float.POSITIVE_INFINITY, null, "area_filter_range_region"),
    RANGE_256M(256f, 256, "area_filter_range_256m"),
    RANGE_512M(512f, 512, "area_filter_range_512m"),
}

internal enum class AreaSearchTeleportFailure {
    DISCONNECTED,
    RLVA_RESTRICTED,
    UNAVAILABLE,
}

/** Formats world coordinates as rounded integer `(x, y, z)` for Area Search result metadata. */
internal fun formatAreaSearchCoordinates(pos: Vec3): String {
    val x = if (pos.x.isFinite()) pos.x.roundToInt() else 0
    val y = if (pos.y.isFinite()) pos.y.roundToInt() else 0
    val z = if (pos.z.isFinite()) pos.z.roundToInt() else 0
    return "($x, $y, $z)"
}

/** Classifies why [app.linkpoint.core.ViewerSession.teleportLocal] returned `false` for status feedback. */
internal fun resolveAreaSearchTeleportFailureReason(
    isConnected: Boolean,
    canTeleportLocation: Boolean,
): AreaSearchTeleportFailure = when {
    !isConnected -> AreaSearchTeleportFailure.DISCONNECTED
    !canTeleportLocation -> AreaSearchTeleportFailure.RLVA_RESTRICTED
    else -> AreaSearchTeleportFailure.UNAVAILABLE
}

private fun normalizeZero(value: Float): Float = if (value == 0f) 0f else value

/** Quantizes a world position to a 1.0 m grid so sub-meter movement does not trigger recomposition or re-search. */
internal fun quantizePosition1m(pos: Vec3?): Vec3? = pos?.let {
    Vec3(
        x = normalizeZero(floor(it.x)),
        y = normalizeZero(floor(it.y)),
        z = normalizeZero(floor(it.z)),
    )
}

/** Emits 1.0 m quantized world positions, suppressing sub-meter jitter via [distinctUntilChanged]. */
internal fun Flow<Vec3?>.quantizedPosition1m(
    defaultPosition: Vec3 = DEFAULT_AREA_SEARCH_REFERENCE_POS,
): Flow<Vec3> = map { pos -> quantizePosition1m(pos) ?: defaultPosition }.distinctUntilChanged()

/** Collects [agentPositionFlow] quantized to a 1.0 m grid without recomposing on sub-meter updates. */
@Composable
internal fun rememberQuantizedAgentPosition(
    agentPositionFlow: StateFlow<Vec3?>,
    defaultPosition: Vec3 = DEFAULT_AREA_SEARCH_REFERENCE_POS,
): State<Vec3> {
    val initial = remember(agentPositionFlow, defaultPosition) {
        quantizePosition1m(agentPositionFlow.value) ?: defaultPosition
    }
    val quantizedFlow = remember(agentPositionFlow, defaultPosition) {
        agentPositionFlow.quantizedPosition1m(defaultPosition)
    }
    return quantizedFlow.collectAsState(initial = initial)
}

/**
 * Quantizes [pos] to a 0.25 m grid so RLVa reach UI gates re-evaluate when the avatar moves
 * across tight `@fartouch`/`@sittp` limits without recomposing on sub-decimeter idle jitter.
 */
internal fun quantizePositionQuarterMeter(pos: Vec3?): Vec3? = pos?.let {
    fun normalizeZero(v: Float): Float = if (v == 0f) 0f else v
    Vec3(
        x = normalizeZero(floor(it.x * 4f) / 4f),
        y = normalizeZero(floor(it.y * 4f) / 4f),
        z = normalizeZero(floor(it.z * 4f) / 4f),
    )
}

/** Collects [agentPositionFlow] quantized to 0.25 m cells for live RLVa sit/touch reach gating. */
@Composable
internal fun rememberRlvaReachAgentPosition(
    agentPositionFlow: StateFlow<Vec3?>,
): State<Vec3?> {
    val initial = remember(agentPositionFlow) {
        quantizePositionQuarterMeter(agentPositionFlow.value)
    }
    val quantizedFlow = remember(agentPositionFlow) {
        agentPositionFlow.map(::quantizePositionQuarterMeter).distinctUntilChanged()
    }
    return quantizedFlow.collectAsState(initial = initial)
}

/**
 * Debounces updates to [value] by [delayMillis] while publishing the initial value immediately
 * so first composition is not delayed.
 */
@Composable
internal fun <T> rememberDebouncedValue(
    value: T,
    delayMillis: Long = AREA_SEARCH_DEBOUNCE_MS,
): State<T> {
    val debounced = remember { mutableStateOf(value) }
    LaunchedEffect(value, delayMillis) {
        if (debounced.value != value) {
            delay(delayMillis)
            debounced.value = value
        }
    }
    return debounced
}

/**
 * Firestorm-style **Area Search** panel with live in-world 3D beacon toggling, focus camera,
 * and quick touch actions. Styled via [ThemedToolPanel] to match all 6 Layout Packs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaSearchPanel(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onFocusTarget: (CameraFocusTarget) -> Unit = { host.focusCameraTarget.value = it },
    onClose: (() -> Unit)? = null,
    onEditObjects: ((List<Long>) -> Unit)? = null,
    actionCallbacks: AreaSearchActionCallbacks? = null,
) {
    val session = host.session
    val resolvedActions = remember(host, actionCallbacks) {
        actionCallbacks ?: AreaSearchActionCallbacks.forHost(host)
    }
    val scope = rememberCoroutineScope()
    val resources = LocalContext.current.resources
    val activeBeacon by host.activeBeacon.collectAsState()
    val sessionState by session.state.collectAsState()
    val isConnected = if (actionCallbacks != null) {
        resolvedActions.isConnected()
    } else {
        sessionState == ConnectionState.CONNECTED
    }
    val knownNames by session.knownNames.collectAsState()
    val knownGroupNames by session.knownGroupNames.collectAsState()
    val objectPropertiesMap by session.objectProperties.collectAsState()
    val groups by session.groups.collectAsState()
    val isSeated by session.isSeated.collectAsState()
    val subViewSelections by host.subViews.activeSubViews.collectAsState()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OBJECTS] ?: "nearby"
    val showInlineInspect = onClose == null && activeSubView == "inspect"
    var resolvingCount by remember { mutableIntStateOf(0) }
    var hydratingCreatorCount by remember { mutableIntStateOf(0) }
    var sitStandStatus by remember { mutableStateOf<String?>(null) }
    var bulkActionStatus by remember { mutableStateOf<String?>(null) }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var teleportStatus by remember { mutableStateOf<String?>(null) }
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }
    var editStudioLocalIds by remember { mutableStateOf<List<Long>?>(null) }
    var pendingBulkAction by remember { mutableStateOf<PendingAreaSearchBulkAction?>(null) }
    val teleportLabel = stringResource(R.string.world_area_search_action_teleport)
    val teleportBlockedRlvaMessage = stringResource(R.string.world_area_search_teleport_blocked_rlva)
    val teleportDisconnectedMessage = stringResource(R.string.world_area_search_teleport_disconnected)
    val teleportFailedMessage = stringResource(R.string.world_area_search_teleport_failed)
    val residentFallbackLabel = stringResource(R.string.notif_fallback_resident)
    val sitBlockedRlvaMessage = stringResource(R.string.world_action_sit_blocked_rlva)
    val standBlockedRlvaMessage = stringResource(R.string.world_action_stand_blocked_rlva)
    val performLocalTeleport: (Vec3) -> Unit = { targetPos ->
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
                AreaSearchTeleportFailure.DISCONNECTED -> teleportDisconnectedMessage
                AreaSearchTeleportFailure.RLVA_RESTRICTED -> teleportBlockedRlvaMessage
                AreaSearchTeleportFailure.UNAVAILABLE -> teleportFailedMessage
            }
        }
    }

    // Prefetch missing object names so rows resolve from placeholders to real names.
    LaunchedEffect(Unit) {
        try {
            val _ = session.prefetchMissingObjectNames { remaining -> resolvingCount = remaining }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            // Keep Area Search usable if prefetch fails transiently.
        }
        resolvingCount = 0
    }
    val cs = MaterialTheme.colorScheme

    var queryText by rememberSaveable { mutableStateOf("") }
    var includeObjects by rememberSaveable { mutableStateOf(true) }
    var includeAvatars by rememberSaveable { mutableStateOf(true) }
    var onlyScripted by rememberSaveable { mutableStateOf(false) }
    var onlyHoverText by rememberSaveable { mutableStateOf(false) }
    var onlyLights by rememberSaveable { mutableStateOf(false) }
    var onlyAttachments by rememberSaveable { mutableStateOf(false) }
    var sortByDistance by rememberSaveable { mutableStateOf(true) }
    var onlyMine by rememberSaveable { mutableStateOf(false) }
    var descriptionQuery by rememberSaveable { mutableStateOf("") }
    var ownerQuery by rememberSaveable { mutableStateOf("") }
    var creatorQuery by rememberSaveable { mutableStateOf("") }
    var groupQuery by rememberSaveable { mutableStateOf("") }
    var requireCopy by rememberSaveable { mutableStateOf(false) }
    var requireModify by rememberSaveable { mutableStateOf(false) }
    var requireTransfer by rememberSaveable { mutableStateOf(false) }
    var onlyForSale by rememberSaveable { mutableStateOf(false) }
    var minSalePriceText by rememberSaveable { mutableStateOf("") }
    var maxSalePriceText by rememberSaveable { mutableStateOf("") }
    var showFilterSheet by remember { mutableStateOf(false) }
    val resetStructuredFilters: () -> Unit = {
        onlyMine = false
        onlyAttachments = false
        sortByDistance = true
        descriptionQuery = ""
        ownerQuery = ""
        creatorQuery = ""
        groupQuery = ""
        requireCopy = false
        requireModify = false
        requireTransfer = false
        onlyForSale = false
        minSalePriceText = ""
        maxSalePriceText = ""
    }

    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedLocalIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var selectedRange by rememberSaveable { mutableStateOf(AreaSearchRange.REGION) }
    var freezeOrder by rememberSaveable { mutableStateOf(false) }
    var listHasFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val refPos by rememberQuantizedAgentPosition(session.agentPosition)
    val structuralRevision by session.scene.structuralRevision.collectAsState()
    var observedSceneVersion by remember { mutableLongStateOf(session.scene.version) }
    var sceneVersionTick by remember { mutableIntStateOf(0) }
    val requestedCreatorLocalIds = remember { mutableSetOf<Long>() }

    // Slow fallback refresh while visible in search mode: only triggers re-search when scene.version advances
    // (for example, moving objects or avatars that do not bump structuralRevision).
    LaunchedEffect(showInlineInspect) {
        if (!showInlineInspect) {
            while (true) {
                delay(AREA_SEARCH_FALLBACK_POLL_MS)
                val currentVersion = session.scene.version
                if (currentVersion != observedSceneVersion) {
                    observedSceneVersion = currentVersion
                    sceneVersionTick++
                }
            }
        }
    }

    // Hydrate full ObjectProperties (which includes creatorId) in bounded batches when creatorQuery is active.
    LaunchedEffect(creatorQuery, onlyAttachments, structuralRevision, isConnected) {
        if (creatorQuery.isBlank() || !isConnected) {
            hydratingCreatorCount = 0
            return@LaunchedEffect
        }
        val alreadyRequestedSnapshot = requestedCreatorLocalIds.toSet()
        val candidates = withContext(Dispatchers.Default) {
            collectCreatorHydrationCandidates(
                scene = session.scene,
                referencePos = refPos,
                onlyAttachments = onlyAttachments,
                inspectLookup = { localId, fullId ->
                    resolvedActions.inspectLookupOverride?.invoke(localId, fullId)
                        ?: session.objectPropertiesFor(localId, fullId)
                },
                alreadyRequested = alreadyRequestedSnapshot,
                maxCount = AREA_SEARCH_CREATOR_HYDRATION_MAX,
            )
        }
        if (candidates.isEmpty()) {
            hydratingCreatorCount = 0
            return@LaunchedEffect
        }
        var remaining = candidates.size
        hydratingCreatorCount = remaining
        try {
            val batches = candidates.chunked(AREA_SEARCH_CREATOR_HYDRATION_BATCH_SIZE)
            for ((index, batch) in batches.withIndex()) {
                for ((localId, fullId) in batch) {
                    val _ = requestedCreatorLocalIds.add(localId)
                    resolvedActions.onRequestObjectProperties(localId, fullId, true)
                    remaining--
                }
                hydratingCreatorCount = remaining.coerceAtLeast(0)
                if (index < batches.lastIndex) {
                    delay(AREA_SEARCH_CREATOR_HYDRATION_BATCH_DELAY_MS)
                }
            }
        } finally {
            hydratingCreatorCount = 0
        }
    }

    // Request missing group names when filtering by group so group UUIDs resolve to names.
    LaunchedEffect(groupQuery, objectPropertiesMap, isConnected) {
        if (groupQuery.isNotBlank() && isConnected) {
            val missingGroupIds = objectPropertiesMap.values
                .mapNotNull { it.groupId }
                .filter { it != Messages.NULL_UUID && session.knownGroupName(it) == null }
                .distinct()
            if (missingGroupIds.isNotEmpty()) {
                session.requestGroupNames(missingGroupIds)
            }
        }
    }

    val debouncedQueryText by rememberDebouncedValue(queryText, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedKnownNames by rememberDebouncedValue(knownNames, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedKnownGroupNames by rememberDebouncedValue(knownGroupNames, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedObjectProperties by rememberDebouncedValue(objectPropertiesMap, AREA_SEARCH_DEBOUNCE_MS)

    val activeQuery = remember(
        debouncedQueryText,
        includeObjects,
        includeAvatars,
        onlyScripted,
        onlyHoverText,
        onlyLights,
        onlyAttachments,
        selectedRange,
        sortByDistance,
        descriptionQuery,
        ownerQuery,
        creatorQuery,
        groupQuery,
        onlyMine,
        requireCopy,
        requireModify,
        requireTransfer,
        onlyForSale,
        minSalePriceText,
        maxSalePriceText,
    ) {
        AreaSearchQuery(
            text = debouncedQueryText,
            includeObjects = includeObjects,
            includeAvatars = includeAvatars,
            onlyScripted = onlyScripted,
            onlyWithHoverText = onlyHoverText,
            onlyLights = onlyLights,
            onlyAttachments = onlyAttachments,
            maxDistanceMeters = selectedRange.maxDistanceMeters,
            sortByDistance = sortByDistance,
            descriptionQuery = descriptionQuery,
            ownerQuery = ownerQuery,
            creatorQuery = creatorQuery,
            groupQuery = groupQuery,
            onlyMine = onlyMine,
            requireCopy = requireCopy,
            requireModify = requireModify,
            requireTransfer = requireTransfer,
            onlyForSale = onlyForSale,
            minSalePrice = parseOptionalSalePrice(minSalePriceText),
            maxSalePrice = parseOptionalSalePrice(maxSalePriceText),
        )
    }
    val activeFilterCount = activeQuery.activeStructuredFilterCount()

    val results by produceState<List<AreaSearchItem>>(
        initialValue = emptyList(),
        keys = arrayOf(
            activeQuery,
            refPos,
            structuralRevision,
            sceneVersionTick,
            debouncedKnownNames,
            debouncedKnownGroupNames,
            debouncedObjectProperties,
            groups,
        ),
    ) {
        observedSceneVersion = session.scene.version
        value = withContext(Dispatchers.Default) {
            AreaSearchEngine.search(
                scene = session.scene,
                referencePos = refPos,
                query = activeQuery,
                nameLookup = { session.knownName(it) },
                inspectLookup = { localId, fullId ->
                    resolvedActions.inspectLookupOverride?.invoke(localId, fullId)
                        ?: (fullId?.let { debouncedObjectProperties[it] })
                        ?: session.objectPropertiesFor(localId, fullId)
                },
                groupNameLookup = { session.knownGroupName(it) },
                selfId = session.selfId,
            )
        }
    }

    val isOrderFrozen = freezeOrder || listHasFocus || listState.isScrollInProgress
    val displayedResults = rememberFrozenOrderList(
        items = results,
        frozen = isOrderFrozen,
        keySelector = { it.localId },
    )
    val visibleResults = remember(displayedResults) { displayedResults.take(150) }

    // Automatically prune selection when objects leave SceneStore or disappear from visible filtered results.
    LaunchedEffect(visibleResults, structuralRevision, session.selfId) {
        val pruned = pruneSelectedAreaSearchIds(
            selectedLocalIds = selectedLocalIds,
            displayedResults = visibleResults,
            scene = session.scene,
            selfId = session.selfId,
        )
        if (pruned != selectedLocalIds) {
            selectedLocalIds = pruned
        }
    }

    val selectableDisplayedItems = remember(visibleResults, session.selfId) {
        filterActionableAreaSearchTargets(visibleResults, session.selfId)
    }
    val selectedItems = remember(selectableDisplayedItems, selectedLocalIds) {
        selectableDisplayedItems.filter { it.localId in selectedLocalIds }
    }

    val seatedObjectLocalId = remember(isSeated, structuralRevision, sceneVersionTick, results) {
        resolveSeatedObjectLocalId(session.scene, session.selfId, isSeated)
    }

    val matchSummary = selectedRange.capMeters?.let { cap ->
        stringResource(R.string.world_area_search_matches_within, displayedResults.size, cap)
    } ?: stringResource(R.string.world_area_search_matches_in_region, displayedResults.size)

    val panelTitle = stringResource(
        if (showInlineInspect) R.string.world_area_search_object_inspector_title else R.string.world_tools_more_area_search,
    )
    val panelSubtitle = if (showInlineInspect) {
        detailsHit?.let { hit ->
            resolveObjectDisplayName(hit.obj, session.objectPropertiesFor(hit.obj.localId, hit.fullId ?: hit.obj.fullId), knownNames)
        } ?: stringResource(R.string.world_area_search_inspector_subtitle_empty)
    } else {
        listOfNotNull(
            matchSummary,
            if (isOrderFrozen) stringResource(R.string.world_area_search_order_frozen) else null,
            activeBeacon?.let { stringResource(R.string.world_area_search_subtitle_beacon, it.label) },
        ).joinToString(" · ")
    }

    ThemedToolPanel(
        title = panelTitle,
        subtitle = panelSubtitle,
        accentColor = cs.primary,
        onClose = onClose,
        fillHeight = true,
        modifier = modifier.testTag("area_search_panel"),
    ) {
        if (showInlineInspect) {
            val inspectHit = detailsHit
            if (inspectHit == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp)
                        .testTag("area_search_inspect_empty"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.world_area_search_empty_selection),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    val nearestObject = displayedResults.firstOrNull { !it.isAvatar }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemedButton(
                            onClick = { host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby") },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(R.string.world_area_search_browse_nearby))
                        }
                        if (nearestObject != null) {
                            ThemedButton(
                                onClick = {
                                    session.scene.get(nearestObject.localId)?.let { obj ->
                                        detailsHit = PickHit(
                                            obj = obj,
                                            distance = nearestObject.distanceMeters,
                                            worldPoint = nearestObject.worldPos,
                                            localPoint = Vec3.ZERO,
                                            faceIndex = 0,
                                            uv = Vec3.ZERO,
                                            isAvatar = false,
                                            fullId = nearestObject.fullId,
                                        )
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            ) {
                                Text(stringResource(R.string.world_area_search_inspect_nearest))
                            }
                        }
                    }
                }
            } else {
                val propsMap by session.objectProperties.collectAsState()
                val obj = inspectHit.obj
                val targetId = inspectHit.fullId ?: obj.fullId
                val liveObj = targetId?.let { session.scene.findByFullId(it) } ?: obj
                val mediaFace = SharedMediaLogic.resolveMediaFace(liveObj, inspectHit.faceIndex)
                val mediaImpl = if (targetId != null && mediaFace != null) {
                    session.mediaImplFor(targetId, mediaFace.faceIndex)
                } else {
                    null
                }
                val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
                val ownerId = props?.ownerId ?: obj.ownerId
                val creatorId = props?.creatorId
                LaunchedEffect(obj.localId, targetId) {
                    session.requestObjectProperties(obj.localId, targetId)
                }
                LaunchedEffect(ownerId, creatorId) {
                    if (ownerId != null) session.requestAgentName(ownerId)
                    if (creatorId != null) session.requestAgentName(creatorId)
                }
                val ownerName = resolveObjectOwnerName(obj, props, knownNames)
                val creatorName = creatorId?.let { id ->
                    if (id == Messages.NULL_UUID) "—" else knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
                } ?: "—"
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .testTag("area_search_inspect_panel"),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ObjectDetailsSummary(
                        hit = inspectHit,
                        props = props,
                        ownerName = ownerName,
                        creatorName = creatorName,
                        mediaFace = mediaFace,
                        mediaImpl = mediaImpl,
                    )
                    val inspectDisplayName = resolveObjectDisplayName(obj, props, knownNames)
                    val isInspectSelfAvatar = inspectHit.isAvatar && (inspectHit.fullId ?: obj.fullId) == session.selfId
                    teleportStatus?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("area_search_teleport_status"),
                        )
                    }
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedButton(
                            onClick = {
                                if (runConnectedSessionAction(session, disconnectedMsg, { sitStandStatus = it }) {
                                        val _ = session.touchObject(
                                            obj.localId,
                                            inspectHit.faceIndex,
                                            inspectHit.worldPoint,
                                            inspectHit.uv,
                                            inspectHit.st,
                                            inspectHit.normal,
                                            inspectHit.binormal,
                                        )
                                    }
                                ) {
                                    sitStandStatus = null
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("area_search_inspect_touch"),
                        ) {
                            Text(props?.touchName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_area_search_action_touch))
                        }
                        if (!isInspectSelfAvatar) {
                            ThemedButton(
                                onClick = { performLocalTeleport(inspectHit.worldPoint) },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics {
                                        contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                            teleportLabel,
                                            inspectDisplayName,
                                        )
                                    }
                                    .testTag("area_search_inspect_teleport"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text(teleportLabel)
                            }
                        }
                        ThemedButton(
                            onClick = {
                                onFocusTarget(
                                    CameraFocusTarget(
                                        fallbackPosition = inspectHit.worldPoint,
                                        localId = obj.localId,
                                        fullId = inspectHit.fullId ?: obj.fullId,
                                        displayName = inspectDisplayName,
                                    ),
                                )
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Text(stringResource(R.string.world_area_search_action_focus))
                        }
                        ThemedButton(
                            onClick = { host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby") },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(stringResource(R.string.world_area_search_back_to_nearby))
                        }
                    }
                    sitStandStatus?.let { status ->
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .onFocusChanged { focusState -> listHasFocus = focusState.hasFocus }
                    .testTag("area_search_results_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "area_search_query") {
                    AreaSearchQueryField(
                        queryText = queryText,
                        onQueryChange = { queryText = it },
                        host = host,
                    )
                }

                item(key = "area_search_filters") {
                    ThemedFlowActionRow(
                        horizontalSpacing = 6.dp,
                    ) {
                        ThemedChip(
                            selected = activeFilterCount > 0,
                            onClick = { showFilterSheet = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.FilterList,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text(stringResource(R.string.commerce_grid_search_filters))
                                    if (activeFilterCount > 0) {
                                        Surface(
                                            shape = MaterialTheme.shapes.small,
                                            color = cs.primary,
                                            modifier = Modifier.testTag("area_search_filter_badge"),
                                        ) {
                                            Text(
                                                text = activeFilterCount.toString(),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onPrimary,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                            )
                                        }
                                    }
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_search_filter_button"),
                        )
                        ThemedChip(
                            selected = selectMode,
                            onClick = {
                                selectMode = !selectMode
                                if (!selectMode) {
                                    selectedLocalIds = emptySet()
                                }
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Checklist,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            label = {
                                Text(
                                    stringResource(
                                        if (selectMode) R.string.world_world_ao_done else R.string.settings_parcel_bounds_select_mode,
                                    ),
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_search_select_toggle"),
                        )
                        ThemedChip(
                            selected = includeObjects,
                            onClick = { includeObjects = !includeObjects },
                            label = { Text(stringResource(R.string.world_area_search_objects)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_objects"),
                        )
                        ThemedChip(
                            selected = includeAvatars,
                            onClick = { includeAvatars = !includeAvatars },
                            label = { Text(stringResource(R.string.world_area_search_avatars)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_avatars"),
                        )
                        ThemedChip(
                            selected = onlyScripted,
                            onClick = { onlyScripted = !onlyScripted },
                            label = { Text(stringResource(R.string.world_area_search_scripted)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_scripted"),
                        )
                        ThemedChip(
                            selected = onlyHoverText,
                            onClick = { onlyHoverText = !onlyHoverText },
                            label = { Text(stringResource(R.string.world_area_search_hover_text)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_hover"),
                        )
                        ThemedChip(
                            selected = onlyLights,
                            onClick = { onlyLights = !onlyLights },
                            label = { Text(stringResource(R.string.world_area_search_lights)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_lights"),
                        )
                        ThemedChip(
                            selected = freezeOrder,
                            onClick = { freezeOrder = !freezeOrder },
                            label = { Text(stringResource(R.string.world_area_search_freeze_order)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_freeze_order"),
                        )
                        ThemedChip(
                            selected = selectedRange == AreaSearchRange.REGION,
                            onClick = { selectedRange = AreaSearchRange.REGION },
                            label = { Text(stringResource(R.string.world_area_search_range_region)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(AreaSearchRange.REGION.testTag),
                        )
                        ThemedChip(
                            selected = selectedRange == AreaSearchRange.RANGE_256M,
                            onClick = { selectedRange = AreaSearchRange.RANGE_256M },
                            label = { Text(stringResource(R.string.world_area_search_range_256m)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(AreaSearchRange.RANGE_256M.testTag),
                        )
                        ThemedChip(
                            selected = selectedRange == AreaSearchRange.RANGE_512M,
                            onClick = { selectedRange = AreaSearchRange.RANGE_512M },
                            label = { Text(stringResource(R.string.world_area_search_range_512m)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(AreaSearchRange.RANGE_512M.testTag),
                        )
                    }
                }

                if (selectMode) {
                    item(key = "area_search_selection_controls") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("area_search_selection_controls"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = pluralStringResource(
                                    R.plurals.world_area_search_selected_count,
                                    selectedItems.size,
                                    selectedItems.size,
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.primary,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("area_search_selected_count"),
                            )
                            ThemedButton(
                                onClick = {
                                    selectedLocalIds = selectableDisplayedItems.mapTo(LinkedHashSet()) { it.localId }
                                },
                                enabled = selectableDisplayedItems.isNotEmpty(),
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("area_search_select_all"),
                            ) {
                                Text(stringResource(R.string.inventory_multi_select_select_all))
                            }
                            ThemedButton(
                                onClick = { selectedLocalIds = emptySet() },
                                enabled = selectedLocalIds.isNotEmpty(),
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("area_search_clear_selection"),
                            ) {
                                Text(stringResource(R.string.world_build_studio_clear_selection))
                            }
                        }
                    }
                }

                if (activeBeacon != null) {
                    item(key = "area_search_beacon_banner") {
                        ThemedHudChip(
                            label = stringResource(R.string.world_area_search_clear_active_beacon, activeBeacon!!.label),
                            icon = Icons.Filled.Clear,
                            active = true,
                            accent = cs.tertiary,
                            onClick = { host.setActiveBeacon(null) },
                            modifier = Modifier.fillMaxWidth().testTag("area_search_clear_beacon"),
                        )
                    }
                }

                // Resolving object names status while region name replies arrive
                if (resolvingCount > 0) {
                    item(key = "area_search_resolving_banner") {
                        Text(
                            text = pluralStringResource(R.plurals.shell_area_search_resolving_names, resolvingCount, resolvingCount),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                }

                if (hydratingCreatorCount > 0) {
                    item(key = "area_search_creator_hydrating_banner") {
                        Text(
                            text = pluralStringResource(
                                R.plurals.world_area_search_hydrating_creator,
                                hydratingCreatorCount,
                                hydratingCreatorCount,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("area_search_creator_hydrating_status"),
                        )
                    }
                }

                bulkActionStatus?.let { status ->
                    item(key = "area_search_bulk_status_banner") {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("area_search_bulk_status"),
                        )
                    }
                }

                sitStandStatus?.let { status ->
                    item(key = "area_search_sit_stand_banner") {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            modifier = Modifier.linkpointPoliteStatus(),
                        )
                    }
                }

                teleportStatus?.let { status ->
                    item(key = "area_search_teleport_banner") {
                        Text(
                            text = status,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.error,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("area_search_teleport_status"),
                        )
                    }
                }

                if (displayedResults.isEmpty()) {
                    val hasActiveSearchOrFilters = queryText.isNotBlank() ||
                        activeFilterCount > 0 ||
                        !includeObjects ||
                        !includeAvatars ||
                        onlyScripted ||
                        onlyHoverText ||
                        onlyLights ||
                        selectedRange != AreaSearchRange.REGION
                    item(key = "area_search_empty") {
                        AreaSearchEmptyState(
                            isConnected = isConnected,
                            hasActiveSearchOrFilters = hasActiveSearchOrFilters,
                            onResetFilters = {
                                queryText = ""
                                includeObjects = true
                                includeAvatars = true
                                onlyScripted = false
                                onlyHoverText = false
                                onlyLights = false
                                selectedRange = AreaSearchRange.REGION
                                resetStructuredFilters()
                            },
                            onRefresh = { sceneVersionTick++ },
                        )
                    }
                } else {
                    items(visibleResults, key = { it.localId }) { item ->
                        val isSelfAvatar = item.isAvatar && item.fullId == session.selfId
                        val isSelectableObject = !item.isAvatar && !isSelfAvatar
                        val isSelected = isSelectableObject && item.localId in selectedLocalIds
                        val canPay = item.fullId != null && !isSelfAvatar
                        val sceneOwnerId = session.scene.get(item.localId)?.ownerId?.takeUnless { it == Messages.NULL_UUID }
                        val profileTarget = when {
                            item.isAvatar && item.fullId != null && item.fullId != Messages.NULL_UUID ->
                                item.fullId!! to item.name

                            !item.isAvatar && sceneOwnerId != null ->
                                sceneOwnerId to (item.ownerName ?: session.knownName(sceneOwnerId) ?: residentFallbackLabel)

                            else -> null
                        }
                        AreaSearchResultRow(
                            item = item,
                            isBeaconActive = activeBeacon?.localId == item.localId,
                            selectMode = selectMode,
                            isSelectable = isSelectableObject,
                            isSelected = isSelected,
                            onToggleSelect = if (isSelectableObject) {
                                {
                                    selectedLocalIds = if (item.localId in selectedLocalIds) {
                                        selectedLocalIds - item.localId
                                    } else {
                                        selectedLocalIds + item.localId
                                    }
                                }
                            } else {
                                null
                            },
                            onToggleBeacon = {
                                if (activeBeacon?.localId == item.localId) {
                                    host.setActiveBeacon(null)
                                } else {
                                    host.setActiveBeacon(WorldBeacon(item.name, item.worldPos, item.localId))
                                }
                            },
                            onFocus = {
                                onFocusTarget(
                                    CameraFocusTarget(
                                        fallbackPosition = item.worldPos,
                                        localId = item.localId,
                                        fullId = item.fullId,
                                        displayName = item.name,
                                    ),
                                )
                            },
                            onTeleport = if (!isSelfAvatar) {
                                { performLocalTeleport(item.worldPos) }
                            } else {
                                null
                            },
                            onTouch = {
                                if (runConnectedSessionAction(session, disconnectedMsg, { sitStandStatus = it }) {
                                        val _ = session.touchObject(item.localId, 0, item.worldPos, Vec3.ZERO, Vec3.ZERO)
                                    }
                                ) {
                                    sitStandStatus = null
                                }
                            },
                            onBuy = if (isSelectableObject && item.isForSale) {
                                {
                                    pendingBulkAction = PendingAreaSearchBulkAction(
                                        action = AreaSearchBulkAction.BUY,
                                        targets = listOf(item),
                                    )
                                }
                            } else {
                                null
                            },
                            buyEnabled = isConnected,
                            isSeatedOnItem = isSeated && seatedObjectLocalId != null && seatedObjectLocalId == item.localId,
                            onSit = {
                                item.fullId?.let { id ->
                                    val ok = session.sitOn(id)
                                    sitStandStatus = if (ok) null else sitBlockedRlvaMessage
                                }
                            },
                            onStand = {
                                val ok = session.standUp()
                                sitStandStatus = if (ok) null else standBlockedRlvaMessage
                            },
                            onInspect = {
                                session.scene.get(item.localId)?.let { obj ->
                                    detailsHit = PickHit(
                                        obj = obj,
                                        distance = item.distanceMeters,
                                        worldPoint = item.worldPos,
                                        localPoint = Vec3.ZERO,
                                        faceIndex = 0,
                                        uv = Vec3.ZERO,
                                        isAvatar = item.isAvatar,
                                        fullId = item.fullId,
                                    )
                                    if (onClose == null) {
                                        host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "inspect")
                                    }
                                }
                            },
                            onOpenProfile = profileTarget?.let { (pid, pname) ->
                                { host.openProfile(pid, pname) }
                            },
                            onPay = if (canPay) {
                                {
                                    val fid = item.fullId ?: return@AreaSearchResultRow
                                    val target = if (item.isAvatar) {
                                        PaymentTarget.Resident(fid, item.name)
                                    } else {
                                        PaymentTarget.InWorldObject(
                                            id = fid,
                                            name = item.name,
                                            localId = item.localId,
                                            ownerId = sceneOwnerId,
                                        )
                                    }
                                    host.openPaymentModal(target)
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
            }

            if (selectedItems.isNotEmpty()) {
                AreaSearchBulkActionBar(
                    selectedItems = selectedItems,
                    isConnected = isConnected,
                    onReturn = {
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.RETURN, selectedItems)
                    },
                    onDelete = {
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.DELETE, selectedItems)
                    },
                    onTake = {
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.TAKE, selectedItems)
                    },
                    onBuy = {
                        val single = selectedItems.singleOrNull()?.takeIf { it.isForSale } ?: return@AreaSearchBulkActionBar
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.BUY, listOf(single))
                    },
                    onEdit = {
                        val ids = selectedItems.map { it.localId }
                        if (onEditObjects != null) {
                            onEditObjects(ids)
                        } else {
                            editStudioLocalIds = ids
                        }
                    },
                    onBlacklist = {
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.BLACKLIST, selectedItems)
                    },
                    onMute = {
                        pendingBulkAction = PendingAreaSearchBulkAction(AreaSearchBulkAction.MUTE, selectedItems)
                    },
                )
            }
        }
    }

    if (showFilterSheet) {
        AreaSearchFilterSheet(
            host = host,
            initialOnlyMine = onlyMine,
            initialOnlyAttachments = onlyAttachments,
            initialSortByDistance = sortByDistance,
            initialDescriptionQuery = descriptionQuery,
            initialOwnerQuery = ownerQuery,
            initialCreatorQuery = creatorQuery,
            initialGroupQuery = groupQuery,
            initialRequireCopy = requireCopy,
            initialRequireModify = requireModify,
            initialRequireTransfer = requireTransfer,
            initialOnlyForSale = onlyForSale,
            initialMinSalePriceText = minSalePriceText,
            initialMaxSalePriceText = maxSalePriceText,
            onApply = { next ->
                onlyMine = next.onlyMine
                onlyAttachments = next.onlyAttachments
                sortByDistance = next.sortByDistance
                descriptionQuery = next.descriptionQuery
                ownerQuery = next.ownerQuery
                creatorQuery = next.creatorQuery
                groupQuery = next.groupQuery
                requireCopy = next.requireCopy
                requireModify = next.requireModify
                requireTransfer = next.requireTransfer
                onlyForSale = next.onlyForSale
                minSalePriceText = next.minSalePriceText
                maxSalePriceText = next.maxSalePriceText
                showFilterSheet = false
            },
            onReset = resetStructuredFilters,
            onDismiss = { showFilterSheet = false },
        )
    }

    pendingBulkAction?.let { pending ->
        AreaSearchBulkConfirmDialog(
            pending = pending,
            onConfirm = {
                val targets = filterActionableAreaSearchTargets(pending.targets, session.selfId)
                pendingBulkAction = null
                if (!resolvedActions.isConnected()) {
                    bulkActionStatus = disconnectedMsg
                    return@AreaSearchBulkConfirmDialog
                }
                if (targets.isEmpty()) return@AreaSearchBulkConfirmDialog
                fun executeConnectedPerTarget(
                    action: (AreaSearchItem) -> Boolean,
                ): Pair<Set<Long>, Boolean> {
                    val completedIds = mutableSetOf<Long>()
                    for (target in targets) {
                        if (!resolvedActions.isConnected()) {
                            return completedIds to true
                        }
                        try {
                            if (action(target)) {
                                val _ = completedIds.add(target.localId)
                            }
                        } catch (_: IllegalStateException) {
                            return completedIds to true
                        }
                    }
                    return completedIds to false
                }
                when (pending.action) {
                    AreaSearchBulkAction.RETURN -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onReturnObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            selectedLocalIds = selectedLocalIds - completedIds
                        }
                        bulkActionStatus = if (disconnected) {
                            disconnectedMsg
                        } else {
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_returned,
                                completedIds.size,
                                completedIds.size,
                            )
                        }
                    }

                    AreaSearchBulkAction.DELETE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onDeleteObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            selectedLocalIds = selectedLocalIds - completedIds
                        }
                        bulkActionStatus = if (disconnected) {
                            disconnectedMsg
                        } else {
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_deleted,
                                completedIds.size,
                                completedIds.size,
                            )
                        }
                    }

                    AreaSearchBulkAction.TAKE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onTakeObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            selectedLocalIds = selectedLocalIds - completedIds
                        }
                        bulkActionStatus = if (disconnected) {
                            disconnectedMsg
                        } else {
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_took,
                                completedIds.size,
                                completedIds.size,
                            )
                        }
                    }

                    AreaSearchBulkAction.BUY -> {
                        val item = targets.first()
                        val _ = scope.launch {
                            if (!resolvedActions.isConnected()) {
                                bulkActionStatus = disconnectedMsg
                                return@launch
                            }
                            bulkActionStatus = try {
                                when (val result = resolvedActions.onBuyObject(item)) {
                                    is BuyObjectResult.Sent -> resources.getString(
                                        R.string.commerce_area_search_bulk_status_purchased,
                                        item.name,
                                        LocaleFormatters.formatLinden(item.salePrice),
                                    )

                                    is BuyObjectResult.InsufficientBalance -> resources.getString(
                                        R.string.commerce_object_buy_insufficient_balance,
                                        LocaleFormatters.formatLinden(result.price),
                                        LocaleFormatters.formatLinden(result.balance),
                                    )

                                    is BuyObjectResult.InvalidSale -> result.reason

                                    BuyObjectResult.Disconnected -> disconnectedMsg
                                }
                            } catch (_: IllegalStateException) {
                                disconnectedMsg
                            }
                        }
                    }

                    AreaSearchBulkAction.BLACKLIST -> {
                        var count = 0
                        for (target in targets) {
                            val fid = target.fullId ?: continue
                            if (resolvedActions.onBlacklistObject(fid, target.name)) {
                                count++
                            }
                        }
                        selectedLocalIds = selectedLocalIds - targets.map { it.localId }.toSet()
                        bulkActionStatus = resources.getQuantityString(
                            R.plurals.world_area_search_bulk_status_blacklisted,
                            count,
                            count,
                        )
                    }

                    AreaSearchBulkAction.MUTE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            val fid = target.fullId ?: return@executeConnectedPerTarget false
                            resolvedActions.onMuteObject(fid, target.name)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            selectedLocalIds = selectedLocalIds - completedIds
                        }
                        bulkActionStatus = if (disconnected) {
                            disconnectedMsg
                        } else {
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_muted,
                                completedIds.size,
                                completedIds.size,
                            )
                        }
                    }
                }
            },
            onDismiss = { pendingBulkAction = null },
        )
    }

    editStudioLocalIds?.let { ids ->
        val primaryObj = ids.firstOrNull()?.let { session.scene.get(it) }
        ThemedBottomSheet(
            onDismissRequest = { editStudioLocalIds = null },
            paneTitleText = stringResource(R.string.world_area_search_build_studio_title),
            delegateHeaderFocus = true,
            modifier = Modifier.testTag("area_search_build_studio_sheet"),
        ) {
            BuildStudioSheet(
                host = host,
                selectedObject = primaryObj,
                initialTab = BuildStudioTab.OBJECT,
                multiSelectEnabled = ids.size > 1,
                selectedLocalIds = ids,
                onLinkSelected = {
                    if (ids.size >= 2) {
                        // Last selected prim is root; ObjectLink expects root prim first.
                        val rootId = ids.last()
                        val ordered = listOf(rootId) + ids.dropLast(1)
                        if (runConnectedSessionAction(session, disconnectedMsg, { bulkActionStatus = it }) {
                                session.linkObjects(ordered)
                            }
                        ) {
                            editStudioLocalIds = listOf(rootId)
                        }
                    }
                },
                onClearMultiSelect = { editStudioLocalIds = ids.take(1) },
                onClose = { editStudioLocalIds = null },
                embeddedInSheet = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    if (!showInlineInspect) {
        detailsHit?.let { hit ->
            ObjectDetailsDialog(host = host, hit = hit, onDismiss = { detailsHit = null })
        }
    }
}

private data class AreaSearchFilterDraft(
    val onlyMine: Boolean,
    val onlyAttachments: Boolean,
    val sortByDistance: Boolean,
    val descriptionQuery: String,
    val ownerQuery: String,
    val creatorQuery: String,
    val groupQuery: String,
    val requireCopy: Boolean,
    val requireModify: Boolean,
    val requireTransfer: Boolean,
    val onlyForSale: Boolean,
    val minSalePriceText: String,
    val maxSalePriceText: String,
)

@Composable
private fun AreaSearchQueryField(
    queryText: String,
    onQueryChange: (String) -> Unit,
    host: ViewerHost,
) {
    ThemedTextField(
        value = queryText,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.world_area_search_search_nearby_objects_avatars)) },
        placeholder = { Text(stringResource(R.string.world_area_search_search_name_hover_text_owner)) },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (queryText.isNotEmpty()) {
                ThemedIconButton(
                    onClick = { onQueryChange("") },
                    modifier = Modifier
                        .defaultMinSize(
                            minWidth = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                            minHeight = StatePrimitivesDefaults.MIN_CTA_TOUCH_TARGET,
                        )
                        .testTag("area_search_input_clear"),
                ) {
                    Icon(Icons.Filled.Clear, contentDescription = stringResource(R.string.radar_search_clear_cd))
                }
            }
        },
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .worldTextInputFocus(host.worldInput)
            .testTag("area_search_input"),
    )
}

@Composable
private fun AreaSearchEmptyState(
    isConnected: Boolean,
    hasActiveSearchOrFilters: Boolean,
    onResetFilters: () -> Unit,
    onRefresh: () -> Unit,
) {
    when {
        !isConnected -> {
            LinkpointStateBlock(
                kind = StateBlockKind.OFFLINE,
                message = stringResource(R.string.world_area_search_empty_offline),
                actionLabel = if (hasActiveSearchOrFilters) {
                    stringResource(R.string.world_area_search_filter_reset)
                } else {
                    null
                },
                onAction = if (hasActiveSearchOrFilters) onResetFilters else null,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }

        hasActiveSearchOrFilters -> {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                message = stringResource(R.string.world_area_search_no_matching_objects_or_residents),
                actionLabel = stringResource(R.string.world_area_search_filter_reset),
                onAction = onResetFilters,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }

        else -> {
            LinkpointStateBlock(
                kind = StateBlockKind.EMPTY,
                message = stringResource(R.string.world_area_search_empty_region),
                actionLabel = stringResource(R.string.world_area_search_refresh),
                onAction = onRefresh,
                scrollable = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_empty_state"),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AreaSearchFilterSheet(
    host: ViewerHost,
    initialOnlyMine: Boolean,
    initialOnlyAttachments: Boolean,
    initialSortByDistance: Boolean,
    initialDescriptionQuery: String,
    initialOwnerQuery: String,
    initialCreatorQuery: String,
    initialGroupQuery: String,
    initialRequireCopy: Boolean,
    initialRequireModify: Boolean,
    initialRequireTransfer: Boolean,
    initialOnlyForSale: Boolean,
    initialMinSalePriceText: String,
    initialMaxSalePriceText: String,
    onApply: (AreaSearchFilterDraft) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var onlyMine by remember { mutableStateOf(initialOnlyMine) }
    var onlyAttachments by remember { mutableStateOf(initialOnlyAttachments) }
    var sortByDistance by remember { mutableStateOf(initialSortByDistance) }
    var descriptionQuery by remember { mutableStateOf(initialDescriptionQuery) }
    var ownerQuery by remember { mutableStateOf(initialOwnerQuery) }
    var creatorQuery by remember { mutableStateOf(initialCreatorQuery) }
    var groupQuery by remember { mutableStateOf(initialGroupQuery) }
    var requireCopy by remember { mutableStateOf(initialRequireCopy) }
    var requireModify by remember { mutableStateOf(initialRequireModify) }
    var requireTransfer by remember { mutableStateOf(initialRequireTransfer) }
    var onlyForSale by remember { mutableStateOf(initialOnlyForSale) }
    var minSalePriceText by remember { mutableStateOf(initialMinSalePriceText) }
    var maxSalePriceText by remember { mutableStateOf(initialMaxSalePriceText) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.world_area_search_filters_title),
        subtitle = stringResource(R.string.world_area_search_filters_subtitle),
        scrollableBody = false,
        modifier = Modifier.testTag("area_search_filter_sheet"),
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            val fieldsMaxHeight = if (maxHeight.value.isFinite() && maxHeight < 1200.dp) {
                (maxHeight - 84.dp).coerceIn(140.dp, 480.dp)
            } else {
                320.dp
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = fieldsMaxHeight)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedChip(
                            selected = onlyMine,
                            onClick = { onlyMine = !onlyMine },
                            label = { Text(stringResource(R.string.world_area_search_filter_my_objects)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_only_mine"),
                        )
                        ThemedChip(
                            selected = onlyAttachments,
                            onClick = { onlyAttachments = !onlyAttachments },
                            label = { Text(stringResource(R.string.radar_filter_attachments)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_attachments"),
                        )
                        ThemedChip(
                            selected = sortByDistance,
                            onClick = { sortByDistance = true },
                            label = { Text(stringResource(R.string.world_area_search_sort_distance)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_sort_distance"),
                        )
                        ThemedChip(
                            selected = !sortByDistance,
                            onClick = { sortByDistance = false },
                            label = { Text(stringResource(R.string.world_area_search_sort_name)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_sort_name"),
                        )
                    }

                    ThemedTextField(
                        value = descriptionQuery,
                        onValueChange = { descriptionQuery = it },
                        label = { Text(stringResource(R.string.world_build_studio_description)) },
                        placeholder = { Text(stringResource(R.string.world_area_search_filter_description_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("area_filter_description"),
                    )
                    ThemedTextField(
                        value = ownerQuery,
                        onValueChange = { ownerQuery = it },
                        label = { Text(stringResource(R.string.inventory_properties_owner)) },
                        placeholder = { Text(stringResource(R.string.world_area_search_filter_owner_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("area_filter_owner"),
                    )
                    ThemedTextField(
                        value = creatorQuery,
                        onValueChange = { creatorQuery = it },
                        label = { Text(stringResource(R.string.inventory_properties_creator)) },
                        placeholder = { Text(stringResource(R.string.world_area_search_filter_creator_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("area_filter_creator"),
                    )
                    ThemedTextField(
                        value = groupQuery,
                        onValueChange = { groupQuery = it },
                        label = { Text(stringResource(R.string.world_build_studio_perms_group)) },
                        placeholder = { Text(stringResource(R.string.world_area_search_filter_group_placeholder)) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .worldTextInputFocus(host.worldInput)
                            .testTag("area_filter_group"),
                    )

                    Text(
                        text = stringResource(R.string.world_area_search_filter_permissions_header),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedChip(
                            selected = requireCopy,
                            onClick = { requireCopy = !requireCopy },
                            label = { Text(stringResource(R.string.world_build_studio_perm_copy)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_perm_copy"),
                        )
                        ThemedChip(
                            selected = requireModify,
                            onClick = { requireModify = !requireModify },
                            label = { Text(stringResource(R.string.world_build_studio_perm_modify)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_perm_modify"),
                        )
                        ThemedChip(
                            selected = requireTransfer,
                            onClick = { requireTransfer = !requireTransfer },
                            label = { Text(stringResource(R.string.world_build_studio_perm_transfer)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_filter_perm_transfer"),
                        )
                    }

                    Text(
                        text = stringResource(R.string.commerce_area_search_filter_sale_header),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    ThemedChip(
                        selected = onlyForSale,
                        onClick = { onlyForSale = !onlyForSale },
                        label = { Text(stringResource(R.string.inventory_properties_for_sale)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_for_sale"),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedTextField(
                            value = minSalePriceText,
                            onValueChange = { minSalePriceText = it.filter(Char::isDigit) },
                            label = { Text(stringResource(R.string.commerce_area_search_filter_min_price)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_min_price"),
                        )
                        ThemedTextField(
                            value = maxSalePriceText,
                            onValueChange = { maxSalePriceText = it.filter(Char::isDigit) },
                            label = { Text(stringResource(R.string.commerce_area_search_filter_max_price)) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .worldTextInputFocus(host.worldInput)
                                .testTag("area_filter_max_price"),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedButton(
                        onClick = {
                            onlyMine = false
                            onlyAttachments = false
                            sortByDistance = true
                            descriptionQuery = ""
                            ownerQuery = ""
                            creatorQuery = ""
                            groupQuery = ""
                            requireCopy = false
                            requireModify = false
                            requireTransfer = false
                            onlyForSale = false
                            minSalePriceText = ""
                            maxSalePriceText = ""
                            onReset()
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_reset"),
                    ) {
                        Text(stringResource(R.string.world_area_search_filter_reset))
                    }
                    ThemedButton(
                        onClick = {
                            onApply(
                                AreaSearchFilterDraft(
                                    onlyMine = onlyMine,
                                    onlyAttachments = onlyAttachments,
                                    sortByDistance = sortByDistance,
                                    descriptionQuery = descriptionQuery,
                                    ownerQuery = ownerQuery,
                                    creatorQuery = creatorQuery,
                                    groupQuery = groupQuery,
                                    requireCopy = requireCopy,
                                    requireModify = requireModify,
                                    requireTransfer = requireTransfer,
                                    onlyForSale = onlyForSale,
                                    minSalePriceText = minSalePriceText,
                                    maxSalePriceText = maxSalePriceText,
                                ),
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_filter_apply"),
                    ) {
                        Text(stringResource(R.string.settings_cache_settings_apply))
                    }
                }
            }
        }
    }
}

@Composable
private fun AreaSearchBulkActionBar(
    selectedItems: List<AreaSearchItem>,
    isConnected: Boolean,
    onReturn: () -> Unit,
    onDelete: () -> Unit,
    onTake: () -> Unit,
    onBuy: () -> Unit,
    onEdit: () -> Unit,
    onBlacklist: () -> Unit,
    onMute: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val singleForSale = selectedItems.singleOrNull()?.takeIf { it.isForSale }
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("area_search_bulk_action_bar"),
        shape = MaterialTheme.shapes.small,
        color = cs.surfaceContainerHigh,
        border = BorderStroke(1.dp, cs.outlineVariant),
    ) {
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp)
                .testTag("area_search_bulk_actions_row"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "return") {
                ThemedButton(
                    onClick = onReturn,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_return"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_confirm_return_action))
                }
            }
            item(key = "delete") {
                ThemedButton(
                    onClick = onDelete,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_delete"),
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_confirm_delete_action))
                }
            }
            item(key = "take") {
                ThemedButton(
                    onClick = onTake,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_take"),
                ) {
                    Icon(Icons.Filled.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_action_take_chip))
                }
            }
            if (singleForSale != null) {
                item(key = "buy") {
                    ThemedButton(
                        onClick = onBuy,
                        enabled = isConnected,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_bulk_buy"),
                    ) {
                        Icon(Icons.Filled.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            stringResource(
                                R.string.commerce_area_search_buy_price,
                                LocaleFormatters.formatLinden(singleForSale.salePrice),
                            ),
                        )
                    }
                }
            }
            item(key = "edit") {
                ThemedButton(
                    onClick = onEdit,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_edit"),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_build_studio_edit))
                }
            }
            item(key = "blacklist") {
                ThemedButton(
                    onClick = onBlacklist,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_blacklist"),
                ) {
                    Icon(Icons.Filled.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.world_area_search_bulk_action_blacklist))
                }
            }
            item(key = "mute") {
                ThemedButton(
                    onClick = onMute,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_bulk_mute"),
                ) {
                    Icon(Icons.AutoMirrored.Filled.VolumeOff, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.group_mute_chip_label))
                }
            }
        }
    }
}

@Composable
private fun AreaSearchBulkConfirmDialog(
    pending: PendingAreaSearchBulkAction,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val count = pending.targets.size
    val title = when (pending.action) {
        AreaSearchBulkAction.BUY -> stringResource(
            R.string.commerce_area_search_confirm_buy_title,
            pending.targets.first().name,
        )

        AreaSearchBulkAction.RETURN -> pluralStringResource(R.plurals.world_area_search_confirm_return_title, count, count)

        AreaSearchBulkAction.DELETE -> pluralStringResource(R.plurals.world_area_search_confirm_delete_title, count, count)

        AreaSearchBulkAction.TAKE -> pluralStringResource(R.plurals.world_area_search_confirm_take_title, count, count)

        AreaSearchBulkAction.BLACKLIST -> pluralStringResource(R.plurals.world_area_search_confirm_blacklist_title, count, count)

        AreaSearchBulkAction.MUTE -> pluralStringResource(R.plurals.world_area_search_confirm_mute_title, count, count)
    }
    val message = when (pending.action) {
        AreaSearchBulkAction.RETURN -> pluralStringResource(R.plurals.world_area_search_confirm_return_message, count, count)

        AreaSearchBulkAction.DELETE -> pluralStringResource(R.plurals.world_area_search_confirm_delete_message, count, count)

        AreaSearchBulkAction.TAKE -> pluralStringResource(R.plurals.world_area_search_confirm_take_message, count, count)

        AreaSearchBulkAction.BUY -> {
            val item = pending.targets.first()
            stringResource(
                R.string.commerce_area_search_confirm_buy_message,
                item.name,
                stringResource(formatSaleTypeLabel(item.saleType)),
                LocaleFormatters.formatLinden(item.salePrice),
            )
        }

        AreaSearchBulkAction.BLACKLIST -> pluralStringResource(R.plurals.world_area_search_confirm_blacklist_message, count, count)

        AreaSearchBulkAction.MUTE -> pluralStringResource(R.plurals.world_area_search_confirm_mute_message, count, count)
    }
    val confirmLabel = when (pending.action) {
        AreaSearchBulkAction.BUY -> stringResource(
            R.string.commerce_area_search_buy_price,
            LocaleFormatters.formatLinden(pending.targets.first().salePrice),
        )

        else -> stringResource(pending.action.labelRes)
    }

    if (pending.action.isDestructive) {
        ConfirmDestructiveDialog(
            title = title,
            message = message,
            confirmLabel = confirmLabel,
            onConfirm = onConfirm,
            onDismiss = onDismiss,
            confirmTestTag = "area_search_confirm_action",
            dismissTestTag = "area_search_cancel_action",
        )
    } else {
        ThemedDialog(
            title = title,
            onDismissRequest = onDismiss,
            equalWidthButtons = true,
            dismissButton = {
                ThemedButton(
                    onClick = onDismiss,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_cancel_action"),
                ) {
                    Text(stringResource(R.string.settings_cache_settings_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = onConfirm,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("area_search_confirm_action"),
                ) {
                    Text(confirmLabel)
                }
            },
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun AreaSearchResultRow(
    item: AreaSearchItem,
    isBeaconActive: Boolean,
    selectMode: Boolean = false,
    isSelectable: Boolean = false,
    isSelected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onToggleBeacon: () -> Unit,
    onFocus: () -> Unit,
    onTouch: () -> Unit,
    onTeleport: (() -> Unit)? = null,
    onBuy: (() -> Unit)? = null,
    buyEnabled: Boolean = true,
    onOpenProfile: (() -> Unit)? = null,
    onPay: (() -> Unit)? = null,
    isSeatedOnItem: Boolean = false,
    onSit: (() -> Unit)? = null,
    onStand: (() -> Unit)? = null,
    onInspect: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    var menuExpanded by remember { mutableStateOf(false) }
    val inspectAction = if (!item.isAvatar) onInspect else null
    val hasOverflowActions = inspectAction != null || onOpenProfile != null || onPay != null
    val focusLabel = stringResource(R.string.world_area_search_action_focus)
    val beaconLabel = stringResource(
        if (isBeaconActive) R.string.world_area_search_action_clear_beacon else R.string.world_area_search_action_beacon,
    )
    val teleportLabel = stringResource(R.string.world_area_search_action_teleport)
    val touchLabel = stringResource(R.string.world_area_search_action_touch)
    val sitLabel = stringResource(R.string.world_area_search_action_sit)
    val standLabel = stringResource(R.string.world_area_search_action_stand)
    val moreLabel = stringResource(R.string.world_area_search_action_more)
    val inspectLabel = stringResource(R.string.world_area_search_action_inspect)
    val profileLabel = stringResource(
        if (item.isAvatar) R.string.world_area_search_action_resident_profile else R.string.world_area_search_action_owner_profile,
    )
    val payLabel = stringResource(R.string.world_area_search_action_pay)
    val buyUnavailableLabel = stringResource(R.string.shell_reconnecting_action_unavailable)
    val selectActionLabel = stringResource(
        if (isSelected) R.string.world_area_search_action_deselect else R.string.settings_parcel_bounds_select_mode,
    )
    val avatarTagLabel = stringResource(R.string.world_sound_explorer_category_avatar)
    val attachmentTagLabel = stringResource(R.string.radar_object_attachment)
    val scriptedTagLabel = stringResource(R.string.world_area_search_scripted)
    val lightTagLabel = stringResource(R.string.radar_object_light)
    val groupTagLabel = item.groupName?.let { stringResource(R.string.world_area_search_tag_group, it) }
    val creatorTagLabel = item.creatorName?.let { stringResource(R.string.social_info_by_sender, it) }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("area_search_row_${item.localId}"),
        shape = MaterialTheme.shapes.small,
        color = when {
            isSelected -> cs.subtleContainerTint(ContainerTone.SECONDARY)
            isBeaconActive -> cs.subtleContainerTint(ContainerTone.PRIMARY)
            else -> cs.surfaceContainerLow
        },
        border = BorderStroke(
            1.dp,
            when {
                isSelected -> cs.secondary
                isBeaconActive -> cs.primary
                else -> cs.outlineVariant.copy(alpha = 0.5f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selectMode && isSelectable && onToggleSelect != null) {
                    Box(
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        ThemedCheckbox(
                            checked = isSelected,
                            onCheckedChange = { onToggleSelect() },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .semantics {
                                    contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                        selectActionLabel,
                                        item.name,
                                    )
                                }
                                .testTag("area_search_select_checkbox_${item.localId}"),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val tags = buildList {
                        add(LocaleFormatters.formatMeters(item.distanceMeters))
                        add(formatAreaSearchCoordinates(item.worldPos))
                        if (item.isAvatar) add(avatarTagLabel)
                        if (item.isAttachment) add(attachmentTagLabel)
                        if (item.isScripted) add(scriptedTagLabel)
                        if (item.isLight) add(lightTagLabel)
                        item.ownerName?.let { add(it) }
                        groupTagLabel?.let { add(it) }
                        creatorTagLabel?.let { add(it) }
                    }.joinToString(" · ")
                    Text(
                        text = tags,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.isForSale && !item.isAvatar) {
                        Text(
                            text = stringResource(
                                R.string.commerce_area_search_sale_badge,
                                LocaleFormatters.formatLinden(item.salePrice),
                                stringResource(formatSaleTypeLabel(item.saleType)),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.tertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("area_search_sale_badge_${item.localId}"),
                        )
                    }
                    if (!item.description.isNullOrBlank()) {
                        Text(
                            text = item.description.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!item.hoverText.isNullOrBlank()) {
                        Text(
                            text = item.hoverText.orEmpty().replace('\n', ' '),
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                if (hasOverflowActions) {
                    Box {
                        ThemedEntityIconButton(
                            icon = Icons.Filled.MoreVert,
                            actionLabel = moreLabel,
                            entityName = item.name,
                            tint = cs.onSurfaceVariant,
                            onClick = { menuExpanded = true },
                            modifier = Modifier.testTag("area_search_more_${item.localId}"),
                        )
                        ThemedDropdownMenu(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            if (inspectAction != null) {
                                ThemedDropdownMenuItem(
                                    text = { Text(inspectLabel) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Search,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        inspectAction()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("area_search_inspect_${item.localId}"),
                                )
                            }
                            if (onOpenProfile != null) {
                                ThemedDropdownMenuItem(
                                    text = { Text(profileLabel) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.Person,
                                            contentDescription = null,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onOpenProfile()
                                    },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("area_search_profile_btn"),
                                )
                            }
                            if (onPay != null) {
                                ThemedDropdownMenuItem(
                                    text = { Text(payLabel, color = cs.primary) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Filled.AttachMoney,
                                            contentDescription = null,
                                            tint = cs.primary,
                                        )
                                    },
                                    onClick = {
                                        menuExpanded = false
                                        onPay()
                                    },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                                )
                            }
                        }
                    }
                }
            }

            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ThemedHudChip(
                    label = focusLabel,
                    icon = Icons.Filled.CenterFocusStrong,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(focusLabel, item.name),
                    onClick = onFocus,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                ThemedHudChip(
                    label = beaconLabel,
                    icon = Icons.Filled.Explore,
                    active = isBeaconActive,
                    checked = isBeaconActive,
                    accent = cs.primary,
                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(beaconLabel, item.name),
                    onClick = onToggleBeacon,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                )
                if (onTeleport != null) {
                    ThemedHudChip(
                        label = teleportLabel,
                        icon = Icons.Filled.Place,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(teleportLabel, item.name),
                        onClick = onTeleport,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_teleport_${item.localId}"),
                    )
                }
                if (!item.isAvatar) {
                    ThemedHudChip(
                        label = touchLabel,
                        icon = Icons.Filled.TouchApp,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(touchLabel, item.name),
                        onClick = onTouch,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_touch_${item.localId}"),
                    )
                }
                if (onBuy != null && !item.isAvatar && item.isForSale) {
                    val buyLabel = stringResource(
                        R.string.commerce_area_search_buy_price,
                        LocaleFormatters.formatLinden(item.salePrice),
                    )
                    ThemedHudChip(
                        label = buyLabel,
                        icon = Icons.Filled.ShoppingCart,
                        active = buyEnabled,
                        enabled = buyEnabled,
                        stateDescription = if (buyEnabled) null else buyUnavailableLabel,
                        accent = cs.tertiary,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(buyLabel, item.name),
                        onClick = { if (buyEnabled) onBuy() },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_buy_${item.localId}"),
                    )
                }
                if (!item.isAvatar && isSeatedOnItem && onStand != null) {
                    ThemedHudChip(
                        label = standLabel,
                        icon = Icons.Filled.EventSeat,
                        active = true,
                        accent = cs.tertiary,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(standLabel, item.name),
                        onClick = onStand,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_stand_${item.localId}"),
                    )
                } else if (!item.isAvatar && onSit != null) {
                    ThemedHudChip(
                        label = sitLabel,
                        icon = Icons.Filled.EventSeat,
                        accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(sitLabel, item.name),
                        onClick = onSit,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("area_search_sit_${item.localId}"),
                    )
                }
            }
        }
    }
}

/**
 * Resolves the root object `localId` that the local avatar is currently seated on, or `null` when
 * standing, ground-sitting (`parentId == 0`), or not present in [scene].
 */
internal fun resolveSeatedObjectLocalId(
    scene: SceneStore,
    selfId: UUID?,
    isSeated: Boolean,
): Long? {
    if (!isSeated || selfId == null) return null
    val selfObj = scene.findByFullId(selfId) ?: return null
    val seatParentId = selfObj.parentId
    if (seatParentId == 0L) return null
    var currentId = seatParentId
    var hops = 0
    while (hops < 32) {
        val parent = scene.get(currentId)?.parentId ?: 0L
        if (parent == 0L || parent == currentId) break
        currentId = parent
        hops++
    }
    return currentId
}
