package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.pinVendorToWishlist
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.PanelContentWidthPolicy
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.rememberFrozenOrderList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormatSymbols
import java.util.Locale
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
            onReturnObject = { localId ->
                val _ = host.session.returnObject(localId)
            },
            onDeleteObject = { localId ->
                val _ = host.session.deleteObject(localId)
            },
            onTakeObject = { localId ->
                val _ = host.session.takeObject(localId)
            },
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

/** Parses an optional non-negative finite distance in meters; blank, negative, or invalid text returns `null`. */
internal fun parseOptionalDistanceMeters(
    input: String,
    locale: Locale = LocaleFormatters.defaultLocale(),
): Float? = LocaleFormatters.parseDecimalFloat(input, locale)?.takeIf { it >= 0f }

internal data class AreaSearchClickActionOption(
    val value: Int?,
    @StringRes val labelRes: Int,
    val testTag: String,
)

internal val AREA_SEARCH_CLICK_ACTION_OPTIONS = listOf(
    AreaSearchClickActionOption(null, R.string.world_area_search_filter_click_action_any, "area_filter_click_action_any"),
    AreaSearchClickActionOption(ClickAction.TOUCH, R.string.world_build_studio_click_action_touch, "area_filter_click_action_touch"),
    AreaSearchClickActionOption(ClickAction.SIT, R.string.world_build_studio_click_action_sit, "area_filter_click_action_sit"),
    AreaSearchClickActionOption(ClickAction.BUY, R.string.world_build_studio_click_action_buy, "area_filter_click_action_buy"),
    AreaSearchClickActionOption(ClickAction.PAY, R.string.world_build_studio_click_action_pay, "area_filter_click_action_pay"),
    AreaSearchClickActionOption(ClickAction.OPEN, R.string.world_build_studio_click_action_open, "area_filter_click_action_open"),
    AreaSearchClickActionOption(ClickAction.PLAY, R.string.world_build_studio_click_action_play_media, "area_filter_click_action_play_media"),
    AreaSearchClickActionOption(
        ClickAction.OPEN_MEDIA,
        R.string.world_build_studio_click_action_open_media,
        "area_filter_click_action_open_media",
    ),
    AreaSearchClickActionOption(ClickAction.ZOOM, R.string.world_build_studio_click_action_zoom, "area_filter_click_action_zoom"),
    AreaSearchClickActionOption(ClickAction.DISABLED, R.string.world_build_studio_click_action_none, "area_filter_click_action_none"),
    AreaSearchClickActionOption(ClickAction.IGNORE, R.string.world_build_studio_click_action_ignore, "area_filter_click_action_ignore"),
)

internal fun sanitizeDistanceInput(
    input: String,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val localeDecimalSeparator = DecimalFormatSymbols.getInstance(locale).decimalSeparator
    var seenSeparator = false
    return buildString(input.length) {
        for (ch in input) {
            if (ch.isDigit()) {
                append(ch)
            } else if ((ch == '.' || ch == ',' || ch == localeDecimalSeparator) && !seenSeparator) {
                seenSeparator = true
                append(ch)
            }
        }
    }
}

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
    return quantizedFlow.collectAsStateWithLifecycle(initialValue = initial)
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
    return quantizedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

/**
 * Coalesces upstream emissions so downstream receives the initial value immediately and at most
 * one update per [windowMillis] window, always publishing the latest trailing value once the
 * window closes so sustained bursts update progressively without starvation.
 */
internal fun <T> Flow<T>.coalesceWithinWindow(
    windowMillis: Long = AREA_SEARCH_DEBOUNCE_MS,
): Flow<T> = distinctUntilChanged()
    .conflate()
    .transform { value ->
        emit(value)
        if (windowMillis > 0L) {
            delay(windowMillis)
        }
    }
    .distinctUntilChanged()

/**
 * Collects [flow] into Compose state with upstream [windowMillis] coalescing so rapid bursts do
 * not recompose the caller on every emission. Publishes [StateFlow.value] immediately on first
 * composition.
 */
@Composable
internal fun <T> rememberCoalescedState(
    flow: StateFlow<T>,
    windowMillis: Long = AREA_SEARCH_DEBOUNCE_MS,
): State<T> {
    val initial = remember(flow) { flow.value }
    val coalescedFlow = remember(flow, windowMillis) {
        flow.coalesceWithinWindow(windowMillis)
    }
    return coalescedFlow.collectAsStateWithLifecycle(initialValue = initial)
}

/** Collects distinct non-null group UUIDs referenced in [objectProperties] whose names are not yet cached. */
internal fun collectMissingGroupNameIds(
    objectProperties: Map<UUID, ObjectInspectInfo>,
    knownGroupNameLookup: (UUID) -> String?,
): List<UUID> = objectProperties.values
    .mapNotNull { it.groupId }
    .filter { it != Messages.NULL_UUID && knownGroupNameLookup(it) == null }
    .distinct()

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

/** Sheet archetype used when hosting [BuildStudioSheet] from [AreaSearchPanel]. */
internal val AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE = AdaptiveSheetArchetype.CONTENT_READER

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
    embeddedInFloater: Boolean = LocalEmbeddedInFloater.current,
) {
    val session = host.session
    val resolvedActions = remember(host, actionCallbacks) {
        actionCallbacks ?: AreaSearchActionCallbacks.forHost(host)
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = context.resources
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = if (actionCallbacks != null) {
        resolvedActions.isConnected()
    } else {
        sessionState == ConnectionState.CONNECTED
    }
    val debouncedKnownNames by rememberCoalescedState(session.knownNames, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedKnownGroupNames by rememberCoalescedState(session.knownGroupNames, AREA_SEARCH_DEBOUNCE_MS)
    val debouncedObjectProperties by rememberCoalescedState(session.objectProperties, AREA_SEARCH_DEBOUNCE_MS)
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
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_OBJECTS] ?: "nearby"
    val showInlineInspect = onClose == null && activeSubView == "inspect"
    var resolvingCount by remember { mutableIntStateOf(0) }
    var hydratingCreatorCount by remember { mutableIntStateOf(0) }
    var sitStandStatus by remember { mutableStateOf<String?>(null) }
    var bulkActionStatus by remember { mutableStateOf<String?>(null) }
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var teleportStatus by remember { mutableStateOf<String?>(null) }
    var detailsHit by remember { mutableStateOf<PickHit?>(null) }
    val splitSelection = LocalNonWorldSplitSelection.current
    var editStudioLocalIds by rememberSaveable(stateSaver = NullableLongListSaver) {
        mutableStateOf<List<Long>?>(null)
    }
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
    var filterDraft by rememberSaveable(stateSaver = AreaSearchFilterDraft.Saver) {
        mutableStateOf(AreaSearchFilterDraft())
    }
    var showFilterSheet by remember { mutableStateOf(false) }
    val resetStructuredFilters: () -> Unit = {
        filterDraft = AreaSearchFilterDraft()
    }

    var selectMode by rememberSaveable { mutableStateOf(false) }
    var selectedLocalIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var selectedRange by rememberSaveable { mutableStateOf(AreaSearchRange.REGION) }
    var freezeOrder by rememberSaveable { mutableStateOf(false) }
    var listHasFocus by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val refPos by rememberQuantizedAgentPosition(session.agentPosition)
    val structuralRevision by rememberCoalescedState(session.scene.structuralRevision, AREA_SEARCH_DEBOUNCE_MS)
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
    LaunchedEffect(filterDraft.creatorQuery, filterDraft.onlyAttachments, structuralRevision, isConnected, canShowNames) {
        if (!canShowNames || filterDraft.creatorQuery.isBlank() || !isConnected) {
            hydratingCreatorCount = 0
            return@LaunchedEffect
        }
        val alreadyRequestedSnapshot = requestedCreatorLocalIds.toSet()
        val candidates = withContext(Dispatchers.Default) {
            collectCreatorHydrationCandidates(
                scene = session.scene,
                referencePos = refPos,
                onlyAttachments = filterDraft.onlyAttachments,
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
    LaunchedEffect(filterDraft.groupQuery, debouncedObjectProperties, isConnected) {
        if (filterDraft.groupQuery.isNotBlank() && isConnected) {
            val missingGroupIds = collectMissingGroupNameIds(
                objectProperties = debouncedObjectProperties,
                knownGroupNameLookup = session::knownGroupName,
            )
            if (missingGroupIds.isNotEmpty()) {
                session.requestGroupNames(missingGroupIds)
            }
        }
    }

    val debouncedQueryText by rememberDebouncedValue(queryText, AREA_SEARCH_DEBOUNCE_MS)

    val customMinDistanceMeters = parseOptionalDistanceMeters(filterDraft.minDistanceText)
    val customMaxDistanceMeters = parseOptionalDistanceMeters(filterDraft.maxDistanceText)

    val effectiveIncludeAvatars = includeAvatars && canShowNearby

    val activeQuery = remember(
        debouncedQueryText,
        includeObjects,
        effectiveIncludeAvatars,
        onlyScripted,
        onlyHoverText,
        onlyLights,
        selectedRange,
        filterDraft,
        customMinDistanceMeters,
        customMaxDistanceMeters,
        canShowNames,
        canShowLocation,
        canShowWorldHoverText,
    ) {
        AreaSearchQuery(
            text = debouncedQueryText,
            includeObjects = includeObjects,
            includeAvatars = effectiveIncludeAvatars,
            onlyScripted = onlyScripted,
            onlyWithHoverText = canShowWorldHoverText && onlyHoverText,
            onlyLights = onlyLights,
            onlyAttachments = filterDraft.onlyAttachments,
            onlyPhysical = filterDraft.onlyPhysical,
            onlyTemporary = filterDraft.onlyTemporary,
            onlyPhantom = filterDraft.onlyPhantom,
            onlyLocked = filterDraft.onlyLocked,
            clickActionFilter = filterDraft.clickActionFilter,
            minDistanceMeters = if (canShowLocation) customMinDistanceMeters ?: 0f else 0f,
            maxDistanceMeters = if (canShowLocation) customMaxDistanceMeters ?: selectedRange.maxDistanceMeters else Float.POSITIVE_INFINITY,
            excludePhysical = filterDraft.excludePhysical,
            excludeTemporary = filterDraft.excludeTemporary,
            excludeAttachments = filterDraft.excludeAttachments,
            sortByDistance = canShowLocation && filterDraft.sortByDistance,
            descriptionQuery = filterDraft.descriptionQuery,
            ownerQuery = if (canShowNames) filterDraft.ownerQuery else "",
            creatorQuery = if (canShowNames) filterDraft.creatorQuery else "",
            groupQuery = filterDraft.groupQuery,
            onlyMine = filterDraft.onlyMine,
            requireCopy = filterDraft.requireCopy,
            requireModify = filterDraft.requireModify,
            requireTransfer = filterDraft.requireTransfer,
            onlyForSale = filterDraft.onlyForSale,
            minSalePrice = parseOptionalSalePrice(filterDraft.minSalePriceText),
            maxSalePrice = parseOptionalSalePrice(filterDraft.maxSalePriceText),
        )
    }
    val activeFilterCount = activeQuery.activeStructuredFilterCount() -
        if (canShowLocation && customMaxDistanceMeters == null && selectedRange.maxDistanceMeters.isFinite()) 1 else 0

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
            canShowNames,
            canShowLocation,
            privacyShield.isActive,
            rlvaEnabled,
            rlvaRestrictions,
        ),
    ) {
        observedSceneVersion = session.scene.version
        value = withContext(Dispatchers.Default) {
            AreaSearchEngine.search(
                scene = session.scene,
                referencePos = refPos,
                query = activeQuery,
                nameLookup = { id ->
                    if (canShowNames || (session.selfId != null && id == session.selfId)) {
                        session.knownName(id)
                    } else {
                        null
                    }
                },
                inspectLookup = { localId, fullId ->
                    resolvedActions.inspectLookupOverride?.invoke(localId, fullId)
                        ?: (fullId?.let { debouncedObjectProperties[it] })
                        ?: session.objectPropertiesFor(localId, fullId)
                },
                groupNameLookup = { session.knownGroupName(it) },
                selfId = session.selfId,
                canShowHoverText = { fullId ->
                    !privacyShield.isActive && (!rlvaEnabled || session.rlva.canShowHoverTextForObject(fullId, isHud = false))
                },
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

    val effectiveCapMeters = if (canShowLocation) {
        customMaxDistanceMeters?.roundToInt() ?: selectedRange.capMeters
    } else {
        null
    }
    val matchSummary = effectiveCapMeters?.let { cap ->
        pluralStringResource(R.plurals.world_area_search_matches_within, displayedResults.size, displayedResults.size, cap)
    } ?: pluralStringResource(R.plurals.world_area_search_matches_in_region, displayedResults.size, displayedResults.size)
    val totalPrims = remember(displayedResults) {
        displayedResults.sumOf { if (it.isAvatar) 0 else it.primCount }
    }
    val primSummary = pluralStringResource(R.plurals.world_area_search_prim_count, totalPrims, totalPrims)

    val panelTitle = stringResource(
        if (showInlineInspect) R.string.world_area_search_object_inspector_title else R.string.world_tools_more_area_search,
    )
    val panelSubtitle = if (showInlineInspect) {
        detailsHit?.let { hit ->
            val targetId = hit.fullId ?: hit.obj.fullId
            if (hit.isAvatar && !canShowNames && targetId != session.selfId) {
                residentFallbackLabel
            } else {
                resolveObjectDisplayName(
                    hit.obj,
                    session.objectPropertiesFor(hit.obj.localId, targetId),
                    debouncedKnownNames,
                )
            }
        } ?: stringResource(R.string.world_area_search_inspector_subtitle_empty)
    } else {
        listOfNotNull(
            matchSummary,
            primSummary,
            if (isOrderFrozen) stringResource(R.string.world_area_search_order_frozen) else null,
            activeBeacon?.let { stringResource(R.string.world_area_search_subtitle_beacon, it.label) },
        ).joinToString(" · ")
    }

    ThemedToolPanel(
        title = panelTitle,
        subtitle = panelSubtitle,
        accentColor = cs.primary,
        onClose = onClose,
        embeddedInFloater = embeddedInFloater,
        fillHeight = true,
        widthPolicy = PanelContentWidthPolicy.READING,
        modifier = modifier.testTag("area_search_panel"),
    ) {
        if (showInlineInspect) {
            val inspectHit = detailsHit
            if (inspectHit == null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = LocalLinkpointDensity.current.cardPadding)
                        .testTag("area_search_inspect_empty"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = stringResource(R.string.world_area_search_empty_selection),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                    val nearestObject = displayedResults.firstOrNull { !it.isAvatar }
                    ThemedFlowActionRow(
                        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    ) {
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
                AreaSearchInlineInspectContent(
                    host = host,
                    inspectHit = inspectHit,
                    isConnected = isConnected,
                    disconnectedMsg = disconnectedMsg,
                    teleportStatus = teleportStatus,
                    sitStandStatus = sitStandStatus,
                    canShowNames = canShowNames,
                    residentFallback = residentFallbackLabel,
                    onUpdateStatus = { sitStandStatus = it },
                    onPerformLocalTeleport = performLocalTeleport,
                    onFocusTarget = onFocusTarget,
                    onBackToNearby = { host.subViews.select(ScreenSubViewRegistry.SCREEN_OBJECTS, "nearby") },
                    onRequestBuy = { item ->
                        pendingBulkAction = PendingAreaSearchBulkAction(
                            action = AreaSearchBulkAction.BUY,
                            targets = listOf(item),
                        )
                    },
                )
            }
        } else {
            val isAllPrimarySelected = !onlyScripted &&
                !filterDraft.onlyMine &&
                !filterDraft.onlyPhysical &&
                !filterDraft.onlyPhantom &&
                !filterDraft.onlyTemporary
            val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            val look = LocalLinkpointLook.current
            val controlExtraSpacing = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (unifiedScroll) {
                            Modifier.heightIn(max = 360.dp)
                        } else {
                            Modifier.weight(1f, fill = onClose == null)
                        },
                    )
                    .onFocusChanged { focusState -> listHasFocus = focusState.hasFocus }
                    .testTag("area_search_results_list"),
                contentPadding = if (hasShellOverlayBottom && selectedItems.isEmpty()) {
                    PaddingValues(bottom = 12.dp).withShellOverlayBottom()
                } else {
                    PaddingValues()
                },
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                item(key = "area_search_query") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing),
                    ) {
                        AreaSearchQueryField(
                            queryText = queryText,
                            onQueryChange = { queryText = it },
                            host = host,
                        )
                    }
                }

                item(key = "area_search_filters") {
                    AreaSearchFilterStrip(
                        isAllPrimarySelected = isAllPrimarySelected,
                        onlyScripted = onlyScripted,
                        filterDraft = filterDraft,
                        activeFilterCount = activeFilterCount,
                        selectMode = selectMode,
                        controlExtraSpacing = controlExtraSpacing,
                        onSelectAllPrimary = {
                            onlyScripted = false
                            filterDraft = filterDraft.copy(
                                onlyMine = false,
                                onlyPhysical = false,
                                onlyPhantom = false,
                                onlyTemporary = false,
                            )
                        },
                        onToggleScripted = { onlyScripted = !onlyScripted },
                        onToggleMine = { filterDraft = filterDraft.copy(onlyMine = !filterDraft.onlyMine) },
                        onTogglePhysical = {
                            val next = !filterDraft.onlyPhysical
                            filterDraft = filterDraft.copy(
                                onlyPhysical = next,
                                excludePhysical = if (next) false else filterDraft.excludePhysical,
                            )
                        },
                        onTogglePhantom = { filterDraft = filterDraft.copy(onlyPhantom = !filterDraft.onlyPhantom) },
                        onToggleTemporary = {
                            val next = !filterDraft.onlyTemporary
                            filterDraft = filterDraft.copy(
                                onlyTemporary = next,
                                excludeTemporary = if (next) false else filterDraft.excludeTemporary,
                            )
                        },
                        onOpenFilterSheet = { showFilterSheet = true },
                        onToggleSelectMode = {
                            selectMode = !selectMode
                            if (!selectMode) {
                                selectedLocalIds = emptySet()
                            }
                        },
                    )
                }

                if (selectMode) {
                    item(key = "area_search_selection_controls") {
                        AdaptiveContentActionRow(
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_selection_controls"),
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                            content = {
                                Text(
                                    text = pluralStringResource(
                                        R.plurals.world_area_search_selected_count,
                                        selectedItems.size,
                                        selectedItems.size,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.primary,
                                    modifier = Modifier.testTag("area_search_selected_count"),
                                )
                            },
                            actions = {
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
                            },
                        )
                    }
                }

                if (activeBeacon != null) {
                    item(key = "area_search_beacon_banner") {
                        ThemedChip(
                            label = stringResource(R.string.world_area_search_clear_active_beacon, activeBeacon!!.label),
                            icon = LinkpointIcons.Action.ClearInput,
                            active = true,
                            accent = cs.tertiary,
                            onClick = { host.setActiveBeacon(null) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_clear_beacon"),
                        )
                    }
                }

                // Resolving object names status while region name replies arrive
                if (resolvingCount > 0) {
                    item(key = "area_search_resolving_banner") {
                        ThemedInlineStatusBanner(
                            message = pluralStringResource(R.plurals.shell_area_search_resolving_names, resolvingCount, resolvingCount),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_resolving_status"),
                        )
                    }
                }

                if (hydratingCreatorCount > 0) {
                    item(key = "area_search_creator_hydrating_banner") {
                        ThemedInlineStatusBanner(
                            message = pluralStringResource(
                                R.plurals.world_area_search_hydrating_creator,
                                hydratingCreatorCount,
                                hydratingCreatorCount,
                            ),
                            tone = StatusBadgeTone.NEUTRAL,
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_creator_hydrating_status"),
                        )
                    }
                }

                bulkActionStatus?.let { status ->
                    item(key = "area_search_bulk_status_banner") {
                        ThemedInlineStatusBanner(
                            message = status,
                            tone = StatusBadgeTone.PRIMARY,
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_bulk_status"),
                        )
                    }
                }

                sitStandStatus?.let { status ->
                    item(key = "area_search_sit_stand_banner") {
                        ThemedInlineStatusBanner(
                            message = status,
                            tone = StatusBadgeTone.PRIMARY,
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .testTag("area_search_sit_stand_status"),
                        )
                    }
                }

                teleportStatus?.let { status ->
                    item(key = "area_search_teleport_banner") {
                        ThemedInlineStatusBanner(
                            message = status,
                            tone = StatusBadgeTone.ERROR,
                            textStyle = MaterialTheme.typography.labelSmall,
                            liveRegionMode = LiveRegionMode.Polite,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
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
                        (canShowWorldHoverText && onlyHoverText) ||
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
                        val isOwnerSelf = !item.isAvatar && session.selfId != null && (item.ownerId ?: sceneOwnerId) == session.selfId
                        val displayName = if (item.isAvatar && !isSelfAvatar && !canShowNames) {
                            residentFallbackLabel
                        } else {
                            item.name
                        }
                        val profileTarget = when {
                            item.isAvatar && item.fullId != null && item.fullId != Messages.NULL_UUID ->
                                item.fullId!! to displayName

                            !item.isAvatar && sceneOwnerId != null -> {
                                val resolvedOwnerLabel = if (canShowNames || isOwnerSelf) {
                                    item.ownerName ?: session.knownName(sceneOwnerId) ?: residentFallbackLabel
                                } else {
                                    residentFallbackLabel
                                }
                                sceneOwnerId to resolvedOwnerLabel
                            }

                            else -> null
                        }
                        AreaSearchResultRow(
                            item = item,
                            isBeaconActive = activeBeacon?.localId == item.localId,
                            canShowNames = canShowNames,
                            canShowLocation = canShowLocation,
                            selfId = session.selfId,
                            residentFallback = residentFallbackLabel,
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
                                    host.setActiveBeacon(WorldBeacon(displayName, item.worldPos, item.localId))
                                }
                            },
                            onFocus = {
                                onFocusTarget(
                                    CameraFocusTarget(
                                        fallbackPosition = item.worldPos,
                                        localId = item.localId,
                                        fullId = item.fullId,
                                        displayName = displayName,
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
                                    if (commerceRlva.canBuy) {
                                        pendingBulkAction = PendingAreaSearchBulkAction(
                                            action = AreaSearchBulkAction.BUY,
                                            targets = listOf(item),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                            buyEnabled = isConnected && commerceRlva.canBuy,
                            buyDisabledState = commerceRlva.buyBlockedMessage,
                            onPinWishlist = if (isSelectableObject && item.isForSale) {
                                {
                                    val _ = host.pinVendorToWishlist(
                                        title = displayName,
                                        creatorName = item.creatorName ?: item.ownerName.orEmpty(),
                                        priceLinden = item.salePrice,
                                        worldX = item.worldPos.x,
                                        worldY = item.worldPos.y,
                                        worldZ = item.worldPos.z,
                                        vendorObjectId = item.fullId?.toString(),
                                    )
                                    sitStandStatus = context.getString(
                                        R.string.commerce_wishlist_pinned_feedback,
                                        displayName,
                                        LocaleFormatters.formatLinden(item.salePrice),
                                    )
                                }
                            } else {
                                null
                            },
                            isSeatedOnItem = isSeated && seatedObjectLocalId != null && seatedObjectLocalId == item.localId,
                            onSit = if (!item.isAvatar && !item.isAttachment && (session.scene.get(item.localId)?.let { session.scene.canSitOn(it) } ?: true)) {
                                {
                                    item.fullId?.let { id ->
                                        val ok = session.sitOn(id)
                                        sitStandStatus = if (ok) null else sitBlockedRlvaMessage
                                    }
                                }
                            } else {
                                null
                            },
                            onStand = {
                                val ok = session.standUp()
                                sitStandStatus = if (ok) null else standBlockedRlvaMessage
                            },
                            onInspect = {
                                if (splitSelection?.isSplitDetailPaneActive == true) {
                                    splitSelection.selectObject(item)
                                    resolvedActions.onRequestObjectProperties(item.localId, item.fullId, false)
                                } else {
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
                                }
                            },
                            onTake = if (isOwnerSelf) {
                                {
                                    pendingBulkAction = PendingAreaSearchBulkAction(
                                        action = AreaSearchBulkAction.TAKE,
                                        targets = listOf(item),
                                    )
                                }
                            } else {
                                null
                            },
                            onDerez = if (isOwnerSelf) {
                                {
                                    pendingBulkAction = PendingAreaSearchBulkAction(
                                        action = AreaSearchBulkAction.DELETE,
                                        targets = listOf(item),
                                    )
                                }
                            } else {
                                null
                            },
                            onOpenProfile = profileTarget?.let { (pid, pname) ->
                                { host.openProfile(pid, pname) }
                            },
                            onPay = if (canPay) {
                                {
                                    if (commerceRlva.canPay) {
                                        val fid = item.fullId ?: return@AreaSearchResultRow
                                        val target = if (item.isAvatar) {
                                            PaymentTarget.Resident(fid, displayName)
                                        } else {
                                            PaymentTarget.InWorldObject(
                                                id = fid,
                                                name = displayName,
                                                localId = item.localId,
                                                ownerId = sceneOwnerId,
                                            )
                                        }
                                        host.openPaymentModal(target)
                                    }
                                }
                            } else {
                                null
                            },
                            payEnabled = commerceRlva.canPay,
                            payDisabledState = commerceRlva.payBlockedMessage,
                        )
                    }
                }
            }

            if (selectedItems.isNotEmpty()) {
                AreaSearchBulkActionBar(
                    selectedItems = selectedItems,
                    isConnected = isConnected,
                    buyEnabled = isConnected && commerceRlva.canBuy,
                    buyDisabledState = commerceRlva.buyBlockedMessage,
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
                        if (!commerceRlva.canBuy) return@AreaSearchBulkActionBar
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

    AreaSearchDialogsHost(
        host = host,
        resolvedActions = resolvedActions,
        showFilterSheet = showFilterSheet,
        filterDraft = filterDraft,
        includeObjects = includeObjects,
        effectiveIncludeAvatars = effectiveIncludeAvatars,
        onlyHoverText = onlyHoverText,
        onlyLights = onlyLights,
        freezeOrder = freezeOrder,
        selectedRange = selectedRange,
        canShowNearby = canShowNearby,
        canShowWorldHoverText = canShowWorldHoverText,
        pendingBulkAction = pendingBulkAction,
        editStudioLocalIds = editStudioLocalIds,
        showInlineInspect = showInlineInspect,
        detailsHit = detailsHit,
        commerceRlva = commerceRlva,
        disconnectedMsg = disconnectedMsg,
        onToggleIncludeObjects = { includeObjects = !includeObjects },
        onToggleIncludeAvatars = { if (canShowNearby) includeAvatars = !includeAvatars },
        onToggleOnlyHoverText = { onlyHoverText = !onlyHoverText },
        onToggleOnlyLights = { onlyLights = !onlyLights },
        onToggleFreezeOrder = { freezeOrder = !freezeOrder },
        onSelectRange = { selectedRange = it },
        onApplyFilterDraft = { next ->
            filterDraft = next
            showFilterSheet = false
        },
        onResetAllFilters = {
            includeObjects = true
            includeAvatars = true
            onlyHoverText = false
            onlyLights = false
            freezeOrder = false
            selectedRange = AreaSearchRange.REGION
            resetStructuredFilters()
        },
        onDismissFilterSheet = { showFilterSheet = false },
        onClearPendingBulkAction = { pendingBulkAction = null },
        onPruneSelectedIds = { completedIds -> selectedLocalIds = selectedLocalIds - completedIds },
        onBulkActionStatus = { bulkActionStatus = it },
        onEditStudioLocalIdsChange = { editStudioLocalIds = it },
        onDismissDetailsHit = { detailsHit = null },
    )
}

@Composable
private fun AreaSearchFilterStrip(
    isAllPrimarySelected: Boolean,
    onlyScripted: Boolean,
    filterDraft: AreaSearchFilterDraft,
    activeFilterCount: Int,
    selectMode: Boolean,
    controlExtraSpacing: Dp,
    onSelectAllPrimary: () -> Unit,
    onToggleScripted: () -> Unit,
    onToggleMine: () -> Unit,
    onTogglePhysical: () -> Unit,
    onTogglePhantom: () -> Unit,
    onToggleTemporary: () -> Unit,
    onOpenFilterSheet: () -> Unit,
    onToggleSelectMode: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    FocusableHorizontalStrip(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = controlExtraSpacing)
            .testTag("area_search_filter_row"),
        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            selected = isAllPrimarySelected,
            onClick = onSelectAllPrimary,
            label = { Text(stringResource(R.string.world_area_search_filter_all)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_all"),
        )
        ThemedChip(
            selected = onlyScripted,
            onClick = onToggleScripted,
            label = { Text(stringResource(R.string.world_area_search_scripted)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_scripted"),
        )
        ThemedChip(
            selected = filterDraft.onlyMine,
            onClick = onToggleMine,
            label = { Text(stringResource(R.string.world_area_search_filter_mine)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_mine"),
        )
        ThemedChip(
            selected = filterDraft.onlyPhysical,
            onClick = onTogglePhysical,
            label = { Text(stringResource(R.string.world_build_studio_flag_physical)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_physical"),
        )
        ThemedChip(
            selected = filterDraft.onlyPhantom,
            onClick = onTogglePhantom,
            label = { Text(stringResource(R.string.world_build_studio_flag_phantom)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_phantom"),
        )
        ThemedChip(
            selected = filterDraft.onlyTemporary,
            onClick = onToggleTemporary,
            label = { Text(stringResource(R.string.world_area_search_filter_temp)) },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_filter_temp"),
        )
        ThemedChip(
            selected = activeFilterCount > 0,
            onClick = onOpenFilterSheet,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.FilterList,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            label = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(stringResource(R.string.commerce_grid_search_filters))
                    if (activeFilterCount > 0) {
                        ThemedSurface(
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = cs.primary,
                            modifier = Modifier.testTag("area_search_filter_badge"),
                        ) {
                            Text(
                                text = activeFilterCount.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onPrimary,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 1.dp),
                            )
                        }
                    }
                }
            },
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_search_filter_button"),
        )
        ThemedChip(
            selected = selectMode,
            onClick = onToggleSelectMode,
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Checklist,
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
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("area_search_select_toggle"),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AreaSearchDialogsHost(
    host: ViewerHost,
    resolvedActions: AreaSearchActionCallbacks,
    showFilterSheet: Boolean,
    filterDraft: AreaSearchFilterDraft,
    includeObjects: Boolean,
    effectiveIncludeAvatars: Boolean,
    onlyHoverText: Boolean,
    onlyLights: Boolean,
    freezeOrder: Boolean,
    selectedRange: AreaSearchRange,
    canShowNearby: Boolean,
    canShowWorldHoverText: Boolean,
    pendingBulkAction: PendingAreaSearchBulkAction?,
    editStudioLocalIds: List<Long>?,
    showInlineInspect: Boolean,
    detailsHit: PickHit?,
    commerceRlva: WorldCommerceRlvaUiState,
    disconnectedMsg: String,
    onToggleIncludeObjects: () -> Unit,
    onToggleIncludeAvatars: () -> Unit,
    onToggleOnlyHoverText: () -> Unit,
    onToggleOnlyLights: () -> Unit,
    onToggleFreezeOrder: () -> Unit,
    onSelectRange: (AreaSearchRange) -> Unit,
    onApplyFilterDraft: (AreaSearchFilterDraft) -> Unit,
    onResetAllFilters: () -> Unit,
    onDismissFilterSheet: () -> Unit,
    onClearPendingBulkAction: () -> Unit,
    onPruneSelectedIds: (Set<Long>) -> Unit,
    onBulkActionStatus: (String?) -> Unit,
    onEditStudioLocalIdsChange: (List<Long>?) -> Unit,
    onDismissDetailsHit: () -> Unit,
) {
    val session = host.session
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = context.resources

    if (showFilterSheet) {
        AreaSearchFilterSheet(
            host = host,
            initialDraft = filterDraft,
            includeObjects = includeObjects,
            includeAvatars = effectiveIncludeAvatars,
            onlyHoverText = canShowWorldHoverText && onlyHoverText,
            onlyLights = onlyLights,
            freezeOrder = freezeOrder,
            selectedRange = selectedRange,
            canShowNearby = canShowNearby,
            canShowHoverText = canShowWorldHoverText,
            onToggleIncludeObjects = onToggleIncludeObjects,
            onToggleIncludeAvatars = onToggleIncludeAvatars,
            onToggleOnlyHoverText = onToggleOnlyHoverText,
            onToggleOnlyLights = onToggleOnlyLights,
            onToggleFreezeOrder = onToggleFreezeOrder,
            onSelectRange = onSelectRange,
            onApply = onApplyFilterDraft,
            onReset = onResetAllFilters,
            onDismiss = onDismissFilterSheet,
        )
    }

    pendingBulkAction?.let { pending ->
        AreaSearchBulkConfirmDialog(
            pending = pending,
            onConfirm = {
                val targets = filterActionableAreaSearchTargets(pending.targets, session.selfId)
                onClearPendingBulkAction()
                if (!resolvedActions.isConnected()) {
                    onBulkActionStatus(disconnectedMsg)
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
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_returned,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.DELETE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onDeleteObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_deleted,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.TAKE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onTakeObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_took,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.BUY -> {
                        if (commerceRlva.buyBlockedByRlva) {
                            onBulkActionStatus(commerceRlva.buyBlockedMessage)
                            return@AreaSearchBulkConfirmDialog
                        }
                        val item = targets.first()
                        val _ = scope.launch {
                            if (!resolvedActions.isConnected()) {
                                onBulkActionStatus(disconnectedMsg)
                                return@launch
                            }
                            onBulkActionStatus(
                                try {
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

                                        is BuyObjectResult.InvalidSale -> result.formatLocalized(context)

                                        is BuyObjectResult.BlockedByRlva -> result.typedReason.formatLocalized(context)

                                        BuyObjectResult.Disconnected -> disconnectedMsg
                                    }
                                } catch (_: IllegalStateException) {
                                    disconnectedMsg
                                },
                            )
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
                        onPruneSelectedIds(targets.map { it.localId }.toSet())
                        onBulkActionStatus(
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_blacklisted,
                                count,
                                count,
                            ),
                        )
                    }

                    AreaSearchBulkAction.MUTE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            val fid = target.fullId ?: return@executeConnectedPerTarget false
                            resolvedActions.onMuteObject(fid, target.name)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_muted,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }
                }
            },
            onDismiss = onClearPendingBulkAction,
        )
    }

    editStudioLocalIds?.let { ids ->
        val primaryObj = ids.firstOrNull()?.let { session.scene.get(it) }
        ThemedBottomSheet(
            onDismissRequest = { onEditStudioLocalIdsChange(null) },
            title = stringResource(R.string.world_area_search_build_studio_title),
            onClose = { onEditStudioLocalIdsChange(null) },
            scrollableBody = false,
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("area_search_build_studio_sheet"),
            archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE,
        ) {
            BuildStudioSheet(
                host = host,
                selectedObject = primaryObj,
                initialTab = BuildStudioTab.OBJECT,
                multiSelectEnabled = ids.size > 1,
                selectedLocalIds = ids,
                onLinkSelected = {
                    val distinct = ids.distinct()
                    if (distinct.size >= 2) {
                        onEditStudioLocalIdsChange(listOf(distinct.last()))
                    }
                },
                onClearMultiSelect = { onEditStudioLocalIdsChange(ids.take(1)) },
                onClose = { onEditStudioLocalIdsChange(null) },
                embeddedInSheet = true,
                includePanelChrome = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_build_studio_content"),
            )
        }
    }

    if (!showInlineInspect) {
        detailsHit?.let { hit ->
            ObjectDetailsDialog(host = host, hit = hit, onDismiss = onDismissDetailsHit)
        }
    }
}

/**
 * Compact Bundle-safe [Saver] for a nullable list of local object IDs (`List<Long>?`),
 * storing `false` for `null` and a primitive [LongArray] for non-null lists.
 */
internal val NullableLongListSaver: Saver<List<Long>?, Any> = Saver(
    save = { ids -> ids?.toLongArray() ?: false },
    restore = { saved ->
        when (saved) {
            is LongArray -> saved.toList()
            is List<*> -> saved.map { (it as? Number)?.toLong() ?: return@Saver null }
            else -> null
        }
    },
)
